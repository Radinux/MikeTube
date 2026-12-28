//! The music from one device to another (Android's `NearbyPlay`): the MikeTunes on the same network, with the same YouTube
//! account, tell each other what they play. Another one can be paused, its song gone on with here where it is, or sent
//! what plays here, with the queue.
//!
//! - The packets travel as [`crate::nearby`]'s do (multicast, shaped as mDNS), but encrypted (AES-256-GCM, with a key made
//!   from the account's id): only devices signed in to the same account read them.
//! - Each one tells its state on each change and every 5 s; nothing for 16 s: it's gone.
//! - Passing the music: the one that gives sends its queue in parts (`file`), the other asks again for what's missing
//!   (`manque`), plays it and answers `recu`. Only then does the first one pause: if nothing arrives, it goes on.

use std::collections::{HashMap, VecDeque};
use std::io::{Read, Write};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use ring::rand::SecureRandom;
use ring::{aead, digest};
use serde_json::{Value, json};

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
pub const AFTER: usize = 150;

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
pub(crate) fn read(packet: &[u8]) -> Option<Heard> {
    let (nonce, text) = open(&key()?, packet)?;
    Some(Heard { nonce, message: serde_json::from_str(&text).ok()? })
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
    nonce: String,
    message: Value,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Device {
    pub id: String,
    pub name: String,
    /// `phone`, `tv` or `pc`.
    pub kind: String,
    /// Empty: nothing plays there.
    pub title: String,
    pub artist: String,
    pub image: Option<String>,
    /// The song's id; none: nothing, or a file of that device (it can be paused, not gone on with here).
    pub track: Option<String>,
    pub playing: bool,
    pub position: u64,
    /// In milliseconds; 0: unknown (a live radio, or an older version).
    pub duration: u64,
    pub speed: f64,
    heard: Instant,
}

impl Device {
    /// Where its song is now: what it said, plus the time since then.
    pub fn position_now(&self) -> u64 {
        let since = if self.playing { self.heard.elapsed().as_millis() as f64 * self.speed } else { 0.0 };
        let at = self.position + since as u64;
        if self.duration > 0 { at.min(self.duration) } else { at }
    }

    fn at(&mut self, position: u64, playing: bool) {
        self.position = position;
        self.playing = playing;
        self.heard = Instant::now();
    }
}

/// What plays here, told to the others.
#[derive(Debug, Clone, Default)]
pub struct Here {
    pub track: Option<Track>,
    /// In milliseconds.
    pub position: u64,
    /// In milliseconds; 0: unknown.
    pub duration: u64,
    pub speed: f64,
    pub playing: bool,
}

/// The music passed from one device to another.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Queue {
    pub index: usize,
    /// In milliseconds.
    pub position: u64,
    pub tracks: Vec<Track>,
}

/// What another device asks for.
#[derive(Debug, Clone, PartialEq)]
pub enum Order {
    Pause,
    Play,
    Next,
    Previous,
    /// To this place of the song (milliseconds).
    Seek(u64),
    /// The other device has the music of this computer: it stops here.
    Given,
    /// It wants this computer's music: [`Remote::give`].
    Give(String),
    Start(Queue),
}

struct Sending {
    number: String,
    to: String,
    parts: Vec<String>,
    at: Instant,
    received: bool,
}

struct Receiving {
    number: String,
    from: String,
    parts: Vec<Option<String>>,
    /// The last part, or the last time the missing ones were asked for.
    at: Instant,
    asked: u32,
}

#[derive(Clone)]
enum Passing {
    /// From that device to this computer.
    Take,
    /// From this computer to that device.
    Send,
    /// To that device from another one (its id, the request's number), without coming through here.
    Between(String, String),
}

/// Waiting for a device: to give its music, or to have what is sent to it.
struct Waiting {
    id: String,
    how: Passing,
    at: Instant,
    tries: u32,
}

pub struct Remote {
    me: String,
    name: String,
    devices: Vec<Device>,
    /// The device whose music the player bar shows.
    shown: Option<String>,
    /// The last request to give the music to a third device: once done, asked again it isn't given twice.
    passed: String,
    known: HashMap<String, u64>,
    said: Option<(Instant, String, bool)>,
    asked: bool,
    sending: Option<Sending>,
    receiving: Option<Receiving>,
    done: VecDeque<String>,
    waiting: Option<Waiting>,
    /// Where the packets go (the network; the other side, in tests).
    post: fn(Vec<Vec<u8>>),
}

impl Default for Remote {
    fn default() -> Self {
        let name = std::fs::read_to_string("/proc/sys/kernel/hostname").map(|n| n.trim().to_string()).unwrap_or_default();
        Remote {
            me: hex(&random::<8>().unwrap_or_default()),
            name: if name.is_empty() { "Linux".into() } else { name },
            devices: Vec::new(),
            shown: None,
            passed: String::new(),
            known: HashMap::new(),
            said: None,
            asked: false,
            sending: None,
            receiving: None,
            done: VecDeque::new(),
            waiting: None,
            post: crate::nearby::post,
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

fn is_id(id: &str) -> bool {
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

impl Remote {
    pub fn devices(&self) -> &[Device] {
        &self.devices
    }

    /// A made-up device, for the pictures of the app (`shots.rs`).
    #[doc(hidden)]
    pub fn pretend(&mut self, name: &str, kind: &str, song: Option<&Track>, playing: bool) {
        self.devices.push(Device {
            id: name.into(),
            name: name.into(),
            kind: kind.into(),
            title: song.map(|t| t.title.clone()).unwrap_or_default(),
            artist: song.map(|t| t.artists.clone()).unwrap_or_default(),
            image: None,
            track: song.map(|t| t.id.clone()),
            playing,
            position: 83_000,
            duration: song.and_then(|t| t.duration).unwrap_or(0) as u64 * 1000,
            speed: 1.0,
            heard: Instant::now(),
        });
        self.choose(false);
    }

    /// The device whose music the player bar shows; none: this computer's.
    pub fn elsewhere(&self) -> Option<&Device> {
        self.devices.iter().find(|d| Some(&d.id) == self.shown.as_ref())
    }

    /// None while music plays here; else the one already shown as long as it plays, or another that plays. Paused, it
    /// stays: it can be played again from here.
    fn choose(&mut self, here: bool) {
        let devices = || self.devices.iter().filter(|d| !d.title.is_empty());
        let last = devices().find(|d| Some(&d.id) == self.shown.as_ref());
        let device = last.filter(|d| d.playing).or_else(|| devices().find(|d| d.playing)).or(last);
        self.shown = device.filter(|_| !here).map(|d| d.id.clone());
    }

    /// The device the music is passing from or to.
    pub fn passing(&self) -> Option<&str> {
        self.waiting.as_ref().map(|w| w.id.as_str())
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
            (self.post)(vec![packet]);
        }
    }

    fn send_parts(&self, which: impl Iterator<Item = usize>) {
        let Some(s) = &self.sending else { return };
        let count = s.parts.len();
        let packets = which.filter_map(|at| self.write(json!({ "k": "file", "n": s.number, "p": at, "de": count, "d": s.parts.get(at)? }), Some(&s.to))).collect();
        (self.post)(packets);
    }

    /// Called several times a second. The name of the device that doesn't answer, when it's given up on.
    pub fn tick(&mut self, here: impl FnOnce() -> Here) -> Option<String> {
        if key().is_none() {
            self.devices.clear();
            self.shown = None;
            self.waiting = None;
            self.asked = false;
            return None;
        }
        self.devices.retain(|d| d.heard.elapsed() < GONE);
        if !self.asked {
            self.asked = true;
            self.send(json!({ "k": "qui" }), None);
        }
        let here = here();
        self.choose(here.playing);
        let id = here.track.as_ref().map(|t| t.id.clone()).unwrap_or_default();
        if self.said.as_ref().is_none_or(|(at, track, playing)| at.elapsed() >= EVERY || *track != id || *playing != here.playing) {
            self.said = Some((Instant::now(), id.clone(), here.playing));
            let mut state = json!({ "k": "etat", "nom": short(&self.name, 60), "g": "pc" });
            if let Some(track) = &here.track {
                let picture = track.thumbnail.clone().filter(|u| u.starts_with("https://") && u.len() < 400).unwrap_or_default();
                state["t"] = json!(short(&track.title, 120));
                state["c"] = json!(short(&track.artists, 80));
                state["m"] = json!(picture);
                state["v"] = json!(id);
                state["p"] = json!(here.position);
                state["j"] = json!(here.playing);
                state["l"] = json!(here.duration);
                state["r"] = json!(here.speed);
            }
            self.send(state, None);
        }
        // Parts of a queue that didn't come
        if let Some(r) = &mut self.receiving
            && r.at.elapsed() > Duration::from_millis(350)
        {
            r.at = Instant::now();
            r.asked += 1;
            if r.asked > 8 {
                self.receiving = None;
            } else {
                let missing: Vec<usize> = r.parts.iter().enumerate().filter(|(_, p)| p.is_none()).map(|(i, _)| i).take(60).collect();
                let (number, from) = (r.number.clone(), r.from.clone());
                self.send(json!({ "k": "manque", "n": number, "l": missing }), Some(&from));
            }
        }
        // Between two others: done once one plays and the other doesn't
        if let Some(Waiting { id, how: Passing::Between(from, _), .. }) = &self.waiting
            && self.devices.iter().any(|d| d.id == *id && d.playing)
            && !self.devices.iter().any(|d| d.id == *from && d.playing)
        {
            self.waiting = None;
        }
        let w = self.waiting.as_mut()?;
        if w.at.elapsed() < AGAIN {
            return None;
        }
        w.at = Instant::now();
        w.tries += 1;
        let (id, tries) = (w.id.clone(), w.tries);
        if tries >= TRIES {
            self.waiting = None;
            return Some(self.devices.iter().find(|d| d.id == id).map_or_else(|| "MikeTune".into(), |d| d.name.clone()));
        }
        let how = w.how.clone();
        match &how {
            // (the first part is enough: it asks for the others)
            Passing::Send => self.send_parts(std::iter::once(0)),
            Passing::Take if self.receiving.as_ref().is_none_or(|r| r.from != id) => self.order(&id, "donne"),
            Passing::Take => {}
            Passing::Between(from, number) => self.send(json!({ "k": "ordre", "o": "donne", "vers": id, "n": number }), Some(from)),
        }
        None
    }

    fn order(&self, id: &str, name: &str) {
        self.send(json!({ "k": "ordre", "o": name }), Some(id));
    }

    /// Pauses another device, or plays it again (shown at once; its own state then confirms).
    pub fn set_playing(&mut self, id: &str, playing: bool) {
        self.order(id, if playing { "lire" } else { "pause" });
        if let Some(device) = self.devices.iter_mut().find(|d| d.id == id) {
            device.at(device.position_now(), playing);
        }
    }

    pub fn next(&self, id: &str) {
        self.order(id, "suivant");
    }

    pub fn previous(&self, id: &str) {
        self.order(id, "precedent");
    }

    /// Moves its song to `position` (milliseconds; shown at once).
    pub fn seek(&mut self, id: &str, position: u64) {
        self.send(json!({ "k": "ordre", "o": "va", "p": position }), Some(id));
        if let Some(device) = self.devices.iter_mut().find(|d| d.id == id) {
            device.at(position, device.playing);
        }
    }

    /// Goes on here with what the device plays: [`Order::Start`] comes once its queue is there.
    pub fn take(&mut self, id: &str) {
        self.order(id, "donne");
        self.waiting = Some(Waiting { id: id.to_string(), how: Passing::Take, at: Instant::now(), tries: 0 });
    }

    /// The music of `from` goes on on `to`, another device too.
    pub fn pass(&mut self, from: &str, to: &str) {
        let number = hex(&random::<4>().unwrap_or_default());
        self.send(json!({ "k": "ordre", "o": "donne", "vers": to, "n": number }), Some(from));
        self.waiting = Some(Waiting { id: to.to_string(), how: Passing::Between(from.to_string(), number), at: Instant::now(), tries: 0 });
    }

    /// Sends the music of this computer to a device that didn't ask for it.
    pub fn send_to(&mut self, id: &str, queue: Queue) {
        self.give(id, queue);
        self.waiting = Some(Waiting { id: id.to_string(), how: Passing::Send, at: Instant::now(), tries: 0 });
    }

    /// Sends the queue to `to`; this computer pauses once it has it ([`Order::Pause`]).
    pub fn give(&mut self, to: &str, queue: Queue) {
        // (the same request once more: the same transfer)
        if self.sending.as_ref().is_none_or(|s| s.to != to || s.received || s.at.elapsed() > Duration::from_secs(8)) {
            let tracks: Vec<Value> = queue.tracks.iter().map(write_track).collect();
            let whole = json!({ "i": queue.index, "p": queue.position, "x": false, "q": tracks });
            self.sending = Some(Sending { number: hex(&random::<4>().unwrap_or_default()), to: to.to_string(), parts: split(&whole.to_string()), at: Instant::now(), received: false });
        }
        let count = self.sending.as_ref().map_or(0, |s| s.parts.len());
        self.send_parts(0..count);
    }

    /// A message heard on the network: what it asks of the player.
    pub fn hear(&mut self, heard: Heard) -> Option<Order> {
        let Heard { nonce, message } = heard;
        let text = |name: &str| message[name].as_str().unwrap_or_default().to_string();
        let from = text("i");
        let now = seconds();
        if from.is_empty() || from == self.me || message["s"].as_u64().is_none_or(|s| s.abs_diff(now) > AGE) {
            return None;
        }
        self.known.retain(|_, at| now.saturating_sub(*at) <= 2 * AGE);
        if self.known.insert(nonce, now).is_some() {
            return None;
        }
        let to = text("a");
        if !to.is_empty() && to != self.me {
            return None;
        }
        match text("k").as_str() {
            // (told again at the next tick)
            "qui" => self.said = None,
            "etat" => {
                let name = Some(text("nom")).filter(|n| !n.trim().is_empty()).unwrap_or_else(|| "MikeTune".into());
                let playing = message["j"].as_bool() == Some(true);
                self.devices.retain(|d| d.id != from);
                self.devices.push(Device {
                    id: from,
                    name,
                    kind: text("g"),
                    title: text("t"),
                    artist: text("c"),
                    image: https(&text("m")),
                    track: Some(text("v")).filter(|id| is_id(id)),
                    playing,
                    position: message["p"].as_u64().unwrap_or(0),
                    duration: message["l"].as_u64().unwrap_or(0),
                    speed: message["r"].as_f64().filter(|r| (0.1..8.0).contains(r)).unwrap_or(1.0),
                    heard: Instant::now(),
                });
                self.devices.sort_by_cached_key(|d| (d.name.to_lowercase(), d.id.clone()));
            }
            // (all the rest is for one device: no order is for everybody)
            _ if to.is_empty() => {}
            "ordre" => {
                let order = text("o");
                if matches!(order.as_str(), "precedent" | "va") {
                    // (the same song at another place: told at the next tick)
                    self.said = None;
                }
                return match order.as_str() {
                    "pause" => Some(Order::Pause),
                    "lire" => Some(Order::Play),
                    "suivant" => Some(Order::Next),
                    "precedent" => Some(Order::Previous),
                    "va" => message["p"].as_u64().map(Order::Seek),
                    // To the one that asks, or to a third device picked in its list
                    "donne" => {
                        let (to, number) = (text("vers"), text("n"));
                        let again = !number.is_empty() && number == self.passed && self.sending.as_ref().is_some_and(|s| s.received);
                        self.passed = number;
                        (!again).then(|| Order::Give(if to.is_empty() { from } else { to }))
                    }
                    _ => None,
                };
            }
            "manque" if self.sending.as_ref().is_some_and(|s| s.number == text("n") && s.to == from) => {
                let wanted = message["l"].as_array().map(|l| l.iter().filter_map(|i| i.as_u64()).map(|i| i as usize).take(60).collect::<Vec<_>>()).unwrap_or_default();
                self.send_parts(wanted.into_iter());
            }
            "recu" => {
                let s = self.sending.as_mut().filter(|s| s.number == text("n") && s.to == from && !s.received)?;
                s.received = true;
                if self.waiting.as_ref().is_some_and(|w| matches!(w.how, Passing::Send) && w.id == from) {
                    self.waiting = None;
                }
                return Some(Order::Given);
            }
            "file" => return self.part(from, &message).map(Order::Start),
            _ => {}
        }
        None
    }

    fn part(&mut self, from: String, message: &Value) -> Option<Queue> {
        let number = message["n"].as_str().filter(|n| !n.is_empty())?.to_string();
        let count = message["de"].as_u64().filter(|n| (1..=200).contains(n))? as usize;
        let at = message["p"].as_u64().filter(|at| (*at as usize) < count)? as usize;
        if self.done.contains(&number) {
            // (it didn't hear the answer)
            if at == 0 {
                self.send(json!({ "k": "recu", "n": number }), Some(&from));
            }
            return None;
        }
        if self.receiving.as_ref().is_none_or(|r| r.number != number || r.from != from || r.parts.len() != count) {
            self.receiving = Some(Receiving { number: number.clone(), from: from.clone(), parts: vec![None; count], at: Instant::now(), asked: 0 });
        }
        let r = self.receiving.as_mut()?;
        r.parts[at] = message["d"].as_str().map(str::to_string);
        r.at = Instant::now();
        if r.parts.iter().any(Option::is_none) {
            return None;
        }
        let parts: Vec<String> = self.receiving.take()?.parts.into_iter().flatten().collect();
        let whole: Value = serde_json::from_str(&join(&parts)?).ok()?;
        let tracks: Vec<Track> = whole["q"].as_array()?.iter().map(read_track).collect::<Option<_>>()?;
        let index = whole["i"].as_u64().filter(|i| (*i as usize) < tracks.len())? as usize;
        self.done.push_back(number.clone());
        if self.done.len() > 20 {
            self.done.pop_front();
        }
        self.send(json!({ "k": "recu", "n": number }), Some(&from));
        if self.waiting.as_ref().is_some_and(|w| matches!(w.how, Passing::Take) && w.id == from) {
            self.waiting = None;
        }
        Some(Queue { index, position: whole["p"].as_u64().unwrap_or(0), tracks })
    }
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

    fn device(name: &str) -> Remote {
        Remote { name: name.into(), post: |packets| WIRE.lock().unwrap().extend(packets), ..Remote::default() }
    }

    /// Both devices hear everything sent; `lost`: which packets vanish. What each one is asked to do.
    fn deliver(a: &mut Remote, b: &mut Remote, mut lost: impl FnMut(usize) -> bool) -> (Vec<Order>, Vec<Order>) {
        let (mut for_a, mut for_b) = (Vec::new(), Vec::new());
        for n in 0.. {
            let mut wire = WIRE.lock().unwrap();
            if wire.is_empty() {
                break;
            }
            let packet = wire.remove(0);
            drop(wire);
            if !lost(n) {
                for_a.extend(a.hear(read(&packet).unwrap()));
                for_b.extend(b.hear(read(&packet).unwrap()));
            }
        }
        (for_a, for_b)
    }

    #[test]
    fn the_music_goes_from_one_to_the_other() {
        set_account(Some("test, nobody||"));
        let (mut pc, mut phone) = (device("pc"), device("phone"));
        let track = |i: usize| Track { id: format!("{i:011}"), title: format!("Song {i} é"), artists: hex(digest::digest(&digest::SHA256, &[i as u8]).as_ref()), duration: Some(180), ..Track::default() };
        let queue = Queue { index: 30, position: 61_500, tracks: (0..180).map(track).collect() };

        let playing = Here { track: Some(track(30)), position: 61_000, duration: 180_000, speed: 1.0, playing: true };
        pc.tick(Here::default);
        phone.tick(|| playing.clone());
        deliver(&mut pc, &mut phone, |_| false);
        let seen = &pc.devices()[0];
        assert_eq!((seen.name.as_str(), seen.title.as_str(), seen.playing, seen.track.as_deref()), ("phone", "Song 30 é", true, Some("00000000030")));

        // The player bar follows it, and its buttons go there
        let id = seen.id.clone();
        assert!((61_000..63_000).contains(&seen.position_now()));
        pc.tick(Here::default);
        assert_eq!(pc.elsewhere().map(|d| d.name.as_str()), Some("phone"));
        pc.seek(&id, 90_000);
        pc.previous(&id);
        pc.next(&id);
        pc.set_playing(&id, false);
        assert_eq!(deliver(&mut pc, &mut phone, |_| false).1, vec![Order::Seek(90_000), Order::Previous, Order::Next, Order::Pause]);
        let device = pc.elsewhere().unwrap();
        assert!(!device.playing && (90_000..91_000).contains(&device.position_now()));
        pc.tick(|| Here { playing: true, ..Here::default() });
        assert_eq!(pc.elsewhere(), None);
        deliver(&mut pc, &mut phone, |_| false);

        // To a third device: asked twice, the phone gives it once
        pc.pass(&id, "tv");
        let again = WIRE.lock().unwrap()[0].clone();
        let asked = deliver(&mut pc, &mut phone, |_| false).1;
        assert_eq!(asked, vec![Order::Give("tv".into())]);
        assert_eq!(pc.passing(), Some("tv"));
        phone.give("tv", queue.clone());
        phone.sending.as_mut().unwrap().received = true;
        let mut again = read(&again).unwrap();
        again.nonce = "another".into();
        assert_eq!(phone.hear(again), None);
        pc.waiting = None;
        WIRE.lock().unwrap().clear();

        // Taken from the phone, with two packets lost on the way
        pc.take(&id);
        assert_eq!(pc.passing(), Some(id.as_str()));
        let (_, asked) = deliver(&mut pc, &mut phone, |_| false);
        let [Order::Give(to)] = &asked[..] else { panic!("{asked:?}") };
        phone.give(to, queue.clone());
        assert!(WIRE.lock().unwrap().len() > 2);
        let (started, _) = deliver(&mut pc, &mut phone, |n| n < 2);
        assert_eq!(started, vec![]);
        std::thread::sleep(Duration::from_millis(400));
        pc.tick(Here::default);
        let (started, paused) = deliver(&mut pc, &mut phone, |_| false);
        assert_eq!(started, vec![Order::Start(queue.clone())]);
        assert_eq!(paused, vec![Order::Given]);
        assert_eq!(pc.passing(), None);

        // Sent back; the phone doesn't hear any of it: the computer isn't paused, and says so
        pc.send_to(&id, queue);
        let mut silent = None;
        for _ in 0..TRIES {
            WIRE.lock().unwrap().clear();
            pc.waiting.as_mut().unwrap().at = Instant::now() - AGAIN;
            silent = pc.tick(Here::default);
        }
        assert_eq!(silent.as_deref(), Some("phone"));
        assert_eq!(pc.passing(), None);
    }
}
