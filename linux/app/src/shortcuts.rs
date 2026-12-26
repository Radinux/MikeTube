//! The keyboard: what each key does (not while typing: the fields keep their keys), and the list in the settings.

use iced::Task;
use iced::keyboard::key::Named;
use iced::keyboard::{Event, Key};

use crate::{App, Message, Panel, Place, SEARCH, i18n};

impl App {
    pub fn key(&mut self, event: Event) -> Task<Message> {
        let Event::KeyPressed { key, modifiers, repeat, .. } = event else { return Task::none() };
        let message = match key.as_ref() {
            Key::Named(Named::Escape) if self.sheet.is_some() => Message::CloseSheet,
            Key::Named(Named::Escape) => Message::ClosePlayer,
            // A window is open: the keys are its own
            _ if self.sheet.is_some() => return Task::none(),
            Key::Character("f") if modifiers.command() => {
                // The field is on the Home and the Search page: elsewhere, the Search page opens
                self.player_open = false;
                if !matches!(self.place, Place::Home | Place::Search) {
                    self.place = Place::Search;
                }
                return iced::widget::operation::focus(SEARCH);
            }
            Key::Named(Named::ArrowLeft) if modifiers.alt() => Message::Back,
            Key::Named(Named::ArrowRight) if modifiers.command() => Message::Next,
            Key::Named(Named::ArrowLeft) if modifiers.command() => Message::Previous,
            _ if modifiers.command() || modifiers.alt() || modifiers.logo() => return Task::none(),
            Key::Named(Named::ArrowRight) => Message::SeekBy(5.0),
            Key::Named(Named::ArrowLeft) => Message::SeekBy(-5.0),
            Key::Named(Named::ArrowUp) => Message::VolumeBy(0.05),
            Key::Named(Named::ArrowDown) => Message::VolumeBy(-0.05),
            // (a key held down counts once)
            _ if repeat => return Task::none(),
            Key::Named(Named::Space) | Key::Character(" ") => Message::Toggle,
            Key::Character("m") => Message::Mute,
            Key::Character("s") => Message::Shuffle,
            Key::Character("r") => Message::Repeat,
            Key::Character("f") => Message::Favorite,
            Key::Character("l") if self.index.is_some() => self.panel_key(Panel::Lyrics),
            Key::Character("q") if self.index.is_some() => self.panel_key(Panel::Queue),
            _ => return Task::none(),
        };
        self.react(message)
    }

    /// The key of a panel opens the player on it, or closes it.
    fn panel_key(&self, panel: Panel) -> Message {
        if self.player_open && self.panel == panel { Message::ClosePlayer } else { Message::OpenPlayer(Some(panel)) }
    }
}

/// The keys and what they do, for the settings.
pub fn list() -> [(&'static str, &'static str); 11] {
    let t = i18n::texts();
    [
        (t.key_space, t.sc_play),
        ("← →", t.sc_seek),
        ("Ctrl ← →", t.sc_skip),
        ("↑ ↓", t.sc_volume),
        ("M", t.sc_mute),
        ("S · R", t.sc_modes),
        ("F", t.sc_favorite),
        ("L · Q", t.sc_panels),
        ("Ctrl F", t.sc_search),
        ("Alt ←", t.back),
        ("Esc", t.sc_close),
    ]
}
