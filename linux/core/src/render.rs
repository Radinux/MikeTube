//! A song with its audio effect, for a Cast device: the device plays files, it can't run the effects. The song is
//! decoded here, goes through the same filter as the local player, and is served as a WAV file made on the way. In a
//! WAV file a place is a time: its size is known from the start, and a jump of the device starts the work again there.

use std::collections::VecDeque;
use std::sync::{Arc, Condvar, Mutex, MutexGuard};

use gstreamer as gst;
use gstreamer::prelude::*;
use gstreamer_app as gst_app;

use crate::effects::{Preset, Shared};
use crate::music::Stream;

pub(crate) const RATE: u64 = 48_000;
/// 16-bit stereo.
const FRAME: u64 = 4;
const SECOND: u64 = RATE * FRAME;
const HEADER: u64 = 44;
/// Kept in memory around the place the device reads (a minute is 11 MB).
const AHEAD: u64 = 30 * SECOND;
const BEHIND: u64 = 20 * SECOND;
/// A read a little further than what's ready waits for it; further, the work starts again there.
const NEAR: u64 = 15 * SECOND;
/// Devices keep a few connections open, at different places.
const AT_ONCE: usize = 3;

/// The speed a song is played at with `preset` (1 when GStreamer's `pitch` isn't installed).
pub(crate) fn speed(preset: Preset) -> f64 {
    if gst::ElementFactory::find("pitch").is_some() { preset.speed() } else { 1.0 }
}

pub(crate) struct Rendering {
    stream: Stream,
    preset: Preset,
    parts: Mutex<Vec<Arc<Part>>>,
}

/// The sound made from one place on.
struct Part {
    state: Mutex<State>,
    changed: Condvar,
}

#[derive(Default)]
struct State {
    /// The bytes of sound of the whole song, once known.
    total: Option<u64>,
    /// The place of the first byte kept.
    first: u64,
    bytes: VecDeque<u8>,
    /// The furthest place read.
    read: u64,
    over: bool,
    error: Option<String>,
}

impl State {
    fn end(&self) -> u64 {
        self.first + self.bytes.len() as u64
    }
}

impl Rendering {
    pub(crate) fn new(stream: Stream, preset: Preset) -> Rendering {
        Rendering { stream, preset, parts: Mutex::default() }
    }

    fn part(&self, at: u64) -> Arc<Part> {
        let mut parts = self.parts.lock().unwrap();
        let found = parts.iter().position(|part| {
            let state = part.state();
            !state.over && state.error.is_none() && state.first <= at && at <= state.end() + NEAR
        });
        let part = match found {
            Some(i) => parts.remove(i),
            None => {
                let part = Arc::new(Part { state: Mutex::new(State { first: at, read: at, ..State::default() }), changed: Condvar::new() });
                let (stream, preset, work) = (self.stream.clone(), self.preset, part.clone());
                std::thread::spawn(move || {
                    if let Err(e) = work.run(stream, preset, at) {
                        work.state().error = Some(e);
                        work.changed.notify_all();
                    }
                });
                part
            }
        };
        parts.push(part.clone());
        while parts.len() > AT_ONCE {
            parts.remove(0).stop();
        }
        part
    }

    /// `count` stereo frames from `frame`, as the filter's samples (fewer at the end of the song).
    pub(crate) fn frames(&self, frame: u64, count: u64) -> Result<Vec<f32>, String> {
        let start = HEADER + frame * FRAME;
        let size = self.size(start)?;
        let end = (start + count * FRAME).min(size);
        let mut samples = Vec::with_capacity(count as usize * 2);
        let mut at = start;
        while at < end {
            let bytes = self.read(at, (end - at) as usize, size)?;
            // (whole frames: what's ready always is)
            samples.extend(bytes.as_chunks::<2>().0.iter().map(|b| i16::from_le_bytes(*b) as f32 / 32768.0));
            at += bytes.len() as u64;
        }
        Ok(samples)
    }

    /// The size of the file, when it's read from `offset`.
    pub(crate) fn size(&self, offset: u64) -> Result<u64, String> {
        let part = self.part(offset.saturating_sub(HEADER) / FRAME * FRAME);
        let state = part.wait(|s| s.total.is_some());
        state.total.map(|t| t + HEADER).ok_or_else(|| state.error.clone().unwrap_or_else(|| "stopped".into()))
    }

    /// Some bytes from `offset`, `most` at most. `size`: the file's ([`Rendering::size`]).
    pub(crate) fn read(&self, offset: u64, most: usize, size: u64) -> Result<Vec<u8>, String> {
        if offset < HEADER {
            let header = header(size - HEADER);
            let from = offset as usize;
            return Ok(header[from..(from + most).min(header.len())].to_vec());
        }
        let at = offset - HEADER;
        let part = self.part(at / FRAME * FRAME);
        let mut state = part.wait(|s| s.first <= at && at < s.end());
        if let Some(e) = &state.error {
            return Err(e.clone());
        }
        if at < state.first || at >= state.end() {
            return Err("stopped".into());
        }
        let from = (at - state.first) as usize;
        let to = (from + most).min(state.bytes.len());
        let bytes = state.bytes.range(from..to).copied().collect();
        state.read = state.read.max(at + (to - from) as u64);
        // What's far behind is forgotten
        let old = state.read.saturating_sub(BEHIND).saturating_sub(state.first).min(state.bytes.len() as u64) / FRAME * FRAME;
        state.bytes.drain(..old as usize);
        state.first += old;
        drop(state);
        part.changed.notify_all();
        Ok(bytes)
    }
}

impl Drop for Rendering {
    fn drop(&mut self) {
        self.parts.lock().unwrap().iter().for_each(|part| part.stop());
    }
}

impl Part {
    fn state(&self) -> MutexGuard<'_, State> {
        self.state.lock().unwrap()
    }

    fn stop(&self) {
        self.state().over = true;
        self.changed.notify_all();
    }

    fn wait(&self, ready: impl Fn(&State) -> bool) -> MutexGuard<'_, State> {
        self.changed.wait_while(self.state(), |s| !ready(s) && !s.over && s.error.is_none()).unwrap()
    }

    /// Makes the sound from the byte `at` to the end of the song, or until it's stopped.
    fn run(&self, stream: Stream, preset: Preset, at: u64) -> Result<(), String> {
        let (pipeline, sink) = pipeline(stream, preset)?;
        let result = self.pull(&pipeline, &sink, at);
        let _ = pipeline.set_state(gst::State::Null);
        result
    }

    fn pull(&self, pipeline: &gst::Element, sink: &gst_app::AppSink, at: u64) -> Result<(), String> {
        let trouble = || {
            let bus = pipeline.bus()?;
            match bus.pop_filtered(&[gst::MessageType::Error])?.view() {
                gst::MessageView::Error(e) => Some(e.error().to_string()),
                _ => None,
            }
        };
        let ready = |what: &str| {
            for _ in 0..300 {
                if let Some(e) = trouble() {
                    return Err(e);
                }
                if self.state().over {
                    return Err("stopped".into());
                }
                let (result, state, _) = pipeline.state(gst::ClockTime::from_mseconds(100));
                if result.is_ok() && state >= gst::State::Paused {
                    return Ok(());
                }
            }
            Err(format!("{what}: no answer"))
        };
        pipeline.set_state(gst::State::Paused).map_err(|e| trouble().unwrap_or_else(|| e.to_string()))?;
        ready("start")?;
        // (`pitch` answers in played time: a slower song is longer)
        let length = pipeline.query_duration::<gst::ClockTime>().ok_or("no duration")?;
        let total = (length.nseconds() as u128 * RATE as u128 / 1_000_000_000) as u64 * FRAME;
        if at >= total {
            self.state().total = Some(total);
            self.stop();
            return Ok(());
        }
        if at > 0 {
            let place = gst::ClockTime::from_nseconds((at / FRAME) * 1_000_000_000 / RATE);
            pipeline.seek_simple(gst::SeekFlags::FLUSH | gst::SeekFlags::ACCURATE, place).map_err(|e| e.to_string())?;
            ready("seek")?;
        }
        self.state().total = Some(total);
        self.changed.notify_all();
        pipeline.set_state(gst::State::Playing).map_err(|e| e.to_string())?;
        loop {
            // Not too far ahead of the device
            let state = self.changed.wait_while(self.state(), |s| !s.over && s.end() > s.read + AHEAD).unwrap();
            let left = total - state.end();
            if state.over || left == 0 {
                return Ok(());
            }
            drop(state);
            if let Some(sample) = sink.try_pull_sample(gst::ClockTime::from_mseconds(200)) {
                let Some(map) = sample.buffer().and_then(|b| b.map_readable().ok()) else { continue };
                let take = (map.len() as u64).min(left) as usize;
                self.state().bytes.extend(&map[..take]);
            } else if sink.is_eos() {
                // A little shorter than announced: silence up to the end
                self.state().bytes.extend(std::iter::repeat_n(0, left.min(AHEAD) as usize));
            } else if let Some(e) = trouble() {
                return Err(e);
            }
            self.changed.notify_all();
        }
    }
}

/// The song → its effect and its speed → 48 kHz, 16-bit stereo.
fn pipeline(stream: Stream, preset: Preset) -> Result<(gst::Element, gst_app::AppSink), String> {
    gst::init().map_err(|e| e.to_string())?;
    let make = |name: &str| gst::ElementFactory::make(name).build().map_err(|e| e.to_string());
    let pipeline = gst::Pipeline::new();
    let source = gst::ElementFactory::make("uridecodebin").property("uri", "appsrc://").build().map_err(|e| e.to_string())?;
    source.connect("source-setup", false, move |values| {
        let appsrc = values[1].get::<gst::Element>().ok()?.downcast::<gst_app::AppSrc>().ok()?;
        crate::player::feed(&appsrc, stream.clone());
        None
    });
    let effects = Arc::new(Shared::default());
    effects.set(preset);
    let (filter, pitch, _) = crate::player::audio_filter(effects, Arc::default(), Arc::default())?;
    if let Some(pitch) = pitch.filter(|_| preset.speed() != 1.0) {
        // Tempo and notes together, like a record played slower
        pitch.whole(preset.speed());
    }
    let resample = gst::ElementFactory::make("audioresample").property("quality", 10i32).build().map_err(|e| e.to_string())?;
    let convert = make("audioconvert")?;
    let caps = gst::Caps::builder("audio/x-raw").field("format", "S16LE").field("rate", RATE as i32).field("channels", 2).field("layout", "interleaved").build();
    let sink = gst_app::AppSink::builder().caps(&caps).sync(false).max_buffers(16).build();
    let chain = [&filter, &resample, &convert, sink.upcast_ref()];
    pipeline.add(&source).map_err(|e| e.to_string())?;
    pipeline.add_many(chain).map_err(|e| e.to_string())?;
    gst::Element::link_many(chain).map_err(|e| e.to_string())?;
    let entry = filter.static_pad("sink").ok_or("no sink pad")?;
    source.connect_pad_added(move |_, pad| {
        let sound = pad.current_caps().or_else(|| Some(pad.query_caps(None))).is_some_and(|c| c.structure(0).is_some_and(|s| s.name().starts_with("audio/")));
        if sound && !entry.is_linked() {
            let _ = pad.link(&entry);
        }
    });
    Ok((pipeline.upcast(), sink))
}

/// Of `length` bytes of sound.
fn header(length: u64) -> Vec<u8> {
    let size = |n: u64| (n.min(u32::MAX as u64) as u32).to_le_bytes();
    let mut out = Vec::with_capacity(HEADER as usize);
    out.extend(b"RIFF");
    out.extend(size(length + HEADER - 8));
    out.extend(b"WAVEfmt ");
    out.extend(16u32.to_le_bytes());
    out.extend([1, 0, 2, 0]); // PCM, stereo
    out.extend((RATE as u32).to_le_bytes());
    out.extend((SECOND as u32).to_le_bytes());
    out.extend([FRAME as u8, 0, 16, 0]);
    out.extend(b"data");
    out.extend(size(length));
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Where the kicks are, in seconds from `offset`.
    fn kicks(sound: &[u8], offset: u64) -> Vec<f64> {
        let frames: Vec<f32> = sound.as_chunks::<4>().0.iter().map(|f| i16::from_le_bytes([f[0], f[1]]) as f32 / 32768.0).collect();
        let level: Vec<f32> = frames.chunks(480).map(|c| c.iter().fold(0f32, |m, x| m.max(x.abs()))).collect();
        (3..level.len()).filter(|&i| level[i] > 0.25 && level[i - 3..i].iter().all(|l| *l < 0.25)).map(|i| i as f64 / 100.0 + (offset - HEADER) as f64 / SECOND as f64).collect()
    }

    fn read(r: &Rendering, from: u64, length: u64) -> Vec<u8> {
        let size = r.size(from).unwrap();
        let mut out = Vec::new();
        while (out.len() as u64) < length.min(size - from) {
            out.extend(r.read(from + out.len() as u64, 64 * 1024, size).unwrap());
        }
        out.truncate(length as usize);
        out
    }

    /// A 10 kHz note, slowed: still there, and nothing else with it (a steady note: its reverb is the same note).
    #[test]
    fn slowed_keeps_the_treble() {
        let file = std::env::temp_dir().join(format!("miketune-treble-{}.wav", std::process::id()));
        let turn = |hz: f64, i: usize| 2.0 * std::f64::consts::PI * hz * i as f64 / RATE as f64;
        let mut wav = header(6 * SECOND);
        wav.extend((0..6 * RATE as usize).flat_map(|i| [(turn(10_000.0, i).sin() * 16_000.0).round() as i16; 2]).flat_map(i16::to_le_bytes));
        std::fs::write(&file, &wav).unwrap();
        let stream = Stream { url: format!("file://{}", file.display()), size: wav.len() as u64, user_agent: String::new(), available_at: None, live: false, sound: Default::default(), source: None };
        for preset in [Preset::Slowed, Preset::UltraSlowed] {
            let sound = read(&Rendering::new(stream.clone(), preset), HEADER, u64::MAX);
            let left: Vec<f64> = sound.as_chunks::<4>().0.iter().skip(4 * RATE as usize).take(48_000).map(|f| i16::from_le_bytes([f[0], f[1]]) as f64 / 16_000.0).collect();
            let hz = 10_000.0 * preset.speed();
            let part = |f: fn(f64) -> f64| left.iter().enumerate().map(|(i, x)| x * f(turn(hz, i))).sum::<f64>() * 2.0 / left.len() as f64;
            let (c, s) = (part(f64::cos), part(f64::sin));
            let level = 20.0 * c.hypot(s).log10();
            let rest = left.iter().enumerate().map(|(i, x)| (x - c * turn(hz, i).cos() - s * turn(hz, i).sin()).powi(2)).sum::<f64>() / left.len() as f64;
            let dirt = 10.0 * (rest / ((c * c + s * s) / 2.0)).log10();
            println!("{preset:?}: {level:.3} dB, the rest at {dirt:.1} dB");
            assert!(level.abs() < 3.5 && dirt < -65.0, "{preset:?}: {level:.3} dB, the rest at {dirt:.1} dB");
        }
        let _ = std::fs::remove_file(&file);
    }

    /// The whole song, then jumps: the same place gives the same moment, at every speed.
    #[test]
    fn places_are_times() {
        let file = std::env::temp_dir().join(format!("miketune-render-{}.wav", std::process::id()));
        crate::player::kicks(&file);
        let size = std::fs::metadata(&file).unwrap().len();
        let stream = Stream { url: format!("file://{}", file.display()), size, user_agent: String::new(), available_at: None, live: false, sound: Default::default(), source: None };
        for preset in [Preset::Warm, Preset::SpedUp, Preset::Slowed, Preset::UltraSlowed] {
            let r = Rendering::new(stream.clone(), preset);
            let whole = read(&r, 0, u64::MAX);
            let expected = 6.0 / preset.speed();
            assert_eq!(&whole[..4], b"RIFF");
            assert!((whole.len() as f64 / SECOND as f64 - expected).abs() < 0.05, "{preset:?} {}", whole.len());
            let all = kicks(&whole[HEADER as usize..], HEADER);
            println!("{preset:?} {all:?}");
            assert!(all.len() >= 10);
            assert!(all.windows(2).all(|w| (w[1] - w[0] - 0.5 / preset.speed()).abs() < 0.04), "{preset:?} {all:?}");
            drop(r);
            // A device that jumps before anything was made there (at an odd byte too)
            let r = Rendering::new(stream.clone(), preset);
            let from = HEADER + 5 * SECOND / 2;
            let there = kicks(&read(&r, from, 2 * SECOND), from);
            println!("  after a jump {there:?}");
            assert!(there.len() >= 3);
            assert!(there.iter().filter(|t| **t > 2.6).all(|t| all.iter().any(|a| (a - t).abs() < 0.04)), "{preset:?} {there:?} {all:?}");
            let odd = read(&r, from + 2, 1000);
            assert_eq!(odd, read(&r, from, 1002)[2..]);
        }
        let _ = std::fs::remove_file(&file);
    }
}
