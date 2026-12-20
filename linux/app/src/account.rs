//! The YouTube account in the app: signing in from the web browser, the Account page, and when the sync runs (the
//! sync itself is in `miketune_core::account`).

use std::time::{Duration, Instant};

use iced::widget::{button, column, container, row, scrollable, space, text};
use iced::{Alignment, Element, Length};
use miketune_core::account::{self, Change, Profile, Saved, Snapshot};

use crate::style::{self, GRIS, TEXTE};
use crate::{App, Message, i18n, icons};

/// A full sync (reading the account) at most this often, on its own.
const FULL_EVERY: u64 = 15 * 60_000;
/// What changed here is sent this long after the last change.
const PUSH_DELAY: Duration = Duration::from_secs(8);

#[derive(Debug, Clone)]
pub enum Event {
    SignIn,
    /// `quiet`: the sign-in at launch (with the profile used last time).
    SignedIn { quiet: bool, result: Result<Option<Saved>, String> },
    SignOut,
    SyncNow,
    Synced { full: bool, result: Result<Vec<Change>, String> },
    Tick,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub enum Status {
    #[default]
    Idle,
    Running,
    Done(u64),
    Failed(String),
}

#[derive(Default)]
pub struct Account {
    /// Who is signed in (shown from the last launch while the browser's cookies are read again).
    pub profile: Option<Profile>,
    /// The browser profile the cookies came from.
    source: String,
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

fn now_ms() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0)
}

impl App {
    /// At launch: the account of last time, signed in again with the browser's cookies.
    pub fn account_start(&mut self) -> Task {
        let Some(saved) = Saved::load() else { return Task::none() };
        self.account.last_full = account::last_sync();
        self.account.next_full = self.account.last_full + FULL_EVERY;
        self.account.source = saved.source;
        let avatar = saved.profile.avatar.clone();
        self.account.profile = Some(saved.profile);
        Task::batch([self.fetch(avatar.into_iter().collect()), self.sign_in(true)])
    }

    fn sign_in(&mut self, quiet: bool) -> Task {
        let Some(music) = self.music.clone() else { return Task::none() };
        self.account.signing = true;
        self.account.no_browser = false;
        let source = self.account.source.clone();
        Task::perform(async move { music.sign_in(source).await }, move |result| Message::Account(Event::SignedIn { quiet, result }))
    }

    fn signed_in(&self) -> bool {
        self.music.as_ref().is_some_and(|m| m.signed_in())
    }

    pub fn account_event(&mut self, event: Event) -> Task {
        match event {
            Event::SignIn => return self.sign_in(false),
            Event::SignedIn { quiet, result } => {
                self.account.signing = false;
                match result {
                    Ok(Some(saved)) => {
                        self.account.source = saved.source;
                        let avatar = saved.profile.avatar.clone();
                        self.account.profile = Some(saved.profile);
                        let fetch = self.fetch(avatar.into_iter().collect());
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
                    Saved::forget();
                    self.account = Account::default();
                    return Task::perform(async move { music.sign_out().await }, |_| Message::Tick);
                }
            }
            Event::SyncNow => {
                if !self.signed_in() {
                    return self.sign_in(false);
                }
                if !self.account.running {
                    return self.start_sync(true);
                }
            }
            Event::Synced { full, result } => {
                self.account.running = false;
                match result {
                    Ok(changes) => {
                        let untouched = self.library.revision() == self.account.started;
                        let any = !changes.is_empty();
                        self.library.apply(changes);
                        // Changed here during the sync: sent next
                        self.account.sent = if untouched { self.library.revision() } else { self.account.started };
                        self.account.seen = self.library.revision();
                        if full {
                            self.account.last_full = now_ms();
                            self.account.status = Status::Done(self.account.last_full);
                        }
                        if any {
                            return self.library_images();
                        }
                    }
                    Err(e) if e == account::SIGNED_OUT => self.lost_account(),
                    Err(e) => {
                        // A send that failed is left to the next full sync (it compares with the base)
                        self.account.sent = self.account.started;
                        if full {
                            self.account.status = Status::Failed(e);
                        }
                    }
                }
            }
            Event::Tick => return self.account_tick(),
        }
        Task::none()
    }

    /// The browser isn't signed in any more (or YouTube refused it): signed out here, the sync's bases kept.
    fn lost_account(&mut self) {
        Saved::clear();
        let note = self.account.no_browser;
        self.account = Account { no_browser: note, ..Account::default() };
    }

    /// A full sync when due; else what changed here, a little after the last change.
    fn account_tick(&mut self) -> Task {
        if self.account.running || !self.signed_in() {
            return Task::none();
        }
        if now_ms() >= self.account.next_full {
            return self.start_sync(true);
        }
        let revision = self.library.revision();
        if revision != self.account.seen {
            self.account.seen = revision;
            self.account.changed_at = Some(Instant::now());
        }
        if revision != self.account.sent && self.account.changed_at.is_none_or(|at| at.elapsed() >= PUSH_DELAY) {
            return self.start_sync(false);
        }
        Task::none()
    }

    fn start_sync(&mut self, full: bool) -> Task {
        let Some(music) = self.music.clone() else { return Task::none() };
        self.account.running = true;
        self.account.started = self.library.revision();
        if full {
            self.account.status = Status::Running;
            self.account.next_full = now_ms() + FULL_EVERY;
        }
        let here = Snapshot { favorites: self.library.favorites.clone(), playlists: self.library.playlists.clone(), albums: self.library.albums.clone() };
        Task::perform(async move { music.sync(here, full).await }, move |result| Message::Account(Event::Synced { full, result }))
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
            Clear::History => self.library.clear_history(),
            Clear::All => {
                self.library.clear_all();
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
            text(t.data).size(18).font(style::EXTRABOLD).color(TEXTE),
            line(Clear::History, t.clear_history, t.clear_history_text, t.history_cleared),
            line(Clear::All, t.clear_all, t.clear_all_text, t.all_cleared),
        ]
        .spacing(16)
        .max_width(620);
        let card = container(section).padding(22).style(style::filled(style::white(0.04), 22.0));
        container(card).center_x(Length::Fill).padding(iced::Padding { top: 12.0, ..iced::Padding::ZERO }).into()
    }

    /// The Account page: who is signed in and the sync, or how to sign in.
    pub fn account_page(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let pill = |label: &'static str, on: Option<Message>| {
            button(container(text(label).size(14).font(style::EXTRABOLD)).center_x(Length::Fill)).on_press_maybe(on).padding([11, 26]).style(style::pill)
        };
        let title = text(t.account).size(30).font(style::EXTRABOLD).color(TEXTE);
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
                let card = container(row![self.art(profile.avatar.as_deref(), 96.0, 48.0.into(), icons::person()), who].spacing(22).align_y(Alignment::Center))
                    .padding(22)
                    .width(Length::Fill)
                    .style(style::filled(style::white(0.06), 22.0));
                let busy = self.account.running || self.account.signing;
                let buttons = row![
                    pill(if busy { t.yt_syncing } else { t.yt_sync_now }, (!busy).then_some(Message::Account(Event::SyncNow))),
                    button(text(t.yt_sign_out).size(14).font(style::BOLD)).on_press(Message::Account(Event::SignOut)).padding([10, 20]).style(style::capsule(false)),
                ]
                .spacing(12)
                .align_y(Alignment::Center);
                let page = column![card, text(t.yt_sign_in_text).size(14).color(TEXTE), buttons, text(t.yt_account_note).size(13).color(GRIS)].spacing(18).max_width(620);
                container(page).center_x(Length::Fill).into()
            }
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
                let signing = self.account.signing;
                page = page.push(space().height(4)).push(pill(if signing { t.yt_signing_in } else { t.yt_sign_in }, (!signing).then_some(Message::Account(Event::SignIn))));
                container(page).center_x(Length::Fill).into()
            }
        };
        // The title on the left, as on the other pages; the rest in the middle of the panel
        let content = column![title, body, self.data_section()].spacing(24).padding([28, 34]).width(Length::Fill);
        container(scrollable(content).style(style::scrollbar).height(Length::Fill).width(Length::Fill))
            .width(Length::Fill)
            .height(Length::Fill)
            .padding(style::inset(24.0))
            .style(style::glass(24.0))
            .into()
    }
}

type Task = iced::Task<Message>;
