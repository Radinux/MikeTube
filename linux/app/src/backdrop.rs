//! The playing song's cover, made once per song on the CPU: the picture itself and its color (Android's
//! `rememberCoverColor`), which tints the player bar.

use iced::Color;
use iced::widget::image::Handle;

pub struct Art {
    pub cover: Handle,
    pub color: Color,
    /// Its light, in the open player.
    pub grid: std::sync::Arc<crate::lights::Grid>,
}

pub fn art(bytes: &[u8]) -> Option<Art> {
    let picture = image::load_from_memory(bytes).ok()?;
    let color = dominant(&picture.resize_to_fill(48, 48, image::imageops::FilterType::Triangle).to_rgb8());
    Some(Art { cover: Handle::from_bytes(bytes.to_vec()), color, grid: std::sync::Arc::new(crate::lights::grid(&picture)) })
}

/// The hue that dominates among the clear colors (black, white and greys count little), then darkened:
/// saturation raised a bit, brightness capped. Same rules as the Android app.
fn dominant(picture: &image::RgbImage) -> Color {
    let mut buckets = [[0f32; 4]; 12]; // weight, r, g, b by slice of hue
    let (mut gray_weight, mut gray) = (0f32, [0f32; 3]);
    for (x, y, p) in picture.enumerate_pixels() {
        if x % 2 == 1 || y % 2 == 1 {
            continue;
        }
        let [r, g, b] = p.0.map(|c| c as f32);
        let (h, s, v) = hsv(r / 255.0, g / 255.0, b / 255.0);
        if v < 0.12 {
            continue; // almost black
        }
        if s < 0.18 {
            // grey, white: only as a last resort
            gray_weight += v;
            gray = [gray[0] + r * v, gray[1] + g * v, gray[2] + b * v];
            continue;
        }
        let weight = s * v;
        let bucket = &mut buckets[((h / 30.0) as usize).min(11)];
        *bucket = [bucket[0] + weight, bucket[1] + r * weight, bucket[2] + g * weight, bucket[3] + b * weight];
    }
    let best = buckets.iter().max_by(|a, b| a[0].total_cmp(&b[0])).filter(|b| b[0] > 0.5);
    let (r, g, b) = match best {
        Some(b) => (b[1] / b[0], b[2] / b[0], b[3] / b[0]),
        None if gray_weight > 0.0 => (gray[0] / gray_weight, gray[1] / gray_weight, gray[2] / gray_weight),
        None => return crate::style::ROUX_NUIT,
    };
    let (h, s, v) = hsv(r / 255.0, g / 255.0, b / 255.0);
    let (r, g, b) = rgb(h, (s * 1.1).clamp(0.0, 0.85), v.clamp(0.28, 0.52));
    Color::from_rgb(r, g, b)
}

/// The playing lyrics line's color: the cover's hue, lightened until it reads on the player, which has that hue too
/// (so a blue gets much lighter than a yellow). A grey cover gives almost white, not a made-up color. Same rule as the
/// Android app's `readable`.
pub fn readable(cover: Color) -> Color {
    let (h, s, _) = hsv(cover.r, cover.g, cover.b);
    let (r, g, b) = rgb(h, (s * 2.0).min(0.8), 1.0);
    let pure = Color::from_rgb(r, g, b);
    let mut light = 0.0;
    while light < 1.0 && luminance(crate::style::mix(pure, Color::WHITE, light)) < 0.5 {
        light += 0.04;
    }
    crate::style::mix(pure, Color::WHITE, light.min(1.0))
}

/// How bright the eye sees it (0 to 1).
fn luminance(color: Color) -> f32 {
    let [r, g, b, _] = color.into_linear();
    0.2126 * r + 0.7152 * g + 0.0722 * b
}

fn hsv(r: f32, g: f32, b: f32) -> (f32, f32, f32) {
    let max = r.max(g).max(b);
    let delta = max - r.min(g).min(b);
    let h = if delta == 0.0 {
        0.0
    } else if max == r {
        60.0 * ((g - b) / delta).rem_euclid(6.0)
    } else if max == g {
        60.0 * ((b - r) / delta + 2.0)
    } else {
        60.0 * ((r - g) / delta + 4.0)
    };
    (h, if max == 0.0 { 0.0 } else { delta / max }, max)
}

fn rgb(h: f32, s: f32, v: f32) -> (f32, f32, f32) {
    let c = v * s;
    let x = c * (1.0 - ((h / 60.0) % 2.0 - 1.0).abs());
    let (r, g, b) = match (h / 60.0) as u32 {
        0 => (c, x, 0.0),
        1 => (x, c, 0.0),
        2 => (0.0, c, x),
        3 => (0.0, x, c),
        4 => (x, 0.0, c),
        _ => (c, 0.0, x),
    };
    (r + v - c, g + v - c, b + v - c)
}

#[cfg(test)]
mod tests {
    #[test]
    fn hsv_round_trip() {
        let (h, s, v) = super::hsv(0.8, 0.4, 0.2);
        let (r, g, b) = super::rgb(h, s, v);
        assert!((r - 0.8).abs() < 1e-4 && (g - 0.4).abs() < 1e-4 && (b - 0.2).abs() < 1e-4);
    }

    /// Whatever the cover, the playing line reads on the panel behind it and keeps the cover's hue.
    #[test]
    fn the_playing_line_reads() {
        for hue in (0..360).step_by(5) {
            for (s, v) in [(0.2, 0.28), (0.5, 0.4), (0.85, 0.52)] {
                let (r, g, b) = super::rgb(hue as f32, s, v);
                let cover = iced::Color::from_rgb(r, g, b);
                let line = super::readable(cover);
                let panel = crate::style::mix(crate::style::NUIT, cover, 0.6);
                let contrast = (super::luminance(line) + 0.05) / (super::luminance(panel) + 0.05);
                assert!(contrast >= 4.5, "hue {hue}, saturation {s}: {contrast}");
                let (h, s, _) = super::hsv(line.r, line.g, line.b);
                let apart = (h - hue as f32).rem_euclid(360.0);
                assert!(apart.min(360.0 - apart) < 2.0 && s > 0.15, "hue {hue} became {h}, saturation {s}");
            }
        }
        let grey = super::readable(iced::Color::from_rgb(0.4, 0.4, 0.4));
        assert!(grey.r > 0.99 && grey.g > 0.99 && grey.b > 0.99);
    }
}
