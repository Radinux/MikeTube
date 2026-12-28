//! The small pieces the screens share: tinted symbols, round buttons, covers, the cat of the empty places.

use iced::widget::{button, column, container, image, space, stack, svg, text};
use iced::{Alignment, Color, Element, Length};

use crate::crisp::{Crisp, crisp};
use crate::style::{self, GRIS, TEXTE};
use crate::{App, Message};

pub fn icon(handle: svg::Handle, size: f32, color: Color) -> Crisp {
    crisp(handle, size, size).color(color)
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
            crisp(crate::icons::mascot(), 72.0, 72.0),
            text(title).size(18).font(style::BOLD).color(TEXTE),
            text(line).size(14).color(GRIS).align_x(Alignment::Center),
        ]
        .spacing(10)
        .align_x(Alignment::Center)
        .max_width(360),
    )
    .center(Length::Fill)
    .into()
}

/// A problem, told for a while above the player bar.
pub fn toast(message: &str) -> Element<'_, Message> {
    let close = symbol(crate::icons::close(), 30.0, 16.0, GRIS, Some(Message::DismissError));
    let line = iced::widget::row![
        icon(crate::icons::info(), 20.0, style::ROUX_CLAIR),
        container(text(message).size(14).font(style::BOLD).color(TEXTE)).max_width(520),
        close
    ]
    .spacing(12)
    .align_y(Alignment::Center);
    let card = container(line).padding([10, 16]).style(|_| container::Style {
        background: Some(iced::Background::Color(style::SURFACE_HIGH)),
        border: iced::Border { radius: 12.0.into(), ..iced::Border::default() },
        shadow: iced::Shadow { color: style::alpha(Color::BLACK, 0.45), offset: iced::Vector::new(0.0, 8.0), blur_radius: 24.0 },
        ..container::Style::default()
    });
    container(card).center_x(Length::Fill).align_bottom(Length::Fill).padding(iced::Padding { bottom: 108.0, ..iced::Padding::ZERO }).into()
}

impl App {
    /// A rounded cover, or a music note while it loads.
    pub fn cover(&self, url: Option<&str>, size: f32, radius: f32) -> Element<'_, Message> {
        match url.and_then(|u| self.thumbnails.get(u)) {
            Some(handle) => image(handle.clone()).width(size).height(size).content_fit(iced::ContentFit::Cover).border_radius(radius).into(),
            None => container(icon(crate::icons::music(), size * 0.45, GRIS)).center(size).style(style::filled(style::white(0.1), radius)).into(),
        }
    }
}

/// Three little bars going up and down: "this plays" (Android's `PlayingBars`). Still while paused. They redraw
/// themselves each frame (only themselves: the app isn't asked anything).
pub fn playing_bars<'a>(moving: bool) -> Element<'a, Message> {
    Element::new(Bars { moving, color: style::ROUX_CLAIR })
}

struct Bars {
    moving: bool,
    color: Color,
}

struct BarsState {
    start: std::time::Instant,
    now: std::time::Instant,
}

const PAUSED_BARS: [f32; 3] = [0.45, 0.8, 0.6];
const BAR_PERIODS: [f32; 3] = [380.0, 520.0, 440.0];

impl<Theme, Renderer: iced::advanced::Renderer> iced::advanced::Widget<Message, Theme, Renderer> for Bars {
    fn size(&self) -> iced::Size<Length> {
        iced::Size::new(Length::Fixed(16.0), Length::Fixed(14.0))
    }

    fn tag(&self) -> iced::advanced::widget::tree::Tag {
        iced::advanced::widget::tree::Tag::of::<BarsState>()
    }

    fn state(&self) -> iced::advanced::widget::tree::State {
        let now = std::time::Instant::now();
        iced::advanced::widget::tree::State::new(BarsState { start: now, now })
    }

    fn layout(&mut self, _tree: &mut iced::advanced::widget::Tree, _renderer: &Renderer, limits: &iced::advanced::layout::Limits) -> iced::advanced::layout::Node {
        iced::advanced::layout::Node::new(limits.resolve(Length::Fixed(16.0), Length::Fixed(14.0), iced::Size::new(16.0, 14.0)))
    }

    fn update(
        &mut self,
        tree: &mut iced::advanced::widget::Tree,
        event: &iced::Event,
        _layout: iced::advanced::Layout<'_>,
        _cursor: iced::advanced::mouse::Cursor,
        _renderer: &Renderer,
        _clipboard: &mut dyn iced::advanced::Clipboard,
        shell: &mut iced::advanced::Shell<'_, Message>,
        _viewport: &iced::Rectangle,
    ) {
        if let iced::Event::Window(iced::window::Event::RedrawRequested(now)) = event
            && self.moving
        {
            tree.state.downcast_mut::<BarsState>().now = *now;
            shell.request_redraw();
        }
    }

    fn draw(
        &self,
        tree: &iced::advanced::widget::Tree,
        renderer: &mut Renderer,
        _theme: &Theme,
        _style: &iced::advanced::renderer::Style,
        layout: iced::advanced::Layout<'_>,
        _cursor: iced::advanced::mouse::Cursor,
        _viewport: &iced::Rectangle,
    ) {
        let state = tree.state.downcast_ref::<BarsState>();
        let time = state.now.saturating_duration_since(state.start).as_secs_f32() * 1000.0;
        let bounds = layout.bounds();
        let w = bounds.width / 5.0;
        for i in 0..3 {
            let level = if self.moving {
                let wave = ((time + i as f32 * 90.0) / BAR_PERIODS[i] * std::f32::consts::PI).sin();
                0.25 + 0.75 * wave * wave
            } else {
                PAUSED_BARS[i]
            };
            let h = bounds.height * level;
            renderer.fill_quad(
                iced::advanced::renderer::Quad {
                    bounds: iced::Rectangle { x: bounds.x + i as f32 * 2.0 * w, y: bounds.y + bounds.height - h, width: w, height: h },
                    border: iced::Border { radius: (w / 2.0).into(), ..iced::Border::default() },
                    ..iced::advanced::renderer::Quad::default()
                },
                self.color,
            );
        }
    }
}

/// A text on one line, as wide as its place: too long, it ends with "…" (iced only wraps or overflows).
pub fn one_line<'a>(content: &'a str, size: f32, font: iced::Font, color: Color) -> Element<'a, Message> {
    let line = move |s: String| text(s).size(size).font(font).color(color).wrapping(text::Wrapping::None);
    let height = (size * 1.3).ceil();
    let fitted = iced::widget::responsive(move |place| container(line(shortened(content, place.width, |s| width_of(s, size, font)))).clip(true).into());
    container(fitted).width(Length::Fill).height(height).into()
}

/// `content` cut with "…" to fit in `room`. Kept from one drawing to the next: measuring a text is slow, and the
/// Home shows hundreds of titles.
pub fn fitted(content: &str, room: f32, size: f32, font: iced::Font) -> String {
    thread_local!(static KNOWN: std::cell::RefCell<std::collections::HashMap<(String, u32), String>> = Default::default());
    // (a size has always the same font and room here)
    let key = (content.to_string(), size.to_bits());
    if let Some(known) = KNOWN.with_borrow(|k| k.get(&key).cloned()) {
        return known;
    }
    let cut = shortened(content, room, |s| width_of(s, size, font));
    KNOWN.with_borrow_mut(|k| {
        if k.len() > 5000 {
            k.clear();
        }
        k.insert(key, cut.clone());
    });
    cut
}

/// `content`, or its longest start that fits in `room` with "…".
fn shortened(content: &str, room: f32, width: impl Fn(&str) -> f32) -> String {
    if width(content) <= room {
        return content.to_string();
    }
    let cuts: Vec<usize> = content.char_indices().map(|(i, _)| i).collect();
    let cut = |n: usize| format!("{}…", content[..cuts[n]].trim_end());
    // (the first cut, "…" alone, is always taken)
    let lengths: Vec<usize> = (1..cuts.len()).collect();
    cut(lengths.partition_point(|n| width(&cut(*n)) <= room))
}

fn width_of(content: &str, size: f32, font: iced::Font) -> f32 {
    use iced::advanced::text::{Paragraph as _, Shaping, Text};
    iced::advanced::graphics::text::Paragraph::with_text(Text {
        content,
        bounds: iced::Size::INFINITE,
        size: size.into(),
        line_height: Default::default(),
        font,
        align_x: Default::default(),
        align_y: iced::alignment::Vertical::Top,
        shaping: Shaping::Advanced,
        wrapping: text::Wrapping::None,
    })
    .min_bounds()
    .width
}

#[cfg(test)]
mod tests {
    use super::shortened;

    #[test]
    fn a_long_title_is_cut() {
        let width = |s: &str| s.chars().count() as f32;
        assert_eq!(shortened("Short", 5.0, width), "Short");
        assert_eq!(shortened("Été sans fin", 6.0, width), "Été s…");
        assert_eq!(shortened("Été sans fin", 5.0, width), "Été…");
        assert_eq!(shortened("Long", 0.0, width), "…");
        assert_eq!(shortened("", 0.0, width), "");
    }
}
