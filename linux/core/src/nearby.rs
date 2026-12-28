//! "Something changed": MikeTune and MikeTube on the same network, with the same YouTube account, tell each other when
//! they have just sent a change to the account (Android's `NearbySync`). The others read it at once instead of at their
//! next turn. YouTube itself never tells.
//!
//! - One small multicast message, shaped as an mDNS record (`224.0.0.251:5353`): firewalls let those through.
//! - It only says which kind of thing changed. No name, no song, no id: `1 <seconds> <random> <topic> <signature>`.
//! - The signature's key comes from the account's id, which only devices signed in to that account know. A message that
//!   isn't signed right, is old, or was already heard is ignored. At worst, a forged one would make the app read the
//!   account once more: what's read always comes from YouTube.

use std::collections::{HashMap, VecDeque};
use std::net::{IpAddr, Ipv4Addr, SocketAddr, SocketAddrV4, UdpSocket};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use ring::{digest, hmac};

const GROUP: Ipv4Addr = Ipv4Addr::new(224, 0, 0, 251);
const PORT: u16 = 5353;
/// Playlists, favorites, albums; and the listening history.
pub const LISTS: &str = "music";
pub const HISTORY: &str = "music-history";
/// The clocks of two devices may differ by this much.
const AGE: u64 = 120;
/// Changes that follow each other make one message.
const PAUSE: Duration = Duration::from_millis(800);
/// The history shows a song a few seconds after it's told: said a second time then.
const LATER: Duration = Duration::from_secs(6);
/// At most this many messages heeded in five minutes (two devices answering each other without end).
const HEEDED: usize = 20;

static KEY: Mutex<Option<hmac::Key>> = Mutex::new(None);
/// The nonces heard and sent lately.
static KNOWN: Mutex<VecDeque<String>> = Mutex::new(VecDeque::new());
/// The last change of each topic (its number): the message goes once nothing follows it.
static LAST: Mutex<Option<HashMap<&'static str, u64>>> = Mutex::new(None);

/// The account signed in (`datasyncId`), or none.
pub fn set_account(id: Option<&str>) {
    crate::remote::set_account(id);
    if let Ok(mut key) = KEY.lock() {
        *key = id.filter(|id| !id.is_empty()).map(key_of);
    }
}

fn key_of(account: &str) -> hmac::Key {
    hmac::Key::new(hmac::HMAC_SHA256, digest::digest(&digest::SHA256, format!("mikeneko nearby 1 {account}").as_bytes()).as_ref())
}

fn key() -> Option<hmac::Key> {
    KEY.lock().ok()?.clone()
}

fn seconds() -> u64 {
    crate::account::now_ms() / 1000
}

fn signature(key: &hmac::Key, words: &str) -> String {
    hmac::sign(key, words.as_bytes()).as_ref()[..16].iter().map(|b| format!("{b:02x}")).collect()
}

fn message(key: &hmac::Key, at: u64, nonce: &str, topic: &str) -> String {
    let words = format!("1 {at} {nonce} {topic}");
    format!("{words} {}", signature(key, &words))
}

/// The nonce and the topic of a message of this account, sent just now.
fn read<'a>(key: &hmac::Key, text: &'a str, now: u64) -> Option<(&'a str, &'a str)> {
    let (words, signed) = text.rsplit_once(' ')?;
    if signature(key, words) != signed {
        return None;
    }
    let mut parts = words.split(' ');
    let (version, at, nonce, topic) = (parts.next()?, parts.next()?.parse::<u64>().ok()?, parts.next()?, parts.next()?);
    (version == "1" && now.abs_diff(at) <= AGE).then_some((nonce, topic))
}

/// An mDNS answer with one TXT record, not to be kept (its lifetime is 0): its start, up to the text's length.
const HEAD: &[u8] = b"\0\0\x84\0\0\0\0\x01\0\0\0\0\x0dmikeneko-sync\x05local\0\0\x10\0\x01\0\0\0\0\0";

fn packet(text: &str) -> Vec<u8> {
    let length = text.len() as u8;
    [HEAD, &[length + 1, length], text.as_bytes()].concat()
}

fn text_of(packet: &[u8]) -> Option<&str> {
    let [_, length, text @ ..] = packet.strip_prefix(HEAD)? else { return None };
    std::str::from_utf8(text.get(..*length as usize)?).ok()
}

fn remember(nonce: &str) -> bool {
    let Ok(mut known) = KNOWN.lock() else { return false };
    if known.iter().any(|n| n == nonce) {
        return false;
    }
    known.push_back(nonce.to_string());
    if known.len() > 200 {
        known.pop_front();
    }
    true
}

/// This computer's addresses on its networks.
fn addresses() -> Vec<Ipv4Addr> {
    let all = if_addrs::get_if_addrs().unwrap_or_default();
    all.iter().filter(|i| !i.is_loopback()).filter_map(|i| match i.ip() { IpAddr::V4(ip) => Some(ip), _ => None }).collect()
}

fn send(topic: &str) {
    let Some(key) = key() else { return };
    let mut random = [0u8; 8];
    if ring::rand::SecureRandom::fill(&ring::rand::SystemRandom::new(), &mut random).is_err() {
        return;
    }
    let nonce: String = random.iter().map(|b| format!("{b:02x}")).collect();
    remember(&nonce);
    multicast(&[packet(&message(&key, seconds(), &nonce, topic))]);
}

/// [`crate::remote`]'s packets, sent from a thread of their own.
pub(crate) fn post(packets: Vec<Vec<u8>>, to: Vec<SocketAddr>) {
    let _ = std::thread::Builder::new().name("nearby".into()).spawn(move || {
        // Straight to the devices known first: Wi-Fi holds a multicast packet until the devices next wake up
        if let Ok(socket) = UdpSocket::bind("0.0.0.0:0") {
            for packet in &packets {
                for to in &to {
                    let _ = socket.send_to(packet, to);
                }
            }
        }
        multicast(&packets);
    });
}

fn multicast(packets: &[Vec<u8>]) {
    let sockets: Vec<UdpSocket> = addresses().into_iter().filter_map(|ip| UdpSocket::bind(SocketAddrV4::new(ip, 0)).ok()).collect();
    // (twice: Wi-Fi loses some; the second one is ignored when the first came)
    for _ in 0..2 {
        for (i, packet) in packets.iter().enumerate() {
            // (not all at once: Wi-Fi would lose them)
            if i > 0 {
                std::thread::sleep(Duration::from_millis(12));
            }
            for socket in &sockets {
                let _ = socket.send_to(packet, SocketAddrV4::new(GROUP, PORT));
            }
        }
        std::thread::sleep(Duration::from_millis(150));
    }
}

/// A change was sent to the account: the other devices are told, a moment after the last one.
pub fn changed(topic: &'static str) {
    if key().is_none() {
        return;
    }
    let count = move |more: u64| LAST.lock().map(|mut last| { let n = last.get_or_insert_default().entry(topic).or_default(); *n += more; *n }).unwrap_or(0);
    let mine = count(1);
    let _ = std::thread::Builder::new().name("nearby".into()).spawn(move || {
        std::thread::sleep(PAUSE);
        if count(0) != mine {
            return;
        }
        send(topic);
        if topic == HISTORY {
            std::thread::sleep(LATER);
            if count(0) == mine {
                send(topic);
            }
        }
    });
}

/// What another device of the account says.
pub enum Said<'a> {
    /// It changed this ([`LISTS`], [`HISTORY`]).
    Changed(&'a str),
    /// About the music it plays.
    Music(crate::remote::Heard),
}

/// Listens until `heard` returns false, joining again the networks that come and go.
pub fn listen(mut heard: impl FnMut(Said) -> bool) {
    let mut lately: VecDeque<Instant> = VecDeque::new();
    loop {
        let Ok(socket) = open() else {
            std::thread::sleep(Duration::from_secs(30));
            continue;
        };
        let mut joined: Vec<Ipv4Addr> = Vec::new();
        let mut looked: Option<Instant> = None;
        let mut buffer = [0u8; 1500];
        loop {
            if looked.is_none_or(|at| at.elapsed() > Duration::from_secs(20)) {
                looked = Some(Instant::now());
                let now = addresses();
                joined.retain(|ip| now.contains(ip));
                for ip in now {
                    if !joined.contains(&ip) && socket.join_multicast_v4(&GROUP, &ip).is_ok() {
                        joined.push(ip);
                    }
                }
            }
            let (size, sender) = match socket.recv_from(&mut buffer) {
                Ok(heard) => heard,
                Err(e) if matches!(e.kind(), std::io::ErrorKind::WouldBlock | std::io::ErrorKind::TimedOut | std::io::ErrorKind::Interrupted) => continue,
                Err(_) => break,
            };
            if let Some(music) = crate::remote::read(&buffer[..size], Some(sender.ip())) {
                if !heard(Said::Music(music)) {
                    return;
                }
                continue;
            }
            let (Some(text), Some(key)) = (text_of(&buffer[..size]), key()) else { continue };
            let Some((nonce, topic)) = read(&key, text, seconds()) else { continue };
            if !remember(nonce) {
                continue;
            }
            lately.retain(|at| at.elapsed() < Duration::from_secs(300));
            if lately.len() >= HEEDED {
                continue;
            }
            lately.push_back(Instant::now());
            if !heard(Said::Changed(topic)) {
                return;
            }
        }
        std::thread::sleep(Duration::from_secs(5));
    }
}

/// The mDNS port, shared with the system's own service.
fn open() -> std::io::Result<UdpSocket> {
    use socket2::{Domain, Protocol, Socket, Type};
    let socket = Socket::new(Domain::IPV4, Type::DGRAM, Some(Protocol::UDP))?;
    socket.set_reuse_address(true)?;
    #[cfg(unix)]
    socket.set_reuse_port(true)?;
    socket.bind(&SocketAddrV4::new(GROUP, PORT).into())?;
    socket.set_read_timeout(Some(Duration::from_secs(20)))?;
    Ok(socket.into())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The same message as in the Android app's `NearbySyncTest`: the two apps understand each other.
    #[test]
    fn the_same_message_as_android() {
        let key = key_of("123456789012345678901||");
        let text = message(&key, 1_800_000_000, "00112233aabbccdd", LISTS);
        assert_eq!(text, "1 1800000000 00112233aabbccdd music ab54a6274baff7e234aa49b9988d9213");
        let packet = packet(&text);
        assert_eq!(text_of(&packet), Some(text.as_str()));
        assert_eq!(read(&key, &text, 1_800_000_060), Some(("00112233aabbccdd", LISTS)));
    }

    #[test]
    fn others_and_old_messages_are_ignored() {
        let key = key_of("me||");
        let text = message(&key, 1000, "aa", LISTS);
        assert_eq!(read(&key_of("someone||"), &text, 1000), None);
        assert_eq!(read(&key, &text, 1000 + AGE + 1), None);
        assert_eq!(read(&key, &text.replace("music", "video"), 1000), None);
        assert_eq!(text_of(b"\0\0\x84\0"), None);
        assert_eq!(text_of(&packet("1 2")[..HEAD.len() + 3]), None);
    }

    /// Through the real network card, with a made-up account.
    #[test]
    #[ignore = "network"]
    fn a_message_goes_around() {
        set_account(Some("test, nobody||"));
        let (tx, rx) = std::sync::mpsc::channel();
        std::thread::spawn(move || listen(|said| match said { Said::Changed(topic) => tx.send(topic.to_string()).is_ok(), Said::Music(_) => true }));
        std::thread::sleep(Duration::from_secs(1));
        let at = Instant::now();
        send(LISTS);
        // (one's own messages are ignored: forgotten here, the second copy counts as someone else's)
        KNOWN.lock().unwrap().clear();
        send(HISTORY);
        KNOWN.lock().unwrap().clear();
        let mut other = UdpSocket::bind("0.0.0.0:0").unwrap();
        let socket = &mut other;
        let text = message(&key().unwrap(), seconds(), "ffff", LISTS);
        socket.send_to(&packet(&text), SocketAddrV4::new(GROUP, PORT)).unwrap();
        assert_eq!(rx.recv_timeout(Duration::from_secs(3)).as_deref(), Ok(LISTS));
        println!("heard after {:?}", at.elapsed());
    }
}
