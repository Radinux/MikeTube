//! The sync against a simulated account: a small server that answers like YouTube, late or badly when asked to.

use std::io::{BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use super::*;
use crate::Library;
use crate::music::Track;

type Songs = Vec<(String, String)>;

#[derive(Default, Clone)]
struct Lists {
    /// Id, name, songs (with their places' ids).
    playlists: Vec<(String, String, Songs)>,
    /// The latest first.
    likes: Vec<String>,
}

#[derive(Default)]
struct Server {
    now: Lists,
    /// What the reads show instead of `now`.
    stale: Option<Lists>,
    /// Songs at the end that the reads leave out, without saying so.
    cut: usize,
    down: bool,
    /// Answers 503 once this many changes went through.
    down_after: Option<usize>,
    signed_out_once: bool,
    refused: HashSet<String>,
    untitled: HashSet<String>,
    delay: u64,
    places: usize,
    writes: usize,
    requests: usize,
}

impl Server {
    fn place(&mut self) -> String {
        self.places += 1;
        format!("P{}", self.places)
    }

    fn songs(&self, id: &str) -> Vec<String> {
        self.now.playlists.iter().find(|p| p.0 == id).map(|p| p.2.iter().map(|s| s.0.clone()).collect()).unwrap_or_default()
    }

    fn put(&mut self, id: &str, name: &str, songs: &[String]) {
        let songs = songs.iter().map(|s| (s.clone(), self.place())).collect();
        self.now.playlists.push((id.into(), name.into(), songs));
    }

    fn answer(&mut self, endpoint: &str, body: &Value) -> (u16, Value) {
        self.requests += 1;
        if std::mem::take(&mut self.signed_out_once) {
            return (401, json!({}));
        }
        let read = endpoint == "browse" || endpoint == "playlist/get_add_to_playlist";
        if self.down || (!read && self.down_after.is_some_and(|n| self.writes >= n)) {
            return (503, json!({}));
        }
        if !read {
            self.writes += 1;
        }
        let shown = self.stale.as_ref().unwrap_or(&self.now);
        match endpoint {
            "browse" => {
                let (id, from) = match body["continuation"].as_str() {
                    Some(token) => token.split_once('|').map(|(id, at)| (id.to_string(), at.parse::<usize>().unwrap())).unwrap(),
                    None => (body["browseId"].as_str().unwrap().trim_start_matches("VL").to_string(), 0),
                };
                if id == "FEmusic_liked_albums" {
                    return (200, json!({}));
                }
                let songs: Songs = if id == "LM" {
                    shown.likes.iter().map(|k| (k.clone(), String::new())).collect()
                } else {
                    match shown.playlists.iter().find(|p| p.0 == id) {
                        Some(p) => p.2.clone(),
                        None => return (404, json!({})),
                    }
                };
                let songs = &songs[..songs.len().saturating_sub(self.cut)];
                let end = songs.len().min(from + 100);
                let mut rows: Vec<Value> = songs[from.min(end)..end].iter().map(|(k, place)| self.row(k, place)).collect();
                if end < songs.len() {
                    rows.push(json!({ "continuationItemRenderer": { "continuationEndpoint": { "continuationCommand": { "token": format!("{id}|{end}") } } } }));
                }
                (200, if from == 0 { json!({ "musicPlaylistShelfRenderer": { "contents": rows } }) } else { json!({ "appendContinuationItemsAction": { "continuationItems": rows } }) })
            }
            "playlist/get_add_to_playlist" => {
                let options: Vec<Value> = shown.playlists.iter().map(|(id, name, _)| json!({ "playlistAddToOptionRenderer": { "playlistId": id, "title": { "simpleText": name } } })).collect();
                (200, json!({ "options": options }))
            }
            "playlist/create" => {
                let id = format!("PLnew{}", self.writes);
                let songs: Vec<String> = body["videoIds"].as_array().unwrap().iter().map(|v| v.as_str().unwrap().to_string()).collect();
                self.put(&id, body["title"].as_str().unwrap(), &songs);
                (200, json!({ "playlistId": id }))
            }
            "playlist/delete" => {
                self.now.playlists.retain(|p| Some(p.0.as_str()) != body["playlistId"].as_str());
                (200, json!({}))
            }
            "like/like" | "like/removelike" => {
                let key = body["target"]["videoId"].as_str().unwrap().to_string();
                if self.refused.contains(&key) {
                    return (400, json!({}));
                }
                self.now.likes.retain(|k| *k != key);
                if endpoint == "like/like" {
                    self.now.likes.insert(0, key);
                }
                (200, json!({}))
            }
            "browse/edit_playlist" => self.edit(body),
            _ => (404, json!({})),
        }
    }

    fn row(&self, key: &str, place: &str) -> Value {
        let title = if self.untitled.contains(key) {
            json!([])
        } else {
            json!([{ "text": format!("Song {key}"), "navigationEndpoint": { "watchEndpoint": { "videoId": key,
                "watchEndpointMusicSupportedConfigs": { "watchEndpointMusicConfig": { "musicVideoType": "MUSIC_VIDEO_TYPE_ATV" } } } } }])
        };
        json!({ "musicResponsiveListItemRenderer": {
            "flexColumns": [{ "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": title } } }],
            "playlistItemData": { "videoId": key, "playlistSetVideoId": place },
        } })
    }

    fn edit(&mut self, body: &Value) -> (u16, Value) {
        let actions = body["actions"].as_array().unwrap();
        // All of a request, or nothing
        if actions.iter().any(|a| a["addedVideoId"].as_str().is_some_and(|k| self.refused.contains(k))) {
            return (400, json!({}));
        }
        let Some(at) = self.now.playlists.iter().position(|p| Some(p.0.as_str()) == body["playlistId"].as_str()) else { return (404, json!({})) };
        let mut results = Vec::new();
        for action in actions {
            let text = |k: &str| action[k].as_str().unwrap_or_default().to_string();
            match action["action"].as_str().unwrap() {
                "ACTION_ADD_VIDEO" => {
                    let (key, place) = (text("addedVideoId"), self.place());
                    results.push(json!({ "playlistEditVideoAddedResultData": { "videoId": key, "setVideoId": place } }));
                    self.now.playlists[at].2.push((key, place));
                }
                "ACTION_REMOVE_VIDEO_BY_VIDEO_ID" => self.now.playlists[at].2.retain(|s| s.0 != text("removedVideoId")),
                "ACTION_SET_PLAYLIST_NAME" => self.now.playlists[at].1 = text("playlistName"),
                "ACTION_MOVE_VIDEO_BEFORE" => {
                    let songs = &mut self.now.playlists[at].2;
                    let from = songs.iter().position(|s| s.1 == text("setVideoId")).unwrap();
                    let song = songs.remove(from);
                    let to = action["movedSetVideoIdSuccessor"].as_str().map_or(songs.len(), |b| songs.iter().position(|s| s.1 == b).unwrap());
                    songs.insert(to, song);
                }
                other => panic!("{other}"),
            }
        }
        (200, json!({ "status": "STATUS_SUCCEEDED", "playlistEditResults": results }))
    }
}

fn serve(stream: TcpStream, server: &Mutex<Server>) -> Option<()> {
    let mut reader = BufReader::new(stream.try_clone().ok()?);
    let mut line = String::new();
    reader.read_line(&mut line).ok()?;
    let endpoint = line.split("/youtubei/v1/").nth(1)?.split('?').next()?.to_string();
    let mut length = 0;
    loop {
        let mut header = String::new();
        reader.read_line(&mut header).ok()?;
        if header.trim().is_empty() {
            break;
        }
        if let Some(value) = header.to_ascii_lowercase().strip_prefix("content-length:") {
            length = value.trim().parse().ok()?;
        }
    }
    let mut body = vec![0; length];
    reader.read_exact(&mut body).ok()?;
    let delay = server.lock().unwrap().delay;
    std::thread::sleep(Duration::from_millis(delay));
    let (status, answer) = server.lock().unwrap().answer(&endpoint, &serde_json::from_slice(&body).ok()?);
    let answer = answer.to_string();
    write!(&stream, "HTTP/1.1 {status} X\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{answer}", answer.len()).ok()
}

/// A computer signed in to the simulated account.
struct Pc {
    server: Arc<Mutex<Server>>,
    music: Music,
    library: Library,
    state: State,
    dir: std::path::PathBuf,
}

impl Drop for Pc {
    fn drop(&mut self) {
        self.library.flush();
        let _ = std::fs::remove_dir_all(&self.dir);
    }
}

impl Pc {
    fn new() -> Pc {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let address = format!("http://{}", listener.local_addr().unwrap());
        let server: Arc<Mutex<Server>> = Default::default();
        let shared = server.clone();
        std::thread::spawn(move || {
            for stream in listener.incoming().flatten() {
                let shared = shared.clone();
                std::thread::spawn(move || serve(stream, &shared));
            }
        });
        let dir = std::env::temp_dir().join(format!("miketune-sync-{}-{}", std::process::id(), address.rsplit(':').next().unwrap()));
        let music = Music {
            rp: rustypipe::client::RustyPipe::builder().no_storage().no_reporter().build().unwrap(),
            http: reqwest::Client::new(),
            jar: Default::default(),
            signed_rp: Default::default(),
            who: Default::default(),
            server: Some(address.into()),
        };
        music.jar.write().unwrap().insert("SAPISID".into(), "test".into());
        Pc { server, music, library: Library::open_in(&dir), state: State::default(), dir }
    }

    fn server(&self) -> std::sync::MutexGuard<'_, Server> {
        self.server.lock().unwrap()
    }

    // (each one lets the server go at once: two in one expression would wait for each other)
    fn songs(&self, id: &str) -> Vec<String> {
        self.server().songs(id)
    }

    fn likes(&self) -> Vec<String> {
        self.server().now.likes.clone()
    }

    fn writes(&self) -> usize {
        self.server().writes
    }

    fn requests(&self) -> usize {
        self.server().requests
    }

    async fn ask(&self, what: What) -> Synced {
        let here = Snapshot { favorites: self.library.favorites.clone(), playlists: self.library.playlists.clone(), albums: Vec::new() };
        self.music.sync_from(self.state.clone(), here, what).await
    }

    fn take(&mut self, synced: Synced) -> Option<String> {
        self.library.apply(synced.changes);
        // (as read back from disk)
        self.state = State::from_json(&serde_json::from_str(&synced.state.unwrap().to_json()).unwrap());
        synced.error
    }

    async fn sync(&mut self, what: What) -> Option<String> {
        let synced = self.ask(what).await;
        self.take(synced)
    }

    /// The marks and doubts as if made `ms` earlier.
    fn wait(&mut self, ms: u64) {
        self.state.recent.values_mut().flat_map(|m| m.values_mut()).for_each(|at| *at -= at.signum() * ms as i64);
        self.state.doubt.values_mut().chain(self.state.moved.values_mut()).for_each(|at| *at -= ms);
    }

    fn here(&self, name: &str) -> Vec<String> {
        self.library.playlists.iter().find(|p| p.name == name).map(|p| video_ids(&p.items)).unwrap_or_default()
    }

    fn items(&mut self, name: &str) -> &mut Vec<Track> {
        &mut self.library.playlists.iter_mut().find(|p| p.name == name).unwrap().items
    }

    fn favorites(&self) -> Vec<String> {
        video_ids(&self.library.favorites)
    }
}

fn key(prefix: &str, i: usize) -> String {
    format!("{prefix:_<5}{i:06}")
}

fn keys(prefix: &str, n: usize) -> Vec<String> {
    (0..n).map(|i| key(prefix, i)).collect()
}

fn track(id: &str) -> Track {
    Track {
        id: id.into(),
        title: id.into(),
        artists: String::new(),
        album: None,
        album_id: None,
        artist_id: None,
        duration: None,
        thumbnail: None,
        cover: None,
        music_type: Some("MUSIC_VIDEO_TYPE_ATV".into()),
        live: false,
    }
}

/// A computer in step with an account of one playlist ("Mix", `PL1`) and some likes.
async fn synced(songs: usize, likes: usize) -> Pc {
    let mut pc = Pc::new();
    {
        let mut server = pc.server();
        server.put("PL1", "Mix", &keys("mix", songs));
        server.now.likes = keys("like", likes);
    }
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!(pc.here("Mix"), keys("mix", songs));
    assert_eq!(pc.favorites(), keys("like", likes));
    pc
}

#[tokio::test(flavor = "multi_thread")]
async fn a_large_account_is_quick() {
    let mut pc = Pc::new();
    {
        let mut server = pc.server();
        for p in 0..18 {
            server.put(&format!("PL{p}"), &format!("List {p}"), &keys(&format!("l{p}"), 120));
        }
        server.now.likes = keys("like", 360);
        server.delay = 100;
    }
    let start = Instant::now();
    assert_eq!(pc.sync(What::Full).await, None);
    let first = start.elapsed();
    assert_eq!((pc.library.playlists.len(), pc.library.favorites.len(), pc.here("List 7").len()), (18, 360, 120));
    let writes = pc.server().writes;
    let start = Instant::now();
    assert_eq!(pc.sync(What::Full).await, None);
    let next = start.elapsed();
    let start = Instant::now();
    pc.items("List 3").splice(0..0, keys("new", 30).iter().map(|k| track(k)));
    assert_eq!(pc.sync(What::Push).await, None);
    let push = start.elapsed();
    println!("first {first:?}, next {next:?}, 30 songs added {push:?}");
    assert_eq!(writes, 0, "nothing to send");
    assert_eq!(pc.songs("PL3"), pc.here("List 3"));
    assert!(first < Duration::from_secs(5) && next < Duration::from_secs(5) && push < Duration::from_secs(5));
}

#[tokio::test]
async fn an_old_answer_undoes_nothing() {
    let mut pc = synced(20, 10).await;
    let old = pc.server().now.clone();
    pc.items("Mix").insert(0, track(&key("new", 1)));
    pc.items("Mix").retain(|t| t.id != key("mix", 5));
    pc.library.favorites.insert(0, track(&key("new", 2)));
    pc.library.favorites.retain(|t| t.id != key("like", 3));
    assert_eq!(pc.sync(What::Push).await, None);
    let (mix, likes) = (pc.here("Mix"), pc.favorites());
    pc.server().stale = Some(old);
    for _ in 0..2 {
        assert_eq!(pc.sync(What::Full).await, None);
        assert_eq!((pc.here("Mix"), pc.favorites()), (mix.clone(), likes.clone()));
    }
    pc.server().stale = None;
    pc.wait(RECENT_MS);
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!((pc.here("Mix"), pc.favorites()), (mix.clone(), likes.clone()));
    assert_eq!((pc.songs("PL1"), pc.likes()), (mix, likes));
}

#[tokio::test]
async fn a_list_cut_short_removes_nothing() {
    let mut pc = synced(150, 40).await;
    pc.server().cut = 15;
    for _ in 0..2 {
        assert_eq!(pc.sync(What::Full).await, None);
        assert_eq!((pc.here("Mix").len(), pc.favorites().len()), (150, 40));
    }
    pc.server().cut = 0;
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!((pc.here("Mix"), pc.favorites()), (keys("mix", 150), keys("like", 40)));
    assert_eq!((pc.songs("PL1"), pc.writes()), (keys("mix", 150), 0));
}

#[tokio::test]
async fn many_removals_are_made_once_sure() {
    let mut pc = synced(60, 0).await;
    pc.server().now.playlists[0].2.truncate(40);
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!(pc.here("Mix").len(), 60);
    pc.wait(DOUBT_MS);
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!(pc.here("Mix"), keys("mix", 40));
    assert_eq!(pc.server().writes, 0);
}

#[tokio::test]
async fn an_outage_loses_and_doubles_nothing() {
    let mut pc = synced(10, 5).await;
    pc.items("Mix").splice(0..0, keys("new", 120).iter().map(|k| track(k)));
    pc.library.favorites.insert(0, track(&key("new", 200)));
    let (mix, likes) = (pc.here("Mix"), pc.favorites());
    pc.server().down = true;
    assert!(pc.sync(What::Push).await.is_some());
    pc.server().down = false;
    // Then cut in the middle of what's sent
    pc.server().down_after = Some(2);
    assert!(pc.sync(What::Push).await.is_some());
    pc.server().down_after = None;
    assert_eq!(pc.sync(What::Push).await, None);
    assert_eq!((pc.here("Mix"), pc.favorites()), (mix.clone(), likes.clone()));
    assert_eq!((pc.songs("PL1"), pc.likes()), (mix, likes));
}

#[tokio::test]
async fn changes_made_elsewhere_arrive() {
    let mut pc = synced(20, 5).await;
    {
        let mut server = pc.server();
        server.now.playlists[0].1 = "Best".into();
        server.now.playlists[0].2.retain(|s| s.0 != key("mix", 0) && s.0 != key("mix", 1));
        let place = server.place();
        server.now.playlists[0].2.push((key("new", 1), place));
        server.now.likes.insert(0, key("new", 2));
        server.put("PL2", "Other", &keys("oth", 130));
    }
    // Something else changed here at the same time
    pc.items("Mix").retain(|t| t.id != key("mix", 9));
    assert_eq!(pc.sync(What::Full).await, None);
    let mut expected = vec![key("new", 1)];
    expected.extend(keys("mix", 20).into_iter().filter(|k| ![key("mix", 0), key("mix", 1), key("mix", 9)].contains(k)));
    assert_eq!(pc.here("Best"), expected);
    assert_eq!(pc.songs("PL1"), expected);
    assert_eq!(pc.favorites()[0], key("new", 2));
    assert_eq!(pc.here("Other"), keys("oth", 130));
    // Deleted there
    pc.server().now.playlists.retain(|p| p.0 != "PL2");
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!(pc.library.playlists.len(), 1);
}

#[tokio::test]
async fn a_playlist_made_then_deleted_here() {
    let mut pc = synced(5, 0).await;
    let old = pc.server().now.clone();
    let songs = keys("mine", 120);
    pc.library.playlists.push(Playlist { id: new_id(), name: "Mine".into(), items: songs.iter().map(|k| track(k)).collect(), cover: None, sort: None, pinned: false });
    assert_eq!(pc.sync(What::Push).await, None);
    assert_eq!(pc.server().now.playlists[1].2.iter().map(|s| s.0.clone()).collect::<Vec<_>>(), songs);
    // The account doesn't list it yet: neither deleted here nor made twice
    pc.server().stale = Some(old);
    pc.sync(What::Full).await;
    assert_eq!(pc.here("Mine"), songs);
    pc.server().stale = None;
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!((pc.here("Mine"), pc.server().now.playlists.len()), (songs, 2));
    let full = pc.server().now.clone();
    pc.library.playlists.retain(|p| p.name != "Mine");
    assert_eq!(pc.sync(What::Push).await, None);
    assert_eq!(pc.server().now.playlists.len(), 1);
    // Still listed for a while: not brought back
    pc.server().stale = Some(full);
    pc.sync(What::Full).await;
    assert_eq!(pc.library.playlists.len(), 1);
}

#[tokio::test]
async fn a_refused_song_stops_nothing() {
    let mut pc = synced(5, 2).await;
    pc.server().refused.extend([key("new", 3)]);
    let new: Vec<Track> = keys("new", 8).iter().map(|k| track(k)).collect();
    pc.items("Mix").splice(0..0, new.clone());
    pc.library.favorites.splice(0..0, new);
    assert_eq!(pc.sync(What::Push).await, None);
    assert_eq!((pc.songs("PL1").len(), pc.likes().len()), (12, 9));
    pc.server().refused.clear();
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!((pc.songs("PL1"), pc.likes().len()), (pc.here("Mix"), 10));
    assert_eq!(pc.here("Mix").len(), 13);
}

#[tokio::test]
async fn a_song_no_longer_available_stays() {
    let mut pc = synced(5, 0).await;
    pc.server().untitled.insert(key("mix", 2));
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!(pc.here("Mix"), keys("mix", 5));
}

#[tokio::test]
async fn closed_before_saving_starts_again() {
    let mut pc = synced(5, 0).await;
    let place = pc.server().place();
    pc.server().now.playlists[0].2.push((key("new", 1), place));
    pc.server().put("PL2", "Other", &keys("oth", 3));
    // What this one brought is lost with the app
    drop(pc.ask(What::Full).await);
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!((pc.here("Mix").len(), pc.here("Other").len(), pc.songs("PL1").len()), (6, 3, 6));
}

#[tokio::test]
async fn songs_added_during_a_sync_are_kept() {
    let mut pc = synced(5, 0).await;
    let place = pc.server().place();
    pc.server().now.playlists[0].2.push((key("new", 1), place));
    let running = pc.ask(What::Full).await;
    pc.items("Mix").insert(0, track(&key("new", 2)));
    assert_eq!(pc.take(running), None);
    assert_eq!(pc.sync(What::Push).await, None);
    assert_eq!(pc.here("Mix").len(), 7);
    assert_eq!(pc.songs("PL1"), pc.here("Mix"));
}

#[tokio::test]
async fn an_opened_playlist_is_read_alone() {
    let mut pc = synced(5, 3).await;
    let id = pc.library.playlists[0].id.clone();
    pc.server().now.playlists[0].2.remove(0);
    pc.server().now.likes.remove(0);
    pc.server().signed_out_once = true; // (tried once more)
    let before = pc.server().requests;
    assert_eq!(pc.sync(What::Playlist(id)).await, None);
    assert_eq!((pc.here("Mix").len(), pc.favorites().len(), pc.requests() - before), (4, 3, 2));
    assert_eq!(pc.sync(What::Favorites).await, None);
    assert_eq!(pc.favorites().len(), 2);
}

/// What a full sync would do on the real account, sending nothing (numbers only). With a copy of the library:
/// `XDG_DATA_HOME=<copy> cargo test -p miketune-core a_real_sync -- --ignored --nocapture`.
#[tokio::test(flavor = "multi_thread")]
#[ignore]
async fn a_real_sync_is_calm() {
    crate::account::READ_ONLY.store(true, std::sync::atomic::Ordering::Relaxed);
    let music = Music::new().unwrap();
    let saved = crate::account::Saved::load().unwrap();
    music.sign_in(saved.source, saved.account).await.unwrap().unwrap();
    let library = Library::open();
    let here = Snapshot { favorites: library.favorites.clone(), playlists: library.playlists.clone(), albums: library.albums.clone() };
    let start = Instant::now();
    let synced = music.sync(here, What::Full).await;
    println!("read in {:?}, error {:?}, playlists here {}", start.elapsed(), synced.error, library.playlists.len());
    for change in synced.changes {
        match change {
            Change::FavoritesAdd(t) => println!("favorites +{}", t.len()),
            Change::FavoritesRemove(t) => println!("favorites -{}", t.len()),
            Change::AlbumsAdd(a) => println!("albums +{}", a.len()),
            Change::AlbumsRemove(a) => println!("albums -{}", a.len()),
            Change::PlaylistCreate { items, .. } => println!("new playlist of {}", items.len()),
            Change::PlaylistDelete(_) => println!("playlist deleted"),
            Change::PlaylistRename(..) => println!("playlist renamed"),
            Change::PlaylistOrder { from, order, tracks, .. } => println!("playlist of {} -> {}, {} new", from.len(), order.len(), tracks.len()),
            Change::PlaylistRemove(_, t) => println!("playlist -{}", t.len()),
        }
    }
}

/// Most of a playlist taken out here: gone from the account too, and for good.
#[tokio::test(flavor = "multi_thread")]
async fn a_big_clean_up_goes_through() {
    let mut pc = synced(40, 0).await;
    let stay = keys("mix", 12);
    pc.items("Mix").retain(|t| stay.contains(&t.id));
    assert_eq!(pc.sync(What::Push).await, None);
    assert_eq!(pc.songs("PL1"), stay);
    pc.wait(3 * 60_000);
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!((pc.songs("PL1"), pc.here("Mix")), (stay.clone(), stay));
}

/// The same clean-up, made on another device: it comes here once two syncs agree.
#[tokio::test(flavor = "multi_thread")]
async fn a_big_clean_up_arrives() {
    let mut pc = synced(40, 0).await;
    let stay = keys("mix", 12);
    pc.server().now.playlists[0].2.retain(|s| stay.contains(&s.0));
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!(pc.here("Mix").len(), 40); // (not sure yet)
    pc.wait(3 * 60_000);
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!((pc.songs("PL1"), pc.here("Mix")), (stay.clone(), stay));
}

/// A device that never synced, with an old copy of the playlist (songs removed since, suggestions taken for songs):
/// the account's list is the right one.
#[tokio::test(flavor = "multi_thread")]
async fn an_old_copy_brings_nothing_back() {
    let mut pc = synced(40, 0).await;
    let gone = keys("old", 25);
    pc.items("Mix").extend(gone.iter().map(|k| track(k)));
    pc.state = State::default();
    assert_eq!(pc.sync(What::Full).await, None);
    pc.wait(3 * 60_000);
    assert_eq!(pc.sync(What::Full).await, None);
    assert_eq!((pc.songs("PL1"), pc.here("Mix")), (keys("mix", 40), keys("mix", 40)));
}
