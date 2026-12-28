//! The player bar (Android's `WidePlayerBar`): the song (a click opens the player), the controls with the progress
//! under them, then lyrics, queue, volume and the player's opening.

use iced::widget::{button, column, container, row, slider, text};
use iced::{Alignment, Element, Length};

use miketune_core::remote::Device;

use crate::remote::Event;
use crate::style::{self, BRUME, TEXTE};
use crate::widgets::{disc, icon, one_line, symbol, toggle};
use crate::{App, Message, Panel, Repeat, clock, i18n, icons};

/// Height of the player bar.
const HEIGHT: f32 = 80.0;

impl App {
    /// The volume (the Cast device's own when casting): the speaker mutes, the wheel over it goes louder or lower.
    pub fn volume_bar(&self, width: Length) -> Element<'_, Message> {
        let line = row![
            symbol(icons::speaker(), 40.0, 20.0, style::white(0.9), Some(Message::Mute)),
            container(slider(0.0..=1.0, self.level(), Message::Volume).step(0.01_f32).style(style::bar(style::ROUX_CLAIR))).width(width).padding([0, 6]),
        ];
        iced::widget::mouse_area(line.align_y(Alignment::Center))
            .on_scroll(|delta| {
                let y = match delta {
                    iced::mouse::ScrollDelta::Lines { y, .. } => y * 0.05,
                    iced::mouse::ScrollDelta::Pixels { y, .. } => y / 600.0,
                };
                Message::VolumeBy(y)
            })
            .into()
    }

    /// The bar while the music plays on another device: its song, where it plays, and its controls.
    fn elsewhere_bar<'a>(&'a self, device: &'a Device) -> Element<'a, Message> {
        let t = i18n::texts();
        let id = || device.id.clone();
        let on = |event: Event| Some(Message::Remote(event));
        let place = row![icon(crate::remote::glyph(device), 15.0, style::ROUX_CLAIR), one_line(&device.name, 13.0, style::BOLD, style::ROUX_CLAIR)];
        let song = button(
            row![
                self.cover(device.image.as_deref(), 52.0, 12.0),
                column![one_line(&device.title, 15.0, style::EXTRABOLD, TEXTE), place.spacing(6).align_y(Alignment::Center)].width(Length::Fill),
            ]
            .spacing(12)
            .align_y(Alignment::Center),
        )
        .on_press(Message::Devices)
        .padding([8, 6])
        .width(Length::FillPortion(4))
        .style(style::item(false, 20.0));

        let controls = row![
            symbol(icons::previous(), 40.0, 26.0, style::white(0.9), on(Event::Previous(id()))),
            disc(if device.playing { icons::pause() } else { icons::play() }, 42.0, 24.0, style::CREME, style::ENCRE, on(Event::SetPlaying(id(), !device.playing))),
            symbol(icons::next(), 40.0, 26.0, style::white(0.9), on(Event::Next(id()))),
        ]
        .spacing(10)
        .align_y(Alignment::Center);
        let clock_text = |s: String| text(s).size(12).font(style::BOLD).color(BRUME);
        let progress: Element<'_, Message> = if device.duration > 0 {
            let length = device.duration as f64 / 1000.0;
            let at = self.remote_drag.unwrap_or(device.position_now() as f64 / 1000.0).min(length);
            let bar = slider(0.0..=length, at, |at| Message::Remote(Event::Drag(at))).on_release(Message::Remote(Event::Release(id()))).step(0.5);
            row![
                container(clock_text(clock(at))).align_right(48),
                container(bar.style(style::bar(style::ROUX))).padding([0, 10]),
                container(clock_text(clock(length))).width(48),
            ]
            .height(24)
            .align_y(Alignment::Center)
            .into()
        } else {
            iced::widget::space().height(24).into()
        };
        let middle = column![controls, progress].align_x(Alignment::Center).padding([0, 12]).width(Length::FillPortion(5));

        let free = self.remote.passing().is_none();
        let take = button(text(t.nearby_take).size(13).font(style::EXTRABOLD).color(if free { style::ROUX_CLAIR } else { style::GRIS }).wrapping(text::Wrapping::None))
            .on_press_maybe((free && device.track.is_some()).then(|| Message::Remote(Event::Take(id()))))
            .padding([8, 12])
            .style(style::item(false, 18.0));
        let right = row![take, symbol(icons::devices(), 40.0, 21.0, style::ROUX_CLAIR, Some(Message::Devices))].align_y(Alignment::Center);

        let color = self.remote_color.as_ref().filter(|(url, _)| Some(url) == device.image.as_ref()).map_or(style::ROUX_NUIT, |(_, color)| *color);
        let content = container(row![song, middle, container(right).align_right(Length::FillPortion(4))].align_y(Alignment::Center).padding([0, 10])).width(Length::Fill).center_y(Length::Fill);
        container(content).height(HEIGHT).width(Length::Fill).style(style::filled(style::mix(style::SURFACE, color, 0.55), 24.0)).into()
    }

    pub fn player_bar(&self) -> Element<'_, Message> {
        if let Some(device) = self.remote.elsewhere() {
            return self.elsewhere_bar(device);
        }
        let t = i18n::texts();
        let now = self.current();
        let some = now.is_some();
        let can_skip = self.queue.len() > 1;

        let (title, subtitle) = match now {
            Some(track) => (track.title.as_str(), if self.loading { t.loading } else { track.artists.as_str() }),
            None => (t.pick, ""),
        };
        let song = button(
            row![
                self.cover(now.and_then(|c| c.thumbnail.as_deref()), 52.0, 12.0),
                column![
                    one_line(title, 15.0, style::EXTRABOLD, TEXTE),
                    one_line(subtitle, 13.0, style::REGULAR, BRUME),
                ]
                .width(Length::Fill),
            ]
            .spacing(12)
            .align_y(Alignment::Center),
        )
        .on_press_maybe(some.then_some(Message::OpenPlayer(None)))
        .padding([8, 6])
        .width(Length::FillPortion(4))
        .style(style::item(false, 20.0));

        let controls = row![
            toggle(icons::shuffle(), 40.0, 22.0, self.shuffle, Message::Shuffle),
            symbol(icons::previous(), 40.0, 26.0, style::white(0.9), (can_skip || some).then_some(Message::Previous)),
            disc(
                if self.playing() { icons::pause() } else { icons::play() },
                42.0,
                24.0,
                style::CREME,
                style::ENCRE,
                some.then_some(Message::Toggle),
            ),
            symbol(icons::next(), 40.0, 26.0, style::white(0.9), can_skip.then_some(Message::Next)),
            toggle(if self.repeat == Repeat::One { icons::repeat_one() } else { icons::repeat() }, 40.0, 22.0, self.repeat != Repeat::Off, Message::Repeat),
        ]
        .spacing(10)
        .align_y(Alignment::Center);
        let middle = column![controls, self.progress_line()].align_x(Alignment::Center).padding([0, 12]).width(Length::FillPortion(5));

        let away = self.player.as_ref().is_some_and(|p| p.casting().is_some());
        let volume = row![
            symbol(icons::devices(), 40.0, 21.0, if away { style::ROUX_CLAIR } else { style::white(0.9) }, Some(Message::Devices)),
            self.volume_bar(Length::Fixed(104.0)),
        ]
        .align_y(Alignment::Center);
        let right = row![
            symbol(icons::lyrics(), 40.0, 22.0, style::white(0.9), some.then_some(Message::OpenPlayer(Some(Panel::Lyrics)))),
            symbol(icons::queue(), 40.0, 22.0, style::white(0.9), some.then_some(Message::OpenPlayer(Some(Panel::Queue)))),
            symbol(icons::effects(), 40.0, 21.0, if self.player.as_ref().is_some_and(|p| p.preset() != miketune_core::effects::Preset::Normal) { style::ROUX_CLAIR } else { style::white(0.9) }, some.then_some(Message::OpenPlayer(Some(Panel::Effects)))),
            volume,
            symbol(icons::expand(), 40.0, 20.0, style::white(0.9), some.then_some(Message::OpenPlayer(None))),
        ]
        .align_y(Alignment::Center);

        let content = container(row![song, middle, container(right).align_right(Length::FillPortion(4))].align_y(Alignment::Center).padding([0, 10])).width(Length::Fill).center_y(Length::Fill);
        // (the cover's color, dark enough for the text)
        container(content).height(HEIGHT).width(Length::Fill).style(style::filled(style::mix(style::SURFACE, self.cover_color(), 0.55), 24.0)).into()
    }

    /// The elapsed time, the bar (click or drag), the length.
    fn progress_line(&self) -> Element<'_, Message> {
        let at = self.dragging.unwrap_or(self.position);
        let length = self.duration.max(at).max(1.0);
        let shown = self.current().is_some();
        let clock_text = |s: String| text(s).size(12).font(style::BOLD).color(BRUME);
        if self.current().is_some_and(|t| t.live) {
            // A live radio: no length, no seeking
            return container(crate::home::live_tag(1.0)).center_x(Length::Fill).height(24).center_y(24).into();
        }
        row![
            container(clock_text(if shown { clock(at) } else { String::new() })).align_right(48),
            container(slider(0.0..=length, at, Message::Drag).on_release(Message::Release).step(0.5).style(style::bar(style::ROUX))).padding([0, 10]),
            container(clock_text(if self.duration > 0.0 { clock(self.duration) } else { String::new() })).width(48),
        ]
        .height(24)
        .align_y(Alignment::Center)
        .into()
    }
}
