//! The calico palette, the rounded font and the Material Design 3 look: plain surfaces that get lighter as they come
//! forward (no outline, no shadow, no transparency), state layers under the pointer, chips and filled buttons.

use iced::font::{Family, Weight};
use iced::widget::{button, container, scrollable, slider, text_input};
use iced::{Background, Border, Color, Element, Font, Length, Theme};

use crate::Message;

pub const NUIT: Color = rgb(0x14, 0x12, 0x10);
pub const TEXTE: Color = rgb(0xF5, 0xF0, 0xEB);
pub const GRIS: Color = rgb(0xB5, 0xAB, 0xA2);
/// The light text under a title (artist, clocks).
pub const BRUME: Color = rgb(0xE3, 0xDA, 0xD2);
pub const ROUX: Color = rgb(0xE0, 0x7A, 0x2E);
pub const ROUX_CLAIR: Color = rgb(0xF5, 0xA5, 0x64);
pub const ROUX_NUIT: Color = rgb(0x3A, 0x24, 0x18);
pub const ROSE: Color = rgb(0xF4, 0xA7, 0xB0);
pub const CREME: Color = rgb(0xFC, 0xFA, 0xF7);
pub const ENCRE: Color = rgb(0x1C, 0x19, 0x17);

/// Material's dark surfaces, in the calico's warm tones: a page's panel, a card or a field on it, what's above.
pub const SURFACE_LOW: Color = rgb(0x21, 0x1A, 0x16);
pub const SURFACE: Color = rgb(0x2D, 0x24, 0x1E);
pub const SURFACE_HIGH: Color = rgb(0x3A, 0x2F, 0x28);
pub const OUTLINE: Color = rgb(0x5A, 0x4E, 0x45);
/// What's chosen (the open page, a chip, the playing song), and the text on it.
pub const CHOSEN: Color = rgb(0x5B, 0x3A, 0x20);
pub const ON_CHOSEN: Color = rgb(0xFF, 0xDC, 0xC0);
/// The text on the theme's orange.
pub const ON_ROUX: Color = rgb(0x45, 0x22, 0x05);

/// M PLUS Rounded 1c, the app's font (each weight is its own family in these files).
pub const REGULAR: Font = Font::with_name("Rounded Mplus 1c");
pub const BOLD: Font = Font { family: Family::Name("Rounded Mplus 1c Bold"), weight: Weight::Bold, ..Font::DEFAULT };
pub const EXTRABOLD: Font = Font { family: Family::Name("Rounded Mplus 1c ExtraBold"), weight: Weight::ExtraBold, ..Font::DEFAULT };
pub const FONTS: [&[u8]; 3] = [
    include_bytes!("../assets/fonts/mplus_rounded_regular.ttf"),
    include_bytes!("../assets/fonts/mplus_rounded_bold.ttf"),
    include_bytes!("../assets/fonts/mplus_rounded_extrabold.ttf"),
];

const fn rgb(r: u8, g: u8, b: u8) -> Color {
    Color::from_rgb8(r, g, b)
}

/// The corners to give an image so it's drawn with `wanted`: iced 0.14's image shader reads the four radii in
/// the opposite order of its quads (a 180° turn), so a cover rounded at the bottom came out rounded at the top.
pub fn image_corners(wanted: impl Into<iced::border::Radius>) -> iced::border::Radius {
    let w = wanted.into();
    iced::border::Radius { top_left: w.bottom_right, top_right: w.bottom_left, bottom_right: w.top_left, bottom_left: w.top_right }
}

/// The inset that keeps a rectangle (a scrolled list, its bar) inside a panel's round corners: iced doesn't clip
/// a container's content to its corners, so a list scrolled to the edge spilled over them.
pub fn inset(radius: f32) -> f32 {
    (radius * (1.0 - std::f32::consts::FRAC_1_SQRT_2)).ceil() + 1.0
}

pub const fn white(alpha: f32) -> Color {
    Color { r: 1.0, g: 1.0, b: 1.0, a: alpha }
}

pub fn alpha(color: Color, a: f32) -> Color {
    Color { a, ..color }
}

/// Between two colors (`t` = 0: `a`, 1: `b`).
pub fn mix(a: Color, b: Color, t: f32) -> Color {
    Color::from_rgba(a.r + (b.r - a.r) * t, a.g + (b.g - a.g) * t, a.b + (b.b - a.b) * t, a.a + (b.a - a.a) * t)
}

/// A plain filled shape (a panel, a card, a dot, a cover's place).
pub fn filled(color: Color, radius: f32) -> impl Fn(&Theme) -> container::Style {
    move |_| container::Style {
        background: Some(Background::Color(color)),
        border: Border { radius: radius.into(), ..Border::default() },
        ..container::Style::default()
    }
}

/// `color` with the pointer over it: Material's state layer.
fn lit(color: Color, status: button::Status) -> Color {
    let layer = match status {
        button::Status::Hovered => 0.08,
        button::Status::Pressed => 0.14,
        _ => return color,
    };
    if color.a == 0.0 { white(layer) } else { mix(color, alpha(Color::WHITE, color.a), layer) }
}

/// A page's panel: `content` kept inside its round corners.
pub fn panel<'a>(content: impl Into<Element<'a, Message>>) -> Element<'a, Message> {
    container(content).width(Length::Fill).height(Length::Fill).padding(inset(24.0)).style(filled(SURFACE_LOW, 24.0)).into()
}

/// A plain button on `fill` (transparent: only its state layer shows).
fn plain(fill: Color, text_color: Color, radius: f32) -> impl Fn(&Theme, button::Status) -> button::Style {
    move |_, status| button::Style {
        background: Some(Background::Color(lit(fill, status))),
        text_color,
        border: Border { radius: radius.into(), ..Border::default() },
        ..button::Style::default()
    }
}

/// A list row: nothing at rest, lit when it's the playing song.
pub fn row(playing: bool) -> impl Fn(&Theme, button::Status) -> button::Style {
    item(playing, 12.0)
}

/// A line of the sidebar, of a menu: lit when it's the open place.
pub fn item(selected: bool, radius: f32) -> impl Fn(&Theme, button::Status) -> button::Style {
    plain(if selected { CHOSEN } else { Color::TRANSPARENT }, if selected { ON_CHOSEN } else { TEXTE }, radius)
}

/// A bare round symbol (player bar, transport): nothing at rest, a faint disc under the pointer.
pub fn bare(theme: &Theme, status: button::Status) -> button::Style {
    plain(Color::TRANSPARENT, TEXTE, 100.0)(theme, status)
}

/// A filled round button.
pub fn disc(fill: Color) -> impl Fn(&Theme, button::Status) -> button::Style {
    plain(fill, TEXTE, 100.0)
}

/// A card of the Home's shelves: nothing at rest, a faint veil under the pointer.
pub fn card(theme: &Theme, status: button::Status) -> button::Style {
    plain(Color::TRANSPARENT, TEXTE, 16.0)(theme, status)
}

/// A quick access tile of the Home.
pub fn tile(theme: &Theme, status: button::Status) -> button::Style {
    plain(SURFACE, TEXTE, 12.0)(theme, status)
}

/// The main button of a page or a window ("Play all", "Create"): filled with the theme's orange.
pub fn pill(theme: &Theme, status: button::Status) -> button::Style {
    let off = matches!(status, button::Status::Disabled);
    plain(if off { white(0.1) } else { ROUX_CLAIR }, if off { white(0.4) } else { ON_ROUX }, 100.0)(theme, status)
}

/// The other buttons ("Download", "Cancel"): tonal, lit when what they turn on is on.
pub fn capsule(selected: bool) -> impl Fn(&Theme, button::Status) -> button::Style {
    plain(if selected { CHOSEN } else { white(0.1) }, if selected { ON_CHOSEN } else { TEXTE }, 100.0)
}

/// The tabs of the open player's right side: orange when chosen, bare otherwise.
pub fn tab(selected: bool) -> impl Fn(&Theme, button::Status) -> button::Style {
    plain(if selected { ROUX_CLAIR } else { Color::TRANSPARENT }, if selected { ON_ROUX } else { TEXTE }, 100.0)
}

/// A choice among a few (a filter, a setting): outlined, filled when chosen.
pub fn chip(selected: bool) -> impl Fn(&Theme, button::Status) -> button::Style {
    move |theme, status| {
        let mut style = plain(if selected { CHOSEN } else { Color::TRANSPARENT }, if selected { ON_CHOSEN } else { BRUME }, 8.0)(theme, status);
        (style.border.width, style.border.color) = (1.0, if selected { CHOSEN } else { OUTLINE });
        style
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

/// The progress and volume bars: `color` for the played part, faint rest, an upright cream handle.
pub fn bar(color: Color) -> impl Fn(&Theme, slider::Status) -> slider::Style {
    move |_, _| slider::Style {
        rail: slider::Rail {
            backgrounds: (Background::Color(color), Background::Color(white(0.2))),
            width: 6.0,
            border: Border { radius: 3.0.into(), ..Border::default() },
        },
        handle: slider::Handle {
            shape: slider::HandleShape::Rectangle { width: 4, border_radius: 2.0.into() },
            background: Background::Color(CREME),
            border_width: 0.0,
            border_color: Color::TRANSPARENT,
        },
    }
}

/// Thin scrollbars, brighter under the pointer. (The clear border makes them thinner than the place that takes the click.)
pub fn scrollbar(theme: &Theme, status: scrollable::Status) -> scrollable::Style {
    let mut style = scrollable::default(theme, status);
    let held = match status {
        scrollable::Status::Hovered { is_vertical_scrollbar_hovered, .. } => is_vertical_scrollbar_hovered,
        scrollable::Status::Dragged { .. } => true,
        _ => false,
    };
    let rail = scrollable::Rail {
        background: None,
        border: Border::default(),
        scroller: scrollable::Scroller {
            background: Background::Color(white(if held { 0.4 } else { 0.16 })),
            border: Border { width: 3.0, color: Color::TRANSPARENT, radius: 5.0.into() },
        },
    };
    style.vertical_rail = rail;
    style.horizontal_rail = rail;
    style
}

/// A text field on its own (the playlist name): outlined, its edge orange while typing.
pub fn field(_: &Theme, status: text_input::Status) -> text_input::Style {
    let focused = matches!(status, text_input::Status::Focused { .. });
    text_input::Style {
        background: Background::Color(Color::TRANSPARENT),
        border: Border { width: if focused { 2.0 } else { 1.0 }, radius: 8.0.into(), color: if focused { ROUX_CLAIR } else { OUTLINE } },
        icon: GRIS,
        placeholder: GRIS,
        value: TEXTE,
        selection: Color { a: 0.45, ..ROUX },
    }
}
