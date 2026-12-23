//! The YouTube account (the Android app's `YouTubeAccount` + `AccountSync`), optional. Signing in reads the
//! YouTube cookies of the web browser where the user is signed in (through yt-dlp, which decrypts them), again at
//! each launch: MikeTune keeps no password nor cookie of its own, only which browser profile it was and the
//! account's name and picture. The account's calls are signed like the YouTube site's (`SAPISIDHASH`); playback
//! stays anonymous. With several Google accounts signed in the browser (or channels of a brand account), the one
//! picked is asked for by `X-Goog-AuthUser` / `X-Goog-PageId`, as the site does after "Switch account".
//!
//! The sync goes both ways, as on Android: favorites ↔ the account's liked songs (LM), playlists ↔ its own
//! playlists, saved albums ↔ its library's albums. Each list is compared in three: here, on the account, and what
//! both had at the last sync (the "base"). Missing on one side and not in the base: added there, it goes to the
//! other side; missing on one side and in the base: removed there, it's removed from the other. The first time (no
//! base), both are merged, nothing removed. Safety: more than half of a list to remove at once (a page badly read,
//! a list emptied by mistake), nothing is removed.

use std::collections::{BTreeMap, HashMap, HashSet};
use std::path::PathBuf;
use std::time::Duration;

use serde_json::{Map, Value, json};

use crate::innertube;
use crate::library::{Album, Playlist, new_id};
use crate::music::{Music, Track, large, sized};
use crate::order;

const MUSIC_ORIGIN: &str = "https://music.youtube.com";
const WEB_ORIGIN: &str = "https://www.youtube.com";
const WEB_VERSION: &str = "2.20251201.01.00";
/// Any video, to ask for the "Save to…" window (the list of the account's playlists).
const ANY_VIDEO: &str = "jNQXAC9IVRw";
/// Videos added to a playlist per request.
const CHUNK: usize = 50;
/// Beyond this many removals, and more than half of the base: none is made.
const SAFE_REMOVALS: usize = 5;
/// How many ids of deleted playlists are remembered.
const MAX_ERASED: usize = 500;
/// Songs read at most from a list of the account.
const MAX_ITEMS: usize = 5000;
/// Pages read at most from a list of the account (about 100 songs each).
const MAX_PAGES: usize = 60;

/// Who is signed in.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Profile {
    pub name: String,
    pub handle: Option<String>,
    pub avatar: Option<String>,
}

/// What's kept between launches: where the cookies come from and who it is (`<data>/account.json`).
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Saved {
    /// `<browser>|<profile folder>`.
    pub source: String,
    pub profile: Profile,
    /// Which of the browser's accounts (its `datasyncId`, an id, nothing secret); empty: the browser's default.
    pub account: String,
    /// The browser's accounts (not kept: read at each sign-in).
    pub accounts: Vec<Identity>,
}

/// One of the accounts signed in the browser, as YouTube's "Switch account" lists them.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Identity {
    pub name: String,
    /// The @handle, else the e-mail address, to tell apart two accounts of the same name.
    pub byline: Option<String>,
    pub photo: Option<String>,
    /// `pageId||gaiaId` for a brand account's channel, `gaiaId||` for a Google account's own.
    pub datasync: String,
    /// The session's index in the browser (`authuser`).
    pub auth_user: String,
    pub selected: bool,
    /// Without a YouTube channel, YouTube doesn't give the account's lists (nothing to sync).
    pub has_channel: bool,
}

/// The account the signed calls are for.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Who {
    pub(crate) auth_user: String,
    pub(crate) page_id: Option<String>,
}

impl Default for Who {
    fn default() -> Self {
        Who { auth_user: "0".into(), page_id: None }
    }
}

impl Identity {
    fn who(&self) -> Who {
        let page_id = match self.datasync.split_once("||") {
            Some((page, user)) if !user.is_empty() => Some(page.to_string()),
            _ => None,
        };
        Who { auth_user: self.auth_user.clone(), page_id }
    }
}

/// The accounts of the browser's account switcher (`getAccountSwitcherEndpoint`, JSON after `)]}'`).
fn parse_identities(root: &Value) -> Vec<Identity> {
    let mut items = Vec::new();
    innertube::find_all(root, "accountItem", &mut items);
    items
        .into_iter()
        .filter_map(|item| {
            let mut tokens = Vec::new();
            innertube::find_all(item, "supportedTokens", &mut tokens);
            let tokens: Vec<&Value> = tokens.into_iter().filter_map(Value::as_array).flatten().collect();
            let datasync = tokens.iter().find_map(|t| t["datasyncIdToken"]["datasyncIdToken"].as_str())?.to_string();
            let url = tokens.iter().find_map(|t| t["accountSigninToken"]["signinUrl"].as_str()).unwrap_or_default();
            let auth_user = url.split(['?', '&']).find_map(|p| p.strip_prefix("authuser=")).filter(|n| n.chars().all(|c| c.is_ascii_digit()) && !n.is_empty()).unwrap_or("0");
            Some(Identity {
                name: innertube::text(&item["accountName"])?,
                byline: innertube::text(&item["channelHandle"]).or_else(|| innertube::text(&item["accountByline"])),
                photo: item["accountPhoto"]["thumbnails"].as_array().and_then(|t| t.last()).and_then(|t| t["url"].as_str()).map(large),
                datasync,
                auth_user: auth_user.to_string(),
                selected: item["isSelected"].as_bool().unwrap_or(false),
                has_channel: item["hasChannel"].as_bool().unwrap_or(true),
            })
        })
        .collect()
}

/// rustypipe's cache, kept in memory only: it starts with the cookies and the account picked (rustypipe would
/// otherwise take the browser's default account).
struct MemoryCache(std::sync::Mutex<Option<String>>);

impl rustypipe::cache::CacheStorage for MemoryCache {
    fn write(&self, data: &str) {
        if let Ok(mut d) = self.0.lock() {
            *d = Some(data.to_string());
        }
    }

    fn read(&self) -> Option<String> {
        self.0.lock().ok()?.clone()
    }
}

fn data_file(name: &str) -> PathBuf {
    crate::data_dir().join(name)
}

impl Saved {
    pub fn load() -> Option<Saved> {
        let o: Value = serde_json::from_slice(&std::fs::read(data_file("account.json")).ok()?).ok()?;
        let text = |k: &str| o[k].as_str().filter(|s| !s.is_empty()).map(str::to_string);
        Some(Saved {
            source: text("source")?,
            profile: Profile { name: text("name").unwrap_or_default(), handle: text("handle"), avatar: text("avatar") },
            account: text("account").unwrap_or_default(),
            accounts: Vec::new(),
        })
    }

    fn store(&self) {
        let o = json!({ "source": self.source, "name": self.profile.name, "handle": self.profile.handle, "avatar": self.profile.avatar, "account": self.account });
        let _ = std::fs::create_dir_all(crate::data_dir());
        let _ = std::fs::write(data_file("account.json"), o.to_string());
    }

    /// The browser isn't signed in any more: the account is forgotten, the sync's bases kept (signing in again
    /// carries on from them).
    pub fn clear() {
        let _ = std::fs::remove_file(data_file("account.json"));
    }

    /// Signed out: the account and the sync's bases are forgotten (another account starts again from a merge).
    pub fn forget() {
        let _ = std::fs::remove_file(data_file("account.json"));
        let _ = std::fs::remove_file(data_file("account_sync.json"));
    }
}

/// The sync's memory forgotten (the library was emptied): the next sync is a first one, a merge that brings the
/// account's lists back instead of reading the empty library as "everything was removed".
pub fn forget_sync() {
    let _ = std::fs::remove_file(data_file("account_sync.json"));
}

/// Cookies by name.
pub type Jar = BTreeMap<String, String>;

/// The YouTube cookies of the browser profile where the user is signed in (`preferred` tried first): its source
/// and the cookies. `Ok(None)`: no browser is signed in to YouTube.
pub fn browser_cookies(preferred: &str) -> Result<Option<(String, Jar)>, String> {
    // yt-dlp's own Python (its virtual environment), else the system's
    let ytdlp = PathBuf::from(crate::music::ytdlp());
    let python = ytdlp.parent().map(|bin| bin.join("python3")).filter(|p| p.exists()).unwrap_or_else(|| PathBuf::from("python3"));
    let output = std::process::Command::new(python)
        .args(["-I", "-c", include_str!("browser_cookies.py"), preferred, &ytdlp.to_string_lossy()])
        .current_dir(std::env::temp_dir())
        .output()
        .map_err(|e| format!("python: {e}"))?;
    if !output.status.success() {
        let error = String::from_utf8_lossy(&output.stderr);
        return Err(error.lines().last().unwrap_or("python failed").to_string());
    }
    let answer: Value = serde_json::from_slice(&output.stdout).map_err(|e| e.to_string())?;
    if answer.is_null() {
        return Ok(None);
    }
    let source = answer["source"].as_str().unwrap_or_default().to_string();
    let cookies = answer["cookies"].as_object().map(|o| o.iter().filter_map(|(k, v)| Some((k.clone(), v.as_str()?.to_string()))).collect()).unwrap_or_default();
    Ok(Some((source, cookies)))
}

fn sapisid(jar: &BTreeMap<String, String>) -> Option<&String> {
    jar.get("SAPISID").or_else(|| jar.get("__Secure-3PAPISID"))
}

/// `SAPISIDHASH <time>_<sha1("time SAPISID origin")>`.
fn authorization(sapisid: &str, origin: &str, seconds: u64) -> String {
    format!("SAPISIDHASH {seconds}_{}", sha1_smol::Sha1::from(format!("{seconds} {sapisid} {origin}")).digest())
}

/// The account refused the cookies (signed out in the browser, password changed…).
pub const SIGNED_OUT: &str = "signed out";

impl Music {
    /// Signed in for good: an account chosen and its client ready (cookies read alone aren't enough: the
    /// account may still have to be picked).
    pub fn signed_in(&self) -> bool {
        self.signed_rp.read().map(|rp| rp.is_some()).unwrap_or(false) && self.jar.read().map(|j| sapisid(&j).is_some()).unwrap_or(false)
    }

    /// Reads the browser's cookies (`preferred`: the profile used last time) and the accounts signed in there,
    /// to pick one before signing in ([`Music::use_account`]). `Ok(None)`: no browser is signed in to YouTube.
    /// Unreadable list (offline, a changed page): empty, the browser's default account is used.
    pub async fn browser_accounts(&self, preferred: String) -> Result<Option<(String, Vec<Identity>)>, String> {
        self.sign_out().await;
        let found = tokio::task::spawn_blocking(move || browser_cookies(&preferred)).await.map_err(|e| e.to_string())??;
        let Some((source, cookies)) = found else { return Ok(None) };
        let header = cookies.iter().map(|(k, v)| format!("{k}={v}")).collect::<Vec<_>>().join("; ");
        *self.jar.write().map_err(|e| e.to_string())? = cookies;
        Ok(Some((source, self.identities(&header).await.unwrap_or_default())))
    }

    /// Signs in as `account` (a `datasyncId`; empty or gone: the browser's default one) with the cookies read by
    /// [`Music::browser_accounts`].
    pub async fn use_account(&self, source: String, accounts: Vec<Identity>, account: &str) -> Result<Saved, String> {
        let header = self.jar.read().map_err(|e| e.to_string())?.iter().map(|(k, v)| format!("{k}={v}")).collect::<Vec<_>>().join("; ");
        let chosen = accounts
            .iter()
            .find(|a| !account.is_empty() && a.datasync == account)
            .or_else(|| accounts.iter().find(|a| a.selected && a.has_channel))
            .or_else(|| accounts.iter().find(|a| a.has_channel))
            .or(accounts.first());
        let who = chosen.map(Identity::who).unwrap_or_default();
        *self.who.write().map_err(|e| e.to_string())? = who.clone();
        let menu = self.signed("account/account_menu", json!({}), false).await?;
        let profile = parse_profile(&menu).ok_or(SIGNED_OUT)?;
        // rustypipe reads the account's lists with the same cookies and account, in a client that keeps nothing
        // on disk. datasyncId: "gaia||" (the Google account's channel) or "page||gaia" (a brand account's)
        let user_syncid = chosen.and_then(|a| a.datasync.split_once("||")).map(|(first, second)| if second.is_empty() { first } else { second }.to_string());
        let cache = json!({ "auth_cookie": { "cookie": header, "session_index": who.auth_user, "channel_syncid": who.page_id, "user_syncid": user_syncid } });
        let storage = MemoryCache(std::sync::Mutex::new(Some(cache.to_string())));
        // No error reports either: rustypipe writes them in the current folder, with the account's pages in them.
        // Its visitor id is given: fetching one itself, rustypipe panics when YouTube answers with a redirect
        // (`visitor_data.rs`, an unwrap), which killed the sync.
        let visitor = self.visitor_data().await;
        let rp = rustypipe::client::RustyPipe::builder()
            .storage(Box::new(storage))
            .no_reporter()
            .visitor_data_opt(visitor)
            .build()
            .map_err(|e| e.to_string())?;
        *self.signed_rp.write().map_err(|e| e.to_string())? = Some(rp);
        let saved = Saved { source, profile, account: chosen.map(|a| a.datasync.clone()).unwrap_or_default(), accounts };
        saved.store();
        Ok(saved)
    }

    /// Both steps at once, as `account` (at launch: the account chosen last time).
    pub async fn sign_in(&self, preferred: String, account: String) -> Result<Option<Saved>, String> {
        let Some((source, accounts)) = self.browser_accounts(preferred).await? else { return Ok(None) };
        self.use_account(source, accounts, &account).await.map(Some)
    }

    /// A visitor id: the `VISITOR_DATA` of YouTube Music's home page (the `__Secure-YEC` cookie rustypipe looks at
    /// first comes empty now).
    pub(crate) async fn visitor_data(&self) -> Option<String> {
        let response = self.http.get(MUSIC_ORIGIN).header("Cookie", "SOCS=CAISAiAD").header("User-Agent", innertube::web_user_agent()).send().await.ok()?;
        let html = response.text().await.ok()?;
        let start = html.find("\"VISITOR_DATA\":\"")? + "\"VISITOR_DATA\":\"".len();
        let value = &html[start..start + html[start..].find('"')?];
        (!value.is_empty()).then(|| value.to_string())
    }

    /// The accounts signed in the browser (its "Switch account" list).
    async fn identities(&self, cookie: &str) -> Result<Vec<Identity>, String> {
        let response = self
            .http
            .get(format!("{WEB_ORIGIN}/getAccountSwitcherEndpoint"))
            .header("Cookie", cookie)
            .header("User-Agent", innertube::web_user_agent())
            .send()
            .await
            .map_err(|e| e.to_string())?;
        let body = response.text().await.map_err(|e| e.to_string())?;
        let root: Value = serde_json::from_str(body.trim_start_matches(")]}'").trim()).map_err(|e| e.to_string())?;
        Ok(parse_identities(&root))
    }

    pub async fn sign_out(&self) {
        if let Ok(mut jar) = self.jar.write() {
            jar.clear();
        }
        if let Ok(mut rp) = self.signed_rp.write() {
            *rp = None;
        }
        if let Ok(mut who) = self.who.write() {
            *who = Who::default();
        }
    }

    /// An InnerTube call signed with the account: YouTube Music (`WEB_REMIX`) when `music`, else YouTube (`WEB`).
    pub(crate) async fn signed(&self, endpoint: &str, mut body: Value, music: bool) -> Result<Value, String> {
        let who = self.who.read().map_err(|e| e.to_string())?.clone();
        let (header, sapisid) = {
            let jar = self.jar.read().map_err(|e| e.to_string())?;
            let sapisid = sapisid(&jar).cloned().ok_or(SIGNED_OUT)?;
            (jar.iter().map(|(k, v)| format!("{k}={v}")).collect::<Vec<_>>().join("; "), sapisid)
        };
        let origin = if music { MUSIC_ORIGIN } else { WEB_ORIGIN };
        let (hl, gl) = innertube::locale();
        let (name, version, number) = if music { ("WEB_REMIX", innertube::MUSIC_VERSION, "67") } else { ("WEB", WEB_VERSION, "1") };
        body["context"] = json!({ "client": { "clientName": name, "clientVersion": version, "hl": hl, "gl": gl } });
        let seconds = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0);
        let mut request = self
            .http
            .post(format!("{origin}/youtubei/v1/{endpoint}?prettyPrint=false"))
            .header("Content-Type", "application/json")
            .header("Cookie", header)
            .header("Authorization", authorization(&sapisid, origin, seconds))
            .header("X-Goog-AuthUser", who.auth_user);
        if let Some(page) = who.page_id {
            request = request.header("X-Goog-PageId", page);
        }
        let response = request
            .header("X-Origin", origin)
            .header("Origin", origin)
            .header("Referer", format!("{origin}/"))
            .header("User-Agent", innertube::web_user_agent())
            .header("X-YouTube-Client-Name", number)
            .header("X-YouTube-Client-Version", version)
            .body(body.to_string())
            .send()
            .await
            .map_err(|e| e.to_string())?;
        self.refresh(response.headers().get_all("set-cookie").iter().filter_map(|h| h.to_str().ok()));
        if response.status().as_u16() == 401 {
            return Err(SIGNED_OUT.to_string());
        }
        if !response.status().is_success() {
            return Err(format!("YouTube: {}", response.status()));
        }
        serde_json::from_slice(&response.bytes().await.map_err(|e| e.to_string())?).map_err(|e| e.to_string())
    }

    /// The cookies YouTube renews replace the old ones (only the account's, not tracking ones), as in a browser.
    fn refresh<'a>(&self, set_cookies: impl Iterator<Item = &'a str>) {
        let Ok(mut jar) = self.jar.write() else { return };
        for header in set_cookies {
            let pair = header.split(';').next().unwrap_or_default();
            let Some((name, value)) = pair.split_once('=') else { continue };
            let (name, value) = (name.trim(), value.trim());
            if value.is_empty() || header.to_ascii_lowercase().contains("max-age=0") {
                continue;
            }
            if let Some(old) = jar.get_mut(name) {
                *old = value.to_string();
            }
        }
    }

    // ---- What's read from the account (through rustypipe, with the same cookies)

    fn reader(&self) -> Result<rustypipe::client::RustyPipeQuery, String> {
        let rp = self.signed_rp.read().map_err(|e| e.to_string())?.clone().ok_or(SIGNED_OUT)?;
        Ok(rp.query().authenticated())
    }

    async fn liked_songs(&self) -> Result<Vec<Track>, String> {
        let query = self.reader()?;
        let mut playlist = query.music_liked_tracks().await.map_err(|e| e.to_string())?;
        playlist.tracks.extend_limit(&query, MAX_ITEMS).await.map_err(|e| e.to_string())?;
        Ok(dedupe(playlist.tracks.items.into_iter().map(Track::from).collect()))
    }

    /// A playlist's songs, read as the Android app does (`browse VL<id>`, then the shelf's next pages): rustypipe
    /// 0.11 can't read the page of a playlist the account made any more ("album playlist containing items from
    /// different albums", "playlist without header").
    async fn playlist_items(&self, id: &str) -> Result<Vec<Track>, String> {
        Ok(self.playlist_entries(id).await?.into_iter().map(|(track, _)| track).collect())
    }

    /// The same, each song with its place's id in the playlist (`setVideoId`, needed to move it).
    async fn playlist_entries(&self, id: &str) -> Result<Vec<(Track, Option<String>)>, String> {
        let mut root = self.signed("browse", json!({ "browseId": format!("VL{id}") }), true).await?;
        let mut out = Vec::new();
        for _ in 0..MAX_PAGES {
            let (songs, next) = shelf(&root);
            out.extend(songs);
            let Some(token) = next.filter(|_| out.len() < MAX_ITEMS) else { break };
            pause().await;
            root = self.signed("browse", json!({ "continuation": token }), true).await?;
        }
        let mut seen = HashSet::new();
        out.retain(|(t, _): &(Track, _)| seen.insert(t.id.clone()));
        Ok(out)
    }

    async fn saved_albums(&self) -> Result<Vec<Album>, String> {
        let query = self.reader()?;
        let mut albums = query.music_saved_albums().await.map_err(|e| e.to_string())?;
        albums.extend_limit(&query, MAX_ITEMS).await.map_err(|e| e.to_string())?;
        Ok(albums
            .items
            .into_iter()
            .map(|a| Album {
                thumbnail: a.cover.iter().max_by_key(|t| t.width).map(|t| sized(&t.url, 544)),
                artist: a.artists.iter().map(|x| x.name.as_str()).collect::<Vec<_>>().join(", "),
                url: format!("{MUSIC_ORIGIN}/browse/{}", a.id),
                artist_id: a.artist_id.or_else(|| a.artists.iter().find_map(|x| x.id.clone())),
                title: a.name,
                id: Some(a.id),
            })
            .collect())
    }

    /// The account's own playlists (id → name), without Watch later, Liked videos and Liked music.
    async fn own_playlists(&self) -> Result<BTreeMap<String, String>, String> {
        let root = self.signed("playlist/get_add_to_playlist", json!({ "videoIds": [ANY_VIDEO] }), false).await?;
        let mut options = Vec::new();
        innertube::find_all(&root, "playlistAddToOptionRenderer", &mut options);
        Ok(options
            .into_iter()
            .filter_map(|o| {
                let id = o["playlistId"].as_str()?;
                let title = innertube::text(&o["title"])?;
                (!["WL", "LL", "LM"].contains(&id)).then(|| (id.to_string(), title))
            })
            .collect())
    }

    /// How many liked songs, own playlists and saved albums the account has (a read-only check).
    #[doc(hidden)]
    pub async fn peek(&self) -> Result<(usize, usize, usize), String> {
        Ok((self.liked_songs().await?.len(), self.own_playlists().await?.len(), self.saved_albums().await?.len()))
    }

    // ---- What's changed on the account

    async fn like(&self, target: Value, on: bool) -> Result<(), String> {
        self.signed(if on { "like/like" } else { "like/removelike" }, json!({ "target": target }), true).await.map(|_| ())
    }

    /// An album is saved by liking its playlist (`OLAK5uy_…`).
    async fn save_album(&self, album: &Album, on: bool) -> Result<(), String> {
        let from_url = album.url.split("list=").nth(1).map(|id| id.split('&').next().unwrap_or(id).to_string());
        let playlist = match from_url {
            Some(id) => id,
            None => {
                let id = album.id.as_deref().ok_or("album without id")?;
                self.query().music_album(id).await.map_err(|e| e.to_string())?.playlist_id.ok_or("album without playlist")?
            }
        };
        self.like(json!({ "playlistId": playlist }), on).await
    }

    async fn create_playlist(&self, name: &str, ids: &[String]) -> Result<String, String> {
        let first: Vec<&String> = ids.iter().take(CHUNK).collect();
        let root = self.signed("playlist/create", json!({ "title": name, "privacyStatus": "PRIVATE", "videoIds": first }), false).await?;
        let id = root["playlistId"].as_str().filter(|s| !s.is_empty()).ok_or("playlist not created")?.to_string();
        for chunk in ids[first.len()..].chunks(CHUNK) {
            let _ = self.add_to_playlist(&id, chunk).await;
            pause().await;
        }
        Ok(id)
    }

    async fn delete_playlist(&self, id: &str) -> Result<(), String> {
        self.signed("playlist/delete", json!({ "playlistId": id }), false).await.map(|_| ())
    }

    async fn rename_playlist(&self, id: &str, name: &str) -> Result<(), String> {
        self.edit_playlist(id, vec![json!({ "action": "ACTION_SET_PLAYLIST_NAME", "playlistName": name })]).await
    }

    async fn add_to_playlist(&self, id: &str, ids: &[String]) -> Result<(), String> {
        self.edit_playlist(id, ids.iter().map(|v| json!({ "action": "ACTION_ADD_VIDEO", "addedVideoId": v })).collect()).await
    }

    async fn remove_from_playlist(&self, id: &str, video: &str) -> Result<(), String> {
        self.edit_playlist(id, vec![json!({ "action": "ACTION_REMOVE_VIDEO_BY_VIDEO_ID", "removedVideoId": video })]).await
    }

    /// Adds a song (at the end, YouTube's way). Gives its place's id.
    async fn append(&self, id: &str, video: &str) -> Result<Option<String>, String> {
        let root = self.edited(id, vec![json!({ "action": "ACTION_ADD_VIDEO", "addedVideoId": video })]).await?;
        Ok(innertube::find(&root, "playlistEditVideoAddedResultData").and_then(|d| d["setVideoId"].as_str()).map(str::to_string))
    }

    /// Puts the playlist (`now`) in the `wanted` order. Gives the order it has in the end.
    async fn reorder(&self, id: &str, now: Vec<String>, wanted: &[String], places: &HashMap<String, String>) -> Vec<String> {
        let steps = order::moves(&now, wanted);
        // Without all the places' ids, some moves would land elsewhere: left to the next sync
        if steps.iter().any(|(key, before)| !places.contains_key(key) || before.as_ref().is_some_and(|b| !places.contains_key(b))) {
            return now;
        }
        let mut now = now;
        for chunk in steps.chunks(CHUNK) {
            let actions = chunk
                .iter()
                .map(|(key, before)| {
                    let mut action = json!({ "action": "ACTION_MOVE_VIDEO_BEFORE", "setVideoId": places[key] });
                    if let Some(before) = before {
                        action["movedSetVideoIdSuccessor"] = json!(places[before]);
                    }
                    action
                })
                .collect();
            if self.edit_playlist(id, actions).await.is_err() {
                break;
            }
            now = order::moved(&now, chunk);
            pause().await;
        }
        now
    }

    async fn edit_playlist(&self, id: &str, actions: Vec<Value>) -> Result<(), String> {
        self.edited(id, actions).await.map(|_| ())
    }

    async fn edited(&self, id: &str, actions: Vec<Value>) -> Result<Value, String> {
        let root = self.signed("browse/edit_playlist", json!({ "playlistId": id, "actions": actions }), false).await?;
        if root["status"].as_str() == Some("STATUS_FAILED") {
            return Err(format!("playlist {id}: refused"));
        }
        Ok(root)
    }

    // ---- The sync

    /// Syncs the library with the account: `full` reads the account (at launch every 15 min at most, and on
    /// "Sync now"); otherwise only what changed here since the bases is sent. Gives the changes to make here.
    /// The changes come back even when a later part fails: each part saves its bases as done, so what it read
    /// must reach the library (else the next sync would take it as removed here).
    pub async fn sync(&self, here: Snapshot, full: bool) -> Synced {
        let mut state = State::load();
        let mut changes = Vec::new();
        let result = async {
            self.sync_favorites(&mut state, &here, full, &mut changes).await?;
            state.save();
            self.sync_albums(&mut state, &here, full, &mut changes).await?;
            state.save();
            self.sync_playlists(&mut state, here.playlists.clone(), full, &mut changes).await?;
            if full {
                state.last = now_ms();
            }
            state.save();
            Ok::<(), String>(())
        }
        .await;
        Synced { changes, error: result.err() }
    }

    async fn sync_favorites(&self, state: &mut State, here: &Snapshot, full: bool, changes: &mut Vec<Change>) -> Result<(), String> {
        let base = state.bases.get("favoris").cloned();
        if !full && base.is_none() {
            return Ok(()); // never synced: the full sync first
        }
        let local: Vec<String> = here.favorites.iter().map(|t| t.id.clone()).filter(|id| id.len() == 11).collect();
        let remote = if full { Some(self.liked_songs().await?) } else { None };
        let remote_keys: Option<Vec<String>> = remote.as_ref().map(|r| r.iter().map(|t| t.id.clone()).collect());
        let plan = plan(&set(&local), remote_keys.as_ref().map(|r| set(r)).as_ref(), base.as_ref());
        if !plan.add_local.is_empty() {
            // On top, as a heart given here (the account's likes: the latest first)
            let tracks = remote.iter().flatten().filter(|t| plan.add_local.contains(&t.id)).cloned().collect();
            changes.push(Change::FavoritesAdd(tracks));
        }
        if !plan.remove_local.is_empty() {
            changes.push(Change::FavoritesRemove(plan.remove_local.clone()));
        }
        let (mut added, mut removed) = (HashSet::new(), HashSet::new());
        // The latest last: the account lists the last liked first
        for key in local.iter().rev().filter(|k| plan.add_remote.contains(*k)) {
            if self.like(json!({ "videoId": key }), true).await.is_ok() {
                added.insert(key.clone());
            }
            pause().await;
        }
        for key in &plan.remove_remote {
            if self.like(json!({ "videoId": key }), false).await.is_ok() {
                removed.insert(key.clone());
            }
            pause().await;
        }
        let next = next_base(&set(&local), remote_keys.map(|r| set(&r)).as_ref(), base.as_ref(), &plan, &added, &removed);
        state.bases.insert("favoris".into(), next);
        Ok(())
    }

    async fn sync_albums(&self, state: &mut State, here: &Snapshot, full: bool, changes: &mut Vec<Change>) -> Result<(), String> {
        let base = state.bases.get("albums").cloned();
        if !full && base.is_none() {
            return Ok(());
        }
        let local: HashMap<String, &Album> = here.albums.iter().filter_map(|a| Some((a.id.clone().filter(|id| id.starts_with("MPREb_"))?, a))).collect();
        let remote = if full { Some(self.saved_albums().await?) } else { None };
        let remote_map: Option<HashMap<String, &Album>> = remote.as_ref().map(|r| r.iter().filter_map(|a| Some((a.id.clone()?, a))).collect());
        let local_keys: HashSet<String> = local.keys().cloned().collect();
        let remote_keys: Option<HashSet<String>> = remote_map.as_ref().map(|r| r.keys().cloned().collect());
        let plan = plan(&local_keys, remote_keys.as_ref(), base.as_ref());
        if !plan.add_local.is_empty() {
            let albums = remote.iter().flatten().filter(|a| a.id.as_ref().is_some_and(|id| plan.add_local.contains(id))).cloned().collect();
            changes.push(Change::AlbumsAdd(albums));
        }
        if !plan.remove_local.is_empty() {
            changes.push(Change::AlbumsRemove(plan.remove_local.clone()));
        }
        let (mut added, mut removed) = (HashSet::new(), HashSet::new());
        for key in &plan.add_remote {
            if self.save_album(local[key], true).await.is_ok() {
                added.insert(key.clone());
            }
            pause().await;
        }
        for key in &plan.remove_remote {
            let album = Album { id: Some(key.clone()), title: String::new(), artist: String::new(), thumbnail: None, url: String::new(), artist_id: None };
            if self.save_album(&album, false).await.is_ok() {
                removed.insert(key.clone());
            }
            pause().await;
        }
        let next = next_base(&local_keys, remote_keys.as_ref(), base.as_ref(), &plan, &added, &removed);
        state.bases.insert("albums".into(), next);
        Ok(())
    }

    /// The playlists: each one linked to its own on the account (id here → YouTube id).
    async fn sync_playlists(&self, state: &mut State, mut playlists: Vec<Playlist>, full: bool, changes: &mut Vec<Change>) -> Result<(), String> {
        if !full && state.synced.is_none() {
            return Ok(());
        }
        let synced = state.synced.clone().unwrap_or_default();
        let remote = if full { Some(self.own_playlists().await?) } else { None };
        // Safety: more than half of the linked playlists missing from the account at once (a page badly read),
        // nothing is touched rather than deleting them here
        if let Some(remote) = &remote {
            let missing = state.links.values().filter(|rid| synced.contains(*rid) && !remote.contains_key(*rid)).count();
            if missing > 1 && missing * 2 > synced.len() {
                return Ok(());
            }
        }
        let mut now = synced.clone();

        // The playlists here
        let ids: Vec<String> = playlists.iter().map(|p| p.id.clone()).collect();
        for local_id in ids {
            let Some(playlist) = playlists.iter().find(|p| p.id == local_id).cloned() else { continue };
            let mut rid = state.links.get(&local_id).cloned();
            if let (Some(id), Some(remote)) = (&rid, &remote)
                && !remote.contains_key(id)
            {
                // Deleted on the account: deleted here too (if it had been synced already)
                if synced.contains(id) {
                    changes.push(Change::PlaylistDelete(local_id.clone()));
                    playlists.retain(|p| p.id != local_id);
                    now.remove(id);
                    state.links.remove(&local_id);
                    continue;
                }
                rid = None;
            }
            let id = match rid {
                Some(id) => id,
                None => {
                    // Not on the account yet: the same one (by name) if it's there and linked to nothing, else created
                    let linked: HashSet<&String> = state.links.values().collect();
                    let twin = remote.as_ref().and_then(|r| r.iter().find(|(id, name)| name.eq_ignore_ascii_case(&playlist.name) && !linked.contains(id)).map(|(id, _)| id.clone()));
                    let id = match &twin {
                        Some(id) => id.clone(),
                        None => match self.create_playlist(&playlist.name, &video_ids(&playlist.items)).await {
                            Ok(id) => id,
                            Err(_) => continue,
                        },
                    };
                    state.links.insert(local_id.clone(), id.clone());
                    if twin.is_none() {
                        state.bases.insert(format!("pl:{id}"), set(&video_ids(&playlist.items)));
                        state.orders.insert(id.clone(), video_ids(&playlist.items));
                        state.names.insert(id.clone(), playlist.name.clone());
                        now.insert(id);
                        continue;
                    }
                    id
                }
            };
            // The name: the one that changed since the base wins (here first)
            let base_name = state.names.get(&id).cloned();
            let remote_name = remote.as_ref().and_then(|r| r.get(&id).cloned());
            let mut name = playlist.name.clone();
            match (&remote_name, &base_name) {
                (Some(remote_name), Some(base_name)) if name == *base_name && remote_name != base_name => {
                    changes.push(Change::PlaylistRename(local_id.clone(), remote_name.clone()));
                    name = remote_name.clone();
                }
                (_, Some(base_name)) if name != *base_name => {
                    let _ = self.rename_playlist(&id, &name).await;
                }
                _ => {}
            }
            state.names.insert(id.clone(), name);
            // Its songs
            let key = format!("pl:{id}");
            let base = state.bases.get(&key).cloned();
            if !full && base.is_none() {
                now.insert(id);
                continue;
            }
            let local = video_ids(&playlist.items);
            let kept = state.orders.get(&id).cloned();
            // Something added or moved here: the playlist is read, to put the account's in the same order
            let read = full || kept.as_ref().is_none_or(|k| order::changed(&local, k)) || base.as_ref().is_some_and(|b| local.iter().any(|k| !b.contains(k)));
            let entries = if read { Some(self.playlist_entries(&id).await?) } else { None };
            let remote_keys: Option<HashSet<String>> = entries.as_ref().map(|r| r.iter().map(|(t, _)| t.id.clone()).collect());
            let plan = plan(&set(&local), remote_keys.as_ref(), base.as_ref());
            if !plan.remove_local.is_empty() {
                changes.push(Change::PlaylistRemove(local_id.clone(), plan.remove_local.clone()));
            }
            let (mut added, mut removed) = (HashSet::new(), HashSet::new());
            let mut places: HashMap<String, String> = entries.iter().flatten().filter_map(|(t, place)| Some((t.id.clone(), place.clone()?))).collect();
            // The latest last, as if they had been added one by one
            let mut sent = Vec::new();
            for key in local.iter().rev().filter(|k| plan.add_remote.contains(*k)) {
                if let Ok(place) = self.append(&id, key).await
                    && added.insert(key.clone())
                {
                    places.extend(place.map(|p| (key.clone(), p)));
                    sent.push(key.clone());
                }
                pause().await;
            }
            for key in &plan.remove_remote {
                if self.remove_from_playlist(&id, key).await.is_ok() {
                    removed.insert(key.clone());
                }
                pause().await;
            }
            if let Some(entries) = &entries {
                let here: Vec<String> = local.iter().filter(|k| !plan.remove_local.contains(*k)).cloned().collect();
                let there: Vec<String> = entries.iter().map(|(t, _)| t.id.clone()).filter(|k| !removed.contains(k)).collect();
                // Not what is still to be removed from the account
                let shown: Vec<String> = there.iter().filter(|k| here.contains(k) || plan.add_local.contains(*k)).cloned().collect();
                let wanted = order::target(&here, &shown, kept.as_deref(), &plan.add_local);
                if wanted != here {
                    let tracks = entries.iter().filter(|(t, _)| plan.add_local.contains(&t.id)).map(|(t, _)| t.clone()).collect();
                    changes.push(Change::PlaylistOrder { id: local_id.clone(), from: here, order: wanted.clone(), tracks });
                }
                let now: Vec<String> = there.into_iter().chain(sent).collect();
                let on_account: HashSet<&String> = now.iter().collect();
                let wanted: Vec<String> = order::merge(&wanted.into_iter().filter(|k| on_account.contains(k)).collect::<Vec<_>>(), &now);
                let now = self.reorder(&id, now, &wanted, &places).await;
                state.orders.insert(id.clone(), now);
            }
            state.bases.insert(key, next_base(&set(&local), remote_keys.as_ref(), base.as_ref(), &plan, &added, &removed));
            now.insert(id);
        }

        // The account's playlists linked to nothing here any more: deleted here
        let gone: Vec<(String, String)> = state.links.iter().filter(|(local, _)| !playlists.iter().any(|p| &p.id == *local)).map(|(l, r)| (l.clone(), r.clone())).collect();
        for (local_id, rid) in gone {
            // A playlist of videos (imported by an older version) is only taken out of here: it stays on the account
            let Ok(items) = self.playlist_items(&rid).await else { continue };
            if !items.is_empty() && !musical(&items) {
                state.links.remove(&local_id);
                now.remove(&rid);
                state.ignored.push(rid.clone());
                state.forget(&rid);
                continue;
            }
            if self.delete_playlist(&rid).await.is_ok() {
                state.links.remove(&local_id);
                now.remove(&rid);
                state.erased.push(rid.clone());
                state.forget(&rid);
            }
            pause().await;
        }
        for (rid, name) in remote.iter().flatten() {
            if state.links.values().any(|r| r == rid) || synced.contains(rid) || state.ignored.contains(rid) {
                continue;
            }
            if state.erased.contains(rid) {
                // Deleted here but still on the account: deleted again, not imported again
                let _ = self.delete_playlist(rid).await;
                continue;
            }
            let Ok(items) = self.playlist_items(rid).await else { continue };
            if !musical(&items) {
                // Videos, or empty (looked at again at the next sync): not in MikeTune
                if !items.is_empty() {
                    state.ignored.push(rid.clone());
                }
                continue;
            }
            let id = new_id();
            state.bases.insert(format!("pl:{rid}"), items.iter().map(|t| t.id.clone()).collect());
            state.orders.insert(rid.clone(), items.iter().map(|t| t.id.clone()).collect());
            state.names.insert(rid.clone(), name.clone());
            state.links.insert(id.clone(), rid.clone());
            changes.push(Change::PlaylistCreate { id, name: name.clone(), items });
            now.insert(rid.clone());
            pause().await;
        }
        state.synced = Some(now);
        trim(&mut state.erased);
        trim(&mut state.ignored);
        Ok(())
    }
}

/// What a sync brings: the changes to make here (also those read before a failure) and the failure.
#[derive(Debug, Clone, Default)]
pub struct Synced {
    pub changes: Vec<Change>,
    pub error: Option<String>,
}

/// What the library had when the sync started.
#[derive(Debug, Clone, Default)]
pub struct Snapshot {
    pub favorites: Vec<Track>,
    pub playlists: Vec<Playlist>,
    pub albums: Vec<Album>,
}

/// A change to make here, from the account.
#[derive(Debug, Clone)]
pub enum Change {
    /// On top of the favorites, in this order.
    FavoritesAdd(Vec<Track>),
    FavoritesRemove(HashSet<String>),
    AlbumsAdd(Vec<Album>),
    /// By YouTube Music id.
    AlbumsRemove(HashSet<String>),
    PlaylistCreate { id: String, name: String, items: Vec<Track> },
    PlaylistDelete(String),
    PlaylistRename(String, String),
    /// The playlist's order (`from`: the one it had when read), with the songs to add.
    PlaylistOrder { id: String, from: Vec<String>, order: Vec<String>, tracks: Vec<Track> },
    PlaylistRemove(String, HashSet<String>),
}

impl crate::Library {
    /// Makes the account's changes here.
    pub fn apply(&mut self, changes: Vec<Change>) {
        let (mut favorites, mut playlists, mut albums) = (false, false, false);
        for change in changes {
            match change {
                Change::FavoritesAdd(tracks) => {
                    let fresh: Vec<Track> = tracks.into_iter().filter(|t| !self.is_favorite(&t.id)).collect();
                    self.favorites.splice(0..0, fresh);
                    favorites = true;
                }
                Change::FavoritesRemove(ids) => {
                    self.favorites.retain(|t| !ids.contains(&t.id));
                    favorites = true;
                }
                Change::AlbumsAdd(list) => {
                    for album in list {
                        if !self.albums.iter().any(|a| a.id.is_some() && a.id == album.id) {
                            self.albums.insert(0, album);
                        }
                    }
                    albums = true;
                }
                Change::AlbumsRemove(ids) => {
                    self.albums.retain(|a| !a.id.as_ref().is_some_and(|id| ids.contains(id)));
                    albums = true;
                }
                Change::PlaylistCreate { id, name, items } => {
                    self.playlists.push(Playlist { id, name, items, cover: None, sort: None, pinned: false });
                    playlists = true;
                }
                Change::PlaylistDelete(id) => {
                    self.playlists.retain(|p| p.id != id);
                    playlists = true;
                }
                Change::PlaylistRename(id, name) => {
                    if let Some(p) = self.playlists.iter_mut().find(|p| p.id == id) {
                        p.name = name;
                        playlists = true;
                    }
                }
                Change::PlaylistOrder { id, from, order, tracks } => {
                    if let Some(p) = self.playlists.iter_mut().find(|p| p.id == id) {
                        arrange(&mut p.items, &from, &order, tracks);
                        playlists = true;
                    }
                }
                Change::PlaylistRemove(id, ids) => {
                    if let Some(p) = self.playlists.iter_mut().find(|p| p.id == id) {
                        p.items.retain(|t| !ids.contains(&t.id));
                        playlists = true;
                    }
                }
            }
        }
        if favorites {
            self.save_favorites();
        }
        if playlists {
            self.save_playlists();
        }
        if albums {
            self.save_albums();
        }
    }
}

/// Puts a playlist in the sync's order, with the songs it brings. Moved here since it was read (`from`): only the
/// new songs are put in, the order here stays.
fn arrange(items: &mut Vec<Track>, from: &[String], order: &[String], tracks: Vec<Track>) {
    let now: Vec<String> = items.iter().map(|t| t.id.clone()).collect();
    let new: HashSet<&String> = tracks.iter().map(|t| &t.id).collect();
    // A song removed here meanwhile isn't brought back
    let order: Vec<String> = order.iter().filter(|k| now.contains(k) || new.contains(k)).cloned().collect();
    let wanted = if order::changed(&now, from) { order::merge(&now, &order) } else { order::merge(&order, &now) };
    let mut pool: HashMap<String, Track> = tracks.into_iter().chain(items.drain(..)).map(|t| (t.id.clone(), t)).collect();
    items.extend(wanted.iter().filter_map(|k| pool.remove(k)));
}

/// The sync's memory (`<data>/account_sync.json`).
#[derive(Debug, Default)]
struct State {
    bases: HashMap<String, HashSet<String>>,
    /// The order each of the account's playlists had at the last sync.
    orders: HashMap<String, Vec<String>>,
    /// Playlist here → its playlist on the account.
    links: HashMap<String, String>,
    /// The account's playlists synced at the last sync (`None`: never synced).
    synced: Option<HashSet<String>>,
    /// The account's playlist names at the last sync.
    names: HashMap<String, String>,
    /// Deleted here: never imported again.
    erased: Vec<String>,
    /// Left aside (videos, or taken out of here): never imported.
    ignored: Vec<String>,
    last: u64,
}

impl State {
    fn load() -> State {
        let Some(o) = std::fs::read(data_file("account_sync.json")).ok().and_then(|b| serde_json::from_slice::<Value>(&b).ok()) else { return State::default() };
        let strings = |v: &Value| v.as_array().map(|a| a.iter().filter_map(|s| s.as_str().map(str::to_string)).collect::<Vec<_>>()).unwrap_or_default();
        let map = |v: &Value| v.as_object().map(|m| m.iter().filter_map(|(k, v)| Some((k.clone(), v.as_str()?.to_string()))).collect()).unwrap_or_default();
        State {
            bases: o["bases"].as_object().map(|m| m.iter().map(|(k, v)| (k.clone(), strings(v).into_iter().collect())).collect()).unwrap_or_default(),
            orders: o["orders"].as_object().map(|m| m.iter().map(|(k, v)| (k.clone(), strings(v))).collect()).unwrap_or_default(),
            links: map(&o["links"]),
            synced: o.get("synced").filter(|v| v.is_array()).map(|v| strings(v).into_iter().collect()),
            names: map(&o["names"]),
            erased: strings(&o["erased"]),
            ignored: strings(&o["ignored"]),
            last: o["last"].as_u64().unwrap_or(0),
        }
    }

    fn save(&self) {
        let bases: Map<String, Value> = self.bases.iter().map(|(k, v)| (k.clone(), json!(v.iter().collect::<Vec<_>>()))).collect();
        let o = json!({
            "bases": bases,
            "orders": self.orders,
            "links": self.links,
            "synced": self.synced.as_ref().map(|s| s.iter().collect::<Vec<_>>()),
            "names": self.names,
            "erased": self.erased,
            "ignored": self.ignored,
            "last": self.last,
        });
        let path = data_file("account_sync.json");
        let temporary = path.with_extension("json.tmp");
        if std::fs::write(&temporary, o.to_string()).is_ok() {
            let _ = std::fs::rename(&temporary, &path);
        }
    }

    fn forget(&mut self, rid: &str) {
        self.bases.remove(&format!("pl:{rid}"));
        self.orders.remove(rid);
        self.names.remove(rid);
    }
}

/// When the last full sync ended (ms since 1970; 0: never).
pub fn last_sync() -> u64 {
    State::load().last
}

fn now_ms() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0)
}

fn trim(list: &mut Vec<String>) {
    let mut seen = HashSet::new();
    list.retain(|id| seen.insert(id.clone()));
    if list.len() > MAX_ERASED {
        list.drain(..list.len() - MAX_ERASED);
    }
}

async fn pause() {
    tokio::time::sleep(Duration::from_millis(150)).await;
}

fn set(keys: &[String]) -> HashSet<String> {
    keys.iter().cloned().collect()
}

fn dedupe(tracks: Vec<Track>) -> Vec<Track> {
    let mut seen = HashSet::new();
    tracks.into_iter().filter(|t| seen.insert(t.id.clone())).collect()
}

/// The YouTube ids of songs (11 characters: not local files).
fn video_ids(items: &[Track]) -> Vec<String> {
    items.iter().map(|t| t.id.clone()).filter(|id| id.len() == 11).collect()
}

/// A playlist of music: at least a quarter of official songs.
fn musical(items: &[Track]) -> bool {
    !items.is_empty() && items.iter().filter(|t| t.music_type.is_some()).count() * 4 >= items.len()
}

/// The songs of a playlist page (`musicPlaylistShelfRenderer`) or of its next page
/// (`musicPlaylistShelfContinuation`, `appendContinuationItemsAction`), and the token of the page after. Only the
/// shelf's own: the page's other continuation is the suggestions under it.
fn shelf(root: &Value) -> (Vec<(Track, Option<String>)>, Option<String>) {
    let shelf = innertube::find(root, "musicPlaylistShelfRenderer").or_else(|| innertube::find(root, "musicPlaylistShelfContinuation"));
    let items: Vec<&Value> = match shelf {
        Some(shelf) => shelf["contents"].as_array().map(|a| a.iter().collect()).unwrap_or_default(),
        None => innertube::find(root, "appendContinuationItemsAction").and_then(|a| a["continuationItems"].as_array()).map(|a| a.iter().collect()).unwrap_or_default(),
    };
    let entry = |item: &Value| Some((song(item)?, item["playlistItemData"]["playlistSetVideoId"].as_str().map(str::to_string)));
    let songs = items.iter().filter_map(|i| entry(&i["musicResponsiveListItemRenderer"])).collect();
    let token = items
        .iter()
        .find_map(|i| i["continuationItemRenderer"]["continuationEndpoint"]["continuationCommand"]["token"].as_str())
        .or_else(|| shelf.and_then(|s| s["continuations"][0]["nextContinuationData"]["continuation"].as_str()))
        .map(str::to_string);
    (songs, token)
}

/// A song of a YouTube Music list (`musicResponsiveListItemRenderer`), as `YTMusicParser.song` reads it: the title
/// (and the video id) in the first column, the artists, album and length in the others.
fn song(item: &Value) -> Option<Track> {
    let columns: Vec<Vec<&Value>> = item["flexColumns"]
        .as_array()?
        .iter()
        .map(|c| c["musicResponsiveListItemFlexColumnRenderer"]["text"]["runs"].as_array().map(|r| r.iter().collect()).unwrap_or_default())
        .collect();
    let title = columns.first()?.first()?;
    let watch = &title["navigationEndpoint"]["watchEndpoint"];
    let id = watch["videoId"].as_str().or_else(|| item["playlistItemData"]["videoId"].as_str()).filter(|id| !id.is_empty())?;
    let play = if watch.is_object() { watch } else { &item["overlay"]["musicItemThumbnailOverlayRenderer"]["content"]["musicPlayButtonRenderer"]["playNavigationEndpoint"]["watchEndpoint"] };
    let music_type = play["watchEndpointMusicSupportedConfigs"]["watchEndpointMusicConfig"]["musicVideoType"].as_str().map(str::to_string);
    let browse = |run: &Value| run["navigationEndpoint"]["browseEndpoint"]["browseId"].as_str().map(str::to_string);
    let details: Vec<&Value> = columns.iter().skip(1).flatten().copied().collect();
    let artists: String = columns.get(1).map(|runs| runs.iter().map(|r| r["text"].as_str().unwrap_or_default()).take_while(|t| *t != " • ").collect()).unwrap_or_default();
    let album = details.iter().find(|r| browse(r).is_some_and(|b| b.starts_with("MPREb_")));
    let fixed = item["fixedColumns"].as_array().into_iter().flatten().flat_map(|c| c["musicResponsiveListItemFixedColumnRenderer"]["text"]["runs"].as_array().into_iter().flatten());
    let duration = fixed.chain(details.iter().copied()).filter_map(|r| r["text"].as_str()).filter_map(seconds).next_back();
    let picture = item["thumbnail"]["musicThumbnailRenderer"]["thumbnail"]["thumbnails"].as_array().and_then(|t| t.last()).and_then(|t| t["url"].as_str());
    Some(Track {
        id: id.to_string(),
        title: title["text"].as_str()?.to_string(),
        artists,
        album: album.and_then(|r| r["text"].as_str()).map(str::to_string),
        album_id: album.and_then(|r| browse(r)),
        artist_id: details.iter().filter_map(|r| browse(r)).find(|b| b.starts_with("UC")),
        duration,
        thumbnail: picture.map(|u| sized(u, 120)),
        cover: picture.map(large),
        music_type,
        live: false,
    })
}

/// "3:45" → 225, "1:02:03" → 3723; anything else: none.
fn seconds(text: &str) -> Option<u32> {
    let parts: Vec<&str> = text.trim().split(':').collect();
    if !(2..=3).contains(&parts.len()) || parts.iter().any(|p| p.is_empty() || !p.chars().all(|c| c.is_ascii_digit())) {
        return None;
    }
    parts.iter().try_fold(0u32, |total, p| Some(total * 60 + p.parse::<u32>().ok()?))
}

fn parse_profile(root: &Value) -> Option<Profile> {
    let header = innertube::find(root, "activeAccountHeaderRenderer")?;
    let name = innertube::text(&header["accountName"])?;
    let avatar = header["accountPhoto"]["thumbnails"].as_array().and_then(|t| t.last()).and_then(|t| t["url"].as_str()).map(large);
    Some(Profile { name, handle: innertube::text(&header["channelHandle"]), avatar })
}

/// The three-way comparison of a list.
#[derive(Debug, Default, PartialEq, Eq)]
struct Plan {
    add_local: HashSet<String>,
    remove_local: HashSet<String>,
    add_remote: HashSet<String>,
    remove_remote: HashSet<String>,
    /// Removals put aside by the safety (more than half of the list).
    held: HashSet<String>,
}

/// `remote`: `None` when not read (only sending); `base`: `None` when never synced.
fn plan(local: &HashSet<String>, remote: Option<&HashSet<String>>, base: Option<&HashSet<String>>) -> Plan {
    let minus = |a: &HashSet<String>, b: &HashSet<String>| -> HashSet<String> { a.difference(b).cloned().collect() };
    let and = |a: &HashSet<String>, b: &HashSet<String>| -> HashSet<String> { a.intersection(b).cloned().collect() };
    let too_many = |removals: &HashSet<String>, base: &HashSet<String>| removals.len() > SAFE_REMOVALS && removals.len() * 2 > base.len();
    let Some(remote) = remote else {
        let Some(base) = base else { return Plan::default() };
        let remove_remote = minus(base, local);
        let held = if too_many(&remove_remote, base) { remove_remote.clone() } else { HashSet::new() };
        return Plan { add_remote: minus(local, base), remove_remote: minus(&remove_remote, &held), held, ..Plan::default() };
    };
    let Some(base) = base else {
        return Plan { add_local: minus(remote, local), add_remote: minus(local, remote), ..Plan::default() };
    };
    let mut remove_local = and(&minus(local, remote), base);
    let mut remove_remote = and(&minus(remote, local), base);
    let mut held = HashSet::new();
    if too_many(&remove_local, base) {
        held.extend(std::mem::take(&mut remove_local));
    }
    if too_many(&remove_remote, base) {
        held.extend(std::mem::take(&mut remove_remote));
    }
    Plan { add_local: minus(&minus(remote, local), base), remove_local, add_remote: minus(&minus(local, remote), base), remove_remote, held }
}

/// The base after the sync: what's now on both sides, plus what's still to remove from the account (a removal that
/// failed, or put aside: tried again) and the removals here put aside.
fn next_base(
    local: &HashSet<String>,
    remote: Option<&HashSet<String>>,
    base: Option<&HashSet<String>>,
    plan: &Plan,
    added: &HashSet<String>,
    removed: &HashSet<String>,
) -> HashSet<String> {
    let pending: HashSet<String> = plan.remove_remote.difference(removed).cloned().collect();
    let Some(remote) = remote else {
        let mut next: HashSet<String> = base.cloned().unwrap_or_default().union(added).cloned().collect();
        next.retain(|k| !removed.contains(k));
        return next.union(&pending).chain(plan.held.iter()).cloned().collect();
    };
    let local_now: HashSet<String> = local.union(&plan.add_local).filter(|k| !plan.remove_local.contains(*k)).cloned().collect();
    let remote_now: HashSet<String> = remote.union(added).filter(|k| !removed.contains(*k)).cloned().collect();
    local_now.intersection(&remote_now).chain(pending.iter()).chain(plan.held.iter()).cloned().collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn s(keys: &[&str]) -> HashSet<String> {
        keys.iter().map(|k| k.to_string()).collect()
    }

    #[test]
    fn first_sync_merges() {
        let p = plan(&s(&["a", "b"]), Some(&s(&["b", "c"])), None);
        assert_eq!(p.add_local, s(&["c"]));
        assert_eq!(p.add_remote, s(&["a"]));
        assert!(p.remove_local.is_empty() && p.remove_remote.is_empty());
    }

    #[test]
    fn removals_follow_the_base() {
        // "a" removed here, "c" removed on the account, "d" added here, "e" added there
        let p = plan(&s(&["b", "c", "d"]), Some(&s(&["a", "b", "e"])), Some(&s(&["a", "b", "c"])));
        assert_eq!(p.remove_remote, s(&["a"]));
        assert_eq!(p.remove_local, s(&["c"]));
        assert_eq!(p.add_remote, s(&["d"]));
        assert_eq!(p.add_local, s(&["e"]));
        let next = next_base(&s(&["b", "c", "d"]), Some(&s(&["a", "b", "e"])), Some(&s(&["a", "b", "c"])), &p, &s(&["d"]), &s(&["a"]));
        assert_eq!(next, s(&["b", "d", "e"]));
    }

    #[test]
    fn safety_holds_mass_removals() {
        let base: HashSet<String> = (0..10).map(|i| i.to_string()).collect();
        let p = plan(&HashSet::new(), Some(&base), Some(&base));
        assert!(p.remove_local.is_empty());
        assert_eq!(p.held.len(), 10);
        let push = plan(&HashSet::new(), None, Some(&base));
        assert!(push.remove_remote.is_empty());
    }

    #[test]
    fn a_playlist_takes_the_accounts_order() {
        let track = |id: &str| Track { id: id.into(), title: id.into(), ..Track::default() };
        let l = |keys: &str| keys.chars().map(|c| c.to_string()).collect::<Vec<_>>();
        let ids = |items: &[Track]| items.iter().map(|t| t.id.clone()).collect::<String>();
        let list = |keys: &str| l(keys).iter().map(|k| track(k)).collect::<Vec<_>>();
        let mut items = list("abc");
        arrange(&mut items, &l("abc"), &l("xcab"), list("x"));
        assert_eq!(ids(&items), "xcab");
        // Moved here during the sync: kept, with the new song; one added meanwhile isn't lost, a removed one stays out
        let mut items = list("nba");
        arrange(&mut items, &l("abc"), &l("xcab"), list("x"));
        assert_eq!(ids(&items), "xnba");
    }

    #[test]
    fn signature() {
        assert_eq!(authorization("abc", "https://music.youtube.com", 1700000000), format!("SAPISIDHASH 1700000000_{}", sha1_smol::Sha1::from("1700000000 abc https://music.youtube.com").digest()));
    }
}

#[cfg(test)]
mod identities {
    use super::*;

    #[test]
    fn reads_a_playlist_shelf() {
        let run = |text: &str, browse: Option<&str>| match browse {
            Some(id) => json!({ "text": text, "navigationEndpoint": { "browseEndpoint": { "browseId": id } } }),
            None => json!({ "text": text }),
        };
        let column = |runs: Vec<Value>| json!({ "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": runs } } });
        let item = json!({ "musicResponsiveListItemRenderer": {
            "flexColumns": [
                column(vec![json!({ "text": "Song", "navigationEndpoint": { "watchEndpoint": { "videoId": "abc",
                    "watchEndpointMusicSupportedConfigs": { "watchEndpointMusicConfig": { "musicVideoType": "MUSIC_VIDEO_TYPE_ATV" } } } } })]),
                column(vec![run("Ann", Some("UC1")), run(" & ", None), run("Bo", Some("UC2"))]),
                column(vec![run("Disc", Some("MPREb_9"))]),
            ],
            "playlistItemData": { "videoId": "abc", "playlistSetVideoId": "P1" },
            "fixedColumns": [{ "musicResponsiveListItemFixedColumnRenderer": { "text": { "runs": [{ "text": "3:45" }] } } }],
        } });
        let root = json!({ "contents": { "musicPlaylistShelfRenderer": { "contents": [item,
            { "continuationItemRenderer": { "continuationEndpoint": { "continuationCommand": { "token": "next" } } } }] } } });
        let (songs, token) = shelf(&root);
        assert_eq!(token.as_deref(), Some("next"));
        let (song, place) = &songs[0];
        assert_eq!(place.as_deref(), Some("P1"));
        assert_eq!((song.id.as_str(), song.title.as_str(), song.artists.as_str()), ("abc", "Song", "Ann & Bo"));
        assert_eq!((song.album.as_deref(), song.album_id.as_deref(), song.artist_id.as_deref()), (Some("Disc"), Some("MPREb_9"), Some("UC1")));
        assert_eq!(song.duration, Some(225));
        assert_eq!(seconds("1:02:03"), Some(3723));
        assert_eq!(seconds("Album"), None);
    }

    #[test]
    fn reads_the_switcher() {
        let item = |name: &str, n: u32, datasync: &str, selected: bool| {
            json!({ "accountItem": {
                "accountName": { "simpleText": name }, "accountByline": { "simpleText": "a@b.c" }, "isSelected": selected,
                "accountPhoto": { "thumbnails": [{ "url": "https://yt3.ggpht.com/x=s88" }] },
                "serviceEndpoint": { "selectActiveIdentityEndpoint": { "supportedTokens": [
                    { "accountSigninToken": { "signinUrl": format!("/signin?action_handle_signin=true&authuser={n}&next=%2F") } },
                    { "datasyncIdToken": { "datasyncIdToken": datasync } } ] } } } })
        };
        let root = json!({ "data": { "actions": [{ "sections": [item("Mia", 0, "g1||", true), item("Brand", 0, "p9||g1", false), item("Neko", 2, "g3||", false)] }] } });
        let found = parse_identities(&root);
        assert_eq!(found.len(), 3);
        assert_eq!(found[0].who(), Who { auth_user: "0".into(), page_id: None });
        assert_eq!(found[1].who(), Who { auth_user: "0".into(), page_id: Some("p9".into()) });
        assert_eq!(found[2].who(), Who { auth_user: "2".into(), page_id: None });
        assert!(found[0].selected && !found[2].selected);
        assert_eq!(found[2].byline.as_deref(), Some("a@b.c"));
    }
}

/// On the real account of `<data>/account.json` (run by hand, in a copy of the data folder).
#[cfg(test)]
mod on_account {
    use super::*;

    /// Changes nothing: every song of the playlists has its place's id, here and on YouTube's own page.
    #[tokio::test]
    #[ignore]
    async fn places_are_read() {
        let saved = Saved::load().expect("no account.json");
        let music = Music::new().unwrap();
        music.sign_in(saved.source, saved.account).await.unwrap().expect("signed out");
        for id in music.own_playlists().await.unwrap().keys().take(4) {
            let entries = music.playlist_entries(id).await.unwrap();
            let web = music.signed("browse", json!({ "browseId": format!("VL{id}") }), false).await.unwrap().to_string();
            println!("{} songs, {} places; web page: {} cards, {} places", entries.len(), entries.iter().filter(|e| e.1.is_some()).count(), web.matches("lockupViewModel\":").count() + web.matches("playlistVideoRenderer\":").count(), web.matches("\"setVideoId\"").count());
        }
    }

    /// Makes a private playlist, adds a song and moves it on top, moves the others, then deletes the playlist.
    #[tokio::test]
    #[ignore]
    async fn a_test_playlist_is_reordered() {
        let saved = Saved::load().expect("no account.json");
        let music = Music::new().unwrap();
        music.sign_in(saved.source, saved.account).await.unwrap().expect("signed out");
        let ids: Vec<String> = ["jNQXAC9IVRw", "aqz-KE-bpKQ", "LXb3EKWsInQ", "eRsGyueVLvQ"].map(String::from).to_vec();
        let list = music.create_playlist("MikeTune test", &ids[..3]).await.unwrap();
        let steps = async {
            // YouTube shows a new playlist empty at first
            let mut places: HashMap<String, String> = HashMap::new();
            for _ in 0..10 {
                tokio::time::sleep(Duration::from_secs(2)).await;
                places = music.playlist_entries(&list).await?.into_iter().filter_map(|(t, p)| Some((t.id, p?))).collect();
                if places.len() == 3 {
                    break;
                }
            }
            let place = music.append(&list, &ids[3]).await?;
            println!("read {} places, new one: {}", places.len(), place.is_some());
            places.extend(place.map(|p| (ids[3].clone(), p)));
            let wanted: Vec<String> = [3, 2, 0, 1].iter().map(|&i| ids[i].clone()).collect();
            let said = music.reorder(&list, ids.clone(), &wanted, &places).await;
            tokio::time::sleep(Duration::from_secs(3)).await;
            let read: Vec<String> = music.playlist_entries(&list).await?.into_iter().map(|(t, _)| t.id).collect();
            Ok::<_, String>((wanted, said, read))
        }
        .await;
        music.delete_playlist(&list).await.expect("the test playlist is still on the account");
        let (wanted, said, read) = steps.unwrap();
        assert_eq!(said, wanted);
        assert_eq!(read, wanted);
    }
}
