//! Recognizing the song playing around you, as the Android app does: a few seconds from the microphone
//! become a fingerprint (a port of ShazamIO's algorithm, MIT, itself from SongRec, GPL-3.0), and only that
//! fingerprint goes to the recognition service (the same request as ShazamIO), never the sound itself.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

use base64::Engine;
use gstreamer as gst;
use gstreamer::prelude::*;
use gstreamer_app as gst_app;

/// The fingerprint's sample rate (16-bit mono).
pub const RATE: usize = 16000;
const WINDOW: usize = 2048;
const BINS: usize = WINDOW / 2 + 1;
const CHUNK: usize = 128;
const HISTORY: usize = 256;
const URI_PREFIX: &str = "data:audio/vnd.shazam.sig;base64,";
const FREQ_NEIGHBORS: [isize; 8] = [-10, -7, -4, -3, 1, 2, 5, 8];
const TIME_NEIGHBORS: [isize; 14] = [-53, -45, 165, 172, 179, 186, 193, 200, 214, 221, 228, 235, 242, 249];
/// The fingerprint is sent at 4, 7, 10 then 13 s of listening; the first answer wins.
const CHECKPOINTS: [usize; 4] = [4, 7, 10, 13];

struct Peak {
    pass: usize,
    magnitude: u16,
    bin: u16,
}

/// The fingerprint of an extract: FFTs of 2048 samples every 128, the local peaks (in frequency and time)
/// of four bands, coded in binary then base64. Fed with 16-bit mono PCM at 16 kHz.
pub struct Signature {
    ring: Vec<f64>,
    ring_pos: usize,
    outputs: Vec<Vec<f64>>,
    output_pos: usize,
    spread: Vec<Vec<f64>>,
    spread_pos: usize,
    spread_written: usize,
    peaks: [Vec<Peak>; 4],
    samples: usize,
    re: Vec<f64>,
    im: Vec<f64>,
    hanning: Vec<f64>,
    reversed: Vec<usize>,
    cos: Vec<f64>,
    sin: Vec<f64>,
}

impl Default for Signature {
    fn default() -> Self {
        let bits = WINDOW.trailing_zeros();
        Signature {
            ring: vec![0.0; WINDOW],
            ring_pos: 0,
            outputs: vec![vec![0.0; BINS]; HISTORY],
            output_pos: 0,
            spread: vec![vec![0.0; BINS]; HISTORY],
            spread_pos: 0,
            spread_written: 0,
            peaks: Default::default(),
            samples: 0,
            re: vec![0.0; WINDOW],
            im: vec![0.0; WINDOW],
            // Hann over 2050 points without its two zero ends (numpy.hanning(2050)[1:-1])
            hanning: (0..WINDOW).map(|i| 0.5 - 0.5 * (2.0 * std::f64::consts::PI * (i + 1) as f64 / (WINDOW + 1) as f64).cos()).collect(),
            reversed: (0..WINDOW).map(|i| (i as u32).reverse_bits() as usize >> (32 - bits)).collect(),
            cos: (0..WINDOW / 2).map(|i| (2.0 * std::f64::consts::PI * i as f64 / WINDOW as f64).cos()).collect(),
            sin: (0..WINDOW / 2).map(|i| -(2.0 * std::f64::consts::PI * i as f64 / WINDOW as f64).sin()).collect(),
        }
    }
}

impl Signature {
    /// Adds samples (a rest that doesn't make a block of 128 is dropped).
    pub fn feed(&mut self, pcm: &[i16]) {
        for chunk in pcm.as_chunks::<CHUNK>().0 {
            for (k, &s) in chunk.iter().enumerate() {
                self.ring[(self.ring_pos + k) % WINDOW] = s as f64;
            }
            self.ring_pos = (self.ring_pos + CHUNK) % WINDOW;
            self.samples += CHUNK;
            self.do_fft();
            self.do_spreading();
            if self.spread_written >= 46 {
                self.do_peaks();
            }
        }
    }

    pub fn duration_ms(&self) -> u64 {
        self.samples as u64 * 1000 / RATE as u64
    }

    fn back(pos: usize, by: isize) -> usize {
        (pos as isize - by).rem_euclid(HISTORY as isize) as usize
    }

    fn do_fft(&mut self) {
        for k in 0..WINDOW {
            self.re[k] = self.ring[(self.ring_pos + k) % WINDOW] * self.hanning[k];
            self.im[k] = 0.0;
        }
        self.fft();
        let out = &mut self.outputs[self.output_pos];
        for k in 0..BINS {
            out[k] = ((self.re[k] * self.re[k] + self.im[k] * self.im[k]) / (1 << 17) as f64).max(1e-10);
        }
        self.output_pos = (self.output_pos + 1) % HISTORY;
    }

    fn do_spreading(&mut self) {
        let last = self.outputs[Self::back(self.output_pos, 1)].clone();
        let now = &mut self.spread[self.spread_pos];
        for k in 0..BINS {
            now[k] = if k < BINS - 3 { last[k].max(last[k + 1]).max(last[k + 2]) } else { last[k] };
        }
        let now = now.clone();
        let (p1, p2, p3) = (Self::back(self.spread_pos, 1), Self::back(self.spread_pos, 3), Self::back(self.spread_pos, 6));
        for k in 0..BINS {
            let a = now[k].max(self.spread[p1][k]);
            let b = a.max(self.spread[p2][k]);
            self.spread[p1][k] = a;
            self.spread[p2][k] = b;
            self.spread[p3][k] = b.max(self.spread[p3][k]);
        }
        self.spread_pos = (self.spread_pos + 1) % HISTORY;
        self.spread_written += 1;
    }

    fn do_peaks(&mut self) {
        let fft46 = &self.outputs[Self::back(self.output_pos, 46)];
        let spread49 = &self.spread[Self::back(self.spread_pos, 49)];
        for bin in 10..1015 {
            let v = fft46[bin];
            if v < 1.0 / 64.0 || v < spread49[bin - 1] {
                continue;
            }
            let mut max_neighbor = 0.0f64;
            for o in FREQ_NEIGHBORS {
                max_neighbor = max_neighbor.max(spread49[(bin as isize + o) as usize]);
            }
            if v <= max_neighbor {
                continue;
            }
            let mut max_other = max_neighbor;
            for o in TIME_NEIGHBORS {
                max_other = max_other.max(self.spread[(self.spread_pos as isize + o).rem_euclid(HISTORY as isize) as usize][bin - 1]);
            }
            if v <= max_other {
                continue;
            }
            let level = magnitude(v);
            let before = magnitude(fft46[bin - 1]);
            let after = magnitude(fft46[bin + 1]);
            let variation1 = level * 2.0 - before - after;
            if variation1 <= 0.0 {
                continue;
            }
            let variation2 = (after - before) * 32.0 / variation1;
            let corrected = bin as f64 * 64.0 + variation2;
            let hz = corrected * (RATE as f64 / 2.0 / 1024.0 / 64.0);
            let band = match hz {
                h if h > 250.0 && h < 520.0 => 0,
                h if h > 520.0 && h < 1450.0 => 1,
                h if h > 1450.0 && h < 3500.0 => 2,
                h if h > 3500.0 && h <= 5500.0 => 3,
                _ => continue,
            };
            self.peaks[band].push(Peak { pass: self.spread_written - 46, magnitude: level as u16, bin: corrected as u16 });
        }
    }

    /// Radix-2 FFT in place on `re`/`im`.
    fn fft(&mut self) {
        let n = WINDOW;
        for i in 0..n {
            let j = self.reversed[i];
            if j > i {
                self.re.swap(i, j);
                self.im.swap(i, j);
            }
        }
        let mut size = 2;
        while size <= n {
            let half = size / 2;
            let step = n / size;
            for start in (0..n).step_by(size) {
                for k in 0..half {
                    let (wr, wi) = (self.cos[k * step], self.sin[k * step]);
                    let (a, b) = (start + k, start + k + half);
                    let tr = self.re[b] * wr - self.im[b] * wi;
                    let ti = self.re[b] * wi + self.im[b] * wr;
                    self.re[b] = self.re[a] - tr;
                    self.im[b] = self.im[a] - ti;
                    self.re[a] += tr;
                    self.im[a] += ti;
                }
            }
            size *= 2;
        }
    }

    /// The fingerprint as a data URI, for the service.
    pub fn uri(&self) -> String {
        format!("{URI_PREFIX}{}", base64::engine::general_purpose::STANDARD.encode(self.binary()))
    }

    pub fn binary(&self) -> Vec<u8> {
        fn u32(out: &mut Vec<u8>, v: u32) {
            out.extend_from_slice(&v.to_le_bytes());
        }
        let mut contents = Vec::new();
        for (band, list) in self.peaks.iter().enumerate() {
            if list.is_empty() {
                continue;
            }
            let mut buf = Vec::new();
            let mut pass = 0;
            for p in list {
                if p.pass - pass >= 255 {
                    buf.push(0xFF);
                    u32(&mut buf, p.pass as u32);
                    pass = p.pass;
                }
                buf.push((p.pass - pass) as u8);
                buf.extend_from_slice(&p.magnitude.to_le_bytes());
                buf.extend_from_slice(&p.bin.to_le_bytes());
                pass = p.pass;
            }
            u32(&mut contents, 0x6003_0040 + band as u32);
            u32(&mut contents, buf.len() as u32);
            let padding = (4 - buf.len() % 4) % 4;
            contents.extend(buf);
            contents.extend(std::iter::repeat_n(0, padding));
        }
        let mut out = Vec::new();
        u32(&mut out, 0xCAFE_2580);
        u32(&mut out, 0); // CRC-32, written below
        u32(&mut out, contents.len() as u32 + 8);
        u32(&mut out, 0x9411_9C00);
        for _ in 0..3 {
            u32(&mut out, 0);
        }
        u32(&mut out, 3 << 27); // 16 kHz
        for _ in 0..2 {
            u32(&mut out, 0);
        }
        u32(&mut out, (self.samples as f64 + RATE as f64 * 0.24) as u32);
        u32(&mut out, (15 << 19) + 0x40000);
        u32(&mut out, 0x4000_0000);
        u32(&mut out, contents.len() as u32 + 8);
        out.extend(contents);
        let crc = crc32fast::hash(&out[8..]);
        out[4..8].copy_from_slice(&crc.to_le_bytes());
        out
    }
}

fn magnitude(v: f64) -> f64 {
    v.max(1.0 / 64.0).ln() * 1477.3 + 6144.0
}

/// A song the service recognized: its title, artist and cover.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Recognized {
    pub title: String,
    pub artist: String,
    pub cover: Option<String>,
}

/// What listening gives, as it goes.
#[derive(Debug, Clone)]
pub enum Heard {
    /// From 0 to 1 over the listening.
    Progress(f32),
    Found(Recognized),
    NotFound,
    /// The service never answered (network, or it changed).
    Failed,
    /// No microphone (or it couldn't be opened).
    NoMic(String),
}

/// Asks the service; `None`: not recognized.
pub async fn recognize(http: &reqwest::Client, uri: &str, ms: u64) -> Result<Option<Recognized>, String> {
    let url = format!(
        "https://amp.shazam.com/discovery/v5/en-US/GB/iphone/-/tag/{}/{}?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&hubv5minorversion=v5.1&hidelb=true&video=v3",
        uuid(),
        uuid()
    );
    let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0);
    let body = serde_json::json!({
        "timezone": timezone(),
        "signature": { "uri": uri, "samplems": ms },
        "timestamp": now,
        "context": {},
        "geolocation": {},
    });
    let response = http
        .post(url)
        .header("X-Shazam-Platform", "IPHONE")
        .header("X-Shazam-AppVersion", "14.1.0")
        .header("Accept", "*/*")
        .header("Accept-Language", "en-US")
        .header("Content-Type", "application/json")
        .header("User-Agent", "Dalvik/2.1.0 (Linux; U; Android 12; Pixel 6 Build/SQ3A.220705.003)")
        .body(body.to_string())
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !response.status().is_success() {
        return Err(format!("HTTP {}", response.status()));
    }
    let answer: serde_json::Value = serde_json::from_slice(&response.bytes().await.map_err(|e| e.to_string())?).map_err(|e| e.to_string())?;
    let track = &answer["track"];
    let title = track["title"].as_str().unwrap_or_default().trim().to_string();
    if title.is_empty() {
        return Ok(None);
    }
    let image = |key: &str| track["images"][key].as_str().filter(|s| !s.is_empty()).map(str::to_string);
    Ok(Some(Recognized { title, artist: track["subtitle"].as_str().unwrap_or_default().trim().to_string(), cover: image("coverarthq").or_else(|| image("coverart")) }))
}

/// Listens to the microphone (up to 13 s) and recognizes the song, on a thread of its own; `on` gets the
/// progress then the outcome. Setting `stop` ends it early (the sheet closed).
pub fn listen(runtime: tokio::runtime::Handle, stop: Arc<AtomicBool>, on: impl Fn(Heard) + Send + 'static) {
    std::thread::spawn(move || {
        let outcome = match capture(&runtime, &stop, &on) {
            Ok(outcome) => outcome,
            Err(e) => Heard::NoMic(e),
        };
        if !stop.load(Ordering::Relaxed) {
            on(outcome);
        }
    });
}

fn capture(runtime: &tokio::runtime::Handle, stop: &AtomicBool, on: &impl Fn(Heard)) -> Result<Heard, String> {
    gst::init().map_err(|e| e.to_string())?;
    let pipeline = gst::parse::launch(&format!(
        "autoaudiosrc ! audioconvert ! audioresample ! audio/x-raw,format=S16LE,channels=1,rate={RATE} ! appsink name=sink sync=false"
    ))
    .map_err(|e| e.to_string())?
    .downcast::<gst::Pipeline>()
    .map_err(|_| "pipeline".to_string())?;
    let sink = pipeline.by_name("sink").and_then(|e| e.downcast::<gst_app::AppSink>().ok()).ok_or("appsink")?;
    pipeline.set_state(gst::State::Playing).map_err(|e| e.to_string())?;
    let bus = pipeline.bus().ok_or("bus")?;
    let http = reqwest::Client::new();
    let total = CHECKPOINTS[CHECKPOINTS.len() - 1] * RATE;
    let mut signature = Signature::default();
    let mut pending: Vec<i16> = Vec::new();
    let mut read = 0;
    let mut next = 0;
    let mut asks: Vec<tokio::task::JoinHandle<Result<Option<Recognized>, String>>> = Vec::new();
    let mut answered = false;
    let mut found = None;
    let mut shown = 0.0;
    let result = (|| {
        while read < total && found.is_none() && !stop.load(Ordering::Relaxed) {
            if let Some(message) = bus.pop_filtered(&[gst::MessageType::Error])
                && let gst::MessageView::Error(e) = message.view()
            {
                return Err(e.error().to_string());
            }
            let Some(sample) = sink.try_pull_sample(gst::ClockTime::from_mseconds(200)) else { continue };
            let Some(buffer) = sample.buffer() else { continue };
            let Ok(map) = buffer.map_readable() else { continue };
            pending.extend(map.as_chunks::<2>().0.iter().map(|b| i16::from_le_bytes(*b)));
            let usable = pending.len() / CHUNK * CHUNK;
            signature.feed(&pending[..usable]);
            read += usable;
            pending.drain(..usable);
            let progress = read as f32 / total as f32;
            if progress - shown >= 0.01 {
                shown = progress;
                on(Heard::Progress(progress));
            }
            if next < CHECKPOINTS.len() && read >= CHECKPOINTS[next] * RATE {
                let (uri, ms, http) = (signature.uri(), signature.duration_ms(), http.clone());
                asks.push(runtime.spawn(async move { recognize(&http, &uri, ms).await }));
                next += 1;
            }
            // A request that fails doesn't stop the listening
            for ask in asks.iter_mut().filter(|a| a.is_finished()) {
                if let Ok(Ok(answer)) = runtime.block_on(ask) {
                    answered = true;
                    if answer.is_some() {
                        found = answer;
                        break;
                    }
                }
            }
            asks.retain(|a| !a.is_finished());
        }
        Ok(())
    })();
    let _ = pipeline.set_state(gst::State::Null);
    result?;
    // Listening over: the answers still on the way
    if found.is_none() && !stop.load(Ordering::Relaxed) {
        for ask in asks.drain(..) {
            if let Ok(Ok(answer)) = runtime.block_on(ask) {
                answered = true;
                if answer.is_some() {
                    found = answer;
                    break;
                }
            }
        }
    }
    asks.iter().for_each(|a| a.abort());
    Ok(match found {
        Some(song) => Heard::Found(song),
        None if answered => Heard::NotFound,
        None => Heard::Failed,
    })
}

/// A random UUID in capitals (the service wants two in the address).
fn uuid() -> String {
    use std::hash::{BuildHasher, Hasher};
    let mut bytes = [0u8; 16];
    for half in bytes.chunks_mut(8) {
        let mut hasher = std::collections::hash_map::RandomState::new().build_hasher();
        hasher.write_u128(std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0));
        half.copy_from_slice(&hasher.finish().to_le_bytes());
    }
    bytes[6] = (bytes[6] & 0x0F) | 0x40;
    bytes[8] = (bytes[8] & 0x3F) | 0x80;
    let hex: String = bytes.iter().map(|b| format!("{b:02X}")).collect();
    format!("{}-{}-{}-{}-{}", &hex[..8], &hex[8..12], &hex[12..16], &hex[16..20], &hex[20..])
}

/// The system's time zone name (`Europe/Paris`), from `$TZ` or `/etc/localtime`'s link.
fn timezone() -> String {
    std::env::var("TZ")
        .ok()
        .filter(|tz| tz.contains('/'))
        .or_else(|| {
            let link = std::fs::read_link("/etc/localtime").ok()?;
            let link = link.to_string_lossy();
            Some(link[link.find("zoneinfo/")? + 9..].to_string())
        })
        .unwrap_or_else(|| "UTC".to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_tone_gives_a_valid_signature() {
        let mut signature = Signature::default();
        let pcm: Vec<i16> = (0..RATE * 4).map(|i| ((i as f64 * 2.0 * std::f64::consts::PI * 440.0 / RATE as f64).sin() * 8000.0) as i16).collect();
        signature.feed(&pcm);
        assert_eq!(signature.duration_ms(), 4000);
        let binary = signature.binary();
        assert_eq!(&binary[..4], &0xCAFE_2580u32.to_le_bytes());
        assert_eq!(u32::from_le_bytes(binary[4..8].try_into().unwrap()), crc32fast::hash(&binary[8..]));
        assert!(signature.peaks.iter().any(|band| !band.is_empty()));
        assert!(signature.uri().starts_with(URI_PREFIX));
        assert_eq!(uuid().len(), 36);
    }
}
