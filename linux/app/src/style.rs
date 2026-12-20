//! The calico palette, the rounded font and the frosted glass look (translucent panels over the blurred backdrop),
//! with the Android app's values.

use iced::font::{Family, Weight};
use iced::widget::{button, container, scrollable, slider, text_input};
use iced::{Background, Border, Color, Font, Shadow, Theme, Vector};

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

/// A frosted glass panel: a light veil, a thin bright edge, a soft shadow below.
pub fn glass(radius: f32) -> impl Fn(&Theme) -> container::Style {
    tinted(radius, white(0.075))
}

/// A glass panel with a tint (the sidebar's dark one, the player bar's cover color).
pub fn tinted(radius: f32, tint: Color) -> impl Fn(&Theme) -> container::Style {
    move |_| container::Style {
        background: Some(Background::Color(tint)),
        border: Border { color: white(0.14), width: 1.0, radius: radius.into() },
        shadow: Shadow { color: Color { a: 0.35, ..Color::BLACK }, offset: Vector::new(0.0, 10.0), blur_radius: 30.0 },
        text_color: Some(TEXTE),
        snap: true,
    }
}

/// A plain filled shape (a dot, a divider, a cover's place).
pub fn filled(color: Color, radius: f32) -> impl Fn(&Theme) -> container::Style {
    move |_| container::Style {
        background: Some(Background::Color(color)),
        border: Border { radius: radius.into(), ..Border::default() },
        ..container::Style::default()
    }
}

/// The darkening veil over the blurred backdrop (keeps text readable on bright covers).
pub fn veil(_: &Theme) -> container::Style {
    container::Style { background: Some(Background::Color(Color { a: 0.55, ..NUIT })), ..container::Style::default() }
}

fn hovered(status: button::Status) -> bool {
    matches!(status, button::Status::Hovered | button::Status::Pressed)
}

/// A list row: invisible at rest, a light veil under the pointer, orange tint when it's the playing song.
pub fn row(playing: bool) -> impl Fn(&Theme, button::Status) -> button::Style {
    item(playing, 14.0)
}

/// A line of the sidebar (and the song in the player bar): lit when it's the open place.
pub fn item(selected: bool, radius: f32) -> impl Fn(&Theme, button::Status) -> button::Style {
    move |_, status| {
        let background = match (selected, hovered(status)) {
            (true, _) => alpha(ROUX, 0.22),
            (false, true) => white(0.08),
            (false, false) => Color::TRANSPARENT,
        };
        button::Style {
            background: Some(Background::Color(background)),
            text_color: TEXTE,
            border: Border { radius: radius.into(), ..Border::default() },
            ..button::Style::default()
        }
    }
}

/// A bare round symbol (player bar, transport): nothing at rest, a faint disc under the pointer.
pub fn bare(_: &Theme, status: button::Status) -> button::Style {
    button::Style {
        background: hovered(status).then_some(Background::Color(white(0.1))),
        border: Border { radius: 100.0.into(), ..Border::default() },
        ..button::Style::default()
    }
}

/// A filled round button: `fill` at rest, a bit lighter under the pointer.
pub fn disc(fill: Color) -> impl Fn(&Theme, button::Status) -> button::Style {
    move |_, status| button::Style {
        background: Some(Background::Color(if hovered(status) { mix(fill, Color::WHITE, 0.12) } else { fill })),
        border: Border { radius: 100.0.into(), width: 1.0, color: white(0.1) },
        shadow: Shadow { color: alpha(Color::BLACK, 0.3), offset: Vector::new(0.0, 4.0), blur_radius: 12.0 },
        ..button::Style::default()
    }
}

/// A card of the Home's shelves: nothing at rest, a faint veil under the pointer.
pub fn card(_: &Theme, status: button::Status) -> button::Style {
    button::Style {
        background: hovered(status).then_some(Background::Color(white(0.06))),
        text_color: TEXTE,
        border: Border { radius: 16.0.into(), ..Border::default() },
        ..button::Style::default()
    }
}

/// A quick access tile of the Home (Android's `Coussin` surface, see-through over the glass).
pub fn tile(_: &Theme, status: button::Status) -> button::Style {
    let coussin = Color::from_rgba8(0x1F, 0x1B, 0x18, 0.72);
    button::Style {
        background: Some(Background::Color(if hovered(status) { mix(coussin, Color::WHITE, 0.08) } else { coussin })),
        text_color: TEXTE,
        border: Border { radius: 10.0.into(), ..Border::default() },
        ..button::Style::default()
    }
}

/// The light filled button ("Play all", "Create").
pub fn pill(_: &Theme, status: button::Status) -> button::Style {
    button::Style {
        background: Some(Background::Color(if hovered(status) { mix(CREME, ROUX_CLAIR, 0.25) } else { CREME })),
        text_color: ENCRE,
        border: Border { radius: 100.0.into(), ..Border::default() },
        ..button::Style::default()
    }
}

/// The tabs of the open player's right side: filled orange when chosen, tonal otherwise.
pub fn capsule(selected: bool) -> impl Fn(&Theme, button::Status) -> button::Style {
    move |_, status| {
        let background = match (selected, hovered(status)) {
            (true, _) => ROUX,
            (false, true) => white(0.16),
            (false, false) => white(0.1),
        };
        button::Style {
            background: Some(Background::Color(background)),
            text_color: if selected { ENCRE } else { TEXTE },
            border: Border { radius: 100.0.into(), ..Border::default() },
            ..button::Style::default()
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

/// The progress and volume bars: `color` for the played part, faint rest, a small cream knob.
pub fn bar(color: Color) -> impl Fn(&Theme, slider::Status) -> slider::Style {
    move |_, status| {
        let active = matches!(status, slider::Status::Hovered | slider::Status::Dragged);
        slider::Style {
            rail: slider::Rail {
                backgrounds: (Background::Color(color), Background::Color(white(0.18))),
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

/// A text field on its own (the playlist name): a tonal capsule, its edge orange while typing.
pub fn field(_: &Theme, status: text_input::Status) -> text_input::Style {
    let focused = matches!(status, text_input::Status::Focused { .. });
    text_input::Style {
        background: Background::Color(white(0.08)),
        border: Border { width: 1.5, radius: 16.0.into(), color: if focused { ROUX_CLAIR } else { white(0.12) } },
        icon: GRIS,
        placeholder: GRIS,
        value: TEXTE,
        selection: Color { a: 0.45, ..ROUX },
    }
}
