//! Downloads, as the Android app keeps them (`PlaylistDownloads`): the ⤓ button of a playlist, the favorites or a
//! saved album keeps its songs on this computer, private to the app (`offline/` in its data, no files to sort), so
//! they play at once and without network. One download at a time, with a pause between two, to spare YouTube. A
//! song added to a downloaded list is downloaded; taken out of every one (or the list no longer downloaded), it is
//! deleted. A song YouTube refuses three times is left out until the list is downloaded again.
//!
//! `offline/index.json`: the lists kept (`"favoris"`, a playlist's id, `"album:<id>"` with its songs, since a saved
//! album doesn't keep them) and the songs on disk (file, size, codec, the song in the library's format).

use std::collections::{BTreeMap, HashMap, HashSet, VecDeque};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use serde_json::{Value, json};

use crate::library::{track_from_json, track_to_json};
use crate::music::{Music, Sound, Stream, Track};
use crate::player::RangeReader;

/// The favorites' key among the downloaded lists.
pub const FAVORITES: &str = "favoris";

/// The key of a saved album.
pub fn album_key(id: &str) -> String {
    format!("album:{id}")
}

#[derive(Debug, Clone)]
struct Song {
    file: String,
    size: u64,
    codec: Option<String>,
    track: Track,
}

#[derive(Default)]
struct Inner {
    /// Downloaded lists: their songs when the library doesn't keep them (albums).
    lists: BTreeMap<String, Option<Vec<Track>>>,
    songs: BTreeMap<String, Song>,
    queue: VecDeque<Track>,
    running: bool,
    /// The song downloading, and how far (0 to 1).
    current: Option<(Track, f32)>,
    failures: HashMap<String, u32>,
    unavailable: HashSet<String>,
}

/// What's downloading.
#[derive(Debug, Clone, PartialEq)]
pub struct Progress {
    pub title: String,
    pub done: f32,
    /// Songs still to download, this one included.
    pub left: usize,
}

#[derive(Clone)]
pub struct Offline {
    dir: PathBuf,
    inner: Arc<Mutex<Inner>>,
}

impl Offline {
    pub fn open() -> Offline {
        Offline::open_in(&crate::data_dir().join("offline"))
    }

    pub fn open_in(dir: &Path) -> Offline {
        let _ = std::fs::create_dir_all(dir);
        let mut inner = Inner::default();
        let index: Value = std::fs::read(dir.join("index.json")).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(Value::Null);
        for (key, list) in index["lists"].as_object().into_iter().flatten() {
            let tracks = list["tracks"].as_array().map(|a| a.iter().filter_map(track_from_json).collect());
            inner.lists.insert(key.clone(), tracks);
        }
        for (id, song) in index["songs"].as_object().into_iter().flatten() {
            let (Some(file), Some(size), Some(track)) = (song["file"].as_str(), song["size"].as_u64(), track_from_json(&song["track"])) else { continue };
            // Only what is really there, whole
            if std::fs::metadata(dir.join(file)).is_ok_and(|m| m.len() == size) {
                inner.songs.insert(id.clone(), Song { file: file.to_string(), size, codec: song["codec"].as_str().map(str::to_string), track });
            }
        }
        // Pieces of an interrupted download
        for entry in std::fs::read_dir(dir).into_iter().flatten().flatten() {
            if entry.path().extension().is_some_and(|e| e == "part") {
                let _ = std::fs::remove_file(entry.path());
            }
        }
        Offline { dir: dir.to_path_buf(), inner: Arc::new(Mutex::new(inner)) }
    }

    fn save(&self, inner: &Inner) {
        let lists: serde_json::Map<String, Value> = inner
            .lists
            .iter()
            .map(|(key, tracks)| {
                let mut list = json!({});
                if let Some(tracks) = tracks {
                    list["tracks"] = Value::Array(tracks.iter().map(track_to_json).collect());
                }
                (key.clone(), list)
            })
            .collect();
        let songs: serde_json::Map<String, Value> = inner
            .songs
            .iter()
            .map(|(id, s)| (id.clone(), json!({ "file": s.file, "size": s.size, "codec": s.codec, "track": track_to_json(&s.track) })))
            .collect();
        let text = json!({ "lists": lists, "songs": songs }).to_string();
        let temporary = self.dir.join("index.json.tmp");
        if std::fs::write(&temporary, text).is_ok() {
            let _ = std::fs::rename(temporary, self.dir.join("index.json"));
        }
    }

    /// Whether the list `key` is downloaded.
    pub fn kept(&self, key: &str) -> bool {
        self.inner.lock().unwrap().lists.contains_key(key)
    }

    /// Downloads the list `key` (`tracks`: its songs, for an album) or stops keeping it.
    pub fn keep(&self, key: &str, tracks: Option<Vec<Track>>, on: bool) {
        let mut inner = self.inner.lock().unwrap();
        if on {
            inner.lists.insert(key.to_string(), tracks);
            // Asked again: the songs refused before are tried again
            inner.unavailable.clear();
            inner.failures.clear();
        } else {
            inner.lists.remove(key);
        }
        self.save(&inner);
    }

    /// The downloaded lists, with their songs when the library doesn't keep them.
    pub fn lists(&self) -> Vec<(String, Option<Vec<Track>>)> {
        self.inner.lock().unwrap().lists.iter().map(|(k, v)| (k.clone(), v.clone())).collect()
    }

    pub fn has(&self, id: &str) -> bool {
        self.inner.lock().unwrap().songs.contains_key(id)
    }

    /// How many of `tracks` are on this computer.
    pub fn count(&self, tracks: &[Track]) -> usize {
        let inner = self.inner.lock().unwrap();
        tracks.iter().filter(|t| inner.songs.contains_key(&t.id)).count()
    }

    /// A downloaded song, ready for the player (read from the disk).
    pub fn local(&self, id: &str) -> Option<Stream> {
        let inner = self.inner.lock().unwrap();
        let song = inner.songs.get(id)?;
        let path = self.dir.join(&song.file);
        if !std::fs::metadata(&path).is_ok_and(|m| m.len() == song.size) {
            return None;
        }
        let sound = Sound { codec: song.codec.clone(), ..Sound::default() };
        Some(Stream { url: format!("file://{}", path.display()), size: song.size, user_agent: String::new(), available_at: None, live: false, sound })
    }

    pub fn progress(&self) -> Option<Progress> {
        let inner = self.inner.lock().unwrap();
        let (track, done) = inner.current.as_ref()?;
        Some(Progress { title: track.title.clone(), done: *done, left: inner.queue.len() + 1 })
    }

    /// Brings the disk in line with `wanted` (the songs of every downloaded list): deletes the others, downloads
    /// the missing ones in the background.
    pub fn sync(&self, wanted: Vec<Track>, music: &Music) {
        let mut inner = self.inner.lock().unwrap();
        let mut seen = HashSet::new();
        let wanted: Vec<Track> = wanted.into_iter().filter(|t| !t.live && seen.insert(t.id.clone())).collect();
        let gone: Vec<String> = inner.songs.keys().filter(|id| !seen.contains(*id)).cloned().collect();
        for id in &gone {
            if let Some(song) = inner.songs.remove(id) {
                let _ = std::fs::remove_file(self.dir.join(song.file));
            }
        }
        if !gone.is_empty() {
            self.save(&inner);
        }
        let downloading = inner.current.as_ref().map(|(t, _)| t.id.clone());
        let missing: VecDeque<Track> = wanted
            .into_iter()
            .filter(|t| !inner.songs.contains_key(&t.id) && !inner.unavailable.contains(&t.id) && downloading.as_ref() != Some(&t.id))
            .collect();
        inner.queue = missing;
        if inner.running || inner.queue.is_empty() {
            return;
        }
        inner.running = true;
        let (offline, music) = (self.clone(), music.clone());
        std::thread::spawn(move || offline.work(music));
    }

    /// The downloads, one after the other, until there's nothing left.
    fn work(&self, music: Music) {
        let Ok(runtime) = tokio::runtime::Builder::new_current_thread().enable_all().build() else {
            self.inner.lock().unwrap().running = false;
            return;
        };
        loop {
            let track = {
                let mut inner = self.inner.lock().unwrap();
                match inner.queue.pop_front() {
                    Some(track) => {
                        inner.current = Some((track.clone(), 0.0));
                        track
                    }
                    None => {
                        inner.running = false;
                        inner.current = None;
                        return;
                    }
                }
            };
            let result = runtime.block_on(music.stream(&track.id)).and_then(|stream| self.download(&track, stream));
            let mut inner = self.inner.lock().unwrap();
            inner.current = None;
            let pause = match result {
                Ok(song) => {
                    // (taken out of its lists meanwhile: not kept)
                    if inner.lists.is_empty() {
                        let _ = std::fs::remove_file(self.dir.join(&song.file));
                    } else {
                        inner.songs.insert(track.id.clone(), song);
                        self.save(&inner);
                    }
                    Duration::from_secs(1)
                }
                Err(_) => {
                    let failures = inner.failures.entry(track.id.clone()).or_insert(0);
                    *failures += 1;
                    if *failures >= 3 {
                        inner.unavailable.insert(track.id.clone());
                    } else {
                        inner.queue.push_back(track);
                    }
                    Duration::from_secs(5)
                }
            };
            drop(inner);
            std::thread::sleep(pause);
        }
    }

    /// The whole stream into `<id>.<ext>`, through the player's reader (YouTube only answers bounded ranges).
    fn download(&self, track: &Track, stream: Stream) -> Result<Song, String> {
        let extension = if stream.sound.codec.as_deref() == Some("Opus") { "webm" } else { "m4a" };
        let file = format!("{}.{extension}", track.id);
        let part = self.dir.join(format!("{file}.part"));
        let (size, codec) = (stream.size, stream.sound.codec.clone());
        let mut out = std::fs::File::create(&part).map_err(|e| e.to_string())?;
        let mut reader = RangeReader::new(stream);
        let mut written = 0u64;
        let result = loop {
            match reader.next(512 * 1024) {
                Ok(Some(bytes)) => {
                    if let Err(e) = out.write_all(&bytes) {
                        break Err(e.to_string());
                    }
                    written += bytes.len() as u64;
                    if let Some((_, done)) = &mut self.inner.lock().unwrap().current {
                        *done = written as f32 / size.max(1) as f32;
                    }
                }
                Ok(None) => break Ok(()),
                Err(e) => break Err(e),
            }
        };
        if result.is_err() || written != size {
            let _ = std::fs::remove_file(&part);
            return Err(result.err().unwrap_or_else(|| "incomplete download".into()));
        }
        std::fs::rename(&part, self.dir.join(&file)).map_err(|e| e.to_string())?;
        Ok(Song { file, size, codec, track: track.clone() })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn keeps_lists_and_reads_songs_back() {
        let dir = std::env::temp_dir().join(format!("miketune-offline-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let offline = Offline::open_in(&dir);
        let track = Track { id: "abcdefghijk".into(), title: "Song".into(), ..Track::default() };
        offline.keep(&album_key("x"), Some(vec![track.clone()]), true);
        std::fs::write(dir.join("abcdefghijk.webm"), b"12345").unwrap();
        offline.inner.lock().unwrap().songs.insert(track.id.clone(), Song { file: "abcdefghijk.webm".into(), size: 5, codec: Some("Opus".into()), track: track.clone() });
        offline.save(&offline.inner.lock().unwrap());

        let again = Offline::open_in(&dir);
        assert!(again.kept("album:x"));
        assert_eq!(again.lists()[0].1.as_ref().map(Vec::len), Some(1));
        let stream = again.local("abcdefghijk").unwrap();
        assert_eq!(stream.size, 5);
        assert!(stream.url.starts_with("file://"));
        // A file cut short doesn't count
        std::fs::write(dir.join("abcdefghijk.webm"), b"12").unwrap();
        assert!(Offline::open_in(&dir).local("abcdefghijk").is_none());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
