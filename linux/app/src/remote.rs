//! The account's other devices on this network (`miketune_core::remote`): what they play, going on with it here, or
//! sending them this computer's music. Shown in the player bar while one of them plays, and in the "Listen on" window.

use iced::widget::{button, column, container, row, space, text};
use iced::{Alignment, Element, Length, Task};
use miketune_core::remote::{AFTER, BEFORE, Device, Heard, Here, Order, Queue};

use crate::style::{self, GRIS, TEXTE};
use crate::widgets::{icon, one_line, symbol};
use crate::{App, Message, i18n, icons, random};

#[derive(Debug, Clone)]
pub enum Event {
    SetPlaying(String, bool),
    Previous(String),
    Next(String),
    /// The place on its progress bar, while dragged (seconds), then released.
    Drag(f64),
    Release(String),
    /// The player bar shows this computer's music again.
    Hide,
    Take(String),
    Send(String),
}

impl App {
    /// On each tick: says what plays here, and asks again what wasn't answered.
    pub fn remote_tick(&mut self) {
        let live = self.current().is_some_and(|t| t.live);
        let here = Here {
            track: self.current().cloned(),
            position: (self.position * 1000.0) as u64,
            duration: if live { 0 } else { (self.duration * 1000.0) as u64 },
            speed: self.player.as_ref().map_or(1.0, |p| p.preset().speed()),
            playing: self.playing(),
        };
        if let Some(name) = self.remote.tick(|| here) {
            self.error = Some(i18n::texts().nearby_no_answer.replace("%s", &name));
        }
        // The player bar takes the color of its cover, once downloaded
        if let Some(url) = self.remote.elsewhere().and_then(|d| d.image.clone())
            && self.remote_color.as_ref().is_none_or(|(of, _)| *of != url)
            && let Some(iced::widget::image::Handle::Bytes(_, bytes)) = self.thumbnails.get(&url)
        {
            let color = crate::backdrop::art(bytes).map_or(style::ROUX_NUIT, |art| art.color);
            self.remote_color = Some((url, color));
        }
    }

    pub fn remote_event(&mut self, event: Event) -> Task<Message> {
        match event {
            Event::SetPlaying(id, playing) => self.remote.set_playing(&id, playing),
            Event::Previous(id) => self.remote.previous(&id),
            Event::Next(id) => self.remote.next(&id),
            Event::Drag(at) => self.remote_drag = Some(at),
            Event::Release(id) => {
                if let Some(at) = self.remote_drag.take() {
                    self.remote.seek(&id, (at * 1000.0) as u64);
                }
            }
            Event::Hide => {
                self.remote.hide();
                self.close_sheet();
            }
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
        let order = self.remote.hear(heard);
        let covers = self.remote.devices().iter().filter_map(|d| d.image.clone()).collect();
        let covers = self.fetch(covers);
        Task::batch([covers, self.remote_order(order)])
    }

    fn remote_order(&mut self, order: Option<Order>) -> Task<Message> {
        match order {
            Some(Order::Pause) => self.play_pause(false),
            Some(Order::Play) => self.play_pause(true),
            Some(Order::Next) => self.advance(false),
            Some(Order::Previous) => self.update(Message::Previous),
            Some(Order::Seek(at)) => {
                self.seek_to(at as f64 / 1000.0);
                Task::none()
            }
            Some(Order::Given) => {
                // (the player bar shows where it plays now)
                self.player_open = false;
                if matches!(self.sheet, Some(crate::Sheet::Devices)) {
                    self.close_sheet();
                }
                self.play_pause(false)
            }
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

pub fn glyph(device: &Device) -> iced::widget::svg::Handle {
    match device.kind.as_str() {
        "tv" => icons::cast(),
        _ => icons::devices(),
    }
}
