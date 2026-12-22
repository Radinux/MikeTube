//! The listening journal (Android's `ListeningJournal`) and the stats drawn from it (`ListeningStats`): each song
//! heard is noted with how long it really played (pauses and seeks left out) and what that's worth — heard
//! through, partly, skipped. In the app's data: `journal/ecoutes.log` (`at;id;ms;outcome` per line, the newest
//! 20 000 kept) and `journal/morceaux.json` (the songs' titles and artists).

use std::collections::{BTreeMap, HashMap};
use std::io::Write;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};

/// (`Datelike` for reading a day's parts, also in the app)
pub use chrono::{Datelike, NaiveDate};
use chrono::{Duration, Local, TimeZone, Timelike};
use serde_json::{Value, json};

use crate::music::Track;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Outcome {
    Complete,
    Partial,
    Skip,
    Ignored,
}

impl Outcome {
    fn code(self) -> char {
        match self {
            Outcome::Complete => 'c',
            Outcome::Partial => 'p',
            Outcome::Skip => 's',
            Outcome::Ignored => 'i',
        }
    }

    fn of_code(code: &str) -> Outcome {
        match code {
            "c" => Outcome::Complete,
            "p" => Outcome::Partial,
            "s" => Outcome::Skip,
            _ => Outcome::Ignored,
        }
    }

    /// What a listen is worth (the Android app's rules). Under a second: nothing (a song passed by, an error).
    pub fn of(played_ms: u64, duration_ms: u64) -> Outcome {
        if played_ms < 1_000 {
            Outcome::Ignored
        } else if (duration_ms > 0 && (played_ms as f64 >= duration_ms as f64 * 0.8 || (duration_ms >= 60_000 && duration_ms.saturating_sub(played_ms) <= 20_000)))
            || (duration_ms == 0 && played_ms >= 120_000)
        {
            Outcome::Complete
        } else if played_ms < 30_000 && (duration_ms == 0 || played_ms < duration_ms / 2) {
            Outcome::Skip
        } else {
            Outcome::Partial
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Event {
    /// When, in ms since 1970.
    pub at: i64,
    pub id: String,
    pub played_ms: u64,
    pub outcome: Outcome,
}

/// A song of the journal, as it's shown.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Entry {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub thumbnail: Option<String>,
}

const MAX_EVENTS: usize = 20_000;

/// The listens, and the songs they point to.
type Listens = (Vec<Event>, HashMap<String, Entry>);

#[derive(Clone)]
pub struct Journal {
    dir: PathBuf,
    inner: Arc<Mutex<Listens>>,
}

impl Journal {
    pub fn open() -> Journal {
        Journal::open_in(crate::data_dir().join("journal"))
    }

    pub fn open_in(dir: PathBuf) -> Journal {
        let events = std::fs::read_to_string(dir.join("ecoutes.log"))
            .unwrap_or_default()
            .lines()
            .filter_map(|line| {
                let mut parts = line.split(';');
                let (at, id, ms, code) = (parts.next()?.parse().ok()?, parts.next()?, parts.next()?.parse().ok()?, parts.next()?);
                Some(Event { at, id: id.to_string(), played_ms: ms, outcome: Outcome::of_code(code) })
            })
            .collect();
        let saved: Value = std::fs::read(dir.join("morceaux.json")).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(Value::Null);
        let entries = saved
            .as_object()
            .into_iter()
            .flatten()
            .map(|(id, e)| {
                let entry = Entry {
                    id: id.clone(),
                    title: e["title"].as_str().unwrap_or_default().to_string(),
                    artist: e["artist"].as_str().unwrap_or_default().to_string(),
                    thumbnail: e["thumbnail"].as_str().map(str::to_string),
                };
                (id.clone(), entry)
            })
            .collect();
        Journal { dir, inner: Arc::new(Mutex::new((events, entries))) }
    }

    /// Notes a listen of `track`: `played_ms` really played, of a song of `duration_ms` (0: unknown).
    pub fn record(&self, track: &Track, played_ms: u64, duration_ms: u64, at: i64) -> Outcome {
        let outcome = if track.live { Outcome::Ignored } else { Outcome::of(played_ms, duration_ms) };
        if outcome == Outcome::Ignored {
            return outcome;
        }
        let mut inner = self.inner.lock().unwrap();
        let artist = track.artists.split(", ").next().unwrap_or(&track.artists).to_string();
        inner.1.insert(track.id.clone(), Entry { id: track.id.clone(), title: track.title.clone(), artist, thumbnail: track.thumbnail.clone() });
        let event = Event { at, id: track.id.clone(), played_ms, outcome };
        inner.0.push(event.clone());
        let _ = std::fs::create_dir_all(&self.dir);
        if inner.0.len() > MAX_EVENTS + 1000 {
            // The oldest go, and the entries no listen points to any more
            let cut = inner.0.len() - MAX_EVENTS;
            inner.0.drain(..cut);
            let text: String = inner.0.iter().map(|e| format!("{};{};{};{}\n", e.at, e.id, e.played_ms, e.outcome.code())).collect();
            let _ = std::fs::write(self.dir.join("ecoutes.log"), text);
            let kept: std::collections::HashSet<String> = inner.0.iter().map(|e| e.id.clone()).collect();
            inner.1.retain(|id, _| kept.contains(id));
        } else if let Ok(mut log) = std::fs::OpenOptions::new().create(true).append(true).open(self.dir.join("ecoutes.log")) {
            let _ = writeln!(log, "{};{};{};{}", event.at, event.id, event.played_ms, outcome.code());
        }
        let entries: serde_json::Map<String, Value> =
            inner.1.values().map(|e| (e.id.clone(), json!({ "title": e.title, "artist": e.artist, "thumbnail": e.thumbnail }))).collect();
        let _ = std::fs::write(self.dir.join("morceaux.json"), Value::Object(entries).to_string());
        outcome
    }

    /// The stats over `period`, now.
    pub fn stats(&self, period: Period) -> Stats {
        let inner = self.inner.lock().unwrap();
        compute(&inner.0, &inner.1, period, Local::now().naive_local())
    }

    /// Forgets every listen.
    pub fn clear(&self) {
        let mut inner = self.inner.lock().unwrap();
        inner.0.clear();
        inner.1.clear();
        let _ = std::fs::remove_file(self.dir.join("ecoutes.log"));
        let _ = std::fs::remove_file(self.dir.join("morceaux.json"));
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Period {
    #[default]
    Weeks4,
    Months6,
    All,
}

/// What a bar of the chart covers.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Unit {
    Day,
    Week,
    Month,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Ranked<T> {
    pub item: T,
    pub ms: u64,
    pub count: usize,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Stats {
    pub total_ms: u64,
    pub listens: usize,
    pub tracks: usize,
    pub artists: usize,
    /// The start of each bar's period, and the time listened.
    pub bars: Vec<(NaiveDate, u64)>,
    pub unit: Unit,
    /// The time listened at each hour of the day (0 → 23).
    pub hours: [u64; 24],
    pub top_artists: Vec<Ranked<String>>,
    pub top_tracks: Vec<Ranked<Entry>>,
    pub skipped: Vec<Ranked<Entry>>,
}

impl Stats {
    pub fn is_empty(&self) -> bool {
        self.listens == 0
    }
}

const TOP: usize = 10;

fn monday(day: NaiveDate) -> NaiveDate {
    day - Duration::days(day.weekday().num_days_from_monday() as i64)
}

fn first_of_month(day: NaiveDate) -> NaiveDate {
    day.with_day(1).unwrap_or(day)
}

fn months_before(day: NaiveDate, months: i32) -> NaiveDate {
    let total = day.year() * 12 + day.month0() as i32 - months;
    NaiveDate::from_ymd_opt(total.div_euclid(12), total.rem_euclid(12) as u32 + 1, 1).unwrap_or(day)
}

fn local(at: i64) -> chrono::NaiveDateTime {
    Local.timestamp_millis_opt(at).single().map(|t| t.naive_local()).unwrap_or_default()
}

fn compute(events: &[Event], entries: &HashMap<String, Entry>, period: Period, now: chrono::NaiveDateTime) -> Stats {
    let today = now.date();
    let (unit, starts): (Unit, Vec<NaiveDate>) = match period {
        Period::Weeks4 => (Unit::Day, (0..28).rev().map(|i| today - Duration::days(i)).collect()),
        Period::Months6 => (Unit::Week, (0..26).rev().map(|i| monday(today) - Duration::weeks(i)).collect()),
        Period::All => {
            let first = events.iter().filter(|e| e.outcome != Outcome::Ignored).map(|e| local(e.at).date()).min().unwrap_or(today);
            let this = first_of_month(today);
            let months = ((this.year() - first.year()) * 12 + this.month() as i32 - first.month() as i32).clamp(0, 35);
            (Unit::Month, (0..=months).rev().map(|i| months_before(this, i)).collect())
        }
    };
    let from = starts[0];
    let listened: Vec<&Event> = events.iter().filter(|e| e.outcome != Outcome::Ignored && entries.contains_key(&e.id) && local(e.at).date() >= from).collect();
    let mut bars: Vec<(NaiveDate, u64)> = starts.iter().map(|d| (*d, 0)).collect();
    let mut hours = [0u64; 24];
    for e in &listened {
        let at = local(e.at);
        let start = match unit {
            Unit::Day => at.date(),
            Unit::Week => monday(at.date()),
            Unit::Month => first_of_month(at.date()),
        };
        if let Some(bar) = bars.iter_mut().find(|(d, _)| *d == start) {
            bar.1 += e.played_ms;
        }
        hours[at.hour() as usize] += e.played_ms;
    }
    let mut by_track: BTreeMap<&str, Vec<&Event>> = BTreeMap::new();
    let mut by_artist: BTreeMap<&str, Vec<&Event>> = BTreeMap::new();
    for e in &listened {
        by_track.entry(e.id.as_str()).or_default().push(e);
        let artist = entries[&e.id].artist.as_str();
        if !artist.trim().is_empty() {
            by_artist.entry(artist).or_default().push(e);
        }
    }
    let sum = |list: &[&Event]| list.iter().map(|e| e.played_ms).sum::<u64>();
    let mut top_artists: Vec<Ranked<String>> =
        by_artist.iter().map(|(a, list)| Ranked { item: a.to_string(), ms: sum(list), count: list.iter().filter(|e| e.outcome != Outcome::Skip).count() }).collect();
    top_artists.sort_by_key(|a| std::cmp::Reverse(a.ms));
    top_artists.truncate(TOP);
    let mut top_tracks: Vec<Ranked<Entry>> = by_track
        .iter()
        .filter_map(|(id, list)| {
            let heard = list.iter().filter(|e| e.outcome != Outcome::Skip).count();
            (heard > 0).then(|| Ranked { item: entries[*id].clone(), ms: sum(list), count: heard })
        })
        .collect();
    top_tracks.sort_by(|a, b| b.count.cmp(&a.count).then(b.ms.cmp(&a.ms)));
    top_tracks.truncate(TOP);
    let mut skipped: Vec<Ranked<Entry>> = by_track
        .iter()
        .filter_map(|(id, list)| {
            let skips = list.iter().filter(|e| e.outcome == Outcome::Skip).count();
            (skips >= 2).then(|| Ranked { item: entries[*id].clone(), ms: 0, count: skips })
        })
        .collect();
    skipped.sort_by_key(|a| std::cmp::Reverse(a.count));
    skipped.truncate(5);
    Stats {
        total_ms: listened.iter().map(|e| e.played_ms).sum(),
        listens: listened.len(),
        tracks: by_track.len(),
        artists: by_artist.len(),
        bars,
        unit,
        hours,
        top_artists,
        top_tracks,
        skipped,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn outcomes_as_on_android() {
        assert_eq!(Outcome::of(500, 200_000), Outcome::Ignored);
        assert_eq!(Outcome::of(170_000, 200_000), Outcome::Complete);
        assert_eq!(Outcome::of(185_000, 200_000), Outcome::Complete);
        assert_eq!(Outcome::of(10_000, 200_000), Outcome::Skip);
        assert_eq!(Outcome::of(60_000, 200_000), Outcome::Partial);
        assert_eq!(Outcome::of(130_000, 0), Outcome::Complete);
    }

    #[test]
    fn journal_and_stats() {
        let dir = std::env::temp_dir().join(format!("miketune-journal-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let journal = Journal::open_in(dir.clone());
        let song = |id: &str, artist: &str| Track { id: id.into(), title: format!("Song {id}"), artists: artist.into(), ..Track::default() };
        let now = Local::now().timestamp_millis();
        journal.record(&song("a", "One, Two"), 180_000, 200_000, now - 3_600_000);
        journal.record(&song("a", "One, Two"), 190_000, 200_000, now - 60_000);
        journal.record(&song("b", "Two"), 5_000, 200_000, now - 30_000);
        journal.record(&song("b", "Two"), 6_000, 200_000, now - 20_000);
        journal.record(&song("c", "Three"), 400, 200_000, now);
        let stats = Journal::open_in(dir.clone()).stats(Period::Weeks4);
        assert_eq!(stats.listens, 4);
        assert_eq!(stats.tracks, 2);
        assert_eq!(stats.total_ms, 381_000);
        assert_eq!(stats.bars.len(), 28);
        assert_eq!(stats.bars.last().unwrap().1 + stats.bars[26].1, 381_000);
        assert_eq!(stats.top_artists[0].item, "One");
        assert_eq!(stats.top_tracks.len(), 1);
        assert_eq!(stats.top_tracks[0].count, 2);
        assert_eq!(stats.skipped[0].item.id, "b");
        assert_eq!(Journal::open_in(dir.clone()).stats(Period::All).bars.len(), 1);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
