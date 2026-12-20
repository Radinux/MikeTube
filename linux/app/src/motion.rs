//! The movements: the open player slides up from the player bar and back down (as on Android), pages and the
//! player's panels rise into place, the centered windows grow in over a veil that darkens. iced redraws on every
//! frame of the screen only while one of them moves (`window::frames`).

use std::time::{Duration, Instant};

use iced::animation::{Animation, Easing};
use iced::widget::float;
use iced::{Element, Vector};

use crate::Message;

/// A movement from 0 to 1 that starts at `now`.
pub fn fresh(ms: u64, now: Instant) -> Animation<bool> {
    Animation::new(false).duration(Duration::from_millis(ms)).easing(Easing::EaseOutCubic).go(true, now)
}

/// Where `motion` is, from 0 to 1.
pub fn at(motion: &Animation<bool>, now: Instant) -> f32 {
    motion.interpolate(0.0f32, 1.0, now)
}

/// `content` coming up into place: `by` px lower at 0.
pub fn rise<'a>(content: impl Into<Element<'a, Message>>, t: f32, by: f32) -> Element<'a, Message> {
    if t >= 1.0 {
        return content.into();
    }
    float(content).translate(move |_, _| Vector::new(0.0, (1.0 - t) * by)).into()
}

/// `content` sliding up from the bottom of its place (the open player): out of sight at 0.
pub fn slide_up<'a>(content: impl Into<Element<'a, Message>>, t: f32) -> Element<'a, Message> {
    float(content).translate(move |bounds, _| Vector::new(0.0, (1.0 - t) * bounds.height)).into()
}

/// `content` growing in (the centered windows): a little smaller and lower at 0.
pub fn grow<'a>(content: impl Into<Element<'a, Message>>, t: f32) -> Element<'a, Message> {
    if t >= 1.0 {
        return content.into();
    }
    float(content).scale(0.94 + 0.06 * t).translate(move |_, _| Vector::new(0.0, (1.0 - t) * 16.0)).into()
}

/// The app's movements under way.
pub struct Motions {
    /// The time of the frame being drawn.
    pub now: Instant,
    /// The open player (`true`: up).
    pub player: Animation<bool>,
    pub page: Animation<bool>,
    /// The player's right panel (lyrics, queue, effects, about).
    pub panel: Animation<bool>,
    /// The centered window (`true`: shown); `closing`: it went away (its veil fades out).
    pub sheet: Animation<bool>,
    pub closing: bool,
    /// The lyrics gliding from one line to the next (relative offsets in the panel).
    pub lyrics: Animation<bool>,
    pub lyrics_from: f32,
    pub lyrics_to: f32,
    /// The last step of the glide is done.
    pub lyrics_done: bool,
}

impl Motions {
    pub fn new() -> Self {
        let now = Instant::now();
        let done = || Animation::new(true);
        Motions {
            now,
            player: Animation::new(false).duration(Duration::from_millis(320)).easing(Easing::EaseOutCubic),
            page: done(),
            panel: done(),
            sheet: Animation::new(false).duration(Duration::from_millis(200)).easing(Easing::EaseOutCubic),
            closing: false,
            lyrics: done(),
            lyrics_from: 0.0,
            lyrics_to: 0.0,
            lyrics_done: true,
        }
    }

    /// Whether anything moves at the time of the last frame (iced then sends every frame).
    pub fn moving(&self) -> bool {
        !self.lyrics_done || [&self.player, &self.page, &self.panel, &self.sheet].iter().any(|m| m.is_animating(self.now))
    }

    /// Where the lyrics are now (relative offset).
    pub fn lyrics_at(&self, at: Instant) -> f32 {
        let t = self.lyrics.interpolate(0.0f32, 1.0, at);
        self.lyrics_from + (self.lyrics_to - self.lyrics_from) * t
    }

    /// The lyrics glide to `y` from where they are.
    pub fn glide_lyrics(&mut self, y: f32, now: Instant) {
        self.lyrics_from = self.lyrics_at(now);
        self.lyrics_to = y;
        self.lyrics = Animation::new(false).duration(Duration::from_millis(450)).easing(Easing::EaseInOutCubic).go(true, now);
        self.lyrics_done = false;
    }
}
