//! YouTube Music through rustypipe: search, and the audio stream of a track.

use rustypipe::client::RustyPipe;
use rustypipe::model::{Thumbnail, TrackItem};

use crate::library::{Album, Artist};

/// A song as the app shows it.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Track {
    pub id: String,
    pub title: String,
    pub artists: String,
    pub album: Option<String>,
    /// In seconds.
    pub duration: Option<u32>,
    /// A small cover for lists.
    pub thumbnail: Option<String>,
    /// The largest cover, for the player and the blurred background.
    pub cover: Option<String>,
    /// YouTube Music's ids, kept with the song in favorites and playlists (as the Android app does).
    pub album_id: Option<String>,
    pub artist_id: Option<String>,
    /// `MUSIC_VIDEO_TYPE_ATV` for an official audio track.
    pub music_type: Option<String>,
    /// A live stream (a radio): played through its HLS playlist.
    pub live: bool,
}

impl From<TrackItem> for Track {
    fn from(item: TrackItem) -> Self {
        let artists = item.artists.iter().map(|a| a.name.as_str()).collect::<Vec<_>>().join(", ");
        Track {
            thumbnail: pick(&item.cover, 120).map(|t| t.url.clone()),
            cover: item.cover.iter().max_by_key(|t| t.width).map(|t| large(&t.url)),
            id: item.id,
            title: item.name,
            artists,
            album_id: item.album.as_ref().map(|a| a.id.clone()),
            album: item.album.map(|a| a.name),
            artist_id: item.artist_id.or_else(|| item.artists.iter().find_map(|a| a.id.clone())),
            music_type: matches!(item.track_type, rustypipe::model::TrackType::Track).then(|| "MUSIC_VIDEO_TYPE_ATV".to_string()),
            live: false,
            duration: item.duration,
        }
    }
}

/// The cover in large: YouTube Music's image servers give any size asked in the address (`=w120-h120…`),
/// the search only lists small ones. 1200 px: sharp on the open player of a large screen.
pub fn large(url: &str) -> String {
    sized(url, 1200)
}

/// The cover at `px` pixels (YouTube Music's image servers; other addresses stay as they are).
pub fn sized(url: &str, px: u32) -> String {
    let google = url.contains("googleusercontent.com/") || url.contains("ggpht.com/");
    let Some(start) = url.rfind("=w").filter(|_| google) else { return url.to_string() };
    let rest = &url[start + 2..];
    let width = rest.chars().take_while(char::is_ascii_digit).count();
    let Some(after) = rest[width..].strip_prefix("-h") else { return url.to_string() };
    let height = after.chars().take_while(char::is_ascii_digit).count();
    if width == 0 || height == 0 {
        return url.to_string();
    }
    format!("{}=w{px}-h{px}{}", &url[..start], &after[height..])
}

/// The smallest thumbnail at least `min` pixels wide, else the largest one.
fn pick(thumbnails: &[Thumbnail], min: u32) -> Option<&Thumbnail> {
    thumbnails
        .iter()
        .filter(|t| t.width >= min)
        .min_by_key(|t| t.width)
        .or_else(|| thumbnails.iter().max_by_key(|t| t.width))
}

/// A list of songs with its header: an album, an artist's best songs.
#[derive(Debug, Clone)]
pub struct Collection {
    pub title: String,
    pub subtitle: String,
    pub cover: Option<String>,
    pub tracks: Vec<Track>,
    /// An album's playlist (`OLAK5uy_…`) and first artist, to save it in the library.
    pub playlist_id: Option<String>,
    pub artist_id: Option<String>,
    /// An artist's albums.
    pub albums: Vec<Album>,
}

fn album_of(item: rustypipe::model::AlbumItem) -> Album {
    Album {
        artist: item.artists.iter().map(|a| a.name.as_str()).collect::<Vec<_>>().join(", "),
        thumbnail: item.cover.iter().max_by_key(|t| t.width).map(|t| t.url.clone()),
        url: format!("https://music.youtube.com/browse/{}", item.id),
        artist_id: item.artist_id.or_else(|| item.artists.iter().find_map(|a| a.id.clone())),
        title: item.name,
        id: Some(item.id),
    }
}

/// An audio stream: its URL and its size in bytes (the server only answers bounded byte ranges).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Stream {
    pub url: String,
    pub size: u64,
    /// The User-Agent to send when reading it.
    pub user_agent: String,
    /// Unix time from which the server serves it (a few seconds after it was given out; 403 before).
    pub available_at: Option<u64>,
    /// A live stream: `url` is its HLS playlist, played as it is (no size, no seeking).
    pub live: bool,
    /// What the sound is, for the player's line "Opus · 135 kb/s · 48 kHz".
    pub sound: Sound,
    /// What to ask again when the server stops serving `url` (`None`: a file, a live stream, or yt-dlp's answer).
    pub source: Option<Source>,
}

/// One sound format of one song.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Source {
    pub id: String,
    pub itag: u64,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Sound {
    pub codec: Option<String>,
    pub kbps: Option<u32>,
    pub sample_rate: Option<u32>,
}

impl Sound {
    /// From yt-dlp's description of the format.
    fn of(info: &serde_json::Value) -> Sound {
        let codec = info["acodec"].as_str().filter(|c| *c != "none").map(|c| {
            match c {
                "opus" => "Opus",
                "mp4a.40.2" => "AAC",
                "mp4a.40.5" | "mp4a.40.29" => "HE-AAC",
                "vorbis" => "Vorbis",
                other => other,
            }
            .to_string()
        });
        Sound { codec, kbps: info["abr"].as_f64().filter(|k| *k > 0.0).map(|k| k.round() as u32), sample_rate: info["asr"].as_u64().map(|r| r as u32) }
    }

    /// "Opus · 135 kb/s · 48 kHz" (what's known of it).
    pub fn line(&self) -> String {
        let khz = self.sample_rate.map(|r| if r % 1000 == 0 { format!("{} kHz", r / 1000) } else { format!("{:.1} kHz", r as f64 / 1000.0) });
        [self.codec.clone(), self.kbps.map(|k| format!("{k} kb/s")), khz].into_iter().flatten().collect::<Vec<_>>().join(" · ")
    }
}

/// The moods of the Home, each with its live radios' search (the Android app's `Music.AMBIANCES`).
pub const MOODS: [(&str, &str); 12] = [
    ("lofi", "lofi hip hop radio live"),
    ("chill", "chill music radio live"),
    ("jazz", "jazz radio live"),
    ("classique", "classical music radio live"),
    ("piano", "relaxing piano radio live"),
    ("ambient", "ambient music radio live"),
    ("synthwave", "synthwave radio live"),
    ("electro", "electronic music radio live"),
    ("rap_fr", "rap français radio live"),
    ("rock", "rock music radio live"),
    ("jeux", "video game music radio live"),
    ("kpop", "kpop radio live"),
];

impl From<rustypipe::model::VideoItem> for Track {
    fn from(item: rustypipe::model::VideoItem) -> Self {
        Track {
            thumbnail: item.thumbnail.iter().max_by_key(|t| t.width).map(|t| t.url.clone()),
            cover: item.thumbnail.iter().max_by_key(|t| t.width).map(|t| t.url.clone()),
            id: item.id,
            title: item.name,
            artists: item.channel.map(|c| c.name).unwrap_or_default(),
            live: item.is_live,
            duration: item.duration,
            ..Track::default()
        }
    }
}

/// Whether YouTube refused a stream to check that we're not a bot: too many songs asked from this network in a
/// short time (it lifts after a while, up to about an hour).
pub fn blocked(error: &str) -> bool {
    error.contains("not a bot") || error.contains("Sign in to confirm")
}

/// The yt-dlp to run: `$MIKETUNE_YTDLP`, else the app's own copy (`<data>/yt-dlp`, set up by
/// `linux/install.sh`), else (development builds) the one in `linux/target/tools/ytdlp`, else the PATH's.
pub(crate) fn ytdlp() -> std::ffi::OsString {
    if let Some(path) = std::env::var_os("MIKETUNE_YTDLP") {
        return path;
    }
    let own = crate::data_dir().join("yt-dlp/bin/yt-dlp");
    if own.exists() {
        return own.into_os_string();
    }
    if cfg!(debug_assertions) {
        let dev = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../target/tools/ytdlp/bin/yt-dlp");
        if dev.exists() {
            return dev.into_os_string();
        }
    }
    "yt-dlp".into()
}

/// The YouTube Music client. Cheap to clone (shared inside).
#[derive(Clone)]
pub struct Music {
    pub(crate) rp: RustyPipe,
    pub(crate) http: reqwest::Client,
    /// The YouTube account's cookies (empty: not signed in), for the signed calls ([`crate::account`]).
    pub(crate) jar: std::sync::Arc<std::sync::RwLock<std::collections::BTreeMap<String, String>>>,
    /// A second client for the account's lists, with its cookies and without storage: they're never written to
    /// disk (the first one keeps its cache in a file).
    pub(crate) signed_rp: std::sync::Arc<std::sync::RwLock<Option<RustyPipe>>>,
    /// Which of the browser's Google accounts the signed calls use (`X-Goog-AuthUser`, `X-Goog-PageId`).
    pub(crate) who: std::sync::Arc<std::sync::RwLock<crate::account::Who>>,
    /// Where the signed calls go instead of YouTube (the tests' simulated account).
    pub(crate) server: Option<std::sync::Arc<str>>,
}

impl Music {
    pub fn new() -> Result<Self, String> {
        let dir = crate::data_dir();
        let _ = std::fs::create_dir_all(&dir);
        let rp = RustyPipe::builder().storage_dir(dir).build().map_err(|e| e.to_string())?;
        Ok(Music { rp, http: reqwest::Client::new(), jar: Default::default(), signed_rp: Default::default(), who: Default::default(), server: None })
    }

    /// A query in the language and region of the settings (else the system's).
    pub(crate) fn query(&self) -> rustypipe::client::RustyPipeQuery {
        let (hl, gl) = crate::innertube::locale();
        let mut query = self.rp.query();
        if let Ok(lang) = hl.parse::<rustypipe::param::Language>() {
            query = query.lang(lang);
        }
        if let Ok(country) = gl.parse::<rustypipe::param::Country>() {
            query = query.country(country);
        }
        query
    }

    /// Songs matching `query`, best first.
    pub async fn search(&self, query: &str) -> Result<Vec<Track>, String> {
        let result = self.query().music_search_tracks(query).await.map_err(|e| e.to_string())?;
        Ok(result.items.items.into_iter().map(Track::from).collect())
    }

    /// Albums matching `query`, best first.
    pub async fn search_albums(&self, query: &str) -> Result<Vec<Album>, String> {
        let result = self.query().music_search_albums(query).await.map_err(|e| e.to_string())?;
        Ok(result.items.items.into_iter().map(album_of).collect())
    }

    /// Artists matching `query`, best first.
    pub async fn search_artists(&self, query: &str) -> Result<Vec<Artist>, String> {
        let result = self.query().music_search_artists(query).await.map_err(|e| e.to_string())?;
        Ok(result
            .items
            .items
            .into_iter()
            .map(|a| Artist { avatar: a.avatar.iter().max_by_key(|t| t.width).map(|t| sized(&t.url, 288)), name: a.name, id: Some(a.id) })
            .collect())
    }

    /// The best audio stream of a track (opus or m4a), ready for the player.
    ///
    /// Asked straight from YouTube ([`crate::direct`], about 0.3 s). When that fails, resolved by yt-dlp, which is
    /// updated within days of each YouTube change. Search, artists, playlists… stay on rustypipe.
    ///
    /// yt-dlp: first without YouTube's player script (`player_skip=js`, no HLS manifest): about 2 s instead of 3.5, and the
    /// stream is served at once instead of a few seconds later. Else (YouTube changed something) the full way.
    pub async fn stream(&self, id: &str) -> Result<Stream, String> {
        self.stream_at(id, crate::settings::quality()).await
    }

    /// The stream of a track at `quality` (the settings' one for listening or for downloads).
    pub async fn stream_at(&self, id: &str, quality: crate::settings::Quality) -> Result<Stream, String> {
        let song = id.to_string();
        if let Ok(Ok(stream)) = tokio::task::spawn_blocking(move || crate::direct::stream(&song, quality)).await {
            return Ok(stream);
        }
        let run = |quick: bool| {
            let mut command = tokio::process::Command::new(ytdlp());
            command.args(["--js-runtimes", "node", "--no-playlist", "--no-warnings", "-f", quality.format(), "-j"]);
            if quick {
                command.args(["--extractor-args", "youtube:skip=hls;player_skip=js"]);
            }
            command.arg(format!("https://music.youtube.com/watch?v={id}")).output()
        };
        let mut output = run(true).await.map_err(|e| format!("yt-dlp: {e}"))?;
        // YouTube checking for a bot (too many songs from this network lately): the full way would only ask again
        if !output.status.success() && !blocked(&String::from_utf8_lossy(&output.stderr)) {
            output = run(false).await.map_err(|e| format!("yt-dlp: {e}"))?;
        }
        if !output.status.success() {
            let error = String::from_utf8_lossy(&output.stderr);
            return Err(error.lines().last().unwrap_or("yt-dlp failed").to_string());
        }
        let info: serde_json::Value = serde_json::from_slice(&output.stdout).map_err(|e| e.to_string())?;
        let url = info["url"].as_str().ok_or("yt-dlp: no url")?.to_string();
        // The exact size: yt-dlp's, else the "clen" the URL carries
        let size = info["filesize"]
            .as_u64()
            .or_else(|| url.split(['?', '&']).find_map(|p| p.strip_prefix("clen=")).and_then(|v| v.parse().ok()))
            .ok_or("unknown stream size")?;
        let user_agent = info["http_headers"]["User-Agent"].as_str().unwrap_or("Mozilla/5.0").to_string();
        let available_at = info["available_at"].as_u64();
        Ok(Stream { url, size, user_agent, available_at, live: false, sound: Sound::of(&info), source: None })
    }

    /// A live stream's HLS playlist: the 360p format, which carries the 128 kb/s AAC sound (the lower ones carry
    /// 48 kb/s HE-AAC), else the nearest.
    pub async fn live_stream(&self, id: &str) -> Result<Stream, String> {
        let output = tokio::process::Command::new(ytdlp())
            .args(["--js-runtimes", "node", "--no-warnings", "-f", "93/94/92/91/95/96/b", "-j"])
            .arg(format!("https://www.youtube.com/watch?v={id}"))
            .output()
            .await
            .map_err(|e| format!("yt-dlp: {e}"))?;
        if !output.status.success() {
            let error = String::from_utf8_lossy(&output.stderr);
            return Err(error.lines().last().unwrap_or("yt-dlp failed").to_string());
        }
        let info: serde_json::Value = serde_json::from_slice(&output.stdout).map_err(|e| e.to_string())?;
        let url = info["url"].as_str().ok_or("yt-dlp: no url")?.to_string();
        let user_agent = info["http_headers"]["User-Agent"].as_str().unwrap_or("Mozilla/5.0").to_string();
        Ok(Stream { url, size: 0, user_agent, available_at: None, live: true, sound: Sound::of(&info), source: None })
    }

    /// The live radios of a mood ([`MOODS`]): the ones really live first, else whatever the search gives.
    pub async fn lives(&self, query: &str) -> Result<Vec<Track>, String> {
        let found = self.query().search::<rustypipe::model::VideoItem, _>(query).await.map_err(|e| e.to_string())?;
        let all: Vec<Track> = found.items.items.into_iter().filter(|v| !v.is_short && !v.is_upcoming).map(Track::from).collect();
        let live: Vec<Track> = all.iter().filter(|t| t.live).cloned().collect();
        Ok(if live.is_empty() { all } else { live })
    }

    /// A song's radio (YouTube Music's endless mix that starts from it), the song itself first.
    pub async fn radio(&self, id: &str) -> Result<Vec<Track>, String> {
        let radio = self.query().music_radio_track(id).await.map_err(|e| e.to_string())?;
        Ok(radio.items.into_iter().map(Track::from).collect())
    }

    /// An album: its name, artist, cover and songs (they get the album's cover, the list gives none).
    pub async fn album(&self, id: &str) -> Result<Collection, String> {
        let album = self.query().music_album(id).await.map_err(|e| e.to_string())?;
        let cover = album.cover.iter().max_by_key(|t| t.width).map(|t| t.url.clone());
        let tracks = album
            .tracks
            .into_iter()
            .map(|item| {
                let mut track = Track::from(item);
                if track.thumbnail.is_none() {
                    track.thumbnail = cover.as_deref().map(|c| sized(c, 240));
                    track.cover = cover.as_deref().map(large);
                }
                track.album.get_or_insert_with(|| album.name.clone());
                track.album_id.get_or_insert_with(|| album.id.clone());
                track
            })
            .collect();
        let artists = album.artists.iter().map(|a| a.name.as_str()).collect::<Vec<_>>().join(", ");
        let artist_id = album.artist_id.clone().or_else(|| album.artists.iter().find_map(|a| a.id.clone()));
        Ok(Collection { title: album.name, subtitle: artists, cover: cover.as_deref().map(large), tracks, playlist_id: album.playlist_id, artist_id, albums: Vec::new() })
    }

    /// An artist: their name, picture and best songs.
    pub async fn artist(&self, id: &str) -> Result<Collection, String> {
        let artist = self.query().music_artist(id, false).await.map_err(|e| e.to_string())?;
        let cover = artist.header_image.iter().max_by_key(|t| t.width).map(|t| t.url.clone());
        let tracks = artist.tracks.into_iter().map(Track::from).collect();
        let albums = artist.albums.into_iter().map(album_of).collect();
        Ok(Collection { title: artist.name, subtitle: String::new(), cover, tracks, playlist_id: None, artist_id: None, albums })
    }

    /// Search suggestions while typing: the completed searches YouTube Music proposes.
    pub async fn suggestions(&self, query: &str) -> Result<Vec<String>, String> {
        let suggestion = self.query().music_search_suggestion(query).await.map_err(|e| e.to_string())?;
        Ok(suggestion.terms)
    }

    /// A recognized song on YouTube Music ("Artist - Title"), only if the result really is it: its title
    /// holds the title's words and its artists the artist's; the official audio track first.
    pub async fn find_song(&self, title: &str, artist: &str) -> Result<Option<Track>, String> {
        let results = self.search(&format!("{artist} - {title}")).await?;
        let title_words = words(&clean_title(title));
        let artist_words = words(artist.split([',', '&']).next().unwrap_or(artist));
        let holds = |text: &str, wanted: &[String]| {
            let have = words(text);
            !wanted.is_empty() && wanted.iter().filter(|w| have.contains(w)).count() * 5 >= wanted.len() * 4
        };
        let mut good: Vec<Track> = results.into_iter().take(10).filter(|t| holds(&t.title, &title_words) && holds(&t.artists, &artist_words)).collect();
        good.sort_by_key(|t| t.music_type.is_none());
        Ok(good.into_iter().next())
    }

    /// Downloads an image (covers).
    pub async fn image(&self, url: &str) -> Result<Vec<u8>, String> {
        let response = self.http.get(url).send().await.map_err(|e| e.to_string())?;
        let bytes = response.error_for_status().map_err(|e| e.to_string())?.bytes().await.map_err(|e| e.to_string())?;
        Ok(bytes.to_vec())
    }
}

/// A title without what's between brackets ("(feat. …)", "[Remastered]") nor after " - ".
fn clean_title(title: &str) -> String {
    let mut out = String::new();
    let mut depth = 0;
    for c in title.chars() {
        match c {
            '(' | '[' => depth += 1,
            ')' | ']' => depth = (depth - 1).max(0),
            _ if depth == 0 => out.push(c),
            _ => {}
        }
    }
    let out = out.split(" - ").next().unwrap_or_default().trim().to_string();
    if out.is_empty() { title.to_string() } else { out }
}

/// The lowercase words of a text (letters and digits, any script).
fn words(text: &str) -> Vec<String> {
    text.to_lowercase().split(|c: char| !c.is_alphanumeric()).filter(|w| !w.is_empty()).map(str::to_string).collect()
}

#[cfg(test)]
mod tests {
    #[test]
    fn clean_titles() {
        assert_eq!(super::clean_title("Blinding Lights (feat. X) [Remastered]"), "Blinding Lights");
        assert_eq!(super::clean_title("Song - Radio Edit"), "Song");
        assert_eq!(super::words("Beyoncé, JAY-Z"), ["beyoncé", "jay", "z"]);
    }

    #[test]
    fn large_covers() {
        assert_eq!(
            super::large("https://lh3.googleusercontent.com/abc=w120-h120-l90-rj"),
            "https://lh3.googleusercontent.com/abc=w1200-h1200-l90-rj"
        );
        assert_eq!(super::large("https://i.ytimg.com/vi/x/hqdefault.jpg"), "https://i.ytimg.com/vi/x/hqdefault.jpg");
    }
}
