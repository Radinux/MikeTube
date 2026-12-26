//! The sidebar (Android's `WideSidebar`) and the pages it opens.

use iced::widget::{Space, button, column, container, row, scrollable, space, text, text_input};
use iced::{Alignment, Element, Length, Padding};
use miketune_core::Track;

use crate::style::{self, GRIS, TEXTE};
use crate::widgets::{empty_cat, icon};
use crate::{App, Kind, List, Message, Place, clock, i18n, icons};

/// Width of the sidebar.
const SIDEBAR_WIDTH: f32 = 236.0;

impl App {
    /// The glass sidebar: the app's name, the dock's tabs, then your favorites and playlists.
    pub fn sidebar(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let header = row![
            crate::crisp::crisp(icons::mascot(), 34.0, 34.0),
            text("MikeTune").size(20).font(style::EXTRABOLD).color(TEXTE)
        ]
        .spacing(10)
        .align_y(Alignment::Center)
        .padding(Padding { left: 8.0, bottom: 14.0, ..Padding::ZERO });

        let tab = |place: Place, handle, label: &'static str| {
            let on = self.place == place;
            let glyph = container(icon(handle, 22.0, if on { style::ROUX_CLAIR } else { TEXTE })).center(36);
            self.side_item(glyph.into(), label, on, Message::Go(place))
        };
        let tabs = column![
            tab(Place::Home, icons::home(), t.home),
            tab(Place::Search, icons::search(), t.search_tab),
            tab(Place::Library, icons::library(), t.library),
            tab(Place::Account, icons::person(), t.account),
            tab(Place::Settings, icons::settings(), t.settings),
        ];
        let divider = container(container(space()).width(Length::Fill).height(1).style(style::filled(style::white(0.1), 0.0))).padding(12);
        let playlists = row![
            text(t.playlists).size(13).font(style::EXTRABOLD).color(GRIS).width(Length::Fill),
            button(container(icon(icons::plus(), 20.0, TEXTE)).center(Length::Fill)).on_press(Message::NewPlaylist(None)).width(34).height(34).padding(0).style(style::bare),
        ]
        .align_y(Alignment::Center)
        .padding(Padding { left: 12.0, bottom: 4.0, ..Padding::ZERO });
        let favorite_art = self.library.favorites.iter().find(|f| !f.live).and_then(|f| f.thumbnail.as_deref());
        let heart = self.art(favorite_art, 36.0, 9.0.into(), icons::heart_filled());
        let mut items = column![self.side_item(heart, t.favorites, self.place == Place::Favorites, Message::Go(Place::Favorites))];
        for playlist in self.library.pinned_first() {
            let place = Place::Playlist(playlist.id.clone());
            let cover = self.art(crate::home::thumbs(&playlist.items).first().copied(), 36.0, 9.0.into(), icons::music());
            items = items.push(self.side_item(cover, &playlist.name, self.place == place, Message::Go(place)));
        }
        let list = scrollable(items).style(style::scrollbar).height(Length::Fill);

        let tint = iced::Color::from_rgba8(0x10, 0x0D, 0x0B, 0.4);
        let content = container(column![header, tabs, divider, playlists, list]).width(Length::Fill).height(Length::Fill).padding([14, 10]);
        container(crate::liquid::glass(content, 30.0, tint))
            .width(SIDEBAR_WIDTH)
            .height(Length::Fill)
            .style(style::tinted(30.0, tint))
            .into()
    }

    /// A line of the sidebar: its picture and its name, lit when it's the open place.
    fn side_item<'a>(&self, leading: Element<'a, Message>, label: &'a str, selected: bool, on_press: Message) -> Element<'a, Message> {
        let label = text(label)
            .size(15)
            .font(if selected { style::EXTRABOLD } else { style::BOLD })
            .color(if selected { style::ROUX_CLAIR } else { TEXTE })
            .wrapping(text::Wrapping::None);
        button(row![leading, container(label).width(Length::Fill).clip(true)].spacing(12).align_y(Alignment::Center))
            .on_press(on_press)
            .padding([5, 8])
            .width(Length::Fill)
            .style(style::item(selected, 16.0))
            .into()
    }

    /// What the sidebar opened.
    pub fn page(&self) -> Element<'_, Message> {
        match &self.place {
            Place::Search => {
                let mut page = column![self.search_row()].spacing(12);
                if let Some(panel) = self.suggestions_panel() {
                    page = page.push(panel);
                }
                if !self.asked.is_empty() {
                    page = page.push(self.kinds());
                }
                page.push(self.results_panel()).into()
            }
            Place::Home => self.home(),
            Place::Library => self.library_page(),
            Place::Account => self.account_page(),
            Place::Settings => self.settings_page(),
            Place::AddSongs(id) => self.add_page(id),
            place => self.list_page(place),
        }
    }

    /// The search field (on the Home's greeting line, and on top of the Search page; Ctrl+F).
    pub fn search_field(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let field = text_input(t.search, &self.query)
            .id(crate::SEARCH)
            .on_input(Message::Query)
            .on_submit(Message::Search)
            .size(16)
            .padding(4)
            .style(style::search);
        let content = container(row![icon(icons::search(), 21.0, GRIS), field].spacing(12).align_y(Alignment::Center)).padding([0, 18]).center_y(Length::Fill).width(Length::Fill);
        // (on the Home it lies on the page's panel: glass on glass, a little lighter)
        container(crate::liquid::glass(content, 24.0, style::white(0.09)))
            .height(48)
            .width(Length::Fill)
            .style(style::glass(24.0))
            .into()
    }

    /// The search field and, beside it, the button that recognizes the song playing around.
    pub fn search_row(&self) -> Element<'_, Message> {
        let listen = crate::widgets::disc(icons::listen(), 48.0, 22.0, style::white(0.1), TEXTE, Some(Message::Recognize));
        row![self.search_field(), listen].spacing(10).align_y(Alignment::Center).into()
    }

    /// What YouTube Music suggests for what is being typed (a click searches it).
    fn suggestions_panel(&self) -> Option<Element<'_, Message>> {
        if !self.typing || self.terms.is_empty() {
            return None;
        }
        let mut list = iced::widget::Column::new().spacing(2);
        for term in self.terms.iter().take(8) {
            let line = row![icon(icons::search(), 17.0, GRIS), text(term.as_str()).size(15).font(style::BOLD).color(TEXTE).wrapping(text::Wrapping::None)]
                .spacing(14)
                .align_y(Alignment::Center);
            list = list.push(button(container(line).clip(true)).on_press(Message::Suggestion(term.clone())).padding([10, 14]).width(Length::Fill).style(style::item(false, 14.0)));
        }
        Some(container(list).padding(8).width(Length::Fill).style(style::glass(24.0)).into())
    }

    /// Songs | Albums | Artists.
    fn kinds(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let chip = |kind: Kind, label: &'static str| {
            let on = self.kind == kind;
            button(text(label).size(14).font(if on { style::EXTRABOLD } else { style::BOLD })).on_press(Message::Kind(kind)).padding([8, 18]).style(style::capsule(on))
        };
        row![chip(Kind::Songs, t.songs), chip(Kind::Albums, t.albums), chip(Kind::Artists, t.artists)].spacing(8).into()
    }

    /// The cards found, or the wait, or nothing found.
    fn found_cards<'a>(&self, found: Option<Vec<Element<'a, Message>>>) -> Element<'a, Message> {
        let t = i18n::texts();
        match found {
            None => container(text(t.searching).size(15).color(GRIS)).center(Length::Fill).into(),
            Some(cards) if cards.is_empty() => empty_cat(t.no_results, ""),
            Some(cards) => scrollable(self.grid(cards).padding([14, 14])).style(style::scrollbar).height(Length::Fill).width(Length::Fill).into(),
        }
    }

    fn results_panel(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let inner: Element<'_, Message> = if self.kind == Kind::Albums && !self.asked.is_empty() {
            self.found_cards(self.found_albums.as_ref().map(|list| list.iter().map(|a| self.album_card(a, 1.0)).collect()))
        } else if self.kind == Kind::Artists && !self.asked.is_empty() {
            self.found_cards(self.found_artists.as_ref().map(|list| list.iter().map(|a| self.artist_card(a, 1.0)).collect()))
        } else if self.searching {
            container(text(t.searching).size(15).color(GRIS)).center(Length::Fill).into()
        } else if self.results.is_empty() {
            empty_cat(if self.searched { t.no_results } else { t.pick }, if self.searched { "" } else { t.empty })
        } else {
            let playing_id = self.current().map(|c| c.id.as_str());
            let rows = self.results.iter().enumerate().map(|(i, track)| self.track_row(track, playing_id == Some(track.id.as_str()), Message::Play(List::Results, i), Some(Message::TrackMenu(List::Results, i))));
            scrollable(column(rows).spacing(2).padding([10, 14])).style(style::scrollbar).height(Length::Fill).into()
        };
        crate::liquid::panel(inner)
    }

    /// A song in a list: cover, title, artist · album, duration.
    /// `menu`: the song's menu (the ⋮ button, or a right click).
    pub fn track_row<'a>(&'a self, track: &'a Track, playing: bool, on_press: Message, menu: Option<Message>) -> Element<'a, Message> {
        let subtitle = match &track.album {
            Some(album) => format!("{} · {}", track.artists, album),
            None => track.artists.clone(),
        };
        let line = row![
            self.cover(track.thumbnail.as_deref(), 46.0, 10.0),
            column![
                text(&track.title)
                    .size(15)
                    .font(style::BOLD)
                    .color(if playing { style::ROUX_CLAIR } else { TEXTE })
                    .wrapping(text::Wrapping::None),
                text(subtitle).size(13).color(GRIS).wrapping(text::Wrapping::None),
            ]
            .spacing(3)
            .width(Length::Fill)
            .clip(true),
            if playing { crate::widgets::playing_bars(self.playing()) } else { Space::new().width(0).into() },
            text(track.duration.map(|d| clock(d as f64)).unwrap_or_default()).size(13).color(GRIS),
        ]
        .spacing(14)
        .align_y(Alignment::Center);
        let row_button = button(line).on_press(on_press).padding([7, 10]).width(Length::Fill).style(style::row(playing));
        match menu {
            Some(menu) => {
                let dots = crate::widgets::symbol(icons::more(), 36.0, 20.0, GRIS, Some(menu.clone()));
                iced::widget::mouse_area(row![row_button, dots].spacing(2).align_y(Alignment::Center)).on_right_press(menu).into()
            }
            None => row![row_button, Space::new().width(4)].into(),
        }
    }
}
