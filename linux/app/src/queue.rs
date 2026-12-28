//! What plays next and what's kept between two launches: the queue's changes, the session, the sleep timer, and the
//! messages shown for a moment above the player bar.

use std::collections::HashSet;
use std::time::{Duration, Instant};

use iced::Task;
use miketune_core::session::{Queue, Session};
use miketune_core::{Track, cast, queue};

use crate::{App, List, Message, Place, Repeat, random};

/// How often the place in the song is saved.
const KEEP: Duration = Duration::from_secs(5);
/// How long a message stays.
const TOAST: Duration = Duration::from_secs(12);

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Sleep {
    At(Instant),
    EndOfSong,
}

/// What was saved last (nothing is written when nothing changed).
pub struct Kept {
    at: Instant,
    session: Session,
    queue: u64,
}

impl Kept {
    pub fn new(session: Session) -> Kept {
        Kept { at: Instant::now(), session, queue: 0 }
    }
}

impl App {
    /// Another queue: nothing heard in it yet. `from`: the list it's made from (followed when songs leave it).
    pub fn new_queue(&mut self, tracks: Vec<Track>, from: Option<List>) {
        self.order.reset();
        self.source = match from {
            Some(List::Page(Place::Favorites | Place::Playlist(_))) => tracks.iter().map(|t| t.id.clone()).collect(),
            _ => HashSet::new(),
        };
        self.source_at = self.library.revision();
        self.queue = tracks;
        self.plain.clear();
        self.from = from;
    }

    /// The queue changed: the song picked ahead may not be the next one any more. (While a song is on its way, the
    /// pick is done when it arrives.)
    pub fn repick(&mut self) -> Task<Message> {
        self.next_pick = None;
        if self.loading { Task::none() } else { self.prefetch_next() }
    }

    pub fn pick_after(&mut self, i: usize) -> Option<usize> {
        self.order.after(&self.queue, i, self.shuffle, self.repeat == Repeat::All, random)
    }

    pub fn play_next(&mut self, track: Track) -> Task<Message> {
        let Some(mut index) = self.index else {
            self.new_queue(vec![track], None);
            return self.start(0);
        };
        if self.following() {
            self.remote.play_next(&track);
            return Task::none();
        }
        self.order.play_next(&mut self.queue, &mut index, track);
        self.index = Some(index);
        self.repick()
    }

    /// At the end of the queue.
    pub fn enqueue(&mut self, track: Track) -> Task<Message> {
        if self.index.is_none() {
            self.new_queue(vec![track], None);
            return self.start(0);
        }
        if self.following() {
            self.remote.enqueue(&track);
            return Task::none();
        }
        self.queue.push(track);
        self.repick()
    }

    pub fn set_shuffle(&mut self, on: bool) -> Task<Message> {
        self.shuffle = on;
        if self.following() {
            self.remote.shuffle(on);
            return self.remote_orders();
        }
        self.repick()
    }

    pub fn set_repeat(&mut self, repeat: Repeat) -> Task<Message> {
        self.repeat = repeat;
        if self.following() {
            self.remote.repeat(repeat as u8);
            return self.remote_orders();
        }
        self.repick()
    }

    pub fn remove_from_queue(&mut self, at: usize) -> Task<Message> {
        let Some(mut index) = self.index else { return Task::none() };
        if self.following() {
            // (its queue, without the song, comes back a moment later)
            if let Some(track) = self.queue.get(at).filter(|_| at != index) {
                self.remote.remove(&track.id);
            }
            return Task::none();
        }
        if !queue::remove(&mut self.queue, &mut index, at) {
            return Task::none();
        }
        self.index = Some(index);
        self.repick()
    }

    /// Songs taken out of the playlist (or the favorites) that plays leave the queue too, here or by a sync; the
    /// playing one stays.
    pub fn follow_source(&mut self) -> Task<Message> {
        let revision = self.library.revision();
        if revision == self.source_at || self.following() {
            return Task::none();
        }
        self.source_at = revision;
        if self.source.is_empty() {
            return Task::none();
        }
        let Some(now) = self.from.as_ref().and_then(|list| self.tracks_of(list)) else { return Task::none() };
        let now: HashSet<&str> = now.iter().map(|t| t.id.as_str()).collect();
        let gone: HashSet<String> = self.source.iter().filter(|id| !now.contains(id.as_str())).cloned().collect();
        if gone.is_empty() {
            return Task::none();
        }
        self.source.retain(|id| !gone.contains(id));
        let Some(mut index) = self.index else { return Task::none() };
        for at in (0..self.queue.len()).rev() {
            if gone.contains(&self.queue[at].id) {
                queue::remove(&mut self.queue, &mut index, at);
            }
        }
        self.index = Some(index);
        self.repick()
    }

    // ------------------------------------------------------------------ the session

    /// At launch: the queue of last time, paused where it was. Its stream is asked now, so that "play" is immediate.
    pub fn restore(&mut self, position: f64, saved: Queue) -> Task<Message> {
        let Some(track) = saved.tracks.get(saved.index).cloned() else { return Task::none() };
        let from = saved.from.map(|id| List::Page(if id == miketune_core::offline::FAVORITES { Place::Favorites } else { Place::Playlist(id) }));
        self.new_queue(saved.tracks, from);
        self.order.started(&track.id);
        self.index = Some(saved.index);
        self.position = if track.live { 0.0 } else { position };
        self.duration = track.duration.unwrap_or(0) as f64;
        self.heard = Some((track.clone(), 0.0, self.position));
        if let Some(player) = &mut self.player {
            player.describe(cast::Meta { title: track.title.clone(), artist: track.artists.clone(), image: track.cover.clone().or_else(|| track.thumbnail.clone()) });
        }
        let pictures = self.fetch(self.queue.iter().filter_map(|t| t.thumbnail.clone()).collect());
        let dress = self.dress(&track);
        let stream = match &self.music {
            Some(music) if !track.live && !self.offline.has(&track.id) && self.prefetching.insert(track.id.clone()) => {
                let (music, id) = (music.clone(), track.id.clone());
                Task::perform(async move { music.stream(&id).await }, move |r| Message::Prefetched(track.id.clone(), r))
            }
            _ => Task::none(),
        };
        Task::batch([dress, pictures, stream])
    }

    /// Saves what changed, every few seconds, or `now`.
    pub fn keep(&mut self, now: bool) {
        if !now && self.kept.at.elapsed() < KEEP {
            return;
        }
        self.kept.at = Instant::now();
        let dir = miketune_core::data_dir();
        let session = Session {
            volume: self.volume,
            shuffle: self.shuffle,
            repeat: self.repeat as u8,
            width: self.normal_size.width,
            height: self.normal_size.height,
            maximized: self.maximized,
            song: self.current().map(|t| t.id.clone()),
            position: self.position.round(),
        };
        let key = {
            use std::hash::{DefaultHasher, Hash, Hasher};
            let mut hasher = DefaultHasher::new();
            self.queue.iter().for_each(|t| t.id.hash(&mut hasher));
            hasher.finish()
        };
        if key != self.kept.queue {
            let from = match &self.from {
                Some(List::Page(Place::Favorites)) => Some(miketune_core::offline::FAVORITES.to_string()),
                Some(List::Page(Place::Playlist(id))) => Some(id.clone()),
                _ => None,
            };
            Queue { tracks: self.queue.clone(), index: self.index.unwrap_or(0), from }.save(&dir);
            self.kept.queue = key;
        }
        if session != self.kept.session {
            session.save(&dir);
            self.kept.session = session;
        }
    }

    /// All the data erased: only the playing song stays, until the app is closed.
    pub fn forget_queue(&mut self) {
        let playing = self.current().cloned().filter(|_| self.playing());
        self.index = playing.is_some().then_some(0);
        self.new_queue(playing.into_iter().collect(), None);
        self.next_pick = None;
        self.keep(true);
    }

    // ------------------------------------------------------------------ sleep timer, messages

    /// The timer's end: the music pauses.
    pub fn sleep_tick(&mut self) -> Task<Message> {
        if let Some(Sleep::At(at)) = self.sleep
            && Instant::now() >= at
        {
            self.sleep = None;
            if self.playing() {
                return self.play_pause(false);
            }
        }
        Task::none()
    }

    /// A message leaves after a while (not the one telling that nothing can play here).
    pub fn toast_tick(&mut self) {
        match (&self.error, &self.toast) {
            (None, _) => self.toast = None,
            (Some(error), Some((shown, at))) if error == shown => {
                if at.elapsed() > TOAST && self.player.is_some() && self.music.is_some() {
                    self.error = None;
                    self.toast = None;
                }
            }
            (Some(error), _) => self.toast = Some((error.clone(), Instant::now())),
        }
    }
}
