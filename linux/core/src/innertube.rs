//! Direct InnerTube calls (YouTube Music's own API) for what rustypipe doesn't do: synced lyrics, and the
//! account's changes (likes, playlists). Same clients and versions as the Android app.

use serde_json::{Value, json};

pub const BASE: &str = "https://music.youtube.com/youtubei/v1/";
pub const MUSIC_VERSION: &str = "1.20241127.01.00";
const ANDROID_VERSION: &str = "7.27.52";
const WEB_USER_AGENT: &str = "Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0";

/// The interface's language and country (`fr`, `FR`): the settings', else from `$LANG`.
pub fn locale() -> (String, String) {
    let lang = std::env::var("LC_ALL").ok().filter(|l| !l.is_empty()).or_else(|| std::env::var("LANG").ok()).unwrap_or_default();
    let code = lang.split('.').next().unwrap_or_default();
    let mut parts = code.split('_');
    let hl = parts.next().filter(|p| p.len() == 2).unwrap_or("en").to_string();
    let gl = parts.next().filter(|p| p.len() == 2).unwrap_or("US").to_string();
    (crate::settings::language().unwrap_or(hl), crate::settings::region().unwrap_or(gl))
}

/// The `context` of a request: the YouTube Music web client, or its Android app (`android`).
pub fn context(android: bool) -> Value {
    let (hl, gl) = locale();
    if android {
        json!({ "client": { "clientName": "ANDROID_MUSIC", "clientVersion": ANDROID_VERSION, "androidSdkVersion": 34, "hl": hl, "gl": gl } })
    } else {
        json!({ "client": { "clientName": "WEB_REMIX", "clientVersion": MUSIC_VERSION, "hl": hl, "gl": gl } })
    }
}

/// An anonymous call (`endpoint`: `next`, `browse`…).
pub async fn call(http: &reqwest::Client, endpoint: &str, mut body: Value, android: bool) -> Result<Value, String> {
    body["context"] = context(android);
    let request = http.post(format!("{BASE}{endpoint}?prettyPrint=false")).header("Content-Type", "application/json").body(body.to_string());
    let request = if android {
        request
            .header("User-Agent", format!("com.google.android.apps.youtube.music/{ANDROID_VERSION} (Linux; U; Android 14) gzip"))
            .header("X-YouTube-Client-Name", "21")
            .header("X-YouTube-Client-Version", ANDROID_VERSION)
    } else {
        request
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .header("User-Agent", WEB_USER_AGENT)
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", MUSIC_VERSION)
    };
    let response = request.send().await.map_err(|e| e.to_string())?;
    if !response.status().is_success() {
        return Err(format!("YouTube Music: {}", response.status()));
    }
    serde_json::from_slice(&response.bytes().await.map_err(|e| e.to_string())?).map_err(|e| e.to_string())
}

pub fn web_user_agent() -> &'static str {
    WEB_USER_AGENT
}

/// The first string `key` anywhere in `node` that `accept` takes.
pub fn find_string<'a>(node: &'a Value, key: &str, accept: &dyn Fn(&str) -> bool) -> Option<&'a str> {
    match node {
        Value::Object(map) => {
            if let Some(Value::String(s)) = map.get(key)
                && accept(s)
            {
                return Some(s);
            }
            map.values().find_map(|v| find_string(v, key, accept))
        }
        Value::Array(list) => list.iter().find_map(|v| find_string(v, key, accept)),
        _ => None,
    }
}

/// The first value of `key` anywhere in `node`.
pub fn find<'a>(node: &'a Value, key: &str) -> Option<&'a Value> {
    match node {
        Value::Object(map) => map.get(key).or_else(|| map.values().find_map(|v| find(v, key))),
        Value::Array(list) => list.iter().find_map(|v| find(v, key)),
        _ => None,
    }
}

/// Every value of `key` anywhere in `node`, in order (not looking inside a match).
pub fn find_all<'a>(node: &'a Value, key: &str, out: &mut Vec<&'a Value>) {
    match node {
        Value::Object(map) => {
            for (k, v) in map {
                if k == key {
                    out.push(v);
                } else {
                    find_all(v, key, out);
                }
            }
        }
        Value::Array(list) => list.iter().for_each(|v| find_all(v, key, out)),
        _ => {}
    }
}

/// The text of a `{runs: [{text}]}` or `{simpleText}`.
pub fn text(node: &Value) -> Option<String> {
    if let Some(s) = node["simpleText"].as_str() {
        return Some(s.to_string());
    }
    let runs = node["runs"].as_array()?;
    let s: String = runs.iter().filter_map(|r| r["text"].as_str()).collect();
    (!s.is_empty()).then_some(s)
}
