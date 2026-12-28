//! The account's other devices on this network (`miketune_core::remote`): what they play, going on with it here, or
//! sending them this computer's music. Shown in the player bar while one of them plays, and in the "Listen on" window.

use iced::widget::{button, column, container, row, space};
use iced::{Alignment, Element, Length, Task};
use miketune_core::remote::{AFTER, BEFORE, Device, Heard, Here, Order, Queue};

use crate::style::{self, GRIS, TEXTE};
use crate::widgets::{icon, one_line};
use crate::{App, Message, i18n, icons, random};

#[derive(Debug, Clone)]
pub enum Event {
    SetPlaying(String, bool),
    Previous(String),
    Next(String),
    /// The place on its progress bar, while dragged (seconds), then released.
    Drag(f64),
    Release(String),
    /// A device picked in the list: what plays goes on there.
    PlayOn(String),
    /// …or here, on this output.
    PlayHere(Option<String>),
    Take(String),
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
            Event::PlayOn(id) => {
                let from = self.remote.elsewhere().map(|d| (d.id.clone(), d.track.is_some()));
                match from {
                    _ if self.remote.passing().is_some() => {}
                    Some((from, _)) if from == id => self.remote.set_playing(&id, true),
                    Some((from, true)) => self.remote.pass(&from, &id),
                    // (a file of that device: nothing to give)
                    Some(_) => {}
                    None => match self.queue_to_give() {
                        Some(queue) => self.remote.send_to(&id, queue),
                        None => self.remote.set_playing(&id, true),
                    },
                }
            }
            Event::PlayHere(output) => {
                let pick = output.map_or_else(Task::none, |output| self.update(Message::PickOutput(output)));
                if let Some(id) = self.remote.elsewhere().filter(|d| d.track.is_some()).map(|d| d.id.clone()) {
                    self.remote.take(&id);
                }
                return pick;
            }
            Event::Take(id) => self.remote.take(&id),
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
                if matches!(self.sheet, Some(crate::Sheet::Devices)) {
                    self.close_sheet();
                }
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

    /// The other devices in "Listen on": a click plays the music there.
    pub fn remote_rows(&self) -> Vec<Element<'_, Message>> {
        let t = i18n::texts();
        let current = self.remote.elsewhere().map(|d| d.id.as_str());
        self.remote
            .devices()
            .iter()
            .map(|device| {
                let on = current == Some(device.id.as_str());
                let color = if on { style::ROUX_CLAIR } else { TEXTE };
                let detail = if self.remote.passing() == Some(device.id.as_str()) && !on {
                    t.loading
                } else if device.title.is_empty() {
                    t.nearby_idle
                } else {
                    &device.title
                };
                let lines = column![one_line(&device.name, 15.0, if on { style::EXTRABOLD } else { style::BOLD }, color), one_line(detail, 12.0, style::BOLD, GRIS)].spacing(2);
                let check: Element<'_, Message> = if on { icon(icons::check(), 20.0, style::ROUX_CLAIR).into() } else { space().width(20).into() };
                button(row![icon(glyph(device), 22.0, color), container(lines).width(Length::Fill).clip(true), check].spacing(16).align_y(Alignment::Center))
                    .on_press(Message::Remote(Event::PlayOn(device.id.clone())))
                    .padding([10, 14])
                    .width(Length::Fill)
                    .style(style::item(false, 14.0))
                    .into()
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
