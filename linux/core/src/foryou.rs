//! "For you" on the Home page, a lighter take on the Android app's `MusicForYou` (which also reads a listening
//! journal and genres, not kept here yet):
//! - the seeds: your last songs played, then your newest favorites; each gives its YouTube Music radio;
//! - "For you": the songs of those radios (higher when several radios give them), without what you already have
//!   (favorites, playlists, recently played), 2 per artist at most;
//! - a mix for the artist of each of the first 3 seeds: the seed, then its radio;
//! - "Rediscover": songs of your playlists and favorites you haven't played lately, a new pick each day.

use std::collections::{HashMap, HashSet};

use crate::music::{Music, Track};

const MAX_SEEDS: usize = 5;
const MAX_MIXES: usize = 3;
const MAX_TRACKS: usize = 30;

/// A playlist the app makes from your listening.
#[derive(Debug, Clone)]
pub struct Mix {
    pub id: String,
    pub kind: MixKind,
    pub tracks: Vec<Track>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum MixKind {
    /// An artist's mix (their name).
    Artist(String),
    Rediscover,
}

#[derive(Debug, Clone, Default)]
pub struct Suggestions {
    pub tracks: Vec<Track>,
    pub mixes: Vec<Mix>,
}

/// The songs the suggestions start from: the last ones played, then the newest favorites (no live streams).
pub fn seeds(recent: &[Track], favorites: &[Track]) -> Vec<Track> {
    let mut seen = HashSet::new();
    recent
        .iter()
        .take(3)
        .chain(favorites.iter())
        .filter(|t| !t.live && seen.insert(t.id.clone()))
        .take(MAX_SEEDS)
        .cloned()
        .collect()
}

/// What changes the suggestions: the seeds (while they stay the same, nothing is asked again).
pub fn key(seeds: &[Track]) -> String {
    seeds.iter().map(|t| t.id.as_str()).collect::<Vec<_>>().join(",")
}

/// Builds the suggestions: one radio per seed (asked together), then the ranking. `known`: the songs you
/// already have; `loved`: your playlists and favorites; `recent`: played lately.
pub async fn suggest(music: &Music, seeds: Vec<Track>, known: HashSet<String>, loved: Vec<Track>, recent: HashSet<String>) -> Suggestions {
    let radios = futures_join(seeds.iter().map(|seed| {
        let music = music.clone();
        let id = seed.id.clone();
        async move { music.radio(&id).await.unwrap_or_default() }
    }))
    .await;
    let radios: Vec<(Track, Vec<Track>)> = seeds
        .into_iter()
        .zip(radios)
        .map(|(seed, radio)| {
            let mut seen = HashSet::new();
            let tracks = radio.into_iter().filter(|t| !t.live && t.id != seed.id && seen.insert(t.id.clone())).collect::<Vec<_>>();
            (seed, tracks)
        })
        .filter(|(_, tracks)| tracks.len() >= 4)
        .collect();

    let tracks = rank(&radios, &known);
    let mut mixes = Vec::new();
    let mut artists = HashSet::new();
    for (seed, radio) in &radios {
        let artist = first_artist(&seed.artists);
        if mixes.len() == MAX_MIXES || artist.is_empty() || !artists.insert(artist.to_lowercase()) {
            continue;
        }
        let tracks = std::iter::once(seed.clone()).chain(radio.iter().cloned()).take(MAX_TRACKS).collect();
        mixes.push(Mix { id: format!("mix:{artist}"), kind: MixKind::Artist(artist.to_string()), tracks });
    }
    let day = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs() / 86_400).unwrap_or(0);
    let forgotten = rediscover(loved, &recent, day);
    if forgotten.len() >= 4 {
        mixes.push(Mix { id: "redecouvertes".to_string(), kind: MixKind::Rediscover, tracks: forgotten });
    }
    Suggestions { tracks, mixes }
}

/// The radios' songs, best first: a song several radios give, or near the top of one, comes first.
fn rank(radios: &[(Track, Vec<Track>)], known: &HashSet<String>) -> Vec<Track> {
    let mut scores: HashMap<&str, (f64, &Track)> = HashMap::new();
    for (_, radio) in radios {
        for (place, track) in radio.iter().enumerate() {
            if known.contains(&track.id) {
                continue;
            }
            let entry = scores.entry(track.id.as_str()).or_insert((0.0, track));
            entry.0 += 1.0 / (1.0 + place as f64 * 0.08);
        }
    }
    let mut ranked: Vec<(f64, &Track)> = scores.into_values().collect();
    ranked.sort_by(|a, b| b.0.total_cmp(&a.0).then_with(|| a.1.id.cmp(&b.1.id)));
    let mut per_artist: HashMap<String, usize> = HashMap::new();
    ranked
        .into_iter()
        .filter(|(_, t)| {
            let count = per_artist.entry(first_artist(&t.artists).to_lowercase()).or_default();
            *count += 1;
            *count <= 2
        })
        .map(|(_, t)| t.clone())
        .take(MAX_TRACKS)
        .collect()
}

/// Songs you love, not played lately: a pick that changes each day (the same all day long).
fn rediscover(loved: Vec<Track>, recent: &HashSet<String>, day: u64) -> Vec<Track> {
    let mut seen = HashSet::new();
    let mut pool: Vec<(u64, Track)> = loved
        .into_iter()
        .filter(|t| !t.live && !recent.contains(&t.id) && seen.insert(t.id.clone()))
        .map(|t| (mix_bits(day, &t.id), t))
        .collect();
    pool.sort_by_key(|(order, _)| *order);
    pool.into_iter().map(|(_, t)| t).take(MAX_TRACKS).collect()
}

/// A stable shuffle order for a song on a given day.
fn mix_bits(day: u64, id: &str) -> u64 {
    let mut h = day ^ 0x9E37_79B9_7F4A_7C15;
    for byte in id.bytes() {
        h = (h ^ byte as u64).wrapping_mul(0x0100_0000_01B3);
    }
    h
}

fn first_artist(artists: &str) -> &str {
    artists.split(", ").next().unwrap_or_default().trim()
}

/// Runs the futures together and gives their results in order (tokio, without another crate).
async fn futures_join<F: std::future::Future<Output = T> + Send + 'static, T: Send + 'static>(futures: impl Iterator<Item = F>) -> Vec<T> {
    let handles: Vec<_> = futures.map(tokio::spawn).collect();
    let mut results = Vec::with_capacity(handles.len());
    for handle in handles {
        if let Ok(result) = handle.await {
            results.push(result);
        }
    }
    results
}

#[cfg(test)]
mod tests {
    use super::*;

    fn song(id: &str, artist: &str) -> Track {
        Track {
            id: id.into(),
            title: id.into(),
            artists: artist.into(),
            album: None,
            duration: None,
            thumbnail: None,
            cover: None,
            album_id: None,
            artist_id: None,
            music_type: None,
            live: false,
        }
    }

    #[test]
    fn ranks_shared_songs_first_and_skips_known_ones() {
        let radios = vec![
            (song("s1", "A"), vec![song("x", "B"), song("y", "C"), song("k", "D")]),
            (song("s2", "E"), vec![song("y", "C"), song("z", "F")]),
        ];
        let known = HashSet::from(["k".to_string()]);
        let ranked: Vec<String> = rank(&radios, &known).into_iter().map(|t| t.id).collect();
        assert_eq!(ranked[0], "y");
        assert!(!ranked.contains(&"k".to_string()));
    }

    #[test]
    fn two_songs_per_artist() {
        let radios = vec![(song("s", "A"), vec![song("1", "B"), song("2", "B, C"), song("3", "B")])];
        assert_eq!(rank(&radios, &HashSet::new()).len(), 2);
    }

    #[test]
    fn rediscover_leaves_recent_songs_out() {
        let loved = vec![song("a", "A"), song("b", "B"), song("a", "A")];
        let recent = HashSet::from(["b".to_string()]);
        let picked: Vec<String> = rediscover(loved, &recent, 1).into_iter().map(|t| t.id).collect();
        assert_eq!(picked, vec!["a".to_string()]);
    }
}
