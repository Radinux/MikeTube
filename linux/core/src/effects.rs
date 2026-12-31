//! The music's audio effects, ported from the Android app's `AudioEffects.kt` (same presets, same numbers): computed
//! here on the decoded sound, so they sound the same everywhere. A preset's `speed` changes speed AND pitch (like a
//! record played slower); the player applies it ([`crate::Player`]). The rest is the [`Chain`], run by the
//! [`Processor`] on stereo frames, with a 2 s crossfade when the preset changes during a song.

use std::f64::consts::PI;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Preset {
    #[default]
    Normal,
    Slowed,
    UltraSlowed,
    SpedUp,
    Nightcore,
    Spatial,
    EightD,
    BassBoost,
    DeepBass,
    XstrmBass,
    Crispy,
    VBalance,
    Vocal,
    Warm,
    Wide,
    Muffled,
    OldRadio,
    LoFi,
}

impl Preset {
    pub const ALL: [Preset; 18] = [
        Preset::Normal,
        Preset::Slowed,
        Preset::UltraSlowed,
        Preset::SpedUp,
        Preset::Nightcore,
        Preset::Spatial,
        Preset::EightD,
        Preset::BassBoost,
        Preset::DeepBass,
        Preset::XstrmBass,
        Preset::Crispy,
        Preset::VBalance,
        Preset::Vocal,
        Preset::Warm,
        Preset::Wide,
        Preset::Muffled,
        Preset::OldRadio,
        Preset::LoFi,
    ];

    /// The Android ids.
    pub fn id(self) -> &'static str {
        match self {
            Preset::Normal => "normal",
            Preset::Slowed => "slowed",
            Preset::UltraSlowed => "ultra_slowed",
            Preset::SpedUp => "sped_up",
            Preset::Nightcore => "nightcore",
            Preset::Spatial => "spatial",
            Preset::EightD => "8d",
            Preset::BassBoost => "bass_boost",
            Preset::DeepBass => "deep_bass",
            Preset::XstrmBass => "xstrm_bass",
            Preset::Crispy => "crispy",
            Preset::VBalance => "v_balance",
            Preset::Vocal => "vocal",
            Preset::Warm => "warm",
            Preset::Wide => "wide",
            Preset::Muffled => "muffled",
            Preset::OldRadio => "old_radio",
            Preset::LoFi => "lofi",
        }
    }

    pub fn of(id: &str) -> Preset {
        if id == "ultra_bass" {
            return Preset::DeepBass;
        }
        Preset::ALL.into_iter().find(|p| p.id() == id).unwrap_or_default()
    }

    /// Speed and pitch together.
    pub fn speed(self) -> f64 {
        match self {
            // Measured on a song and its two official versions: these speeds, and no EQ (see TECHNICAL-NOTES.md)
            Preset::Slowed => 0.9,
            Preset::UltraSlowed => 0.7,
            Preset::SpedUp => 1.18,
            Preset::Nightcore => 1.24,
            Preset::LoFi => 0.96,
            _ => 1.0,
        }
    }

    fn index(self) -> usize {
        Preset::ALL.iter().position(|p| *p == self).unwrap_or(0)
    }

    pub fn from_index(i: usize) -> Preset {
        Preset::ALL.get(i).copied().unwrap_or_default()
    }
}

/// A second-order filter (RBJ formulas), transposed direct form II.
#[derive(Clone)]
struct Biquad {
    b0: f32,
    b1: f32,
    b2: f32,
    a1: f32,
    a2: f32,
    z1: f32,
    z2: f32,
}

impl Biquad {
    fn make(b0: f64, b1: f64, b2: f64, a0: f64, a1: f64, a2: f64) -> Biquad {
        Biquad { b0: (b0 / a0) as f32, b1: (b1 / a0) as f32, b2: (b2 / a0) as f32, a1: (a1 / a0) as f32, a2: (a2 / a0) as f32, z1: 0.0, z2: 0.0 }
    }

    fn w(fs: u32, f: f64) -> f64 {
        2.0 * PI * f.min(fs as f64 * 0.45) / fs as f64
    }

    fn process(&mut self, x: f32) -> f32 {
        let y = self.b0 * x + self.z1;
        self.z1 = self.b1 * x - self.a1 * y + self.z2;
        self.z2 = self.b2 * x - self.a2 * y;
        y
    }

    fn reset(&mut self) {
        self.z1 = 0.0;
        self.z2 = 0.0;
    }

    fn low_pass(fs: u32, f: f64, q: f64) -> Biquad {
        let w = Self::w(fs, f);
        let (a, c) = (w.sin() / (2.0 * q), w.cos());
        Self::make((1.0 - c) / 2.0, 1.0 - c, (1.0 - c) / 2.0, 1.0 + a, -2.0 * c, 1.0 - a)
    }

    fn high_pass(fs: u32, f: f64, q: f64) -> Biquad {
        let w = Self::w(fs, f);
        let (a, c) = (w.sin() / (2.0 * q), w.cos());
        Self::make((1.0 + c) / 2.0, -(1.0 + c), (1.0 + c) / 2.0, 1.0 + a, -2.0 * c, 1.0 - a)
    }

    fn peak(fs: u32, f: f64, gain_db: f64, q: f64) -> Biquad {
        let w = Self::w(fs, f);
        let (a, c, g) = (w.sin() / (2.0 * q), w.cos(), 10f64.powf(gain_db / 40.0));
        Self::make(1.0 + a * g, -2.0 * c, 1.0 - a * g, 1.0 + a / g, -2.0 * c, 1.0 - a / g)
    }

    fn low_shelf(fs: u32, f: f64, gain_db: f64) -> Biquad {
        let w = Self::w(fs, f);
        let (c, g) = (w.cos(), 10f64.powf(gain_db / 40.0));
        let s = 2.0 * g.sqrt() * (w.sin() / 2.0 * 2f64.sqrt());
        Self::make(
            g * ((g + 1.0) - (g - 1.0) * c + s),
            2.0 * g * ((g - 1.0) - (g + 1.0) * c),
            g * ((g + 1.0) - (g - 1.0) * c - s),
            (g + 1.0) + (g - 1.0) * c + s,
            -2.0 * ((g - 1.0) + (g + 1.0) * c),
            (g + 1.0) + (g - 1.0) * c - s,
        )
    }

    fn high_shelf(fs: u32, f: f64, gain_db: f64) -> Biquad {
        let w = Self::w(fs, f);
        let (c, g) = (w.cos(), 10f64.powf(gain_db / 40.0));
        let s = 2.0 * g.sqrt() * (w.sin() / 2.0 * 2f64.sqrt());
        Self::make(
            g * ((g + 1.0) + (g - 1.0) * c + s),
            -2.0 * g * ((g - 1.0) + (g + 1.0) * c),
            g * ((g + 1.0) + (g - 1.0) * c - s),
            (g + 1.0) - (g - 1.0) * c + s,
            2.0 * ((g - 1.0) - (g + 1.0) * c),
            (g + 1.0) - (g - 1.0) * c - s,
        )
    }

    fn lp(fs: u32, f: f64) -> Biquad {
        Self::low_pass(fs, f, std::f64::consts::FRAC_1_SQRT_2)
    }

    fn hp(fs: u32, f: f64) -> Biquad {
        Self::high_pass(fs, f, std::f64::consts::FRAC_1_SQRT_2)
    }

    /// 24 dB/octave: two Butterworth filters in a row.
    fn low_pass24(fs: u32, f: f64) -> Vec<Biquad> {
        vec![Self::low_pass(fs, f, 0.5412), Self::low_pass(fs, f, 1.3066)]
    }

    fn high_pass24(fs: u32, f: f64) -> Vec<Biquad> {
        vec![Self::high_pass(fs, f, 0.5412), Self::high_pass(fs, f, 1.3066)]
    }

    /// 48 dB/octave: four Butterworth filters in a row (order 8).
    fn high_pass48(fs: u32, f: f64) -> Vec<Biquad> {
        [0.5098, 0.6013, 0.9000, 2.5629].into_iter().map(|q| Self::high_pass(fs, f, q)).collect()
    }
}

fn run(filters: &mut [Biquad], mut x: f32) -> f32 {
    for f in filters {
        x = f.process(x);
    }
    x
}

fn reset_all(filters: &mut [Biquad]) {
    filters.iter_mut().for_each(Biquad::reset);
}

fn rate(fs: u32, seconds: f64) -> f32 {
    (1.0 - (-1.0 / (seconds * fs as f64)).exp()) as f32
}

/// A delay line (in samples), read with linear interpolation.
struct Delay {
    buffer: Vec<f32>,
    index: usize,
}

impl Delay {
    fn new(size: usize) -> Delay {
        Delay { buffer: vec![0.0; size.max(2)], index: 0 }
    }

    fn push(&mut self, x: f32) {
        self.buffer[self.index] = x;
        self.index = (self.index + 1) % self.buffer.len();
    }

    /// The sample of `delay` samples ago (≥ 1).
    fn read(&self, delay: f32) -> f32 {
        let n = self.buffer.len();
        let d = delay.clamp(1.0, (n - 1) as f32);
        let i = d as usize;
        let frac = d - i as f32;
        let a = self.buffer[(self.index + 2 * n - i) % n];
        let b = self.buffer[(self.index + 2 * n - i - 1) % n];
        a + (b - a) * frac
    }

    fn reset(&mut self) {
        self.buffer.fill(0.0);
    }
}

/// A Freeverb-like reverb (8 combs + 4 all-passes a side), set by its length.
struct Reverb {
    combs_l: Vec<Comb>,
    combs_r: Vec<Comb>,
    all_l: Vec<AllPass>,
    all_r: Vec<AllPass>,
    input: Biquad,
    wet: f32,
}

const COMBS: [usize; 8] = [1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617];
const ALLPASS: [usize; 4] = [556, 441, 341, 225];
const SPREAD: usize = 23;
const DAMP: f32 = 0.3;

impl Reverb {
    fn new(fs: u32, decay: f64, wet: f32, high_pass: f64) -> Reverb {
        let scale = fs as f64 / 44100.0;
        let sized = |n: usize| (n as f64 * scale) as usize;
        Reverb {
            combs_l: COMBS.iter().map(|&n| Comb::new(sized(n), decay, fs)).collect(),
            combs_r: COMBS.iter().map(|&n| Comb::new(sized(n + SPREAD), decay, fs)).collect(),
            all_l: ALLPASS.iter().map(|&n| AllPass::new(sized(n))).collect(),
            all_r: ALLPASS.iter().map(|&n| AllPass::new(sized(n + SPREAD))).collect(),
            input: Biquad::hp(fs, high_pass),
            wet,
        }
    }

    fn process(&mut self, frame: &mut [f32; 2]) {
        let input = self.input.process((frame[0] + frame[1]) * 0.015);
        let mut l: f32 = self.combs_l.iter_mut().map(|c| c.process(input)).sum();
        let mut r: f32 = self.combs_r.iter_mut().map(|c| c.process(input)).sum();
        for a in &mut self.all_l {
            l = a.process(l);
        }
        for a in &mut self.all_r {
            r = a.process(r);
        }
        // The dry sound goes down a little by the reverb's share, which comes back at about the same level
        frame[0] = frame[0] * (1.0 - self.wet * 0.5) + l * 3.0 * self.wet;
        frame[1] = frame[1] * (1.0 - self.wet * 0.5) + r * 3.0 * self.wet;
    }

    fn reset(&mut self) {
        self.input.reset();
        self.combs_l.iter_mut().chain(self.combs_r.iter_mut()).for_each(Comb::reset);
        self.all_l.iter_mut().chain(self.all_r.iter_mut()).for_each(AllPass::reset);
    }
}

struct Comb {
    buffer: Vec<f32>,
    index: usize,
    store: f32,
    feedback: f32,
}

impl Comb {
    fn new(size: usize, decay: f64, fs: u32) -> Comb {
        let size = size.max(1);
        // The feedback that gives a reverb time (−60 dB) of `decay` seconds
        let feedback = (10f64.powf(-3.0 * size as f64 / (fs as f64 * decay)) as f32).min(0.98);
        Comb { buffer: vec![0.0; size], index: 0, store: 0.0, feedback }
    }

    fn process(&mut self, x: f32) -> f32 {
        let out = self.buffer[self.index];
        self.store = out * (1.0 - DAMP) + self.store * DAMP;
        self.buffer[self.index] = x + self.store * self.feedback;
        self.index = (self.index + 1) % self.buffer.len();
        out
    }

    fn reset(&mut self) {
        self.buffer.fill(0.0);
        self.store = 0.0;
    }
}

struct AllPass {
    buffer: Vec<f32>,
    index: usize,
}

impl AllPass {
    fn new(size: usize) -> AllPass {
        AllPass { buffer: vec![0.0; size.max(1)], index: 0 }
    }

    fn process(&mut self, x: f32) -> f32 {
        let delayed = self.buffer[self.index];
        self.buffer[self.index] = x + delayed * 0.5;
        self.index = (self.index + 1) % self.buffer.len();
        delayed - x
    }

    fn reset(&mut self) {
        self.buffer.fill(0.0);
    }
}

/// A look-ahead limiter: it sees peaks 5 ms before they go out and lowers the volume smoothly just before, then
/// raises it back in ~40 ms. Nothing goes over −0.3 dBFS, and the shape of the sound isn't crushed. Both sides go
/// down together. The sound comes out 5 ms late.
struct Limiter {
    size: usize,
    delay_l: Vec<f32>,
    delay_r: Vec<f32>,
    pos: usize,
    // The sliding minimum: a queue of (gain, frame number) with rising gains
    queue_gain: Vec<f32>,
    queue_at: Vec<u64>,
    head: usize,
    count: usize,
    at: u64,
    release: f32,
    envelope: f32,
    window: Vec<f32>,
    window_pos: usize,
    sum: f64,
}

const CEILING: f32 = 0.966; // −0.3 dBFS

impl Limiter {
    fn new(fs: u32) -> Limiter {
        let size = ((fs as f64 * 0.005) as usize).max(8);
        Limiter {
            size,
            delay_l: vec![0.0; size],
            delay_r: vec![0.0; size],
            pos: 0,
            queue_gain: vec![0.0; size],
            queue_at: vec![0; size],
            head: 0,
            count: 0,
            at: 0,
            release: rate(fs, 0.040),
            envelope: 1.0,
            window: vec![1.0; size],
            window_pos: 0,
            sum: size as f64,
        }
    }

    fn process(&mut self, frame: &mut [f32; 2]) {
        let size = self.size;
        let peak = frame[0].abs().max(frame[1].abs());
        let wanted = if peak > CEILING { CEILING / peak } else { 1.0 };
        if self.count > 0 && self.queue_at[self.head] + size as u64 <= self.at {
            self.head = (self.head + 1) % size;
            self.count -= 1;
        }
        while self.count > 0 && self.queue_gain[(self.head + self.count - 1) % size] >= wanted {
            self.count -= 1;
        }
        let tail = (self.head + self.count) % size;
        self.queue_gain[tail] = wanted;
        self.queue_at[tail] = self.at;
        self.count += 1;
        self.at += 1;
        let lowest = self.queue_gain[self.head];
        self.envelope = lowest.min(self.envelope + (1.0 - self.envelope) * self.release);
        self.sum += (self.envelope - self.window[self.window_pos]) as f64;
        self.window[self.window_pos] = self.envelope;
        self.window_pos = (self.window_pos + 1) % size;
        let gain = ((self.sum / size as f64) as f32).clamp(0.0, 1.0);

        self.delay_l[self.pos] = frame[0];
        self.delay_r[self.pos] = frame[1];
        self.pos = (self.pos + 1) % size;
        frame[0] = (self.delay_l[self.pos] * gain).clamp(-CEILING, CEILING);
        frame[1] = (self.delay_r[self.pos] * gain).clamp(-CEILING, CEILING);
    }

    fn reset(&mut self) {
        self.delay_l.fill(0.0);
        self.delay_r.fill(0.0);
        self.window.fill(1.0);
        self.sum = self.size as f64;
        self.envelope = 1.0;
        self.head = 0;
        self.count = 0;
    }
}

/// Bass harmonics: the very low end goes through a soft saturation (odd harmonics) and a square (even ones); only
/// the harmonics are kept and added, so small speakers still let the note be heard.
struct BassHarmonics {
    low_l: Vec<Biquad>,
    low_r: Vec<Biquad>,
    band_l: Vec<Biquad>,
    band_r: Vec<Biquad>,
    drive: f32,
    odd: f32,
    even: f32,
}

impl BassHarmonics {
    #[allow(clippy::too_many_arguments)]
    fn new(fs: u32, below: f64, from: f64, to: f64, drive: f32, odd: f32, even: f32) -> BassHarmonics {
        let band = vec![Biquad::hp(fs, from), Biquad::hp(fs, from), Biquad::lp(fs, to)];
        BassHarmonics { low_l: Biquad::low_pass24(fs, below), low_r: Biquad::low_pass24(fs, below), band_r: band.clone(), band_l: band, drive, odd, even }
    }

    fn process(&mut self, frame: &mut [f32; 2]) {
        let (drive, odd, even) = (self.drive, self.odd, self.even);
        let side = |x: f32, low: &mut [Biquad], band: &mut [Biquad]| {
            let sub = run(low, x);
            let h = ((sub * drive).tanh() / drive - sub) * odd + sub * sub * even;
            run(band, h)
        };
        frame[0] += side(frame[0], &mut self.low_l, &mut self.band_l);
        frame[1] += side(frame[1], &mut self.low_r, &mut self.band_r);
    }

    fn reset(&mut self) {
        for f in [&mut self.low_l, &mut self.low_r, &mut self.band_l, &mut self.band_r] {
            reset_all(f);
        }
    }
}

/// The bass "slam": the band under `below` Hz is swollen by `gain` when weak and squashed toward `cap` when strong.
struct BassSlam {
    low_l: Biquad,
    low_r: Biquad,
    gain: f32,
    cap: f32,
}

impl BassSlam {
    fn process(&mut self, frame: &mut [f32; 2]) {
        let l = self.low_l.process(frame[0]);
        let r = self.low_r.process(frame[1]);
        frame[0] += self.cap * (l * self.gain / self.cap).tanh() - l;
        frame[1] += self.cap * (r * self.gain / self.cap).tanh() - r;
    }

    fn reset(&mut self) {
        self.low_l.reset();
        self.low_r.reset();
    }
}

/// The bass ducks the rest: when the bass (under the crossover) hits, everything above goes down, up to `depth_db`
/// when it reaches `full`, and comes back in ~150 ms.
struct BassDucker {
    low_l: Vec<Biquad>,
    low_r: Vec<Biquad>,
    attack: f32,
    release: f32,
    envelope: f32,
    depth_db: f32,
    full: f32,
}

impl BassDucker {
    fn new(fs: u32, crossover: f64, depth_db: f32, full: f32) -> BassDucker {
        BassDucker {
            low_l: Biquad::low_pass24(fs, crossover),
            low_r: Biquad::low_pass24(fs, crossover),
            attack: rate(fs, 0.004),
            release: rate(fs, 0.150),
            envelope: 0.0,
            depth_db,
            full,
        }
    }

    fn process(&mut self, frame: &mut [f32; 2]) {
        let l = run(&mut self.low_l, frame[0]);
        let r = run(&mut self.low_r, frame[1]);
        let level = l.abs().max(r.abs());
        self.envelope += (level - self.envelope) * if level > self.envelope { self.attack } else { self.release };
        let amount = (self.envelope / self.full).clamp(0.0, 1.0);
        let gain = 10f64.powf(-(self.depth_db * amount) as f64 / 20.0) as f32;
        // The top = what isn't the bass; only it goes down
        frame[0] = l + (frame[0] - l) * gain;
        frame[1] = r + (frame[1] - r) * gain;
    }

    fn reset(&mut self) {
        reset_all(&mut self.low_l);
        reset_all(&mut self.low_r);
        self.envelope = 0.0;
    }
}

/// The octave below: the bass (50–110 Hz) is followed, and a note an octave lower is made and added (a sign that
/// flips at each rising zero crossing gives a square wave at half the frequency, smoothed into a deep sine).
struct SubOctave {
    band: Vec<Biquad>,
    smooth: Vec<Biquad>,
    attack: f32,
    release: f32,
    envelope: f32,
    previous: f32,
    sign: f32,
    mix: f32,
}

impl SubOctave {
    fn new(fs: u32, mix: f32) -> SubOctave {
        let mut band = Biquad::high_pass24(fs, 50.0);
        band.extend(Biquad::low_pass24(fs, 110.0));
        let mut smooth = Biquad::low_pass24(fs, 55.0);
        smooth.push(Biquad::lp(fs, 55.0));
        SubOctave { band, smooth, attack: rate(fs, 0.002), release: rate(fs, 0.030), envelope: 0.0, previous: 0.0, sign: 1.0, mix }
    }

    fn process(&mut self, frame: &mut [f32; 2]) {
        let b = run(&mut self.band, (frame[0] + frame[1]) * 0.5);
        let level = b.abs();
        self.envelope += (level - self.envelope) * if level > self.envelope { self.attack } else { self.release };
        // A rising zero crossing (and enough bass: no flips on a hiss)
        if self.previous < 0.0 && b >= 0.0 && self.envelope > 1e-4 {
            self.sign = -self.sign;
        }
        self.previous = b;
        let sub = run(&mut self.smooth, self.sign * self.envelope);
        frame[0] += sub * self.mix;
        frame[1] += sub * self.mix;
    }

    fn reset(&mut self) {
        reset_all(&mut self.band);
        reset_all(&mut self.smooth);
        self.envelope = 0.0;
        self.previous = 0.0;
        self.sign = 1.0;
    }
}

/// Haas crossfeed (15 ms): each side gets the other one late, softened around 6 kHz.
struct Haas {
    delay: f32,
    from_l: Delay,
    from_r: Delay,
    notch_l: Biquad,
    notch_r: Biquad,
}

impl Haas {
    fn new(fs: u32) -> Haas {
        let line = (fs as f64 * 0.02) as usize;
        Haas { delay: fs as f32 * 0.015, from_l: Delay::new(line), from_r: Delay::new(line), notch_l: Biquad::peak(fs, 6_000.0, -3.0, 1.0), notch_r: Biquad::peak(fs, 6_000.0, -3.0, 1.0) }
    }

    fn process(&mut self, frame: &mut [f32; 2]) {
        self.from_l.push(frame[0]);
        self.from_r.push(frame[1]);
        let to_l = self.notch_l.process(self.from_r.read(self.delay));
        let to_r = self.notch_r.process(self.from_l.read(self.delay));
        frame[0] = frame[0] * 0.85 + to_l * 0.3;
        frame[1] = frame[1] * 0.85 + to_r * 0.3;
    }

    fn reset(&mut self) {
        self.from_l.reset();
        self.from_r.reset();
        self.notch_l.reset();
        self.notch_r.reset();
    }
}

/// Early reflections: a few very close echoes (7 to 41 ms), weaker and weaker, alternating sides.
struct Early {
    line: Delay,
    taps: [f32; 6],
}

const EARLY_GAINS: [f32; 6] = [0.18, 0.14, 0.11, 0.08, 0.06, 0.045];

impl Early {
    fn new(fs: u32) -> Early {
        let taps = [0.007, 0.013, 0.019, 0.027, 0.034, 0.041].map(|t: f32| t * fs as f32);
        Early { line: Delay::new((fs as f64 * 0.05) as usize), taps }
    }

    fn process(&mut self, frame: &mut [f32; 2]) {
        self.line.push((frame[0] + frame[1]) * 0.5);
        let (mut l, mut r) = (0.0, 0.0);
        for (i, tap) in self.taps.iter().enumerate() {
            let v = self.line.read(*tap) * EARLY_GAINS[i];
            if i % 2 == 0 {
                l += v;
            } else {
                r += v;
            }
        }
        frame[0] += l;
        frame[1] += r;
    }

    fn reset(&mut self) {
        self.line.reset();
    }
}

/// 8D: the sound goes around the head (a turn in 7 s), the bass stays in the middle; the far ear also gets the
/// sound a little later (up to 0.65 ms).
struct AutoPan {
    low_l: Biquad,
    low_r: Biquad,
    line_l: Delay,
    line_r: Delay,
    ear_gap: f32,
    phase: f64,
    step: f64,
}

impl AutoPan {
    fn new(fs: u32) -> AutoPan {
        AutoPan {
            low_l: Biquad::lp(fs, 150.0),
            low_r: Biquad::lp(fs, 150.0),
            line_l: Delay::new((fs as f64 * 0.002) as usize),
            line_r: Delay::new((fs as f64 * 0.002) as usize),
            ear_gap: fs as f32 * 0.00065,
            phase: 0.0,
            step: 2.0 * PI / (7.0 * fs as f64),
        }
    }

    fn process(&mut self, frame: &mut [f32; 2]) {
        let ll = self.low_l.process(frame[0]);
        let lr = self.low_r.process(frame[1]);
        let low = (ll + lr) * 0.5;
        let (high_l, high_r) = (frame[0] - ll, frame[1] - lr);
        // Constant-power panning: in the middle, each side keeps its level
        let p = self.phase.sin();
        self.phase += self.step;
        if self.phase > 2.0 * PI {
            self.phase -= 2.0 * PI;
        }
        let angle = (p + 1.0) * PI / 4.0;
        let gl = (angle.cos() * 2f64.sqrt()) as f32;
        let gr = (angle.sin() * 2f64.sqrt()) as f32;
        self.line_l.push(high_l);
        self.line_r.push(high_r);
        let side = p as f32; // +1: all right (the left is late), −1: all left
        frame[0] = low + self.line_l.read(1.0 + self.ear_gap * side.max(0.0)) * gl;
        frame[1] = low + self.line_r.read(1.0 + self.ear_gap * (-side).max(0.0)) * gr;
    }

    fn reset(&mut self) {
        self.low_l.reset();
        self.low_r.reset();
        self.line_l.reset();
        self.line_r.reset();
    }
}

/// Old radio: a light hiss (pink noise at −38 dB) and a small wow (±0.2 % of pitch).
struct Radio {
    line: Delay,
    phase: f64,
    step: f64,
    depth: f32,
    base: f32,
    seed: u32,
    b: [f32; 3],
    noise: f32,
}

impl Radio {
    fn new(fs: u32) -> Radio {
        let rate = 0.5; // Hz
        let depth = (0.002 * fs as f64 / (2.0 * PI * rate)) as f32;
        Radio {
            line: Delay::new((fs as f64 * 0.004) as usize + 4),
            phase: 0.0,
            step: 2.0 * PI * rate / fs as f64,
            depth,
            base: depth + 2.0,
            seed: 12345,
            b: [0.0; 3],
            noise: 10f64.powf(-38.0 / 20.0) as f32,
        }
    }

    fn process(&mut self, frame: &mut [f32; 2]) {
        self.line.push(frame[0]);
        self.phase += self.step;
        if self.phase > 2.0 * PI {
            self.phase -= 2.0 * PI;
        }
        let wowed = self.line.read(self.base + self.depth * self.phase.sin() as f32);
        // Pink noise (Paul Kellet's filter) over a pseudo-random white noise
        self.seed = self.seed.wrapping_mul(1103515245).wrapping_add(12345);
        let white = ((self.seed >> 8) & 0xFFFF) as f32 / 32768.0 - 1.0;
        self.b[0] = 0.99765 * self.b[0] + white * 0.0990460;
        self.b[1] = 0.96300 * self.b[1] + white * 0.2965164;
        self.b[2] = 0.57000 * self.b[2] + white * 1.0526913;
        let pink = (self.b[0] + self.b[1] + self.b[2] + white * 0.1848) * 0.11;
        let v = wowed + pink * self.noise;
        frame[0] = v;
        frame[1] = v;
    }

    fn reset(&mut self) {
        self.line.reset();
        self.b = [0.0; 3];
    }
}

/// A preset's chain, for one sample rate. Always a limiter at the end: a strong bass boost never clips.
pub struct Chain {
    pub preset: Preset,
    pub rate: u32,
    eq_l: Vec<Biquad>,
    eq_r: Vec<Biquad>,
    pre_gain: f32,
    width: f32,
    mono_below: Option<(Biquad, Biquad)>,
    reverb: Option<Reverb>,
    haas: Option<Haas>,
    early: Option<Early>,
    auto_pan: Option<AutoPan>,
    harmonics: Option<BassHarmonics>,
    slam: Option<BassSlam>,
    ducker: Option<BassDucker>,
    sub_octave: Option<SubOctave>,
    limiter: Option<Limiter>,
    tube_drive: f32,
    mono: bool,
    radio: Option<Radio>,
}

fn db(v: f64) -> f32 {
    10f64.powf(v / 20.0) as f32
}

impl Chain {
    pub fn new(preset: Preset, fs: u32) -> Chain {
        let mut c = Chain {
            preset,
            rate: fs,
            eq_l: Vec::new(),
            eq_r: Vec::new(),
            pre_gain: 1.0,
            width: 0.0,
            mono_below: None,
            reverb: None,
            haas: None,
            early: None,
            auto_pan: None,
            harmonics: None,
            slam: None,
            ducker: None,
            sub_octave: None,
            limiter: (preset != Preset::Normal).then(|| Limiter::new(fs)),
            tube_drive: 0.0,
            mono: false,
            radio: None,
        };
        let mut eq: Vec<Biquad> = Vec::new();
        let pair = |f: f64| Some((Biquad::lp(fs, f), Biquad::lp(fs, f)));
        match preset {
            Preset::Normal => {}
            // The sound as it is, and a light reverb (14 dB under the song). It comes before the slow-down: its length
            // and its bass cut are given as they're heard
            Preset::Slowed | Preset::UltraSlowed => {
                c.pre_gain = db(-1.5);
                c.reverb = Some(Reverb::new(fs, 2.2 * preset.speed(), 0.10, 200.0 / preset.speed()));
            }
            Preset::SpedUp | Preset::Nightcore => eq.extend(vec![Biquad::high_shelf(fs, 10_000.0, 2.0)]),
            Preset::Spatial => {
                c.mono_below = pair(150.0);
                c.width = 0.3;
                c.haas = Some(Haas::new(fs));
                c.early = Some(Early::new(fs));
            }
            Preset::EightD => {
                c.auto_pan = Some(AutoPan::new(fs));
                c.reverb = Some(Reverb::new(fs, 1.5, 0.12, 150.0));
            }
            Preset::BassBoost => {
                eq.extend(vec![Biquad::peak(fs, 60.0, 5.0, 0.9), Biquad::peak(fs, 150.0, 3.0, 1.0), Biquad::peak(fs, 320.0, -2.5, 0.9)]);
                c.pre_gain = db(-4.0);
            }
            Preset::DeepBass => {
                eq.extend(Biquad::high_pass24(fs, 18.0));
                eq.extend(vec![Biquad::low_shelf(fs, 75.0, 10.0), Biquad::peak(fs, 40.0, 3.0, 0.8), Biquad::peak(fs, 180.0, -4.0, 0.7)]);
                c.mono_below = pair(120.0);
                c.sub_octave = Some(SubOctave::new(fs, 0.9));
                c.ducker = Some(BassDucker::new(fs, 120.0, 10.0, 0.35));
                c.pre_gain = db(-10.0);
            }
            Preset::XstrmBass => {
                // The curve validated by ear on Android (3.7.1 / 3.8.x): the same numbers
                eq.extend(Biquad::high_pass48(fs, 46.0));
                eq.extend(vec![Biquad::peak(fs, 68.0, 8.0, 1.0), Biquad::low_shelf(fs, 150.0, 4.0)]);
                eq.extend(vec![Biquad::peak(fs, 1_100.0, 2.0, 0.9), Biquad::peak(fs, 3_000.0, 4.0, 0.8)]);
                c.mono_below = pair(120.0);
                c.slam = Some(BassSlam { low_l: Biquad::lp(fs, 120.0), low_r: Biquad::lp(fs, 120.0), gain: 1.6, cap: 0.6 });
                c.harmonics = Some(BassHarmonics::new(fs, 100.0, 110.0, 450.0, 3.0, 3.5, 1.2));
                c.ducker = Some(BassDucker::new(fs, 120.0, 4.0, 0.4));
                c.pre_gain = db(-6.0);
            }
            Preset::Crispy => {
                eq.extend(vec![Biquad::hp(fs, 30.0), Biquad::peak(fs, 285.0, -2.5, 1.0), Biquad::peak(fs, 3_200.0, 2.0, 0.9), Biquad::high_shelf(fs, 10_000.0, 4.0)]);
                c.width = 0.1;
                c.pre_gain = db(-3.0);
            }
            Preset::VBalance => {
                eq.extend(vec![Biquad::low_shelf(fs, 80.0, 4.5), Biquad::peak(fs, 120.0, 3.0, 1.0), Biquad::peak(fs, 870.0, -3.5, 0.8), Biquad::high_shelf(fs, 8_000.0, 4.0)]);
                c.width = 0.12;
                c.pre_gain = db(-4.5);
            }
            Preset::Vocal => {
                eq.extend(vec![Biquad::hp(fs, 120.0), Biquad::peak(fs, 3_000.0, 3.5, 0.8)]);
                c.pre_gain = db(-2.0);
            }
            Preset::Warm => eq.extend(vec![Biquad::high_shelf(fs, 12_000.0, -3.0), Biquad::peak(fs, 180.0, 1.5, 0.9)]),
            Preset::Wide => c.width = 0.2,
            Preset::Muffled => {
                eq.extend(Biquad::low_pass24(fs, 520.0));
                c.reverb = Some(Reverb::new(fs, 1.2, 0.12, 100.0));
            }
            Preset::OldRadio | Preset::LoFi => {
                let mut band = Biquad::high_pass24(fs, 400.0);
                band.extend(Biquad::low_pass24(fs, 3_500.0));
                eq.extend(band);
                eq.extend(vec![Biquad::peak(fs, 1_500.0, 5.0, 2.0)]);
                c.mono = true;
                c.tube_drive = 1.6;
                c.radio = Some(Radio::new(fs));
            }
        }
        c.eq_r = eq.clone();
        c.eq_l = eq;
        c
    }

    /// One stereo frame (−1…1), in place.
    pub fn process(&mut self, frame: &mut [f32; 2]) {
        let mut l = frame[0] * self.pre_gain;
        let mut r = frame[1] * self.pre_gain;
        if self.mono {
            let m = (l + r) * 0.5;
            l = m;
            r = m;
        }
        for (fl, fr) in self.eq_l.iter_mut().zip(self.eq_r.iter_mut()) {
            l = fl.process(l);
            r = fr.process(r);
        }
        if let Some((fl, fr)) = &mut self.mono_below {
            let low_l = fl.process(l);
            let low_r = fr.process(r);
            let low = (low_l + low_r) * 0.5;
            l += low - low_l;
            r += low - low_r;
        }
        if self.width != 0.0 {
            let m = (l + r) * 0.5;
            let s = (l - r) * 0.5 * (1.0 + self.width);
            l = m + s;
            r = m - s;
        }
        frame[0] = l;
        frame[1] = r;
        if let Some(e) = &mut self.slam {
            e.process(frame);
        }
        if let Some(e) = &mut self.harmonics {
            e.process(frame);
        }
        if let Some(e) = &mut self.sub_octave {
            e.process(frame);
        }
        if let Some(e) = &mut self.ducker {
            e.process(frame);
        }
        if let Some(e) = &mut self.haas {
            e.process(frame);
        }
        if let Some(e) = &mut self.early {
            e.process(frame);
        }
        if let Some(e) = &mut self.auto_pan {
            e.process(frame);
        }
        if self.tube_drive > 0.0 {
            let norm = self.tube_drive.tanh();
            frame[0] = (frame[0] * self.tube_drive).tanh() / norm;
            frame[1] = (frame[1] * self.tube_drive).tanh() / norm;
        }
        if let Some(e) = &mut self.radio {
            e.process(frame);
        }
        if let Some(e) = &mut self.reverb {
            e.process(frame);
        }
        if let Some(e) = &mut self.limiter {
            e.process(frame);
        }
    }

    pub fn reset(&mut self) {
        reset_all(&mut self.eq_l);
        reset_all(&mut self.eq_r);
        if let Some((a, b)) = &mut self.mono_below {
            a.reset();
            b.reset();
        }
        if let Some(e) = &mut self.slam {
            e.reset();
        }
        if let Some(e) = &mut self.ducker {
            e.reset();
        }
        if let Some(e) = &mut self.sub_octave {
            e.reset();
        }
        if let Some(e) = &mut self.harmonics {
            e.reset();
        }
        if let Some(e) = &mut self.limiter {
            e.reset();
        }
        if let Some(e) = &mut self.reverb {
            e.reset();
        }
        if let Some(e) = &mut self.haas {
            e.reset();
        }
        if let Some(e) = &mut self.early {
            e.reset();
        }
        if let Some(e) = &mut self.auto_pan {
            e.reset();
        }
        if let Some(e) = &mut self.radio {
            e.reset();
        }
    }
}

/// A sound leaving during a crossfade (`None`: the untouched sound) and its share.
struct Leaving {
    chain: Option<Chain>,
    weight: f32,
}

const FADE_SECONDS: f64 = 2.0;
const MAX_LEAVING: usize = 4;

/// Runs the active preset on interleaved stereo f32 frames. When the preset changes during playback, the old sound
/// (its effect, or the untouched sound) fades into the new one in 2 s; changed again during a fade, each leaving
/// sound keeps its share and fades at the same speed.
#[derive(Default)]
pub struct Processor {
    chain: Option<Chain>,
    shown: Option<Preset>,
    leaving: Vec<Leaving>,
    fade_step: f32,
}

/// 0 → 0, 1 → 1, slow at both ends.
fn smooth(x: f32) -> f32 {
    let t = x.clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

/// The inverse of [`smooth`].
fn unsmooth(y: f32) -> f32 {
    (0.5 - ((1.0 - 2.0 * y.clamp(0.0, 1.0) as f64).asin() / 3.0).sin()) as f32
}

impl Processor {
    pub fn process(&mut self, preset: Preset, rate: u32, samples: &mut [f32]) {
        let same_rate = self.chain.as_ref().is_none_or(|c| c.rate == rate);
        if self.shown.is_some_and(|s| s != preset) && same_rate {
            // The sound that was playing leaves with the share it had
            let share = 1.0 - self.leaving.iter().map(|l| smooth(l.weight)).sum::<f32>();
            let chain = self.chain.take();
            self.leaving.push(Leaving { chain, weight: unsmooth(share) });
            self.leaving.retain(|l| l.weight > 0.0);
            while self.leaving.len() > MAX_LEAVING {
                let weakest = self.leaving.iter().enumerate().min_by(|a, b| a.1.weight.total_cmp(&b.1.weight)).map(|(i, _)| i).unwrap_or(0);
                self.leaving.remove(weakest);
            }
            self.fade_step = 1.0 / ((rate as f64 * FADE_SECONDS) as f32).max(1.0);
        } else if !same_rate {
            self.leaving.clear();
        }
        self.shown = Some(preset);
        if preset == Preset::Normal {
            self.chain = None;
        } else if self.chain.as_ref().is_none_or(|c| c.preset != preset || c.rate != rate) {
            self.chain = Some(Chain::new(preset, rate));
        }
        for frame in samples.as_chunks_mut::<2>().0 {
            let (l, r) = (frame[0], frame[1]);
            let mut out = [l, r];
            if let Some(chain) = &mut self.chain {
                chain.process(&mut out);
            }
            if !self.leaving.is_empty() {
                // new × (1 − Σ shares) + Σ old × share; the shares follow a smooth curve
                let mut rest = 1.0;
                let mut mix = [0.0f32; 2];
                for layer in &mut self.leaving {
                    let mut old = [l, r];
                    if let Some(chain) = &mut layer.chain {
                        chain.process(&mut old);
                    }
                    let w = smooth(layer.weight);
                    mix[0] += old[0] * w;
                    mix[1] += old[1] * w;
                    rest -= w;
                    layer.weight -= self.fade_step;
                }
                out[0] = out[0] * rest + mix[0];
                out[1] = out[1] * rest + mix[1];
                self.leaving.retain(|l| l.weight > 0.0);
            }
            frame[0] = out[0];
            frame[1] = out[1];
        }
    }

    /// Nothing to compute: no effect and nothing fading out.
    pub fn idle(&self) -> bool {
        self.chain.is_none() && self.leaving.is_empty()
    }

    /// A jump (a seek, another song): the tails (reverb, delays) start empty, no fade.
    pub fn flush(&mut self) {
        if let Some(chain) = &mut self.chain {
            chain.reset();
        }
        self.leaving.clear();
    }
}

/// The preset shared between the app and the audio thread.
#[derive(Default)]
pub struct Shared(std::sync::atomic::AtomicUsize);

impl Shared {
    pub fn get(&self) -> Preset {
        Preset::from_index(self.0.load(std::sync::atomic::Ordering::Relaxed))
    }

    pub fn set(&self, preset: Preset) {
        self.0.store(preset.index(), std::sync::atomic::Ordering::Relaxed);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_preset_stays_under_the_ceiling() {
        // A loud 60 Hz + 3 kHz mix, two seconds, through each chain: never above −0.3 dBFS, never NaN
        for preset in Preset::ALL.into_iter().filter(|p| *p != Preset::Normal) {
            let mut chain = Chain::new(preset, 48_000);
            for n in 0..96_000 {
                let t = n as f32 / 48_000.0;
                let x = 0.9 * (2.0 * std::f32::consts::PI * 60.0 * t).sin() * 0.7 + 0.3 * (2.0 * std::f32::consts::PI * 3_000.0 * t).sin();
                let mut frame = [x, x * 0.8];
                chain.process(&mut frame);
                assert!(frame[0].is_finite() && frame[1].is_finite(), "{preset:?}");
                assert!(frame[0].abs() <= CEILING && frame[1].abs() <= CEILING, "{preset:?}");
            }
        }
    }

    #[test]
    fn ids_round_trip() {
        for preset in Preset::ALL {
            assert_eq!(Preset::of(preset.id()), preset);
        }
        assert_eq!(Preset::of("ultra_bass"), Preset::DeepBass);
    }

    #[test]
    fn crossfade_ends() {
        let mut p = Processor::default();
        let mut block = vec![0.1f32; 2 * 4800];
        p.process(Preset::Normal, 48_000, &mut block);
        for _ in 0..25 {
            p.process(Preset::Warm, 48_000, &mut block);
        }
        assert!(p.leaving.is_empty());
    }
}
