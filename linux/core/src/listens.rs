//! "Recently played", between this computer and the account's YouTube Music history, both ways (Android's `AccountListens`).
//!
//! - Sent: a song heard for [`HEARD_MS`], as the site's player does it (a tracking address that says "opened"). What couldn't be
//!   sent waits in `<data>/listens.json`.
//! - Read: the history page has no times, only an order. What's new since the last read is on top ([`fresh`]); each new song gets a
//!   time just after the one below it ([`times`]), so it finds its place among the songs played here.

use std::collections::HashMap;
use std::sync::Mutex;
use std::time::Duration;

use serde_json::{Value, json};

use crate::account::{self, Fault, authorization, now_ms, sapisid};
use crate::innertube;
use crate::music::{Music, Track};

/// How long a song plays before it counts as listened to.
pub const HEARD_MS: f64 = 10_000.0;
const MAX: usize = 200;
const MAX_WAITING: usize = 50;
/// The first read brings only a few: what was played here before has no time to compare with.
const FIRST: usize = 10;
/// Played here a little before the last read: the account may show it only now.
const LATE_MS: i64 = 10 * 60_000;

/// `listens.json`, read and written one at a time.
static FILE: Mutex<()> = Mutex::new(());
/// One exchange with the account at a time.
static BUSY: tokio::sync::Mutex<()> = tokio::sync::Mutex::const_new(());

#[derive(Debug, Default, Clone, PartialEq)]
struct Memory {
    /// Heard, not sent yet, in order.
    waiting: Vec<String>,
    /// The account's list at the last read.
    seen: Option<Vec<String>>,
    read_at: i64,
}

impl Memory {
    fn load() -> Memory {
        let o: Value = std::fs::read(crate::data_dir().join("listens.json")).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(Value::Null);
        let ids = |v: &Value| v.as_array().map(|a| a.iter().filter_map(|s| s.as_str().map(str::to_string)).collect::<Vec<_>>());
        Memory { waiting: ids(&o["waiting"]).unwrap_or_default(), seen: ids(&o["seen"]), read_at: o["read_at"].as_i64().unwrap_or(0) }
    }

    fn change(with: impl FnOnce(&mut Memory)) {
        let _lock = FILE.lock();
        let mut memory = Memory::load();
        with(&mut memory);
        let _ = std::fs::create_dir_all(crate::data_dir());
        let text = json!({ "waiting": memory.waiting, "seen": memory.seen, "read_at": memory.read_at }).to_string();
        let _ = std::fs::write(crate::data_dir().join("listens.json"), text);
    }
}

/// Another account, or the library emptied: starts over.
pub fn forget() {
    let _lock = FILE.lock();
    let _ = std::fs::remove_file(crate::data_dir().join("listens.json"));
}

/// The song was heard: to send.
pub fn heard(id: &str) {
    if id.len() != 11 {
        return;
    }
    Memory::change(|m| {
        m.waiting.retain(|w| w != id);
        m.waiting.push(id.to_string());
        let extra = m.waiting.len().saturating_sub(MAX_WAITING);
        m.waiting.drain(..extra);
    });
}

impl Music {
    /// Sends what waits.
    pub async fn send_listens(&self) -> Result<(), String> {
        let _one = BUSY.lock().await;
        Ok(self.send_waiting().await?)
    }

    /// Sends what waits, then reads what the account has new, with times. `here`: when the songs of "Recently played" were.
    pub async fn sync_listens(&self, here: HashMap<String, i64>) -> Result<Vec<(Track, i64)>, String> {
        let _one = BUSY.lock().await;
        self.send_waiting().await?;
        let root = self.signed("browse", json!({ "browseId": "FEmusic_history" }), true).await?;
        let songs = history(&root);
        let ids: Vec<String> = songs.iter().map(|t| t.id.clone()).collect();
        let memory = Memory::load();
        let new = fresh(&ids, memory.seen.as_deref());
        let new = if memory.seen.is_none() { new.min(FIRST) } else { new };
        let at = times(&ids[..new], &here, memory.read_at);
        Memory::change(|m| {
            let older = m.seen.take().unwrap_or_default().into_iter().filter(|id| !ids.contains(id)).collect::<Vec<_>>();
            m.seen = Some(ids.iter().cloned().chain(older).take(MAX).collect());
            m.read_at = now_ms() as i64;
        });
        Ok(songs.into_iter().zip(at).collect())
    }

    async fn send_waiting(&self) -> Result<(), Fault> {
        for id in Memory::load().waiting {
            match self.tell(&id).await {
                // (no network: it waits; YouTube doesn't want this one: left out)
                Ok(()) | Err(Fault::Refused(_)) => Memory::change(|m| m.waiting.retain(|w| *w != id)),
                Err(e) => return Err(e),
            }
        }
        Ok(())
    }

    async fn tell(&self, id: &str) -> Result<(), Fault> {
        // (without this day number, YouTube Music answers "the page must be reloaded")
        let stamp = now_ms() / 86_400_000 - 1;
        let body = json!({ "videoId": id, "contentCheckOk": true, "racyCheckOk": true, "playbackContext": { "contentPlaybackContext": { "signatureTimestamp": stamp } } });
        let root = self.signed("player", body, true).await?;
        let url = root["playbackTracking"]["videostatsPlaybackUrl"]["baseUrl"].as_str().ok_or_else(|| Fault::Refused("no tracking".into()))?;
        let url = reqwest::Url::parse(url).map_err(|e| Fault::Refused(e.to_string()))?;
        let youtube = url.scheme() == "https" && url.host_str().is_some_and(|h| h.ends_with(".youtube.com"));
        if !youtube && self.server.is_none() {
            return Err(Fault::Refused("not YouTube".into()));
        }
        let letters: Vec<char> = ('a'..='z').chain('A'..='Z').chain('0'..='9').chain(['-', '_']).collect();
        let nonce: String = crate::library::new_id().bytes().chain(crate::library::new_id().bytes()).filter(|b| *b != b'-').collect::<Vec<_>>().chunks(4).map(|c| letters[c.iter().map(|b| *b as usize).sum::<usize>() % 64]).collect();
        let who = self.who.read().map_err(|e| Fault::Refused(e.to_string()))?.clone();
        let (cookies, signature) = {
            let jar = self.jar.read().map_err(|e| Fault::Refused(e.to_string()))?;
            let sapisid = sapisid(&jar).ok_or(Fault::SignedOut)?;
            (jar.iter().map(|(k, v)| format!("{k}={v}")).collect::<Vec<_>>().join("; "), authorization(sapisid, account::MUSIC_ORIGIN, now_ms() / 1000))
        };
        let mut request = self
            .http
            .get(url)
            .query(&[("ver", "2"), ("c", "WEB_REMIX"), ("cpn", nonce.as_str())])
            .timeout(Duration::from_secs(20))
            .header("Cookie", cookies)
            .header("Authorization", signature)
            .header("X-Goog-AuthUser", who.auth_user)
            .header("Origin", account::MUSIC_ORIGIN)
            .header("Referer", format!("{}/", account::MUSIC_ORIGIN))
            .header("User-Agent", innertube::web_user_agent());
        if let Some(page) = who.page_id {
            request = request.header("X-Goog-PageId", page);
        }
        let status = request.send().await.map_err(|e| Fault::Offline(e.to_string()))?.status();
        match status.as_u16() {
            429 | 500.. => Err(Fault::Offline(format!("YouTube: {status}"))),
            _ if !status.is_success() => Err(Fault::Refused(format!("YouTube: {status}"))),
            _ => {
                crate::nearby::changed(crate::nearby::HISTORY);
                Ok(())
            }
        }
    }
}

/// The songs of the history page, the latest first, each once.
fn history(root: &Value) -> Vec<Track> {
    let mut items = Vec::new();
    innertube::find_all(root, "musicResponsiveListItemRenderer", &mut items);
    let mut seen = std::collections::HashSet::new();
    items.into_iter().filter_map(account::song).filter(|t| seen.insert(t.id.clone())).take(MAX).collect()
}

/// How many songs on top of `now` were played since the last read (`before`; `None`: never read, all of them): the others kept
/// their order. A song played again goes back on top, like a new one.
fn fresh(now: &[String], before: Option<&[String]>) -> usize {
    let Some(before) = before else { return now.len() };
    let place: HashMap<&String, usize> = before.iter().enumerate().map(|(i, id)| (id, i)).collect();
    // (older than what was read then: skipped)
    let Some(end) = now.iter().rposition(|id| place.contains_key(id)) else { return now.len() };
    let mut last = usize::MAX;
    let mut new = end + 1;
    for id in now[..=end].iter().rev() {
        match place.get(id) {
            Some(&at) if at < last => last = at,
            _ => break,
        }
        new -= 1;
    }
    new
}

/// When each of the `new` songs (the latest first) was played: the time known here if it was here, else just after the one below.
fn times(new: &[String], here: &HashMap<String, i64>, last_read: i64) -> Vec<i64> {
    // (never read: above the songs without a time, below those with one)
    let mut previous = last_read.max(1_000);
    let mut out: Vec<i64> = new
        .iter()
        .rev()
        .map(|id| {
            previous = match here.get(id) {
                Some(&at) if at > (last_read - LATE_MS).max(1_000) => previous.max(at),
                _ => previous + 1,
            };
            previous
        })
        .collect();
    out.reverse();
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ids(list: &str) -> Vec<String> {
        list.split_whitespace().map(str::to_string).collect()
    }

    #[test]
    fn only_what_is_new_since_the_last_read_comes() {
        let before = ids("a b c d");
        assert_eq!(fresh(&before, None), 4);
        assert_eq!(fresh(&before, Some(&before)), 0);
        assert_eq!(fresh(&ids("x y a b c d"), Some(&before)), 2);
        assert_eq!(fresh(&ids("c a b d"), Some(&before)), 1); // played again
        assert_eq!(fresh(&ids("x a b c d old"), Some(&before)), 1);
        assert_eq!(fresh(&ids("x b d"), Some(&before)), 1); // taken out of the account
        assert_eq!(fresh(&ids("x y"), Some(&before)), 2);
    }

    #[test]
    fn songs_from_elsewhere_find_their_place() {
        let read = 1_000_000_000;
        let here = HashMap::from([("mine".to_string(), read + 50_000), ("old".to_string(), 7)]);
        // "a" was played elsewhere after "mine", "b" and "old" before it
        let at = times(&ids("a mine b old"), &here, read);
        assert_eq!(at, vec![read + 50_001, read + 50_000, read + 2, read + 1]);
        // Never read: above the songs without a time
        assert_eq!(times(&ids("a b"), &HashMap::new(), 0), vec![1_002, 1_001]);
    }
}
