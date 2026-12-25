//! SVG symbols drawn on whole pixels. iced draws an SVG in a picture of whole pixels, then puts it in a place that
//! may fall between them (17 × 1.25 = 21.25), and picks the nearest pixels: rows and columns are dropped or doubled, and
//! the strokes get steps. Here the place is moved to whole pixels first, whatever the screen's scale.

use std::sync::atomic::{AtomicU32, Ordering};

use iced::advanced::widget::{Tree, tree};
use iced::advanced::{Clipboard, Layout, Shell, Widget, layout, mouse, renderer, svg};
use iced::{Color, Element, Event, Length, Rectangle, Size, Theme};

/// The window's scale, as `f32` bits (0: not known yet, 1).
static SCALE: AtomicU32 = AtomicU32::new(0);

pub fn set_scale(scale: f32) {
    SCALE.store(scale.to_bits(), Ordering::Relaxed);
}

fn scale() -> f32 {
    let scale = f32::from_bits(SCALE.load(Ordering::Relaxed));
    if scale > 0.0 { scale } else { 1.0 }
}

pub struct Crisp {
    handle: svg::Handle,
    size: Size,
    /// Its color, and the one under the pointer (`None`: the drawing's own colors).
    color: Option<Color>,
    lit: Option<Color>,
}

pub fn crisp(handle: svg::Handle, width: f32, height: f32) -> Crisp {
    Crisp { handle, size: Size::new(width, height), color: None, lit: None }
}

impl Crisp {
    pub fn color(mut self, color: Color) -> Crisp {
        self.color = Some(color);
        self
    }

    pub fn lit(mut self, color: Color) -> Crisp {
        self.lit = Some(color);
        self
    }
}

/// `place` on whole pixels: the nearest corner, the nearest size. A hair inside them, so that no rounding of iced's
/// (up for the picture, to the nearest for its place) lands on another pixel.
fn on_pixels(place: Rectangle, scale: f32) -> Rectangle {
    const HAIR: f32 = 0.02;
    let along = |at: f32, length: f32| {
        let pixels = (length * scale).round().max(1.0);
        // (the middle stays the middle, half a pixel aside at most)
        let corner = ((at + length / 2.0) * scale - pixels / 2.0 + 0.001).round();
        ((corner + HAIR / 2.0) / scale, (pixels - HAIR) / scale)
    };
    let ((x, width), (y, height)) = (along(place.x, place.width), along(place.y, place.height));
    Rectangle { x, y, width, height }
}

impl<Message> Widget<Message, Theme, iced::Renderer> for Crisp {
    fn tag(&self) -> tree::Tag {
        tree::Tag::of::<bool>()
    }

    fn state(&self) -> tree::State {
        tree::State::new(false)
    }

    fn size(&self) -> Size<Length> {
        Size::new(self.size.width.into(), self.size.height.into())
    }

    fn layout(&mut self, _tree: &mut Tree, _renderer: &iced::Renderer, limits: &layout::Limits) -> layout::Node {
        layout::atomic(limits, self.size.width, self.size.height)
    }

    fn update(&mut self, tree: &mut Tree, _event: &Event, layout: Layout<'_>, cursor: mouse::Cursor, _renderer: &iced::Renderer, _clipboard: &mut dyn Clipboard, shell: &mut Shell<'_, Message>, _viewport: &Rectangle) {
        let (over, was) = (self.lit.is_some() && cursor.is_over(layout.bounds()), tree.state.downcast_mut::<bool>());
        if over != *was {
            *was = over;
            shell.request_redraw();
        }
    }

    fn draw(&self, _tree: &Tree, renderer: &mut iced::Renderer, _theme: &Theme, _style: &renderer::Style, layout: Layout<'_>, cursor: mouse::Cursor, _viewport: &Rectangle) {
        use iced::advanced::svg::Renderer as _;
        let bounds = layout.bounds();
        let color = self.lit.filter(|_| cursor.is_over(bounds)).or(self.color);
        let place = on_pixels(bounds, scale());
        renderer.draw_svg(svg::Svg { color, ..svg::Svg::new(self.handle.clone()) }, place, place.expand(1.0));
    }
}

impl<'a, Message: 'a> From<Crisp> for Element<'a, Message> {
    fn from(crisp: Crisp) -> Self {
        Element::new(crisp)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The size of iced's picture (`ceil`) is the one of its place on the screen (its two corners rounded).
    #[test]
    fn the_picture_fits_its_place() {
        for scale in [1.0_f32, 1.25, 1.5, 1.6666666, 1.75, 2.0] {
            for size in [16.0, 17.0, 18.0, 20.0, 21.0, 22.0, 26.0] {
                for step in 0..400 {
                    let at = 1500.0 + step as f32 * 0.05;
                    let place = on_pixels(Rectangle { x: at, y: at, width: size, height: size }, scale);
                    let picture = (place.width * scale).ceil();
                    let shown = ((place.x + place.width) * scale).round() - (place.x * scale).round();
                    assert_eq!(picture, shown, "{size} at {at}, scale {scale}");
                    assert!((picture - size * scale).abs() <= 0.51 && (place.x - at).abs() * scale <= 1.02);
                }
            }
        }
    }
}
