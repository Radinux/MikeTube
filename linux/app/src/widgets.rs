//! The small pieces the screens share: tinted symbols, round buttons, covers, the cat of the empty places.

use iced::widget::{button, column, container, image, space, stack, svg, text};
use iced::{Alignment, Color, Element, Length};

use crate::style::{self, GRIS, TEXTE};
use crate::{App, Message};

pub fn icon<'a>(handle: svg::Handle, size: f32, color: Color) -> svg::Svg<'a> {
    svg(handle).width(size).height(size).style(move |_, _| svg::Style { color: Some(color) })
}

/// A bare round symbol (`size` its round, `glyph` its drawing); `None`: greyed, does nothing.
pub fn symbol<'a>(handle: svg::Handle, size: f32, glyph: f32, color: Color, on_press: Option<Message>) -> Element<'a, Message> {
    let color = if on_press.is_some() { color } else { style::white(0.35) };
    button(container(icon(handle, glyph, color)).center(Length::Fill))
        .width(size)
        .height(size)
        .padding(0)
        .on_press_maybe(on_press)
        .style(style::bare)
        .into()
}

/// A symbol that stays lit (shuffle, repeat): the theme's color, with a dot under it.
pub fn toggle<'a>(handle: svg::Handle, size: f32, glyph: f32, active: bool, on_press: Message) -> Element<'a, Message> {
    let color = if active { style::ROUX_CLAIR } else { style::white(0.88) };
    let mut layers = stack![symbol(handle, size, glyph, color, Some(on_press))];
    if active {
        let dot = container(space()).width(4).height(4).style(style::filled(style::ROUX_CLAIR, 2.0));
        layers = layers.push(container(dot).center_x(size).align_bottom(size).padding(2));
    }
    layers.into()
}

/// A filled round button with its symbol (the play button of the bar, the open player's arrow).
pub fn disc<'a>(handle: svg::Handle, size: f32, glyph: f32, fill: Color, color: Color, on_press: Option<Message>) -> Element<'a, Message> {
    button(container(icon(handle, glyph, color)).center(Length::Fill))
        .width(size)
        .height(size)
        .padding(0)
        .on_press_maybe(on_press)
        .style(style::disc(fill))
        .into()
}

/// The cat and two lines, where there's nothing to show yet.
pub fn empty_cat<'a>(title: &'a str, line: &'a str) -> Element<'a, Message> {
    container(
        column![
            svg(crate::icons::mascot()).width(72).height(72),
            text(title).size(18).font(style::EXTRABOLD).color(TEXTE),
            text(line).size(14).color(GRIS).align_x(Alignment::Center),
        ]
        .spacing(10)
        .align_x(Alignment::Center)
        .max_width(360),
    )
    .center(Length::Fill)
    .into()
}

impl App {
    /// A rounded cover, or a music note on glass while it loads.
    pub fn cover(&self, url: Option<&str>, size: f32, radius: f32) -> Element<'_, Message> {
        match url.and_then(|u| self.thumbnails.get(u)) {
            Some(handle) => image(handle.clone()).width(size).height(size).content_fit(iced::ContentFit::Cover).border_radius(radius).into(),
            None => container(icon(crate::icons::music(), size * 0.45, GRIS)).center(size).style(style::filled(style::white(0.1), radius)).into(),
        }
    }
}
