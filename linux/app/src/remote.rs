//! The account's other devices on this network (`miketune_core::remote`): what they play, going on with it here, or
//! sending them this computer's music. Shown on Home while one of them plays, and in the "Listen on" window.

use iced::widget::{button, column, container, row, space, text};
use iced::{Alignment, Element, Length, Task};
use miketune_core::remote::{AFTER, BEFORE, Device, Heard, Here, Order, Queue};

use crate::style::{self, GRIS, TEXTE};
use crate::widgets::{icon, one_line, symbol};
use crate::{App, Message, i18n, icons, random};

#[derive(Debug, Clone)]
pub enum Event {
    SetPlaying(String, bool),
    Take(String),
    Send(String),
}

impl App {
    /// On each tick: says what plays here, and asks again what wasn't answered.
    pub fn remote_tick(&mut self) {
        let here = Here { track: self.current().cloned(), position: (self.position * 1000.0) as u64, playing: self.playing() };
        if let Some(name) = self.remote.tick(|| here) {
            self.error = Some(i18n::texts().nearby_no_answer.replace("%s", &name));
        }
    }

    pub fn remote_event(&mut self, event: Event) -> Task<Message> {
        match event {
            Event::SetPlaying(id, playing) => self.remote.set_playing(&id, playing),
            Event::Take(id) => self.remote.take(&id),
            Event::Send(id) => {
                if let Some(queue) = self.queue_to_give() {
                    self.remote.send_to(&id, queue);
                }
            }
        }
        Task::none()
    }

    pub fn remote_heard(&mut self, heard: Heard) -> Task<Message> {
        match self.remote.hear(heard) {
            Some(Order::Pause) => self.play_pause(false),
            Some(Order::Play) => self.play_pause(true),
            Some(Order::Next) => self.advance(false),
            Some(Order::Give(to)) => {
                if let Some(queue) = self.queue_to_give() {
                    self.remote.give(&to, queue);
                }
                Task::none()
            }
            Some(Order::Start(queue)) => {
                self.new_queue(queue.tracks, None);
                let start = self.start(queue.index);
                // (its stream comes in a later message: this is the place it starts from)
                if self.current().is_some_and(|t| !t.live) {
                    self.resume_from = Some(queue.position as f64 / 1000.0).filter(|at| *at > 1.0);
                }
                start
            }
            None => Task::none(),
        }
    }

    /// What plays here with the songs around it, as the other device will play them.
    fn queue_to_give(&self) -> Option<Queue> {
        let index = self.index?;
        let current = self.queue.get(index)?.clone();
        let position = if current.live { 0 } else { (self.position * 1000.0) as u64 };
        if self.shuffle {
            // Shuffled here: a shuffled order there
            let mut rest: Vec<_> = self.queue.iter().filter(|t| t.id != current.id).cloned().collect();
            for i in (1..rest.len()).rev() {
                rest.swap(i, random(i + 1));
            }
            rest.truncate(AFTER);
            rest.insert(0, current);
            return Some(Queue { index: 0, position, tracks: rest });
        }
        let first = index.saturating_sub(BEFORE);
        let tracks = self.queue[first..self.queue.len().min(index + 1 + AFTER)].to_vec();
        Some(Queue { index: index - first, position, tracks })
    }

    fn remote_buttons<'a>(&'a self, device: &'a Device, send: bool) -> iced::widget::Row<'a, Message> {
        let t = i18n::texts();
        let free = self.remote.passing().is_none();
        let action = |label: &'static str, event: Event| {
            button(text(label).size(13).font(style::EXTRABOLD).color(if free { style::ROUX_CLAIR } else { GRIS }).wrapping(text::Wrapping::None))
                .on_press_maybe(free.then_some(Message::Remote(event)))
                .padding([8, 12])
                .style(style::item(false, 18.0))
        };
        let mut buttons = row![].spacing(2).align_y(Alignment::Center);
        if !device.title.is_empty() {
            let glyph = if device.playing { icons::pause() } else { icons::play() };
            buttons = buttons.push(symbol(glyph, 40.0, 22.0, TEXTE, Some(Message::Remote(Event::SetPlaying(device.id.clone(), !device.playing)))));
        }
        if device.track.is_some() {
            buttons = buttons.push(action(t.nearby_take, Event::Take(device.id.clone())));
        }
        if send && self.current().is_some() {
            buttons = buttons.push(action(t.nearby_send, Event::Send(device.id.clone())));
        }
        buttons
    }

    /// Home, while another device plays and nothing plays here.
    pub fn remote_card(&self) -> Option<Element<'_, Message>> {
        let device = self.remote.devices().iter().find(|d| d.playing).filter(|_| !self.playing())?;
        let title = i18n::texts().nearby_playing_on.replace("%s", &device.name);
        let lines = column![
            text(title).size(12).font(style::BOLD).color(style::ROUX_CLAIR).wrapping(text::Wrapping::None),
            one_line(&device.title, 15.0, style::EXTRABOLD, TEXTE),
            one_line(&device.artist, 12.0, style::BOLD, GRIS)
        ]
        .spacing(2);
        let line = row![icon(glyph(device), 24.0, style::ROUX_CLAIR), container(lines).width(Length::Fill).clip(true), self.remote_buttons(device, false)]
            .spacing(16)
            .align_y(Alignment::Center);
        let card = container(line).padding([10, 16]).width(Length::Fill).style(style::filled(style::SURFACE_HIGH, 16.0));
        Some(container(card).padding([0, 20]).into())
    }

    /// The other devices in "Listen on".
    pub fn remote_rows(&self) -> Vec<Element<'_, Message>> {
        let t = i18n::texts();
        self.remote
            .devices()
            .iter()
            .map(|device| {
                let color = if device.playing { style::ROUX_CLAIR } else { TEXTE };
                let song = if device.title.is_empty() { t.nearby_idle } else { &device.title };
                let lines = column![one_line(&device.name, 15.0, style::BOLD, color), one_line(song, 12.0, style::BOLD, GRIS)].spacing(2);
                let line = row![icon(glyph(device), 22.0, color), container(lines).width(Length::Fill).clip(true)].spacing(16).align_y(Alignment::Center);
                let actions = row![space().width(26), self.remote_buttons(device, true)];
                container(column![line, actions].spacing(2)).padding([8, 14]).into()
            })
            .collect()
    }
}

fn glyph(device: &Device) -> iced::widget::svg::Handle {
    match device.kind.as_str() {
        "tv" => icons::cast(),
        _ => icons::devices(),
    }
}
