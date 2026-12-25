//! The stream of a song asked straight from YouTube, as the Android app does: about 0.3 s, where running yt-dlp takes
//! 3 (Python starting, then pages we don't need). The client is one whose addresses come ready to use (yt-dlp's own
//! choice without YouTube's player script). yt-dlp stays the way out when YouTube changes something ([`crate::music`]).
//!
//! What decides whether the server really serves the song is the visitor id sent with the request. One taken from
//! YouTube's home page gets all of it; others get the first megabyte then 403, or "Sign in to confirm you're not a
//! bot". So a good one is kept (`visitor` in the data folder), and every address is checked past its first megabyte.
//!
//! Blocking: called from GStreamer's threads, and through `spawn_blocking` elsewhere.

use crate::music::{Sound, Source, Stream};
use crate::settings::Quality;
use serde_json::{Value, json};
use std::sync::{LazyLock, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const CLIENT_NAME: &str = "VISIONOS";
const CLIENT_ID: &str = "101";
const CLIENT_VERSION: &str = "1.02";
const USER_AGENT: &str = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15";

/// A visitor id is renewed after this long.
const VISITOR_SECS: u64 = 12 * 3600;

static HTTP: LazyLock<ureq::Agent> =
    LazyLock::new(|| ureq::Agent::config_builder().timeout_global(Some(Duration::from_secs(12))).http_status_as_error(true).build().into());

/// The visitor id in use, and when it was taken (Unix time).
static VISITOR: Mutex<Option<(String, u64)>> = Mutex::new(None);

fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0)
}

/// The visitor id: the kept one, else a new one from YouTube's home page. `not`: one that just proved bad.
fn visitor(not: Option<&str>) -> Result<String, String> {
    // (held while asking: two songs resolved at once share the new one)
    let mut kept = VISITOR.lock().unwrap_or_else(|e| e.into_inner());
    let path = crate::data_dir().join("visitor");
    if kept.is_none() {
        *kept = std::fs::read_to_string(&path).ok().and_then(|s| {
            let (at, id) = s.trim().split_once(' ')?;
            Some((id.to_string(), at.parse().ok()?))
        });
    }
    if let Some((id, at)) = &*kept
        && Some(id.as_str()) != not
        && now().saturating_sub(*at) < VISITOR_SECS
    {
        return Ok(id.clone());
    }
    let page = HTTP
        .get("https://www.youtube.com/")
        .header("User-Agent", crate::innertube::web_user_agent())
        .header("Accept-Language", "en")
        .call()
        .and_then(|mut r| r.body_mut().with_config().limit(8 << 20).read_to_string())
        .map_err(|e| e.to_string())?;
    let id = visitor_in(&page).ok_or("no visitor id on YouTube's page")?;
    let _ = std::fs::write(&path, format!("{} {id}", now()));
    *kept = Some((id.clone(), now()));
    Ok(id)
}

/// The `VISITOR_DATA` of a page's configuration.
fn visitor_in(page: &str) -> Option<String> {
    let rest = page.split("\"VISITOR_DATA\":").nth(1)?;
    // (a JSON string: `\u003d` for "=")
    let end = rest.get(1..)?.find('"')? + 2;
    serde_json::from_str::<String>(rest.get(..end)?).ok().filter(|v| !v.is_empty())
}

/// Gets the visitor id ready before the first song.
pub fn warm_up() {
    let _ = visitor(None);
}

/// The stream of the song `id` at `quality`, checked: a second try with a new visitor id when the first is refused.
pub fn stream(id: &str, quality: Quality) -> Result<Stream, String> {
    let first = visitor(None)?;
    match ask(id, &first, |formats| pick(formats, quality)).and_then(checked) {
        Ok(stream) => Ok(stream),
        Err(_) => ask(id, &visitor(Some(&first))?, |formats| pick(formats, quality)).and_then(checked),
    }
}

/// A new address for the same sound (the same format of the same song), when the server stops serving the old one.
pub fn again(source: &Source, size: u64) -> Result<Stream, String> {
    let same = |formats: &[Value]| formats.iter().find(|f| f["itag"].as_u64() == Some(source.itag) && length(f) == Some(size)).cloned();
    let used = visitor(None)?;
    match ask(&source.id, &used, same).and_then(checked) {
        Ok(stream) => Ok(stream),
        Err(_) => ask(&source.id, &visitor(Some(&used))?, same).and_then(checked),
    }
}

fn ask(id: &str, visitor: &str, choose: impl Fn(&[Value]) -> Option<Value>) -> Result<Stream, String> {
    let (hl, gl) = crate::innertube::locale();
    let body = json!({
        "context": { "client": {
            "clientName": CLIENT_NAME, "clientVersion": CLIENT_VERSION, "deviceMake": "Apple", "deviceModel": "RealityDevice17,1",
            "userAgent": USER_AGENT, "osName": "visionOS", "osVersion": "26.5.23O471", "hl": hl, "gl": gl, "visitorData": visitor,
        } },
        "videoId": id, "contentCheckOk": true, "racyCheckOk": true,
    });
    let answer = HTTP
        .post("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
        .header("Content-Type", "application/json")
        .header("User-Agent", USER_AGENT)
        .header("Origin", "https://www.youtube.com")
        .header("X-YouTube-Client-Name", CLIENT_ID)
        .header("X-YouTube-Client-Version", CLIENT_VERSION)
        .header("X-Goog-Visitor-Id", visitor)
        .send(body.to_string())
        .and_then(|mut r| r.body_mut().with_config().limit(8 << 20).read_to_string())
        .map_err(|e| e.to_string())?;
    let answer: Value = serde_json::from_str(&answer).map_err(|e| e.to_string())?;
    let status = &answer["playabilityStatus"];
    if status["status"] != "OK" {
        return Err(status["reason"].as_str().unwrap_or("not playable").to_string());
    }
    let formats = answer["streamingData"]["adaptiveFormats"].as_array().ok_or("no formats")?;
    let format = choose(formats).ok_or("no sound format")?;
    Ok(Stream {
        url: format["url"].as_str().ok_or("no address")?.to_string(),
        size: length(&format).ok_or("unknown stream size")?,
        user_agent: USER_AGENT.to_string(),
        available_at: None,
        live: false,
        sound: sound(&format),
        source: format["itag"].as_u64().map(|itag| Source { id: id.to_string(), itag }),
    })
}

fn length(format: &Value) -> Option<u64> {
    format["contentLength"].as_str().and_then(|s| s.parse().ok())
}

fn bitrate(format: &Value) -> u64 {
    format["averageBitrate"].as_u64().or_else(|| format["bitrate"].as_u64()).unwrap_or(0)
}

/// The sound format for `quality` (the settings' three, as for yt-dlp), among those with an address: the original
/// language, not a dub, and not the volume-levelled copy.
fn pick(formats: &[Value], quality: Quality) -> Option<Value> {
    let mut sounds: Vec<&Value> =
        formats.iter().filter(|f| f["mimeType"].as_str().is_some_and(|m| m.starts_with("audio/")) && f["url"].is_string() && length(f).is_some()).collect();
    for unwanted in [|f: &Value| f["audioTrack"]["audioIsDefault"] == false, |f: &Value| f["isDrc"] == true] {
        if sounds.iter().any(|f| !unwanted(f)) {
            sounds.retain(|f| !unwanted(f));
        }
    }
    sounds.sort_by_key(|f| bitrate(f));
    let best = sounds.last().copied();
    match quality {
        Quality::High => best,
        Quality::Normal => sounds.iter().rev().find(|f| bitrate(f) <= 96_000).copied().or(best),
        Quality::Low => sounds.iter().find(|f| f["itag"] == 249).or(sounds.first()).copied(),
    }
    .cloned()
}

fn sound(format: &Value) -> Sound {
    let mime = format["mimeType"].as_str().unwrap_or_default();
    let codec = if mime.contains("opus") {
        Some("Opus")
    } else if mime.contains("mp4a.40.2") {
        Some("AAC")
    } else if mime.contains("mp4a.40.5") || mime.contains("mp4a.40.29") {
        Some("HE-AAC")
    } else {
        None
    };
    Sound {
        codec: codec.map(str::to_string),
        kbps: Some(bitrate(format)).filter(|b| *b > 0).map(|b| (b as f64 / 1000.0).round() as u32),
        sample_rate: format["audioSampleRate"].as_str().and_then(|s| s.parse().ok()),
    }
}

/// `stream`, once the server has served a byte of its end (a refused address still gives its first megabyte).
fn checked(stream: Stream) -> Result<Stream, String> {
    let last = stream.size.saturating_sub(1);
    crate::player::agent_for(&stream.url)
        .get(&format!("{}&range={last}-{last}", stream.url))
        .header("User-Agent", &stream.user_agent)
        .call()
        .map_err(|e| e.to_string())?;
    Ok(stream)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn format(itag: u64, kbps: u64) -> Value {
        json!({ "itag": itag, "mimeType": "audio/webm; codecs=\"opus\"", "url": "u", "contentLength": "10", "averageBitrate": kbps * 1000, "audioSampleRate": "48000" })
    }

    #[test]
    fn the_visitor_id_is_read_from_the_page() {
        assert_eq!(visitor_in(r#"a,"VISITOR_DATA":"Cgt\u003d%3D","x":1"#).as_deref(), Some("Cgt=%3D"));
        assert_eq!(visitor_in("nothing"), None);
        assert_eq!(visitor_in(r#""VISITOR_DATA":"#), None);
    }

    #[test]
    fn the_format_follows_the_quality() {
        let video = json!({ "itag": 137, "mimeType": "video/mp4", "url": "u", "contentLength": "99", "bitrate": 4_000_000 });
        let formats = [video, format(249, 50), format(250, 70), format(251, 135)];
        let itag = |q| pick(&formats, q).unwrap()["itag"].as_u64().unwrap();
        assert_eq!((itag(Quality::High), itag(Quality::Normal), itag(Quality::Low)), (251, 250, 249));
        assert_eq!(sound(&format(251, 135)).line(), "Opus · 135 kb/s · 48 kHz");
    }

    #[test]
    fn neither_a_dub_nor_the_levelled_copy() {
        let mut dub = format(251, 160);
        dub["audioTrack"] = json!({ "audioIsDefault": false });
        let mut drc = format(251, 150);
        drc["isDrc"] = json!(true);
        let picked = pick(&[dub.clone(), drc, format(250, 70)], Quality::High).unwrap();
        assert_eq!(picked["itag"], 250);
        assert!(pick(&[dub], Quality::High).is_some()); // (nothing else: better than silence)
    }

    /// Real: resolves songs and reads them to the end. `cargo test -p miketune-core direct::tests::real -- --ignored --nocapture`
    #[test]
    #[ignore]
    fn real() {
        for id in std::env::var("SONGS").unwrap_or("MURua52_YPg 9xBeLSXOvSY glqnc_Xbg28 G2cq5XcAihk MURua52_YPg".into()).split(' ') {
            let start = std::time::Instant::now();
            match stream(id, Quality::High) {
                Ok(s) => {
                    let took = start.elapsed();
                    let mut reader = crate::player::RangeReader::new(s.clone());
                    let mut read = 0;
                    let mut first = None;
                    while let Some(piece) = reader.next(65536).unwrap() {
                        read += piece.len() as u64;
                        first.get_or_insert_with(|| start.elapsed());
                    }
                    eprintln!("{id}: address {took:?}, first sound data {:?}, {} read {read}/{}", first.unwrap(), s.sound.line(), s.size);
                    assert_eq!(read, s.size);
                }
                Err(e) => panic!("{id}: {e}"),
            }
        }
    }

    /// Real: an address the server refuses in the middle of a song is replaced, and the bytes go on.
    #[test]
    #[ignore]
    fn real_refused_in_the_middle() {
        let good = stream("MURua52_YPg", Quality::High).unwrap();
        let mut whole = crate::player::RangeReader::new(good.clone());
        let mut bad = good.clone();
        bad.url = bad.url.replace("expire=", "expire=1"); // (its signature no longer matches: 403)
        let mut mended = crate::player::RangeReader::new(bad);
        whole.offset = 1_000_000;
        mended.offset = 1_000_000;
        let start = std::time::Instant::now();
        assert_eq!(mended.next(700_000).unwrap(), whole.next(700_000).unwrap());
        eprintln!("mended in {:?}", start.elapsed());
    }
}
