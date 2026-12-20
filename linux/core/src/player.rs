//! Playback through GStreamer's `playbin`. The bytes come from our own HTTP reader ([`RangeReader`]):
//! YouTube's servers only answer bounded ranges given in the URL (`&range=a-b`, as their own player
//! does), which GStreamer's HTTP source doesn't ask for.

use std::sync::{Arc, Mutex};

use gstreamer as gst;
use gstreamer::prelude::*;
use gstreamer_app as gst_app;

use crate::music::Stream;

/// What happened since the last [`Player::poll`].
#[derive(Debug, Clone, PartialEq)]
pub enum PlayerEvent {
    /// The track played to its end.
    Ended,
    Error(String),
}

pub struct Player {
    playbin: gst::Element,
    playing: bool,
    /// The stream the next `appsrc` will read (set before each load).
    source: Arc<Mutex<Option<Stream>>>,
}

impl Player {
    pub fn new() -> Result<Self, String> {
        gst::init().map_err(|e| e.to_string())?;
        let playbin = gst::ElementFactory::make("playbin").build().map_err(|e| e.to_string())?;
        // Sound only: no video window even if a stream carries pictures
        let fakesink = gst::ElementFactory::make("fakesink").build().map_err(|e| e.to_string())?;
        playbin.set_property("video-sink", &fakesink);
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
        Ok(Player { playbin, playing: false, source })
    }

    /// Plays `stream` from the start, replacing what was playing.
    pub fn load(&mut self, stream: Stream) {
        let _ = self.playbin.set_state(gst::State::Null);
        if stream.live {
            // HLS: GStreamer's own reader and demuxer follow the playlist
            *self.source.lock().unwrap() = None;
            self.playbin.set_property("uri", &stream.url);
        } else {
            *self.source.lock().unwrap() = Some(stream);
            self.playbin.set_property("uri", "appsrc://");
        }
        let _ = self.playbin.set_state(gst::State::Playing);
        self.playing = true;
    }

    pub fn stop(&mut self) {
        let _ = self.playbin.set_state(gst::State::Null);
        self.playing = false;
    }

    pub fn is_playing(&self) -> bool {
        self.playing
    }

    pub fn set_playing(&mut self, playing: bool) {
        let state = if playing { gst::State::Playing } else { gst::State::Paused };
        if self.playbin.set_state(state).is_ok() {
            self.playing = playing;
        }
    }

    pub fn toggle(&mut self) {
        self.set_playing(!self.playing);
    }

    /// Position in seconds.
    pub fn position(&self) -> f64 {
        self.playbin.query_position::<gst::ClockTime>().map(|t| t.mseconds() as f64 / 1000.0).unwrap_or(0.0)
    }

    /// Duration in seconds, once known.
    pub fn duration(&self) -> Option<f64> {
        self.playbin.query_duration::<gst::ClockTime>().map(|t| t.mseconds() as f64 / 1000.0)
    }

    pub fn seek(&self, seconds: f64) {
        let target = gst::ClockTime::from_mseconds((seconds.max(0.0) * 1000.0) as u64);
        let _ = self.playbin.seek_simple(gst::SeekFlags::FLUSH | gst::SeekFlags::KEY_UNIT, target);
    }

    /// Volume from 0 to 1 (cubic, as the ear hears it).
    pub fn set_volume(&self, volume: f64) {
        let v = volume.clamp(0.0, 1.0);
        self.playbin.set_property("volume", v * v * v);
    }

    /// Messages from GStreamer since the last call (end of track, errors).
    pub fn poll(&mut self) -> Vec<PlayerEvent> {
        let mut events = Vec::new();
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
        events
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
struct RangeReader {
    http: ureq::Agent,
    stream: Stream,
    offset: u64,
    /// Downloaded chunks (by index = offset / CHUNK), most recently used last.
    cache: Vec<(u64, Vec<u8>)>,
}

/// Chunks kept in memory (2 MB).
const CACHED_CHUNKS: usize = 4;

impl RangeReader {
    /// The next `want` bytes (fewer only at the end of the stream), or `None` at the end. A short piece
    /// anywhere else would be taken for the end of the file by the demuxer.
    fn next(&mut self, want: usize) -> Result<Option<Vec<u8>>, String> {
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

    /// Downloads [`CHUNK`] bytes from `offset`. Retries a failed request twice.
    fn download(&mut self, offset: u64) -> Result<Vec<u8>, String> {
        // Not served before its time: wait (we're on a GStreamer thread, nothing else waits on it)
        if let Some(at) = self.stream.available_at.take() {
            let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0);
            if at > now {
                std::thread::sleep(std::time::Duration::from_secs(at - now));
            }
        }
        let end = (offset + CHUNK).min(self.stream.size) - 1;
        let mut last = String::new();
        for _ in 0..3 {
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
                    std::thread::sleep(std::time::Duration::from_millis(500));
                }
            }
        }
        Err(last)
    }
}

/// An HTTP client on the same IP family as the URL's `ip=` parameter: the stream only answers the
/// address that asked for it (IPv6 when the resolver went through IPv6).
fn agent_for(url: &str) -> ureq::Agent {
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
fn feed(appsrc: &gst_app::AppSrc, stream: Stream) {
    appsrc.set_stream_type(gst_app::AppStreamType::RandomAccess);
    appsrc.set_size(stream.size as i64);
    appsrc.set_format(gst::Format::Bytes);
    let reader = Arc::new(Mutex::new(RangeReader { http: agent_for(&stream.url), stream, offset: 0, cache: Vec::new() }));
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
