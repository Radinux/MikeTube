//! A playlist's tools, as on Android: its order (sorted by title, artist or album), the Edit mode (remove, move),
//! the suggestions under it (each one added steers the next ones) and the Add page (search, or songs suggested
//! from the playlist).

use std::collections::HashMap;
use std::time::Duration;

use iced::widget::{Column, Space, button, column, container, row, scrollable, text, text_input};
use iced::{Alignment, Element, Length, Padding};
use miketune_core::Track;
use miketune_core::library::sorted;

use crate::style::{self, GRIS, TEXTE};
use crate::widgets::{empty_cat, icon, symbol};
use crate::{App, List, Message, Place, Sheet, i18n, icons};

/// Suggestions under a playlist.
const SUGGESTED: usize = 6;
/// Songs added from the suggestions that seed the next ones (the latest first).
const MAX_PICKED: usize = 3;
/// Songs suggested on the Add page.
const ADD_SUGGESTED: usize = 40;
/// The Add page's search field.
pub const ADD_FIELD: &str = "add-songs";

#[derive(Debug, Clone)]
pub enum Event {
    SortMenu(String),
    Sort(String, Option<&'static str>),
    Edit(String),
    Done,
    Remove(String, usize),
    /// A song of the playlist one place up (-1) or down (+1).
    Move(String, usize, i32),
    /// The radios of a playlist's seeds, for its suggestions (`add`: the Add page's).
    Radios { id: String, add: bool, lists: Vec<(String, f32, Vec<Track>)> },
    /// A suggestion added: on top of the playlist, and it seeds the next ones.
    Pick(String, Track),
    /// The Add page: a song added or taken out.
    Toggle(String, Track),
    Query(String),
    Search(u64),
    Results(u64, Result<Vec<Track>, String>),
    ClearQuery,
}

#[derive(Default)]
pub struct Tools {
    /// The playlist in Edit mode.
    pub editing: Option<String>,
    /// The sorted playlists (by id), made again when the library changes.
    ordered: HashMap<String, Vec<Track>>,
    ordered_at: Option<u64>,
    /// Suggestions under each playlist (`None`: on the way), the songs picked from them, the radios already asked.
    suggestions: HashMap<String, Option<Vec<Track>>>,
    picked: HashMap<String, Vec<String>>,
    radios: HashMap<String, Vec<Track>>,
    /// The Add page: what's typed, its results (`None`: on the way), the request they answer, the suggested songs.
    pub query: String,
    results: Option<Vec<Track>>,
    request: u64,
    add_suggested: HashMap<String, Option<Vec<Track>>>,
}

/// Picks `n` of `items` at random.
fn some<T: Clone>(items: &[T], n: usize) -> Vec<T> {
    let mut pool = items.to_vec();
    let mut out = Vec::new();
    while !pool.is_empty() && out.len() < n {
        out.push(pool.swap_remove(crate::random(pool.len())));
    }
    out
}

impl App {
    /// The songs of a playlist as shown (and played): sorted if it is.
    pub fn ordered(&self, id: &str) -> Option<&[Track]> {
        match self.tools.ordered.get(id) {
            Some(list) => Some(list),
            None => self.library.playlist(id).map(|p| p.items.as_slice()),
        }
    }

    /// The sorted playlists made again after a change of the library.
    pub fn refresh_order(&mut self) {
        let revision = self.library.revision();
        if self.tools.ordered_at == Some(revision) {
            return;
        }
        self.tools.ordered_at = Some(revision);
        self.tools.ordered = self.library.playlists.iter().filter(|p| p.sort.is_some()).map(|p| (p.id.clone(), sorted(&p.items, p.sort.as_deref()))).collect();
    }

    /// The songs the Add page shows (search results, or suggested ones).
    pub fn add_list(&self, id: &str) -> Option<&[Track]> {
        if self.tools.query.trim().is_empty() {
            self.tools.add_suggested.get(id).and_then(|s| s.as_deref())
        } else {
            self.tools.results.as_deref()
        }
    }

    pub fn suggested(&self, id: &str) -> Option<&[Track]> {
        self.tools.suggestions.get(id).and_then(|s| s.as_deref())
    }

    /// Asks the radios of a playlist's seeds: for the suggestions under it (the picked ones, its first two, four
    /// at random), or for the Add page (three at random).
    pub fn suggest_for(&mut self, id: &str, add: bool) -> Task {
        let Some(playlist) = self.library.playlist(id) else { return Task::none() };
        let ids: Vec<String> = playlist.items.iter().map(|t| t.id.clone()).filter(|v| v.len() == 11).collect();
        if ids.is_empty() {
            return Task::none();
        }
        let mut seeds: Vec<(String, f32)> = Vec::new();
        let mut seed = |id: &String, weight: f32| {
            if !seeds.iter().any(|(s, _)| s == id) {
                seeds.push((id.clone(), weight));
            }
        };
        if add {
            some(&ids, 3).iter().for_each(|v| seed(v, 1.0));
        } else {
            let picked = self.tools.picked.get(id).cloned().unwrap_or_default();
            picked.iter().take(MAX_PICKED).enumerate().for_each(|(i, v)| seed(v, 3.0 - 0.7 * i as f32));
            ids.iter().take(2).for_each(|v| seed(v, 1.2));
            some(&ids, 4).iter().for_each(|v| seed(v, 1.0));
        }
        let Some(music) = self.music.clone() else { return Task::none() };
        if add {
            self.tools.add_suggested.insert(id.to_string(), None);
        } else {
            self.tools.suggestions.entry(id.to_string()).or_insert(None);
        }
        let known: HashMap<String, Vec<Track>> = seeds.iter().filter_map(|(s, _)| Some((s.clone(), self.tools.radios.get(s)?.clone()))).collect();
        let id = id.to_string();
        Task::perform(
            async move {
                let mut lists = Vec::new();
                for (seed, weight) in seeds {
                    let radio = match known.get(&seed) {
                        Some(radio) => radio.clone(),
                        None => music.radio(&seed).await.unwrap_or_default(),
                    };
                    lists.push((seed, weight, radio));
                }
                lists
            },
            move |lists| Message::Playlist(Event::Radios { id: id.clone(), add, lists }),
        )
    }

    pub fn playlist_event(&mut self, event: Event) -> Task {
        match event {
            Event::SortMenu(id) => self.sheet = Some(Sheet::Sort(id)),
            Event::Sort(id, sort) => {
                self.sheet = None;
                self.library.set_sort(&id, sort);
            }
            Event::Edit(id) => self.tools.editing = Some(id),
            Event::Done => self.tools.editing = None,
            Event::Remove(id, i) => {
                if let Some(track) = self.library.playlist(&id).and_then(|p| p.items.get(i)).cloned() {
                    self.library.remove_from_playlist(&id, &track.id);
                    return self.library_images();
                }
            }
            Event::Move(id, i, step) => {
                if let Some(to) = i.checked_add_signed(step as isize) {
                    self.library.move_track(&id, i, to);
                }
            }
            Event::Radios { id, add, lists } => {
                let Some(playlist) = self.library.playlist(&id) else { return Task::none() };
                for (seed, _, radio) in &lists {
                    if !radio.is_empty() {
                        self.tools.radios.insert(seed.clone(), radio.clone());
                    }
                }
                let inside = |t: &Track| playlist.items.iter().any(|i| i.id == t.id);
                let songs: Vec<Track> = if add {
                    // The radios one song each in turn, without doubles nor the playlist's songs
                    let longest = lists.iter().map(|(_, _, r)| r.len()).max().unwrap_or(0);
                    let mut out: Vec<Track> = Vec::new();
                    for i in 0..longest {
                        for (_, _, radio) in &lists {
                            if let Some(t) = radio.get(i).filter(|t| !t.live && !inside(t) && !out.iter().any(|o| o.id == t.id)) {
                                out.push(t.clone());
                            }
                        }
                    }
                    out.truncate(ADD_SUGGESTED);
                    out
                } else {
                    // Each radio votes for its songs (its first ones more), weighted by its seed
                    let mut scores: HashMap<String, (f32, Track)> = HashMap::new();
                    for (seed, weight, radio) in &lists {
                        let n = radio.len().max(1) as f32;
                        for (rank, t) in radio.iter().enumerate().filter(|(_, t)| t.id != *seed && !t.live && !inside(t)) {
                            let entry = scores.entry(t.id.clone()).or_insert((0.0, t.clone()));
                            entry.0 += weight * (1.0 - 0.5 * rank as f32 / n);
                        }
                    }
                    let mut ranked: Vec<(f32, Track)> = scores.into_values().collect();
                    ranked.sort_by(|a, b| b.0.total_cmp(&a.0));
                    ranked.into_iter().take(SUGGESTED).map(|(_, t)| t).collect()
                };
                let urls = songs.iter().filter_map(|t| t.thumbnail.clone()).collect();
                if add {
                    self.tools.add_suggested.insert(id, Some(songs));
                } else {
                    self.tools.suggestions.insert(id, Some(songs));
                }
                return self.fetch(urls);
            }
            Event::Pick(id, track) => {
                if self.library.add_to_playlist(&id, &track) {
                    let picked = self.tools.picked.entry(id.clone()).or_default();
                    picked.retain(|v| *v != track.id);
                    picked.insert(0, track.id.clone());
                }
                if let Some(Some(list)) = self.tools.suggestions.get_mut(&id) {
                    list.retain(|t| t.id != track.id);
                }
                return Task::batch([self.suggest_for(&id, false), self.library_images()]);
            }
            Event::Toggle(id, track) => {
                if !self.library.add_to_playlist(&id, &track) {
                    self.library.remove_from_playlist(&id, &track.id);
                }
                return self.library_images();
            }
            Event::Query(query) => {
                self.tools.query = query;
                self.tools.request += 1;
                if self.tools.query.trim().is_empty() {
                    self.tools.results = None;
                    return Task::none();
                }
                // Asked once the typing calms down
                let request = self.tools.request;
                return Task::perform(tokio::time::sleep(Duration::from_millis(400)), move |_| Message::Playlist(Event::Search(request)));
            }
            Event::Search(request) => {
                if request != self.tools.request {
                    return Task::none();
                }
                self.tools.results = None;
                let Some(music) = self.music.clone() else { return Task::none() };
                let query = self.tools.query.trim().to_string();
                return Task::perform(async move { music.search(&query).await }, move |r| Message::Playlist(Event::Results(request, r)));
            }
            Event::Results(request, result) => {
                if request == self.tools.request {
                    let songs = result.unwrap_or_default();
                    let urls = songs.iter().filter_map(|t| t.thumbnail.clone()).collect();
                    self.tools.results = Some(songs);
                    return self.fetch(urls);
                }
            }
            Event::ClearQuery => {
                self.tools.query.clear();
                self.tools.results = None;
                self.tools.request += 1;
            }
        }
        Task::none()
    }

    /// Opening the Add page: an empty search, songs suggested from the playlist.
    pub fn open_add(&mut self, id: &str) -> Task {
        self.tools.query.clear();
        self.tools.results = None;
        Task::batch([self.suggest_for(id, true), iced::widget::operation::focus(ADD_FIELD)])
    }

    /// Opening a playlist: its suggestions, once.
    pub fn open_playlist(&mut self, id: &str) -> Task {
        if self.tools.editing.as_deref() != Some(id) {
            self.tools.editing = None;
        }
        if self.tools.suggestions.contains_key(id) {
            return Task::none();
        }
        self.suggest_for(id, false)
    }

    /// Add | Edit | Details, under the playlist's header.
    pub fn playlist_chips(&self, id: &str) -> Element<'_, Message> {
        let t = i18n::texts();
        let chip = |glyph, label: &'static str, message: Message| {
            button(container(row![icon(glyph, 18.0, TEXTE), text(label).size(14).font(style::BOLD)].spacing(8).align_y(Alignment::Center)).center_x(Length::Fill))
                .on_press(message)
                .padding([9, 12])
                .width(Length::Fill)
                .style(style::capsule(false))
        };
        let chips = row![
            chip(icons::plus(), t.playlist_add_songs, Message::Go(Place::AddSongs(id.to_string()))),
            chip(icons::pencil(), t.playlist_edit, Message::Playlist(Event::Edit(id.to_string()))),
            chip(icons::info(), t.playlist_details, Message::PlaylistMenu(id.to_string())),
        ]
        .spacing(6);
        container(chips).max_width(520).into()
    }

    /// The sort button: the order shown.
    pub fn sort_button(&self, id: &str, sort: Option<&str>) -> Element<'_, Message> {
        let label = row![icon(icons::sort(), 18.0, TEXTE), text(sort_label(sort)).size(14).font(style::BOLD)].spacing(8).align_y(Alignment::Center);
        button(label).on_press(Message::Playlist(Event::SortMenu(id.to_string()))).padding([10, 16]).style(style::capsule(sort.is_some())).into()
    }

    /// The Edit mode's rows: ⊖ removes, the arrows move (in the playlist's own order).
    pub fn edit_rows(&self, id: &str) -> Element<'_, Message> {
        let Some(playlist) = self.library.playlist(id) else { return Space::new().into() };
        let last = playlist.items.len().saturating_sub(1);
        let rows = playlist.items.iter().enumerate().map(|(i, track)| {
            let remove = symbol(icons::minus_circle(), 36.0, 22.0, style::ROUX_CLAIR, Some(Message::Playlist(Event::Remove(id.to_string(), i))));
            let up = symbol(icons::chevron_up(), 34.0, 20.0, TEXTE, (i > 0).then(|| Message::Playlist(Event::Move(id.to_string(), i, -1))));
            let down = symbol(icons::chevron_down(), 34.0, 20.0, TEXTE, (i < last).then(|| Message::Playlist(Event::Move(id.to_string(), i, 1))));
            let label = column![
                text(&track.title).size(15).font(style::BOLD).color(TEXTE).wrapping(text::Wrapping::None),
                text(&track.artists).size(13).color(GRIS).wrapping(text::Wrapping::None)
            ]
            .spacing(3)
            .width(Length::Fill)
            .clip(true);
            row![remove, self.cover(track.thumbnail.as_deref(), 46.0, 10.0), label, up, down].spacing(12).align_y(Alignment::Center).padding([5, 10]).into()
        });
        Column::with_children(rows).spacing(2).padding(Padding { top: 0.0, right: 14.0, bottom: 20.0, left: 14.0 }).into()
    }

    /// The suggestions under a playlist, each with its +.
    pub fn suggestions_section(&self, id: &str) -> Option<Element<'_, Message>> {
        let t = i18n::texts();
        let state = self.tools.suggestions.get(id)?;
        if state.as_ref().is_some_and(|s| s.is_empty()) {
            return None;
        }
        let mut section = column![
            text(t.playlist_suggestions).size(17).font(style::EXTRABOLD).color(TEXTE),
            text(t.playlist_suggestions_hint).size(13).color(GRIS)
        ]
        .spacing(4)
        .padding(Padding { top: 6.0, left: 24.0, right: 24.0, bottom: 8.0 });
        let body: Element<'_, Message> = match state {
            None => container(text(t.loading).size(14).color(GRIS)).padding([14, 24]).into(),
            Some(list) => {
                let playing_id = self.current().map(|c| c.id.as_str());
                let rows = list.iter().enumerate().map(|(i, track)| {
                    let add = crate::widgets::disc(icons::plus(), 36.0, 20.0, style::white(0.12), TEXTE, Some(Message::Playlist(Event::Pick(id.to_string(), track.clone()))));
                    row![self.track_row(track, playing_id == Some(track.id.as_str()), Message::Play(List::Suggestions(id.to_string()), i), None), add]
                        .spacing(6)
                        .align_y(Alignment::Center)
                        .into()
                });
                Column::with_children(rows).spacing(2).padding(Padding { top: 0.0, right: 14.0, bottom: 20.0, left: 14.0 }).into()
            }
        };
        section = section.push(Space::new().height(0));
        Some(column![section, body].into())
    }

    /// The Add page: search songs, or pick among the ones suggested from the playlist.
    pub fn add_page(&self, id: &str) -> Element<'_, Message> {
        let t = i18n::texts();
        let Some(playlist) = self.library.playlist(id) else { return empty_cat(t.playlist_empty, "") };
        let searching = !self.tools.query.trim().is_empty();
        let field = text_input(t.add_songs_search, &self.tools.query).id(ADD_FIELD).on_input(|q| Message::Playlist(Event::Query(q))).size(16).padding(4).style(style::search);
        let mut bar = row![icon(icons::search(), 21.0, GRIS), field].spacing(12).align_y(Alignment::Center);
        if searching {
            bar = bar.push(symbol(icons::close(), 30.0, 18.0, GRIS, Some(Message::Playlist(Event::ClearQuery))));
        }
        let bar = container(bar).height(48).width(Length::Fill).padding([0, 18]).align_y(Alignment::Center).style(style::glass(24.0));
        let back = symbol(icons::chevron_left(), 40.0, 24.0, TEXTE, Some(Message::Go(Place::Playlist(id.to_string()))));
        let title = row![back, text(t.add_songs_title.replace("%s", &playlist.name)).size(26).font(style::EXTRABOLD).color(TEXTE).wrapping(text::Wrapping::None)]
            .spacing(8)
            .align_y(Alignment::Center);
        let mut head = column![title, bar].spacing(14).padding(Padding { top: 24.0, left: 24.0, right: 24.0, bottom: 8.0 });
        let seeds = playlist.items.iter().any(|t| t.id.len() == 11);
        if !searching && seeds {
            head = head.push(text(t.add_songs_suggested).size(14).font(style::EXTRABOLD).color(GRIS));
        }
        let body: Element<'_, Message> = if !searching && !seeds {
            container(empty_cat(t.add_songs_search, t.add_songs_empty_hint)).height(260).into()
        } else {
            match self.add_list(id) {
                None => container(text(t.loading).size(15).color(GRIS)).padding([20, 24]).into(),
                Some(list) => {
                    let playing_id = self.current().map(|c| c.id.as_str());
                    let rows = list.iter().enumerate().map(|(i, track)| {
                        let added = playlist.items.iter().any(|p| p.id == track.id);
                        let toggle = if added {
                            crate::widgets::disc(icons::check(), 36.0, 20.0, style::ROUX, style::ENCRE, Some(Message::Playlist(Event::Toggle(id.to_string(), track.clone()))))
                        } else {
                            crate::widgets::disc(icons::plus(), 36.0, 20.0, style::white(0.12), TEXTE, Some(Message::Playlist(Event::Toggle(id.to_string(), track.clone()))))
                        };
                        row![self.track_row(track, playing_id == Some(track.id.as_str()), Message::Play(List::Page(Place::AddSongs(id.to_string())), i), None), toggle]
                            .spacing(6)
                            .align_y(Alignment::Center)
                            .into()
                    });
                    Column::with_children(rows).spacing(2).padding(Padding { top: 0.0, right: 14.0, bottom: 20.0, left: 14.0 }).into()
                }
            }
        };
        container(scrollable(column![head, body]).style(style::scrollbar).height(Length::Fill))
            .width(Length::Fill)
            .height(Length::Fill)
            .padding(style::inset(24.0))
            .style(style::glass(24.0))
            .into()
    }

    /// The sort window: the playlist's own order, or by title, artist, album.
    pub fn sort_sheet(&self, id: &str) -> Element<'_, Message> {
        let t = i18n::texts();
        let current = self.library.playlist(id).and_then(|p| p.sort.clone());
        let mut list = column![row![icon(icons::sort(), 22.0, style::ROUX_CLAIR), text(t.sort_menu).size(20).font(style::EXTRABOLD).color(TEXTE)].spacing(10).align_y(Alignment::Center)].spacing(4);
        for sort in [None, Some("titre"), Some("artiste"), Some("album")] {
            let on = current.as_deref() == sort;
            let mut line = row![text(sort_label(sort)).size(15).font(if on { style::EXTRABOLD } else { style::BOLD }).color(if on { style::ROUX_CLAIR } else { TEXTE }).width(Length::Fill)]
                .align_y(Alignment::Center);
            if on {
                line = line.push(icon(icons::check(), 20.0, style::ROUX_CLAIR));
            }
            list = list.push(button(line).on_press(Message::Playlist(Event::Sort(id.to_string(), sort))).padding([12, 14]).width(Length::Fill).style(style::item(on, 14.0)));
        }
        list.into()
    }
}

fn sort_label(sort: Option<&str>) -> &'static str {
    let t = i18n::texts();
    match sort {
        Some("titre") => t.sort_title,
        Some("artiste") => t.sort_artist,
        Some("album") => t.sort_album,
        _ => t.sort_custom,
    }
}

type Task = iced::Task<Message>;
