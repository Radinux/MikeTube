//! The open player (Android's `WidePlayer`): the cover and the controls on the left, lyrics / queue / about always
//! visible on the right, over a background that goes from the cover's color down to the night.

use iced::widget::{Space, button, column, container, image, mouse_area, responsive, row, scrollable, slider, space, stack, text};
use iced::{Alignment, Background, Border, Color, Element, Length, Padding, Shadow, Vector};

use crate::crisp::crisp;
use crate::style::{self, BRUME, GRIS, NUIT, TEXTE};
use crate::widgets::{disc, empty_cat, icon, symbol, toggle};
use miketune_core::Track;

use crate::{App, Message, Panel, Repeat, clock, i18n, icons};

/// The lyrics panel (scrolled to the playing line).
pub const LYRICS: &str = "lyrics";
/// The blank above the first line and below the last one: about half the panel, so any line can be in the middle.
const LYRICS_MARGIN: f32 = 240.0;

impl App {
    pub fn full_player(&self, rounded: Border) -> Element<'_, Message> {
        let color = self.cover_color();
        let background = container(space()).width(Length::Fill).height(Length::Fill).style(move |_| container::Style {
            background: Some(Background::Gradient(
                iced::gradient::Linear::new(iced::Radians(std::f32::consts::PI))
                    .add_stop(0.0, style::mix(NUIT, color, 0.75))
                    .add_stop(0.6, style::mix(NUIT, style::mix(color, NUIT, 0.6), 0.8))
                    .add_stop(1.0, NUIT)
                    .into(),
            )),
            border: rounded,
            ..container::Style::default()
        });
        let content = row![
            self.player_left().width(Length::FillPortion(46)),
            self.player_right().width(Length::FillPortion(54)),
        ]
        .spacing(36)
        .padding(Padding { top: 38.0, right: 28.0, bottom: 18.0, left: 28.0 });
        let mut layers = stack![background];
        if crate::liquid::on() {
            let live = self.current().is_some_and(|t| t.live);
            let here = self.player.as_ref().filter(|p| p.casting().is_none() && !live);
            let grid = self.art.as_ref().filter(|_| !live).map(|a| a.grid.clone());
            layers = layers.push(crate::liquid::player(rounded.radius.bottom_left, color, grid, here.map(|p| p.spectrum()), here.is_some() && self.playing()));
        }
        layers.push(content).push(container(self.notch(color)).center_x(Length::Fill)).into()
    }

    /// The arrow that lowers the player (Android's notch): long and flat, in a dark notch of the cover's color that
    /// comes down from the top edge and melts into it; lighter under the pointer.
    fn notch(&self, color: Color) -> Element<'_, Message> {
        let shade = style::alpha(style::mix(color, Color::BLACK, 0.25), 0.92);
        let lit = style::alpha(style::mix(color, Color::WHITE, 0.12), 0.95);
        let shape = crisp(icons::notch(), 124.0, 32.0).color(shade).lit(lit);
        let arrow = container(crisp(icons::chevron_wide(), 56.0, 16.0).color(style::white(0.9))).center_x(Length::Fill).padding(Padding { top: 7.0, ..Padding::ZERO });
        let notch = stack![shape, arrow].width(124).height(32);
        let t = i18n::texts();
        iced::widget::tooltip(
            mouse_area(notch).on_press(Message::ClosePlayer).interaction(iced::mouse::Interaction::Pointer),
            container(text(t.minimize).size(12).font(style::BOLD).color(TEXTE)).padding([5, 10]).style(style::filled(style::ENCRE, 10.0)),
            iced::widget::tooltip::Position::Bottom,
        )
        .into()
    }

    /// The cover, the title, the progress and the transport.
    fn player_left(&self) -> iced::widget::Column<'_, Message> {
        let t = i18n::texts();
        let now = self.current();
        let base = style::mix(self.cover_color(), NUIT, 0.62);

        // The square cover, as large as the place allows
        let cover = responsive(move |size| {
            let side = size.width.min(size.height).max(0.0);
            let picture: Element<'_, Message> = match &self.art {
                Some(art) => image(art.cover.clone()).width(side - 6.0).height(side - 6.0).content_fit(iced::ContentFit::Cover).border_radius(23.0).into(),
                None => container(icon(icons::music(), 72.0, style::alpha(TEXTE, 0.6))).center(side - 6.0).into(),
            };
            let framed = container(picture).padding(3).style(|_| container::Style {
                background: Some(Background::Color(style::ROUX_NUIT)),
                border: Border { color: style::CREME, width: 3.0, radius: 26.0.into() },
                shadow: Shadow { color: style::alpha(Color::BLACK, 0.45), offset: Vector::new(0.0, 12.0), blur_radius: 30.0 },
                ..container::Style::default()
            });
            container(crate::liquid::pulse(framed)).center(Length::Fill).into()
        });

        let title = column![
            crate::widgets::one_line(now.map(|n| n.title.as_str()).unwrap_or(t.pick), 22.0, style::EXTRABOLD, TEXTE),
            crate::widgets::one_line(now.map(|n| n.artists.as_str()).unwrap_or(""), 15.0, style::REGULAR, BRUME),
        ]
        .width(Length::Fill);
        // Add to a playlist, and the heart (as on Android, next to the title)
        let liked = now.is_some_and(|n| self.library.is_favorite(&n.id));
        let tonal = style::mix(base, Color::WHITE, 0.1);
        let menu = self.index.filter(|_| now.is_some()).map(|i| Message::TrackMenu(crate::List::Queue, i));
        let title = row![
            title,
            disc(icons::playlist_add(), 44.0, 22.0, tonal, TEXTE, now.map(|_| Message::AddToPlaylist)),
            disc(if liked { icons::heart_filled() } else { icons::heart() }, 44.0, 22.0, tonal, if liked { style::ROSE } else { Color::WHITE }, now.map(|_| Message::Favorite)),
            disc(icons::more(), 44.0, 22.0, tonal, TEXTE, menu),
        ]
        .spacing(10)
        .align_y(Alignment::Center);

        let at = self.dragging.unwrap_or(self.position);
        let length = self.duration.max(at).max(1.0);
        let clock_text = |s: String| text(s).size(12).font(style::BOLD).color(BRUME);
        let progress: Element<'_, Message> = if now.is_some_and(|t| t.live) {
            container(crate::home::live_tag(1.0)).center_x(Length::Fill).padding(Padding { top: 14.0, bottom: 8.0, ..Padding::ZERO }).into()
        } else {
            column![
                slider(0.0..=length, at, Message::Drag).on_release(Message::Release).step(0.5).style(style::bar(style::ROUX)),
                row![clock_text(clock(at)), space::horizontal(), clock_text(if self.duration > 0.0 { clock(self.duration) } else { String::new() })],
            ]
            .spacing(6)
            .padding(Padding { top: 8.0, ..Padding::ZERO })
            .into()
        };

        let can_skip = self.queue.len() > 1;
        let some = now.is_some();
        let transport = row![
            toggle(icons::shuffle(), 52.0, 30.0, self.shuffle, Message::Shuffle),
            space::horizontal(),
            symbol(icons::previous(), 62.0, 42.0, Color::WHITE, (can_skip || some).then_some(Message::Previous)),
            space::horizontal(),
            symbol(if self.playing() { icons::pause() } else { icons::play() }, 80.0, 62.0, Color::WHITE, some.then_some(Message::Toggle)),
            space::horizontal(),
            symbol(icons::next(), 62.0, 42.0, Color::WHITE, can_skip.then_some(Message::Next)),
            space::horizontal(),
            toggle(if self.repeat == Repeat::One { icons::repeat_one() } else { icons::repeat() }, 52.0, 30.0, self.repeat != Repeat::Off, Message::Repeat),
        ]
        .align_y(Alignment::Center)
        .padding(Padding { top: 4.0, ..Padding::ZERO });

        let mut left = column![container(cover).height(Length::Fill).padding([10, 0]), title];
        if some {
            left = left.push(progress);
        }
        left = left.push(transport);
        // What the sound is, as on the phone (under the buttons), and where it plays
        let t = i18n::texts();
        let casting = self.player.as_ref().and_then(|p| p.casting()).map(|(d, _)| d.name.clone());
        let away = casting.is_some();
        let place = casting.unwrap_or_else(|| t.devices.to_string());
        let devices = button(row![icon(if away { icons::cast() } else { icons::devices() }, 16.0, if away { style::ROUX_CLAIR } else { BRUME }), text(place).size(12).font(style::BOLD).color(if away { style::ROUX_CLAIR } else { BRUME })].spacing(6).align_y(Alignment::Center))
            .on_press(Message::Devices)
            .padding([6, 12])
            .style(style::capsule(false));
        let sound = self.sound.as_ref().map(|s| s.line()).unwrap_or_default();
        // The sleep timer: the minutes left
        let resting = match self.sleep {
            Some(crate::queue::Sleep::At(at)) => i18n::duration(at.saturating_duration_since(std::time::Instant::now()).as_secs().div_ceil(60)),
            Some(crate::queue::Sleep::EndOfSong) => t.sleep_end_of_song.to_string(),
            None => t.sleep_timer.to_string(),
        };
        let moon = if self.sleep.is_some() { style::ROUX_CLAIR } else { BRUME };
        let sleep = button(row![icon(icons::moon(), 16.0, moon), text(resting).size(12).font(style::BOLD).color(moon)].spacing(6).align_y(Alignment::Center))
            .on_press(Message::SleepMenu)
            .padding([6, 12])
            .style(style::capsule(false));
        // The player bar is hidden under this page: its volume is here too (it gives way to the rest in a narrow window)
        let volume = container(container(self.volume_bar(Length::Fill)).max_width(200)).align_right(Length::Fill);
        left = left.push(row![text(sound).size(12).font(style::BOLD).color(BRUME), volume, sleep, devices].spacing(6).align_y(Alignment::Center).padding(Padding { top: 6.0, ..Padding::ZERO }));
        left.height(Length::Fill).align_x(Alignment::Center)
    }

    /// The lyrics: synced (the playing line large and bright, the sung ones dimmer; a click goes there) or plain.
    fn lyrics_view(&self, now: &Track) -> Element<'_, Message> {
        let t = i18n::texts();
        let lyrics = match self.lyrics.get(&now.id) {
            None => return container(text(t.lyrics_loading).size(15).color(GRIS)).center(Length::Fill).into(),
            Some(None) => return empty_cat(t.lyrics_none, t.lyrics_none_text),
            Some(Some(lyrics)) => lyrics,
        };
        if lyrics.synced.is_empty() && lyrics.plain.is_none() {
            return empty_cat(t.instrumental, "");
        }
        // The translation (the Android app's button): under each line, in the Latin alphabet then translated; none
        // when the lyrics already are in the app's language
        let answer = self.translations.get(&now.id).filter(|_| self.translate_on);
        let translation = answer.and_then(Option::as_ref).filter(|tr| !tr.same_language(i18n::language()));
        let extra = |i: usize, color: iced::Color, size: u32| -> Option<Element<'_, Message>> {
            let tr = translation?;
            let mut under = column![].spacing(2);
            let mut any = false;
            for (line, italic) in [(tr.roman.get(i), true), (tr.lines.get(i), false)] {
                if let Some(Some(words)) = line {
                    any = true;
                    let font = if italic { iced::Font { style: iced::font::Style::Italic, ..style::BOLD } } else { style::BOLD };
                    under = under.push(text(words.as_str()).size(size).font(font).color(color).line_height(1.25));
                }
            }
            any.then(|| under.into())
        };
        let status = if !self.translate_on {
            ""
        } else if self.translating.contains(&now.id) {
            t.translating
        } else if answer == Some(&None) {
            t.translate_failed
        } else {
            ""
        };
        let on = self.translate_on;
        let toggle = button(row![icon(icons::translate(), 18.0, if on { style::ENCRE } else { TEXTE }), text(t.translate).size(14).font(style::BOLD)].spacing(8).align_y(Alignment::Center))
            .on_press(Message::Translate)
            .padding([8, 16])
            .style(style::capsule(on));
        let bar = row![toggle, text(status).size(13).color(GRIS)].spacing(12).align_y(Alignment::Center).padding([10, 22]);

        let body: Element<'_, Message> = if lyrics.synced.is_empty() {
            let plain = lyrics.plain.as_deref().unwrap_or_default();
            let mut lines = column![].spacing(6).padding([16, 28]).width(Length::Fill);
            for (i, line) in plain.lines().enumerate() {
                let mut one = column![text(line).size(19).font(style::BOLD).color(TEXTE).line_height(1.4)].spacing(2);
                if let Some(under) = extra(i, style::alpha(style::ROUX_CLAIR, 0.75), 14) {
                    one = one.push(under);
                }
                lines = lines.push(one);
            }
            scrollable(lines).style(style::scrollbar).height(Length::Fill).into()
        } else {
            let playing = lyrics.line_at((self.position * 1000.0) as u64);
            let mut lines = column![Space::new().height(LYRICS_MARGIN)].spacing(4).padding([0, 14]);
            for (i, line) in lyrics.synced.iter().enumerate() {
                let active = Some(i) == playing;
                let color = match playing {
                    Some(p) if i == p => TEXTE,
                    Some(p) if i < p => style::alpha(TEXTE, 0.45),
                    _ => style::alpha(TEXTE, 0.75),
                };
                let words = if line.text.is_empty() { "♪" } else { line.text.as_str() };
                let label = text(words).size(if active { 26 } else { 21 }).font(if active { style::EXTRABOLD } else { style::BOLD }).color(color).line_height(1.3);
                let mut one = column![label].spacing(3);
                if let Some(under) = extra(i, style::alpha(color, color.a * 0.6), if active { 16 } else { 15 }) {
                    one = one.push(under);
                }
                lines = lines.push(button(one).on_press(Message::SeekLine(line.ms)).padding([8, 14]).width(Length::Fill).style(style::item(false, 14.0)));
            }
            lines = lines.push(Space::new().height(LYRICS_MARGIN));
            scrollable(lines).id(LYRICS).style(style::scrollbar).height(Length::Fill).into()
        };
        column![bar, body].height(Length::Fill).into()
    }

    /// The audio effects: a click for this song, the pin for every song.
    fn effects_view(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let player = self.player.as_ref();
        let playing = player.map(|p| p.preset()).unwrap_or_default();
        let speed = player.is_some_and(|p| p.has_speed());
        let mut list = column![container(text(t.fx_hint).size(13).color(GRIS)).padding([4, 14])].spacing(2).padding([12, 14]);
        for preset in miketune_core::effects::Preset::ALL {
            // (the speed presets need GStreamer's pitch element)
            if preset.speed() != 1.0 && !speed {
                continue;
            }
            let on = preset == playing;
            let kept = preset == self.kept_effect;
            let (name, vibe) = i18n::preset(preset);
            let check: Element<'_, Message> = if on { icon(icons::check(), 20.0, style::ROUX_CLAIR).into() } else { Space::new().width(20).into() };
            let label = column![
                text(name).size(15).font(if on { style::EXTRABOLD } else { style::BOLD }).color(if on { style::ROUX_CLAIR } else { TEXTE }),
                text(vibe).size(12).color(iced::Color::from_rgb8(0xCF, 0xC6, 0xBD))
            ]
            .spacing(2)
            .width(Length::Fill);
            let line = button(row![check, label].spacing(16).align_y(Alignment::Center)).on_press(Message::Effect(preset)).padding([9, 14]).width(Length::Fill).style(style::item(false, 14.0));
            let pin = symbol(icons::pin(), 40.0, 18.0, if kept { style::ROUX_CLAIR } else { style::white(0.4) }, Some(Message::KeepEffect(preset)));
            list = list.push(row![line, pin].spacing(4).align_y(Alignment::Center));
        }
        scrollable(list).style(style::scrollbar).height(Length::Fill).into()
    }

    /// Lyrics, queue or about, always visible.
    fn player_right(&self) -> iced::widget::Column<'_, Message> {
        let t = i18n::texts();
        let tab = |panel: Panel, handle, label: &'static str| {
            let on = self.panel == panel;
            button(row![icon(handle, 18.0, if on { style::ENCRE } else { TEXTE }), text(label).size(14).font(if on { style::EXTRABOLD } else { style::BOLD })].spacing(8).align_y(Alignment::Center))
                .on_press(Message::Panel(panel))
                .padding([10, 20])
                .style(style::capsule(on))
        };
        let tabs = row![
            tab(Panel::Lyrics, icons::lyrics(), t.lyrics),
            tab(Panel::Queue, icons::queue(), t.queue),
            tab(Panel::Effects, icons::effects(), t.effects),
            tab(Panel::About, icons::info(), t.about)
        ]
            .spacing(8)
            .padding(Padding { top: 2.0, bottom: 12.0, ..Padding::ZERO });

        let inner: Element<'_, Message> = match (self.current(), self.panel) {
            // Nothing playing: the cat, not an endless loading
            (None, _) => empty_cat(t.pick, t.queue_empty),
            (Some(now), Panel::Lyrics) => self.lyrics_view(now),
            (Some(_), Panel::Queue) => {
                let rows = self.queue.iter().enumerate().map(|(i, track)| {
                    let playing = self.index == Some(i);
                    let line = self.track_row(track, playing, Message::Jump(i), Some(Message::TrackMenu(crate::List::Queue, i)));
                    let remove: Element<'_, Message> = if playing { Space::new().width(32).into() } else { symbol(icons::close(), 32.0, 16.0, GRIS, Some(Message::QueueRemove(i))) };
                    row![line, remove].align_y(Alignment::Center).into()
                });
                scrollable(column(rows).spacing(2).padding([12, 14])).style(style::scrollbar).height(Length::Fill).into()
            }
            (Some(_), Panel::Effects) => self.effects_view(),
            (Some(now), Panel::About) => {
                let fact = |label: &'static str, value: &str| {
                    column![text(label).size(13).font(style::EXTRABOLD).color(GRIS), text(value.to_string()).size(17).font(style::BOLD).color(TEXTE)].spacing(4)
                };
                // (a click opens the artist's or the album's page)
                let link = |label: &'static str, value: &str, place: Option<crate::Place>| {
                    button(fact(label, value)).on_press_maybe(place.map(Message::Go)).padding([10, 14]).width(Length::Fill).style(style::item(false, 14.0))
                };
                let mut facts = column![link(t.artist, &now.artists, now.artist_id.clone().map(crate::Place::Artist))].spacing(6).padding(12);
                if let Some(album) = &now.album {
                    facts = facts.push(link(t.album, album, now.album_id.clone().map(crate::Place::Album)));
                }
                scrollable(facts).style(style::scrollbar).height(Length::Fill).into()
            }
        };
        // A new panel rises into place
        let inner = crate::motion::rise(inner, crate::motion::at(&self.motion.panel, self.motion.now), 14.0);
        let shade = style::alpha(Color::BLACK, 0.24);
        let grid = self.art.as_ref().filter(|_| !self.current().is_some_and(|t| t.live)).map(|a| a.grid.clone());
        let inner = container(inner).width(Length::Fill).height(Length::Fill).padding(style::inset(28.0));
        let panel = container(crate::liquid::glass_on_player(inner, 28.0, shade, self.cover_color(), grid)).width(Length::Fill).height(Length::Fill).style(move |_| container::Style {
            background: Some(Background::Color(shade)),
            border: Border { color: style::white(0.08), width: 1.0, radius: 28.0.into() },
            ..container::Style::default()
        });
        column![tabs, panel].height(Length::Fill)
    }
}
