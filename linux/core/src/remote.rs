//! One playback for all the devices (Android's `NearbyPlay`): the MikeTunes on the same network, with the same YouTube
//! account, all show the same song, the same queue, at the same place; only one has the sound, the last one told "play
//! here". The others copy it, and their buttons command it.
//!
//! - The packets travel as [`crate::nearby`]'s do (multicast, shaped as mDNS), but encrypted (AES-256-GCM, with a key made
//!   from the account's id): only devices signed in to the same account read them.
//! - Each one tells its state (`etat`) on each change and every 5 s; nothing for 16 s: it's gone.
//! - The one with the sound says since when (`d`). When two say so, [`sound_holder`] picks the same one on every device.
//! - Its queue is asked for (`vue`) when its version changes, and sent to all in parts.
//! - A song started from another device goes there with its queue (`file`); what's missing is asked again (`manque`), and
//!   `recu` says all of it came.

use std::collections::{HashMap, VecDeque};
use std::io::{Read, Write};
use std::net::{IpAddr, SocketAddr};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use ring::rand::SecureRandom;
use ring::{aead, digest};
use serde_json::{Value, json};

use crate::effects::Preset;
use crate::spectrum::Tap;
use crate::music::{Track, large, sized};

const NONCE: usize = 12;
const EVERY: Duration = Duration::from_secs(5);
const GONE: Duration = Duration::from_secs(16);
/// Between two tries when the other device doesn't answer, and how many.
const AGAIN: Duration = Duration::from_millis(1200);
const TRIES: u32 = 5;
/// The clocks of two devices may differ by this much (seconds).
const AGE: u64 = 120;
/// The songs of the queue sent before and after the playing one.
pub const BEFORE: usize = 30;
pub const AFTER: usize = 400;
/// Paused for longer, a device doesn't hold the music any more: it starts again where "play" is pressed.
const COLD: Duration = Duration::from_secs(600);
/// A song just sent to a device: until it plays it, what the device says of the song before is ignored this long.
const HOLD: Duration = Duration::from_millis(2500);
const VOLUME_EVERY: Duration = Duration::from_millis(200);
/// The names of the repeat modes, in the order of the app's.
const REPEATS: [&str; 3] = ["Off", "All", "One"];

/// An mDNS answer with one TXT record, not to be kept (its lifetime is 0): its start, up to the length.
const HEAD: &[u8] = b"\0\0\x84\0\0\0\0\x01\0\0\0\0\x0dmikeneko-play\x05local\0\0\x10\0\x01\0\0\0\0";

static KEY: Mutex<Option<[u8; 32]>> = Mutex::new(None);

pub(crate) fn set_account(id: Option<&str>) {
    if let Ok(mut key) = KEY.lock() {
        *key = id.filter(|id| !id.is_empty()).map(key_of);
    }
}

fn key_of(account: &str) -> [u8; 32] {
    let mut key = [0; 32];
    key.copy_from_slice(digest::digest(&digest::SHA256, format!("mikeneko play 1 {account}").as_bytes()).as_ref());
    key
}

fn key() -> Option<[u8; 32]> {
    *KEY.lock().ok()?
}

fn cipher(key: &[u8; 32]) -> Option<aead::LessSafeKey> {
    aead::UnboundKey::new(&aead::AES_256_GCM, key).ok().map(aead::LessSafeKey::new)
}

fn random<const N: usize>() -> Option<[u8; N]> {
    let mut bytes = [0; N];
    ring::rand::SystemRandom::new().fill(&mut bytes).ok().map(|()| bytes)
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

fn packet(key: &[u8; 32], text: &str, nonce: [u8; NONCE]) -> Option<Vec<u8>> {
    let mut sealed = text.as_bytes().to_vec();
    cipher(key)?.seal_in_place_append_tag(aead::Nonce::assume_unique_for_key(nonce), aead::Aad::empty(), &mut sealed).ok()?;
    let sealed = [&nonce[..], &sealed].concat();
    let length = (sealed.len() + sealed.len().div_ceil(255)) as u16;
    let mut out = [HEAD, &length.to_be_bytes()].concat();
    for text in sealed.chunks(255) {
        out.push(text.len() as u8);
        out.extend_from_slice(text);
    }
    Some(out)
}

/// The packet's number (random, never the same twice) and its text, if it's for this account.
fn open(key: &[u8; 32], packet: &[u8]) -> Option<(String, String)> {
    let mut rest = packet.strip_prefix(HEAD)?.get(2..)?;
    let mut sealed = Vec::with_capacity(rest.len());
    while let [length, after @ ..] = rest {
        sealed.extend_from_slice(after.get(..*length as usize)?);
        rest = &after[*length as usize..];
    }
    let nonce: [u8; NONCE] = sealed.get(..NONCE)?.try_into().ok()?;
    let mut body = sealed.split_off(NONCE);
    let text = cipher(key)?.open_in_place(aead::Nonce::assume_unique_for_key(nonce), aead::Aad::empty(), &mut body).ok()?;
    Some((hex(&nonce), String::from_utf8(text.to_vec()).ok()?))
}

/// A packet heard on the network.
pub(crate) fn read(packet: &[u8], address: Option<IpAddr>) -> Option<Heard> {
    let (nonce, text) = open(&key()?, packet)?;
    Some(Heard { address, nonce, message: serde_json::from_str(&text).ok()? })
}

/// A long text (the queue), compressed, in parts that each fit in a packet.
fn split(text: &str) -> Vec<String> {
    let mut encoder = flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::best());
    let whole = encoder.write_all(text.as_bytes()).and_then(|()| encoder.finish()).unwrap_or_default();
    whole.chunks(720).map(|part| STANDARD.encode(part)).collect()
}

fn join(parts: &[String]) -> Option<String> {
    let mut whole = Vec::new();
    for part in parts {
        whole.extend(STANDARD.decode(part).ok()?);
    }
    let mut text = String::new();
    flate2::read::ZlibDecoder::new(&whole[..]).take(1_000_000).read_to_string(&mut text).ok()?;
    Some(text)
}

/// A message of another device, still to be looked at.
#[derive(Debug, Clone)]
pub struct Heard {
    address: Option<IpAddr>,
    nonce: String,
    message: Value,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Device {
    pub id: String,
    pub name: String,
    /// `phone`, `tv` or `pc`.
    pub kind: String,
    /// Empty: it doesn't have the sound.
    pub title: String,
    pub artist: String,
    pub image: Option<String>,
    /// The song's id; none: nothing, or a file of that device (it can be commanded, not gone on with here).
    pub track: Option<String>,
    pub playing: bool,
    pub loading: bool,
    pub live: bool,
    pub position: u64,
    /// In milliseconds; 0: unknown (a live radio).
    pub duration: u64,
    pub speed: f64,
    /// When it took the sound (milliseconds); 0: it doesn't have it.
    pub since: u64,
    /// It has the sound but hasn't played for long, or got it from a device that left: "play" starts where it's pressed.
    pub cold: bool,
    /// Its queue: the version, and the song's place in it.
    pub queue: String,
    pub index: Option<usize>,
    pub shuffle: bool,
    /// 0: off, 1: all, 2: one.
    pub repeat: u8,
    /// From 0 to 1; none: it can't be set.
    pub volume: Option<f32>,
    /// The audio effect of its song, and the one kept for all.
    pub effect: Preset,
    pub kept: Preset,
    /// It copies another device.
    follows: bool,
    /// Its player is open: it shows the wave of the one with the sound.
    wave: bool,
    /// Where to talk straight to it.
    address: Option<SocketAddr>,
    /// When `position` was true, and the last time it was heard of.
    at: Instant,
    heard: Instant,
}

impl Default for Device {
    fn default() -> Device {
        Device {
            id: String::new(),
            name: String::new(),
            kind: String::new(),
            title: String::new(),
            artist: String::new(),
            image: None,
            track: None,
            playing: false,
            loading: false,
            live: false,
            position: 0,
            duration: 0,
            speed: 1.0,
            since: 0,
            cold: false,
            queue: String::new(),
            index: None,
            shuffle: false,
            repeat: 0,
            volume: None,
            effect: Preset::Normal,
            kept: Preset::Normal,
            follows: false,
            wave: false,
            address: None,
            at: Instant::now(),
            heard: Instant::now(),
        }
    }
}

impl Device {
    /// Where its song is now: what it said, plus the time since then.
    pub fn position_now(&self) -> u64 {
        let since = if self.playing && !self.loading { self.at.elapsed().as_millis() as f64 * self.speed } else { 0.0 };
        let at = self.position + since as u64;
        if self.duration > 0 { at.min(self.duration) } else { at }
    }

    /// Its song, as told in its state (its queue has more about it).
    pub fn song(&self) -> Track {
        Track {
            id: self.track.clone().unwrap_or_else(|| format!("file {} {}", self.id, self.title)),
            title: self.title.clone(),
            artists: self.artist.clone(),
            thumbnail: self.image.as_deref().map(|u| sized(u, 240)),
            cover: self.image.as_deref().map(large),
            duration: u32::try_from(self.duration / 1000).ok().filter(|s| *s > 0),
            live: self.live,
            ..Track::default()
        }
    }

    fn rank(&self) -> Rank<'_> {
        (self.playing, self.since, !self.cold, &self.id)
    }
}

/// Playing first, then the last one that took the sound, then the one that really had it, then the id.
type Rank<'a> = (bool, u64, bool, &'a str);

/// The device that has the sound, among `devices` and this one (`here`); none: this one, or nobody. All the devices make
/// the same choice.
fn sound_holder<'a>(devices: &'a [Device], here: Option<Rank<'_>>) -> Option<&'a Device> {
    let best = devices.iter().filter(|d| d.since > 0 && !d.title.is_empty()).max_by(|a, b| a.rank().cmp(&b.rank()))?;
    here.is_none_or(|here| best.rank() > here).then_some(best)
}

/// What this computer plays, told to the others.
#[derive(Debug, Clone, Copy, Default)]
pub struct Here<'a> {
    pub queue: &'a [Track],
    pub index: Option<usize>,
    /// In milliseconds.
    pub position: u64,
    /// In milliseconds; 0: unknown.
    pub duration: u64,
    pub speed: f64,
    pub playing: bool,
    pub loading: bool,
    pub shuffle: bool,
    pub repeat: u8,
    pub volume: Option<f32>,
    pub effect: Preset,
    pub kept: Preset,
    /// The player is open: the wave shows.
    pub wave: bool,
}

impl Here<'_> {
    fn track(&self) -> Option<&Track> {
        self.queue.get(self.index?)
    }

    /// The part of the queue told to the others: around the song, the same while the song stays in the same slice.
    fn window(&self) -> Vec<&Track> {
        let first = (self.index.unwrap_or(0).saturating_sub(BEFORE) / BEFORE * BEFORE).min(self.queue.len());
        let last = (first + 2 * BEFORE + AFTER).min(self.queue.len());
        self.queue[first..last].iter().filter(|t| is_id(&t.id)).collect()
    }
}

/// A queue to play, passed from one device to another.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Queue {
    pub index: usize,
    /// In milliseconds.
    pub position: u64,
    pub tracks: Vec<Track>,
    /// The places of the songs before the shuffle; empty: not shuffled.
    pub plain: Vec<usize>,
    pub shuffle: bool,
    pub repeat: u8,
    /// Similar songs come after these.
    pub mix: bool,
    /// The audio effect of the song, and the one kept for all (an older version doesn't say).
    pub effects: Option<(Preset, Preset)>,
}

/// What the wave's thread sends, while another device shows it.
struct Wave {
    tap: Arc<Tap>,
    track: String,
    /// Where the song was (milliseconds), when, and its speed.
    place: (f64, Instant, f64),
    me: String,
    to: Vec<SocketAddr>,
}

/// What the app has to do, because of another device.
#[derive(Debug, Clone, PartialEq)]
pub enum Order {
    Pause,
    Play,
    Next,
    /// `restart`: first back to the start of the song.
    Previous { restart: bool },
    /// To this place of the song (milliseconds).
    Seek(u64),
    /// This song of the queue.
    Choose(String),
    PlayNext(Track),
    Enqueue(Track),
    Remove(String),
    /// The first song goes to the place of the second.
    Move(String, String),
    Shuffle(bool),
    Repeat(u8),
    Volume(f32),
    /// This audio effect; `true`: for all the songs.
    Effect(Preset, bool),
    Stop,
    /// Plays this queue here.
    Start(Queue),
    /// The sound is on another device: the player here is emptied, and what's shown is a copy ([`Remote::elsewhere`]).
    Follow,
    /// The copied device changed.
    Mirror,
    /// The queue of the copied device, and the places of its songs before the shuffle.
    Queue(Vec<Track>, Vec<usize>),
    /// The copied device is gone: its song stays here, paused at this place, of this length (milliseconds).
    Park(u64, u64),
    /// All was stopped there.
    Close,
    /// That device doesn't answer.
    Silent(String),
}

struct Sending {
    number: String,
    to: String,
    parts: Vec<String>,
}

struct Receiving {
    number: String,
    from: String,
    /// Empty: none came yet.
    parts: Vec<Option<String>>,
    /// The last part, or the last time the missing ones were asked for.
    at: Instant,
    asked: u32,
}

impl Receiving {
    fn new(number: &str, from: &str, count: usize) -> Receiving {
        Receiving { number: number.into(), from: from.into(), parts: vec![None; count], at: Instant::now(), asked: 0 }
    }

    fn missing(&self) -> Vec<usize> {
        self.parts.iter().enumerate().filter(|(_, p)| p.is_none()).map(|(i, _)| i).take(60).collect()
    }

    /// Adds a part; the whole once they're all there.
    fn add(&mut self, at: usize, part: &Value) -> Option<Value> {
        self.parts[at] = part.as_str().map(str::to_string);
        self.at = Instant::now();
        let parts: Vec<String> = self.parts.iter().cloned().collect::<Option<_>>()?;
        serde_json::from_str(&join(&parts)?).ok()
    }
}

/// Waiting for a device to have the queue sent to it.
struct Waiting {
    id: String,
    /// The music moves there (not a song started on the device that already has the sound).
    moves: bool,
    at: Instant,
    tries: u32,
}

/// The parts of this computer's queue the others asked for.
enum View {
    All,
    Parts(Vec<usize>),
}

pub struct Remote {
    me: String,
    name: String,
    devices: Vec<Device>,
    /// The device that has the sound, copied here; none: it's this computer, or nobody.
    following: Option<Device>,
    /// When this computer took the sound; 0: it doesn't have it.
    since: u64,
    /// The latest such time heard of: taking the sound is doing better.
    latest: u64,
    playing: bool,
    stopped: Option<Instant>,
    /// The sound was asked for here: its song may still be on its way.
    taking: Option<Instant>,
    /// The song just sent to the copied device.
    expected: Option<(Instant, String)>,
    known: HashMap<String, u64>,
    said: Option<(Instant, String)>,
    asked: bool,
    sending: Option<Sending>,
    receiving: Option<Receiving>,
    done: VecDeque<String>,
    waiting: Option<Waiting>,
    /// The version of the queue copied here, and the one on its way.
    seen: String,
    viewing: Option<Receiving>,
    view: Option<View>,
    view_sent: Option<Instant>,
    /// The parts of this computer's queue, for its version.
    parts: (String, Vec<String>),
    volume: Option<f32>,
    volume_sent: Option<Instant>,
    orders: Vec<Order>,
    /// Where the packets go (the network; the other side, in tests).
    post: fn(Vec<Vec<u8>>, Vec<SocketAddr>),
    /// The wave of the copied device.
    far: Arc<Tap>,
    /// What its thread sends, and whether it runs.
    wave: Arc<Mutex<(Option<Wave>, bool)>>,
}

impl Default for Remote {
    fn default() -> Self {
        let name = std::fs::read_to_string("/proc/sys/kernel/hostname").map(|n| n.trim().to_string()).unwrap_or_default();
        Remote {
            me: hex(&random::<8>().unwrap_or_default()),
            name: if name.is_empty() { "Linux".into() } else { name },
            devices: Vec::new(),
            following: None,
            since: 0,
            latest: 0,
            playing: false,
            stopped: None,
            taking: None,
            expected: None,
            known: HashMap::new(),
            said: None,
            asked: false,
            sending: None,
            receiving: None,
            done: VecDeque::new(),
            waiting: None,
            seen: String::new(),
            viewing: None,
            view: None,
            view_sent: None,
            parts: Default::default(),
            volume: None,
            volume_sent: None,
            orders: Vec::new(),
            post: crate::nearby::post,
            far: Arc::new(Tap::new()),
            wave: Arc::default(),
        }
    }
}

fn seconds() -> u64 {
    crate::account::now_ms() / 1000
}

fn short(text: &str, most: usize) -> String {
    text.chars().take(most).collect()
}

fn https(url: &str) -> Option<String> {
    url.starts_with("https://").then(|| url.to_string())
}

/// An id of YouTube (not a file of a device).
pub fn is_id(id: &str) -> bool {
    id.len() == 11 && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

/// A song of the queue, in short: id, title, artist, picture, seconds, album, the album's and artist's ids, type, live.
fn write_track(t: &Track) -> Value {
    let picture = t.cover.as_deref().or(t.thumbnail.as_deref()).map(|u| sized(u, 544)).unwrap_or_default();
    let text = |s: &Option<String>| s.clone().unwrap_or_default();
    json!([t.id, t.title, t.artists, picture, t.duration.map_or(-1, i64::from), text(&t.album), text(&t.album_id), text(&t.artist_id), text(&t.music_type), u8::from(t.live)])
}

fn read_track(from: &Value) -> Option<Track> {
    let text = |at: usize| from[at].as_str().filter(|s| !s.is_empty()).map(str::to_string);
    let picture = text(3).and_then(|u| https(&u));
    Some(Track {
        id: text(0).filter(|id| is_id(id))?,
        title: text(1).unwrap_or_default(),
        artists: text(2).unwrap_or_default(),
        thumbnail: picture.as_deref().map(|u| sized(u, 240)),
        cover: picture.as_deref().map(large),
        duration: from[4].as_i64().and_then(|s| u32::try_from(s).ok()),
        album: text(5),
        album_id: text(6),
        artist_id: text(7),
        music_type: text(8),
        live: from[9].as_i64() == Some(1),
    })
}

fn read_tracks(whole: &Value) -> Option<(Vec<Track>, Vec<usize>)> {
    let tracks: Vec<Track> = whole["q"].as_array()?.iter().map(read_track).collect::<Option<_>>()?;
    let plain = whole["u"].as_array().map(|u| u.iter().filter_map(Value::as_u64).map(|i| i as usize).filter(|i| *i < tracks.len()).collect()).unwrap_or_default();
    Some((tracks, plain))
}

fn read_repeat(from: &Value) -> u8 {
    REPEATS.iter().position(|name| from.as_str() == Some(name)).unwrap_or(0) as u8
}

fn indexes(from: &Value) -> Vec<usize> {
    from.as_array().map(|l| l.iter().filter_map(Value::as_u64).map(|i| i as usize).take(60).collect()).unwrap_or_default()
}

/// A part's place and how many there are.
fn place(message: &Value) -> Option<(usize, usize)> {
    let count = message["de"].as_u64().filter(|n| (1..=200).contains(n))? as usize;
    let at = message["p"].as_u64().filter(|at| (*at as usize) < count)? as usize;
    Some((at, count))
}

impl Remote {
    pub fn devices(&self) -> &[Device] {
        &self.devices
    }

    /// A made-up device, for the pictures of the app (`shots.rs`). With a song: it has the sound.
    #[doc(hidden)]
    pub fn pretend(&mut self, name: &str, kind: &str, song: Option<&Track>, playing: bool) {
        let device = Device {
            id: name.into(),
            name: name.into(),
            kind: kind.into(),
            title: song.map(|t| t.title.clone()).unwrap_or_default(),
            artist: song.map(|t| t.artists.clone()).unwrap_or_default(),
            track: song.map(|t| t.id.clone()),
            playing,
            position: 83_000,
            duration: song.and_then(|t| t.duration).unwrap_or(0) as u64 * 1000,
            since: u64::from(song.is_some()),
            volume: Some(0.4),
            ..Device::default()
        };
        if song.is_some() {
            self.following = Some(device.clone());
        }
        self.devices.push(device);
    }

    /// The device that has the sound, copied here; none: it's this computer (or nobody plays).
    pub fn elsewhere(&self) -> Option<&Device> {
        self.following.as_ref()
    }

    /// The queue of the copied device is here.
    pub fn has_queue(&self) -> bool {
        self.following.as_ref().is_some_and(|d| !d.queue.is_empty() && d.queue == self.seen)
    }

    /// The device the music is moving to.
    pub fn passing(&self) -> Option<&str> {
        self.waiting.as_ref().filter(|w| w.moves).map(|w| w.id.as_str())
    }

    /// What there is to do, in order.
    pub fn orders(&mut self) -> Vec<Order> {
        std::mem::take(&mut self.orders)
    }

    fn write(&self, mut message: Value, to: Option<&str>) -> Option<Vec<u8>> {
        message["i"] = json!(self.me);
        message["s"] = json!(seconds());
        if let Some(to) = to {
            message["a"] = json!(to);
        }
        packet(&key()?, &message.to_string(), random()?)
    }

    fn send(&self, message: Value, to: Option<&str>) {
        if let Some(packet) = self.write(message, to) {
            (self.post)(vec![packet], self.addresses(to));
        }
    }

    /// Where to talk straight to `to`, or to all.
    fn addresses(&self, to: Option<&str>) -> Vec<SocketAddr> {
        self.devices.iter().filter(|d| to.is_none_or(|to| d.id == to)).filter_map(|d| d.address).collect()
    }

    /// The wave of the copied device, to show here.
    pub fn far(&self) -> Arc<Tap> {
        self.far.clone()
    }

    /// Another device shows the wave of what plays here.
    pub fn wave_wanted(&self) -> bool {
        self.following.is_none() && self.since > 0 && self.devices.iter().any(|d| d.follows && d.wave)
    }

    /// Sends the wave of `tap` while another device shows it: called at each tick with where the song is.
    pub fn send_wave(&self, tap: Option<Arc<Tap>>, here: &Here) {
        let song = here.track().filter(|t| here.playing && !here.loading && is_id(&t.id));
        let next = tap.zip(song).filter(|_| self.wave_wanted()).map(|(tap, track)| Wave {
            tap,
            track: track.id.clone(),
            place: (here.position as f64, Instant::now(), here.speed),
            me: self.me.clone(),
            to: self.addresses(None),
        });
        let Ok(mut wave) = self.wave.lock() else { return };
        wave.0 = next;
        if wave.0.is_some() && !wave.1 {
            wave.1 = true;
            let wave = self.wave.clone();
            let post = self.post;
            let _ = std::thread::Builder::new().name("wave".into()).spawn(move || {
                let mut next = 0;
                loop {
                    std::thread::sleep(Duration::from_millis(80));
                    let packet = {
                        let Ok(mut wave) = wave.lock() else { return };
                        let Some(w) = &wave.0 else {
                            wave.1 = false;
                            return;
                        };
                        let Some(coming) = w.tap.coming(&mut next) else { continue };
                        let now = w.place.0 + w.place.1.elapsed().as_secs_f64() * 1000.0 * w.place.2;
                        let hits: Vec<Value> = coming.hits.iter().map(|(at, hard)| json!([(at - coming.from) as i64, (hard * 100.0).round() as i64])).collect();
                        let message = json!({ "k": "onde", "v": w.track, "p": (now + coming.from) as i64, "b": STANDARD.encode(&coming.bands), "c": hits, "i": w.me, "s": seconds() });
                        key().and_then(|key| packet(&key, &message.to_string(), random()?)).map(|packet| (packet, w.to.clone()))
                    };
                    if let Some((packet, to)) = packet {
                        post(vec![packet], to);
                    }
                }
            });
        }
    }

    /// The wave follows the copied song.
    fn move_wave(&self) {
        if let Some(d) = &self.following {
            self.far.far_at(d.position_now() as f64, if d.playing && !d.loading { d.speed } else { 0.0 });
        }
    }

    fn send_parts(&self, which: impl Iterator<Item = usize>) {
        let Some(s) = &self.sending else { return };
        let count = s.parts.len();
        let packets = which.filter_map(|at| self.write(json!({ "k": "file", "n": s.number, "p": at, "de": count, "d": s.parts.get(at)? }), Some(&s.to))).collect();
        (self.post)(packets, self.addresses(Some(&s.to)));
    }

    // ------------------------------------------------------------------ who has the sound

    fn claim(&mut self) {
        self.since = crate::account::now_ms().max(self.latest + 1);
        self.latest = self.since;
    }

    /// Paused for long, or never played here.
    fn cold(&self) -> bool {
        !self.playing && self.stopped.is_none_or(|at| at.elapsed() > COLD)
    }

    /// On each news: this computer, or the one to copy.
    fn decide(&mut self) {
        let here = (self.since > 0 && self.following.is_none()).then(|| (self.playing, self.since, !self.cold(), self.me.as_str()));
        if let Some(holder) = sound_holder(&self.devices, here).cloned() {
            return self.follow(holder);
        }
        let Some(before) = self.following.take() else { return };
        let said = self.devices.iter().find(|d| d.id == before.id);
        if said.is_some_and(|d| d.follows) {
            // It gave the sound to another one, not heard yet
            self.following = Some(before);
            return;
        }
        if said.is_some_and(|d| d.title.is_empty()) {
            self.orders.push(Order::Close);
        } else {
            // Gone: the song stays, paused, and will go on from here
            self.since = before.since;
            self.stopped = None;
            self.orders.push(Order::Park(before.position_now(), before.duration));
        }
        self.seen.clear();
        self.viewing = None;
        self.expected = None;
        self.said = None;
    }

    fn follow(&mut self, holder: Device) {
        if self.following.as_ref() == Some(&holder) {
            return;
        }
        if self.following.as_ref().is_none_or(|d| d.id != holder.id) {
            self.seen.clear();
            self.viewing = None;
            self.expected = None;
            self.volume = None;
            self.said = None;
            self.far.go_far();
            self.orders.push(Order::Follow);
        }
        self.since = 0;
        self.playing = false;
        self.taking = None;
        self.waiting.take_if(|w| w.moves && w.id == holder.id);
        if !holder.queue.is_empty() && holder.queue != self.seen && self.viewing.as_ref().is_none_or(|v| v.number != holder.queue) {
            self.viewing = Some(Receiving::new(&holder.queue, &holder.id, 0));
            self.following = Some(holder);
            self.command("vue", json!({}));
        } else {
            self.following = Some(holder);
        }
        self.move_wave();
        self.orders.push(Order::Mirror);
    }

    /// The sound comes here. The device that had it, as it was.
    pub fn take_over(&mut self) -> Option<Device> {
        let from = self.following.take()?;
        self.claim();
        self.taking = Some(Instant::now());
        self.seen.clear();
        self.viewing = None;
        self.expected = None;
        self.volume = None;
        self.said = None;
        Some(from)
    }

    /// The song here is at another place: told at the next tick.
    pub fn moved(&mut self) {
        self.said = None;
    }

    /// Nothing plays here any more.
    pub fn let_go(&mut self) {
        if self.following.is_none() {
            self.since = 0;
            self.playing = false;
            self.said = None;
        }
    }

    /// The app closes: the others keep the song, paused, without waiting for 16 s.
    pub fn leave(&mut self, here: &Here) {
        if self.following.is_none() && self.since > 0 && here.track().is_some() && key().is_some() {
            self.playing = false;
            let mut state = self.state(here);
            state["z"] = json!(true);
            state["fin"] = json!(true);
            self.send(state, None);
            // (it leaves from another thread: the time it needs)
            std::thread::sleep(Duration::from_millis(40));
        }
        self.since = 0;
    }

    fn state(&self, here: &Here) -> Value {
        let mut state = json!({ "k": "etat", "nom": short(&self.name, 50), "g": "pc" });
        if self.following.is_some() {
            state["suit"] = json!(true);
            state["on"] = json!(here.wave);
        } else if let Some(track) = here.track().filter(|_| self.since > 0) {
            let picture = track.thumbnail.clone().filter(|u| u.starts_with("https://") && u.len() < 300).unwrap_or_default();
            let window = here.window();
            let more = json!({
                "t": short(&track.title, 100),
                "c": short(&track.artists, 60),
                "m": picture,
                "v": if is_id(&track.id) { track.id.as_str() } else { "" },
                "p": here.position,
                "j": self.playing,
                "l": if track.live { 0 } else { here.duration },
                "r": here.speed,
                "d": self.since,
                "f": version(&window),
                "x": window.iter().position(|t| t.id == track.id).map_or(-1, |i| i as i64),
                "h": here.shuffle,
                "b": REPEATS[usize::from(here.repeat).min(2)],
                "w": false,
                "e": here.volume.map_or(-1, |v| (v * 100.0).round() as i64),
                "fx": here.effect.id(),
                "fk": here.kept.id(),
            });
            if let (Value::Object(state), Value::Object(more)) = (&mut state, more) {
                state.extend(more);
            }
            for (name, on) in [("z", self.cold()), ("o", here.loading), ("dir", track.live)] {
                if on {
                    state[name] = json!(true);
                }
            }
        }
        state
    }

    /// Called several times a second, and after each message: says what changed, and asks again what wasn't answered.
    pub fn tick(&mut self, here: &Here) {
        // Music started here when no one else has the sound: it's this computer's
        self.taking.take_if(|at| here.playing || at.elapsed() > Duration::from_secs(3));
        if self.following.is_none() {
            let playing = here.track().is_some() && (here.playing || self.taking.is_some());
            if playing && !self.playing {
                self.claim();
            } else if self.playing && !playing {
                self.stopped = Some(Instant::now());
            }
            self.playing = playing;
        }
        if key().is_none() {
            self.devices.clear();
            self.waiting = None;
            self.asked = false;
            return self.decide();
        }
        self.devices.retain(|d| d.heard.elapsed() < GONE);
        if !self.asked {
            self.asked = true;
            self.send(json!({ "k": "qui" }), None);
        }
        self.decide();
        let now = match &self.following {
            Some(d) => format!("suit {} {}", d.id, here.wave),
            None => format!("{} {} {} {:?} {} {} {} {} {} {:?}", here.effect.id(), here.kept.id(), self.since, here.track().map(|t| &t.id), version(&here.window()), self.playing, here.loading, here.shuffle, here.repeat, here.volume.map(|v| (v * 100.0) as u32)),
        };
        if self.said.as_ref().is_none_or(|(at, said)| at.elapsed() >= EVERY || *said != now) {
            self.send(self.state(here), None);
            self.said = Some((Instant::now(), now));
        }
        self.send_view(here);
        self.ask_missing();
        self.send_volume();
        self.wait();
    }

    /// Asks for the parts of a queue that didn't come.
    fn ask_missing(&mut self) {
        if let Some(r) = &mut self.receiving
            && r.at.elapsed() > Duration::from_millis(350)
        {
            r.at = Instant::now();
            r.asked += 1;
            if r.asked > 8 {
                self.receiving = None;
            } else {
                let (message, from) = (json!({ "k": "manque", "n": r.number, "l": r.missing() }), r.from.clone());
                self.send(message, Some(&from));
            }
        }
        let Some(v) = &mut self.viewing else { return };
        let (every, most) = if v.parts.is_empty() { (AGAIN, 6) } else { (Duration::from_millis(350), 8) };
        if v.at.elapsed() > every {
            v.at = Instant::now();
            v.asked += 1;
            let more = if v.parts.is_empty() { json!({}) } else { json!({ "l": v.missing() }) };
            if v.asked > most {
                self.viewing = None; // (asked again at its next state)
            } else {
                self.command("vue", more);
            }
        }
    }

    fn wait(&mut self) {
        let Some(w) = self.waiting.as_mut().filter(|w| w.at.elapsed() >= AGAIN) else { return };
        w.at = Instant::now();
        w.tries += 1;
        if w.tries < TRIES {
            // (the first part is enough: it asks for the others)
            return self.send_parts(std::iter::once(0));
        }
        let id = w.id.clone();
        self.waiting = None;
        self.orders.push(Order::Silent(self.devices.iter().find(|d| d.id == id).map_or_else(|| "MikeTune".into(), |d| d.name.clone())));
    }

    // ------------------------------------------------------------------ commanding the one that has the sound

    fn command(&self, name: &str, mut more: Value) {
        let Some(to) = &self.following else { return };
        more["k"] = json!("ordre");
        more["o"] = json!(name);
        self.send(more, Some(&to.id));
    }

    /// Shown at once; its own state then confirms.
    fn expect(&mut self, change: impl FnOnce(&mut Device)) {
        let Some(device) = &mut self.following else { return };
        device.position = device.position_now();
        device.at = Instant::now();
        change(device);
        if let Some(known) = self.devices.iter_mut().find(|d| d.id == device.id) {
            *known = device.clone();
        }
        self.move_wave();
        self.orders.push(Order::Mirror);
    }

    /// The copied device goes to `track`, at `index` of its queue: shown at once, without waiting for it to say so.
    pub fn show(&mut self, track: &Track, index: usize) {
        self.expected = Some((Instant::now(), track.id.clone()));
        self.expect(|d| {
            d.title = track.title.clone();
            d.artist = track.artists.clone();
            d.image = track.thumbnail.clone();
            d.track = Some(track.id.clone()).filter(|id| is_id(id));
            d.index = Some(index);
            d.playing = true;
            d.loading = true;
            d.live = track.live;
            d.position = 0;
            d.duration = if track.live { 0 } else { u64::from(track.duration.unwrap_or(0)) * 1000 };
            d.effect = d.kept;
        });
    }

    /// An audio effect for its song; `keep`: for all of them.
    pub fn effect(&mut self, preset: Preset, keep: bool) {
        self.command("effet", json!({ "v": preset.id(), "j": keep }));
        self.expect(|d| {
            d.effect = preset;
            if keep {
                d.kept = preset;
            }
        });
    }

    pub fn set_playing(&mut self, playing: bool) {
        self.command(if playing { "lire" } else { "pause" }, json!({}));
        self.expect(|d| d.playing = playing);
    }

    /// `to`: the song expected.
    pub fn next(&self, to: Option<&str>) {
        self.command("suivant", to.map_or_else(|| json!({}), |id| json!({ "v": id })));
    }

    pub fn previous(&self, to: Option<&str>) {
        self.command("precedent", to.map_or_else(|| json!({ "r": false }), |id| json!({ "r": false, "v": id })));
    }

    /// Moves its song to `position` (milliseconds).
    pub fn seek(&mut self, position: u64) {
        self.command("va", json!({ "p": position }));
        self.expect(|d| d.position = position);
    }

    pub fn choose(&self, id: &str) {
        self.command("choisir", json!({ "v": id }));
    }

    pub fn play_next(&self, track: &Track) {
        self.command("ensuite", json!({ "q": write_track(track) }));
    }

    pub fn enqueue(&self, track: &Track) {
        self.command("ajoute", json!({ "q": write_track(track) }));
    }

    pub fn remove(&self, id: &str) {
        self.command("retire", json!({ "v": id }));
    }

    pub fn shuffle(&mut self, on: bool) {
        self.command("melange", json!({ "j": on }));
        self.expect(|d| d.shuffle = on);
    }

    pub fn repeat(&mut self, mode: u8) {
        self.command("repete", json!({ "b": REPEATS[usize::from(mode).min(2)] }));
        self.expect(|d| d.repeat = mode);
    }

    /// Its volume, from 0 to 1 (a dragged slider asks for dozens: only some are sent, and the last one).
    pub fn set_volume(&mut self, level: f32) {
        if self.following.as_ref().is_none_or(|d| d.volume.is_none()) {
            return;
        }
        self.volume = Some(level.clamp(0.0, 1.0));
        self.expect(|d| d.volume = Some(level.clamp(0.0, 1.0)));
        self.send_volume();
    }

    fn send_volume(&mut self) {
        if self.volume_sent.is_some_and(|at| at.elapsed() < VOLUME_EVERY) {
            return;
        }
        if let Some(level) = self.volume.take() {
            self.volume_sent = Some(Instant::now());
            self.command("volume", json!({ "e": (level * 100.0).round() as u32 }));
        }
    }

    /// Sends `queue` to `to`, which plays it and so takes the sound. `fresh`: a song started here, for the device that
    /// already has the sound.
    pub fn hand(&mut self, to: &str, queue: &Queue, fresh: bool) {
        let tracks: Vec<Value> = queue.tracks.iter().map(write_track).collect();
        let whole = json!({ "i": queue.index, "p": queue.position, "x": queue.mix, "h": queue.shuffle, "b": REPEATS[usize::from(queue.repeat).min(2)], "u": queue.plain, "q": tracks });
        let mut whole = whole;
        if let Some((effect, kept)) = queue.effects {
            whole["fx"] = json!(effect.id());
            whole["fk"] = json!(kept.id());
        }
        let parts = split(&whole.to_string());
        let count = parts.len();
        self.sending = Some(Sending { number: hex(&random::<4>().unwrap_or_default()), to: to.to_string(), parts });
        self.waiting = Some(Waiting { id: to.to_string(), moves: !fresh, at: Instant::now(), tries: 0 });
        self.send_parts(0..count);
        if let Some(track) = queue.tracks.get(queue.index).filter(|_| fresh) {
            self.expected = Some((Instant::now(), track.id.clone()));
            self.expect(|d| {
                d.title = track.title.clone();
                d.artist = track.artists.clone();
                d.image = track.thumbnail.clone();
                d.track = Some(track.id.clone());
                d.index = None;
                d.playing = true;
                d.loading = true;
                d.live = track.live;
                d.position = 0;
                d.duration = if track.live { 0 } else { u64::from(track.duration.unwrap_or(0)) * 1000 };
                (d.shuffle, d.repeat) = (queue.shuffle, queue.repeat);
                if let Some((effect, kept)) = queue.effects {
                    (d.effect, d.kept) = (effect, kept);
                }
            });
        }
    }

    // ------------------------------------------------------------------ what the others say

    /// A message heard on the network: what it asks for goes to [`Remote::orders`].
    pub fn hear(&mut self, heard: Heard) {
        let Heard { address, nonce, message } = heard;
        let text = |name: &str| message[name].as_str().unwrap_or_default().to_string();
        let yes = |name: &str| message[name].as_bool() == Some(true);
        let from = text("i");
        let now = seconds();
        if from.is_empty() || from == self.me || message["s"].as_u64().is_none_or(|s| s.abs_diff(now) > AGE) {
            return;
        }
        self.known.retain(|_, at| now.saturating_sub(*at) <= 2 * AGE);
        if self.known.insert(nonce, now).is_some() {
            return;
        }
        let to = text("a");
        if !to.is_empty() && to != self.me {
            return;
        }
        match text("k").as_str() {
            // (told again at the next tick)
            "qui" => self.said = None,
            "etat" => {
                // A time in the future (a clock that's off) must not hold the sound for ever
                let since = message["d"].as_u64().unwrap_or(0).min(crate::account::now_ms() + AGE * 1000);
                self.latest = self.latest.max(since);
                let said = Device {
                    id: from.clone(),
                    name: Some(text("nom")).filter(|n| !n.trim().is_empty()).unwrap_or_else(|| "MikeTune".into()),
                    kind: text("g"),
                    title: text("t"),
                    artist: text("c"),
                    image: https(&text("m")),
                    track: Some(text("v")).filter(|id| is_id(id)),
                    playing: yes("j"),
                    loading: yes("o"),
                    live: yes("dir"),
                    position: message["p"].as_u64().unwrap_or(0),
                    duration: message["l"].as_u64().unwrap_or(0),
                    speed: message["r"].as_f64().filter(|r| (0.1..8.0).contains(r)).unwrap_or(1.0),
                    since,
                    cold: yes("z"),
                    queue: text("f"),
                    index: message["x"].as_u64().map(|i| i as usize),
                    shuffle: yes("h"),
                    repeat: read_repeat(&message["b"]),
                    volume: message["e"].as_u64().filter(|e| *e <= 100).map(|e| e as f32 / 100.0),
                    effect: Preset::of(&text("fx")),
                    kept: Preset::of(&text("fk")),
                    follows: yes("suit"),
                    wave: yes("on"),
                    address: address.zip(message["u"].as_u64().and_then(|p| u16::try_from(p).ok()).filter(|p| *p > 0)).map(SocketAddr::from),
                    ..Device::default()
                };
                let copied = self.following.as_ref().is_some_and(|d| d.id == from);
                if copied && let Some((at, track)) = &self.expected {
                    // (it hasn't got the song just sent yet: the one before doesn't come back on screen)
                    if said.since > 0 && !yes("fin") && said.track.as_ref() != Some(track) && at.elapsed() < HOLD {
                        self.devices.iter_mut().filter(|d| d.id == from).for_each(|d| d.heard = Instant::now());
                        return;
                    }
                    self.expected = None;
                }
                self.devices.retain(|d| d.id != from);
                if !yes("fin") {
                    self.devices.push(said);
                    self.devices.sort_by_cached_key(|d| (d.name.to_lowercase(), d.id.clone()));
                } else if copied {
                    // (it closes and leaves the song: kept where it left it)
                    self.following = Some(said);
                }
                self.decide();
            }
            "vue" => self.view_part(&from, &message),
            "onde" if self.following.as_ref().is_some_and(|d| d.id == from && d.track.as_deref() == Some(text("v").as_str())) => {
                let (Some(at), Ok(bands)) = (message["p"].as_f64(), STANDARD.decode(text("b"))) else { return };
                let hits = message["c"].as_array().map(Vec::as_slice).unwrap_or_default();
                self.far.far_frames(at, &bands, hits.iter().filter_map(|h| Some((at + h[0].as_f64()?, h[1].as_f64()? as f32 / 100.0))));
            }
            // (all the rest is for one device: no order is for everybody)
            _ if to.is_empty() => {}
            "ordre" => self.obey(&message),
            "manque" if self.sending.as_ref().is_some_and(|s| s.number == text("n") && s.to == from) => self.send_parts(indexes(&message["l"]).into_iter()),
            "recu" if self.sending.as_ref().is_some_and(|s| s.number == text("n") && s.to == from) => self.waiting = None,
            "file" => {
                if let Some(queue) = self.part(&from, &message) {
                    if self.take_over().is_none() {
                        self.claim();
                        self.taking = Some(Instant::now());
                    }
                    self.orders.push(Order::Start(queue));
                }
            }
            _ => {}
        }
    }

    fn obey(&mut self, message: &Value) {
        // Not (or no longer) the one with the sound: the other one learns it
        self.said = None;
        if self.following.is_some() {
            return;
        }
        let song = |name: &str| message[name].as_str().filter(|id| is_id(id)).map(str::to_string);
        let on = message["j"].as_bool() == Some(true);
        let order = match message["o"].as_str().unwrap_or_default() {
            "pause" => Some(Order::Pause),
            "lire" => Some(Order::Play),
            "suivant" => Some(Order::Next),
            "precedent" => Some(Order::Previous { restart: message["r"].as_bool() != Some(false) }),
            "va" => message["p"].as_u64().map(Order::Seek),
            "choisir" => song("v").map(Order::Choose),
            "ensuite" => read_track(&message["q"]).map(Order::PlayNext),
            "ajoute" => read_track(&message["q"]).map(Order::Enqueue),
            "retire" => song("v").map(Order::Remove),
            "deplace" => song("v").zip(song("w")).map(|(id, at)| Order::Move(id, at)),
            "melange" => Some(Order::Shuffle(on)),
            "repete" => Some(Order::Repeat(read_repeat(&message["b"]))),
            "volume" => message["e"].as_u64().filter(|e| *e <= 100).map(|e| Order::Volume(e as f32 / 100.0)),
            "arret" => Some(Order::Stop),
            "effet" => Some(Order::Effect(Preset::of(message["v"].as_str().unwrap_or_default()), on)),
            "vue" => {
                self.view = Some(match (self.view.take(), message["l"].is_array()) {
                    (Some(View::All), _) | (_, false) => View::All,
                    (Some(View::Parts(mut parts)), true) => {
                        parts.extend(indexes(&message["l"]));
                        View::Parts(parts)
                    }
                    (None, true) => View::Parts(indexes(&message["l"])),
                });
                None
            }
            _ => None,
        };
        self.orders.extend(order);
    }

    /// This computer's queue, to all the devices that copy it.
    fn send_view(&mut self, here: &Here) {
        let Some(view) = self.view.take().filter(|_| self.following.is_none()) else { return };
        let window = here.window();
        let now = version(&window);
        if self.parts.0 != now {
            let tracks: Vec<Value> = window.iter().map(|t| write_track(t)).collect();
            self.parts = (now, split(&json!({ "q": tracks, "u": [] }).to_string()));
        }
        let (now, parts) = &self.parts;
        let which = match view {
            // (asked by two devices at once)
            View::All if self.view_sent.is_some_and(|at| at.elapsed() < Duration::from_millis(700)) => return,
            View::All => {
                self.view_sent = Some(Instant::now());
                (0..parts.len()).collect()
            }
            View::Parts(mut which) => {
                which.sort_unstable();
                which.dedup();
                which
            }
        };
        let packets = which.into_iter().filter_map(|at| self.write(json!({ "k": "vue", "n": now, "p": at, "de": parts.len(), "d": parts.get(at)? }), None)).collect();
        (self.post)(packets, self.addresses(None));
    }

    /// A part of the copied device's queue.
    fn view_part(&mut self, from: &str, message: &Value) {
        let Some(holder) = self.following.as_ref().filter(|d| d.id == from) else { return };
        let version = message["n"].as_str().unwrap_or_default();
        let Some((at, count)) = place(message) else { return };
        if version.is_empty() || version != holder.queue || version == self.seen {
            return;
        }
        if self.viewing.as_ref().is_none_or(|v| v.number != version || v.from != from || v.parts.len() != count) {
            self.viewing = Some(Receiving::new(version, from, count));
        }
        let Some(whole) = self.viewing.as_mut().and_then(|v| v.add(at, &message["d"])) else { return };
        self.viewing = None;
        if let Some((tracks, plain)) = read_tracks(&whole) {
            self.seen = version.to_string();
            self.orders.push(Order::Queue(tracks, plain));
            self.orders.push(Order::Mirror);
        }
    }

    /// A part of a queue to play here.
    fn part(&mut self, from: &str, message: &Value) -> Option<Queue> {
        let number = message["n"].as_str().filter(|n| !n.is_empty())?;
        let (at, count) = place(message)?;
        if self.done.iter().any(|n| n == number) {
            // (it didn't hear the answer)
            if at == 0 {
                self.send(json!({ "k": "recu", "n": number }), Some(from));
            }
            return None;
        }
        if self.receiving.as_ref().is_none_or(|r| r.number != number || r.from != from || r.parts.len() != count) {
            self.receiving = Some(Receiving::new(number, from, count));
        }
        let whole = self.receiving.as_mut()?.add(at, &message["d"])?;
        self.receiving = None;
        let (tracks, plain) = read_tracks(&whole)?;
        let index = whole["i"].as_u64().filter(|i| (*i as usize) < tracks.len())? as usize;
        self.done.push_back(number.to_string());
        if self.done.len() > 20 {
            self.done.pop_front();
        }
        self.send(json!({ "k": "recu", "n": number }), Some(from));
        Some(Queue {
            index,
            position: whole["p"].as_u64().unwrap_or(0),
            tracks,
            plain,
            shuffle: whole["h"].as_bool() == Some(true),
            repeat: read_repeat(&whole["b"]),
            mix: whole["x"].as_bool() == Some(true),
            effects: whole["fx"].as_str().map(|effect| (Preset::of(effect), Preset::of(whole["fk"].as_str().unwrap_or_default()))),
        })
    }
}

/// The version of a queue: the same as long as it has the same songs in the same order.
fn version(tracks: &[&Track]) -> String {
    use std::hash::{DefaultHasher, Hash, Hasher};
    let mut hasher = DefaultHasher::new();
    tracks.iter().for_each(|t| t.id.hash(&mut hasher));
    format!("{:016x}{:x}", hasher.finish(), tracks.len())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The same packet as in the Android app's `NearbyPlayTest`: the two apps understand each other.
    #[test]
    fn the_same_packet_as_android() {
        let key = key_of("123456789012345678901||");
        let packet = packet(&key, r#"{"k":"qui"}"#, std::array::from_fn(|i| i as u8)).unwrap();
        assert_eq!(hex(&packet[packet.len() - 42..]), "002827000102030405060708090a0be7e60b0b246386fc4063d8cce8064b0d22792134c6f14fb8e79d06");
        assert_eq!(open(&key, &packet), Some(("000102030405060708090a0b".into(), r#"{"k":"qui"}"#.into())));
        assert_eq!(open(&key_of("someone||"), &packet), None);
        assert_eq!(open(&key, &packet[..packet.len() - 3]), None);
    }

    static WIRE: Mutex<Vec<Vec<u8>>> = Mutex::new(Vec::new());

    /// A device as the app drives it.
    struct Fake {
        remote: Remote,
        queue: Vec<Track>,
        index: Option<usize>,
        playing: bool,
        position: u64,
        done: Vec<Order>,
    }

    impl Fake {
        fn new(name: &str) -> Fake {
            let remote = Remote { me: name.into(), name: name.into(), post: |packets, _| WIRE.lock().unwrap().extend(packets), ..Remote::default() };
            Fake { remote, queue: Vec::new(), index: None, playing: false, position: 0, done: Vec::new() }
        }

        fn here(&self) -> Here<'_> {
            Here { queue: &self.queue, index: self.index, position: self.position, duration: 180_000, speed: 1.0, playing: self.playing, volume: Some(0.5), ..Here::default() }
        }

        fn tick(&mut self) {
            let here = Here { queue: &self.queue, index: self.index, position: self.position, duration: 180_000, speed: 1.0, playing: self.playing, volume: Some(0.5), ..Here::default() };
            self.remote.tick(&here);
            self.obey();
        }

        fn obey(&mut self) {
            for order in self.remote.orders() {
                match &order {
                    Order::Pause => self.playing = false,
                    Order::Play => self.playing = true,
                    Order::Seek(at) => self.position = *at,
                    Order::Choose(id) => self.index = self.queue.iter().position(|t| t.id == *id),
                    Order::Start(q) => (self.queue, self.index, self.position, self.playing) = (q.tracks.clone(), Some(q.index), q.position, true),
                    Order::Follow => self.playing = false,
                    Order::Queue(tracks, _) => self.queue = tracks.clone(),
                    Order::Mirror => self.index = self.remote.elsewhere().and_then(|d| d.index),
                    Order::Park(at, _) => self.position = *at,
                    Order::Close => (self.queue, self.index) = (Vec::new(), None),
                    _ => {}
                }
                self.done.push(order);
            }
        }

        fn song(&self) -> &str {
            self.index.and_then(|i| self.queue.get(i)).map_or("", |t| t.title.as_str())
        }

        fn copies(&self) -> &str {
            self.remote.elsewhere().map_or("", |d| d.name.as_str())
        }
    }

    /// All hear everything sent, until nothing more is; `lost`: which packets vanish.
    fn deliver(all: &mut [&mut Fake], mut lost: impl FnMut(usize) -> bool) {
        for n in 0..3000 {
            if WIRE.lock().unwrap().is_empty() {
                all.iter_mut().for_each(|d| d.tick());
                if WIRE.lock().unwrap().is_empty() {
                    return;
                }
            }
            let packet = WIRE.lock().unwrap().remove(0);
            if !lost(n) {
                for device in all.iter_mut() {
                    device.remote.hear(read(&packet, None).unwrap());
                    device.obey();
                }
            }
        }
        panic!("they never stop talking");
    }

    fn track(i: usize) -> Track {
        Track { id: format!("{i:011}"), title: format!("Song {i} é"), artists: hex(digest::digest(&digest::SHA256, &[i as u8]).as_ref()), duration: Some(180), ..Track::default() }
    }

    /// The wave told by the device with the sound shows at its place in the song, and falls when nothing more comes.
    #[test]
    fn the_wave_of_another_device() {
        let tap = Tap::new();
        tap.go_far();
        let mut bands = [0.0; crate::spectrum::BANDS];
        assert_eq!(tap.heard(&mut bands), None);
        tap.far_frames(10_000.0, &[255; 160], [(10_040.0, 0.8)].into_iter());
        tap.far_at(10_180.0, 1.0);
        assert_eq!(tap.heard(&mut bands), Some(0.8));
        assert!(bands.iter().all(|b| *b > 0.99));
        assert_eq!(tap.heard(&mut bands), Some(0.0));
        tap.far_at(10_180.0, 0.0);
        assert_eq!(tap.heard(&mut bands), None);
        tap.far_at(12_000.0, 1.0);
        assert_eq!(tap.heard(&mut bands), None);
    }

    #[test]
    fn one_playback_for_all() {
        set_account(Some("test, nobody||"));
        let (mut pc, mut phone, mut tv) = (Fake::new("pc"), Fake::new("phone"), Fake::new("tv"));
        phone.queue = (0..180).map(track).collect();
        (phone.index, phone.position, phone.playing) = (Some(100), 61_000, true);
        // Parts of the queue are lost on the way: asked again
        deliver(&mut [&mut pc, &mut phone, &mut tv], |n| (8..14).contains(&n));
        std::thread::sleep(Duration::from_millis(360));
        deliver(&mut [&mut pc, &mut phone, &mut tv], |_| false);
        // Both show the phone's song, in its queue, at its place
        for other in [&pc, &tv] {
            assert_eq!((other.copies(), other.song()), ("phone", "Song 100 é"));
            assert!(other.queue.len() > 100 && other.remote.has_queue());
            assert!((61_000..64_000).contains(&other.remote.elsewhere().unwrap().position_now()));
        }
        assert_eq!(phone.copies(), "");

        // The computer's buttons command the phone, and the TV sees it
        pc.remote.seek(90_000);
        pc.remote.choose(&track(103).id);
        pc.remote.set_volume(0.3);
        pc.remote.effect(Preset::Nightcore, true);
        deliver(&mut [&mut pc, &mut phone, &mut tv], |_| false);
        assert!(phone.done.contains(&Order::Seek(90_000)) && phone.done.contains(&Order::Volume(0.3)));
        assert!(phone.done.contains(&Order::Effect(Preset::Nightcore, true)));
        assert_eq!((phone.song(), pc.song(), tv.song()), ("Song 103 é", "Song 103 é", "Song 103 é"));
        pc.remote.set_playing(false);
        pc.obey();
        assert!(!pc.remote.elsewhere().unwrap().playing);
        deliver(&mut [&mut pc, &mut phone, &mut tv], |_| false);
        assert!(!phone.playing && !tv.remote.elsewhere().unwrap().playing);
        pc.remote.set_playing(true);
        deliver(&mut [&mut pc, &mut phone, &mut tv], |_| false);
        assert!(phone.playing);

        // From the computer, the sound goes from the phone to the TV
        let queue = Queue { index: 1, position: 95_000, tracks: vec![track(1), track(2)], plain: vec![1, 0], shuffle: true, repeat: 2, mix: false, effects: Some((Preset::Slowed, Preset::Normal)) };
        pc.remote.hand("tv", &queue, false);
        assert_eq!(pc.remote.passing(), Some("tv"));
        deliver(&mut [&mut pc, &mut phone, &mut tv], |_| false);
        assert!(tv.done.contains(&Order::Start(queue)));
        assert_eq!((pc.copies(), phone.copies(), tv.copies()), ("tv", "tv", ""));
        assert!(tv.playing && !phone.playing);
        assert_eq!((pc.remote.passing(), phone.song()), (None, "Song 2 é"));

        // "Play here"
        let from = pc.remote.take_over().unwrap();
        assert_eq!(from.name, "tv");
        pc.playing = true;
        deliver(&mut [&mut pc, &mut phone, &mut tv], |_| false);
        assert_eq!((pc.copies(), phone.copies(), tv.copies()), ("", "pc", "pc"));
        assert!(pc.playing && !tv.playing);

        // The computer closes: the song stays on the others, paused, and only one of them holds it
        let mut remote = std::mem::take(&mut pc.remote);
        remote.leave(&pc.here());
        deliver(&mut [&mut phone, &mut tv], |_| false);
        assert!(phone.done.iter().any(|o| matches!(o, Order::Park(..))));
        assert_eq!((phone.song(), tv.song()), ("Song 2 é", "Song 2 é"));
        assert_eq!([phone.copies(), tv.copies()].iter().filter(|c| c.is_empty()).count(), 1);
        // …played again on the phone, it's the phone's
        phone.remote.take_over();
        phone.playing = true;
        deliver(&mut [&mut phone, &mut tv], |_| false);
        assert_eq!((phone.copies(), tv.copies()), ("", "phone"));

        // Stopped for good: everybody's player closes
        (phone.queue, phone.index, phone.playing) = (Vec::new(), None, false);
        phone.remote.let_go();
        deliver(&mut [&mut phone, &mut tv], |_| false);
        assert_eq!((tv.copies(), tv.song()), ("", ""));

        // A device that doesn't answer
        tv.remote.hand("gone", &Queue { tracks: vec![track(1)], ..Queue::default() }, false);
        for _ in 0..TRIES {
            tv.remote.waiting.as_mut().unwrap().at = Instant::now() - AGAIN;
            tv.tick();
        }
        assert!(matches!(tv.done.last(), Some(Order::Silent(_))));
        assert_eq!(tv.remote.passing(), None);
        WIRE.lock().unwrap().clear();
    }

    /// Android's `NearbyPlayTest`: all the devices name the same one.
    #[test]
    fn every_device_agrees() {
        let device = |id: &str, since, playing, cold| Device { id: id.into(), title: "Song".into(), since, playing, cold, ..Device::default() };
        let all = [device("a", 100, true, false), device("b", 100, true, false), device("c", 90, true, false), device("d", 120, false, false), device("e", 100, true, true)];
        assert_eq!(sound_holder(&all, None).unwrap().id, "b");
        for me in &all {
            let others: Vec<Device> = all.iter().filter(|d| d.id != me.id).cloned().collect();
            assert_eq!(sound_holder(&others, Some(me.rank())).map_or(me.id.as_str(), |d| d.id.as_str()), "b");
        }
        assert!(sound_holder(&[Device { since: 0, ..device("a", 0, true, false) }], None).is_none());
    }
}
