//! The sync of the library with the YouTube account (the Android app's `AccountSync`, same rules as its 4.7.0).
//!
//! Each list is compared in three (see [`crate::account`]). Around that:
//! - nothing is remembered as synced before the library has it on disk ([`Synced::state`], [`crate::Library::commit`]):
//!   closed in the middle, the next sync does the same work again instead of taking what never arrived for a removal;
//! - YouTube shows a change a little late: what was just sent wins for 2 minutes ([`Recent`]);
//! - a list not read to its end removes nothing here; many removals at once count only if a later sync still sees them;
//! - the lists go together, songs up to 50 per request; one list failing doesn't stop the others.

use std::collections::{BTreeMap, HashMap, HashSet};
use std::sync::Arc;

use serde_json::{Map, Value, json};
use tokio::sync::Semaphore;

use crate::account::{Album, CHUNK, Change, Fault, Page, Snapshot, follow, musical, next_base, now_ms, pause, plan, set, sync_file, trim, video_ids};
use crate::library::{Playlist, new_id};
use crate::music::Music;
use crate::order;

/// Lists of the account read at the same time.
const READS: usize = 6;
/// More songs than this missing from the account: read a second time before believing it.
const SURE_REMOVALS: usize = 2;
/// More than this, or more than half of a list: two syncs must agree, [`DOUBT_MS`] apart at least.
const MANY_REMOVALS: usize = 10;
const HALF_REMOVALS: usize = 5;
const DOUBT_MS: u64 = 60_000;
/// How long a change just sent wins over what the account shows.
const RECENT_MS: u64 = 2 * 60_000;

/// What to sync.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum What {
    /// Only what changed here since the last sync.
    Push,
    /// Everything, the account read.
    Full,
    /// The favorites only, read (their page was just opened).
    Favorites,
    /// One playlist only, read (its id here).
    Playlist(String),
}

impl What {
    fn reads(&self) -> bool {
        *self != What::Push
    }
}

/// What a sync brings: the changes to make here (also those read before a failure), what to remember once they're
/// made, and the failure.
#[derive(Debug, Clone, Default)]
pub struct Synced {
    pub changes: Vec<Change>,
    /// For [`crate::Library::commit`], after [`crate::Library::apply`]. `None`: nothing to remember.
    pub state: Option<State>,
    pub error: Option<String>,
}

/// The changes just sent to the account: key → when (ms), negative for a removal.
#[derive(Debug, Default)]
struct Recent {
    marks: HashMap<String, i64>,
    now: u64,
}

impl Recent {
    fn of(state: &State, list: &str, now: u64) -> Recent {
        let marks = state.recent.get(list).into_iter().flatten().filter(|(_, at)| now.saturating_sub(at.unsigned_abs()) < RECENT_MS).map(|(k, at)| (k.clone(), *at)).collect();
        Recent { marks, now }
    }

    fn store(self, state: &mut State, list: &str) {
        if self.marks.is_empty() {
            state.recent.remove(list);
        } else {
            state.recent.insert(list.to_string(), self.marks);
        }
    }

    fn added<'a>(&mut self, keys: impl IntoIterator<Item = &'a String>) {
        self.marks.extend(keys.into_iter().map(|k| (k.clone(), self.now as i64)));
    }

    fn removed<'a>(&mut self, keys: impl IntoIterator<Item = &'a String>) {
        self.marks.extend(keys.into_iter().map(|k| (k.clone(), -(self.now as i64))));
    }

    fn is_added(&self, key: &str) -> bool {
        self.marks.get(key).is_some_and(|at| *at > 0)
    }

    fn is_removed(&self, key: &str) -> bool {
        self.marks.get(key).is_some_and(|at| *at < 0)
    }

    /// The account was read: what it shows needs no mark any more.
    fn confirm(&mut self, read: &HashSet<String>) {
        self.marks.retain(|k, at| (*at > 0) != read.contains(k));
    }

    /// What the account really has, from what was `read`: without the removals just sent, and with what's missing
    /// though not removed: an addition just sent, a song no longer available (`hidden`: its row is there without a
    /// title), or anything when the list wasn't read to its end.
    fn settle(&self, read: &HashSet<String>, base: Option<&HashSet<String>>, local: &HashSet<String>, hidden: &HashSet<String>, complete: bool) -> HashSet<String> {
        let mut out: HashSet<String> = read.iter().filter(|k| !self.is_removed(k) || local.contains(*k)).cloned().collect();
        let missing = base.into_iter().flatten().filter(|k| !read.contains(*k) && !self.is_removed(k));
        out.extend(missing.filter(|k| self.is_added(k) || hidden.contains(*k) || (!complete && local.contains(*k))).cloned());
        out
    }
}

/// The changes sent for a list. YouTube refuses one (a deleted video…): the next ones go on. The network fails: no
/// insisting, and [`Sender::check`] says so once what went through is remembered.
#[derive(Default)]
struct Sender {
    problem: Option<Fault>,
}

impl Sender {
    async fn send<T>(&mut self, call: impl Future<Output = Result<T, Fault>>) -> Option<T> {
        if self.problem.is_some() {
            return None;
        }
        match call.await {
            Ok(value) => Some(value),
            Err(Fault::Refused(_)) => None,
            Err(e) => {
                self.problem = Some(e);
                None
            }
        }
    }

    fn check(self) -> Result<(), Fault> {
        self.problem.map_or(Ok(()), Err)
    }
}

type Part = (State, Vec<Change>, Result<(), Fault>);

impl Music {
    /// Syncs the library with the account. The caller makes the changes here, then has `state` remembered.
    pub async fn sync(&self, here: Snapshot, what: What) -> Synced {
        self.sync_from(State::load(), here, what).await
    }

    async fn sync_from(&self, state: State, here: Snapshot, what: What) -> Synced {
        // Each part works on its own copy of the state; its own lists are put together at the end
        let favorites = async {
            let (mut mine, mut changes) = (state.clone(), Vec::new());
            let done = match what {
                What::Playlist(_) => Ok(()),
                _ => self.sync_favorites(&mut mine, &here, what.reads(), &mut changes).await,
            };
            (mine, changes, done)
        };
        let albums = async {
            let (mut mine, mut changes) = (state.clone(), Vec::new());
            let done = match what {
                What::Push | What::Full => self.sync_albums(&mut mine, &here, what.reads(), &mut changes).await,
                _ => Ok(()),
            };
            (mine, changes, done)
        };
        let playlists = async {
            let (mut mine, mut changes) = (state.clone(), Vec::new());
            let done = match &what {
                What::Favorites => Ok(()),
                What::Playlist(id) => self.sync_one(&mut mine, &here, id, &mut changes).await,
                _ => self.sync_playlists(&mut mine, here.playlists.clone(), what.reads(), &mut changes).await,
            };
            (mine, changes, done)
        };
        let (favorites, albums, playlists): (Part, Part, Part) = tokio::join!(favorites, albums, playlists);
        let mut changes = Vec::new();
        let mut error = None;
        let mut next = playlists.0;
        for (part, list) in [(&favorites.0, "favoris"), (&albums.0, "albums")] {
            next.take_list(part, list);
        }
        for (part, result) in [(favorites.1, favorites.2), (albums.1, albums.2), (playlists.1, playlists.2)] {
            changes.extend(part);
            // (signed out: said before any other failure)
            match result {
                Err(Fault::SignedOut) => error = Some(Fault::SignedOut),
                Err(e) if error.is_none() => error = Some(e),
                _ => {}
            }
        }
        if error.is_none() && what == What::Full {
            next.last = now_ms();
        }
        Synced { changes, state: Some(next), error: error.map(String::from) }
    }

    async fn sync_favorites(&self, state: &mut State, here: &Snapshot, reads: bool, changes: &mut Vec<Change>) -> Result<(), Fault> {
        let base = state.bases.get("favoris").cloned();
        if !reads && base.is_none() {
            return Ok(()); // never synced: the full sync first
        }
        let order = video_ids(&here.favorites);
        let local = set(&order);
        let page = if reads { Some(self.read_surely("LM", &local, base.as_ref()).await?) } else { None };
        let mut recent = Recent::of(state, "favoris", now_ms());
        let there = page.as_ref().map(|p| state.settle(&mut recent, "favoris", p, base.as_ref(), &local));
        let plan = plan(&local, there.as_ref(), base.as_ref());
        if !plan.add_local.is_empty() {
            // On top, as a heart given here (the account's likes: the latest first)
            changes.push(Change::FavoritesAdd(page.iter().flat_map(|p| &p.entries).filter(|(t, _)| plan.add_local.contains(&t.id)).map(|(t, _)| t.clone()).collect()));
        }
        if !plan.remove_local.is_empty() {
            changes.push(Change::FavoritesRemove(plan.remove_local.clone()));
        }
        let (mut added, mut removed, mut sender) = (HashSet::new(), HashSet::new(), Sender::default());
        // The latest last: the account lists the last liked first
        for (key, on) in order.iter().rev().filter(|k| plan.add_remote.contains(*k)).map(|k| (k, true)).chain(plan.remove_remote.iter().map(|k| (k, false))) {
            if sender.send(self.like(json!({ "videoId": key }), on)).await.is_some() {
                if on { added.insert(key.clone()) } else { removed.insert(key.clone()) };
                pause().await;
            }
        }
        recent.added(&added);
        recent.removed(&removed);
        recent.store(state, "favoris");
        state.bases.insert("favoris".into(), next_base(&local, there.as_ref(), base.as_ref(), &plan, &added, &removed));
        sender.check()
    }

    async fn sync_albums(&self, state: &mut State, here: &Snapshot, reads: bool, changes: &mut Vec<Change>) -> Result<(), Fault> {
        let base = state.bases.get("albums").cloned();
        if !reads && base.is_none() {
            return Ok(());
        }
        let mine: HashMap<String, &Album> = here.albums.iter().filter_map(|a| Some((a.id.clone().filter(|id| id.starts_with("MPREb_"))?, a))).collect();
        let local: HashSet<String> = mine.keys().cloned().collect();
        let page = if reads { Some(self.saved_albums().await?) } else { None };
        let mut recent = Recent::of(state, "albums", now_ms());
        let there = page.as_ref().map(|(albums, complete)| {
            let read: HashSet<String> = albums.iter().filter_map(|a| a.id.clone()).collect();
            state.settle_keys(&mut recent, "albums", &read, &HashSet::new(), *complete, base.as_ref(), &local)
        });
        let plan = plan(&local, there.as_ref(), base.as_ref());
        if !plan.add_local.is_empty() {
            changes.push(Change::AlbumsAdd(page.iter().flat_map(|(albums, _)| albums).filter(|a| a.id.as_ref().is_some_and(|id| plan.add_local.contains(id))).cloned().collect()));
        }
        if !plan.remove_local.is_empty() {
            changes.push(Change::AlbumsRemove(plan.remove_local.clone()));
        }
        let (mut added, mut removed, mut sender) = (HashSet::new(), HashSet::new(), Sender::default());
        for key in &plan.add_remote {
            if sender.send(self.save_album(mine[key], true)).await.is_some() {
                added.insert(key.clone());
            }
            pause().await;
        }
        for key in &plan.remove_remote {
            let album = Album { id: Some(key.clone()), title: String::new(), artist: String::new(), thumbnail: None, url: String::new(), artist_id: None };
            if sender.send(self.save_album(&album, false)).await.is_some() {
                removed.insert(key.clone());
            }
            pause().await;
        }
        recent.added(&added);
        recent.removed(&removed);
        recent.store(state, "albums");
        state.bases.insert("albums".into(), next_base(&local, there.as_ref(), base.as_ref(), &plan, &added, &removed));
        sender.check()
    }

    /// One playlist, already linked and synced once: only its songs.
    async fn sync_one(&self, state: &mut State, here: &Snapshot, id: &str, changes: &mut Vec<Change>) -> Result<(), Fault> {
        let (Some(rid), Some(playlist)) = (state.links.get(id).cloned(), here.playlists.iter().find(|p| p.id == id)) else { return Ok(()) };
        if !state.bases.contains_key(&format!("pl:{rid}")) {
            return Ok(());
        }
        self.sync_songs(state, playlist, &rid, true, None, changes).await
    }

    /// The playlists: each one linked to its own on the account (id here → YouTube id).
    async fn sync_playlists(&self, state: &mut State, mut playlists: Vec<Playlist>, reads: bool, changes: &mut Vec<Change>) -> Result<(), Fault> {
        if !reads && state.synced.is_none() {
            return Ok(());
        }
        let synced = state.synced.clone().unwrap_or_default();
        let mut sender = Sender::default();
        let mut recent = Recent::of(state, "playlists", now_ms());
        let listed = if reads { Some(self.own_playlists().await?) } else { None };
        // One made a moment ago may still be missing from the account's list: it's there
        let remote: Option<BTreeMap<String, String>> = listed.clone().map(|mut list| {
            for rid in state.links.values().filter(|rid| recent.is_added(rid)) {
                list.entry(rid.clone()).or_insert_with(|| state.names.get(rid).cloned().unwrap_or_default());
            }
            list
        });
        // Safety: more than half of the linked playlists missing from the account at once (a page badly read),
        // nothing is touched rather than deleting them here
        if let Some(remote) = &remote {
            let missing = state.links.values().filter(|rid| synced.contains(*rid) && !remote.contains_key(*rid)).count();
            if missing > 1 && missing * 2 > synced.len() {
                return Ok(());
            }
        }
        // The pages to read, a few at a time: the linked playlists, and those to bring here
        let mut pages: HashMap<String, Option<Page>> = HashMap::new();
        if let Some(remote) = &remote {
            let linked: HashSet<&String> = state.links.iter().filter(|(local, _)| playlists.iter().any(|p| &p.id == *local)).map(|(_, rid)| rid).collect();
            let known: HashSet<&String> = state.links.values().collect();
            let wanted: Vec<String> = remote
                .keys()
                .filter(|rid| linked.contains(rid) || !(known.contains(rid) || synced.contains(*rid) || state.erased.contains(rid) || state.ignored.contains(rid)))
                .cloned()
                .collect();
            let gate = Arc::new(Semaphore::new(READS));
            let mut reading = tokio::task::JoinSet::new();
            for rid in wanted {
                let (music, gate) = (self.clone(), gate.clone());
                reading.spawn(async move {
                    let _turn = gate.acquire_owned().await;
                    let page = music.playlist_page(&rid).await;
                    (rid, page)
                });
            }
            while let Some(done) = reading.join_next().await {
                let Ok((rid, page)) = done else { continue };
                let page = sender.send(std::future::ready(page)).await;
                pages.insert(rid, page);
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
                // Deleted on the account: deleted here too (if it had been synced already). Checked first: if its songs
                // can still be read, the account's list was incomplete
                if synced.contains(id) {
                    let alive = sender.send(self.playlist_page(id)).await.is_some_and(|p| !p.entries.is_empty());
                    if alive || sender.problem.is_some() {
                        continue;
                    }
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
                    match twin {
                        Some(id) => {
                            state.links.insert(local_id.clone(), id.clone());
                            id
                        }
                        None => {
                            let songs = video_ids(&playlist.items);
                            let first = &songs[..songs.len().min(CHUNK)];
                            let Some(id) = sender.send(self.create_playlist(&playlist.name, first)).await else { continue };
                            let mut there = first.to_vec();
                            for chunk in songs[first.len()..].chunks(CHUNK) {
                                there.extend(self.append_all(&id, chunk, &mut sender).await.into_iter().map(|(key, _)| key));
                            }
                            let mut sent = Recent { marks: HashMap::new(), now: now_ms() };
                            sent.added(&there);
                            sent.store(state, &format!("pl:{id}"));
                            recent.added([&id]);
                            state.links.insert(local_id.clone(), id.clone());
                            state.bases.insert(format!("pl:{id}"), set(&there));
                            state.orders.insert(id.clone(), there);
                            state.names.insert(id.clone(), playlist.name.clone());
                            now.insert(id);
                            continue;
                        }
                    }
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
                (_, Some(base_name)) if name != *base_name && sender.send(self.rename_playlist(&id, &name)).await.is_none() => {
                    name = base_name.clone(); // (tried again next time)
                }
                _ => {}
            }
            state.names.insert(id.clone(), name);
            now.insert(id.clone());
            // Its songs (not readable this time: the next)
            let page = match pages.remove(&id) {
                Some(None) => continue,
                Some(page) => page,
                None => None,
            };
            if sender.problem.is_none()
                && let Err(e) = self.sync_songs(state, &playlist, &id, reads, page, changes).await
            {
                sender.send(std::future::ready(Err::<(), _>(e))).await;
            }
        }

        // The account's playlists linked to nothing here any more: deleted here
        let gone: Vec<(String, String)> = state.links.iter().filter(|(local, _)| !playlists.iter().any(|p| &p.id == *local)).map(|(l, r)| (l.clone(), r.clone())).collect();
        for (local_id, rid) in gone {
            // A playlist of videos (imported by an older version) is only taken out of here: it stays on the account
            let Some(page) = sender.send(self.playlist_page(&rid)).await else { continue };
            if !page.entries.is_empty() && !musical(&page.tracks()) {
                state.ignored.push(rid.clone());
            } else if sender.send(self.delete_playlist(&rid)).await.is_some() {
                state.erased.push(rid.clone());
            } else {
                continue;
            }
            state.links.remove(&local_id);
            now.remove(&rid);
            state.forget(&rid);
        }
        for (rid, name) in remote.iter().flatten() {
            if state.links.values().any(|r| r == rid) || synced.contains(rid) || state.ignored.contains(rid) {
                continue;
            }
            if state.erased.contains(rid) {
                // Deleted here but still on the account: deleted again, not imported again
                sender.send(self.delete_playlist(rid)).await;
                continue;
            }
            let Some(items) = pages.remove(rid).flatten().map(|p| p.tracks()) else { continue };
            if !musical(&items) {
                // Videos, or empty (looked at again at the next sync): not in MikeTune
                if !items.is_empty() {
                    state.ignored.push(rid.clone());
                }
                continue;
            }
            let id = new_id();
            let songs: Vec<String> = items.iter().map(|t| t.id.clone()).collect();
            state.bases.insert(format!("pl:{rid}"), set(&songs));
            state.orders.insert(rid.clone(), songs);
            state.names.insert(rid.clone(), name.clone());
            state.links.insert(id.clone(), rid.clone());
            changes.push(Change::PlaylistCreate { id, name: name.clone(), items });
            now.insert(rid.clone());
        }
        if let Some(listed) = &listed {
            recent.confirm(&listed.keys().cloned().collect());
        }
        recent.store(state, "playlists");
        state.synced = Some(now);
        trim(&mut state.erased);
        trim(&mut state.ignored);
        sender.check()
    }

    /// The songs of a linked playlist, and their order.
    async fn sync_songs(&self, state: &mut State, playlist: &Playlist, id: &str, reads: bool, already: Option<Page>, changes: &mut Vec<Change>) -> Result<(), Fault> {
        let key = format!("pl:{id}");
        let base = state.bases.get(&key).cloned();
        if !reads && base.is_none() {
            return Ok(()); // never synced: the full sync first
        }
        let local = video_ids(&playlist.items);
        let mine = set(&local);
        let kept = state.orders.get(id).cloned();
        // Something added or moved here: the playlist is read, to put the account's in the same order
        let read = reads || kept.as_ref().is_none_or(|k| order::changed(&local, k)) || base.as_ref().is_some_and(|b| local.iter().any(|k| !b.contains(k)));
        let page = match already {
            _ if !read => None,
            Some(page) if !page.lacks(&mine, base.as_ref(), SURE_REMOVALS) => Some(page),
            Some(page) => Some(page.with(self.playlist_page(id).await?)),
            None => Some(self.read_surely(id, &mine, base.as_ref()).await?),
        };
        let now = now_ms();
        let mut recent = Recent::of(state, &key, now);
        let present = page.as_ref().map(|p| state.settle(&mut recent, &key, p, base.as_ref(), &mine));
        let mut plan = plan(&mine, present.as_ref(), base.as_ref());
        if base.is_none() && let Some(present) = &present {
            if page.as_ref().is_some_and(|p| !p.complete) {
                return Ok(()); // not all of it: what's missing would look like songs only here
            }
            follow(&mut plan, &mine, present);
        }
        if !plan.remove_local.is_empty() {
            changes.push(Change::PlaylistRemove(playlist.id.clone(), plan.remove_local.clone()));
        }
        let mut sender = Sender::default();
        let mut places: HashMap<String, String> = page.iter().flat_map(|p| &p.entries).filter_map(|(t, place)| Some((t.id.clone(), place.clone()?))).collect();
        // The latest last, as if they had been added one by one
        let to_add: Vec<String> = local.iter().rev().filter(|k| plan.add_remote.contains(*k)).cloned().collect();
        let mut sent: Vec<String> = Vec::new();
        for chunk in to_add.chunks(CHUNK) {
            for (key, place) in self.append_all(id, chunk, &mut sender).await {
                places.extend(place.map(|p| (key.clone(), p)));
                sent.push(key);
            }
        }
        let mut removed: HashSet<String> = HashSet::new();
        for chunk in plan.remove_remote.iter().cloned().collect::<Vec<_>>().chunks(CHUNK) {
            removed.extend(self.remove_all(id, chunk, &mut sender).await);
        }
        recent.added(&sent);
        recent.removed(&removed);

        if let (Some(page), Some(present)) = (&page, &present) {
            let here: Vec<String> = local.iter().filter(|k| !plan.remove_local.contains(*k)).cloned().collect();
            let mut there: Vec<String> = page.entries.iter().map(|(t, _)| t.id.clone()).filter(|k| present.contains(k) && !removed.contains(k)).collect();
            let shown: HashSet<String> = there.iter().cloned().collect();
            // The order just sent, while the account may still show the old one
            if let Some(kept) = kept.as_ref().filter(|_| state.moved.get(id).is_some_and(|at| now.saturating_sub(*at) < RECENT_MS)) {
                there = order::merge(&kept.iter().filter(|k| shown.contains(*k)).cloned().collect::<Vec<_>>(), &there);
            }
            let stays = set(&here);
            // Not what is still to be removed from the account
            let theirs: Vec<String> = there.iter().filter(|k| stays.contains(*k) || plan.add_local.contains(*k)).cloned().collect();
            let wanted = order::target(&here, &theirs, kept.as_deref(), &plan.add_local);
            if wanted != here {
                let tracks = page.entries.iter().filter(|(t, _)| plan.add_local.contains(&t.id)).map(|(t, _)| t.clone()).collect();
                changes.push(Change::PlaylistOrder { id: playlist.id.clone(), from: here, order: wanted.clone(), tracks });
            }
            let current: Vec<String> = there.into_iter().chain(sent.iter().filter(|k| !shown.contains(*k)).cloned()).collect();
            let on_account = set(&current);
            let wanted = order::merge(&wanted.into_iter().filter(|k| on_account.contains(k)).collect::<Vec<_>>(), &current);
            let order = self.reorder(id, current.clone(), &wanted, &places, &mut sender).await;
            if order != current {
                state.moved.insert(id.to_string(), now);
            }
            // What the account doesn't show yet keeps its place in the order remembered
            let order = match &kept {
                Some(kept) if present.iter().any(|k| !on_account.contains(k)) => {
                    order::merge(&order, &kept.iter().filter(|k| on_account.contains(*k) || present.contains(*k)).cloned().collect::<Vec<_>>())
                }
                _ => order,
            };
            state.orders.insert(id.to_string(), order);
        }
        recent.store(state, &key);
        state.bases.insert(key, next_base(&mine, present.as_ref(), base.as_ref(), &plan, &set(&sent), &removed));
        sender.check()
    }

    /// A list of the account, read a second time when songs of here are missing from it: an answer with holes must
    /// remove nothing.
    async fn read_surely(&self, id: &str, local: &HashSet<String>, base: Option<&HashSet<String>>) -> Result<Page, Fault> {
        let page = self.playlist_page(id).await?;
        if page.lacks(local, base, SURE_REMOVALS) { Ok(page.with(self.playlist_page(id).await?)) } else { Ok(page) }
    }

    /// Adds songs at the end (YouTube's way), all in one request; one by one if YouTube refuses the lot. Gives those
    /// that are in, with their places' ids.
    async fn append_all(&self, id: &str, keys: &[String], sender: &mut Sender) -> Vec<(String, Option<String>)> {
        if let Some(places) = sender.send(self.append(id, keys)).await {
            pause().await;
            return keys.iter().map(|k| (k.clone(), places.get(k).cloned())).collect();
        }
        let mut out = Vec::new();
        if keys.len() > 1 {
            for key in keys {
                if let Some(places) = sender.send(self.append(id, std::slice::from_ref(key))).await {
                    out.push((key.clone(), places.get(key).cloned()));
                }
                pause().await;
            }
        }
        out
    }

    /// Removes songs, likewise. Gives those that are out.
    async fn remove_all(&self, id: &str, keys: &[String], sender: &mut Sender) -> Vec<String> {
        if sender.send(self.remove_from_playlist(id, keys)).await.is_some() {
            pause().await;
            return keys.to_vec();
        }
        let mut out = Vec::new();
        if keys.len() > 1 {
            for key in keys {
                if sender.send(self.remove_from_playlist(id, std::slice::from_ref(key))).await.is_some() {
                    out.push(key.clone());
                }
                pause().await;
            }
        }
        out
    }

    /// Puts the playlist (`now`) in the `wanted` order. Gives the order it has in the end.
    async fn reorder(&self, id: &str, now: Vec<String>, wanted: &[String], places: &HashMap<String, String>, sender: &mut Sender) -> Vec<String> {
        let steps = order::moves(&now, wanted);
        // Without all the places' ids, some moves would land elsewhere: left to the next sync
        if steps.iter().any(|(key, before)| !places.contains_key(key) || before.as_ref().is_some_and(|b| !places.contains_key(b))) {
            return now;
        }
        let mut now = now;
        for chunk in steps.chunks(CHUNK) {
            if sender.send(self.move_in_playlist(id, chunk, places)).await.is_none() {
                break;
            }
            now = order::moved(&now, chunk);
            pause().await;
        }
        now
    }
}

/// The sync's memory (`<data>/account_sync.json`).
#[derive(Debug, Default, Clone)]
pub struct State {
    bases: HashMap<String, HashSet<String>>,
    /// The order each of the account's playlists had at the last sync, and when it was last changed from here.
    orders: HashMap<String, Vec<String>>,
    moved: HashMap<String, u64>,
    /// What was just sent, by list ([`Recent`]).
    recent: HashMap<String, HashMap<String, i64>>,
    /// Lists with many songs missing at once: since when.
    doubt: HashMap<String, u64>,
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
        std::fs::read(sync_file()).ok().and_then(|b| serde_json::from_slice(&b).ok()).map(|o| State::from_json(&o)).unwrap_or_default()
    }

    fn from_json(o: &Value) -> State {
        let strings = |v: &Value| v.as_array().map(|a| a.iter().filter_map(|s| s.as_str().map(str::to_string)).collect::<Vec<_>>()).unwrap_or_default();
        let map = |v: &Value| v.as_object().map(|m| m.iter().filter_map(|(k, v)| Some((k.clone(), v.as_str()?.to_string()))).collect()).unwrap_or_default();
        let times = |v: &Value| v.as_object().map(|m| m.iter().filter_map(|(k, v)| Some((k.clone(), v.as_u64()?))).collect()).unwrap_or_default();
        State {
            bases: o["bases"].as_object().map(|m| m.iter().map(|(k, v)| (k.clone(), strings(v).into_iter().collect())).collect()).unwrap_or_default(),
            orders: o["orders"].as_object().map(|m| m.iter().map(|(k, v)| (k.clone(), strings(v))).collect()).unwrap_or_default(),
            moved: times(&o["moved"]),
            recent: o["recent"]
                .as_object()
                .map(|m| m.iter().map(|(list, v)| (list.clone(), v.as_object().into_iter().flatten().filter_map(|(k, at)| Some((k.clone(), at.as_i64()?))).collect())).collect())
                .unwrap_or_default(),
            doubt: times(&o["doubt"]),
            links: map(&o["links"]),
            synced: o.get("synced").filter(|v| v.is_array()).map(|v| strings(v).into_iter().collect()),
            names: map(&o["names"]),
            erased: strings(&o["erased"]),
            ignored: strings(&o["ignored"]),
            last: o["last"].as_u64().unwrap_or(0),
        }
    }

    pub(crate) fn to_json(&self) -> String {
        let bases: Map<String, Value> = self.bases.iter().map(|(k, v)| (k.clone(), json!(v.iter().collect::<Vec<_>>()))).collect();
        json!({
            "bases": bases,
            "orders": self.orders,
            "moved": self.moved,
            "recent": self.recent,
            "doubt": self.doubt,
            "links": self.links,
            "synced": self.synced.as_ref().map(|s| s.iter().collect::<Vec<_>>()),
            "names": self.names,
            "erased": self.erased,
            "ignored": self.ignored,
            "last": self.last,
        })
        .to_string()
    }

    /// Takes what `part` says of one list.
    fn take_list(&mut self, part: &State, list: &str) {
        fn take<T: Clone>(to: &mut HashMap<String, T>, from: &HashMap<String, T>, key: &str) {
            match from.get(key) {
                Some(value) => to.insert(key.to_string(), value.clone()),
                None => to.remove(key),
            };
        }
        take(&mut self.bases, &part.bases, list);
        take(&mut self.recent, &part.recent, list);
        take(&mut self.doubt, &part.doubt, list);
    }

    fn forget(&mut self, rid: &str) {
        let key = format!("pl:{rid}");
        self.bases.remove(&key);
        self.recent.remove(&key);
        self.doubt.remove(&key);
        self.orders.remove(rid);
        self.moved.remove(rid);
        self.names.remove(rid);
    }

    /// Many songs missing from the account at once: believed only if a later sync still sees it. A page cut short
    /// would else take the whole end of a playlist away.
    fn doubtful(&mut self, list: &str, missing: usize, of: usize) -> bool {
        if missing <= MANY_REMOVALS && (missing <= HALF_REMOVALS || missing * 2 <= of) {
            self.doubt.remove(list);
            return false;
        }
        let now = now_ms();
        let since = *self.doubt.entry(list.to_string()).or_insert(now);
        now.saturating_sub(since) < DOUBT_MS
    }

    /// What the account really has, from the page read ([`Recent::settle`]).
    fn settle(&mut self, recent: &mut Recent, list: &str, page: &Page, base: Option<&HashSet<String>>, local: &HashSet<String>) -> HashSet<String> {
        self.settle_keys(recent, list, &page.keys(), &page.hidden, page.complete, base, local)
    }

    #[allow(clippy::too_many_arguments)]
    fn settle_keys(&mut self, recent: &mut Recent, list: &str, read: &HashSet<String>, hidden: &HashSet<String>, complete: bool, base: Option<&HashSet<String>>, local: &HashSet<String>) -> HashSet<String> {
        let missing = base.into_iter().flatten().filter(|k| local.contains(*k) && !read.contains(*k) && !hidden.contains(*k)).count();
        let complete = !self.doubtful(list, missing, base.map_or(0, HashSet::len)) && complete;
        let there = recent.settle(read, base, local, hidden, complete);
        recent.confirm(read);
        there
    }
}

/// When the last full sync ended (ms since 1970; 0: never).
pub fn last_sync() -> u64 {
    State::load().last
}


#[cfg(test)]
#[path = "sync_tests.rs"]
mod tests;
