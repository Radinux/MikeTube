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

use serde_json::{Value, json};

use crate::innertube;
pub(crate) use crate::library::Album;
use crate::library::Playlist;
use crate::music::{Music, Track, large, sized};
use crate::order;

pub(crate) const MUSIC_ORIGIN: &str = "https://music.youtube.com";
const WEB_ORIGIN: &str = "https://www.youtube.com";
const WEB_VERSION: &str = "2.20251201.01.00";
/// Any video, to ask for the "Save to…" window (the list of the account's playlists).
const ANY_VIDEO: &str = "jNQXAC9IVRw";
/// Videos added to a playlist per request.
pub(crate) const CHUNK: usize = 50;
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
    /// The channel's banner ([`Music::banner`]).
    pub banner: Option<String>,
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
            profile: Profile { name: text("name").unwrap_or_default(), handle: text("handle"), avatar: text("avatar"), banner: text("banner") },
            account: text("account").unwrap_or_default(),
            accounts: Vec::new(),
        })
    }

    pub fn store(&self) {
        let o = json!({ "source": self.source, "name": self.profile.name, "handle": self.profile.handle, "avatar": self.profile.avatar, "banner": self.profile.banner, "account": self.account });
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
        crate::listens::forget();
        let _ = std::fs::remove_file(data_file("account.json"));
        let _ = std::fs::remove_file(data_file("account_sync.json"));
    }
}

/// The sync's memory forgotten (the library was emptied): the next sync is a first one, a merge that brings the
/// account's lists back instead of reading the empty library as "everything was removed".
pub fn forget_sync() {
    crate::listens::forget();
    let _ = std::fs::remove_file(data_file("account_sync.json"));
}

/// No change is sent (to look at a real account without touching it).
#[cfg(test)]
pub(crate) static READ_ONLY: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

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

pub(crate) fn sapisid(jar: &BTreeMap<String, String>) -> Option<&String> {
    jar.get("SAPISID").or_else(|| jar.get("__Secure-3PAPISID"))
}

/// `SAPISIDHASH <time>_<sha1("time SAPISID origin")>`.
pub(crate) fn authorization(sapisid: &str, origin: &str, seconds: u64) -> String {
    format!("SAPISIDHASH {seconds}_{}", sha1_smol::Sha1::from(format!("{seconds} {sapisid} {origin}")).digest())
}

/// Why a call to the account failed.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) enum Fault {
    /// No network, or YouTube busy: worth trying again later.
    Offline(String),
    SignedOut,
    /// YouTube doesn't want this one thing.
    Refused(String),
}

impl From<Fault> for String {
    fn from(fault: Fault) -> String {
        match fault {
            Fault::Offline(e) | Fault::Refused(e) => e,
            Fault::SignedOut => SIGNED_OUT.to_string(),
        }
    }
}

fn refused(e: impl ToString) -> Fault {
    Fault::Refused(e.to_string())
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
        let mut profile = parse_profile(&menu).ok_or(SIGNED_OUT)?;
        // The banner of last time, until it's read again
        profile.banner = Saved::load().filter(|s| s.profile.handle == profile.handle).and_then(|s| s.profile.banner);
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
        let id = menu["responseContext"]["mainAppWebResponseContext"]["datasyncId"].as_str().or(chosen.map(|a| a.datasync.as_str()));
        crate::nearby::set_account(id);
        let saved = Saved { source, profile, account: chosen.map(|a| a.datasync.clone()).unwrap_or_default(), accounts };
        saved.store();
        Ok(saved)
    }

    /// The banner of the account's channel (`Ok(None)`: it has none).
    pub async fn banner(&self, handle: String) -> Result<Option<String>, String> {
        let at = if handle.starts_with('@') { handle } else { format!("@{handle}") };
        let target = self.rp.query().resolve_url(format!("{WEB_ORIGIN}/{at}"), false).await.map_err(|e| e.to_string())?;
        let rustypipe::model::UrlTarget::Channel { id } = target else { return Ok(None) };
        let channel = self.rp.query().channel_videos(id).await.map_err(|e| e.to_string())?;
        Ok(channel.banner.into_iter().max_by_key(|b| b.width).map(|b| b.url))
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
        crate::nearby::set_account(None);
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
    /// A read that fails (the network, YouTube busy) is tried again, twice at most; not a change, which may have gone
    /// through. One refusal of the cookies isn't enough to be signed out: they may just have been renewed.
    pub(crate) async fn signed(&self, endpoint: &str, body: Value, music: bool) -> Result<Value, Fault> {
        let read = endpoint.split('?').next() == Some("browse") || endpoint == "playlist/get_add_to_playlist";
        let mut tries = 0;
        loop {
            let result = self.signed_once(endpoint, body.clone(), music).await;
            let again = match &result {
                Err(Fault::Offline(_)) => read && tries < 2,
                Err(Fault::SignedOut) => tries < 1 && self.jar.read().is_ok_and(|j| sapisid(&j).is_some()),
                _ => false,
            };
            if !again {
                // A change went through: the other devices nearby are told
                let quiet = read || endpoint == "player" || endpoint.starts_with("account/");
                if result.is_ok() && !quiet {
                    crate::nearby::changed(crate::nearby::LISTS);
                }
                return result;
            }
            tries += 1;
            tokio::time::sleep(Duration::from_millis(600 * tries)).await;
        }
    }

    async fn signed_once(&self, endpoint: &str, mut body: Value, music: bool) -> Result<Value, Fault> {
        #[cfg(test)]
        if READ_ONLY.load(std::sync::atomic::Ordering::Relaxed) && !(endpoint.split('?').next() == Some("browse") || endpoint.contains("/get_") || endpoint.starts_with("account/")) {
            println!("not sent: {endpoint}");
            return Err(refused("read only"));
        }
        let who = self.who.read().map_err(refused)?.clone();
        let (header, sapisid) = {
            let jar = self.jar.read().map_err(refused)?;
            let sapisid = sapisid(&jar).cloned().ok_or(Fault::SignedOut)?;
            (jar.iter().map(|(k, v)| format!("{k}={v}")).collect::<Vec<_>>().join("; "), sapisid)
        };
        let origin = if music { MUSIC_ORIGIN } else { WEB_ORIGIN };
        let (hl, gl) = innertube::locale();
        let (name, version, number) = if music { ("WEB_REMIX", innertube::MUSIC_VERSION, "67") } else { ("WEB", WEB_VERSION, "1") };
        body["context"] = json!({ "client": { "clientName": name, "clientVersion": version, "hl": hl, "gl": gl } });
        let seconds = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0);
        let mut request = self
            .http
            .post(format!("{}/youtubei/v1/{endpoint}{}prettyPrint=false", self.server.as_deref().unwrap_or(origin), if endpoint.contains('?') { '&' } else { '?' }))
            .timeout(Duration::from_secs(30))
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
            .map_err(|e| Fault::Offline(e.to_string()))?;
        self.refresh(response.headers().get_all("set-cookie").iter().filter_map(|h| h.to_str().ok()));
        let status = response.status();
        match status.as_u16() {
            401 => return Err(Fault::SignedOut),
            429 | 500.. => return Err(Fault::Offline(format!("YouTube: {status}"))),
            _ if !status.is_success() => return Err(Fault::Refused(format!("YouTube: {status}"))),
            _ => {}
        }
        serde_json::from_slice(&response.bytes().await.map_err(|e| Fault::Offline(e.to_string()))?).map_err(refused)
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

    // ---- What's read from the account (as the Android app does: rustypipe 0.11 can't read the page of a playlist the
    // account made any more)

    /// A playlist's page and its next ones (`LM`: the liked songs).
    pub(crate) async fn playlist_page(&self, id: &str) -> Result<Page, Fault> {
        let mut root = self.signed("browse", json!({ "browseId": format!("VL{id}") }), true).await?;
        let mut page = Page::default();
        for i in 0..MAX_PAGES {
            let (songs, hidden, next) = shelf(&root);
            // (a next page without any list isn't the end: something went wrong)
            if i > 0 && next.is_none() && songs.is_empty() && hidden.is_empty() {
                break;
            }
            page.entries.extend(songs);
            page.hidden.extend(hidden);
            let Some(token) = next else {
                page.complete = true;
                break;
            };
            if page.entries.len() >= MAX_ITEMS {
                break;
            }
            root = self.signed("browse", json!({ "continuation": token }), true).await?;
        }
        page.clean();
        Ok(page)
    }

    /// The albums saved in the account's library, and whether all of them were read.
    pub(crate) async fn saved_albums(&self) -> Result<(Vec<Album>, bool), Fault> {
        let mut root = self.signed("browse", json!({ "browseId": "FEmusic_liked_albums" }), true).await?;
        let mut out: Vec<Album> = Vec::new();
        let mut seen = HashSet::new();
        for _ in 0..MAX_PAGES {
            let (albums, next) = album_grid(&root);
            let (empty, complete) = (albums.is_empty(), next.is_none());
            out.extend(albums);
            let Some(token) = next.filter(|_| !empty) else {
                out.retain(|a| seen.insert(a.id.clone()));
                return Ok((out, complete));
            };
            // (this older kind of next page is asked in the address too)
            root = self.signed(&format!("browse?ctoken={token}&continuation={token}&type=next"), json!({ "continuation": token }), true).await?;
        }
        Ok((out, false))
    }

    /// The account's own playlists (id → name), without Watch later, Liked videos and Liked music.
    pub(crate) async fn own_playlists(&self) -> Result<BTreeMap<String, String>, Fault> {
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
        Ok((self.playlist_page("LM").await?.entries.len(), self.own_playlists().await?.len(), self.saved_albums().await?.0.len()))
    }

    // ---- What's changed on the account

    pub(crate) async fn like(&self, target: Value, on: bool) -> Result<(), Fault> {
        self.signed(if on { "like/like" } else { "like/removelike" }, json!({ "target": target }), true).await.map(|_| ())
    }

    /// An album is saved by liking its playlist (`OLAK5uy_…`).
    pub(crate) async fn save_album(&self, album: &Album, on: bool) -> Result<(), Fault> {
        let from_url = album.url.split("list=").nth(1).map(|id| id.split('&').next().unwrap_or(id).to_string());
        let playlist = match from_url {
            Some(id) => id,
            None => {
                let id = album.id.as_deref().ok_or_else(|| refused("album without id"))?;
                self.query().music_album(id).await.map_err(refused)?.playlist_id.ok_or_else(|| refused("album without playlist"))?
            }
        };
        self.like(json!({ "playlistId": playlist }), on).await
    }

    /// At most [`CHUNK`] songs.
    pub(crate) async fn create_playlist(&self, name: &str, ids: &[String]) -> Result<String, Fault> {
        let root = self.signed("playlist/create", json!({ "title": name, "privacyStatus": "PRIVATE", "videoIds": ids }), false).await?;
        root["playlistId"].as_str().filter(|s| !s.is_empty()).map(str::to_string).ok_or_else(|| refused("playlist not created"))
    }

    pub(crate) async fn delete_playlist(&self, id: &str) -> Result<(), Fault> {
        self.signed("playlist/delete", json!({ "playlistId": id }), false).await.map(|_| ())
    }

    pub(crate) async fn rename_playlist(&self, id: &str, name: &str) -> Result<(), Fault> {
        self.edited(id, vec![json!({ "action": "ACTION_SET_PLAYLIST_NAME", "playlistName": name })]).await.map(|_| ())
    }

    pub(crate) async fn remove_from_playlist(&self, id: &str, videos: &[String]) -> Result<(), Fault> {
        self.edited(id, videos.iter().map(|v| json!({ "action": "ACTION_REMOVE_VIDEO_BY_VIDEO_ID", "removedVideoId": v })).collect()).await.map(|_| ())
    }

    /// Adds songs at the end, YouTube's way (at most [`CHUNK`]). Gives their places' ids, as far as YouTube tells.
    pub(crate) async fn append(&self, id: &str, videos: &[String]) -> Result<HashMap<String, String>, Fault> {
        let root = self.edited(id, videos.iter().map(|v| json!({ "action": "ACTION_ADD_VIDEO", "addedVideoId": v })).collect()).await?;
        let mut results = Vec::new();
        innertube::find_all(&root, "playlistEditVideoAddedResultData", &mut results);
        let place = |r: &Value| r["setVideoId"].as_str().filter(|p| !p.is_empty()).map(str::to_string);
        if let ([video], [result]) = (videos, &results[..]) {
            return Ok(place(result).map(|p| (video.clone(), p)).into_iter().collect());
        }
        Ok(results.into_iter().filter_map(|r| Some((r["videoId"].as_str()?.to_string(), place(r)?))).collect())
    }

    /// Moves songs (each one before another, `None`: at the end), by their places' ids.
    pub(crate) async fn move_in_playlist(&self, id: &str, moves: &[(String, Option<String>)], places: &HashMap<String, String>) -> Result<(), Fault> {
        let actions = moves
            .iter()
            .map(|(key, before)| {
                let mut action = json!({ "action": "ACTION_MOVE_VIDEO_BEFORE", "setVideoId": places[key] });
                if let Some(before) = before {
                    action["movedSetVideoIdSuccessor"] = json!(places[before]);
                }
                action
            })
            .collect();
        self.edited(id, actions).await.map(|_| ())
    }

    async fn edited(&self, id: &str, actions: Vec<Value>) -> Result<Value, Fault> {
        let root = self.signed("browse/edit_playlist", json!({ "playlistId": id, "actions": actions }), false).await?;
        if root["status"].as_str() == Some("STATUS_FAILED") {
            return Err(Fault::Refused(format!("playlist {id}: refused")));
        }
        Ok(root)
    }
}

/// A song, and its place's id in the playlist (`setVideoId`, needed to move it).
pub(crate) type Entry = (Track, Option<String>);

/// A list of songs of the account, as read.
#[derive(Debug, Clone, Default)]
pub(crate) struct Page {
    pub(crate) entries: Vec<Entry>,
    /// Rows whose song can't be read (no longer available): still in the list.
    pub(crate) hidden: HashSet<String>,
    /// Read to its end.
    pub(crate) complete: bool,
}

impl Page {
    pub(crate) fn keys(&self) -> HashSet<String> {
        self.entries.iter().map(|(t, _)| t.id.clone()).collect()
    }

    pub(crate) fn tracks(self) -> Vec<Track> {
        self.entries.into_iter().map(|(t, _)| t).collect()
    }

    /// Whether more than `sure` songs that both sides had are missing.
    pub(crate) fn lacks(&self, local: &HashSet<String>, base: Option<&HashSet<String>>, sure: usize) -> bool {
        let keys = self.keys();
        base.is_some_and(|base| local.iter().filter(|k| base.contains(*k) && !keys.contains(*k)).count() > sure)
    }

    /// Two readings of the same list: what either saw is in it.
    pub(crate) fn with(mut self, other: Page) -> Page {
        self.entries.extend(other.entries);
        self.hidden.extend(other.hidden);
        self.complete &= other.complete;
        self.clean();
        self
    }

    fn clean(&mut self) {
        let mut seen = HashSet::new();
        self.entries.retain(|(t, _)| seen.insert(t.id.clone()));
        self.hidden.retain(|k| !seen.contains(k));
    }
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

pub(crate) fn sync_file() -> PathBuf {
    data_file("account_sync.json")
}

pub(crate) fn now_ms() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0)
}

pub(crate) fn trim(list: &mut Vec<String>) {
    let mut seen = HashSet::new();
    list.retain(|id| seen.insert(id.clone()));
    if list.len() > MAX_ERASED {
        list.drain(..list.len() - MAX_ERASED);
    }
}

pub(crate) async fn pause() {
    tokio::time::sleep(Duration::from_millis(150)).await;
}

pub(crate) fn set(keys: &[String]) -> HashSet<String> {
    keys.iter().cloned().collect()
}

/// The YouTube ids of songs (11 characters: not local files).
pub(crate) fn video_ids(items: &[Track]) -> Vec<String> {
    items.iter().map(|t| t.id.clone()).filter(|id| id.len() == 11).collect()
}

/// The account's photo at 512 pixels ("…=s88-c-k…").
fn photo(url: &str) -> String {
    let Some(start) = url.rfind("=s") else { return large(url) };
    let rest = url[start + 2..].trim_start_matches(|c: char| c.is_ascii_digit());
    if rest.len() == url.len() - start - 2 || !(rest.is_empty() || rest.starts_with('-')) { url.to_string() } else { format!("{}=s512{rest}", &url[..start]) }
}

/// A playlist of music: at least a quarter of official songs.
pub(crate) fn musical(items: &[Track]) -> bool {
    !items.is_empty() && items.iter().filter(|t| t.music_type.is_some()).count() * 4 >= items.len()
}

/// The songs of a playlist page (`musicPlaylistShelfRenderer`) or of its next page
/// (`musicPlaylistShelfContinuation`, `appendContinuationItemsAction`), and the token of the page after. Only the
/// shelf's own: the page's other continuation is the suggestions under it.
fn shelf(root: &Value) -> (Vec<Entry>, Vec<String>, Option<String>) {
    let shelf = innertube::find(root, "musicPlaylistShelfRenderer").or_else(|| innertube::find(root, "musicPlaylistShelfContinuation"));
    let items: Vec<&Value> = match shelf {
        Some(shelf) => shelf["contents"].as_array().map(|a| a.iter().collect()).unwrap_or_default(),
        None => innertube::find(root, "appendContinuationItemsAction").and_then(|a| a["continuationItems"].as_array()).map(|a| a.iter().collect()).unwrap_or_default(),
    };
    let entry = |item: &Value| Some((song(item)?, item["playlistItemData"]["playlistSetVideoId"].as_str().map(str::to_string)));
    let songs = items.iter().filter_map(|i| entry(&i["musicResponsiveListItemRenderer"])).collect();
    let hidden = items
        .iter()
        .map(|i| &i["musicResponsiveListItemRenderer"])
        .filter(|i| song(i).is_none())
        .filter_map(|i| i["playlistItemData"]["videoId"].as_str().map(str::to_string))
        .collect();
    let token = items
        .iter()
        .find_map(|i| i["continuationItemRenderer"]["continuationEndpoint"]["continuationCommand"]["token"].as_str())
        .or_else(|| shelf.and_then(|s| s["continuations"][0]["nextContinuationData"]["continuation"].as_str()))
        .map(str::to_string);
    (songs, hidden, token)
}

/// The albums of a library page (`musicTwoRowItemRenderer` cards) or of its next page, and the token of the page after.
fn album_grid(root: &Value) -> (Vec<Album>, Option<String>) {
    let grid = innertube::find(root, "gridRenderer").or_else(|| innertube::find(root, "gridContinuation"));
    let Some(grid) = grid else { return (Vec::new(), None) };
    let mut cards = Vec::new();
    innertube::find_all(grid, "musicTwoRowItemRenderer", &mut cards);
    let browse = |run: &Value| run["navigationEndpoint"]["browseEndpoint"]["browseId"].as_str().map(str::to_string);
    let albums = cards
        .into_iter()
        .filter_map(|card| {
            let id = browse(card).filter(|id| id.starts_with("MPREb_"))?;
            let artists: Vec<&Value> = card["subtitle"]["runs"].as_array().into_iter().flatten().filter(|r| browse(r).is_some_and(|b| b.starts_with("UC"))).collect();
            let mut watch = Vec::new();
            innertube::find_all(card, "watchPlaylistEndpoint", &mut watch);
            let playlist = watch.iter().filter_map(|w| w["playlistId"].as_str()).find(|p| p.starts_with("OLAK"));
            let picture = card["thumbnailRenderer"]["musicThumbnailRenderer"]["thumbnail"]["thumbnails"].as_array().and_then(|t| t.last()).and_then(|t| t["url"].as_str());
            Some(Album {
                title: innertube::text(&card["title"])?,
                artist: artists.iter().filter_map(|r| r["text"].as_str()).collect::<Vec<_>>().join(", "),
                thumbnail: picture.map(|u| sized(u, 544)),
                url: playlist.map_or_else(|| format!("{MUSIC_ORIGIN}/browse/{id}"), |p| format!("{WEB_ORIGIN}/playlist?list={p}")),
                artist_id: artists.first().and_then(|r| browse(r)),
                id: Some(id),
            })
        })
        .collect();
    let token = grid["continuations"][0]["nextContinuationData"]["continuation"].as_str().map(str::to_string);
    (albums, token)
}

/// A song of a YouTube Music list (`musicResponsiveListItemRenderer`), as `YTMusicParser.song` reads it: the title
/// (and the video id) in the first column, the artists, album and length in the others.
pub(crate) fn song(item: &Value) -> Option<Track> {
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
    let avatar = header["accountPhoto"]["thumbnails"].as_array().and_then(|t| t.last()).and_then(|t| t["url"].as_str()).map(photo);
    Some(Profile { name, handle: innertube::text(&header["channelHandle"]), avatar, banner: None })
}

/// The three-way comparison of a list.
#[derive(Debug, Default, PartialEq, Eq)]
pub(crate) struct Plan {
    pub(crate) add_local: HashSet<String>,
    pub(crate) remove_local: HashSet<String>,
    pub(crate) add_remote: HashSet<String>,
    pub(crate) remove_remote: HashSet<String>,
    /// Removals put aside by the safety (more than half of the list).
    pub(crate) held: HashSet<String>,
}

/// `remote`: `None` when not read (only sending); `base`: `None` when never synced.
pub(crate) fn plan(local: &HashSet<String>, remote: Option<&HashSet<String>>, base: Option<&HashSet<String>>) -> Plan {
    let minus = |a: &HashSet<String>, b: &HashSet<String>| -> HashSet<String> { a.difference(b).cloned().collect() };
    let and = |a: &HashSet<String>, b: &HashSet<String>| -> HashSet<String> { a.intersection(b).cloned().collect() };
    // Only a side that is suddenly empty is doubted (a file or a page badly read): most of a list may really be removed.
    // (Removals seen on the account were read twice, or by two syncs, before coming here.)
    let emptied = |side: &HashSet<String>, base: &HashSet<String>| side.is_empty() && base.len() > SAFE_REMOVALS;
    let Some(remote) = remote else {
        let Some(base) = base else { return Plan::default() };
        let remove_remote = minus(base, local);
        let held = if emptied(local, base) { remove_remote.clone() } else { HashSet::new() };
        return Plan { add_remote: minus(local, base), remove_remote: minus(&remove_remote, &held), held, ..Plan::default() };
    };
    let Some(base) = base else {
        return Plan { add_local: minus(remote, local), add_remote: minus(local, remote), ..Plan::default() };
    };
    let mut remove_local = and(&minus(local, remote), base);
    let mut remove_remote = and(&minus(remote, local), base);
    let mut held = HashSet::new();
    if emptied(remote, base) {
        held.extend(std::mem::take(&mut remove_local));
    }
    if emptied(local, base) {
        held.extend(std::mem::take(&mut remove_remote));
    }
    Plan { add_local: minus(&minus(remote, local), base), remove_local, add_remote: minus(&minus(local, remote), base), remove_remote, held }
}

/// A list never synced from here, though most of its songs are already in the account's: an old copy (another device's,
/// or from before signing out). The account's list wins. Merging them brought back what had been removed since, on every
/// device.
pub(crate) fn follow(plan: &mut Plan, local: &HashSet<String>, there: &HashSet<String>) {
    if local.intersection(there).count() * 2 > local.len() {
        plan.remove_local = std::mem::take(&mut plan.add_remote);
    }
}

/// The base after the sync: what's now on both sides, plus what's still to remove from the account (a removal that
/// failed, or put aside: tried again) and the removals here put aside.
pub(crate) fn next_base(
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
    fn the_photo_is_large() {
        assert_eq!(photo("https://yt3.ggpht.com/ytc/abc=s88-c-k-no-rj"), "https://yt3.ggpht.com/ytc/abc=s512-c-k-no-rj");
        assert_eq!(photo("https://yt3.ggpht.com/abc=s108"), "https://yt3.ggpht.com/abc=s512");
        assert_eq!(photo("https://example.com/a=small.jpg"), "https://example.com/a=small.jpg");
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
        let (songs, _, token) = shelf(&root);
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
    /// The id the devices nearby recognize each other by (`XDG_DATA_HOME`: a copy of `account.json`; nothing is changed, nothing printed).
    #[tokio::test]
    #[ignore = "network, a real account"]
    async fn the_answers_say_which_account() {
        let saved = Saved::load().expect("no account.json");
        let music = Music::new().unwrap();
        let signed = music.sign_in(saved.source, saved.account).await.unwrap().expect("signed out");
        let answer = music.signed("account/account_menu", json!({}), false).await.unwrap();
        let id = answer["responseContext"]["mainAppWebResponseContext"]["datasyncId"].as_str().unwrap_or_default();
        println!("the picked account: {}", id == signed.account);
        assert!(!id.is_empty() && id == signed.account);
    }

    #[tokio::test]
    #[ignore]
    async fn places_are_read() {
        let saved = Saved::load().expect("no account.json");
        let music = Music::new().unwrap();
        music.sign_in(saved.source, saved.account).await.unwrap().expect("signed out");
        for id in music.own_playlists().await.unwrap().keys().take(4) {
            let entries = music.playlist_page(id).await.unwrap().entries;
            let web = music.signed("browse", json!({ "browseId": format!("VL{id}") }), false).await.unwrap().to_string();
            println!("{} songs, {} places; web page: {} cards, {} places", entries.len(), entries.iter().filter(|e| e.1.is_some()).count(), web.matches("lockupViewModel\":").count() + web.matches("playlistVideoRenderer\":").count(), web.matches("\"setVideoId\"").count());
        }
    }

    /// Sends one listen (`MIKETUNE_LISTEN`: a song's id) to the real account, then looks for it on top of the history.
    #[tokio::test]
    #[ignore]
    async fn a_listen_reaches_the_history() {
        let saved = Saved::load().expect("no account.json");
        let music = Music::new().unwrap();
        music.sign_in(saved.source, saved.account).await.unwrap().expect("signed out");
        println!("before: {} songs", music.sync_listens(HashMap::new()).await.unwrap().len());
        let id = std::env::var("MIKETUNE_LISTEN").expect("which song?");
        crate::listens::heard(&id);
        music.send_listens().await.unwrap();
        for _ in 0..8 {
            tokio::time::sleep(Duration::from_secs(4)).await;
            let new = music.sync_listens(HashMap::new()).await.unwrap();
            println!("new: {}, it's there: {}", new.len(), new.iter().any(|(t, _)| t.id == id));
            if new.iter().any(|(t, _)| t.id == id) {
                return;
            }
        }
        panic!("never seen");
    }

    /// On the network: a public channel's banner.
    #[tokio::test]
    #[ignore]
    async fn a_banner_is_found() {
        let banner = Music::new().unwrap().banner("@YouTube".into()).await.unwrap();
        println!("{banner:?}");
        assert!(banner.is_some_and(|url| url.starts_with("https://")));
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
                places = music.playlist_page(&list).await?.entries.into_iter().filter_map(|(t, p)| Some((t.id, p?))).collect();
                if places.len() == 3 {
                    break;
                }
            }
            let place = music.append(&list, &ids[3..]).await?;
            println!("read {} places, new one: {}", places.len(), place.len());
            places.extend(place);
            let wanted: Vec<String> = [3, 2, 0, 1].iter().map(|&i| ids[i].clone()).collect();
            music.move_in_playlist(&list, &order::moves(&ids, &wanted), &places).await?;
            tokio::time::sleep(Duration::from_secs(3)).await;
            let read: Vec<String> = music.playlist_page(&list).await?.entries.into_iter().map(|(t, _)| t.id).collect();
            Ok::<_, String>((wanted, read))
        }
        .await;
        music.delete_playlist(&list).await.expect("the test playlist is still on the account");
        let (wanted, read) = steps.unwrap();
        assert_eq!(read, wanted);
    }
}
