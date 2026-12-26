//! Cast, as the Android app does it (`cast/`), without Google's services: the devices are found on the local
//! network (mDNS, `_googlecast._tcp`), then spoken to directly ("CASTV2": a TLS connection to their port 8009,
//! each message a length-prefixed `CastMessage` protobuf carrying JSON in a namespace). Their default media
//! receiver (`CC1AD845`) plays what this computer serves it on the network ([`Server`]): YouTube's servers only
//! answer bounded ranges, which the device doesn't ask for, so the stream goes through the same reader as the
//! local player. With an audio effect, the sound is made here ([`Rendering`]). A live stream's HLS playlist is given to
//! the device as it is.

use std::collections::HashMap;
use std::io::{Read, Write};
use std::net::{IpAddr, SocketAddr, TcpListener, TcpStream, UdpSocket};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::mpsc::{self, Receiver, Sender, TryRecvError};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use serde_json::{Value, json};

use crate::effects::Preset;
use crate::music::Stream;
use crate::player::RangeReader;
use crate::render::{RATE, Rendering};
use crate::spectrum::{Clock, Tap};

/// A Cast device found on the network.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CastDevice {
    pub id: String,
    /// Its name, as its owner gave it ("Living room").
    pub name: String,
    pub model: String,
    pub host: IpAddr,
    pub port: u16,
    /// A speaker (no video output).
    pub audio_only: bool,
}

// ------------------------------------------------------------------ finding the devices

/// The devices answering on the network, while it lives (a few seconds are enough).
pub struct Discovery {
    daemon: mdns_sd::ServiceDaemon,
    found: Arc<Mutex<Vec<CastDevice>>>,
}

const SERVICE: &str = "_googlecast._tcp.local.";

impl Discovery {
    pub fn start() -> Option<Discovery> {
        let daemon = mdns_sd::ServiceDaemon::new().ok()?;
        let events = daemon.browse(SERVICE).ok()?;
        let found: Arc<Mutex<Vec<CastDevice>>> = Arc::default();
        let list = found.clone();
        std::thread::spawn(move || {
            while let Ok(event) = events.recv() {
                match event {
                    mdns_sd::ServiceEvent::ServiceResolved(info) => {
                        // IPv4 first: the address the device announces on every network
                        let mut addresses: Vec<IpAddr> = info.get_addresses().iter().map(|a| a.to_ip_addr()).collect();
                        addresses.sort_by_key(|a| !a.is_ipv4());
                        let Some(host) = addresses.first().copied() else { continue };
                        let attr = |key: &str| info.get_property_val_str(key).map(str::to_string);
                        let id = attr("id").unwrap_or_else(|| info.get_fullname().to_string());
                        // "ca": the capabilities; without bit 0 (video output), it's a speaker
                        let audio_only = attr("ca").and_then(|c| c.parse::<u32>().ok()).is_some_and(|c| c & 1 == 0);
                        let name = attr("fn").unwrap_or_else(|| info.get_fullname().split("._").next().unwrap_or_default().to_string());
                        let device = CastDevice { id, name, model: attr("md").unwrap_or_default(), host, port: info.get_port(), audio_only };
                        let mut list = list.lock().unwrap();
                        list.retain(|d| d.id != device.id);
                        list.push(device);
                        list.sort_by_key(|d| d.name.to_lowercase());
                    }
                    mdns_sd::ServiceEvent::SearchStopped(_) => break,
                    _ => {}
                }
            }
        });
        Some(Discovery { daemon, found })
    }

    pub fn devices(&self) -> Vec<CastDevice> {
        self.found.lock().unwrap().clone()
    }
}

impl Drop for Discovery {
    fn drop(&mut self) {
        let _ = self.daemon.stop_browse(SERVICE);
        let _ = self.daemon.shutdown();
    }
}

// ------------------------------------------------------------------ serving the stream

/// A small web server for the device: the stream being cast, with byte ranges (the device reads by pieces) and
/// CORS (its player is a web page from another origin). The last few published are served: the device may still ask for
/// a song when the next one is already sent.
struct Server {
    port: u16,
    served: Arc<Mutex<Vec<(String, Arc<Song>)>>>,
    closed: Arc<AtomicBool>,
    /// Connections the device made so far (none after a load: something stops it from reaching us).
    hits: Arc<AtomicUsize>,
}

/// What the device is given: the stream as it is, or with an effect.
enum Song {
    Plain(Stream),
    Effect(Rendering),
}

impl Song {
    fn new(stream: &Stream, preset: Preset) -> Song {
        if preset == Preset::Normal { Song::Plain(stream.clone()) } else { Song::Effect(Rendering::new(stream.clone(), preset)) }
    }

    fn mime(&self) -> &'static str {
        match self {
            Song::Plain(stream) => mime_of(stream),
            Song::Effect(_) => "audio/wav",
        }
    }
}

/// The port the device fetches the songs from, the one to open in a firewall (another one if it's taken).
pub const PORT: u16 = 47100;

/// The error when the device never came for the song: most likely a firewall on this computer.
pub const UNREACHABLE: &str = "the device can't reach this computer";

impl Server {
    fn start() -> Option<Server> {
        let listener = TcpListener::bind(("0.0.0.0", PORT)).or_else(|_| TcpListener::bind("0.0.0.0:0")).ok()?;
        let port = listener.local_addr().ok()?.port();
        let served: Arc<Mutex<Vec<(String, Arc<Song>)>>> = Arc::default();
        let closed: Arc<AtomicBool> = Arc::default();
        let hits: Arc<AtomicUsize> = Arc::default();
        let (shared, over, count) = (served.clone(), closed.clone(), hits.clone());
        std::thread::spawn(move || {
            for connection in listener.incoming() {
                // The session is over: the server goes with it
                if over.load(Ordering::Relaxed) {
                    break;
                }
                let Ok(connection) = connection else { continue };
                count.fetch_add(1, Ordering::Relaxed);
                if logging() {
                    eprintln!("⇐ connection from {:?}", connection.peer_addr());
                }
                let served = shared.clone();
                std::thread::spawn(move || {
                    let _ = serve(connection, &served);
                });
            }
        });
        Some(Server { port, served, closed, hits })
    }

    /// Serves `song` and gives its address as the device sees it.
    fn publish(&self, song: Song, device: IpAddr) -> Option<String> {
        let ip = local_address(device)?;
        let token = format!("{:016x}", rand_u64());
        let extension = match song.mime() {
            "audio/webm" => "webm",
            "audio/wav" => "wav",
            _ => "m4a",
        };
        let mut served = self.served.lock().unwrap();
        served.push((token.clone(), Arc::new(song)));
        let old = served.len().saturating_sub(4);
        served.drain(..old);
        let host = if ip.is_ipv6() { format!("[{ip}]") } else { ip.to_string() };
        Some(format!("http://{host}:{}/{token}.{extension}", self.port))
    }
}

impl Drop for Server {
    fn drop(&mut self) {
        // Wakes the accept loop so it sees the session is over
        self.closed.store(true, Ordering::Relaxed);
        let _ = TcpStream::connect_timeout(&SocketAddr::from(([127, 0, 0, 1], self.port)), Duration::from_millis(200));
    }
}

/// This computer's address on the network the device is on.
fn local_address(device: IpAddr) -> Option<IpAddr> {
    let socket = UdpSocket::bind(if device.is_ipv4() { "0.0.0.0:0" } else { "[::]:0" }).ok()?;
    socket.connect((device, 8009)).ok()?;
    socket.local_addr().ok().map(|a| a.ip())
}

fn rand_u64() -> u64 {
    use std::hash::{BuildHasher, Hasher};
    let mut hasher = std::collections::hash_map::RandomState::new().build_hasher();
    hasher.write_u128(Instant::now().elapsed().as_nanos() ^ std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0));
    hasher.finish()
}

/// Opus comes in WebM, AAC in MP4.
fn mime_of(stream: &Stream) -> &'static str {
    if stream.sound.codec.as_deref() == Some("Opus") { "audio/webm" } else { "audio/mp4" }
}

/// One request: `GET`/`HEAD` of the published stream, a byte range or all of it.
fn serve(mut connection: TcpStream, served: &Mutex<Vec<(String, Arc<Song>)>>) -> std::io::Result<()> {
    connection.set_read_timeout(Some(Duration::from_secs(10)))?;
    let mut head = Vec::new();
    let mut byte = [0u8; 1];
    while !head.ends_with(b"\r\n\r\n") && head.len() < 16 * 1024 {
        if connection.read(&mut byte)? == 0 {
            return Ok(());
        }
        head.push(byte[0]);
    }
    let head = String::from_utf8_lossy(&head);
    if logging() {
        eprintln!("⇐ http {}", head.lines().filter(|l| l.starts_with("GET") || l.starts_with("HEAD") || l.starts_with("OPTIONS") || l.to_lowercase().starts_with("range")).collect::<Vec<_>>().join(" | "));
    }
    let mut lines = head.lines();
    let mut first = lines.next().unwrap_or_default().split_whitespace();
    let (method, path) = (first.next().unwrap_or_default(), first.next().unwrap_or_default());
    let headers: HashMap<String, String> = lines.filter_map(|l| l.split_once(':')).map(|(k, v)| (k.trim().to_lowercase(), v.trim().to_string())).collect();
    const CORS: &str = "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: *\r\nAccess-Control-Expose-Headers: Content-Length, Content-Range\r\n";
    if method == "OPTIONS" {
        return connection.write_all(format!("HTTP/1.1 204 No Content\r\n{CORS}Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").as_bytes());
    }
    let token = path.trim_start_matches('/').split('.').next().unwrap_or_default();
    let song = served.lock().unwrap().iter().find(|(t, _)| t == token).map(|(_, song)| song.clone());
    let Some(song) = song else {
        return connection.write_all(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
    };
    // "bytes=a-b", "bytes=a-" (the end is then the file's)
    let range = headers.get("range").and_then(|r| r.strip_prefix("bytes=")).and_then(|r| r.split_once('-'));
    let size = match &*song {
        Song::Plain(stream) => stream.size,
        Song::Effect(sound) => match sound.size(range.and_then(|(a, _)| a.parse().ok()).unwrap_or(0)) {
            Ok(size) => size,
            Err(e) => {
                if logging() {
                    eprintln!("⇐ no sound: {e}");
                }
                return connection.write_all(b"HTTP/1.1 500 Internal Server Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
            }
        },
    };
    let (start, end, partial) = match range {
        Some((a, b)) if !a.is_empty() => {
            let a: u64 = a.parse().unwrap_or(0);
            let b: u64 = b.parse().ok().filter(|&b| b < size).unwrap_or(size.saturating_sub(1));
            (a, b, true)
        }
        _ => (0, size.saturating_sub(1), false),
    };
    if start >= size || start > end {
        return connection.write_all(format!("HTTP/1.1 416 Range Not Satisfiable\r\n{CORS}Content-Range: bytes */{size}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").as_bytes());
    }
    let length = end - start + 1;
    let status = if partial { "206 Partial Content" } else { "200 OK" };
    let content_range = if partial { format!("Content-Range: bytes {start}-{end}/{size}\r\n") } else { String::new() };
    let mime = song.mime();
    connection.write_all(format!("HTTP/1.1 {status}\r\n{CORS}Content-Type: {mime}\r\nAccept-Ranges: bytes\r\n{content_range}Content-Length: {length}\r\nConnection: close\r\n\r\n").as_bytes())?;
    if method == "HEAD" {
        return Ok(());
    }
    let mut left = length;
    match &*song {
        Song::Plain(stream) => {
            let mut reader = RangeReader::new(stream.clone());
            reader.offset = start;
            while left > 0 {
                let Ok(Some(bytes)) = reader.next(left.min(64 * 1024) as usize) else { break };
                left -= bytes.len() as u64;
                connection.write_all(&bytes)?;
            }
        }
        Song::Effect(sound) => {
            while left > 0 {
                let Ok(bytes) = sound.read(start + length - left, left.min(64 * 1024) as usize, size) else { break };
                left -= bytes.len() as u64;
                connection.write_all(&bytes)?;
            }
        }
    }
    Ok(())
}

// ------------------------------------------------------------------ the protocol

const NS_CONNECTION: &str = "urn:x-cast:com.google.cast.tp.connection";
const NS_HEARTBEAT: &str = "urn:x-cast:com.google.cast.tp.heartbeat";
const NS_RECEIVER: &str = "urn:x-cast:com.google.cast.receiver";
const NS_MEDIA: &str = "urn:x-cast:com.google.cast.media";
const SENDER: &str = "sender-miketune";
const RECEIVER: &str = "receiver-0";
const DEFAULT_RECEIVER: &str = "CC1AD845";

struct Message {
    source: String,
    namespace: String,
    payload: String,
}

fn varint(out: &mut Vec<u8>, mut v: u64) {
    while v >= 0x80 {
        out.push((v as u8 & 0x7F) | 0x80);
        v >>= 7;
    }
    out.push(v as u8);
}

/// Protobuf: 1 version (0), 2 source, 3 destination, 4 namespace, 5 payload type (0 = text), 6 text.
fn encode(destination: &str, namespace: &str, payload: &str) -> Vec<u8> {
    let mut out = Vec::new();
    let string = |out: &mut Vec<u8>, field: u64, s: &str| {
        varint(out, (field << 3) | 2);
        varint(out, s.len() as u64);
        out.extend_from_slice(s.as_bytes());
    };
    varint(&mut out, 1 << 3);
    varint(&mut out, 0);
    string(&mut out, 2, SENDER);
    string(&mut out, 3, destination);
    string(&mut out, 4, namespace);
    varint(&mut out, 5 << 3);
    varint(&mut out, 0);
    string(&mut out, 6, payload);
    out
}

/// Reads a `CastMessage` (binary and unknown fields skipped).
fn decode(bytes: &[u8]) -> Option<Message> {
    let mut i = 0;
    let read_varint = |i: &mut usize| -> Option<u64> {
        let mut result = 0u64;
        for shift in (0..64).step_by(7) {
            let b = *bytes.get(*i)?;
            *i += 1;
            result |= ((b & 0x7F) as u64) << shift;
            if b & 0x80 == 0 {
                return Some(result);
            }
        }
        None
    };
    let mut message = Message { source: String::new(), namespace: String::new(), payload: String::new() };
    while i < bytes.len() {
        let key = read_varint(&mut i)?;
        match key & 7 {
            0 => {
                read_varint(&mut i)?;
            }
            2 => {
                let length = read_varint(&mut i)? as usize;
                let value = bytes.get(i..i + length)?;
                i += length;
                let text = || String::from_utf8_lossy(value).into_owned();
                match key >> 3 {
                    2 => message.source = text(),
                    4 => message.namespace = text(),
                    6 => message.payload = text(),
                    _ => {}
                }
            }
            5 => i += 4,
            1 => i += 8,
            _ => return None,
        }
    }
    Some(message)
}

/// The device's certificate is its own, signed by its maker: it can't be checked like a website's. The link stays
/// encrypted, on the local network (as the other free Cast senders do); the handshake's signatures are checked.
#[derive(Debug)]
struct DeviceCertificate(Arc<rustls::crypto::CryptoProvider>);

impl rustls::client::danger::ServerCertVerifier for DeviceCertificate {
    fn verify_server_cert(
        &self,
        _end_entity: &rustls::pki_types::CertificateDer<'_>,
        _intermediates: &[rustls::pki_types::CertificateDer<'_>],
        _server_name: &rustls::pki_types::ServerName<'_>,
        _ocsp_response: &[u8],
        _now: rustls::pki_types::UnixTime,
    ) -> Result<rustls::client::danger::ServerCertVerified, rustls::Error> {
        Ok(rustls::client::danger::ServerCertVerified::assertion())
    }

    fn verify_tls12_signature(
        &self,
        message: &[u8],
        cert: &rustls::pki_types::CertificateDer<'_>,
        dss: &rustls::DigitallySignedStruct,
    ) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        rustls::crypto::verify_tls12_signature(message, cert, dss, &self.0.signature_verification_algorithms)
    }

    fn verify_tls13_signature(
        &self,
        message: &[u8],
        cert: &rustls::pki_types::CertificateDer<'_>,
        dss: &rustls::DigitallySignedStruct,
    ) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        rustls::crypto::verify_tls13_signature(message, cert, dss, &self.0.signature_verification_algorithms)
    }

    fn supported_verify_schemes(&self) -> Vec<rustls::SignatureScheme> {
        self.0.signature_verification_algorithms.supported_schemes()
    }
}

type Link = rustls::StreamOwned<rustls::ClientConnection, TcpStream>;

fn open(device: &CastDevice) -> Result<Link, String> {
    let provider = Arc::new(rustls::crypto::ring::default_provider());
    let config = rustls::ClientConfig::builder_with_provider(provider.clone())
        .with_safe_default_protocol_versions()
        .map_err(|e| e.to_string())?
        .dangerous()
        .with_custom_certificate_verifier(Arc::new(DeviceCertificate(provider)))
        .with_no_client_auth();
    let name = rustls::pki_types::ServerName::IpAddress(device.host.into());
    let connection = rustls::ClientConnection::new(Arc::new(config), name).map_err(|e| e.to_string())?;
    let tcp = TcpStream::connect_timeout(&SocketAddr::new(device.host, device.port), Duration::from_secs(5)).map_err(|e| e.to_string())?;
    // Short reads: the same thread sends the commands and the heartbeat
    tcp.set_read_timeout(Some(Duration::from_millis(100))).map_err(|e| e.to_string())?;
    let mut link = rustls::StreamOwned::new(connection, tcp);
    while link.conn.is_handshaking() {
        link.conn.complete_io(&mut link.sock).map_err(|e| e.to_string())?;
    }
    Ok(link)
}

/// `MIKETUNE_CAST_LOG=1`: what goes to and comes from the device, on stderr.
fn logging() -> bool {
    static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *ON.get_or_init(|| std::env::var_os("MIKETUNE_CAST_LOG").is_some())
}

fn send(link: &mut Link, destination: &str, namespace: &str, payload: &Value) -> std::io::Result<()> {
    if logging() && payload["type"] != "PING" && payload["type"] != "PONG" {
        eprintln!("→ {destination} {} {payload}", namespace.rsplit('.').next().unwrap_or(namespace));
    }
    let bytes = encode(destination, namespace, &payload.to_string());
    let mut frame = (bytes.len() as u32).to_be_bytes().to_vec();
    frame.extend_from_slice(&bytes);
    link.write_all(&frame)?;
    link.flush()
}

// ------------------------------------------------------------------ a session

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Phase {
    Connecting,
    Connected,
    /// It couldn't connect, or the connection was lost (the message).
    Failed(String),
    /// The device was taken by another app, or stopped.
    Closed,
}

/// What a song needs on the device's screen.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Meta {
    pub title: String,
    pub artist: String,
    pub image: Option<String>,
}

struct Status {
    phase: Phase,
    /// Playing (or about to: the device buffers), as last told.
    playing: bool,
    position: f64,
    at: Instant,
    duration: Option<f64>,
    ended: bool,
    error: Option<String>,
    /// The device's own volume (0 to 1), as last told, or asked from here (and when).
    device_volume: Option<f64>,
    volume_asked: Option<Instant>,
    /// Its volume can't be changed (it's set on the TV or the amplifier): the song's own is, instead.
    volume_fixed: bool,
    /// The song once more, for the wave of the open player: the device plays it, nothing of it is heard here.
    sound: Option<Arc<Rendering>>,
    /// The effect's speed: `position` and `duration` are the device's, in played time.
    speed: f64,
}

impl Status {
    fn new(phase: Phase) -> Status {
        Status { phase, playing: false, position: 0.0, at: Instant::now(), duration: None, ended: false, error: None, device_volume: None, volume_asked: None, volume_fixed: false, sound: None, speed: 1.0 }
    }
}

enum Command {
    Load { media: Value, start: f64, autoplay: bool },
    Play(bool),
    Seek(f64),
    Volume(f64),
}

/// A connection to a device: what the local player plays goes there instead. Dropped: the device stops.
pub struct Session {
    pub device: CastDevice,
    commands: Sender<Command>,
    status: Arc<Mutex<Status>>,
    server: Option<Server>,
}

impl Session {
    pub fn start(device: CastDevice, tap: Arc<Tap>) -> Session {
        let (commands, receiver) = mpsc::channel();
        let status = Arc::new(Mutex::new(Status::new(Phase::Connecting)));
        watch(&status, tap);
        let server = Server::start();
        let hits = server.as_ref().map(|s| s.hits.clone()).unwrap_or_default();
        let (target, shared) = (device.clone(), status.clone());
        std::thread::spawn(move || {
            let result = run(&target, &receiver, &shared, &hits);
            let mut status = shared.lock().unwrap();
            match result {
                Err(e) if status.phase != Phase::Closed => status.phase = Phase::Failed(e),
                _ => {
                    if status.phase != Phase::Closed {
                        status.phase = Phase::Closed;
                    }
                }
            }
        });
        Session { device, commands, status, server }
    }

    /// Ends the connection and waits, `most` at most, until the device was told to stop.
    pub fn close(self, most: Duration) {
        let Session { commands, status, server, .. } = self;
        drop(commands);
        let until = Instant::now() + most;
        while Instant::now() < until && !matches!(status.lock().unwrap().phase, Phase::Closed | Phase::Failed(_)) {
            std::thread::sleep(Duration::from_millis(20));
        }
        drop(server);
    }

    /// Plays `stream` on the device from `start` seconds, with the effect `preset` (not on a live stream).
    pub fn load(&self, stream: &Stream, preset: Preset, meta: &Meta, start: f64, autoplay: bool) {
        let (url, mime, kind, speed) = if stream.live {
            (Some(stream.url.clone()), "application/x-mpegURL", "LIVE", 1.0)
        } else {
            let song = Song::new(stream, preset);
            let mime = song.mime();
            (self.server.as_ref().and_then(|s| s.publish(song, self.device.host)), mime, "BUFFERED", crate::render::speed(preset))
        };
        let start = start / speed;
        let Some(url) = url else {
            self.status.lock().unwrap().error = Some("no local network address".into());
            return;
        };
        let mut metadata = json!({ "metadataType": 3, "title": meta.title, "artist": meta.artist });
        if let Some(image) = &meta.image {
            metadata["images"] = json!([{ "url": image }]);
        }
        let media = json!({ "contentId": url, "contentType": mime, "streamType": kind, "metadata": metadata });
        {
            let mut status = self.status.lock().unwrap();
            status.position = start;
            status.at = Instant::now();
            status.playing = autoplay;
            status.duration = None;
            status.ended = false;
            status.speed = speed;
            status.sound = (!stream.live).then(|| Arc::new(Rendering::new(stream.clone(), preset)));
        }
        let _ = self.commands.send(Command::Load { media, start, autoplay });
    }

    pub fn phase(&self) -> Phase {
        self.status.lock().unwrap().phase.clone()
    }

    pub fn set_playing(&self, playing: bool) {
        {
            let mut status = self.status.lock().unwrap();
            status.position = position(&status);
            status.at = Instant::now();
            status.playing = playing;
        }
        let _ = self.commands.send(Command::Play(playing));
    }

    pub fn is_playing(&self) -> bool {
        self.status.lock().unwrap().playing
    }

    pub fn seek(&self, seconds: f64) {
        let seconds = {
            let mut status = self.status.lock().unwrap();
            status.position = seconds / status.speed;
            status.at = Instant::now();
            status.position
        };
        let _ = self.commands.send(Command::Seek(seconds));
    }

    /// The device's volume (0 to 1), once it has told it.
    pub fn device_volume(&self) -> Option<f64> {
        self.status.lock().unwrap().device_volume
    }

    pub fn set_volume(&self, level: f64) {
        let level = level.clamp(0.0, 1.0);
        {
            let mut status = self.status.lock().unwrap();
            status.device_volume = Some(level);
            status.volume_asked = Some(Instant::now());
        }
        let _ = self.commands.send(Command::Volume(level));
    }

    pub fn position(&self) -> f64 {
        let status = self.status.lock().unwrap();
        position(&status) * status.speed
    }

    pub fn duration(&self) -> Option<f64> {
        let status = self.status.lock().unwrap();
        status.duration.map(|d| d * status.speed)
    }

    /// The song played to its end (once).
    pub fn take_ended(&self) -> bool {
        std::mem::take(&mut self.status.lock().unwrap().ended)
    }

    /// The device couldn't play the song (once).
    pub fn take_error(&self) -> Option<String> {
        self.status.lock().unwrap().error.take()
    }
}

/// Gives the wave of the open player the sound the device plays, at the place it plays it (only while it's looked at).
fn watch(status: &Arc<Mutex<Status>>, tap: Arc<Tap>) {
    let known = Arc::downgrade(status);
    let told = known.clone();
    let clock: Clock = Arc::new(move || told.upgrade().map_or(0.0, |s| position(&s.lock().unwrap())));
    tap.follow(Some(clock.clone()));
    std::thread::spawn(move || {
        const LEAD: u64 = RATE * 3 / 10;
        const BEFORE: u64 = RATE * 3 / 20;
        let mut last: Option<Arc<Rendering>> = None;
        let mut next = 0u64;
        while tap.follows(&clock) {
            std::thread::sleep(Duration::from_millis(40));
            // (the session is over)
            let Some(status) = known.upgrade() else { return };
            let (sound, at) = {
                let status = status.lock().unwrap();
                let sound = status.sound.clone().filter(|_| status.playing && status.phase == Phase::Connected);
                (sound, (position(&status) * RATE as f64) as u64)
            };
            drop(status);
            let Some(sound) = sound.filter(|_| tap.listening()) else { continue };
            // Another song, or a jump
            if !last.as_ref().is_some_and(|l| Arc::ptr_eq(l, &sound)) || next < at || next > at + 2 * LEAD {
                tap.set_rate(RATE as u32);
                tap.flush();
                next = at.saturating_sub(BEFORE);
                last = Some(sound.clone());
            }
            if next >= at + LEAD {
                continue;
            }
            match sound.frames(next, at + LEAD - next) {
                Ok(samples) if !samples.is_empty() && tap.follows(&clock) => {
                    tap.before(&samples);
                    tap.after(&samples, Some(next as f64 / RATE as f64), 1.0);
                    next += samples.len() as u64 / 2;
                }
                Ok(_) => {}
                // No wave for this song, or not now: tried again a little later
                Err(_) => std::thread::sleep(Duration::from_secs(3)),
            }
        }
    });
}

fn position(status: &Status) -> f64 {
    let elapsed = if status.playing && status.phase == Phase::Connected { status.at.elapsed().as_secs_f64() } else { 0.0 };
    let at = status.position + elapsed;
    status.duration.map_or(at, |d| at.min(d))
}

/// What the device tells of its volume (not while it's being set here: its answers come late, and the slider would
/// jump back).
fn hear_volume(payload: &Value, status: &mut Status) {
    let volume = &payload["status"]["volume"];
    if let Some(kind) = volume["controlType"].as_str() {
        status.volume_fixed = kind == "fixed";
    }
    if status.volume_fixed || status.volume_asked.is_some_and(|at| at.elapsed() < Duration::from_secs(1)) {
        return;
    }
    if let Some(level) = volume["level"].as_f64() {
        status.device_volume = Some(level.clamp(0.0, 1.0));
    }
}

/// Whether the status of the device says our player was closed. Some answers (to a change of volume) don't list the
/// apps: they say nothing about it.
fn closed(payload: &Value, session: Option<&str>) -> bool {
    payload["status"]["applications"].as_array().is_some_and(|apps| !apps.iter().any(|a| a["appId"] == DEFAULT_RECEIVER && session.is_none_or(|s| a["sessionId"] == s)))
}

/// What the device tells of a song. `session`: the song playing there (0: none yet); `floor`: the ones below are over;
/// `song`: the address of the one asked (another one: the song before, on its way out).
fn follow(media: &Value, song: &str, session: &mut u64, floor: &mut u64, status: &mut Status) {
    let id = media["mediaSessionId"].as_u64().unwrap_or(0);
    if id < *floor || media["media"]["contentId"].as_str().is_some_and(|c| c != song) {
        return;
    }
    let state = media["playerState"].as_str().unwrap_or_default();
    let reason = media["idleReason"].as_str();
    // While it loads a song, a device may say IDLE, without a reason: the song isn't over, it's about to start
    if state == "IDLE" && reason.is_none() {
        return;
    }
    *session = id;
    if let Some(duration) = media["media"]["duration"].as_f64().filter(|d| *d > 0.0) {
        status.duration = Some(duration);
    }
    if let Some(time) = media["currentTime"].as_f64() {
        status.position = time;
        status.at = Instant::now();
    }
    match state {
        "PLAYING" | "BUFFERING" => status.playing = true,
        "PAUSED" => status.playing = false,
        "IDLE" => {
            status.playing = false;
            *session = 0;
            // (stopped for another reason: if the same song plays again, it's believed)
            match reason {
                Some("FINISHED") => {
                    status.ended = true;
                    *floor = id + 1;
                }
                Some("ERROR") => {
                    status.error = Some("the device couldn't play this song".into());
                    *floor = id + 1;
                }
                _ => {}
            }
        }
        _ => {}
    }
}

/// The connection, on its own thread: connects and launches the receiver, then reads the device's messages and
/// sends the commands, until the session is dropped or the device goes.
fn run(device: &CastDevice, commands: &Receiver<Command>, status: &Mutex<Status>, hits: &AtomicUsize) -> Result<(), String> {
    let mut link = open(device)?;
    let io = |e: std::io::Error| e.to_string();
    send(&mut link, RECEIVER, NS_CONNECTION, &json!({ "type": "CONNECT" })).map_err(io)?;
    send(&mut link, RECEIVER, NS_RECEIVER, &json!({ "type": "LAUNCH", "appId": DEFAULT_RECEIVER, "requestId": 1 })).map_err(io)?;
    let started = Instant::now();
    let mut next_id = 2u64;
    let mut transport: Option<String> = None;
    let mut app_session: Option<String> = None;
    // The media playing on the device (0: none yet); statuses of the ones before (« interrupted »…) are ignored
    let mut media_session = 0u64;
    let mut floor = 0u64;
    let mut song = String::new();
    let mut wanted: Option<bool> = None;
    let mut pending: Vec<Command> = Vec::new();
    // The volume to set, and when the last one was sent (a slider gives one per pixel)
    let mut volume: Option<f64> = None;
    let mut volume_sent: Option<Instant> = None;
    let mut beat = Instant::now();
    // A song sent from here: when, and the device's connections then (it should come for the song soon after)
    let mut fetch: Option<(Instant, usize)> = None;
    let mut buffer: Vec<u8> = Vec::new();
    let mut chunk = [0u8; 16 * 1024];
    loop {
        // What the device says
        match link.read(&mut chunk) {
            Ok(0) => return Err("connection closed".into()),
            Ok(n) => buffer.extend_from_slice(&chunk[..n]),
            Err(e) if matches!(e.kind(), std::io::ErrorKind::WouldBlock | std::io::ErrorKind::TimedOut) => {}
            Err(e) => return Err(e.to_string()),
        }
        while buffer.len() >= 4 {
            let size = u32::from_be_bytes([buffer[0], buffer[1], buffer[2], buffer[3]]) as usize;
            if size > 1 << 20 {
                return Err("bad message".into());
            }
            if buffer.len() < 4 + size {
                break;
            }
            let frame: Vec<u8> = buffer.drain(..4 + size).skip(4).collect();
            let Some(message) = decode(&frame) else { continue };
            let payload: Value = serde_json::from_str(&message.payload).unwrap_or(Value::Null);
            let kind = payload["type"].as_str().unwrap_or_default();
            if logging() && kind != "PING" && kind != "PONG" {
                let text = payload.to_string();
                eprintln!("← {} {} {}", message.source, message.namespace.rsplit('.').next().unwrap_or_default(), &text[..text.floor_char_boundary(600)]);
            }
            match (message.namespace.as_str(), kind) {
                (NS_HEARTBEAT, "PING") => send(&mut link, &message.source, NS_HEARTBEAT, &json!({ "type": "PONG" })).map_err(io)?,
                (NS_RECEIVER, "RECEIVER_STATUS") => {
                    hear_volume(&payload, &mut status.lock().unwrap());
                    let apps = payload["status"]["applications"].as_array().cloned().unwrap_or_default();
                    let ours = apps.iter().find(|a| a["appId"] == DEFAULT_RECEIVER && app_session.as_ref().is_none_or(|s| a["sessionId"] == s.as_str()));
                    match (ours, &transport) {
                        (Some(app), None) => {
                            let id = app["transportId"].as_str().unwrap_or_default().to_string();
                            app_session = app["sessionId"].as_str().map(str::to_string);
                            send(&mut link, &id, NS_CONNECTION, &json!({ "type": "CONNECT" })).map_err(io)?;
                            transport = Some(id);
                            status.lock().unwrap().phase = Phase::Connected;
                        }
                        // Another app took the device (or it was stopped from elsewhere)
                        (None, Some(_)) if closed(&payload, app_session.as_deref()) => {
                            status.lock().unwrap().phase = Phase::Closed;
                            return Ok(());
                        }
                        _ => {}
                    }
                }
                (NS_RECEIVER, "LAUNCH_ERROR") => return Err(format!("launch refused: {}", payload["reason"].as_str().unwrap_or("?"))),
                (NS_CONNECTION, "CLOSE") if transport.as_deref() == Some(message.source.as_str()) => {
                    status.lock().unwrap().phase = Phase::Closed;
                    return Ok(());
                }
                (NS_MEDIA, "MEDIA_STATUS") => {
                    for media in payload["status"].as_array().into_iter().flatten() {
                        follow(media, &song, &mut media_session, &mut floor, &mut status.lock().unwrap());
                    }
                    // A play/pause asked before the device had the song
                    if media_session != 0
                        && let (Some(play), Some(to)) = (wanted.take(), &transport)
                    {
                        let kind = if play { "PLAY" } else { "PAUSE" };
                        send(&mut link, to, NS_MEDIA, &json!({ "type": kind, "mediaSessionId": media_session, "requestId": next_id })).map_err(io)?;
                        next_id += 1;
                    }
                }
                (NS_MEDIA, "LOAD_FAILED") => status.lock().unwrap().error = Some("the device couldn't play this song".into()),
                _ => {}
            }
        }
        if transport.is_none() && started.elapsed() > Duration::from_secs(20) {
            return Err("the device didn't answer".into());
        }
        if let Some((at, before)) = fetch {
            if hits.load(Ordering::Relaxed) > before {
                fetch = None;
            } else if at.elapsed() > Duration::from_secs(12) {
                fetch = None;
                let mut st = status.lock().unwrap();
                st.playing = false;
                st.error = Some(UNREACHABLE.into());
            }
        }

        // What the app asks (kept until the receiver is up)
        loop {
            match commands.try_recv() {
                Ok(Command::Volume(level)) => volume = Some(level),
                Ok(command) => pending.push(command),
                Err(TryRecvError::Empty) => break,
                Err(TryRecvError::Disconnected) => {
                    // The session is over: the device stops
                    if let Some(id) = &app_session {
                        let _ = send(&mut link, RECEIVER, NS_RECEIVER, &json!({ "type": "STOP", "sessionId": id, "requestId": next_id }));
                    }
                    return Ok(());
                }
            }
        }
        if let Some(to) = transport.clone() {
            for command in pending.drain(..) {
                let mut id = || {
                    next_id += 1;
                    next_id - 1
                };
                match command {
                    Command::Load { media, start, autoplay } => {
                        if media["streamType"] != "LIVE" {
                            fetch = Some((Instant::now(), hits.load(Ordering::Relaxed)));
                        }
                        // (never lower: a song sent while another loads must not bring the old ones back)
                        floor = floor.max(media_session + 1);
                        media_session = 0;
                        wanted = None;
                        song = media["contentId"].as_str().unwrap_or_default().to_string();
                        let load = json!({ "type": "LOAD", "media": media, "autoplay": autoplay, "currentTime": start, "requestId": id() });
                        send(&mut link, &to, NS_MEDIA, &load).map_err(io)?;
                    }
                    Command::Play(play) if media_session == 0 => wanted = Some(play),
                    Command::Play(play) => {
                        let kind = if play { "PLAY" } else { "PAUSE" };
                        send(&mut link, &to, NS_MEDIA, &json!({ "type": kind, "mediaSessionId": media_session, "requestId": id() })).map_err(io)?;
                    }
                    Command::Seek(_) if media_session == 0 => {}
                    Command::Seek(at) => {
                        send(&mut link, &to, NS_MEDIA, &json!({ "type": "SEEK", "mediaSessionId": media_session, "currentTime": at, "requestId": id() })).map_err(io)?;
                    }
                    Command::Volume(level) => volume = Some(level),
                }
            }
        }

        if let (Some(level), Some(to)) = (volume, &transport)
            && volume_sent.is_none_or(|at| at.elapsed() >= Duration::from_millis(150))
        {
            let fixed = status.lock().unwrap().volume_fixed;
            if !fixed {
                send(&mut link, RECEIVER, NS_RECEIVER, &json!({ "type": "SET_VOLUME", "volume": { "level": level }, "requestId": next_id })).map_err(io)?;
            } else if media_session != 0 {
                send(&mut link, to, NS_MEDIA, &json!({ "type": "SET_VOLUME", "mediaSessionId": media_session, "volume": { "level": level }, "requestId": next_id })).map_err(io)?;
            }
            if !fixed || media_session != 0 {
                next_id += 1;
                volume = None;
                volume_sent = Some(Instant::now());
            }
        }

        // The heartbeat, and the media's status now and then (the device only tells changes)
        if beat.elapsed() > Duration::from_secs(5) {
            beat = Instant::now();
            send(&mut link, RECEIVER, NS_HEARTBEAT, &json!({ "type": "PING" })).map_err(io)?;
            if let Some(to) = &transport {
                send(&mut link, to, NS_MEDIA, &json!({ "type": "GET_STATUS", "requestId": next_id })).map_err(io)?;
                next_id += 1;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn writes_and_reads_a_message() {
        let bytes = encode("receiver-0", NS_RECEIVER, r#"{"type":"GET_STATUS"}"#);
        // (a device's answer has its source in field 2: ours is "sender-miketune")
        let message = decode(&bytes).unwrap();
        assert_eq!(message.source, SENDER);
        assert_eq!(message.namespace, NS_RECEIVER);
        assert_eq!(message.payload, r#"{"type":"GET_STATUS"}"#);
    }
}

#[cfg(test)]
mod following {
    use super::*;

    /// The wave sees the kicks when the device plays them, after a jump and with a speed effect too.
    #[test]
    fn the_wave_follows_the_device() {
        let file = std::env::temp_dir().join(format!("miketune-wave-{}.wav", std::process::id()));
        crate::player::kicks(&file);
        let size = std::fs::metadata(&file).unwrap().len();
        let stream = Stream { url: format!("file://{}", file.display()), size, user_agent: String::new(), available_at: None, live: false, sound: Default::default(), source: None };
        let status = Arc::new(Mutex::new(Status::new(Phase::Connected)));
        let tap = Arc::new(Tap::new());
        tap.listen(true);
        watch(&status, tap.clone());
        for (from, preset) in [(0.0, Preset::Normal), (2.3, Preset::Normal), (1.0, Preset::SpedUp)] {
            {
                let mut s = status.lock().unwrap();
                s.sound = Some(Arc::new(Rendering::new(stream.clone(), preset)));
                (s.playing, s.position, s.at) = (true, from, Instant::now());
            }
            let every = 0.5 / preset.speed();
            // (not the first moments: the sound that comes in is a rise too)
            let (start, mut bands, mut hits) = (Instant::now(), [0.0; crate::spectrum::BANDS], Vec::new());
            while start.elapsed() < Duration::from_millis(2300) {
                if tap.heard(&mut bands).is_some_and(|hit| hit > 0.0) && start.elapsed() > Duration::from_millis(300) {
                    let at = position(&status.lock().unwrap());
                    hits.push((at + every / 2.0) % every - every / 2.0);
                }
                std::thread::sleep(Duration::from_millis(8));
            }
            println!("{preset:?} from {from}: {hits:?}");
            assert!(hits.len() >= 3 && hits.iter().all(|off| (-0.03..0.09).contains(off)), "{hits:?}");
        }
        let _ = std::fs::remove_file(&file);
    }

    fn after(messages: &[Value]) -> (u64, Status) {
        let mut status = Status { playing: true, ..Status::new(Phase::Connected) };
        let (mut session, mut floor) = (0, 1);
        messages.iter().for_each(|m| follow(m, "a", &mut session, &mut floor, &mut status));
        (session, status)
    }

    /// A speaker says IDLE while it loads: the app stayed at 0:00 and its commands went nowhere.
    #[test]
    fn a_song_that_loads_is_followed() {
        let loading = json!({ "mediaSessionId": 1, "playerState": "IDLE", "currentTime": 0, "extendedStatus": { "playerState": "LOADING" } });
        let (session, status) = after(std::slice::from_ref(&loading));
        assert!(session == 0 && status.playing && !status.ended);
        let playing = json!({ "mediaSessionId": 1, "playerState": "PLAYING", "currentTime": 127.8, "media": { "duration": 152.7 } });
        let (session, status) = after(&[loading, playing.clone()]);
        assert_eq!((session, status.playing, status.position, status.duration), (1, true, 127.8, Some(152.7)));
        let (session, status) = after(&[playing, json!({ "mediaSessionId": 1, "playerState": "PAUSED", "currentTime": 130 })]);
        assert_eq!((session, status.playing, status.position), (1, false, 130.0));
    }

    /// Changing the volume ended the session: the answer of some devices doesn't list their apps.
    #[test]
    fn an_answer_about_the_volume_closes_nothing() {
        assert!(!closed(&json!({ "status": { "volume": { "level": 0.4 } } }), Some("s")));
        assert!(!closed(&json!({ "status": { "applications": [{ "appId": DEFAULT_RECEIVER, "sessionId": "s" }] } }), Some("s")));
        assert!(closed(&json!({ "status": { "applications": [{ "appId": "other", "sessionId": "t" }] } }), Some("s")));
    }

    #[test]
    fn the_volume_is_the_device_s() {
        let told = |level: f64| json!({ "status": { "volume": { "level": level, "controlType": "attenuation" } } });
        let mut status = Status::new(Phase::Connected);
        hear_volume(&told(0.3), &mut status);
        assert_eq!(status.device_volume, Some(0.3));
        // Being set from here: a late answer doesn't move it back
        (status.device_volume, status.volume_asked) = (Some(0.6), Some(Instant::now()));
        hear_volume(&told(0.3), &mut status);
        assert_eq!(status.device_volume, Some(0.6));
    }

    #[test]
    fn the_song_before_is_not_listened_to() {
        let before = json!({ "mediaSessionId": 1, "playerState": "IDLE", "idleReason": "ERROR", "media": { "contentId": "b" } });
        let (session, status) = after(&[before]);
        assert!(session == 0 && status.playing && status.error.is_none());
    }

    #[test]
    fn a_song_over_stays_over() {
        let over = json!({ "mediaSessionId": 1, "playerState": "IDLE", "idleReason": "FINISHED" });
        let (session, status) = after(&[over, json!({ "mediaSessionId": 1, "playerState": "PLAYING", "currentTime": 3 })]);
        assert!(session == 0 && status.ended && !status.playing);
    }

    #[test]
    fn a_song_stopped_then_played_again_is_followed() {
        let stopped = json!({ "mediaSessionId": 1, "playerState": "IDLE", "idleReason": "CANCELLED" });
        let (session, status) = after(&[stopped, json!({ "mediaSessionId": 1, "playerState": "PLAYING", "currentTime": 3 })]);
        assert!(session == 1 && status.playing && !status.ended);
    }
}

#[cfg(test)]
mod serving {
    use super::*;

    /// Serves a real stream on the loopback and reads ranges like the device does (needs the network).
    #[tokio::test(flavor = "multi_thread")]
    #[ignore]
    async fn serves_ranges() {
        let stream = crate::Music::new().unwrap().stream("lTRiuFIWV54").await.unwrap();
        let server = Server::start().unwrap();
        let url = server.publish(Song::new(&stream, Preset::Normal), "127.0.0.1".parse().unwrap()).unwrap();
        eprintln!("size {}", stream.size);
        for range in ["bytes=0-", "bytes=524288-", "bytes=524288-", "bytes=2000000-"] {
            let url = url.clone();
            let range = range.to_string();
            let (status, got, took) = tokio::task::spawn_blocking(move || {
                let t = Instant::now();
                let mut response = ureq::get(&url).header("Range", &range).call().unwrap();
                let status = response.status().as_u16();
                let mut reader = response.body_mut().as_reader();
                let mut buffer = vec![0u8; 3 * 1024 * 1024];
                let mut got = 0;
                // like the device: reads about 1.5 MB, then hangs up
                while got < 1_500_000 {
                    match reader.read(&mut buffer[got..]) {
                        Ok(0) => break,
                        Ok(n) => got += n,
                        Err(e) => {
                            eprintln!("read error {e}");
                            break;
                        }
                    }
                }
                (status, got, t.elapsed())
            })
            .await
            .unwrap();
            eprintln!("{status}, {got} bytes in {took:?}");
        }
    }
}
