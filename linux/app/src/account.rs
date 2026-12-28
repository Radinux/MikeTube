//! The YouTube account in the app: signing in from the web browser, the Account page, and when the sync runs (the
//! sync itself is in `miketune_core::account`).

use std::collections::HashMap;
use std::time::{Duration, Instant};

use iced::widget::{button, column, container, row, scrollable, space, text};
use iced::{Alignment, Element, Length};
use miketune_core::Music;
use miketune_core::account::{self, Identity, Profile, Saved, Snapshot};
use miketune_core::sync::{self, Synced, What};

use crate::style::{self, GRIS, TEXTE};
use crate::{App, Message, i18n, icons};

/// A full sync (reading the account) this often on its own: with the window in front, and behind others.
const FULL_EVERY: u64 = 2 * 60_000;
const FULL_BEHIND: u64 = 15 * 60_000;
/// In between, with the window in front: "Recently played" and the list on screen are read this often. (YouTube doesn't say when
/// something changes: it has to be asked.)
const QUICK_EVERY: Duration = Duration::from_secs(30);
/// Coming back to the window (or opening the app) syncs if the last full sync is older than this.
const FULL_ON_RETURN: u64 = 30_000;
/// Between two full syncs asked by other devices.
const CALLED_GAP: u64 = 5_000;
/// What changed here is sent this long after the last change.
const PUSH_DELAY: Duration = Duration::from_secs(2);
/// A list whose page is opened is read at once, at most this often.
const FRESH_EVERY: Duration = Duration::from_secs(20);
/// A sync that failed is tried again after this, then twice as long each time, up to [`FULL_EVERY`].
const RETRY: u64 = 15_000;
/// How long leaving the app may wait for the sync: for the one running, and for the last changes to send.
const LEAVE: Duration = Duration::from_secs(8);

#[derive(Debug, Clone)]
pub enum Event {
    SignIn,
    /// `quiet`: the sign-in at launch (with the profile used last time).
    SignedIn { quiet: bool, result: Result<Option<Saved>, String> },
    SignOut,
    /// The browser's accounts read (before signing in: one to pick when there are several).
    Found(Result<Option<(String, Vec<Identity>)>, String>),
    /// Signs in as this account (`datasyncId`), picked in the list.
    Pick(String),
    /// The channel's banner of the account with this handle.
    Banner(String, Result<Option<String>, String>),
    /// The list left without picking.
    CancelPick,
    /// Shows or hides the browser's other accounts.
    Choose,
    /// Use this account (its `datasyncId`; the first click asks to confirm).
    Switch(String),
    SyncNow,
    Synced { what: What, result: Box<Synced> },
    /// What the account's other devices played, with when.
    Listens(Result<Vec<(miketune_core::Track, i64)>, String>),
    Tick,
    /// Another device on the network changed the account: its history (`true`), or its lists.
    Nearby(bool),
    /// Another device on the network, about the music it plays.
    Music(miketune_core::remote::Heard),
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub enum Status {
    #[default]
    Idle,
    Running,
    Done(u64),
    Failed(String),
}

/// What the other devices of the account say on this network ([`miketune_core::nearby`]).
pub fn nearby() -> impl iced::futures::Stream<Item = Event> {
    use iced::futures::SinkExt;
    use miketune_core::nearby;
    iced::stream::channel(8, async |mut output| {
        let (tx, mut rx) = tokio::sync::mpsc::unbounded_channel();
        let listener = move || nearby::listen(|said| match said {
            nearby::Said::Changed(nearby::LISTS) => tx.send(Event::Nearby(false)).is_ok(),
            nearby::Said::Changed(nearby::HISTORY) => tx.send(Event::Nearby(true)).is_ok(),
            nearby::Said::Music(heard) => tx.send(Event::Music(heard)).is_ok(),
            _ => !tx.is_closed(),
        });
        if std::thread::Builder::new().name("nearby".into()).spawn(listener).is_err() {
            return;
        }
        while let Some(event) = rx.recv().await {
            if output.send(event).await.is_err() {
                break;
            }
        }
    })
}

#[derive(Default)]
pub struct Account {
    /// Who is signed in (shown from the last launch while the browser's cookies are read again).
    pub profile: Option<Profile>,
    /// The browser profile the cookies came from.
    source: String,
    /// Which of the browser's accounts (`datasyncId`), and all of them (read at sign-in).
    chosen: String,
    accounts: Vec<Identity>,
    choosing: bool,
    /// Signing in: the accounts are shown to pick one.
    picking: bool,
    /// The account waiting for the second click.
    switch_to: Option<String>,
    signing: bool,
    /// No browser is signed in to YouTube (after a click on "Sign in").
    no_browser: bool,
    status: Status,
    running: bool,
    /// The library's revision the account has (sent or read), the one when the running sync started, and the last
    /// one seen (a change restarts the wait before sending).
    sent: u64,
    started: u64,
    seen: u64,
    changed_at: Option<Instant>,
    /// When the last full sync ended, and when the next one is due.
    last_full: u64,
    next_full: u64,
    /// Syncs failed in a row, and when to try again.
    failures: u32,
    retry_at: u64,
    /// When each list was last read because its page was opened.
    fresh: HashMap<String, Instant>,
    /// When "Recently played" was last read.
    listens_at: Option<Instant>,
    /// Another device on the network has just changed something: a full sync is due.
    called: bool,
    /// Signed out while a sync was running: what it brings is dropped.
    forgotten: bool,
    /// The app is closing: it waits for the running sync until then.
    leaving: Option<Instant>,
    /// The erase waiting for its second click, and the last one done.
    confirm: Option<Clear>,
    cleared: Option<Clear>,
}

/// What the Data section erases.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Clear {
    History,
    All,
}

/// What's left to send once the window is closed ([`last_push`]).
static LAST: std::sync::Mutex<Option<(Music, Snapshot)>> = std::sync::Mutex::new(None);

/// After the window closed: sends the last changes made (else they'd wait for the next launch).
pub fn last_push() {
    let Some((music, here)) = LAST.lock().ok().and_then(|mut last| last.take()) else { return };
    let Ok(runtime) = tokio::runtime::Builder::new_multi_thread().worker_threads(1).enable_all().build() else { return };
    // Not in time: the next launch sends what's missing
    if let Ok(result) = runtime.block_on(async { tokio::time::timeout(LEAVE, music.sync(here, What::Push)).await }) {
        let mut library = miketune_core::Library::open();
        library.apply(result.changes);
        if let Some(state) = &result.state {
            library.commit(state);
        }
        library.flush();
    }
    runtime.shutdown_background();
}

fn now_ms() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0)
}

impl App {
    /// At launch: the account of last time, signed in again with the browser's cookies.
    pub fn account_start(&mut self) -> Task {
        let Some(saved) = Saved::load() else { return Task::none() };
        self.account.last_full = sync::last_sync();
        self.account.next_full = self.account.last_full + FULL_ON_RETURN;
        self.account.source = saved.source;
        // Signed in before accounts could be picked: asked now (one account: signed in at once, as before)
        if saved.account.is_empty() {
            return self.account_event(Event::SignIn);
        }
        self.account.chosen = saved.account;
        let pictures = saved.profile.avatar.iter().chain(&saved.profile.banner).cloned().collect();
        self.account.profile = Some(saved.profile);
        Task::batch([self.fetch(pictures), self.sign_in(true)])
    }

    fn sign_in(&mut self, quiet: bool) -> Task {
        let Some(music) = self.music.clone() else { return Task::none() };
        self.account.signing = true;
        self.account.no_browser = false;
        let (source, chosen) = (self.account.source.clone(), self.account.chosen.clone());
        Task::perform(async move { music.sign_in(source, chosen).await }, move |result| Message::Account(Event::SignedIn { quiet, result }))
    }

    /// Signs in as the account picked (empty: the browser's default one) with the cookies just read.
    fn use_account(&mut self, datasync: String) -> Task {
        let Some(music) = self.music.clone() else { return Task::none() };
        self.account.signing = true;
        let (source, accounts) = (self.account.source.clone(), self.account.accounts.clone());
        Task::perform(async move { music.use_account(source, accounts, &datasync).await.map(Some) }, |result| {
            Message::Account(Event::SignedIn { quiet: false, result })
        })
    }

    fn signed_in(&self) -> bool {
        self.music.as_ref().is_some_and(|m| m.signed_in())
    }

    pub fn account_event(&mut self, event: Event) -> Task {
        match event {
            Event::SignIn => {
                let Some(music) = self.music.clone() else { return Task::none() };
                self.account.signing = true;
                self.account.no_browser = false;
                self.account.status = Status::Idle;
                let source = self.account.source.clone();
                return Task::perform(async move { music.browser_accounts(source).await }, |found| Message::Account(Event::Found(found)));
            }
            Event::Found(found) => match found {
                Ok(Some((source, accounts))) => {
                    self.account.source = source;
                    let photos: Vec<String> = accounts.iter().filter_map(|a| a.photo.clone()).collect();
                    // Several accounts YouTube gives the lists of: the user picks one
                    if accounts.iter().filter(|a| a.has_channel).count() > 1 {
                        self.account.signing = false;
                        self.account.picking = true;
                        self.account.accounts = accounts;
                        return self.fetch(photos);
                    }
                    self.account.accounts = accounts;
                    return self.use_account(String::new());
                }
                Ok(None) => {
                    self.account.signing = false;
                    self.account.no_browser = true;
                }
                Err(e) => {
                    self.account.signing = false;
                    self.account.status = Status::Failed(e);
                }
            },
            Event::Pick(datasync) => {
                self.account.picking = false;
                return self.use_account(datasync);
            }
            Event::Banner(handle, Ok(banner)) => {
                if let Some(profile) = self.account.profile.as_mut().filter(|p| p.handle.as_ref() == Some(&handle)) {
                    profile.banner = banner.clone();
                    if let Some(mut saved) = Saved::load() {
                        saved.profile.banner = banner.clone();
                        saved.store();
                    }
                    return self.fetch(banner.into_iter().collect());
                }
            }
            Event::Banner(..) => {} // (offline: the one of last time stays)
            Event::CancelPick => {
                self.account.picking = false;
                self.account.accounts.clear();
                if let Some(music) = self.music.clone() {
                    return Task::perform(async move { music.sign_out().await }, |_| Message::Tick);
                }
            }
            Event::SignedIn { quiet, result } => {
                self.account.signing = false;
                match result {
                    Ok(Some(saved)) => {
                        self.account.source = saved.source;
                        self.account.chosen = saved.account;
                        let photos = saved.profile.avatar.iter().chain(&saved.profile.banner).cloned().chain(saved.accounts.iter().filter_map(|a| a.photo.clone())).collect();
                        self.account.accounts = saved.accounts;
                        let handle = saved.profile.handle.clone();
                        self.account.profile = Some(saved.profile);
                        let banner = match (self.music.clone(), handle) {
                            (Some(music), Some(handle)) => {
                                let of = handle.clone();
                                Task::perform(async move { music.banner(handle).await }, move |r| Message::Account(Event::Banner(of.clone(), r)))
                            }
                            _ => Task::none(),
                        };
                        let fetch = Task::batch([self.fetch(photos), banner]);
                        // Signing in by hand syncs at once; at launch, only if the last full sync is old
                        if !quiet {
                            self.account.next_full = 0;
                        }
                        return Task::batch([fetch, self.account_tick()]);
                    }
                    Ok(None) => {
                        self.lost_account();
                        self.account.no_browser = !quiet;
                    }
                    Err(e) if e == account::SIGNED_OUT => self.lost_account(),
                    // Offline: the profile stays shown, "Sync now" tries again
                    Err(e) => self.account.status = Status::Failed(e),
                }
            }
            Event::SignOut => {
                if let Some(music) = self.music.clone() {
                    self.library.flush();
                    Saved::forget();
                    self.account = Account { running: self.account.running, forgotten: self.account.running, ..Account::default() };
                    return Task::perform(async move { music.sign_out().await }, |_| Message::Tick);
                }
            }
            Event::Choose => {
                self.account.choosing = !self.account.choosing;
                self.account.switch_to = None;
            }
            Event::Switch(datasync) => {
                if datasync == self.account.chosen || !self.can_switch() {
                    return Task::none();
                }
                if self.account.switch_to.as_deref() != Some(datasync.as_str()) {
                    self.account.switch_to = Some(datasync);
                    return Task::none();
                }
                // The library here becomes the other account's: emptied, then filled by a first sync (a merge
                // with nothing, so nothing of one account goes to the other)
                self.library.clear_synced();
                self.library.flush();
                account::forget_sync();
                if matches!(self.place, crate::Place::Playlist(_) | crate::Place::AddSongs(_)) {
                    self.place = crate::Place::Account;
                }
                self.account.chosen = datasync;
                self.account.choosing = false;
                self.account.switch_to = None;
                self.account.status = Status::Idle;
                return self.sign_in(false);
            }
            Event::SyncNow => {
                if !self.signed_in() {
                    return self.sign_in(false);
                }
                if !self.account.running {
                    return self.start_sync(What::Full);
                }
            }
            Event::Listens(result) => {
                // (no network: what waits goes with the next sync)
                if let Ok(songs) = result
                    && self.signed_in()
                    && self.settings.listens
                    && !songs.is_empty()
                    && self.library.played_elsewhere(songs)
                {
                    return self.library_images();
                }
            }
            Event::Synced { what, result } => {
                self.account.running = false;
                if std::mem::take(&mut self.account.forgotten) {
                    return if self.account.leaving.is_some() { self.exit() } else { Task::none() };
                }
                let untouched = self.library.revision() == self.account.started;
                let nothing_waiting = self.account.started == self.account.sent;
                let result = *result;
                let any = !result.changes.is_empty();
                // What was read is applied even when a later part failed; what's remembered of the sync comes after
                self.library.apply(result.changes);
                if let Some(state) = &result.state {
                    self.library.commit(state);
                }
                // One list alone read: the other lists' changes still wait
                let all = matches!(what, What::Full | What::Push);
                if result.error.is_none() && (all || nothing_waiting) {
                    // Changed here during the sync: sent next
                    self.account.sent = if untouched { self.library.revision() } else { self.account.started };
                    if untouched {
                        self.account.seen = self.library.revision();
                    }
                }
                match result.error {
                    None => {
                        self.account.failures = 0;
                        self.account.retry_at = 0;
                        if what == What::Full {
                            self.account.last_full = now_ms();
                            self.account.status = Status::Done(self.account.last_full);
                        }
                    }
                    Some(e) if e == account::SIGNED_OUT => self.lost_account(),
                    // What wasn't sent stays waiting, and goes with the next try
                    Some(e) => {
                        self.account.failures += 1;
                        self.account.retry_at = now_ms() + (RETRY << (self.account.failures - 1).min(5)).min(FULL_EVERY);
                        if what == What::Full {
                            self.account.next_full = self.account.retry_at;
                            self.account.status = Status::Failed(e);
                        }
                    }
                }
                if self.account.leaving.is_some() {
                    return self.exit();
                }
                if any {
                    return self.library_images();
                }
            }
            Event::Tick => return self.account_tick(),
            Event::Music(heard) => return self.remote_heard(heard),
            Event::Nearby(history) => {
                if !self.signed_in() || self.account.signing {
                    return Task::none();
                }
                if history {
                    return self.sync_listens();
                }
                self.account.called = true;
                return self.account_tick();
            }
        }
        Task::none()
    }

    /// Not while a sync runs or changes wait to be sent: they'd go to the new account, or be lost for the old one.
    fn can_switch(&self) -> bool {
        !self.account.running && !self.account.signing && self.library.revision() == self.account.sent
    }

    /// The browser isn't signed in any more (or YouTube refused it): signed out here, the sync's bases kept.
    fn lost_account(&mut self) {
        Saved::clear();
        let note = self.account.no_browser;
        let (running, forgotten, leaving) = (self.account.running, self.account.forgotten, self.account.leaving);
        self.account = Account { no_browser: note, running, forgotten, leaving, ..Account::default() };
    }

    /// A full sync when due; else what changed here, a little after the last change.
    fn account_tick(&mut self) -> Task {
        if let Some(until) = self.account.leaving {
            return if Instant::now() >= until { self.exit() } else { Task::none() };
        }
        // Signing in (maybe as another account): nothing is sent to the one of before
        if self.account.running || self.account.signing || !self.signed_in() {
            return Task::none();
        }
        let now = now_ms();
        if now < self.account.retry_at {
            return Task::none();
        }
        // Behind other windows, the account is read less often
        let due = self.account.next_full + if self.focused || self.account.failures > 0 || self.account.next_full == 0 { 0 } else { FULL_BEHIND - FULL_EVERY };
        // (called by another device: at once, but not in a row)
        if now >= due || (self.account.called && now >= self.account.last_full + CALLED_GAP) {
            return self.start_sync(What::Full);
        }
        let revision = self.library.revision();
        if revision != self.account.seen {
            self.account.seen = revision;
            self.account.changed_at = Some(Instant::now());
        }
        if revision != self.account.sent && self.account.changed_at.is_none_or(|at| at.elapsed() >= PUSH_DELAY) {
            return self.start_sync(What::Push);
        }
        if !self.focused {
            return Task::none();
        }
        let listens = if self.account.listens_at.is_none_or(|at| at.elapsed() >= QUICK_EVERY) { self.sync_listens() } else { Task::none() };
        let shown = match &self.place {
            crate::Place::Favorites => Some((String::new(), What::Favorites)),
            crate::Place::Playlist(id) => Some((id.clone(), What::Playlist(id.clone()))),
            _ => None,
        };
        match shown {
            Some((key, what)) if self.account.fresh.get(&key).is_none_or(|at| at.elapsed() >= QUICK_EVERY) => Task::batch([listens, self.freshen(what)]),
            _ => listens,
        }
    }

    /// Back to the window: what changed elsewhere meanwhile is brought at once.
    pub fn account_focused(&mut self) -> Task {
        self.account.next_full = self.account.next_full.min(self.account.last_full + FULL_ON_RETURN);
        self.account_tick()
    }

    /// The page of a list synced with the account is opened: that list is read at once, alone.
    pub fn freshen(&mut self, what: What) -> Task {
        let key = match &what {
            What::Playlist(id) => id.clone(),
            _ => String::new(),
        };
        let ready = !self.account.running && !self.account.signing && self.signed_in() && now_ms() >= self.account.retry_at;
        if !ready || self.account.fresh.get(&key).is_some_and(|at| at.elapsed() < FRESH_EVERY) {
            return Task::none();
        }
        self.account.fresh.insert(key, Instant::now());
        self.start_sync(what)
    }

    /// The window is closed: the running sync ends first (minimized, a few seconds at most).
    pub fn leave(&mut self) -> Task {
        if self.account.leaving.is_some() {
            return Task::none();
        }
        self.note_listen();
        if !self.account.running {
            return self.exit();
        }
        self.account.leaving = Some(Instant::now() + LEAVE);
        if let Some(player) = &mut self.player {
            player.set_playing(false);
        }
        self.window.map(|id| iced::window::minimize(id, true)).unwrap_or_else(Task::none)
    }

    fn exit(&mut self) -> Task {
        self.remote_leave();
        self.keep(true);
        if let Some(player) = &mut self.player {
            player.close();
        }
        self.library.flush();
        // (a sync cut in the middle isn't followed by another: it could send the same songs twice)
        if !self.account.running && self.signed_in() && self.library.revision() != self.account.sent
            && let Ok(mut last) = LAST.lock()
        {
            *last = self.music.clone().map(|music| (music, self.snapshot()));
        }
        iced::exit()
    }

    fn snapshot(&self) -> Snapshot {
        Snapshot { favorites: self.library.favorites.clone(), playlists: self.library.playlists.clone(), albums: self.library.albums.clone() }
    }

    fn start_sync(&mut self, what: What) -> Task {
        let Some(music) = self.music.clone() else { return Task::none() };
        self.account.running = true;
        self.account.started = self.library.revision();
        if what == What::Full {
            self.account.called = false;
            self.account.status = Status::Running;
            self.account.next_full = now_ms() + FULL_EVERY;
        }
        let here = self.snapshot();
        // The last sync's memory is read from disk: once written
        let written = self.library.written();
        let asked = what.clone();
        // In a task of its own: a panic in a library (rustypipe has unwraps) ends as an error, not a sync left running
        let sync = async move {
            let run = async move {
                let _ = tokio::task::spawn_blocking(move || written.recv_timeout(Duration::from_secs(10))).await;
                music.sync(here, asked).await
            };
            tokio::spawn(run).await.unwrap_or_else(|e| Synced { error: Some(format!("sync: {e}")), ..Synced::default() })
        };
        let listens = if what == What::Full { self.sync_listens() } else { Task::none() };
        Task::batch([Task::perform(sync, move |result| Message::Account(Event::Synced { what, result: Box::new(result) })), listens])
    }

    /// "Recently played", both ways.
    fn sync_listens(&mut self) -> Task {
        self.account.listens_at = Some(Instant::now());
        let Some(music) = self.music.clone().filter(|_| self.settings.listens) else { return Task::none() };
        let here = self.library.recent_at.clone();
        Task::perform(async move { music.sync_listens(here).await }, |result| Message::Account(Event::Listens(result)))
    }

    /// The song was listened to: told to the account (at once, or later without network).
    pub fn listened(&self, id: String) -> Task {
        if !self.settings.listens || self.account.profile.is_none() {
            return Task::none();
        }
        let music = self.music.clone().filter(|_| self.signed_in() && !self.account.signing);
        let send = async move {
            miketune_core::listens::heard(&id);
            if let Some(music) = music {
                let _ = music.send_listens().await;
            }
        };
        Task::perform(send, |_| Message::Account(Event::Listens(Ok(Vec::new()))))
    }

    /// Erases the history, or all the data on this computer: on the second click.
    pub fn clear(&mut self, what: Clear) -> Task {
        // Not in the middle of a sync: it would write back what it read before
        if what == Clear::All && self.account.running {
            return Task::none();
        }
        if self.account.confirm != Some(what) {
            self.account.confirm = Some(what);
            self.account.cleared = None;
            return Task::none();
        }
        self.account.confirm = None;
        match what {
            Clear::History => {
                self.library.clear_history();
                self.journal.clear();
                self.stats = None;
            }
            Clear::All => {
                self.library.clear_all();
                self.forget_queue();
                self.library.flush();
                self.journal.clear();
                self.stats = None;
                account::forget_sync();
                if matches!(self.place, crate::Place::Playlist(_) | crate::Place::AddSongs(_)) {
                    self.place = crate::Place::Account;
                }
            }
        }
        self.account.cleared = Some(what);
        // "For you" starts over from what's left
        self.suggestions = Default::default();
        self.suggested_for = None;
        self.suggest()
    }

    /// An account's picture and words, in the lists.
    fn identity_line<'a>(&'a self, identity: &'a Identity, words: iced::widget::Column<'a, Message>) -> iced::widget::Row<'a, Message> {
        row![self.art(identity.photo.as_deref(), 40.0, 20.0.into(), icons::person()), words].spacing(14).align_y(Alignment::Center)
    }

    /// Before signing in: which of the browser's accounts (one click signs in).
    fn picker(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let mut list = column![].spacing(4).width(Length::Fill);
        for identity in &self.account.accounts {
            let dim = if identity.has_channel { 1.0 } else { 0.45 };
            let mut words = column![text(identity.name.as_str()).size(15).font(style::BOLD).color(TEXTE.scale_alpha(dim))].spacing(2).width(Length::Fill);
            if let Some(by) = &identity.byline {
                words = words.push(text(by.as_str()).size(13).color(GRIS.scale_alpha(dim)));
            }
            if !identity.has_channel {
                words = words.push(text(t.yt_no_channel).size(13).color(style::ROUX_CLAIR.scale_alpha(dim)));
            }
            let on = identity.has_channel.then(|| Message::Account(Event::Pick(identity.datasync.clone())));
            list = list.push(button(self.identity_line(identity, words)).on_press_maybe(on).padding([8, 12]).width(Length::Fill).style(style::item(false, 14.0)));
        }
        let cancel = button(text(t.cancel).size(14).font(style::BOLD).color(TEXTE)).on_press(Message::Account(Event::CancelPick)).padding([9, 18]).style(style::capsule(false));
        column![
            crate::widgets::disc(icons::person(), 96.0, 44.0, style::white(0.1), TEXTE, None),
            text(t.yt_pick).size(22).font(style::EXTRABOLD).color(TEXTE),
            text(t.yt_pick_text).size(14).color(GRIS).center(),
            list,
            cancel,
        ]
        .spacing(12)
        .align_x(Alignment::Center)
        .max_width(460)
        .into()
    }

    /// The browser's other accounts: "Change account", then one line each (the one in use checked).
    fn switcher(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let toggle = button(text(t.yt_switch).size(14).font(style::BOLD).color(TEXTE))
            .on_press(Message::Account(Event::Choose))
            .padding([9, 18])
            .style(style::capsule(self.account.choosing));
        if !self.account.choosing {
            return toggle.into();
        }
        let free = self.can_switch();
        let mut list = column![].spacing(4);
        for identity in &self.account.accounts {
            let current = identity.datasync == self.account.chosen;
            let asking = self.account.switch_to.as_deref() == Some(identity.datasync.as_str());
            let usable = identity.has_channel || current;
            let dim = if usable { 1.0 } else { 0.45 };
            let mut words = column![text(identity.name.as_str()).size(15).font(style::BOLD).color(TEXTE.scale_alpha(dim))].spacing(2).width(Length::Fill);
            if let Some(by) = &identity.byline {
                words = words.push(text(by.as_str()).size(13).color(GRIS.scale_alpha(dim)));
            }
            let note = if !identity.has_channel {
                Some(t.yt_no_channel)
            } else if asking {
                Some(t.yt_switch_text)
            } else {
                None
            };
            if let Some(note) = note {
                words = words.push(text(note).size(13).color(style::ROUX_CLAIR.scale_alpha(dim)));
            }
            let mut line = self.identity_line(identity, words);
            if current {
                line = line.push(text("✓").size(18).font(style::BOLD).color(style::ROUX_CLAIR));
            } else if asking {
                line = line.push(text(t.confirm_again).size(13).font(style::EXTRABOLD).color(style::ROUX_CLAIR));
            }
            let on = (usable && !current && free).then(|| Message::Account(Event::Switch(identity.datasync.clone())));
            list = list.push(button(line).on_press_maybe(on).padding([8, 12]).width(Length::Fill).style(style::item(asking, 14.0)));
        }
        let mut section = column![toggle, list].spacing(10);
        if !free {
            section = section.push(text(t.yt_switch_wait).size(13).color(GRIS));
        }
        section.into()
    }

    /// Data: erase the history, or everything on this computer (the YouTube account isn't touched).
    fn data_section(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let line = |what: Clear, title: &'static str, about: &'static str, done: &'static str| {
            let asking = self.account.confirm == Some(what);
            let label = if asking { t.confirm_again } else { t.clear };
            let enabled = !(what == Clear::All && self.account.running);
            let action = button(text(label).size(14).font(style::EXTRABOLD).color(if asking { style::ENCRE } else { style::ROUX_CLAIR }))
                .on_press_maybe(enabled.then_some(Message::Clear(what)))
                .padding([9, 18])
                .style(style::capsule(asking));
            let note = if self.account.cleared == Some(what) { done } else { about };
            let words = column![text(title).size(15).font(style::BOLD).color(TEXTE), text(note).size(13).color(GRIS)].spacing(3).width(Length::Fill);
            row![words, action].spacing(16).align_y(Alignment::Center)
        };
        let section = column![
            text(t.data).size(18).font(style::BOLD).color(TEXTE),
            line(Clear::History, t.clear_history, t.clear_history_text, t.history_cleared),
            line(Clear::All, t.clear_all, t.clear_all_text, t.all_cleared),
        ]
        .spacing(16)
        .max_width(620);
        let card = container(section).padding(22).style(style::filled(style::SURFACE, 16.0));
        container(card).center_x(Length::Fill).padding(iced::Padding { top: 12.0, ..iced::Padding::ZERO }).into()
    }

    /// The Account page: who is signed in and the sync, or how to sign in.
    pub fn account_page(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let pill = |label: &'static str, on: Option<Message>| {
            button(container(text(label).size(14).font(style::EXTRABOLD)).center_x(Length::Fill)).on_press_maybe(on).padding([11, 26]).style(style::pill)
        };
        let title = text(t.account).size(32).font(style::BOLD).color(TEXTE);
        let body: Element<'_, Message> = match &self.account.profile {
            Some(profile) => {
                let status = match &self.account.status {
                    Status::Running => t.yt_syncing.to_string(),
                    Status::Failed(e) => t.yt_sync_failed.replace("%s", e),
                    Status::Done(at) => t.yt_synced.replace("%s", &i18n::time_of_day(*at)),
                    Status::Idle if self.account.last_full > 0 => t.yt_synced.replace("%s", &i18n::time_of_day(self.account.last_full)),
                    Status::Idle => t.yt_never.to_string(),
                };
                let mut who = column![text(profile.name.as_str()).size(24).font(style::EXTRABOLD).color(TEXTE)].spacing(4);
                if let Some(handle) = &profile.handle {
                    who = who.push(text(handle.as_str()).size(15).color(GRIS));
                }
                let failed = matches!(self.account.status, Status::Failed(_));
                who = who.push(text(status).size(13).font(style::BOLD).color(if failed { style::ROUX_CLAIR } else { GRIS }));
                let line = container(row![self.art(profile.avatar.as_deref(), 96.0, 48.0.into(), icons::person()), who].spacing(22).align_y(Alignment::Center)).padding(22).width(Length::Fill);
                // The channel's banner, on top of the card
                let banner = profile.banner.as_ref().and_then(|url| self.thumbnails.get(url)).map(|handle| {
                    iced::widget::image(handle.clone())
                        .width(Length::Fill)
                        .height(130)
                        .content_fit(iced::ContentFit::Cover)
                        .border_radius(style::image_corners(iced::border::top(22)))
                });
                let card = container(column![].push(banner).push(line)).width(Length::Fill).style(style::filled(style::SURFACE, 16.0));
                let busy = self.account.running || self.account.signing;
                let buttons = row![
                    pill(if busy { t.yt_syncing } else { t.yt_sync_now }, (!busy).then_some(Message::Account(Event::SyncNow))),
                    button(text(t.yt_sign_out).size(14).font(style::BOLD)).on_press(Message::Account(Event::SignOut)).padding([10, 20]).style(style::capsule(false)),
                ]
                .spacing(12)
                .align_y(Alignment::Center);
                let mut page = column![card, text(t.yt_sign_in_text).size(14).color(TEXTE), buttons].spacing(18).max_width(620);
                if self.account.accounts.len() > 1 {
                    page = page.push(self.switcher());
                }
                let on = self.settings.listens;
                let listens = crate::settings::line(t.yt_listens, Some(t.yt_listens_text), crate::settings::switch(on, Message::Setting(crate::settings::Change::Listens(!on))));
                page = page.push(container(listens).padding([16, 22]).width(Length::Fill).style(style::filled(style::SURFACE, 16.0)));
                let page = page.push(text(t.yt_account_note).size(13).color(GRIS));
                container(page).center_x(Length::Fill).into()
            }
            None if self.account.picking => container(self.picker()).center_x(Length::Fill).into(),
            None => {
                let mut page = column![
                    crate::widgets::disc(icons::person(), 96.0, 44.0, style::white(0.1), TEXTE, None),
                    text(t.yt_sign_in).size(22).font(style::EXTRABOLD).color(TEXTE),
                    text(t.yt_sign_in_text).size(15).color(TEXTE).center(),
                    text(t.yt_browser_text).size(14).color(GRIS).center(),
                    text(t.yt_warning_text).size(13).color(style::ROUX_CLAIR).center(),
                ]
                .spacing(12)
                .align_x(Alignment::Center)
                .max_width(460);
                if self.account.no_browser {
                    page = page.push(text(t.yt_no_browser).size(14).font(style::BOLD).color(style::ROUX_CLAIR).center());
                }
                if let Status::Failed(e) = &self.account.status {
                    page = page.push(text(e.as_str()).size(13).color(style::ROUX_CLAIR).center());
                }
                let signing = self.account.signing;
                page = page.push(space().height(4)).push(pill(if signing { t.yt_signing_in } else { t.yt_sign_in }, (!signing).then_some(Message::Account(Event::SignIn))));
                container(page).center_x(Length::Fill).into()
            }
        };
        // The title on the left, as on the other pages; the rest in the middle of the panel
        let content = column![title, body, self.data_section()].spacing(24).padding([28, 34]).width(Length::Fill);
        style::panel(scrollable(content).style(style::scrollbar).height(Length::Fill).width(Length::Fill))
    }
}

type Task = iced::Task<Message>;
