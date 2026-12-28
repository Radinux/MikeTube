//! One playback for the account's devices on this network (`miketune_core::remote`). While another one has the sound, the
//! song, the queue and the modes shown here are a copy of its own, and the buttons command it; "Listen on" moves the
//! sound from one to the other.

use iced::widget::{button, column, container, row, space};
use iced::{Alignment, Element, Length, Task};
use miketune_core::effects::Preset;
use miketune_core::remote::{AFTER, BEFORE, Device, Heard, Here, Order, Queue};
use miketune_core::{Track, queue, remote};

use crate::style::{self, GRIS, TEXTE};
use crate::widgets::{icon, one_line};
use crate::{App, Message, Repeat, Sheet, i18n, icons, random};

#[derive(Debug, Clone)]
pub enum Event {
    /// A device picked in the list: what plays goes on there.
    PlayOn(String),
    /// …or here, on this output.
    PlayHere(Option<String>),
}

impl App {
    /// The sound is on another device: this one copies it.
    pub fn following(&self) -> bool {
        self.remote.elsewhere().is_some()
    }

    /// On each tick, and after each message: says what plays here, and does what the others ask.
    pub fn remote_tick(&mut self) -> Task<Message> {
        let volume = self.level();
        let here = Here {
            queue: &self.queue,
            index: self.index,
            position: (self.position * 1000.0) as u64,
            duration: (self.duration * 1000.0) as u64,
            speed: self.player.as_ref().map_or(1.0, |p| p.preset().speed()),
            playing: self.player.as_ref().is_some_and(|p| p.is_playing()),
            loading: self.loading,
            shuffle: self.shuffle,
            repeat: self.repeat as u8,
            volume: Some(volume),
            effect: self.player.as_ref().map(|p| p.preset()).unwrap_or_default(),
            kept: self.kept_effect,
            wave: self.player_open && crate::lights::on(),
        };
        self.remote.tick(&here);
        self.remote.send_wave(self.player.as_ref().map(|p| p.spectrum()), &here);
        if let Some(device) = self.remote.elsewhere() {
            self.position = device.position_now() as f64 / 1000.0;
        }
        self.remote_orders()
    }

    /// The app closes.
    pub fn remote_leave(&mut self) {
        let here = Here { queue: &self.queue, index: self.index, position: (self.position * 1000.0) as u64, duration: (self.duration * 1000.0) as u64, speed: 1.0, ..Here::default() };
        self.remote.leave(&here);
    }

    pub fn remote_event(&mut self, event: Event) -> Task<Message> {
        match event {
            Event::PlayOn(id) => {
                match self.remote.elsewhere() {
                    _ if self.remote.passing().is_some() => {}
                    Some(from) if from.id == id => self.remote.set_playing(true),
                    // (a file of that device: nothing to send)
                    Some(from) if from.track.is_none() => self.error = Some(i18n::texts().nearby_file_only.into()),
                    _ => {
                        if let Some(queue) = self.queue_to_give(false, false) {
                            self.remote.hand(&id, &queue, false);
                        }
                    }
                }
                self.remote_orders()
            }
            Event::PlayHere(output) => {
                if self.following() && !self.can_come() {
                    return Task::none();
                }
                let pick = output.map_or_else(Task::none, |output| self.update(Message::PickOutput(output)));
                self.close_devices();
                Task::batch([pick, self.take_here()])
            }
        }
    }

    pub fn remote_heard(&mut self, heard: Heard) -> Task<Message> {
        self.remote.hear(heard);
        let orders = self.remote_orders();
        Task::batch([orders, self.remote_tick()])
    }

    /// What the other devices ask of this one, and what changed on the copied one.
    pub fn remote_orders(&mut self) -> Task<Message> {
        let orders = self.remote.orders();
        Task::batch(orders.into_iter().map(|order| self.remote_order(order)).collect::<Vec<_>>())
    }

    fn remote_order(&mut self, order: Order) -> Task<Message> {
        let place = |queue: &[Track], id: &str| queue.iter().position(|t| t.id == id);
        match order {
            Order::Pause => return self.play_pause(false),
            Order::Play => return self.play_pause(true),
            Order::Next => return self.advance(false),
            Order::Previous { restart } => {
                if !restart {
                    self.previous_at = Some(std::time::Instant::now());
                }
                return self.update(Message::Previous);
            }
            Order::Seek(at) => self.seek_to(at as f64 / 1000.0),
            Order::Choose(id) => return place(&self.queue, &id).map_or_else(Task::none, |i| self.start(i)),
            Order::PlayNext(track) => return self.play_next(track),
            Order::Enqueue(track) => return self.enqueue(track),
            Order::Remove(id) => return place(&self.queue, &id).map_or_else(Task::none, |i| self.remove_from_queue(i)),
            Order::Move(id, at) => {
                if let (Some(from), Some(to), Some(index)) = (place(&self.queue, &id), place(&self.queue, &at), &mut self.index) {
                    queue::shift(&mut self.queue, index, from, to);
                    return self.repick();
                }
            }
            Order::Shuffle(on) => return self.set_shuffle(on),
            Order::Repeat(mode) => return self.set_repeat(Repeat::from(mode)),
            Order::Volume(level) => return self.update(Message::Volume(level)),
            Order::Effect(preset, keep) => return self.update(if keep { Message::KeepEffect(preset) } else { Message::Effect(preset) }),
            Order::Stop => self.close_playback(),
            Order::Start(queue) => return self.play_given(queue),
            Order::Follow => {
                self.note_listen();
                self.close_devices();
                // (a song still on its way here isn't waited for any more)
                self.request += 1;
                self.awaiting = None;
                self.next_pick = None;
                self.resume_from = None;
                self.sound = None;
                self.dragging = None;
                if let Some(player) = &mut self.player {
                    player.stop(false);
                    player.stop_cast();
                    player.set_volume(self.volume as f64);
                }
            }
            Order::Mirror => return self.mirror(),
            Order::Queue(tracks, plain) => {
                // The list it was started from stays marked as playing while its songs are still those
                let known = self.current().is_some_and(|now| tracks.iter().any(|t| t.id == now.id));
                let from = self.from.take().filter(|_| known);
                self.new_queue(tracks, None);
                self.from = from;
                self.plain = plain;
                self.index = None;
                return self.fetch(self.queue.iter().filter_map(|t| t.thumbnail.clone()).collect());
            }
            Order::Park(at, length) => {
                self.position = at as f64 / 1000.0;
                self.duration = length as f64 / 1000.0;
                self.loading = false;
                self.arrange();
                if let Some(track) = self.current().cloned() {
                    self.order.started(&track.id);
                    self.heard = Some((track, 0.0, self.position));
                }
            }
            Order::Close => self.close_playback(),
            Order::Silent(name) => self.error = Some(i18n::texts().nearby_no_answer.replace("%s", &name)),
        }
        Task::none()
    }

    /// Shows what the copied device plays.
    pub fn mirror(&mut self) -> Task<Message> {
        let Some(device) = self.remote.elsewhere().cloned() else { return Task::none() };
        let song = device.song();
        let before = self.current().map(|t| t.id.clone());
        let told = device.index.filter(|i| self.remote.has_queue() && self.queue.get(*i).is_some_and(|t| t.id == song.id));
        let index = told.or_else(|| self.queue.iter().position(|t| t.id == song.id)).unwrap_or_else(|| {
            // (its queue is on its way)
            self.new_queue(vec![song.clone()], None);
            0
        });
        self.index = Some(index);
        self.shuffle = device.shuffle;
        self.repeat = Repeat::from(device.repeat);
        self.loading = device.loading;
        self.position = device.position_now() as f64 / 1000.0;
        let track = self.queue[index].clone();
        self.take_effects(device.effect, device.kept, &track.id);
        self.duration = if device.duration > 0 { device.duration as f64 / 1000.0 } else { track.duration.unwrap_or(0) as f64 };
        if before.as_ref() == Some(&track.id) {
            return Task::none();
        }
        self.order.started(&track.id);
        self.error = None;
        if device.track.is_none() {
            // A file of that device: no lyrics to look for
            self.lyrics_asked.insert(track.id.clone());
            self.lyrics.insert(track.id.clone(), None);
        }
        let picture = self.fetch(track.thumbnail.iter().cloned().collect());
        Task::batch([picture, self.dress(&track)])
    }

    /// The audio effects of the copied device, or of a queue that comes here: `effect` for this song, `kept` for all.
    fn take_effects(&mut self, effect: Preset, kept: Preset, song: &str) {
        self.kept_effect = kept;
        self.effect_for = (effect != kept).then(|| song.to_string());
        if let Some(player) = self.player.as_mut().filter(|p| p.preset() != effect) {
            player.set_preset(effect);
        }
    }

    /// A song of the copied device's queue, chosen here: it's asked for, and shown at once.
    pub fn choose_there(&mut self, index: usize) -> Task<Message> {
        if let Some(track) = self.queue.get(index).cloned() {
            self.remote.choose(&track.id);
            self.remote.show(&track, index);
        }
        self.remote_orders()
    }

    /// The song after or before the one the copied device plays.
    pub fn skip_there(&mut self, forward: bool) -> Task<Message> {
        let Some(device) = self.remote.elsewhere() else { return Task::none() };
        if !forward {
            // First back to the start, then to the one before, as everywhere
            let again = self.previous_at.replace(std::time::Instant::now()).is_some_and(|at| at.elapsed() < crate::PREVIOUS_AGAIN);
            if !again && !device.live && device.position_now() > 500 {
                self.remote.seek(0);
                return self.remote_orders();
            }
        }
        // (a computer draws its next song when it shuffles)
        let known = self.remote.has_queue() && (device.kind != "pc" || (!device.shuffle && device.repeat != 2));
        let index = self.index.filter(|_| known).and_then(|i| if forward { Some(i + 1) } else { i.checked_sub(1) });
        let to = index.and_then(|i| Some((i, self.queue.get(i)?.clone())));
        let id = to.as_ref().map(|(_, t)| t.id.as_str());
        if forward { self.remote.next(id) } else { self.remote.previous(id) }
        if let Some((index, track)) = to {
            self.remote.show(&track, index);
        }
        self.remote_orders()
    }

    /// What plays elsewhere can go on here (else, why it can't is shown).
    fn can_come(&mut self) -> bool {
        let file = self.remote.elsewhere().is_some_and(|d| d.track.is_none());
        if file {
            self.error = Some(i18n::texts().nearby_file_only.into());
        }
        !file
    }

    /// The sound comes here, and the song goes on where it is.
    pub fn take_here(&mut self) -> Task<Message> {
        if !self.can_come() {
            return Task::none();
        }
        let Some(from) = self.remote.take_over() else { return Task::none() };
        self.arrange();
        self.start_from(from.position_now())
    }

    /// Starts the current song at `position` (milliseconds).
    fn start_from(&mut self, position: u64) -> Task<Message> {
        let Some(index) = self.index else { return Task::none() };
        let start = self.start(index);
        // (its stream comes in a later message: this is the place it starts from)
        if self.current().is_some_and(|t| !t.live) {
            self.position = position as f64 / 1000.0;
            self.resume_from = Some(self.position).filter(|at| *at > 1.0);
        }
        start
    }

    /// A song of this queue started here while another device has the sound: it goes there, with the queue.
    pub fn play_there(&mut self, index: usize, mix: bool) -> Task<Message> {
        self.index = Some(index);
        let Some(to) = self.remote.elsewhere().map(|d| d.id.clone()) else { return Task::none() };
        if let Some(queue) = self.queue_to_give(true, mix) {
            self.remote.hand(&to, &queue, true);
        }
        let dress = self.current().cloned().map_or_else(Task::none, |track| self.dress(&track));
        Task::batch([dress, self.remote_orders()])
    }

    /// A queue sent by another device plays here.
    fn play_given(&mut self, given: Queue) -> Task<Message> {
        self.close_devices();
        let radio = (given.mix && given.tracks.len() == 1).then(|| given.tracks[0].clone()).filter(|t| !t.live);
        self.new_queue(given.tracks, None);
        self.index = Some(given.index);
        self.shuffle = given.shuffle;
        self.repeat = Repeat::from(given.repeat);
        self.plain = given.plain;
        if let Some((effect, kept)) = given.effects
            && let Some(id) = self.current().map(|t| t.id.clone())
        {
            self.take_effects(effect, kept, &id);
        }
        self.arrange();
        let pictures = self.fetch(self.queue.iter().filter_map(|t| t.thumbnail.clone()).collect());
        let start = self.start_from(given.position);
        Task::batch([pictures, start, radio.map_or_else(Task::none, |track| self.ask_radio(track))])
    }

    /// The queue in its order before the shuffle: here, shuffling picks the next song and leaves the queue as it is.
    fn arrange(&mut self) {
        let plain = std::mem::take(&mut self.plain);
        let Some(now) = self.current().map(|t| t.id.clone()).filter(|_| !plain.is_empty()) else { return };
        let mut left: Vec<Option<Track>> = std::mem::take(&mut self.queue).into_iter().map(Some).collect();
        self.queue = plain.iter().filter_map(|i| left.get_mut(*i)?.take()).collect();
        self.queue.extend(left.into_iter().flatten());
        self.index = self.queue.iter().position(|t| t.id == now);
    }

    /// The song playing with those around it, as the other device will play them. `fresh`: from its start.
    fn queue_to_give(&self, fresh: bool, mix: bool) -> Option<Queue> {
        let index = self.index?;
        let current = self.queue.get(index)?;
        // (an effect picked for one song alone doesn't go to the next)
        let effect = self.player.as_ref().map(|p| p.preset()).filter(|_| !fresh).unwrap_or(self.kept_effect);
        let given = Queue { position: if fresh || current.live { 0 } else { (self.position * 1000.0) as u64 }, shuffle: self.shuffle, repeat: self.repeat as u8, mix, effects: Some((effect, self.kept_effect)), ..Queue::default() };
        let mut places: Vec<usize> = (0..self.queue.len()).filter(|i| remote::is_id(&self.queue[*i].id)).collect();
        let at = if self.shuffle && self.plain.is_empty() {
            // Shuffled here: a shuffled order there
            places.retain(|i| *i != index);
            for i in (1..places.len()).rev() {
                places.swap(i, random(i + 1));
            }
            places.truncate(AFTER);
            places.insert(0, index);
            0
        } else {
            let at = places.iter().position(|i| *i == index)?;
            let first = at.saturating_sub(BEFORE);
            places = places[first..places.len().min(at + 1 + AFTER)].to_vec();
            at - first
        };
        // The order before the shuffle, in places of the queue sent
        let mut plain: Vec<usize> = Vec::new();
        if self.shuffle {
            let sent: std::collections::HashMap<usize, usize> = places.iter().enumerate().map(|(to, from)| (*from, to)).collect();
            let order: Vec<usize> = if self.plain.is_empty() { (0..self.queue.len()).collect() } else { self.plain.clone() };
            plain = order.iter().filter_map(|i| sent.get(i).copied()).collect();
        }
        Some(Queue { index: at, tracks: places.into_iter().map(|i| self.queue[i].clone()).collect(), plain, ..given })
    }

    /// Nothing plays any more, nowhere: the player closes.
    fn close_playback(&mut self) {
        self.note_listen();
        self.remote.let_go();
        self.request += 1;
        if let Some(player) = &mut self.player {
            player.stop(false);
        }
        self.new_queue(Vec::new(), None);
        self.index = None;
        self.next_pick = None;
        self.awaiting = None;
        self.loading = false;
        self.player_open = false;
        self.position = 0.0;
        self.duration = 0.0;
        self.sound = None;
        self.art = None;
    }

    fn close_devices(&mut self) {
        if matches!(self.sheet, Some(Sheet::Devices)) {
            self.close_sheet();
        }
    }

    /// The other devices in "Listen on": a click moves the sound there.
    pub fn remote_rows(&self) -> Vec<Element<'_, Message>> {
        let t = i18n::texts();
        let current = self.remote.elsewhere().map(|d| d.id.as_str());
        self.remote
            .devices()
            .iter()
            .map(|device| {
                let on = current == Some(device.id.as_str());
                let color = if on { style::ROUX_CLAIR } else { TEXTE };
                let mut lines = column![one_line(&device.name, 15.0, if on { style::EXTRABOLD } else { style::BOLD }, color)].spacing(2);
                if self.remote.passing() == Some(device.id.as_str()) && !on {
                    lines = lines.push(one_line(t.loading, 12.0, style::BOLD, GRIS));
                }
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
