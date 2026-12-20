//! The open player (Android's `WidePlayer`): the cover and the controls on the left, lyrics / queue / about always
//! visible on the right, over a background that goes from the cover's color down to the night.

use iced::widget::{Space, button, column, container, image, responsive, row, scrollable, slider, space, stack, text};
use iced::{Alignment, Background, Border, Color, Element, Length, Padding, Shadow, Vector};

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
        .padding(Padding { top: 14.0, right: 28.0, bottom: 18.0, left: 28.0 });
        stack![background, content].into()
    }

    /// The cover, the title, the progress and the transport.
    fn player_left(&self) -> iced::widget::Column<'_, Message> {
        let t = i18n::texts();
        let now = self.current();
        let base = style::mix(self.cover_color(), NUIT, 0.62);
        let minimize = row![disc(icons::chevron_down(), 44.0, 22.0, style::mix(base, Color::WHITE, 0.08), TEXTE, Some(Message::ClosePlayer))];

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
            container(framed).center(Length::Fill).into()
        });

        let title = column![
            text(now.map(|n| n.title.as_str()).unwrap_or(t.pick)).size(22).font(style::EXTRABOLD).color(TEXTE).wrapping(text::Wrapping::None),
            text(now.map(|n| n.artists.as_str()).unwrap_or("")).size(15).color(BRUME).wrapping(text::Wrapping::None),
        ]
        .width(Length::Fill);
        // Add to a playlist, and the heart (as on Android, next to the title)
        let liked = now.is_some_and(|n| self.library.is_favorite(&n.id));
        let tonal = style::mix(base, Color::WHITE, 0.1);
        let title = row![
            title,
            disc(icons::playlist_add(), 44.0, 22.0, tonal, TEXTE, now.map(|_| Message::AddToPlaylist)),
            disc(if liked { icons::heart_filled() } else { icons::heart() }, 44.0, 22.0, tonal, if liked { style::ROSE } else { Color::WHITE }, now.map(|_| Message::Favorite)),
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

        let mut left = column![minimize, container(cover).height(Length::Fill).padding([10, 0]), title];
        if some {
            left = left.push(progress);
        }
        left = left.push(transport);
        // What the sound is, as on the phone (under the buttons)
        if let Some(sound) = &self.sound {
            left = left.push(container(text(sound.line()).size(12).font(style::BOLD).color(BRUME)).padding(Padding { top: 6.0, ..Padding::ZERO }));
        }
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
        if lyrics.synced.is_empty() {
            let body = match &lyrics.plain {
                Some(plain) => plain.as_str(),
                None => return empty_cat(t.instrumental, ""),
            };
            return scrollable(container(text(body).size(19).font(style::BOLD).color(TEXTE).line_height(1.5)).padding([24, 28]).width(Length::Fill))
                .style(style::scrollbar)
                .height(Length::Fill)
                .into();
        }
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
            lines = lines.push(button(label).on_press(Message::SeekLine(line.ms)).padding([8, 14]).width(Length::Fill).style(style::item(false, 14.0)));
        }
        lines = lines.push(Space::new().height(LYRICS_MARGIN));
        scrollable(lines).id(LYRICS).style(style::scrollbar).height(Length::Fill).into()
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
                let rows = self.queue.iter().enumerate().map(|(i, track)| self.track_row(track, self.index == Some(i), Message::Jump(i), None));
                scrollable(column(rows).spacing(2).padding([12, 14])).style(style::scrollbar).height(Length::Fill).into()
            }
            (Some(_), Panel::Effects) => self.effects_view(),
            (Some(now), Panel::About) => {
                let fact = |label: &'static str, value: &str| {
                    column![text(label).size(13).font(style::EXTRABOLD).color(GRIS), text(value.to_string()).size(17).font(style::BOLD).color(TEXTE)].spacing(4)
                };
                let mut facts = column![fact(t.artist, &now.artists)].spacing(18).padding(24);
                if let Some(album) = &now.album {
                    facts = facts.push(fact(t.album, album));
                }
                scrollable(facts).style(style::scrollbar).height(Length::Fill).into()
            }
        };
        let panel = container(inner).width(Length::Fill).height(Length::Fill).padding(style::inset(28.0)).style(|_| container::Style {
            background: Some(Background::Color(style::alpha(Color::BLACK, 0.24))),
            border: Border { color: style::white(0.08), width: 1.0, radius: 28.0.into() },
            ..container::Style::default()
        });
        column![tabs, panel].height(Length::Fill)
    }
}
