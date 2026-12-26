//! The Home (Android's `MusicHome`): hello, the quick access tiles, then the shelves (for you, your mixes,
//! recently played, your library, your favorites). Also the library page and the pages of a list of songs
//! (favorites, a playlist, a mix, an album, an artist).

use iced::border::Radius;
use iced::widget::scrollable::{Direction, Scrollbar};
use iced::widget::{Column, Space, button, column, container, image, row, scrollable, svg, text};
use iced::{Alignment, Background, Border, Color, Element, Length, Padding};
use miketune_core::foryou::{Mix, MixKind};
use miketune_core::{Track, music::sized};

use crate::style::{self, GRIS, TEXTE};
use crate::widgets::{empty_cat, icon, symbol};
use crate::{App, List, Message, Place, Shown, i18n, icons};

/// The cards of the shelves.
const CARD: f32 = 140.0;
/// A shelf's side padding and the space between its cards; a card is CARD + 2 × 6 of button padding.
const SHELF_PADDING: f32 = 14.0;
const SHELF_SPACING: f32 = 2.0;
/// How far from the edge a card's center starts fading, and how faint it gets.
const FADE: f32 = 150.0;
const MIN_OPACITY: f32 = 0.12;
const SIDEBAR: f32 = 236.0;
/// The live radios' cards (16:9, as on Android).
const LIVE_WIDTH: f32 = 220.0;
const LIVE_HEIGHT: f32 = 124.0;
/// The live radios' shelf (its scroll goes back to the start when the mood changes).
pub const LIVES: &str = "lives";

/// The first 4 different pictures of a list (a playlist's mosaic), else fewer.
pub fn thumbs(items: &[Track]) -> Vec<&str> {
    let mut picked: Vec<&str> = Vec::with_capacity(4);
    for url in items.iter().filter_map(|t| t.thumbnail.as_deref()) {
        if !picked.contains(&url) {
            picked.push(url);
            if picked.len() == 4 {
                break;
            }
        }
    }
    picked
}

/// A saved album's picture at the size of a card.
pub fn card_size(url: &str) -> String {
    sized(url, 288)
}

/// The picture at the top of an album's or artist's page.
pub fn header_size(url: &str) -> String {
    sized(url, 480)
}

fn corners(top_left: f32, top_right: f32, bottom_right: f32, bottom_left: f32) -> Radius {
    Radius { top_left, top_right, bottom_right, bottom_left }
}

impl App {
    /// A picture, or `glyph` on a warm tile while there's none (or it loads).
    pub fn art(&self, url: Option<&str>, size: f32, radius: Radius, glyph: svg::Handle) -> Element<'_, Message> {
        self.art_faded(url, size, radius, glyph, 1.0)
    }

    /// [`App::art`] at `opacity` (the cards fading at a shelf's edge).
    fn art_faded(&self, url: Option<&str>, size: f32, radius: Radius, glyph: svg::Handle, opacity: f32) -> Element<'_, Message> {
        match url.and_then(|u| self.thumbnails.get(u)) {
            Some(handle) => image(handle.clone())
                .width(size)
                .height(size)
                .content_fit(iced::ContentFit::Cover)
                .border_radius(style::image_corners(radius))
                .opacity(opacity)
                .into(),
            None => container(icon(glyph, size * 0.42, style::alpha(TEXTE, 0.7 * opacity)))
                .center(size)
                .style(move |_| container::Style {
                    background: Some(Background::Color(Color::from_rgba8(0x2B, 0x1A, 0x12, opacity))),
                    border: Border { radius, ..Border::default() },
                    ..container::Style::default()
                })
                .into(),
        }
    }

    /// A list's cover: the mosaic of its first 4 pictures, else its only one, else `glyph`.
    pub fn mosaic(&self, items: &[Track], size: f32, radius: f32, glyph: svg::Handle) -> Element<'_, Message> {
        self.mosaic_faded(items, size, radius, glyph, 1.0)
    }

    fn mosaic_faded(&self, items: &[Track], size: f32, radius: f32, glyph: svg::Handle, opacity: f32) -> Element<'_, Message> {
        let urls = thumbs(items);
        if urls.len() == 4
            && let Some(handle) = self.mosaics.get(&crate::mosaic::key(&urls))
        {
            return image(handle.clone())
                .width(size)
                .height(size)
                .content_fit(iced::ContentFit::Cover)
                .border_radius(style::image_corners(radius))
                .opacity(opacity)
                .into();
        }
        if urls.len() < 4 {
            return self.art_faded(urls.first().copied(), size, radius.into(), glyph, opacity);
        }
        let half = size / 2.0;
        let cell = |i: usize, r: Radius| self.art_faded(Some(urls[i]), half, r, icons::music(), opacity);
        column![
            row![cell(0, corners(radius, 0.0, 0.0, 0.0)), cell(1, corners(0.0, radius, 0.0, 0.0))],
            row![cell(2, corners(0.0, 0.0, 0.0, radius)), cell(3, corners(0.0, 0.0, radius, 0.0))],
        ]
        .into()
    }

    /// Where the queue comes from is lit (title in orange), as the Android app's little bars.
    fn playing_from(&self, list: &List) -> bool {
        self.from.as_ref() == Some(list) && self.current().is_some()
    }

    /// The width the page has (the window minus the sidebar and the margins).
    fn page_width(&self) -> f32 {
        (self.width - SIDEBAR - 32.0).max(300.0)
    }

    /// How visible the card `i` of a shelf is: the cards reaching an edge fade out while the shelf goes on that
    /// way (to the right, or to the left once scrolled), telling there's more without a scrollbar.
    fn fade(&self, shelf: &'static str, count: usize, i: usize) -> f32 {
        self.fade_sized(shelf, count, i, CARD)
    }

    /// [`App::fade`] for cards `card` wide.
    fn fade_sized(&self, shelf: &'static str, count: usize, i: usize, card: f32) -> f32 {
        let stride = card + 12.0 + SHELF_SPACING;
        let offset = self.shelves.get(shelf).copied().unwrap_or(0.0);
        // The shelf's width: the page inside the glass panel's inset
        let width = self.page_width() - 2.0 * style::inset(24.0);
        let content = 2.0 * SHELF_PADDING + count as f32 * stride - SHELF_SPACING;
        let center = SHELF_PADDING + i as f32 * stride + (card + 12.0) / 2.0 - offset;
        let edge = |distance: f32| (distance / FADE).clamp(MIN_OPACITY, 1.0);
        let more_right = ((content - offset - width) / 80.0).clamp(0.0, 1.0);
        let more_left = (offset / 80.0).clamp(0.0, 1.0);
        let right = 1.0 - (1.0 - edge(width - center)) * more_right;
        let left = 1.0 - (1.0 - edge(center)) * more_left;
        right.min(left)
    }

    pub fn home(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let library = &self.library;
        let mut page = Column::new().spacing(22).padding(Padding { top: 24.0, bottom: 28.0, ..Padding::ZERO });
        // Hello on the left, the search on the right (the phone has its search circles there)
        let greeting = text(t.greeting(i18n::hour())).size(30).font(style::EXTRABOLD).color(TEXTE).width(Length::Fill).wrapping(text::Wrapping::None);
        let search = container(self.search_row()).width(438);
        page = page.push(row![greeting, search].spacing(20).align_y(Alignment::Center).padding([0, 20]));
        page = page.push(self.quick_tiles());

        let suggested = &self.suggestions.tracks;
        if !suggested.is_empty() {
            let n = suggested.len();
            let cards = suggested.iter().enumerate().map(|(i, t)| {
                let o = self.fade("for_you", n, i);
                self.card(self.art_faded(t.thumbnail.as_deref(), CARD, 12.0.into(), icons::music(), o), &t.title, t.artists.clone(), false, false, o, Message::Play(List::Suggested, i))
            });
            page = page.push(shelf("for_you", t.for_you, None, cards));
        }
        let mixes = &self.suggestions.mixes;
        if !mixes.is_empty() {
            let cards = mixes.iter().enumerate().map(|(i, m)| {
                let o = self.fade("mixes", mixes.len(), i);
                let place = Place::Mix(m.id.clone());
                let lit = self.playing_from(&List::Page(place.clone()));
                self.card(self.mosaic_faded(&m.tracks, CARD, 12.0, icons::music(), o), mix_title(m), t.count(m.tracks.len()), lit, false, o, Message::Go(place))
            });
            page = page.push(shelf("mixes", t.your_mixes, None, cards));
        }
        if !library.recent.is_empty() {
            let n = library.recent.len();
            let cards = library.recent.iter().enumerate().map(|(i, t)| {
                let o = self.fade("recent", n, i);
                self.card(self.art_faded(t.thumbnail.as_deref(), CARD, 12.0.into(), icons::music(), o), &t.title, t.artists.clone(), false, false, o, Message::Radio(List::Recent, i))
            });
            page = page.push(shelf("recent", t.recent, None, cards));
        }
        let n = self.library_count();
        page = page.push(shelf("library", t.your_library, Some(Message::Go(Place::Library)), self.library_cards(|i| self.fade("library", n, i), Shown::All)));
        if !library.favorites.is_empty() {
            let n = library.favorites.len();
            let cards = library.favorites.iter().enumerate().map(|(i, t)| {
                let o = self.fade("favorites", n, i);
                let art = iced::widget::stack![self.art_faded(t.thumbnail.as_deref(), CARD, 12.0.into(), icons::music(), o), container(favorite_badge(o)).align_right(CARD).padding(8)];
                self.card(art.into(), &t.title, t.artists.clone(), false, false, o, Message::Play(List::Page(Place::Favorites), i))
            });
            page = page.push(shelf("favorites", t.your_favorites, None, cards));
        }
        page = page.push(self.moods());
        page = page.push(self.lives_shelf());
        panel(scrollable(page).style(style::scrollbar).height(Length::Fill).into())
    }

    /// Your library, then your playlists, then your last songs: 6 tiles at most, 2 to 4 a row.
    fn quick_tiles(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let library = &self.library;
        let favorite_art = library.favorites.iter().find(|f| !f.live).and_then(|f| f.thumbnail.as_deref());
        let mut tiles: Vec<Element<'_, Message>> = vec![
            self.tile(self.art(None, 56.0, left(), icons::library()), t.your_library, false, Message::Go(Place::Library)),
            self.tile(self.art(favorite_art, 56.0, left(), icons::heart_filled()), t.favorites, self.playing_from(&List::Page(Place::Favorites)), Message::Go(Place::Favorites)),
        ];
        for playlist in library.pinned_first().into_iter().take(3) {
            let place = Place::Playlist(playlist.id.clone());
            let lit = self.playing_from(&List::Page(place.clone()));
            tiles.push(self.tile(self.mosaic_left(&playlist.items), &playlist.name, lit, Message::Go(place)));
        }
        let room = 6usize.saturating_sub(tiles.len());
        for (i, track) in library.recent.iter().enumerate().take(room) {
            tiles.push(self.tile(self.art(track.thumbnail.as_deref(), 56.0, left(), icons::music()), &track.title, false, Message::Radio(List::Recent, i)));
        }
        let columns = ((self.page_width() - 40.0) / 170.0).floor().clamp(2.0, 4.0) as usize;
        let mut rows = Column::new().spacing(8).padding([0, 20]);
        let mut tiles = tiles.into_iter().peekable();
        while tiles.peek().is_some() {
            let mut line = row![].spacing(8);
            for _ in 0..columns {
                line = line.push(match tiles.next() {
                    Some(tile) => tile,
                    None => Space::new().width(Length::Fill).into(),
                });
            }
            rows = rows.push(line);
        }
        rows.into()
    }

    /// A playlist's picture on a tile: one picture with its left corners round (no mosaic this small).
    fn mosaic_left(&self, items: &[Track]) -> Element<'_, Message> {
        self.art(thumbs(items).first().copied(), 56.0, left(), icons::music())
    }

    fn tile<'a>(&'a self, art: Element<'a, Message>, title: &'a str, lit: bool, on_press: Message) -> Element<'a, Message> {
        let label = text(title)
            .size(13)
            .font(style::EXTRABOLD)
            .color(if lit { style::ROUX_CLAIR } else { TEXTE })
            .line_height(1.15)
            .wrapping(text::Wrapping::WordOrGlyph);
        let mut line = row![art, container(label).padding([0, 10]).height(56).width(Length::Fill).align_y(Alignment::Center).clip(true)].align_y(Alignment::Center);
        if lit {
            line = line.push(container(crate::widgets::playing_bars(self.playing())).padding(Padding { right: 10.0, ..Padding::ZERO }));
        }
        button(line)
            .on_press(on_press)
            .padding(0)
            .height(56)
            .width(Length::Fill)
            .style(style::tile)
            .into()
    }

    /// A square card: its picture, title and subtitle (round for an artist).
    #[allow(clippy::too_many_arguments)]
    fn card<'a>(&'a self, art: Element<'a, Message>, title: impl text::IntoFragment<'a>, subtitle: String, lit: bool, round: bool, opacity: f32, on_press: Message) -> Element<'a, Message> {
        let title = text(title)
            .size(14)
            .font(if lit { style::EXTRABOLD } else { style::BOLD })
            .color(style::alpha(if lit { style::ROUX_CLAIR } else { TEXTE }, opacity))
            .wrapping(text::Wrapping::None);
        let art: Element<'a, Message> = if lit {
            let bars = container(crate::widgets::playing_bars(self.playing())).center(32).style(style::filled(style::alpha(iced::Color::BLACK, 0.55 * opacity), 16.0));
            iced::widget::stack![art, container(bars).padding(8).align_bottom(CARD)].into()
        } else {
            art
        };
        let mut content = column![art, container(title).padding(Padding { top: 4.0, ..Padding::ZERO }).width(CARD).clip(true)].spacing(4);
        if !subtitle.is_empty() {
            content = content.push(container(text(subtitle).size(12).color(style::alpha(GRIS, opacity)).wrapping(text::Wrapping::None)).width(CARD).clip(true));
        }
        if round {
            content = content.align_x(Alignment::Center);
        }
        button(content).on_press(on_press).padding(6).style(style::card).into()
    }

    /// How many cards [`App::library_cards`] makes.
    fn library_count(&self) -> usize {
        let library = &self.library;
        2 + library.playlists.len() + library.albums.len() + library.artists.len()
    }

    /// New playlist, favorites, your playlists, saved albums and artists (`fade`: the opacity of card `i`).
    fn library_cards(&self, fade: impl Fn(usize) -> f32, shown: Shown) -> Vec<Element<'_, Message>> {
        let t = i18n::texts();
        let library = &self.library;
        let mut cards = Vec::with_capacity(self.library_count());
        let all = shown == Shown::All;
        if all || shown == Shown::Playlists {
        let o = fade(0);
        cards.push(self.card(self.art_faded(None, CARD, 12.0.into(), icons::plus(), o), t.new_playlist, String::new(), false, false, o, Message::NewPlaylist(None)));
        let favorite_art = library.favorites.iter().find(|f| !f.live).and_then(|f| f.thumbnail.as_deref());
        let favorites = library.favorites.iter().filter(|f| !f.live).count();
        let o = fade(1);
        cards.push(self.card(
            self.art_faded(favorite_art, CARD, 12.0.into(), icons::heart_filled(), o),
            t.favorites,
            t.count(favorites),
            self.playing_from(&List::Page(Place::Favorites)),
            false,
            o,
            Message::Go(Place::Favorites),
        ));
        for playlist in &library.playlists {
            let o = fade(cards.len());
            let place = Place::Playlist(playlist.id.clone());
            let lit = self.playing_from(&List::Page(place.clone()));
            cards.push(self.card(self.mosaic_faded(&playlist.items, CARD, 12.0, icons::music(), o), &playlist.name, t.count(playlist.items.len()), lit, false, o, Message::Go(place)));
        }
        }
        let albums = if all || shown == Shown::Albums { library.albums.as_slice() } else { &[] };
        let artists = if all || shown == Shown::Artists { library.artists.as_slice() } else { &[] };
        for album in albums {
            let o = fade(cards.len());
            cards.push(self.album_card(album, o));
        }
        for artist in artists {
            let o = fade(cards.len());
            cards.push(self.artist_card(artist, o));
        }
        cards
    }

    pub fn album_card<'a>(&'a self, album: &'a miketune_core::Album, o: f32) -> Element<'a, Message> {
        let url = album.thumbnail.as_deref().map(card_size);
        let art = self.art_faded(url.as_deref(), CARD, 12.0.into(), icons::album(), o);
        let on_press = album.id.clone().map(|id| Message::Go(Place::Album(id))).unwrap_or(Message::Go(Place::Library));
        self.card(art, &album.title, album.artist.clone(), false, false, o, on_press)
    }

    pub fn artist_card<'a>(&'a self, artist: &'a miketune_core::Artist, o: f32) -> Element<'a, Message> {
        let art = self.art_faded(artist.avatar.as_deref(), CARD, (CARD / 2.0).into(), icons::person(), o);
        let on_press = artist.id.clone().map(|id| Message::Go(Place::Artist(id))).unwrap_or(Message::Go(Place::Library));
        self.card(art, &artist.name, i18n::texts().artist.to_string(), false, true, o, on_press)
    }

    /// Cards in as many columns as the page holds.
    pub fn grid<'a>(&self, cards: Vec<Element<'a, Message>>) -> Column<'a, Message> {
        let columns = (((self.page_width() - 40.0) + 14.0) / (CARD + 12.0 + 14.0)).floor().max(1.0) as usize;
        let mut grid = Column::new().spacing(14).padding([0, 14]);
        let mut cards = cards.into_iter().peekable();
        while cards.peek().is_some() {
            let mut line = row![].spacing(14);
            for card in cards.by_ref().take(columns) {
                line = line.push(card);
            }
            grid = grid.push(line);
        }
        grid
    }

    /// Everything you keep, in a grid.
    pub fn library_page(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let grid = self.grid(self.library_cards(|_| 1.0, self.shown));
        let title = container(text(t.your_library).size(30).font(style::EXTRABOLD).color(TEXTE)).padding([0, 20]);
        let chip = |shown: Shown, label: &'static str| {
            let on = self.shown == shown;
            button(text(label).size(14).font(if on { style::EXTRABOLD } else { style::BOLD })).on_press(Message::Show(shown)).padding([8, 18]).style(style::capsule(on))
        };
        let chips = row![chip(Shown::All, t.all), chip(Shown::Playlists, t.playlists), chip(Shown::Albums, t.albums), chip(Shown::Artists, t.artists)].spacing(8).padding([0, 20]);
        let title = column![title, chips].spacing(14);
        panel(scrollable(column![title, grid].spacing(18).padding(Padding { top: 24.0, bottom: 28.0, ..Padding::ZERO })).style(style::scrollbar).height(Length::Fill).into())
    }

    /// A list of songs with its header: favorites, a playlist, a mix, an album, an artist.
    pub fn list_page(&self, place: &Place) -> Element<'_, Message> {
        let t = i18n::texts();
        let list = List::Page(place.clone());
        let library = &self.library;
        let (kind, title, subtitle, cover, round): (&str, String, String, Element<'_, Message>, bool) = match place {
            Place::Favorites => {
                let art = library.favorites.iter().find(|f| !f.live).and_then(|f| f.thumbnail.as_deref());
                (t.playlist, t.favorites.to_string(), t.count(library.favorites.len()), self.art(art, 168.0, 18.0.into(), icons::heart_filled()), false)
            }
            Place::Playlist(id) => match library.playlist(id) {
                Some(p) => (t.playlist, p.name.clone(), t.count(p.items.len()), self.mosaic(&p.items, 168.0, 18.0, icons::music()), false),
                None => return panel(empty_cat(t.playlist_empty, "")),
            },
            Place::Mix(id) => match self.suggestions.mixes.iter().find(|m| &m.id == id) {
                Some(m) => (t.playlist, mix_title(m), mix_text(m), self.mosaic(&m.tracks, 168.0, 18.0, icons::music()), false),
                None => return panel(empty_cat(t.your_mixes, t.loading)),
            },
            Place::Album(id) | Place::Artist(id) => {
                let artist = matches!(place, Place::Artist(_));
                match self.collections.get(id) {
                    None => return panel(container(text(t.loading).size(15).color(GRIS)).center(Length::Fill).into()),
                    Some(Err(e)) => return panel(empty_cat(t.no_results, e)),
                    Some(Ok(c)) => {
                        let url = c.cover.as_deref().map(header_size);
                        let radius = if artist { 84.0 } else { 18.0 };
                        let art = self.art(url.as_deref(), 168.0, radius.into(), if artist { icons::person() } else { icons::album() });
                        let subtitle = if artist { t.count(c.tracks.len()) } else { format!("{} · {}", c.subtitle, t.count(c.tracks.len())) };
                        (if artist { t.artist } else { t.album }, c.title.clone(), subtitle, art, artist)
                    }
                }
            }
            _ => return panel(empty_cat(t.pick, "")),
        };
        let tracks = self.tracks_of(&list).unwrap_or_default();
        let play_all = button(row![icon(icons::play(), 18.0, style::ENCRE), text(t.play_all).size(14).font(style::EXTRABOLD)].spacing(8).align_y(Alignment::Center))
            .on_press_maybe((!tracks.is_empty()).then(|| Message::Play(list.clone(), 0)))
            .padding([10, 20])
            .style(style::pill);
        let shuffle = symbol(icons::shuffle(), 44.0, 24.0, TEXTE, (!tracks.is_empty()).then(|| Message::ShuffleAll(list.clone())));
        let editing = matches!(place, Place::Playlist(id) if self.tools.editing.as_ref() == Some(id));
        let mut actions = row![play_all, shuffle].spacing(10).align_y(Alignment::Center);
        match place {
            Place::Playlist(_) if editing => {
                actions = row![button(text(t.done).size(14).font(style::EXTRABOLD)).on_press(Message::Playlist(crate::playlist::Event::Done)).padding([10, 22]).style(style::pill)];
            }
            Place::Playlist(id) => {
                if let Some(p) = library.playlist(id).filter(|p| p.items.len() > 1) {
                    actions = actions.push(self.sort_button(id, p.sort.as_deref()));
                }
                actions = actions.push(symbol(icons::more(), 44.0, 22.0, TEXTE, Some(Message::PlaylistMenu(id.clone()))));
            }
            Place::Album(id) | Place::Artist(id) if self.collections.get(id).is_some_and(|c| c.is_ok()) => {
                let saved = library.has_album(id) || library.has_artist(id);
                let label = row![
                    icon(if saved { icons::bookmark_filled() } else { icons::bookmark() }, 18.0, if saved { style::ROUX_CLAIR } else { TEXTE }),
                    text(if saved { t.saved } else { t.save }).size(14).font(style::BOLD)
                ]
                .spacing(8)
                .align_y(Alignment::Center);
                actions = actions.push(button(label).on_press(Message::SaveCollection(id.clone())).padding([10, 18]).style(style::capsule(saved)));
            }
            _ => {}
        }
        // ⤓: the list kept on this computer (its songs downloaded one by one)
        let key = match place {
            Place::Favorites => Some(miketune_core::offline::FAVORITES.to_string()),
            Place::Playlist(id) if !editing => Some(id.clone()),
            Place::Album(id) if self.collections.get(id).is_some_and(|c| c.is_ok()) => Some(miketune_core::offline::album_key(id)),
            _ => None,
        };
        if let Some(key) = key.filter(|_| !tracks.is_empty()) {
            let kept = self.offline.kept(&key);
            let have = self.offline.count(tracks);
            let resting = self.offline.progress().is_some_and(|p| p.resting);
            let label = if !kept {
                t.download.to_string()
            } else if have >= tracks.iter().filter(|t| !t.live).count() {
                t.downloaded.to_string()
            } else if resting {
                format!("{have} / {} · {}", tracks.len(), t.download_resting)
            } else {
                format!("{have} / {}", tracks.len())
            };
            let hint = if kept && resting { t.download_resting_hint } else { t.download_hint };
            let glyph = if kept { icons::downloaded() } else { icons::download() };
            let content = row![icon(glyph, 18.0, if kept { style::ROUX_CLAIR } else { TEXTE }), text(label).size(14).font(style::BOLD)].spacing(8).align_y(Alignment::Center);
            let button = button(content).on_press(Message::Download(place.clone())).padding([10, 18]).style(style::capsule(kept));
            // ⇪: copies of the downloaded songs in a folder, for other players
            let mut exported = None;
            if have > 0 {
                let ongoing = self.exporting.as_ref().filter(|(p, _)| p == place).map(|(_, e)| e.clone());
                let (label, message) = match &ongoing {
                    Some(e) if e.finished.load(std::sync::atomic::Ordering::Relaxed) => (t.exported.to_string(), Message::OpenFolder(e.folder.clone())),
                    Some(e) => (format!("{} / {}", e.done.load(std::sync::atomic::Ordering::Relaxed), e.total), Message::OpenFolder(e.folder.clone())),
                    None => (t.export.to_string(), Message::Export(place.clone(), title.clone())),
                };
                let content = row![icon(icons::export(), 18.0, TEXTE), text(label).size(14).font(style::BOLD)].spacing(8).align_y(Alignment::Center);
                let export = iced::widget::button(content).on_press(message).padding([10, 18]).style(style::capsule(false));
                let hint = if ongoing.is_some() { t.export_open } else { t.export_hint };
                exported = Some(iced::widget::tooltip(export, container(text(hint).size(12).color(TEXTE)).padding([6, 10]).style(style::filled(style::ENCRE, 10.0)), iced::widget::tooltip::Position::Bottom));
            }
            actions = actions.push(iced::widget::tooltip(button, container(text(hint).size(12).color(TEXTE)).padding([6, 10]).style(style::filled(style::ENCRE, 10.0)), iced::widget::tooltip::Position::Bottom));
            if let Some(export) = exported {
                actions = actions.push(export);
            }
        }
        let mut about = column![
            text(kind).size(13).font(style::EXTRABOLD).color(GRIS),
            text(title).size(30).font(style::EXTRABOLD).color(if self.playing_from(&list) { style::ROUX_CLAIR } else { TEXTE }),
            text(subtitle).size(14).color(GRIS),
            Space::new().height(8),
            actions,
        ]
        .spacing(4);
        if round {
            about = about.padding(Padding { left: 6.0, ..Padding::ZERO });
        }
        let header = row![cover, about].spacing(22).align_y(Alignment::End).padding(Padding { top: 24.0, left: 24.0, right: 24.0, bottom: 14.0 });
        let mut header = column![header];
        if matches!(place, Place::Album(_) | Place::Artist(_) | Place::Mix(_)) && !self.back.is_empty() {
            let back = button(row![icon(icons::chevron_left(), 18.0, TEXTE), text(t.back).size(14).font(style::BOLD)].spacing(6).align_y(Alignment::Center)).on_press(Message::Back).padding([8, 14]).style(style::capsule(false));
            header = column![container(back).padding(Padding { top: 16.0, left: 20.0, ..Padding::ZERO }), header];
        }
        if let Place::Playlist(id) = place
            && !editing
        {
            header = header.push(container(self.playlist_chips(id)).padding(Padding { left: 24.0, right: 24.0, bottom: 12.0, ..Padding::ZERO }));
        }

        let body: Element<'_, Message> = if let (true, Place::Playlist(id)) = (editing, place) {
            self.edit_rows(id)
        } else if tracks.is_empty() {
            container(empty_cat(t.playlist_empty, t.playlist_empty_text)).height(260).into()
        } else {
            let playing_id = self.current().map(|c| c.id.as_str());
            let here = self.from.as_ref() == Some(&list);
            column(tracks.iter().enumerate().map(|(i, track)| self.track_row(track, here && playing_id == Some(track.id.as_str()), Message::Play(list.clone(), i), Some(Message::TrackMenu(list.clone(), i)))))
                .spacing(2)
                .padding(Padding { top: 0.0, right: 14.0, bottom: 20.0, left: 14.0 })
                .into()
        };
        let mut page = column![header, body];
        if let Place::Playlist(id) = place
            && !editing
            && !tracks.is_empty()
            && let Some(suggestions) = self.suggestions_section(id)
        {
            page = page.push(suggestions);
        }
        // An artist's albums, under their songs
        if let Place::Artist(id) = place
            && let Some(Ok(c)) = self.collections.get(id)
            && !c.albums.is_empty()
        {
            let title = container(text(t.albums).size(20).font(style::EXTRABOLD).color(TEXTE)).padding([4, 24]);
            page = page.push(column![title, self.grid(c.albums.iter().map(|a| self.album_card(a, 1.0)).collect())].spacing(10).padding(Padding { bottom: 24.0, ..Padding::ZERO }));
        }
        panel(scrollable(page).style(style::scrollbar).height(Length::Fill).into())
    }
}

/// The left corners of a quick tile's picture.
fn left() -> Radius {
    corners(10.0, 0.0, 0.0, 10.0)
}

/// A page on glass.
fn panel(content: Element<'_, Message>) -> Element<'_, Message> {
    container(content).width(Length::Fill).height(Length::Fill).padding(style::inset(24.0)).style(style::glass(24.0)).into()
}

/// A shelf: its title (a "›" when it opens a page), then cards scrolled sideways (no scrollbar: the cards at the
/// edges fade, see [`App::fade`]; the shelf remembers how far it's scrolled under `key`).
fn shelf<'a>(key: &'static str, title: &'a str, more: Option<Message>, cards: impl IntoIterator<Item = Element<'a, Message>>) -> Element<'a, Message> {
    let heading: Element<'a, Message> = match more {
        Some(on_press) => button(row![text(title).size(20).font(style::EXTRABOLD).color(TEXTE), icon(icons::chevron_right(), 20.0, GRIS)].spacing(4).align_y(Alignment::Center))
            .on_press(on_press)
            .padding([2, 8])
            .style(style::card)
            .into(),
        None => container(text(title).size(20).font(style::EXTRABOLD).color(TEXTE)).padding([0, 8]).into(),
    };
    let cards = scrollable(row(cards).spacing(SHELF_SPACING).padding(Padding { left: SHELF_PADDING, right: SHELF_PADDING, bottom: 4.0, top: 0.0 }))
        .direction(Direction::Horizontal(Scrollbar::hidden()))
        .on_scroll(move |viewport| Message::Shelf(key, viewport.absolute_offset().x));
    column![container(heading).padding([0, 12]), cards].spacing(6).into()
}

impl App {
    /// The moods: a row of capsules, the chosen one lit.
    fn moods(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let chips = miketune_core::music::MOODS.iter().map(|(id, _)| {
            let on = self.mood == *id;
            button(text(i18n::mood(id)).size(14).font(if on { style::EXTRABOLD } else { style::BOLD })).on_press(Message::Mood(id.to_string())).padding([8, 18]).style(style::capsule(on)).into()
        });
        let chips = scrollable(row(chips).spacing(8).padding(Padding { left: SHELF_PADDING + 6.0, right: SHELF_PADDING, bottom: 4.0, top: 0.0 })).direction(Direction::Horizontal(Scrollbar::hidden()));
        column![container(text(t.moods).size(20).font(style::EXTRABOLD).color(TEXTE)).padding([0, 20]), chips].spacing(10).into()
    }

    /// "Live · <mood>": the mood's live radios, 16:9 cards with their LIVE tag (and the heart if in the favorites).
    fn lives_shelf(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let title = t.live_in.replace("%s", i18n::mood(&self.mood));
        let heading = container(text(title).size(20).font(style::EXTRABOLD).color(TEXTE)).padding([0, 20]);
        let note = |s: &'static str| container(text(s).size(14).color(GRIS)).height(LIVE_HEIGHT).center_y(LIVE_HEIGHT).padding([0, 20]).into();
        let body: Element<'_, Message> = match self.lives.get(&self.mood) {
            None | Some(None) => note(t.loading),
            Some(Some(lives)) if lives.is_empty() => note(t.radio_none),
            Some(Some(lives)) => {
                let playing_id = self.current().map(|c| c.id.as_str());
                let cards = lives.iter().enumerate().map(|(i, station)| {
                    let o = self.fade_sized(LIVES, lives.len(), i, LIVE_WIDTH);
                    self.live_card(station, playing_id == Some(station.id.as_str()), o, Message::Play(List::Lives, i))
                });
                scrollable(row(cards).spacing(SHELF_SPACING).padding(Padding { left: SHELF_PADDING, right: SHELF_PADDING, bottom: 4.0, top: 0.0 }))
                    .id(LIVES)
                    .direction(Direction::Horizontal(Scrollbar::hidden()))
                    .on_scroll(|viewport| Message::Shelf(LIVES, viewport.absolute_offset().x))
                    .into()
            }
        };
        column![heading, body].spacing(6).into()
    }

    fn live_card<'a>(&'a self, station: &'a Track, lit: bool, opacity: f32, on_press: Message) -> Element<'a, Message> {
        let radius: Radius = 14.0.into();
        let picture: Element<'a, Message> = match station.thumbnail.as_deref().and_then(|u| self.thumbnails.get(u)) {
            Some(handle) => image(handle.clone()).width(LIVE_WIDTH).height(LIVE_HEIGHT).content_fit(iced::ContentFit::Cover).border_radius(style::image_corners(radius)).opacity(opacity).into(),
            None => container(icon(icons::music(), 40.0, style::alpha(TEXTE, 0.7 * opacity)))
                .center_x(LIVE_WIDTH)
                .center_y(LIVE_HEIGHT)
                .style(move |_| container::Style {
                    background: Some(Background::Color(Color::from_rgba8(0x2B, 0x1A, 0x12, opacity))),
                    border: Border { radius, ..Border::default() },
                    ..container::Style::default()
                })
                .into(),
        };
        let mut art = iced::widget::stack![picture];
        if station.live {
            art = art.push(container(live_tag(opacity)).padding(8));
        }
        if self.library.is_favorite(&station.id) {
            art = art.push(container(favorite_badge(opacity)).align_right(LIVE_WIDTH).padding(8));
        }
        if lit {
            let bars = container(crate::widgets::playing_bars(self.playing())).center(32).style(style::filled(style::alpha(Color::BLACK, 0.55 * opacity), 16.0));
            art = art.push(container(bars).padding(8).align_bottom(LIVE_HEIGHT));
        }
        let title = text(&station.title)
            .size(14)
            .font(if lit { style::EXTRABOLD } else { style::BOLD })
            .color(style::alpha(if lit { style::ROUX_CLAIR } else { TEXTE }, opacity))
            .wrapping(text::Wrapping::WordOrGlyph)
            .height(36)
            .line_height(text::LineHeight::Absolute(18.0.into()));
        let channel = text(&station.artists).size(12).color(style::alpha(GRIS, opacity)).wrapping(text::Wrapping::None);
        let content = column![art, container(column![title, channel].spacing(2)).padding(Padding { top: 4.0, ..Padding::ZERO }).width(LIVE_WIDTH).clip(true)].spacing(4);
        button(content).on_press(on_press).padding(6).style(style::card).into()
    }
}

/// The LIVE tag on a live radio's picture.
pub fn live_tag<'a>(opacity: f32) -> Element<'a, Message> {
    let t = i18n::texts();
    container(text(t.live_badge).size(11).font(style::EXTRABOLD).color(style::alpha(style::ENCRE, opacity)))
        .padding([3, 8])
        .style(style::filled(style::alpha(style::ROUX, opacity), 8.0))
        .into()
}

fn favorite_badge<'a>(opacity: f32) -> Element<'a, Message> {
    container(icon(icons::heart_filled(), 16.0, style::alpha(style::ROSE, opacity))).center(28).style(style::filled(style::alpha(Color::BLACK, 0.45 * opacity), 14.0)).into()
}

pub fn mix_title(mix: &Mix) -> String {
    let t = i18n::texts();
    match &mix.kind {
        MixKind::Artist(artist) => t.mix_of.replace("%s", artist),
        MixKind::Rediscover => t.rediscover.to_string(),
    }
}

fn mix_text(mix: &Mix) -> String {
    let t = i18n::texts();
    match &mix.kind {
        MixKind::Artist(artist) => t.mix_of_text.replace("%s", artist),
        MixKind::Rediscover => t.rediscover_text.to_string(),
    }
}
