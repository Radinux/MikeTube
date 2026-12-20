//! YouTube Music through rustypipe: search, and the audio stream of a track.

use rustypipe::client::RustyPipe;
use rustypipe::model::{Thumbnail, TrackItem};

/// A song as the app shows it.
#[derive(Debug, Clone, PartialEq, Eq)]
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
            album: item.album.map(|a| a.name),
            duration: item.duration,
        }
    }
}

/// The cover in large: YouTube Music's image servers give any size asked in the address (`=w120-h120…`),
/// the search only lists small ones. 1200 px: sharp on the open player of a large screen.
pub fn large(url: &str) -> String {
    let google = url.contains("googleusercontent.com/") || url.contains("ggpht.com/");
    let Some(start) = url.rfind("=w").filter(|_| google) else { return url.to_string() };
    let rest = &url[start + 2..];
    let width = rest.chars().take_while(char::is_ascii_digit).count();
    let Some(after) = rest[width..].strip_prefix("-h") else { return url.to_string() };
    let height = after.chars().take_while(char::is_ascii_digit).count();
    if width == 0 || height == 0 {
        return url.to_string();
    }
    format!("{}=w1200-h1200{}", &url[..start], &after[height..])
}

/// The smallest thumbnail at least `min` pixels wide, else the largest one.
fn pick(thumbnails: &[Thumbnail], min: u32) -> Option<&Thumbnail> {
    thumbnails
        .iter()
        .filter(|t| t.width >= min)
        .min_by_key(|t| t.width)
        .or_else(|| thumbnails.iter().max_by_key(|t| t.width))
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
}

/// The yt-dlp to run: `$MIKETUNE_YTDLP`, else the app's own copy (`<data>/yt-dlp`, set up by
/// `linux/install.sh`), else (development builds) the one in `linux/target/tools/ytdlp`, else the PATH's.
fn ytdlp() -> std::ffi::OsString {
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
    rp: RustyPipe,
    http: reqwest::Client,
}

impl Music {
    pub fn new() -> Result<Self, String> {
        let dir = crate::data_dir();
        let _ = std::fs::create_dir_all(&dir);
        let rp = RustyPipe::builder().storage_dir(dir).build().map_err(|e| e.to_string())?;
        Ok(Music { rp, http: reqwest::Client::new() })
    }

    /// Songs matching `query`, best first.
    pub async fn search(&self, query: &str) -> Result<Vec<Track>, String> {
        let result = self.rp.query().music_search_tracks(query).await.map_err(|e| e.to_string())?;
        Ok(result.items.items.into_iter().map(Track::from).collect())
    }

    /// The best audio stream of a track (opus or m4a), ready for the player.
    ///
    /// Resolved by yt-dlp: YouTube's stream URLs now need its player script solved (signature, "n"
    /// parameter), which rustypipe's extractor can't do any more; yt-dlp is updated within days of
    /// each YouTube change. Search, artists, playlists… stay on rustypipe.
    pub async fn stream(&self, id: &str) -> Result<Stream, String> {
        let output = tokio::process::Command::new(ytdlp())
            .args(["--js-runtimes", "node", "--no-playlist", "--no-warnings", "-f", "bestaudio", "-j"])
            .arg(format!("https://music.youtube.com/watch?v={id}"))
            .output()
            .await
            .map_err(|e| format!("yt-dlp: {e}"))?;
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
        Ok(Stream { url, size, user_agent, available_at })
    }

    /// Downloads an image (covers).
    pub async fn image(&self, url: &str) -> Result<Vec<u8>, String> {
        let response = self.http.get(url).send().await.map_err(|e| e.to_string())?;
        let bytes = response.error_for_status().map_err(|e| e.to_string())?.bytes().await.map_err(|e| e.to_string())?;
        Ok(bytes.to_vec())
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn large_covers() {
        assert_eq!(
            super::large("https://lh3.googleusercontent.com/abc=w120-h120-l90-rj"),
            "https://lh3.googleusercontent.com/abc=w1200-h1200-l90-rj"
        );
        assert_eq!(super::large("https://i.ytimg.com/vi/x/hqdefault.jpg"), "https://i.ytimg.com/vi/x/hqdefault.jpg");
    }
}
