//! What you keep: favorites, playlists, recently played, saved albums and artists. The same files as the Android
//! app's and the old desktop version's (`prefs/<name>.json`, each value a JSON text: `{"liste":{"t":"s","v":"[…]"}}`),
//! so the old desktop data comes over as it is.

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::mpsc;

use serde_json::{Map, Value, json};

use crate::music::{Track, large, sized};

/// How many songs "Recently played" keeps (as on Android).
const RECENT_MAX: usize = 30;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Playlist {
    pub id: String,
    pub name: String,
    pub items: Vec<Track>,
    /// A picture chosen on the phone (a file there): not used here.
    pub cover: Option<String>,
    pub sort: Option<String>,
    pub pinned: bool,
}

/// An album saved in the library.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Album {
    pub title: String,
    pub artist: String,
    pub thumbnail: Option<String>,
    /// YouTube Music's id (`MPREb_…`).
    pub id: Option<String>,
    /// Its address (the album's playlist `…playlist?list=OLAK5uy_…` when known: saving it on the account likes it).
    pub url: String,
    pub artist_id: Option<String>,
}

/// An artist saved in the library.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Artist {
    pub name: String,
    pub avatar: Option<String>,
    /// Their channel (`UC…`).
    pub id: Option<String>,
}

/// What the writer's thread does, in order.
enum Job {
    /// A value of a prefs file.
    Pref(PathBuf, &'static str, String),
    /// A whole file.
    File(PathBuf, String),
    /// Everything before is written.
    Done(mpsc::Sender<()>),
}

pub struct Library {
    dir: PathBuf,
    pub favorites: Vec<Track>,
    pub playlists: Vec<Playlist>,
    pub recent: Vec<Track>,
    /// When each song of `recent` was played (ms).
    pub recent_at: HashMap<String, i64>,
    pub albums: Vec<Album>,
    pub artists: Vec<Artist>,
    /// Saves happen in order on a thread of their own (a 140-song playlist doesn't hold the screen).
    writer: mpsc::Sender<Job>,
    revision: std::sync::atomic::AtomicU64,
}

impl Library {
    /// The app's library (`<data>/prefs`); the first time, the old desktop version's data is copied in.
    pub fn open() -> Library {
        let dir = crate::data_dir().join("prefs");
        let old = std::env::var_os("HOME").map(|home| PathBuf::from(home).join(".local/share/MikeTune/prefs"));
        if let Some(old) = old.filter(|old| old.is_dir() && !dir.join("favoris.json").exists()) {
            let _ = std::fs::create_dir_all(&dir);
            for name in ["favoris", "playlists", "musique_recente", "bibliotheque_musique"] {
                let from = old.join(format!("{name}.json"));
                if from.exists() {
                    let _ = std::fs::copy(from, dir.join(format!("{name}.json")));
                }
            }
        }
        Library::open_in(&dir)
    }

    pub fn open_in(dir: &Path) -> Library {
        let (writer, jobs) = mpsc::channel::<Job>();
        std::thread::spawn(move || {
            for job in jobs {
                match job {
                    Job::Pref(file, key, value) => write_pref(&file, key, value),
                    Job::File(file, content) => replace(&file, content),
                    Job::Done(tell) => {
                        let _ = tell.send(());
                    }
                }
            }
        });
        let list = |file: &str, key: &str| match read_pref(&dir.join(file), key) {
            Some(Value::Array(items)) => items,
            _ => Vec::new(),
        };
        let tracks = |file: &str| list(file, "liste").iter().filter_map(track_from_json).collect::<Vec<_>>();
        // (saved before songs had a time: numbers that keep their order, older than any time)
        let recent = list("musique_recente.json", "liste");
        let times = recent.iter().enumerate().filter_map(|(i, o)| Some((track_from_json(o)?.id, o["at"].as_i64().unwrap_or((RECENT_MAX.saturating_sub(i)) as i64)))).collect();
        let playlists = list("playlists.json", "liste")
            .iter()
            .filter_map(|p| {
                Some(Playlist {
                    id: p["id"].as_str()?.to_string(),
                    name: text(&p["name"]),
                    items: p["items"].as_array().map(|a| a.iter().filter_map(track_from_json).collect()).unwrap_or_default(),
                    cover: some_text(&p["cover"]),
                    sort: some_text(&p["sort"]),
                    pinned: p["pinned"].as_bool().unwrap_or(false),
                })
            })
            .collect();
        let albums = list("bibliotheque_musique.json", "albums")
            .iter()
            .map(|a| Album {
                title: text(&a["title"]),
                artist: text(&a["artist"]),
                thumbnail: some_text(&a["thumbnail"]),
                id: some_text(&a["albumId"]).or_else(|| text(&a["url"]).rsplit('/').next().filter(|id| id.starts_with("MPRE")).map(str::to_string)),
                url: text(&a["url"]),
                artist_id: some_text(&a["artistId"]),
            })
            .collect();
        let artists = list("bibliotheque_musique.json", "artistes")
            .iter()
            .map(|a| Artist {
                name: text(&a["name"]),
                avatar: some_text(&a["avatar"]),
                id: some_text(&a["channelId"]).or_else(|| text(&a["url"]).rsplit('/').next().filter(|id| id.starts_with("UC")).map(str::to_string)),
            })
            .collect();
        Library {
            favorites: tracks("favoris.json"),
            recent: tracks("musique_recente.json"),
            recent_at: times,
            playlists,
            albums,
            artists,
            dir: dir.to_path_buf(),
            writer,
            revision: Default::default(),
        }
    }

    pub fn is_favorite(&self, id: &str) -> bool {
        self.favorites.iter().any(|t| t.id == id)
    }

    /// Adds the song first in the favorites, or takes it out. True if it's a favorite now.
    pub fn toggle_favorite(&mut self, track: &Track) -> bool {
        let added = !self.is_favorite(&track.id);
        if added {
            self.favorites.insert(0, track.clone());
        } else {
            self.favorites.retain(|t| t.id != track.id);
        }
        self.save_tracks("favoris.json", &self.favorites);
        added
    }

    /// A song started: first in "Recently played", without a double.
    pub fn played(&mut self, track: &Track) {
        if self.recent.first().is_some_and(|t| t.id == track.id) {
            return;
        }
        self.recent.retain(|t| t.id != track.id);
        self.recent.insert(0, track.clone());
        let now = crate::account::now_ms() as i64;
        self.recent_at.insert(track.id.clone(), now);
        self.save_recent();
    }

    /// Songs played on the account's other devices take their place in "Recently played". True if something changed.
    pub fn played_elsewhere(&mut self, songs: Vec<(Track, i64)>) -> bool {
        let before: Vec<String> = self.recent.iter().map(|t| t.id.clone()).collect();
        for (track, at) in songs {
            let known = self.recent_at.entry(track.id.clone()).or_insert(at);
            *known = at.max(*known);
            if !self.recent.iter().any(|t| t.id == track.id) {
                self.recent.push(track);
            }
        }
        let at = &self.recent_at;
        self.recent.sort_by_key(|t| std::cmp::Reverse(at.get(&t.id).copied().unwrap_or(0)));
        self.save_recent();
        before.iter().ne(self.recent.iter().map(|t| &t.id))
    }

    fn save_recent(&mut self) {
        self.recent.truncate(RECENT_MAX);
        let recent = &self.recent;
        self.recent_at.retain(|id, _| recent.iter().any(|t| t.id == *id));
        let list = self.recent.iter().map(|t| {
            let mut o = track_to_json(t);
            o["at"] = json!(self.recent_at.get(&t.id).copied().unwrap_or(0));
            o
        });
        let value = Value::Array(list.collect()).to_string();
        let _ = self.writer.send(Job::Pref(self.dir.join("musique_recente.json"), "liste", value));
    }

    pub fn playlist(&self, id: &str) -> Option<&Playlist> {
        self.playlists.iter().find(|p| p.id == id)
    }

    /// A new playlist, first in the list. Returns its id.
    pub fn create_playlist(&mut self, name: &str) -> String {
        let id = new_id();
        self.playlists.insert(0, Playlist { id: id.clone(), name: name.trim().to_string(), items: Vec::new(), cover: None, sort: None, pinned: false });
        self.save_playlists();
        id
    }

    /// Adds a song on top of a playlist, as the Android app does (not twice). True if it was added.
    pub fn add_to_playlist(&mut self, id: &str, track: &Track) -> bool {
        let Some(playlist) = self.playlists.iter_mut().find(|p| p.id == id) else { return false };
        if playlist.items.iter().any(|t| t.id == track.id) {
            return false;
        }
        playlist.items.insert(0, track.clone());
        self.save_playlists();
        true
    }

    /// How a playlist is shown: `None` its own order, else `titre`, `artiste` or `album` (the Android ids).
    pub fn set_sort(&mut self, id: &str, sort: Option<&str>) {
        if let Some(playlist) = self.playlists.iter_mut().find(|p| p.id == id) {
            playlist.sort = sort.map(str::to_string);
            self.save_playlists();
        }
    }

    /// Moves the song at `from` of a playlist to `to`.
    pub fn move_track(&mut self, id: &str, from: usize, to: usize) {
        let Some(playlist) = self.playlists.iter_mut().find(|p| p.id == id) else { return };
        if from >= playlist.items.len() || to >= playlist.items.len() || from == to {
            return;
        }
        let track = playlist.items.remove(from);
        playlist.items.insert(to, track);
        self.save_playlists();
    }

    /// Takes a song out of a playlist. True if it was there.
    pub fn remove_from_playlist(&mut self, id: &str, track_id: &str) -> bool {
        let Some(playlist) = self.playlists.iter_mut().find(|p| p.id == id) else { return false };
        let before = playlist.items.len();
        playlist.items.retain(|t| t.id != track_id);
        let removed = playlist.items.len() != before;
        if removed {
            self.save_playlists();
        }
        removed
    }

    pub fn rename_playlist(&mut self, id: &str, name: &str) {
        let name = name.trim();
        if name.is_empty() {
            return;
        }
        if let Some(playlist) = self.playlists.iter_mut().find(|p| p.id == id) {
            playlist.name = name.to_string();
            self.save_playlists();
        }
    }

    pub fn delete_playlist(&mut self, id: &str) {
        self.playlists.retain(|p| p.id != id);
        self.save_playlists();
    }

    /// Pins the playlist on top of the lists, or unpins it.
    pub fn toggle_pin(&mut self, id: &str) {
        if let Some(playlist) = self.playlists.iter_mut().find(|p| p.id == id) {
            playlist.pinned = !playlist.pinned;
            self.save_playlists();
        }
    }

    pub fn has_album(&self, id: &str) -> bool {
        self.albums.iter().any(|a| a.id.as_deref() == Some(id))
    }

    /// Saves the album first in the library, or takes it out. True if it's saved now.
    pub fn toggle_album(&mut self, album: Album) -> bool {
        let Some(id) = album.id.clone() else { return false };
        let saved = !self.has_album(&id);
        if saved {
            self.albums.insert(0, album);
        } else {
            self.albums.retain(|a| a.id.as_deref() != Some(&id));
        }
        self.save_albums();
        saved
    }

    pub fn has_artist(&self, id: &str) -> bool {
        self.artists.iter().any(|a| a.id.as_deref() == Some(id))
    }

    /// Saves the artist first in the library, or takes them out. True if they're saved now.
    pub fn toggle_artist(&mut self, artist: Artist) -> bool {
        let Some(id) = artist.id.clone() else { return false };
        let saved = !self.has_artist(&id);
        if saved {
            self.artists.insert(0, artist);
        } else {
            self.artists.retain(|a| a.id.as_deref() != Some(&id));
        }
        let list: Vec<Value> = self
            .artists
            .iter()
            .map(|a| {
                let id = a.id.clone().unwrap_or_default();
                json!({ "name": a.name, "avatar": a.avatar.clone().unwrap_or_default(), "url": format!("https://www.youtube.com/channel/{id}"), "channelId": id, "subscribers": -1 })
            })
            .collect();
        let _ = self.writer.send(Job::Pref(self.dir.join("bibliotheque_musique.json"), "artistes", Value::Array(list).to_string()));
        saved
    }

    /// What the account's sync shares emptied (favorites, playlists, saved albums): another account's take their
    /// place.
    pub fn clear_synced(&mut self) {
        self.favorites.clear();
        self.playlists.clear();
        self.albums.clear();
        self.save_favorites();
        self.save_playlists();
        self.save_albums();
    }

    /// "Recently played" emptied ("For you" starts over).
    pub fn clear_history(&mut self) {
        self.recent.clear();
        self.save_recent();
    }

    /// Everything of the library emptied on this computer: favorites, playlists, saved albums and artists,
    /// history. (The account's sync memory goes with it: [`crate::account::forget_sync`].)
    pub fn clear_all(&mut self) {
        self.clear_synced();
        self.artists.clear();
        let _ = self.writer.send(Job::Pref(self.dir.join("bibliotheque_musique.json"), "artistes", "[]".to_string()));
        self.clear_history();
    }

    /// Pinned playlists first (the order stays otherwise), as the Android app shows them.
    /// The Home's mood (the Android app's `radio` › `ambiance`), `lofi` at first.
    pub fn mood(&self) -> String {
        let file = self.dir.join("radio.json");
        let prefs: Option<Value> = std::fs::read(file).ok().and_then(|b| serde_json::from_slice(&b).ok());
        prefs.and_then(|p| p.get("ambiance")?.get("v")?.as_str().map(str::to_string)).unwrap_or_else(|| "lofi".to_string())
    }

    pub fn set_mood(&self, id: &str) {
        let _ = self.writer.send(Job::Pref(self.dir.join("radio.json"), "ambiance", id.to_string()));
    }

    /// The lyrics' translation button, kept (`paroles.json` › `traduire`).
    pub fn translate_lyrics(&self) -> bool {
        let prefs: Option<Value> = std::fs::read(self.dir.join("paroles.json")).ok().and_then(|b| serde_json::from_slice(&b).ok());
        prefs.and_then(|p| p.get("traduire")?.get("v")?.as_str().map(|v| v == "true")).unwrap_or(false)
    }

    pub fn set_translate_lyrics(&self, on: bool) {
        let _ = self.writer.send(Job::Pref(self.dir.join("paroles.json"), "traduire", on.to_string()));
    }

    pub fn pinned_first(&self) -> Vec<&Playlist> {
        let mut list: Vec<&Playlist> = self.playlists.iter().collect();
        list.sort_by_key(|p| !p.pinned);
        list
    }

    /// The "Found songs" playlist (recognized songs, newest first): created with its first song, and again if it
    /// was deleted (the Android app's `morceaux_trouves`). Gives its id and whether the song is new in it.
    pub fn add_found(&mut self, name: &str, track: &Track) -> (String, bool) {
        let file = self.dir.join("morceaux_trouves.json");
        let kept = std::fs::read(&file)
            .ok()
            .and_then(|b| serde_json::from_slice::<Value>(&b).ok())
            .and_then(|prefs| prefs["playlist"]["v"].as_str().map(str::to_string))
            .filter(|id| self.playlist(id).is_some());
        let id = kept
            .or_else(|| self.playlists.iter().find(|p| p.name.eq_ignore_ascii_case(name)).map(|p| p.id.clone()))
            .unwrap_or_else(|| self.create_playlist(name));
        let _ = self.writer.send(Job::Pref(file, "playlist", id.clone()));
        let Some(playlist) = self.playlists.iter_mut().find(|p| p.id == id) else { return (id, false) };
        if playlist.items.iter().any(|t| t.id == track.id) {
            return (id, false);
        }
        playlist.items.insert(0, track.clone());
        self.save_playlists();
        (id, true)
    }

    /// Grows at each change of the favorites, playlists or albums (what the account's sync sends).
    pub fn revision(&self) -> u64 {
        self.revision.load(std::sync::atomic::Ordering::Relaxed)
    }

    /// Remembers a sync, once what it brought ([`Library::apply`]) is on disk: the other way round, an app closed in
    /// between would take what never arrived for removals.
    pub fn commit(&self, state: &crate::sync::State) {
        let _ = self.writer.send(Job::File(crate::account::sync_file(), state.to_json()));
    }

    /// Waits for everything to be on disk (before leaving), 3 s at most.
    pub fn flush(&self) {
        let _ = self.written().recv_timeout(std::time::Duration::from_secs(3));
    }

    /// Told once everything saved until now is on disk.
    pub fn written(&self) -> mpsc::Receiver<()> {
        let (tell, done) = mpsc::channel();
        let _ = self.writer.send(Job::Done(tell));
        done
    }

    fn changed(&self) {
        self.revision.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    }

    pub(crate) fn save_favorites(&self) {
        self.save_tracks("favoris.json", &self.favorites);
    }

    /// Writes the saved albums (`bibliotheque_musique` › `albums`, the Android format).
    pub fn save_albums(&self) {
        let list: Vec<Value> = self
            .albums
            .iter()
            .map(|a| {
                json!({
                    "url": a.url,
                    "title": a.title,
                    "artist": a.artist,
                    "thumbnail": a.thumbnail.clone().unwrap_or_default(),
                    "count": -1,
                    "albumId": a.id.clone().unwrap_or_default(),
                    "artistId": a.artist_id.clone().unwrap_or_default(),
                })
            })
            .collect();
        self.changed();
        let _ = self.writer.send(Job::Pref(self.dir.join("bibliotheque_musique.json"), "albums", Value::Array(list).to_string()));
    }

    fn save_tracks(&self, file: &str, tracks: &[Track]) {
        if file == "favoris.json" {
            self.changed();
        }
        let value = Value::Array(tracks.iter().map(track_to_json).collect()).to_string();
        let _ = self.writer.send(Job::Pref(self.dir.join(file), "liste", value));
    }

    pub(crate) fn save_playlists(&self) {
        self.changed();
        let list: Vec<Value> = self
            .playlists
            .iter()
            .map(|p| {
                json!({
                    "id": p.id,
                    "name": p.name,
                    "items": p.items.iter().map(track_to_json).collect::<Vec<_>>(),
                    "cover": p.cover.clone().unwrap_or_default(),
                    "sort": p.sort.clone().unwrap_or_default(),
                    "pinned": p.pinned,
                })
            })
            .collect();
        let _ = self.writer.send(Job::Pref(self.dir.join("playlists.json"), "liste", Value::Array(list).to_string()));
    }
}

/// One value of a prefs file (its JSON text read back).
fn read_pref(file: &Path, key: &str) -> Option<Value> {
    let prefs: Value = serde_json::from_slice(&std::fs::read(file).ok()?).ok()?;
    serde_json::from_str(prefs.get(key)?.get("v")?.as_str()?).ok()
}

/// Writes one value of a prefs file, keeping its other values; through a temporary file (never half written).
fn write_pref(file: &Path, key: &str, value: String) {
    let mut prefs: Map<String, Value> = std::fs::read(file).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default();
    prefs.insert(key.to_string(), json!({ "t": "s", "v": value }));
    if let Some(dir) = file.parent() {
        let _ = std::fs::create_dir_all(dir);
    }
    replace(file, Value::Object(prefs).to_string());
}

/// Writes a file through a temporary one (never half written).
pub(crate) fn replace(file: &Path, content: String) {
    let temporary = file.with_extension("json.tmp");
    if std::fs::write(&temporary, content).is_ok() {
        let _ = std::fs::rename(&temporary, file);
    }
}

fn text(value: &Value) -> String {
    value.as_str().unwrap_or_default().to_string()
}

fn some_text(value: &Value) -> Option<String> {
    value.as_str().filter(|s| !s.is_empty()).map(str::to_string)
}

/// The video id of a YouTube address (`watch?v=…`, `youtu.be/…`).
pub fn video_id(url: &str) -> Option<String> {
    let id = match url.find("v=") {
        Some(at) => &url[at + 2..],
        None => &url[url.find("youtu.be/")? + 9..],
    };
    let id: String = id.chars().take_while(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_').collect();
    (!id.is_empty()).then_some(id)
}

/// A song as the Android app writes it (`toTrackJson`).
pub fn track_from_json(o: &Value) -> Option<Track> {
    let thumbnail = some_text(&o["thumbnail"]);
    let duration = o["duration"].as_i64().filter(|d| *d > 0).map(|d| d as u32);
    Some(Track {
        id: video_id(o["url"].as_str()?)?,
        title: text(&o["title"]),
        artists: text(&o["channel"]),
        album: some_text(&o["album"]),
        duration,
        thumbnail: thumbnail.as_deref().map(|t| sized(t, 240)),
        cover: thumbnail.as_deref().map(large),
        album_id: some_text(&o["albumId"]),
        artist_id: some_text(&o["artistId"]),
        music_type: some_text(&o["musicType"]),
        live: o["live"].as_bool().unwrap_or(false),
    })
}

pub fn track_to_json(track: &Track) -> Value {
    let thumbnail = track.cover.as_deref().or(track.thumbnail.as_deref()).map(|t| sized(t, 544)).unwrap_or_default();
    let mut o = json!({
        "url": format!("https://www.youtube.com/watch?v={}", track.id),
        "title": track.title,
        "channel": track.artists,
        "thumbnail": thumbnail,
        "live": track.live,
        "duration": track.duration.map(i64::from).unwrap_or(-1),
        "short": false,
    });
    for (key, value) in [("album", &track.album), ("artistId", &track.artist_id), ("albumId", &track.album_id), ("musicType", &track.music_type)] {
        if let Some(value) = value {
            o[key] = json!(value);
        }
    }
    o
}

/// A random id in the UUID shape (the Android app's playlist ids).
pub fn new_id() -> String {
    use std::hash::{BuildHasher, Hasher};
    let mut bits = [0u64; 2];
    for (i, part) in bits.iter_mut().enumerate() {
        let mut hasher = std::collections::hash_map::RandomState::new().build_hasher();
        hasher.write_u128(std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0));
        hasher.write_usize(i);
        *part = hasher.finish();
    }
    let hex = format!("{:016x}{:016x}", bits[0], bits[1]);
    format!("{}-{}-4{}-a{}-{}", &hex[0..8], &hex[8..12], &hex[13..16], &hex[17..20], &hex[20..32])
}

/// The songs of a playlist in the order it's shown (`sort`: the Android ids; unknown ones keep the order). Stable:
/// equal ones keep the playlist's order.
pub fn sorted(items: &[Track], sort: Option<&str>) -> Vec<Track> {
    let mut out = items.to_vec();
    let key = |s: &str| s.to_lowercase();
    match sort {
        Some("titre") => out.sort_by_cached_key(|t| key(&t.title)),
        Some("artiste") => out.sort_by_cached_key(|t| (key(&t.artists), key(&t.title))),
        // The album first (the ones without one at the end), its id apart two of the same name, then the artist
        Some("album") => out.sort_by_cached_key(|t| (t.album.is_none(), t.album.as_deref().map(key), t.album_id.clone(), key(&t.artists))),
        _ => {}
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sorts_like_android() {
        let song = |title: &str, artists: &str, album: Option<&str>| Track { title: title.into(), artists: artists.into(), album: album.map(Into::into), ..Track::default() };
        let items = [song("b", "Zed", None), song("A", "abba", Some("Y")), song("c", "Abba", Some("x"))];
        let titles = |sort| sorted(&items, sort).iter().map(|t| t.title.clone()).collect::<Vec<_>>();
        assert_eq!(titles(None), ["b", "A", "c"]);
        assert_eq!(titles(Some("titre")), ["A", "b", "c"]);
        assert_eq!(titles(Some("artiste")), ["A", "c", "b"]);
        assert_eq!(titles(Some("album")), ["c", "A", "b"]);
    }

    #[test]
    fn reads_and_writes_the_android_format() {
        let dir = std::env::temp_dir().join(format!("miketune-library-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let song = r#"[{"url":"https://www.youtube.com/watch?v=7-ZjX76aps8","title":"Song","channel":"Artist","thumbnail":"https://lh3.googleusercontent.com/x=w544-h544-l90-rj","live":false,"duration":212,"short":false,"albumId":"MPREb_1"}]"#;
        std::fs::write(dir.join("favoris.json"), json!({ "liste": { "t": "s", "v": song } }).to_string()).unwrap();

        let mut library = Library::open_in(&dir);
        assert_eq!(library.favorites.len(), 1);
        let track = library.favorites[0].clone();
        assert_eq!(track.id, "7-ZjX76aps8");
        assert_eq!(track.duration, Some(212));
        assert_eq!(track.thumbnail.as_deref(), Some("https://lh3.googleusercontent.com/x=w240-h240-l90-rj"));

        let id = library.create_playlist("  Road trip ");
        assert!(library.add_to_playlist(&id, &track));
        assert!(!library.add_to_playlist(&id, &track));
        assert!(!library.toggle_favorite(&track));
        library.played(&track);
        drop(library); // the writer finishes its queue, then stops
        std::thread::sleep(std::time::Duration::from_millis(200));

        let again = Library::open_in(&dir);
        assert!(again.favorites.is_empty());
        assert_eq!(again.playlists[0].name, "Road trip");
        assert_eq!(again.playlists[0].items[0].album_id.as_deref(), Some("MPREb_1"));
        assert_eq!(again.recent[0].thumbnail.as_deref(), Some("https://lh3.googleusercontent.com/x=w240-h240-l90-rj"));
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn songs_played_elsewhere_take_their_place() {
        let dir = std::env::temp_dir().join(format!("miketune-recent-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let song = |id: &str| Track { id: id.into(), title: id.into(), ..Track::default() };
        let mut library = Library::open_in(&dir);
        library.played(&song("one"));
        library.played(&song("two"));
        library.recent_at = HashMap::from([("one".to_string(), 5_000), ("two".to_string(), 9_000)]);
        assert!(library.played_elsewhere(vec![(song("new"), 9_500), (song("mid"), 7_000), (song("one"), 5_000)]));
        let order = |l: &Library| l.recent.iter().map(|t| t.id.clone()).collect::<Vec<_>>();
        assert_eq!(order(&library), ["new", "two", "mid", "one"]);
        assert!(!library.played_elsewhere(vec![(song("mid"), 7_000)]));
        library.flush();
        let again = Library::open_in(&dir);
        assert_eq!(order(&again), order(&library));
        assert_eq!(again.recent_at["mid"], 7_000);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn video_ids() {
        assert_eq!(video_id("https://www.youtube.com/watch?v=NK_TYyeOCQQ&t=3").as_deref(), Some("NK_TYyeOCQQ"));
        assert_eq!(video_id("https://youtu.be/abc-123").as_deref(), Some("abc-123"));
        assert_eq!(video_id("https://www.youtube.com/channel/UCx"), None);
    }
}
