//! A song's lyrics, as the Android app finds them: YouTube Music's own for this very song first (synced line by
//! line most of the time, given only to its Android client), else LRCLIB (https://lrclib.net, free, no key),
//! searched by artist and title, the result closest in length.

use serde_json::{Value, json};

use crate::innertube;
use crate::music::{Music, Track};

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LyricLine {
    /// When the line starts, in ms.
    pub ms: u64,
    pub text: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Lyrics {
    pub synced: Vec<LyricLine>,
    pub plain: Option<String>,
    pub instrumental: bool,
}

impl Lyrics {
    pub fn is_empty(&self) -> bool {
        self.synced.is_empty() && self.plain.as_deref().is_none_or(|p| p.trim().is_empty()) && !self.instrumental
    }

    /// The synced line playing at `ms` (none before the first one).
    pub fn line_at(&self, ms: u64) -> Option<usize> {
        self.synced.partition_point(|l| l.ms <= ms).checked_sub(1)
    }
}

const USER_AGENT: &str = "MikeTune (free YouTube Music client for Linux)";

impl Music {
    /// The lyrics of `track`; `None`: none found.
    pub async fn lyrics(&self, track: &Track) -> Option<Lyrics> {
        let youtube = self.youtube_lyrics(&track.id).await.ok().flatten();
        if youtube.as_ref().is_some_and(|l| !l.synced.is_empty()) {
            return youtube;
        }
        let artist = track.artists.split(", ").next().unwrap_or(&track.artists).to_string();
        let title = clean_title(&track.title);
        let duration = track.duration.unwrap_or(0) as f64;
        let mut found = self.lrclib(&[("track_name", title.as_str()), ("artist_name", artist.as_str())], duration).await;
        let bare = strip_feat(&title);
        if found.is_none() && bare != title {
            found = self.lrclib(&[("track_name", bare.as_str()), ("artist_name", artist.as_str())], duration).await;
        }
        if found.is_none() {
            found = self.lrclib(&[("q", format!("{artist} {title}").trim())], duration).await;
        }
        match found {
            // YouTube Music's plain text is better than a namesake's; not better than synced lines
            Some(lrclib) if lrclib.synced.is_empty() && youtube.is_some() => youtube,
            Some(lrclib) => Some(lrclib),
            None => youtube,
        }
    }

    async fn youtube_lyrics(&self, id: &str) -> Result<Option<Lyrics>, String> {
        let next = innertube::call(&self.http, "next", json!({ "videoId": id }), false).await?;
        let Some(browse_id) = innertube::find_string(&next, "browseId", &|s| s.starts_with("MPLYt")).map(str::to_string) else { return Ok(None) };
        if let Ok(android) = innertube::call(&self.http, "browse", json!({ "browseId": browse_id }), true).await {
            let synced = timed_lyrics(&android);
            if !synced.is_empty() {
                let plain = synced.iter().map(|l| l.text.as_str()).collect::<Vec<_>>().join("\n");
                return Ok(Some(Lyrics { synced, plain: Some(plain), instrumental: false }));
            }
        }
        let web = innertube::call(&self.http, "browse", json!({ "browseId": browse_id }), false).await?;
        let plain = innertube::find(&web, "musicDescriptionShelfRenderer").and_then(|shelf| innertube::text(&shelf["description"]));
        Ok(plain.map(|p| Lyrics { synced: Vec::new(), plain: Some(p.trim().to_string()), instrumental: false }))
    }

    async fn lrclib(&self, query: &[(&str, &str)], duration: f64) -> Option<Lyrics> {
        let response = self.http.get("https://lrclib.net/api/search").query(query).header("User-Agent", USER_AGENT).send().await.ok()?;
        let results: Vec<Value> = serde_json::from_slice(&response.bytes().await.ok()?).ok()?;
        best(&results, duration)
    }
}

/// The synced lines of the Android client's answer (`timedLyricsData`); "♪" (no voice) becomes an empty line.
fn timed_lyrics(root: &Value) -> Vec<LyricLine> {
    let Some(lines) = innertube::find(root, "timedLyricsData").and_then(Value::as_array) else { return Vec::new() };
    let mut out: Vec<LyricLine> = lines
        .iter()
        .filter_map(|o| {
            let ms = o["cueRange"]["startTimeMilliseconds"].as_str()?.parse().ok()?;
            let text = o["lyricLine"].as_str().unwrap_or_default().trim();
            Some(LyricLine { ms, text: if text == "♪" { String::new() } else { text.to_string() } })
        })
        .collect();
    out.sort_by_key(|l| l.ms);
    out
}

/// The result closest in length (within 8 s when it's known), synced first.
fn best(results: &[Value], duration: f64) -> Option<Lyrics> {
    let gap = |o: &Value| {
        let d = o["duration"].as_f64().unwrap_or(0.0);
        if duration <= 0.0 || d <= 0.0 { 0.0 } else { (d - duration).abs() }
    };
    let mut candidates: Vec<&Value> = results.iter().filter(|o| gap(o) <= 8.0).collect();
    candidates.sort_by(|a, b| gap(a).total_cmp(&gap(b)));
    let has = |o: &&&Value, key: &str| o[key].as_str().is_some_and(|s| !s.trim().is_empty());
    let pick = candidates
        .iter()
        .find(|o| has(o, "syncedLyrics"))
        .or_else(|| candidates.iter().find(|o| has(o, "plainLyrics")))
        .or_else(|| candidates.iter().find(|o| o["instrumental"].as_bool() == Some(true)))?;
    Some(Lyrics {
        synced: pick["syncedLyrics"].as_str().map(parse_lrc).unwrap_or_default(),
        plain: pick["plainLyrics"].as_str().filter(|s| !s.trim().is_empty()).map(str::to_string),
        instrumental: pick["instrumental"].as_bool() == Some(true),
    })
}

/// "[01:23.45] text" → lines sorted by time (a line can carry several times).
pub fn parse_lrc(text: &str) -> Vec<LyricLine> {
    let mut out = Vec::new();
    for line in text.lines() {
        let mut rest = line.trim_start();
        let mut times = Vec::new();
        while let Some(tag) = rest.strip_prefix('[') {
            let Some(end) = tag.find(']') else { break };
            let Some(ms) = lrc_time(&tag[..end]) else { break };
            times.push(ms);
            rest = &tag[end + 1..];
        }
        let words = rest.trim();
        out.extend(times.into_iter().map(|ms| LyricLine { ms, text: words.to_string() }));
    }
    out.sort_by_key(|l| l.ms);
    out
}

/// "01:23.45" → ms.
fn lrc_time(tag: &str) -> Option<u64> {
    let (minutes, rest) = tag.split_once(':')?;
    let (seconds, fraction) = rest.split_once(['.', ':']).unwrap_or((rest, ""));
    let minutes: u64 = minutes.parse().ok()?;
    let seconds: u64 = seconds.parse().ok()?;
    if !(1..=2).contains(&minutes.to_string().len()) || seconds.to_string().len() > 2 || fraction.len() > 3 || !fraction.chars().all(|c| c.is_ascii_digit()) {
        return None;
    }
    let fraction = match fraction.len() {
        0 => 0,
        1 => fraction.parse::<u64>().ok()? * 100,
        2 => fraction.parse::<u64>().ok()? * 10,
        _ => fraction.parse::<u64>().ok()?,
    };
    Some(minutes * 60_000 + seconds * 1000 + fraction)
}

const NOISE: [&str; 17] = [
    "official", "officiel", "video", "vidéo", "clip", "audio", "lyric", "lyrics", "paroles", "visualizer", "visualiser", "hd", "4k", "hq", "remaster",
    "remastered", "mv",
];

/// A title without "(Official Video)", "[HD]", "(Lyrics)"…
fn clean_title(title: &str) -> String {
    let mut out = String::new();
    let mut rest = title;
    while let Some(start) = rest.find(['(', '[']) {
        let close = if rest[start..].starts_with('(') { ')' } else { ']' };
        let Some(len) = rest[start..].find(close) else { break };
        let inside = rest[start + 1..start + len].to_lowercase();
        let noisy = inside.split(|c: char| !c.is_alphanumeric()).any(|w| NOISE.contains(&w));
        out.push_str(&rest[..start]);
        if !noisy {
            out.push_str(&rest[start..=start + len]);
        }
        rest = &rest[start + len + 1..];
    }
    out.push_str(rest);
    out.replace('|', " ").split_whitespace().collect::<Vec<_>>().join(" ")
}

/// Without "feat. …" / "(with …)" (LRCLIB doesn't always put the guests in the title).
fn strip_feat(title: &str) -> String {
    let lower = title.to_lowercase();
    let cut = [" (feat", " [feat", " feat.", " ft.", " (ft", " (with ", " (avec ", " featuring "].iter().filter_map(|m| lower.find(m)).min();
    match cut {
        Some(at) => title[..at].trim().to_string(),
        None => title.to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lrc() {
        let lines = parse_lrc("[00:12.34]Hello\n[01:02]World\n[00:05.5][00:20.123]Twice\nno time");
        assert_eq!(lines.iter().map(|l| l.ms).collect::<Vec<_>>(), [5500, 12340, 20123, 62000]);
        assert_eq!(lines[0].text, "Twice");
        let lyrics = Lyrics { synced: lines, ..Lyrics::default() };
        assert_eq!(lyrics.line_at(0), None);
        assert_eq!(lyrics.line_at(13000), Some(1));
        assert_eq!(lyrics.line_at(99999), Some(3));
    }

    #[test]
    fn titles() {
        assert_eq!(clean_title("Song (Official Video) [HD]"), "Song");
        assert_eq!(clean_title("Song (Live at Wembley)"), "Song (Live at Wembley)");
        assert_eq!(strip_feat("Song (feat. Someone)"), "Song");
        assert_eq!(strip_feat("Avec toi"), "Avec toi");
    }
}
