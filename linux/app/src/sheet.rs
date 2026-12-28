//! The window in the middle of the app (Android's bottom sheets): naming a new playlist, or picking the
//! playlist the playing song goes to. Over a dim veil that closes it.

use iced::widget::{Column, button, column, container, mouse_area, opaque, progress_bar, row, scrollable, space, text, text_input};
use iced::{Alignment, Background, Border, Color, Element, Length, Shadow, Vector};

use crate::style::{self, GRIS, TEXTE};
use crate::widgets::icon;
use crate::{App, Finder, Message, Sheet, i18n, icons};
use miketune_core::{Recognized, cast};

/// The name field (focused when the window opens).
pub const NAME: &str = "playlist-name";

impl App {
    /// `shown`: from 0 (away) to 1 (in place), as it comes in or goes away.
    pub fn sheet<'a>(&'a self, sheet: &'a Sheet, shown: f32) -> Element<'a, Message> {
        let t = i18n::texts();
        let content: Element<'a, Message> = match sheet {
            Sheet::NewPlaylist { name, .. } => {
                let field = text_input(t.playlist_name, name)
                    .id(NAME)
                    .on_input(Message::PlaylistName)
                    .on_submit(Message::CreatePlaylist)
                    .size(16)
                    .padding([12, 16])
                    .style(style::field);
                let create = button(text(t.create).size(14).font(style::EXTRABOLD))
                    .on_press_maybe((!name.trim().is_empty()).then_some(Message::CreatePlaylist))
                    .padding([10, 22])
                    .style(style::pill);
                let cancel = button(text(t.cancel).size(14).font(style::BOLD)).on_press(Message::CloseSheet).padding([10, 18]).style(style::capsule(false));
                column![title(t.new_playlist), field, row![space::horizontal(), cancel, create].spacing(10)].spacing(18).into()
            }
            Sheet::AddTo(track) => {
                let new = self.choice(self.art(None, 44.0, 10.0.into(), icons::plus()), t.new_playlist, String::new(), Some(Message::NewPlaylist(Some(track.clone()))));
                let mut list = Column::new().push(new).spacing(2);
                for playlist in self.library.pinned_first() {
                    let inside = playlist.items.iter().any(|t| t.id == track.id);
                    let cover = self.mosaic(&playlist.items, 44.0, 10.0, icons::music());
                    list = list.push(self.choice(cover, &playlist.name, t.count(playlist.items.len()), (!inside).then(|| Message::AddTo(playlist.id.clone()))));
                }
                column![title(t.playlist_add), scrollable(list).style(style::scrollbar).height(Length::Shrink)].spacing(14).into()
            }
            Sheet::Finder(step) => self.finder(step),
            Sheet::Sort(id) => self.sort_sheet(id),
            Sheet::Devices => self.devices_sheet(),
            Sheet::Sleep => self.sleep_sheet(),
            Sheet::Track { track, list } => {
                let head = row![
                    self.art(track.thumbnail.as_deref(), 52.0, 12.0.into(), icons::music()),
                    column![
                        text(track.title.as_str()).size(16).font(style::EXTRABOLD).color(TEXTE).wrapping(text::Wrapping::None),
                        text(track.artists.as_str()).size(13).color(GRIS).wrapping(text::Wrapping::None),
                    ]
                    .spacing(2)
                    .width(Length::Fill)
                    .clip(true),
                ]
                .spacing(14)
                .align_y(Alignment::Center);
                let mut items = column![
                    menu_row(icons::next(), t.play_next, Message::PlayNext(track.clone())),
                    menu_row(icons::queue(), t.queue_add, Message::Enqueue(track.clone())),
                    menu_row(icons::playlist_add(), t.playlist_add, Message::PickPlaylist(track.clone())),
                ]
                .spacing(2);
                if !track.live {
                    items = items.push(menu_row(icons::mix(), t.mix_start, Message::StartMix(track.clone())));
                }
                if let Some(id) = &track.artist_id {
                    items = items.push(menu_row(icons::person(), t.go_artist, Message::Go(crate::Place::Artist(id.clone()))));
                }
                if let Some(id) = &track.album_id {
                    items = items.push(menu_row(icons::album(), t.go_album, Message::Go(crate::Place::Album(id.clone()))));
                }
                match list {
                    crate::List::Queue => {
                        if let Some(i) = self.queue.iter().position(|t| t.id == track.id).filter(|i| self.index != Some(*i)) {
                            items = items.push(menu_row(icons::trash(), t.queue_remove, Message::QueueRemove(i)));
                        }
                    }
                    crate::List::Page(crate::Place::Favorites) => items = items.push(menu_row(icons::trash(), t.favorites_remove, Message::RemoveTrack(list.clone(), track.id.clone()))),
                    crate::List::Page(crate::Place::Playlist(_)) => items = items.push(menu_row(icons::trash(), t.playlist_remove_track, Message::RemoveTrack(list.clone(), track.id.clone()))),
                    _ => {}
                }
                column![head, items].spacing(14).into()
            }
            Sheet::PlaylistMenu { id, confirm } => {
                let Some(playlist) = self.library.playlist(id) else { return space().into() };
                let head = row![
                    self.mosaic(&playlist.items, 52.0, 12.0, icons::music()),
                    column![
                        text(playlist.name.as_str()).size(16).font(style::EXTRABOLD).color(TEXTE).wrapping(text::Wrapping::None),
                        text(t.count(playlist.items.len())).size(13).color(GRIS),
                    ]
                    .spacing(2)
                    .width(Length::Fill)
                    .clip(true),
                ]
                .spacing(14)
                .align_y(Alignment::Center);
                let delete = button(
                    row![icon(icons::trash(), 22.0, style::ROUX_CLAIR), text(if *confirm { t.confirm_again } else { t.playlist_delete }).size(15).font(style::BOLD).color(style::ROUX_CLAIR)]
                        .spacing(16)
                        .align_y(Alignment::Center),
                )
                .on_press(Message::DeletePlaylist(id.clone()))
                .padding([12, 14])
                .width(Length::Fill)
                .style(style::item(false, 14.0));
                let items = column![
                    menu_row(icons::pencil(), t.playlist_rename, Message::Rename(id.clone())),
                    menu_row(icons::pin(), if playlist.pinned { t.playlist_unpin } else { t.playlist_pin }, Message::Pin(id.clone())),
                    delete,
                ]
                .spacing(2);
                column![head, items].spacing(14).into()
            }
            Sheet::Rename { name, .. } => {
                let field = text_input(t.playlist_name, name).id(NAME).on_input(Message::RenameText).on_submit(Message::ConfirmRename).size(16).padding([12, 16]).style(style::field);
                let ok = button(text(t.playlist_rename).size(14).font(style::EXTRABOLD))
                    .on_press_maybe((!name.trim().is_empty()).then_some(Message::ConfirmRename))
                    .padding([10, 22])
                    .style(style::pill);
                let cancel = button(text(t.cancel).size(14).font(style::BOLD)).on_press(Message::CloseSheet).padding([10, 18]).style(style::capsule(false));
                column![
                    row![icon(icons::pencil(), 22.0, style::ROUX_CLAIR), text(t.playlist_rename).size(20).font(style::BOLD).color(TEXTE)].spacing(10).align_y(Alignment::Center),
                    field,
                    row![space::horizontal(), cancel, ok].spacing(10)
                ]
                .spacing(18)
                .into()
            }
        };
        let card = container(content).width(420).max_height(560).padding(22).style(|_| container::Style {
            background: Some(Background::Color(style::SURFACE)),
            border: Border { radius: 28.0.into(), ..Border::default() },
            shadow: Shadow { color: style::alpha(Color::BLACK, 0.5), offset: Vector::new(0.0, 16.0), blur_radius: 40.0 },
            ..container::Style::default()
        });
        let veil = mouse_area(container(space()).width(Length::Fill).height(Length::Fill).style(style::filled(style::alpha(Color::BLACK, 0.45 * shown), 0.0))).on_press(Message::CloseSheet);
        iced::widget::stack![opaque(veil), container(opaque(crate::motion::grow(card, shown))).center(Length::Fill)].into()
    }

    /// Recognizing the song playing around: listening, then the song and where it went.
    fn finder<'a>(&'a self, step: &'a Finder) -> Element<'a, Message> {
        let t = i18n::texts();
        let close = |label: &'static str| button(text(label).size(14).font(style::BOLD)).on_press(Message::CloseSheet).padding([10, 18]).style(style::capsule(false));
        let pill = |label: &'static str, message: Message| {
            button(container(text(label).size(14).font(style::EXTRABOLD)).center_x(Length::Fill)).on_press(message).padding([11, 22]).width(Length::Fill).style(style::pill)
        };
        let body: Element<'a, Message> = match step {
            Finder::Listening(progress) => {
                let mic = crate::widgets::disc(icons::listen(), 110.0, 50.0, style::ROUX, style::ENCRE, None);
                let bar = progress_bar(0.0..=1.0, *progress).girth(6).length(220).style(|_| progress_bar::Style {
                    background: style::white(0.12).into(),
                    bar: style::ROUX_CLAIR.into(),
                    border: Border { radius: 3.0.into(), ..Border::default() },
                });
                column![
                    heading(t.rec_listening),
                    container(mic).padding([10, 0]),
                    bar,
                    text(t.rec_listening_text).size(14).color(GRIS).center(),
                    row![space::horizontal(), close(t.rec_stop)],
                ]
                .spacing(14)
                .align_x(Alignment::Center)
                .into()
            }
            Finder::Matching(song) => column![self.song_card(song), text(t.rec_matching).size(13).color(GRIS), row![space::horizontal(), close(t.rec_close)]]
                .spacing(12)
                .align_x(Alignment::Center)
                .into(),
            Finder::Found { song, track, playlist, fresh } => {
                let status = match (track, fresh) {
                    (None, _) => t.rec_not_on_youtube.to_string(),
                    (Some(_), true) => t.rec_added.replace("%s", t.found_songs),
                    (Some(_), false) => t.rec_already.replace("%s", t.found_songs),
                };
                let mut page = column![self.song_card(song), text(status).size(13).font(style::BOLD).color(style::ROUX_CLAIR)].spacing(12).align_x(Alignment::Center);
                if let Some(track) = track {
                    page = page.push(pill(t.rec_play, Message::PlayFound(track.clone())));
                }
                let mut buttons = row![].spacing(10);
                if let Some(id) = playlist {
                    buttons = buttons.push(button(text(t.rec_open).size(14).font(style::BOLD)).on_press(Message::OpenFound(id.clone())).padding([10, 18]).style(style::capsule(false)));
                }
                page.push(buttons.push(space::horizontal()).push(close(t.rec_close))).into()
            }
            Finder::NotFound | Finder::Failed | Finder::NoMic(_) => {
                let (head, body) = match step {
                    Finder::NotFound => (t.rec_none, t.rec_none_text.to_string()),
                    Finder::Failed => (t.rec_failed, t.rec_failed_text.to_string()),
                    Finder::NoMic(e) => (t.rec_no_mic, e.clone()),
                    _ => unreachable!(),
                };
                column![
                    heading(head),
                    text(body).size(14).color(GRIS).center(),
                    pill(t.rec_retry, Message::Recognize),
                    row![space::horizontal(), close(t.rec_close)],
                ]
                .spacing(14)
                .align_x(Alignment::Center)
                .into()
            }
        };
        column![row![icon(icons::listen(), 20.0, style::ROUX_CLAIR), text(t.rec_title).size(14).font(style::BOLD).color(GRIS)].spacing(8).align_y(Alignment::Center), body]
            .spacing(16)
            .width(Length::Fill)
            .into()
    }

    /// The recognized song: its cover, title and artist.
    fn song_card<'a>(&'a self, song: &'a Recognized) -> Element<'a, Message> {
        column![
            self.art(song.cover.as_deref(), 168.0, 18.0.into(), icons::music()),
            text(song.title.as_str()).size(21).font(style::EXTRABOLD).color(TEXTE).center(),
            text(song.artist.as_str()).size(15).color(GRIS).center(),
        ]
        .spacing(6)
        .align_x(Alignment::Center)
        .into()
    }

    /// A line to pick: a picture, a name, a count; `None`: already there (greyed).
    fn choice<'a>(&'a self, art: Element<'a, Message>, name: &'a str, count: String, on_press: Option<Message>) -> Element<'a, Message> {
        let color = if on_press.is_some() { TEXTE } else { style::white(0.4) };
        let mut label = column![text(name).size(15).font(style::BOLD).color(color).wrapping(text::Wrapping::None)].spacing(2);
        if !count.is_empty() {
            label = label.push(text(count).size(12).color(GRIS));
        }
        button(row![art, container(label).width(Length::Fill).clip(true)].spacing(14).align_y(Alignment::Center))
            .on_press_maybe(on_press)
            .padding([6, 8])
            .width(Length::Fill)
            .style(style::item(false, 14.0))
            .into()
    }
}

/// A line of a menu: its symbol and what it does.
impl App {
    /// The sleep timer: after how long the music pauses.
    fn sleep_sheet(&self) -> Element<'_, Message> {
        use crate::queue::Sleep;
        let t = i18n::texts();
        let line = |label: String, on: bool, sleep: Option<Sleep>| {
            let color = if on { style::ROUX_CLAIR } else { TEXTE };
            let check: Element<'_, Message> = if on { icon(icons::check(), 20.0, style::ROUX_CLAIR).into() } else { space().width(20).into() };
            button(row![text(label).size(15).font(style::BOLD).color(color).width(Length::Fill), check].align_y(Alignment::Center))
                .on_press(Message::Sleep(sleep))
                .padding([11, 14])
                .width(Length::Fill)
                .style(style::item(false, 14.0))
        };
        let now = std::time::Instant::now();
        let mut list = Column::new().spacing(2);
        for minutes in [15, 30, 45, 60, 90] {
            list = list.push(line(i18n::duration(minutes), false, Some(Sleep::At(now + std::time::Duration::from_secs(minutes * 60)))));
        }
        list = list.push(line(t.sleep_end_of_song.to_string(), self.sleep == Some(Sleep::EndOfSong), Some(Sleep::EndOfSong)));
        list = list.push(line(t.sleep_off.to_string(), self.sleep.is_none(), None));
        let mut page = column![row![icon(icons::moon(), 22.0, style::ROUX_CLAIR), text(t.sleep_timer).size(20).font(style::BOLD).color(TEXTE)].spacing(10).align_y(Alignment::Center)].spacing(14);
        if let Some(Sleep::At(at)) = self.sleep {
            let left = i18n::duration(at.saturating_duration_since(now).as_secs().div_ceil(60));
            page = page.push(text(t.sleep_stops_in.replace("%s", &left)).size(14).font(style::BOLD).color(style::ROUX_CLAIR));
        }
        page.push(list).into()
    }

    /// "Listen on" (the Android app's Devices button): this computer's outputs (a Bluetooth headset among them once
    /// paired), then the Cast devices on the network.
    fn devices_sheet(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let player = self.player.as_ref();
        let casting = player.and_then(|p| p.casting());
        let current = player.and_then(|p| p.output());
        let line = |handle, name: String, detail: String, on: bool, on_press: Option<Message>| -> Element<'_, Message> {
            let color = if on { style::ROUX_CLAIR } else { TEXTE };
            let mut label = column![text(name).size(15).font(if on { style::EXTRABOLD } else { style::BOLD }).color(color).wrapping(text::Wrapping::None)].spacing(2);
            if !detail.is_empty() {
                label = label.push(text(detail).size(12).color(GRIS));
            }
            let check: Element<'_, Message> = if on { icon(icons::check(), 20.0, style::ROUX_CLAIR).into() } else { space().width(20).into() };
            button(row![icon(handle, 22.0, color), container(label).width(Length::Fill).clip(true), check].spacing(16).align_y(Alignment::Center))
                .on_press_maybe(on_press)
                .padding([10, 14])
                .width(Length::Fill)
                .style(style::item(false, 14.0))
                .into()
        };
        let section = |label: &'static str| container(text(label).size(13).font(style::BOLD).color(GRIS)).padding([6, 14]);

        // While the music plays on another device, picking an output of this computer brings it here
        let elsewhere = self.remote.elsewhere().is_some();
        let back = |output: Option<String>| Message::Remote(crate::remote::Event::PlayHere(output));
        let mut list = column![section(t.devices_here)].spacing(2);
        if self.outputs.is_empty() {
            list = list.push(line(icons::speaker(), t.devices_default.to_string(), String::new(), casting.is_none() && !elsewhere, elsewhere.then(|| back(None))));
        }
        for output in &self.outputs {
            let handle = if output.bluetooth { icons::bluetooth() } else if output.headphones { icons::headphones() } else { icons::speaker() };
            let mine = casting.is_none() && current.as_deref() == Some(output.id.as_str());
            let on = mine && !elsewhere;
            let pick = if elsewhere { back((!mine).then(|| output.id.clone())) } else { Message::PickOutput(output.id.clone()) };
            let detail = if output.bluetooth { "Bluetooth".to_string() } else { String::new() };
            list = list.push(line(handle, output.name.clone(), detail, on, Some(pick)));
        }
        list = list.push(container(text(t.devices_bluetooth_hint).size(12).color(GRIS)).padding([4, 14]));

        let others = self.remote_rows();
        if !others.is_empty() {
            list = list.push(section(t.nearby_title));
        }
        for other in others {
            list = list.push(other);
        }
        list = list.push(section(t.devices_wifi));
        let mut devices = self.cast_devices.clone();
        if let Some((device, _)) = &casting
            && !devices.iter().any(|d| d.id == device.id)
        {
            devices.insert(0, (*device).clone());
        }
        // (a device of yours with MikeTune open is already above: not a second time through Cast)
        devices.retain(|d| casting.as_ref().is_some_and(|(on, _)| on.id == d.id) || !self.remote.devices().iter().any(|own| own.name == d.name));
        for device in &devices {
            let here = casting.as_ref().filter(|(d, _)| d.id == device.id);
            let detail = match here.map(|(_, phase)| phase.clone()) {
                Some(cast::Phase::Connecting) => t.cast_connecting.to_string(),
                Some(cast::Phase::Connected) => t.cast_playing.to_string(),
                _ if device.audio_only => t.cast_sound_only.to_string(),
                _ => device.model.clone(),
            };
            let on_press = if here.is_some() { None } else { Some(Message::CastTo(device.clone())) };
            list = list.push(line(icons::cast(), device.name.clone(), detail, here.is_some(), on_press));
        }
        if devices.is_empty() {
            list = list.push(container(text(t.cast_searching).size(13).color(GRIS)).padding([8, 14]));
        }
        let mut page = column![
            row![icon(icons::devices(), 22.0, style::ROUX_CLAIR), text(t.devices_title).size(20).font(style::BOLD).color(TEXTE)].spacing(10).align_y(Alignment::Center),
            scrollable(list).style(style::scrollbar).height(Length::Shrink)
        ]
        .spacing(14);
        if casting.is_some() {
            let stop = button(text(t.cast_stop).size(14).font(style::EXTRABOLD)).on_press(Message::StopCast).padding([10, 22]).style(style::pill);
            page = page.push(row![self.volume_bar(Length::Fill), stop].spacing(16).align_y(Alignment::Center));
        }
        page.into()
    }
}

fn menu_row(handle: iced::widget::svg::Handle, label: &str, on_press: Message) -> Element<'_, Message> {
    button(row![icon(handle, 22.0, TEXTE), text(label).size(15).font(style::BOLD).color(TEXTE)].spacing(16).align_y(Alignment::Center))
        .on_press(on_press)
        .padding([12, 14])
        .width(Length::Fill)
        .style(style::item(false, 14.0))
        .into()
}

fn heading(label: &str) -> Element<'_, Message> {
    text(label).size(20).font(style::BOLD).color(TEXTE).center().into()
}

fn title(label: &str) -> Element<'_, Message> {
    row![icon(icons::playlist_add(), 22.0, style::ROUX_CLAIR), text(label).size(20).font(style::BOLD).color(TEXTE)].spacing(10).align_y(Alignment::Center).into()
}
