//! The calico palette and the frosted glass look (translucent panels over the blurred backdrop).

use iced::widget::{button, container, scrollable, slider, text_input};
use iced::{Background, Border, Color, Shadow, Theme, Vector};

pub const NUIT: Color = rgb(0x14, 0x12, 0x10);
pub const TEXTE: Color = rgb(0xF5, 0xF0, 0xEB);
pub const GRIS: Color = rgb(0xB5, 0xAB, 0xA2);
pub const ROUX: Color = rgb(0xF0, 0x95, 0x4A);
pub const CREME: Color = rgb(0xFC, 0xFA, 0xF7);
pub const ENCRE: Color = rgb(0x1C, 0x19, 0x17);

const fn rgb(r: u8, g: u8, b: u8) -> Color {
    Color::from_rgb8(r, g, b)
}

const fn white(alpha: f32) -> Color {
    Color { r: 1.0, g: 1.0, b: 1.0, a: alpha }
}

/// A frosted glass panel: a light veil, a thin bright edge, a soft shadow below.
pub fn glass(radius: f32) -> impl Fn(&Theme) -> container::Style {
    move |_| container::Style {
        background: Some(Background::Color(white(0.075))),
        border: Border { color: white(0.14), width: 1.0, radius: radius.into() },
        shadow: Shadow { color: Color { a: 0.35, ..Color::BLACK }, offset: Vector::new(0.0, 10.0), blur_radius: 30.0 },
        text_color: Some(TEXTE),
        snap: true,
    }
}

/// The darkening veil over the blurred backdrop (keeps text readable on bright covers).
pub fn veil(_: &Theme) -> container::Style {
    container::Style { background: Some(Background::Color(Color { a: 0.55, ..NUIT })), ..container::Style::default() }
}

/// A list row: invisible at rest, a light veil under the pointer, orange tint when it's the playing song.
pub fn row(playing: bool) -> impl Fn(&Theme, button::Status) -> button::Style {
    move |_, status| {
        let hovered = matches!(status, button::Status::Hovered | button::Status::Pressed);
        let background = match (playing, hovered) {
            (true, _) => Color { a: 0.22, ..ROUX },
            (false, true) => white(0.08),
            (false, false) => Color::TRANSPARENT,
        };
        button::Style {
            background: Some(Background::Color(background)),
            text_color: TEXTE,
            border: Border { radius: 14.0.into(), ..Border::default() },
            shadow: Shadow::default(),
            snap: true,
        }
    }
}

/// A round icon button: glass, cream under the pointer. `primary` = the big play button (cream at rest).
pub fn round(primary: bool) -> impl Fn(&Theme, button::Status) -> button::Style {
    move |_, status| {
        let hovered = matches!(status, button::Status::Hovered | button::Status::Pressed);
        let background = match (primary, hovered) {
            (true, false) => CREME,
            (true, true) => white(0.85),
            (false, true) => white(0.16),
            (false, false) => Color::TRANSPARENT,
        };
        button::Style {
            background: Some(Background::Color(background)),
            text_color: if primary { ENCRE } else { TEXTE },
            border: Border { radius: 100.0.into(), ..Border::default() },
            shadow: Shadow::default(),
            snap: true,
        }
    }
}

pub fn search(_: &Theme, status: text_input::Status) -> text_input::Style {
    let focused = matches!(status, text_input::Status::Focused { .. });
    text_input::Style {
        background: Background::Color(Color::TRANSPARENT),
        border: Border { width: 0.0, radius: 0.0.into(), color: Color::TRANSPARENT },
        icon: GRIS,
        placeholder: Color { a: if focused { 0.6 } else { 0.8 }, ..GRIS },
        value: TEXTE,
        selection: Color { a: 0.45, ..ROUX },
    }
}

/// The progress and volume bars: orange played part, faint rest, a small cream knob.
pub fn bar(_: &Theme, status: slider::Status) -> slider::Style {
    let active = matches!(status, slider::Status::Hovered | slider::Status::Dragged);
    slider::Style {
        rail: slider::Rail {
            backgrounds: (Background::Color(ROUX), Background::Color(white(0.18))),
            width: if active { 6.0 } else { 4.0 },
            border: Border { radius: 3.0.into(), ..Border::default() },
        },
        handle: slider::Handle {
            shape: slider::HandleShape::Circle { radius: if active { 7.0 } else { 5.0 } },
            background: Background::Color(CREME),
            border_width: 0.0,
            border_color: Color::TRANSPARENT,
        },
    }
}

/// Thin, discreet scrollbars that show up on the glass.
pub fn scrollbar(theme: &Theme, status: scrollable::Status) -> scrollable::Style {
    let mut style = scrollable::default(theme, status);
    let rail = scrollable::Rail {
        background: None,
        border: Border::default(),
        scroller: scrollable::Scroller {
            background: Background::Color(white(0.22)),
            border: Border { radius: 4.0.into(), ..Border::default() },
        },
    };
    style.vertical_rail = rail;
    style.horizontal_rail = rail;
    style
}
