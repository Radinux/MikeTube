//! Playback through GStreamer's `playbin`. The bytes come from our own HTTP reader ([`RangeReader`]):
//! YouTube's servers only answer bounded ranges given in the URL (`&range=a-b`, as their own player
//! does), which GStreamer's HTTP source doesn't ask for.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use gstreamer as gst;
use gstreamer::prelude::*;
use gstreamer_app as gst_app;

use crate::cast::{self, CastDevice, Meta, Phase};
use crate::effects::{Preset, Processor, Shared};
use crate::music::Stream;
use crate::spectrum::Tap;

/// What happened since the last [`Player::poll`].
#[derive(Debug, Clone, PartialEq)]
pub enum PlayerEvent {
    /// The track played to its end.
    Ended,
    Error(String),
    /// The Cast device was lost or taken by another app: the song goes on here.
    CastLost,
}

/// A sound output of this computer (speakers, headphones, a Bluetooth headset…).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Output {
    /// The sound server's name for it.
    pub id: String,
    pub name: String,
    pub bluetooth: bool,
    pub headphones: bool,
}

pub struct Player {
    playbin: gst::Element,
    /// Playing, or about to once the song is there.
    playing: bool,
    /// The song of now is there, here or on the Cast device (`false`: still the last one, the next is on its way).
    loaded: bool,
    /// The song is prepared silently: its place and speed first, the sound after.
    starting: bool,
    /// The stream the next `appsrc` will read (set before each load).
    source: Arc<Mutex<Option<Stream>>>,
    /// The sound going by, for the lights of the open player.
    tap: Arc<Tap>,
    /// The audio effects' preset, read by the audio thread.
    effects: Arc<Shared>,
    /// The preset's speed (and pitch), wanted and applied: GStreamer's `pitch` (SoundTouch) takes the rate of a
    /// seek (the tempo) and its `pitch` property lowers or raises the notes as much, like a record played slower.
    /// Positions stay in the song's time. `None`: the element isn't installed, the speed stays 1.
    pitch: Option<Speed>,
    speed: f64,
    applied: f64,
    live: bool,
    /// A flush caused by a speed change: the effects keep their tails and their fade.
    gliding: Arc<AtomicBool>,
    /// The sound server's sink (`pulsesink`, also through PipeWire): its device can change while playing.
    sink: Option<gst::Element>,
    /// Our own volume, in the audio filter (see [`Player::set_volume`]).
    volume: gst::Element,
    /// The stream loaded, what the Cast device shows of it, and the session when casting.
    stream: Option<Stream>,
    meta: Meta,
    cast: Option<cast::Session>,
    /// Where to go once the song is ready (coming back from a Cast device).
    resume_at: Option<f64>,
}

/// Above this rate, the errors of `pitch` are too small to be heard.
const FINE: i32 = 192_000;

/// What changes the speed, like a record played slower: GStreamer's `pitch` (SoundTouch). It draws a curve between the
/// samples: at 48 kHz, −0.3 dB and stray sounds at −29 dB for a 10 kHz note. So for a preset that changes the speed, and
/// only then, it works at 192 kHz, between two good resamplers.
#[derive(Clone)]
pub(crate) struct Speed {
    pitch: gst::Element,
    up: gst::Element,
    down: gst::Element,
}

impl Speed {
    fn new() -> Option<Speed> {
        let caps = || gst::ElementFactory::make("capsfilter").build().ok();
        Some(Speed { pitch: gst::ElementFactory::make("pitch").build().ok()?, up: caps()?, down: caps()? })
    }

    /// In the filter's chain, between the effects and the volume. The way back to a usual rate ends the chain.
    fn elements(&self) -> Option<([gst::Element; 3], [gst::Element; 2])> {
        let resample = || gst::ElementFactory::make("audioresample").property("quality", 10i32).build().ok();
        Some(([resample()?, self.up.clone(), self.pitch.clone()], [resample()?, self.down.clone()]))
    }

    /// `speed` is about to be played.
    fn prepare(&self, speed: f64) {
        let sound = || gst::Caps::builder("audio/x-raw");
        let changed = speed != 1.0;
        self.up.set_property("caps", if changed { sound().field("rate", FINE).build() } else { gst::Caps::new_any() });
        self.down.set_property("caps", if changed { sound().field("rate", 48_000i32).build() } else { gst::Caps::new_any() });
    }

    /// The notes' part of the speed; the tempo is a seek's.
    pub(crate) fn notes(&self, speed: f64) {
        self.prepare(speed);
        self.pitch.set_property("pitch", speed as f32);
    }

    /// Notes and tempo together, without a seek.
    pub(crate) fn whole(&self, speed: f64) {
        self.prepare(speed);
        self.pitch.set_property("rate", speed as f32);
    }
}

/// The audio filter: stereo float frames through the effects ([`Processor`]), then the speed (`pitch`), then the
/// volume.
pub(crate) fn audio_filter(effects: Arc<Shared>, gliding: Arc<AtomicBool>, tap: Arc<Tap>) -> Result<(gst::Element, Option<Speed>, gst::Element), String> {
    let make = |name: &str| gst::ElementFactory::make(name).build().map_err(|e| e.to_string());
    let bin = gst::Bin::new();
    let convert = make("audioconvert")?;
    let caps = gst::Caps::builder("audio/x-raw").field("format", "F32LE").field("channels", 2).field("layout", "interleaved").build();
    let filter = gst::ElementFactory::make("capsfilter").property("caps", &caps).build().map_err(|e| e.to_string())?;
    let speed = Speed::new();
    let volume = make("volume")?;
    let out = make("audioconvert")?;
    let mut chain = vec![convert.clone(), filter.clone()];
    let (before, after) = speed.as_ref().and_then(Speed::elements).map(|(b, a)| (b.to_vec(), a.to_vec())).unwrap_or_default();
    chain.extend(before);
    chain.push(volume.clone());
    chain.extend(after);
    chain.push(out.clone());
    bin.add_many(&chain).map_err(|e| e.to_string())?;
    gst::Element::link_many(&chain).map_err(|e| e.to_string())?;
    let sink = gst::GhostPad::with_target(&convert.static_pad("sink").ok_or("no sink pad")?).map_err(|e| e.to_string())?;
    let src = gst::GhostPad::with_target(&out.static_pad("src").ok_or("no src pad")?).map_err(|e| e.to_string())?;
    bin.add_pad(&sink).map_err(|e| e.to_string())?;
    bin.add_pad(&src).map_err(|e| e.to_string())?;

    struct State {
        processor: Processor,
        rate: u32,
        samples: Vec<f32>,
        segment: gst::FormattedSegment<gst::ClockTime>,
    }
    let state = Mutex::new(State { processor: Processor::default(), rate: 48_000, samples: Vec::new(), segment: gst::FormattedSegment::new() });
    let pad = filter.static_pad("src").ok_or("no src pad")?;
    pad.add_probe(gst::PadProbeType::BUFFER | gst::PadProbeType::EVENT_DOWNSTREAM | gst::PadProbeType::EVENT_FLUSH, move |_, info| {
        let mut state = state.lock().unwrap();
        match &mut info.data {
            Some(gst::PadProbeData::Buffer(buffer)) => {
                let preset = effects.get();
                let state = &mut *state;
                let seen = tap.listening();
                let time = seen.then(|| state.segment.to_running_time(buffer.pts()?)).flatten().map(|t| t.nseconds() as f64 / 1e9);
                let read = |bytes: &[u8], samples: &mut Vec<f32>| {
                    samples.clear();
                    samples.extend(bytes.as_chunks::<4>().0.iter().map(|b| f32::from_le_bytes(*b)));
                };
                // "Normal" with nothing fading out: the sound as it is
                if preset == Preset::Normal && state.processor.idle() {
                    state.processor.process(preset, state.rate, &mut []);
                    if seen && let Ok(map) = buffer.map_readable() {
                        read(map.as_slice(), &mut state.samples);
                        tap.before(&state.samples);
                        tap.after(&state.samples, time, state.segment.rate());
                    }
                    return gst::PadProbeReturn::Ok;
                }
                let buffer = buffer.make_mut();
                let Ok(mut map) = buffer.map_writable() else { return gst::PadProbeReturn::Ok };
                let bytes = map.as_mut_slice();
                read(bytes, &mut state.samples);
                if seen {
                    tap.before(&state.samples);
                }
                state.processor.process(preset, state.rate, &mut state.samples);
                if seen {
                    tap.after(&state.samples, time, state.segment.rate());
                }
                for (b, x) in bytes.as_chunks_mut::<4>().0.iter_mut().zip(&state.samples) {
                    b.copy_from_slice(&x.to_le_bytes());
                }
            }
            Some(gst::PadProbeData::Event(event)) => match event.view() {
                gst::EventView::Caps(caps) => {
                    if let Some(rate) = caps.caps().structure(0).and_then(|s| s.get::<i32>("rate").ok()) {
                        state.rate = rate.max(1) as u32;
                        tap.set_rate(state.rate);
                    }
                }
                // Another song: nothing of the last one's tails in it
                gst::EventView::StreamStart(_) => {
                    state.processor.flush();
                    tap.flush();
                }
                gst::EventView::FlushStop(_) => {
                    tap.flush();
                    if !gliding.swap(false, Ordering::Relaxed) {
                        state.processor.flush();
                    }
                }
                gst::EventView::Segment(event) => {
                    if let Some(segment) = event.segment().downcast_ref::<gst::ClockTime>() {
                        state.segment = segment.clone();
                    }
                }
                _ => {}
            },
            _ => {}
        }
        gst::PadProbeReturn::Ok
    });
    Ok((bin.upcast(), speed, volume))
}

impl Player {
    pub fn new() -> Result<Self, String> {
        gst::init().map_err(|e| e.to_string())?;
        let playbin = gst::ElementFactory::make("playbin").build().map_err(|e| e.to_string())?;
        // Sound only: no video window even if a stream carries pictures
        let fakesink = gst::ElementFactory::make("fakesink").build().map_err(|e| e.to_string())?;
        playbin.set_property("video-sink", &fakesink);
        let effects = Arc::new(Shared::default());
        let gliding = Arc::new(AtomicBool::new(false));
        let tap = Arc::new(Tap::new());
        tap.attach(&playbin);
        let (filter, pitch, volume) = audio_filter(effects.clone(), gliding.clone(), tap.clone())?;
        playbin.set_property("audio-filter", &filter);
        let source: Arc<Mutex<Option<Stream>>> = Arc::new(Mutex::new(None));
        let pending = source.clone();
        // "appsrc://": playbin creates an appsrc, which we feed from our reader
        playbin.connect("source-setup", false, move |values| {
            let Ok(element) = values[1].get::<gst::Element>() else { return None };
            let Ok(appsrc) = element.downcast::<gst_app::AppSrc>() else { return None };
            let stream = pending.lock().unwrap().clone()?;
            feed(&appsrc, stream);
            None
        });
        // The sound server's own sink when there is one: the output can then be picked (and changed while playing)
        let sink = gst::ElementFactory::make("pulsesink").build().ok();
        if let Some(sink) = &sink {
            // The sound server's own volume stays full (it may have kept a lower one for this app): see set_volume
            sink.set_property("volume", 1.0f64);
            playbin.set_property("audio-sink", sink);
        }
        Ok(Player { playbin, playing: false, loaded: false, starting: false, source, tap, effects, pitch, speed: 1.0, applied: 1.0, live: false, gliding, sink, volume, stream: None, meta: Meta::default(), cast: None, resume_at: None })
    }

    pub fn spectrum(&self) -> Arc<Tap> {
        self.tap.clone()
    }

    /// What the Cast device shows of the next song (title, artist, cover).
    pub fn describe(&mut self, meta: Meta) {
        self.meta = meta;
    }

    /// Plays `stream` from `at` seconds, replacing what was playing (on the Cast device when casting). Paused while
    /// it was on its way ([`Player::set_playing`]): it's ready, and waits.
    pub fn load(&mut self, stream: Stream, at: f64) {
        self.stream = Some(stream.clone());
        let at = if stream.live { 0.0 } else { at };
        if let Some(session) = &self.cast {
            session.load(&stream, self.effects.get(), &self.meta, at, self.playing);
            self.live = stream.live;
            self.loaded = true;
            return;
        }
        self.load_here(stream, at);
    }

    fn load_here(&mut self, stream: Stream, at: f64) {
        let _ = self.playbin.set_state(gst::State::Null);
        // A pipeline starts at the beginning and at speed 1: for another place or speed, the song is prepared in pause
        // and moved before any sound (`poll`)
        self.resume_at = Some(at).filter(|at| *at > 0.0);
        self.loaded = true;
        self.starting = !stream.live && (self.resume_at.is_some() || (self.pitch.is_some() && self.speed != 1.0));
        self.applied = 1.0;
        self.live = stream.live;
        if let Some(pitch) = &self.pitch {
            pitch.notes(1.0);
        }
        if stream.live {
            // HLS: GStreamer's own reader and demuxer follow the playlist
            *self.source.lock().unwrap() = None;
            self.playbin.set_property("uri", &stream.url);
        } else {
            *self.source.lock().unwrap() = Some(stream);
            self.playbin.set_property("uri", "appsrc://");
        }
        let _ = self.playbin.set_state(if self.playing && !self.starting { gst::State::Playing } else { gst::State::Paused });
    }

    /// Silence, until the next [`Player::load`], which plays (`play`), or waits.
    pub fn stop(&mut self, play: bool) {
        let _ = self.playbin.set_state(gst::State::Null);
        self.loaded = false;
        self.starting = false;
        self.resume_at = None;
        self.playing = play;
    }

    /// Whether there's a song to play or pause (not while it's on its way, or when it couldn't come).
    pub fn is_loaded(&self) -> bool {
        self.loaded
    }

    pub fn is_playing(&self) -> bool {
        match &self.cast {
            Some(session) if self.loaded => session.is_playing(),
            _ => self.playing,
        }
    }

    pub fn set_playing(&mut self, playing: bool) {
        if let Some(session) = &self.cast {
            self.playing = playing;
            // (the last song, still on the device, may be paused but not started again)
            if self.loaded || !playing {
                session.set_playing(playing);
            }
            return;
        }
        // Nothing there yet (`playbin` still has the last song), or not ready: done when it is
        if !self.loaded || self.starting {
            self.playing = playing;
            return;
        }
        let state = if playing { gst::State::Playing } else { gst::State::Paused };
        if self.playbin.set_state(state).is_ok() {
            self.playing = playing;
        }
    }

    pub fn toggle(&mut self) {
        self.set_playing(!self.is_playing());
    }

    /// Position in seconds.
    pub fn position(&self) -> f64 {
        if !self.loaded || self.starting {
            return self.resume_at.unwrap_or(0.0);
        }
        if let Some(session) = &self.cast {
            return session.position();
        }
        self.playbin.query_position::<gst::ClockTime>().map(|t| t.mseconds() as f64 / 1000.0).unwrap_or(0.0)
    }

    /// Duration in seconds, once known (`pitch` answers it in played time: back to the song's).
    pub fn duration(&self) -> Option<f64> {
        if let Some(session) = &self.cast {
            return session.duration();
        }
        self.playbin.query_duration::<gst::ClockTime>().map(|t| t.mseconds() as f64 / 1000.0 * self.applied)
    }

    pub fn seek(&mut self, seconds: f64) {
        if let Some(session) = &self.cast {
            session.seek(seconds.max(0.0));
            return;
        }
        if self.starting {
            self.resume_at = Some(seconds.max(0.0));
            return;
        }
        let target = gst::ClockTime::from_mseconds((seconds.max(0.0) * 1000.0) as u64);
        // (with the rate in force: a plain seek would bring the speed back to 1)
        let _ = self.playbin.seek(self.applied, gst::SeekFlags::FLUSH | gst::SeekFlags::ACCURATE, gst::SeekType::Set, target, gst::SeekType::None, gst::ClockTime::NONE);
    }

    /// The audio effects' preset: its effects at once (with a 2 s crossfade), its speed with a short flush. On a Cast
    /// device, the song starts again with it from where it was.
    pub fn set_preset(&mut self, preset: Preset) {
        let same = self.effects.get() == preset;
        self.effects.set(preset);
        self.speed = preset.speed();
        if let Some(session) = &self.cast {
            if !same && self.loaded && !self.live && let Some(stream) = &self.stream {
                session.load(stream, preset, &self.meta, session.position(), session.is_playing());
            }
            return;
        }
        if self.loaded && !self.starting {
            self.apply_speed(None);
        }
    }

    pub fn preset(&self) -> Preset {
        self.effects.get()
    }

    /// Whether the speed presets can play (GStreamer's `pitch` element, in gst-plugins-bad, is there).
    pub fn has_speed(&self) -> bool {
        self.pitch.is_some()
    }

    /// Goes on at the preset's speed, from `place` (seconds) or where it is.
    fn apply_speed(&mut self, place: Option<f64>) {
        let Some(pitch) = &self.pitch else { return };
        if self.live || self.speed == self.applied {
            return;
        }
        let place = place.map(|s| gst::ClockTime::from_mseconds((s * 1000.0) as u64));
        let Some(at) = place.or_else(|| self.playbin.query_position::<gst::ClockTime>()) else { return };
        self.gliding.store(true, Ordering::Relaxed);
        // `pitch` reads a seek's position in the time it plays at the old rate, then at the new one: the place
        // asked lands at place × old ÷ new. Asked at place × new ÷ old, the song goes on where it was.
        let at = gst::ClockTime::from_nseconds((at.nseconds() as f64 * self.speed / self.applied) as u64);
        pitch.notes(self.speed);
        let flags = gst::SeekFlags::FLUSH | gst::SeekFlags::ACCURATE;
        if self.playbin.seek(self.speed, flags, gst::SeekType::Set, at, gst::SeekType::None, gst::ClockTime::NONE).is_ok() {
            self.applied = self.speed;
        } else {
            pitch.notes(self.applied);
            self.gliding.store(false, Ordering::Relaxed);
        }
    }

    /// Volume from 0 to 1 (cubic, as the ear hears it). Applied to the sound before the output, not by the sound
    /// server: playbin would hand it to `pulsesink`, and PipeWire lets a burst of the buffered sound out when the
    /// volume of a paused stream changes.
    pub fn set_volume(&self, volume: f64) {
        if let Some(session) = &self.cast {
            session.set_volume(volume);
            return;
        }
        let v = volume.clamp(0.0, 1.0);
        self.volume.set_property("volume", v * v * v);
    }

    /// The Cast device's own volume (0 to 1), when casting and once it's known.
    pub fn cast_volume(&self) -> Option<f64> {
        self.cast.as_ref()?.device_volume()
    }

    /// Messages from GStreamer since the last call (end of track, errors).
    pub fn poll(&mut self) -> Vec<PlayerEvent> {
        let mut events = Vec::new();
        if let Some(session) = &self.cast {
            if session.take_ended() {
                events.push(PlayerEvent::Ended);
            }
            if let Some(e) = session.take_error() {
                events.push(PlayerEvent::Error(e));
            }
            if matches!(session.phase(), Phase::Failed(_) | Phase::Closed) {
                self.stop_cast();
                events.push(PlayerEvent::CastLost);
            }
            return events;
        }
        let Some(bus) = self.playbin.bus() else { return events };
        while let Some(message) = bus.pop() {
            match message.view() {
                gst::MessageView::Eos(_) => {
                    self.playing = false;
                    events.push(PlayerEvent::Ended);
                }
                gst::MessageView::Error(err) => {
                    self.playing = false;
                    events.push(PlayerEvent::Error(err.error().to_string()));
                }
                _ => {}
            }
        }
        let settled = self.loaded && self.playbin.current_state() >= gst::State::Paused && self.playbin.pending_state() == gst::State::VoidPending;
        if settled && self.starting {
            // Ready, in pause: its speed and place, then the sound
            self.starting = false;
            let at = self.resume_at.take();
            let before = self.applied;
            self.apply_speed(Some(at.unwrap_or(0.0)));
            if self.applied == before && let Some(at) = at {
                self.seek(at);
            }
            if self.playing {
                self.set_playing(true);
            }
        } else if settled && self.speed != self.applied {
            self.apply_speed(None);
        }
        events
    }

    // ------------------------------------------------------------------ outputs

    /// This computer's sound outputs (none without the sound server's sink).
    pub fn outputs(&self) -> Vec<Output> {
        if self.sink.is_none() {
            return Vec::new();
        }
        let Some(provider) = gst::DeviceProviderFactory::by_name("pulsedeviceprovider") else { return Vec::new() };
        let mut list: Vec<Output> = provider
            .devices()
            .iter()
            .filter(|d| d.device_class() == "Audio/Sink")
            .filter_map(|device| {
                let element = device.create_element(None).ok()?;
                let id = element.property::<Option<String>>("device")?;
                let properties = device.properties();
                let text = |key: &str| properties.as_ref().and_then(|p| p.get::<String>(key).ok()).unwrap_or_default();
                let bluetooth = text("device.bus") == "bluetooth" || id.starts_with("bluez");
                let form = text("device.form_factor");
                let headphones = matches!(form.as_str(), "headphone" | "headset" | "hands-free") || text("device.icon_name").contains("headphone") || text("device.icon_name").contains("headset");
                Some(Output { id, name: device.display_name().to_string(), bluetooth, headphones })
            })
            .collect();
        list.sort_by_key(|o| (!o.bluetooth, o.name.to_lowercase()));
        list
    }

    /// The output playing now (known once the sound runs).
    pub fn output(&self) -> Option<String> {
        self.sink.as_ref()?.property::<Option<String>>("current-device")
    }

    /// Sends the sound to `id`, at once.
    pub fn set_output(&self, id: &str) {
        if let Some(sink) = &self.sink {
            sink.set_property("device", id);
        }
    }

    // ------------------------------------------------------------------ Cast

    /// The device being cast to, and how it goes.
    pub fn casting(&self) -> Option<(&CastDevice, Phase)> {
        self.cast.as_ref().map(|s| (&s.device, s.phase()))
    }

    /// Sends what plays to `device`, from where it is; the sound stops here.
    pub fn cast_to(&mut self, device: CastDevice) {
        let casting = self.cast.is_some();
        let (at, playing) = (self.position(), self.is_playing());
        self.stop_cast_quietly();
        if self.loaded && !casting {
            let _ = self.playbin.set_state(gst::State::Paused);
        }
        let session = cast::Session::start(device, self.tap.clone());
        // (the next song on its way: it goes to the device when it's there, not the last one)
        if let Some(stream) = self.stream.as_ref().filter(|_| self.loaded) {
            session.load(stream, self.effects.get(), &self.meta, if stream.live { 0.0 } else { at }, playing);
        }
        self.starting = false;
        self.cast = Some(session);
    }

    /// Back on this computer, where the device was.
    pub fn stop_cast(&mut self) {
        let Some(session) = self.cast.take() else { return };
        self.tap.follow(None);
        let (at, playing) = (session.position(), session.is_playing());
        drop(session);
        // (the next song on its way will play here)
        if !self.loaded {
            return;
        }
        if let Some(stream) = self.stream.clone() {
            self.playing = playing;
            let at = if stream.live || at <= 1.0 { 0.0 } else { at };
            self.load_here(stream, at);
        }
    }

    /// Before leaving the app: the device stops (it plays what this computer serves). Waits for it, 1.5 s at most.
    pub fn close(&mut self) {
        if let Some(session) = self.cast.take() {
            session.close(std::time::Duration::from_millis(1500));
        }
    }

    fn stop_cast_quietly(&mut self) {
        self.tap.follow(None);
        self.cast = None;
    }
}

impl Drop for Player {
    fn drop(&mut self) {
        let _ = self.playbin.set_state(gst::State::Null);
    }
}

/// One request = at most this many bytes (larger ranges are refused or throttled).
const CHUNK: u64 = 512 * 1024;

/// Reads a stream by bounded byte ranges, from a position GStreamer can move (seeking). The demuxer
/// asks for small pieces and jumps around (often a little backwards): the stream is cut into aligned
/// [`CHUNK`]s and the last few downloaded are kept.
pub(crate) struct RangeReader {
    http: ureq::Agent,
    stream: Stream,
    pub(crate) offset: u64,
    /// Downloaded chunks (by index = offset / CHUNK), most recently used last.
    cache: Vec<(u64, Vec<u8>)>,
}

/// Chunks kept in memory (2 MB).
const CACHED_CHUNKS: usize = 4;

impl RangeReader {
    pub(crate) fn new(stream: Stream) -> RangeReader {
        RangeReader { http: agent_for(&stream.url), stream, offset: 0, cache: Vec::new() }
    }

    /// The next `want` bytes (fewer only at the end of the stream), or `None` at the end. A short piece
    /// anywhere else would be taken for the end of the file by the demuxer.
    pub(crate) fn next(&mut self, want: usize) -> Result<Option<Vec<u8>>, String> {
        if self.offset >= self.stream.size {
            return Ok(None);
        }
        let want = (want.max(1) as u64).min(self.stream.size - self.offset) as usize;
        let mut piece = Vec::with_capacity(want);
        while piece.len() < want {
            let index = self.offset / CHUNK;
            let from = (self.offset - index * CHUNK) as usize;
            let missing = want - piece.len();
            let chunk = self.chunk(index)?;
            if from >= chunk.len() {
                return Err("short chunk".into());
            }
            let to = (from + missing).min(chunk.len());
            piece.extend_from_slice(&chunk[from..to]);
            self.offset += (to - from) as u64;
        }
        Ok(Some(piece))
    }

    /// The chunk at `index`, downloaded if it isn't in the cache.
    fn chunk(&mut self, index: u64) -> Result<&[u8], String> {
        if let Some(position) = self.cache.iter().position(|(i, _)| *i == index) {
            let entry = self.cache.remove(position);
            self.cache.push(entry);
        } else {
            let bytes = self.download(index * CHUNK)?;
            if self.cache.len() >= CACHED_CHUNKS {
                self.cache.remove(0);
            }
            self.cache.push((index, bytes));
        }
        Ok(&self.cache.last().unwrap().1)
    }

    /// Downloads [`CHUNK`] bytes from `offset` (read from the disk for a downloaded song). Retries a failed request
    /// twice.
    fn download(&mut self, offset: u64) -> Result<Vec<u8>, String> {
        let end = (offset + CHUNK).min(self.stream.size) - 1;
        if let Some(path) = self.stream.url.strip_prefix("file://") {
            use std::io::{Read, Seek};
            let mut file = std::fs::File::open(path).map_err(|e| e.to_string())?;
            file.seek(std::io::SeekFrom::Start(offset)).map_err(|e| e.to_string())?;
            let mut bytes = Vec::with_capacity((end + 1 - offset) as usize);
            file.take(end + 1 - offset).read_to_end(&mut bytes).map_err(|e| e.to_string())?;
            return Ok(bytes);
        }
        // Not served before its time (403): asked again every quarter second until then, as it often comes sooner
        // than announced (we're on a GStreamer thread, nothing else waits on it)
        if let Some(at) = self.stream.available_at.take() {
            let now = || std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0);
            while now() < at + 2 {
                let response = self.http.get(&format!("{}&range={}-{}", self.stream.url, offset, end)).header("User-Agent", &self.stream.user_agent).call();
                match response.and_then(|mut r| r.body_mut().with_config().limit(CHUNK + 1).read_to_vec()) {
                    Ok(bytes) if !bytes.is_empty() => return Ok(bytes),
                    _ => std::thread::sleep(std::time::Duration::from_millis(250)),
                }
            }
        }
        let mut last = String::new();
        for attempt in 0..3 {
            let response = self
                .http
                .get(&format!("{}&range={}-{}", self.stream.url, offset, end))
                .header("User-Agent", &self.stream.user_agent)
                .call();
            match response.and_then(|mut r| r.body_mut().with_config().limit(CHUNK + 1).read_to_vec()) {
                Ok(bytes) if !bytes.is_empty() => return Ok(bytes),
                Ok(_) => last = "empty response".into(),
                Err(e) => {
                    last = e.to_string();
                    // Refused (403: an address too old, or this computer's own address changed): a new one for the
                    // same sound, and the song goes on
                    if attempt < 2
                        && matches!(e, ureq::Error::StatusCode(_))
                        && let Some(fresh) = self.stream.source.clone().and_then(|s| crate::direct::again(&s, self.stream.size).ok())
                    {
                        self.http = agent_for(&fresh.url);
                        self.stream = fresh;
                        continue;
                    }
                    std::thread::sleep(std::time::Duration::from_millis(500));
                }
            }
        }
        Err(last)
    }
}

/// An HTTP client on the same IP family as the URL's `ip=` parameter: the stream only answers the
/// address that asked for it (IPv6 when the resolver went through IPv6).
pub(crate) fn agent_for(url: &str) -> ureq::Agent {
    use ureq::config::IpFamily;
    let ip = url.split(['?', '&']).find_map(|p| p.strip_prefix("ip=")).unwrap_or("");
    let family = if ip.contains("%3A") || ip.contains(':') {
        IpFamily::Ipv6Only
    } else if ip.is_empty() {
        IpFamily::Any
    } else {
        IpFamily::Ipv4Only
    };
    ureq::Agent::config_builder().ip_family(family).build().into()
}

/// Wires an `appsrc` to a [`RangeReader`]: random access (GStreamer seeks by byte offset), pulled on demand.
pub(crate) fn feed(appsrc: &gst_app::AppSrc, stream: Stream) {
    appsrc.set_stream_type(gst_app::AppStreamType::RandomAccess);
    appsrc.set_size(stream.size as i64);
    appsrc.set_format(gst::Format::Bytes);
    let reader = Arc::new(Mutex::new(RangeReader::new(stream)));
    let seek_reader = reader.clone();
    appsrc.set_callbacks(
        gst_app::AppSrcCallbacks::builder()
            .need_data(move |src, length| {
                let next = reader.lock().unwrap().next(length as usize);
                match next {
                    Ok(Some(bytes)) => {
                        let _ = src.push_buffer(gst::Buffer::from_mut_slice(bytes));
                    }
                    Ok(None) => {
                        let _ = src.end_of_stream();
                    }
                    Err(e) => {
                        gst::element_error!(src, gst::ResourceError::Read, ("{}", e));
                    }
                }
            })
            .seek_data(move |_src, offset| {
                seek_reader.lock().unwrap().offset = offset;
                true
            })
            .build(),
    );
}

#[cfg(test)]
mod back_from_cast {
    use super::*;
    use std::time::Duration;

    /// Silent (volume 0): from the click to the sound running, for a few songs.
    #[tokio::test(flavor = "multi_thread")]
    #[ignore]
    async fn songs_start() {
        let music = crate::Music::new().unwrap();
        let mut player = Player::new().unwrap();
        player.set_volume(0.0);
        for id in std::env::var("SONGS").unwrap_or("MURua52_YPg glqnc_Xbg28 G2cq5XcAihk".into()).split(' ') {
            let start = std::time::Instant::now();
            player.stop(true);
            let stream = music.stream(id).await.unwrap();
            let resolved = start.elapsed();
            player.load(stream, 0.0);
            while player.position() < 0.05 && start.elapsed() < Duration::from_secs(15) {
                std::thread::sleep(Duration::from_millis(20));
                player.poll().iter().for_each(|e| panic!("{e:?}"));
            }
            eprintln!("{id}: address {resolved:?}, playing after {:?}", start.elapsed());
            std::thread::sleep(Duration::from_millis(500));
            player.seek(100.0);
            std::thread::sleep(Duration::from_millis(1500));
            player.poll().iter().for_each(|e| panic!("{e:?}"));
            assert!(player.position() > 99.0, "after a seek: {}", player.position());
        }
        player.stop(true);
    }

    /// The commands on a Cast device, and what it answers (`CAST_PORT`: a simulated one on this computer; `SONG`: a file).
    #[test]
    #[ignore]
    fn casts_and_obeys() {
        let path = std::env::var("SONG").unwrap();
        let size = std::fs::metadata(&path).unwrap().len();
        let song = Stream { url: format!("file://{path}"), size, user_agent: String::new(), available_at: None, live: false, sound: Default::default(), source: None };
        let mut player = Player::new().unwrap();
        let wait = |player: &mut Player, what: &str, done: &dyn Fn(&Player) -> bool| {
            for _ in 0..80 {
                std::thread::sleep(Duration::from_millis(50));
                player.poll().iter().for_each(|e| panic!("{what}: {e:?}"));
                if done(player) {
                    return;
                }
            }
            panic!("{what}: playing {} at {}", player.is_playing(), player.position());
        };
        let port = std::env::var("CAST_PORT").unwrap().parse().unwrap();
        player.stop(true);
        player.cast_to(CastDevice { id: "x".into(), name: "x".into(), model: "x".into(), host: "127.0.0.1".parse().unwrap(), port, audio_only: true });
        player.load(song.clone(), 0.0);
        wait(&mut player, "plays", &|p| p.is_playing() && p.duration() == Some(100.0) && p.position() > 1.0);
        player.set_playing(false);
        std::thread::sleep(Duration::from_millis(500));
        let at = player.position();
        std::thread::sleep(Duration::from_millis(500));
        assert!(!player.is_playing() && player.position() == at, "paused");
        player.set_playing(true);
        wait(&mut player, "goes on", &|p| p.is_playing() && p.position() > at + 0.3);
        player.seek(50.0);
        wait(&mut player, "moves", &|p| p.position() > 50.5);
        // The volume, as a slider moves it: the session stays, and the level asked is kept
        for step in 0..60 {
            player.set_volume(0.3 + step as f64 / 200.0);
            std::thread::sleep(Duration::from_millis(5));
        }
        wait(&mut player, "keeps playing", &|p| p.position() > 53.0);
        assert!(player.casting().is_some() && player.cast_volume().is_some_and(|v| (v - 0.595).abs() < 0.01), "{:?}", player.cast_volume());
        // An effect that changes the speed: the song goes on from there, in its own time
        let at = player.position();
        player.set_preset(Preset::SpedUp);
        wait(&mut player, "with an effect", &|p| p.is_playing() && p.position() > at + 2.0 && p.duration().is_some_and(|d| (d - 100.0).abs() < 0.2));
        assert!(player.position() < at + 6.0, "{at} {}", player.position());
        player.seek(20.0);
        wait(&mut player, "moves with an effect", &|p| p.position() > 21.0 && p.position() < 25.0);
        player.set_preset(Preset::Normal);
        wait(&mut player, "without", &|p| p.is_playing() && p.position() > 23.0 && p.position() < 30.0);
        // The next song, twice in a row
        player.stop(true);
        player.load(song.clone(), 0.0);
        player.stop(true);
        player.load(song.clone(), 0.0);
        wait(&mut player, "next song", &|p| p.is_playing() && p.position() > 1.0 && p.position() < 10.0);
        // Paused while the next one is on its way
        player.stop(true);
        player.set_playing(false);
        player.load(song, 0.0);
        std::thread::sleep(Duration::from_millis(1500));
        assert!(!player.is_playing() && player.position() < 0.1, "waits");
        player.set_playing(true);
        wait(&mut player, "then plays", &|p| p.is_playing() && p.position() > 0.5);
    }

    /// What is heard around a change of song: `CASE`, from the file `A` to the file `B`, polled as the app does. To
    /// record in a sound server of its own (a null sink), never on the speakers.
    #[test]
    #[ignore]
    fn changes_of_song() {
        let file = |name: &str| {
            let path = std::env::var(name).unwrap();
            let size = std::fs::metadata(&path).unwrap().len();
            Stream { url: format!("file://{path}"), size, user_agent: String::new(), available_at: None, live: false, sound: Default::default(), source: None }
        };
        let mut player = Player::new().unwrap();
        let wait = |player: &mut Player, ms: u64| {
            for _ in 0..ms / 50 {
                std::thread::sleep(Duration::from_millis(50));
                player.poll().iter().for_each(|e| panic!("{e:?}"));
            }
        };
        player.set_volume(0.8);
        let case = std::env::var("CASE").unwrap();
        if case == "slowed" {
            player.set_preset(Preset::Slowed);
        }
        if case == "tail" {
            player.set_preset(Preset::XstrmBass);
        }
        player.playing = true;
        player.load(file("A"), 0.0);
        wait(&mut player, 1500);
        if case == "paused" {
            player.set_playing(false);
            wait(&mut player, 1000);
            player.set_volume(0.5);
            wait(&mut player, 500);
        }
        player.stop(true);
        if case == "toggled" {
            player.toggle(); // (play pressed while the next song loads)
        }
        if case == "held" {
            player.set_playing(false); // (pause pressed while it loads)
        }
        wait(&mut player, 1000);
        player.load(file("B"), if case == "resumed" { 2.0 } else { 0.0 });
        wait(&mut player, 1500);
        player.stop(true);
        wait(&mut player, 250);
    }

    /// Silent (volume 0): plays here, "casts" to nowhere, comes back, picks an output; the sound must run again.
    #[tokio::test(flavor = "multi_thread")]
    #[ignore]
    async fn sound_comes_back() {
        let stream = match std::env::var("SONG") {
            Ok(path) => {
                let size = std::fs::metadata(&path).unwrap().len();
                Stream { url: format!("file://{path}"), size, user_agent: String::new(), available_at: None, live: false, sound: Default::default(), source: None }
            }
            Err(_) => crate::Music::new().unwrap().stream("lTRiuFIWV54").await.unwrap(),
        };
        let mut player = Player::new().unwrap();
        player.set_volume(0.0);
        player.playing = true;
        player.load(stream, 0.0);
        let wait = |player: &mut Player, secs: u64, what: &str| {
            for _ in 0..secs * 10 {
                std::thread::sleep(Duration::from_millis(100));
                for e in player.poll() {
                    eprintln!("  event {e:?}");
                }
            }
            eprintln!("{what}: state {:?} pending {:?} playing {} pos {:.1} output {:?}", player.playbin.current_state(), player.playbin.pending_state(), player.is_playing(), player.position(), player.output());
        };
        wait(&mut player, 5, "here");
        let outputs = player.outputs();
        eprintln!("outputs {:?}", outputs.iter().map(|o| (&o.id, &o.name)).collect::<Vec<_>>());
        player.cast_to(CastDevice { id: "x".into(), name: "x".into(), model: "x".into(), host: "192.0.2.1".parse().unwrap(), port: 8009, audio_only: true });
        wait(&mut player, 25, "casting");
        player.stop_cast();
        player.set_volume(0.0);
        wait(&mut player, 5, "back");
        if let Some(first) = outputs.first() {
            player.set_output(&first.id);
            wait(&mut player, 4, "output picked");
        }
        player.stop(true);
    }
}

/// A 60 Hz kick every half second for 6 seconds, as a WAV file (for the tests).
#[cfg(test)]
pub(crate) fn kicks(file: &std::path::Path) {
    let rate = 44_100u32;
    let data: Vec<u8> = (0..rate * 6)
        .flat_map(|i| {
            let since = (i % (rate / 2)) as f32 / rate as f32;
            let x = 0.8 * (-since * 18.0).exp() * (std::f32::consts::TAU * 60.0 * since).sin();
            ((x * 32767.0) as i16).to_le_bytes()
        })
        .collect();
    let mut wav = Vec::new();
    wav.extend(b"RIFF");
    wav.extend((36 + data.len() as u32).to_le_bytes());
    wav.extend(b"WAVEfmt ");
    wav.extend(16u32.to_le_bytes());
    wav.extend([1, 0, 1, 0]);
    wav.extend(rate.to_le_bytes());
    wav.extend((rate * 2).to_le_bytes());
    wav.extend([2, 0, 16, 0]);
    wav.extend(b"data");
    wav.extend((data.len() as u32).to_le_bytes());
    wav.extend(data);
    std::fs::write(file, wav).unwrap();
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::spectrum::BANDS;
    use std::time::{Duration, Instant};

    /// The lights see the kicks when they're heard, after a jump in the song and at another speed too (no sound out).
    #[test]
    fn the_lights_follow_the_song() {
        let file = std::env::temp_dir().join(format!("miketune-kicks-{}.wav", std::process::id()));
        kicks(&file);
        let player = Player::new().unwrap();
        let sink = gst::ElementFactory::make("fakesink").property("sync", true).build().unwrap();
        player.playbin.set_property("audio-sink", &sink);
        player.playbin.set_property("uri", format!("file://{}", file.display()));
        let tap = player.spectrum();
        tap.listen(true);
        let play = |from: f64, speed: f64| {
            player.playbin.set_state(gst::State::Paused).unwrap();
            let _ = player.playbin.state(gst::ClockTime::from_seconds(5));
            if let Some(pitch) = player.pitch.as_ref().filter(|_| speed != 1.0) {
                pitch.notes(speed);
            }
            if from > 0.0 || speed != 1.0 {
                let at = gst::ClockTime::from_mseconds((from * 1000.0) as u64);
                player.playbin.seek(speed, gst::SeekFlags::FLUSH | gst::SeekFlags::ACCURATE, gst::SeekType::Set, at, gst::SeekType::None, gst::ClockTime::NONE).unwrap();
                let _ = player.playbin.state(gst::ClockTime::from_seconds(5));
            }
            player.playbin.set_state(gst::State::Playing).unwrap();
            // Where in the half second each hit is seen, by the song's own position
            let (start, mut bands, mut hits, mut loudest) = (Instant::now(), [0.0; BANDS], Vec::new(), 0f32);
            while start.elapsed() < Duration::from_millis(2200) {
                if let Some(hit) = tap.heard(&mut bands) {
                    loudest = loudest.max(bands[2]);
                    if hit > 0.0 {
                        let at = player.playbin.query_position::<gst::ClockTime>().unwrap().mseconds() as f64 / 1000.0;
                        hits.push((at + 0.25) % 0.5 - 0.25);
                    }
                }
                std::thread::sleep(Duration::from_millis(8));
            }
            (hits, loudest)
        };
        let runs = [play(0.0, 1.0), play(1.3, 1.0), play(0.0, 0.8)];
        player.playbin.set_state(gst::State::Null).unwrap();
        let _ = std::fs::remove_file(&file);
        println!("{runs:?}");
        for (hits, loudest) in runs {
            assert!((3..=5).contains(&hits.len()), "{hits:?}");
            assert!(hits.iter().all(|off| (-0.03..0.09).contains(off)), "{hits:?}");
            assert!(loudest > 0.6);
        }
    }
}
