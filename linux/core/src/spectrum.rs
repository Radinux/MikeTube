//! What the sound looks like now, for the open player's lights (the Android app's `AudioSpectrum` and
//! `BeatDetector`): the audio thread notes the last seconds of sound and the bass hits; the screen asks for the
//! moment being heard. Nothing is noted while nobody looks.

use std::collections::VecDeque;
use std::f32::consts::PI;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use gstreamer as gst;
use gstreamer::prelude::*;

pub const BANDS: usize = 40;
const N: usize = 1024;
/// ~2.7 s at 48 kHz: more than what waits between here and the speakers.
const RING: usize = 1 << 17;

/// Tells the time (in seconds) of what is heard elsewhere: on a Cast device.
pub type Clock = Arc<dyn Fn() -> f64 + Send + Sync>;

/// The sound going by, between the audio thread and the screen.
pub struct Tap {
    listening: AtomicBool,
    pipeline: Mutex<gst::glib::WeakRef<gst::Element>>,
    /// The time to follow instead of the pipeline's.
    clock: Mutex<Option<Clock>>,
    sound: Mutex<Sound>,
}

struct Sound {
    rate: u32,
    ring: Vec<f32>,
    written: u64,
    /// A sample, the time it's heard at (in the pipeline's time), and the speed of the effect applied later.
    anchor: Option<(u64, f64, f64)>,
    beats: Beats,
}

impl Tap {
    pub fn new() -> Tap {
        Tap {
            listening: AtomicBool::new(false),
            pipeline: Mutex::new(Default::default()),
            clock: Mutex::new(None),
            sound: Mutex::new(Sound { rate: 48_000, ring: Vec::new(), written: 0, anchor: None, beats: Beats::new(48_000) }),
        }
    }

    pub fn attach(&self, pipeline: &gst::Element) {
        *self.pipeline.lock().unwrap() = pipeline.downgrade();
    }

    /// Follows a Cast device, or the local pipeline again.
    pub fn follow(&self, clock: Option<Clock>) {
        *self.clock.lock().unwrap() = clock;
        self.flush();
    }

    pub fn follows(&self, clock: &Clock) -> bool {
        self.clock.lock().unwrap().as_ref().is_some_and(|c| Arc::ptr_eq(c, clock))
    }

    /// Set by the screen that shows the sound.
    pub fn listen(&self, on: bool) {
        if self.listening.swap(on, Ordering::Relaxed) != on && !on {
            self.sound.lock().unwrap().cut();
        }
    }

    pub fn listening(&self) -> bool {
        self.listening.load(Ordering::Relaxed)
    }

    // ------------------------------------------------------------------ audio thread

    pub fn set_rate(&self, rate: u32) {
        let mut sound = self.sound.lock().unwrap();
        if sound.rate != rate {
            sound.rate = rate.max(8_000);
            sound.beats = Beats::new(sound.rate);
            sound.cut();
        }
    }

    /// Another song, or a jump in it.
    pub fn flush(&self) {
        self.sound.lock().unwrap().cut();
    }

    /// Stereo frames as they come, before the effects: where the bass hits.
    pub fn before(&self, stereo: &[f32]) {
        let mut sound = self.sound.lock().unwrap();
        let first = sound.written;
        sound.beats.feed(first, stereo);
    }

    /// The same frames after the effects, heard at `time` (seconds of the pipeline's time) and at `speed`.
    pub fn after(&self, stereo: &[f32], time: Option<f64>, speed: f64) {
        let mut sound = self.sound.lock().unwrap();
        if sound.ring.is_empty() {
            sound.ring = vec![0.0; RING];
        }
        if let Some(time) = time {
            sound.anchor = Some((sound.written, time, speed));
        }
        for frame in stereo.as_chunks::<2>().0 {
            let at = sound.written as usize & (RING - 1);
            sound.ring[at] = (frame[0] + frame[1]) / 2.0;
            sound.written += 1;
        }
    }

    // ------------------------------------------------------------------ screen

    /// The time of what is heard, in seconds.
    fn now(&self) -> Option<f64> {
        if let Some(clock) = &*self.clock.lock().unwrap() {
            return Some(clock());
        }
        let pipeline = self.pipeline.lock().unwrap().upgrade()?;
        let time = pipeline.current_running_time()?;
        Some(time.nseconds() as f64 / 1e9)
    }

    /// The bands (0 to 1, low to high) of what is heard now, and the hardest bass hit since the last call (0: none).
    /// `None`: not known.
    pub fn heard(&self, bands: &mut [f32; BANDS]) -> Option<f32> {
        let now = self.now()?;
        self.sound.lock().unwrap().at(now, bands)
    }
}

impl Default for Tap {
    fn default() -> Self {
        Tap::new()
    }
}

impl Sound {
    fn cut(&mut self) {
        self.anchor = None;
        self.beats.reset();
    }

    fn at(&mut self, now: f64, bands: &mut [f32; BANDS]) -> Option<f32> {
        let (sample, time, speed) = self.anchor?;
        let playhead = sample as f64 + (now - time) * speed * self.rate as f64;
        let playhead = playhead.clamp(0.0, self.written as f64) as u64;
        if playhead < N as u64 || self.written - playhead > (RING - N) as u64 {
            return None;
        }
        let (mut re, mut im) = ([0f32; N], [0f32; N]);
        for (i, re) in re.iter_mut().enumerate() {
            let window = 0.5 - 0.5 * (2.0 * PI * i as f32 / (N - 1) as f32).cos();
            *re = self.ring[(playhead as usize - N + i) & (RING - 1)] * window;
        }
        fft(&mut re, &mut im);
        let bin = self.rate as f32 / N as f32;
        let (low, high) = (40f32, 16_000f32.min(self.rate as f32 / 2.0));
        for (b, out) in bands.iter_mut().enumerate() {
            let edge = |b: usize| low * (high / low).powf(b as f32 / BANDS as f32) / bin;
            let from = (edge(b) as usize).clamp(1, N / 2 - 1);
            let to = (edge(b + 1) as usize).clamp(from, N / 2 - 1);
            let peak = (from..=to).map(|k| re[k].hypot(im[k])).fold(0.0, f32::max);
            // From [-60 dB, 0 dB] to [0, 1]; the highs, weaker, raised a little
            let db = 20.0 * (peak / (N as f32 / 4.0) + 1e-9).log10() + 6.0 * b as f32 / BANDS as f32;
            *out = ((db + 60.0) / 60.0).clamp(0.0, 1.0);
        }
        Some(self.beats.take(playhead))
    }
}

/// In place, `N` a power of two.
fn fft(re: &mut [f32; N], im: &mut [f32; N]) {
    let mut j = 0;
    for i in 1..N {
        let mut bit = N >> 1;
        while j & bit != 0 {
            j ^= bit;
            bit >>= 1;
        }
        j ^= bit;
        if i < j {
            re.swap(i, j);
            im.swap(i, j);
        }
    }
    let mut len = 2;
    while len <= N {
        let (wi, wr) = (-2.0 * PI / len as f32).sin_cos();
        for i in (0..N).step_by(len) {
            let (mut cr, mut ci) = (1f32, 0f32);
            for a in i..i + len / 2 {
                let b = a + len / 2;
                let (tr, ti) = (re[b] * cr - im[b] * ci, re[b] * ci + im[b] * cr);
                (re[b], im[b]) = (re[a] - tr, im[a] - ti);
                re[a] += tr;
                im[a] += ti;
                (cr, ci) = (cr * wr - ci * wi, cr * wi + ci * wr);
            }
        }
        len <<= 1;
    }
}

/// ~5 ms: how precisely a hit is dated.
const HOP: u32 = 256;
/// The level is measured on ~27 ms (a period of a 40 Hz bass), and compared to its lowest 32 to 48 ms before.
const WINDOW: usize = 5;
const BACK: usize = 10;
const MIN_RISE_DB: f32 = 4.0;
const SILENCE_DB: f32 = -50.0;

/// The bass hits: a sudden rise of what's below 150 Hz, clearly more than usual over the last second.
struct Beats {
    rate: f32,
    filter: [f32; 5],
    memory: [f32; 4],
    energy: f32,
    count: u32,
    energies: VecDeque<f32>,
    history: VecDeque<f32>,
    usual: f32,
    deviation: f32,
    last: Option<u64>,
    /// The level of the song's hardest hits, slowly going down.
    peak: f32,
    /// The hit still rising: until when it's followed, its highest level and rise.
    pending: Option<(u64, f32, f32)>,
    /// The hits found: where, and how hard (0.2 to 1).
    found: VecDeque<(u64, f32)>,
}

impl Beats {
    fn new(rate: u32) -> Beats {
        let w = 2.0 * PI * 150.0 / rate as f32;
        let alpha = w.sin() / (2.0 * std::f32::consts::FRAC_1_SQRT_2);
        let (a0, c) = (1.0 + alpha, w.cos());
        let filter = [(1.0 - c) / 2.0 / a0, (1.0 - c) / a0, (1.0 - c) / 2.0 / a0, -2.0 * c / a0, (1.0 - alpha) / a0];
        let mut beats = Beats {
            rate: rate as f32,
            filter,
            memory: [0.0; 4],
            energy: 0.0,
            count: 0,
            energies: VecDeque::new(),
            history: VecDeque::new(),
            usual: 0.0,
            deviation: 1.0,
            last: None,
            peak: -100.0,
            pending: None,
            found: VecDeque::new(),
        };
        beats.reset();
        beats
    }

    fn reset(&mut self) {
        self.memory = [0.0; 4];
        self.energy = 0.0;
        self.count = 0;
        self.energies = VecDeque::from([0.0; WINDOW]);
        self.history = VecDeque::from([-100.0; BACK]);
        self.last = None;
        self.pending = None;
        self.found.clear();
    }

    fn feed(&mut self, first: u64, stereo: &[f32]) {
        let [b0, b1, b2, a1, a2] = self.filter;
        for (i, frame) in stereo.as_chunks::<2>().0.iter().enumerate() {
            let x = (frame[0] + frame[1]) / 2.0;
            let [x1, x2, y1, y2] = self.memory;
            let y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
            self.memory = [x, x1, y, y1];
            self.energy += y * y;
            self.count += 1;
            if self.count == HOP {
                self.hop(first + i as u64);
                self.energy = 0.0;
                self.count = 0;
            }
        }
    }

    fn hop(&mut self, at: u64) {
        self.energies.pop_front();
        self.energies.push_back(self.energy);
        let level = 10.0 * (self.energies.iter().sum::<f32>() / (WINDOW as f32 * HOP as f32) + 1e-10).log10();
        let low = self.history.iter().take(4).copied().fold(f32::MAX, f32::min);
        self.history.pop_front();
        self.history.push_back(level);
        let rise = (level - low).max(0.0);
        let loud = level > SILENCE_DB;
        if let Some((until, top, steepest)) = &mut self.pending {
            // The hit found just before still rises: so does its strength
            if at <= *until {
                *top = top.max(level);
                *steepest = steepest.max(rise);
                let hard = strength(self.peak, *top, *steepest);
                if let Some(found) = self.found.back_mut() {
                    found.1 = hard;
                }
            } else {
                self.peak = self.peak.max(*top);
                self.pending = None;
            }
        }
        // (not two hits in 100 ms)
        let ready = self.last.is_none_or(|last| (at - last) as f32 > self.rate * 0.1);
        if rise > (self.usual + 2.5 * self.deviation).max(MIN_RISE_DB) && loud && ready {
            self.last = Some(at);
            self.pending = Some((at + (self.rate * 0.04) as u64, level, rise));
            self.found.push_back((at, strength(self.peak, level, rise)));
            if self.found.len() > 64 {
                self.found.pop_front();
            }
        }
        let step = HOP as f32 / self.rate;
        self.peak = (self.peak - 4.0 * step).max(if loud { level - 6.0 } else { -100.0 });
        if loud {
            self.usual += (rise - self.usual) * step;
            self.deviation += ((rise - self.usual).abs() - self.deviation) * step;
        }
    }

    /// The hardest hit passed by `playhead` (the ones far behind don't count).
    fn take(&mut self, playhead: u64) -> f32 {
        let mut best = 0f32;
        while let Some((at, hard)) = self.found.front().copied().filter(|(at, _)| *at <= playhead) {
            if (playhead - at) as f32 <= self.rate / 4.0 {
                best = best.max(hard);
            }
            self.found.pop_front();
        }
        best
    }
}

/// Half how sudden the hit is, half how loud compared to the hardest ones of the song.
fn strength(peak: f32, level: f32, rise: f32) -> f32 {
    let attack = ((rise - MIN_RISE_DB) / 10.0).clamp(0.0, 1.0);
    let power = (1.0 - (peak.max(level) - level) / 12.0).clamp(0.0, 1.0);
    (0.2 + 0.4 * attack + 0.4 * power).clamp(0.2, 1.0)
}

#[cfg(test)]
mod tests {
    use super::*;

    const RATE: usize = 48_000;

    fn stereo(samples: impl Iterator<Item = f32>) -> Vec<f32> {
        samples.flat_map(|x| [x, x]).collect()
    }

    #[test]
    fn a_tone_lights_its_band() {
        // (at 100 Hz, several bands share a bin of 47 Hz)
        for (hz, expected, near) in [(100.0, 6, 2), (1000.0, 21, 1), (8000.0, 35, 1)] {
            let tap = Tap::new();
            let tone = stereo((0..RATE).map(|i| 0.5 * (2.0 * PI * hz * i as f32 / RATE as f32).sin()));
            tap.after(&tone, Some(0.0), 1.0);
            let mut bands = [0.0; BANDS];
            tap.sound.lock().unwrap().at(0.5, &mut bands).unwrap();
            let top = (0..BANDS).max_by(|a, b| bands[*a].total_cmp(&bands[*b])).unwrap();
            assert!(top.abs_diff(expected) <= near, "{hz} Hz: band {top}, {bands:?}");
            assert!(bands[top] > 0.8);
        }
    }

    #[test]
    fn kicks_are_found_when_heard() {
        let tap = Tap::new();
        // A 60 Hz kick every half second over a soft held bass
        let song = stereo((0..RATE * 4).map(|i| {
            let since = (i % (RATE / 2)) as f32 / RATE as f32;
            0.03 * (2.0 * PI * 80.0 * i as f32 / RATE as f32).sin() + 0.8 * (-since * 18.0).exp() * (2.0 * PI * 60.0 * since).sin()
        }));
        let mut bands = [0.0; BANDS];
        let mut hits = Vec::new();
        for (n, chunk) in song.chunks(2 * 1024).enumerate() {
            tap.before(chunk);
            tap.after(chunk, Some(n as f64 * 1024.0 / RATE as f64), 1.0);
            // The screen, 100 ms behind
            let now = (n + 1) as f64 * 1024.0 / RATE as f64 - 0.1;
            if let Some(hit) = tap.sound.lock().unwrap().at(now, &mut bands)
                && hit > 0.0
            {
                hits.push(now);
            }
        }
        assert!((7..=8).contains(&hits.len()), "{hits:?}");
        for hit in &hits {
            let off = (hit + 0.25) % 0.5 - 0.25;
            assert!((-0.01..0.07).contains(&off), "{hit}");
        }
    }

    /// The pipeline's clock gives the moment heard: a real pipeline, no sound out.
    #[test]
    fn follows_the_pipeline() {
        gst::init().unwrap();
        let pipeline = gst::parse::launch("audiotestsrc samplesperbuffer=1024 ! audio/x-raw,format=F32LE,channels=2,rate=48000 ! fakesink name=out sync=true").unwrap();
        let tap = std::sync::Arc::new(Tap::new());
        tap.attach(&pipeline);
        let bin = pipeline.clone().downcast::<gst::Bin>().unwrap();
        let noted = tap.clone();
        bin.by_name("out").unwrap().static_pad("sink").unwrap().add_probe(gst::PadProbeType::BUFFER, move |_, info| {
            if let Some(gst::PadProbeData::Buffer(buffer)) = &info.data {
                let map = buffer.map_readable().unwrap();
                let samples: Vec<f32> = map.as_chunks::<4>().0.iter().map(|b| f32::from_le_bytes(*b)).collect();
                noted.after(&samples, buffer.pts().map(|t| t.nseconds() as f64 / 1e9), 1.0);
            }
            gst::PadProbeReturn::Ok
        });
        pipeline.set_state(gst::State::Playing).unwrap();
        std::thread::sleep(std::time::Duration::from_millis(500));
        let mut bands = [0.0; BANDS];
        let heard = tap.heard(&mut bands);
        let now = tap.now().unwrap();
        pipeline.set_state(gst::State::Null).unwrap();
        assert!((0.3..0.7).contains(&now), "{now}");
        assert!(heard.is_some() && bands.iter().any(|b| *b > 0.8));
    }
}
