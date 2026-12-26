//! What the app finds again at the next launch: volume, shuffle, repeat, the window's size, the queue and where the
//! song was. Two files, so that the place in the song (written often) doesn't write the whole queue again.

use std::path::Path;

use serde_json::{Value, json};

use crate::library::{replace, track_from_json, track_to_json};
use crate::music::Track;

/// Songs of the queue kept: some already heard, the rest to come.
const KEPT: usize = 500;
const KEPT_BEFORE: usize = 100;

#[derive(Debug, Clone, PartialEq)]
pub struct Session {
    pub volume: f32,
    pub shuffle: bool,
    /// 0: off, 1: all, 2: one.
    pub repeat: u8,
    /// The window's size, out of full screen.
    pub width: f32,
    pub height: f32,
    pub maximized: bool,
    /// The playing song, and where it was (seconds).
    pub song: Option<String>,
    pub position: f64,
}

impl Default for Session {
    fn default() -> Self {
        Session { volume: 0.8, shuffle: false, repeat: 0, width: 1280.0, height: 800.0, maximized: false, song: None, position: 0.0 }
    }
}

/// The queue, the place of the playing song, and the list it comes from (`favorites`, or a playlist's id).
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Queue {
    pub tracks: Vec<Track>,
    pub index: usize,
    pub from: Option<String>,
}

impl Session {
    pub fn load(dir: &Path) -> Session {
        let saved = read(&dir.join("session.json"));
        let d = Session::default();
        let number = |key: &str, or: f64| saved[key].as_f64().unwrap_or(or);
        Session {
            volume: number("volume", d.volume as f64).clamp(0.0, 1.0) as f32,
            shuffle: saved["shuffle"].as_bool().unwrap_or(false),
            repeat: number("repeat", 0.0).clamp(0.0, 2.0) as u8,
            width: number("width", d.width as f64).clamp(900.0, 8000.0) as f32,
            height: number("height", d.height as f64).clamp(560.0, 8000.0) as f32,
            maximized: saved["maximized"].as_bool().unwrap_or(false),
            song: saved["song"].as_str().map(str::to_string),
            position: number("position", 0.0).max(0.0),
        }
    }

    pub fn save(&self, dir: &Path) {
        let value = json!({
            "volume": self.volume, "shuffle": self.shuffle, "repeat": self.repeat,
            "width": self.width, "height": self.height, "maximized": self.maximized,
            "song": self.song, "position": self.position,
        });
        replace(&dir.join("session.json"), value.to_string());
    }
}

impl Queue {
    /// `song`: the playing one, from [`Session`] (written more often than the queue).
    pub fn load(dir: &Path, song: Option<&str>) -> Queue {
        let saved = read(&dir.join("queue.json"));
        let tracks: Vec<Track> = saved["tracks"].as_array().into_iter().flatten().filter_map(track_from_json).collect();
        let index = song.and_then(|id| tracks.iter().position(|t| t.id == id)).unwrap_or(0);
        Queue { tracks, index, from: saved["from"].as_str().map(str::to_string) }
    }

    pub fn save(&self, dir: &Path) {
        let first = if self.tracks.len() > KEPT { self.index.saturating_sub(KEPT_BEFORE).min(self.tracks.len() - KEPT) } else { 0 };
        let tracks: Vec<Value> = self.tracks.iter().skip(first).take(KEPT).map(track_to_json).collect();
        replace(&dir.join("queue.json"), json!({ "tracks": tracks, "from": self.from }).to_string());
    }
}

fn read(file: &Path) -> Value {
    std::fs::read(file).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(Value::Null)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn found_again() {
        let dir = std::env::temp_dir().join(format!("miketune-session-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        // First launch: nothing there
        assert_eq!(Session::load(&dir), Session::default());
        assert_eq!(Queue::load(&dir, None), Queue::default());

        let tracks: Vec<Track> = (0..700).map(|i| Track { id: format!("song-{i:03}"), title: format!("Song {i}"), ..Track::default() }).collect();
        let session = Session { volume: 0.25, shuffle: true, repeat: 2, song: Some("song-300".into()), position: 61.5, ..Session::default() };
        session.save(&dir);
        Queue { tracks, index: 300, from: Some("list".into()) }.save(&dir);

        let session_read = Session::load(&dir);
        let queue = Queue::load(&dir, session_read.song.as_deref());
        std::fs::remove_dir_all(&dir).unwrap();
        assert_eq!(session_read, session);
        assert_eq!((queue.tracks.len(), queue.index, queue.from.as_deref()), (500, 100, Some("list")));
        assert_eq!(queue.tracks[queue.index].title, "Song 300");
    }
}
