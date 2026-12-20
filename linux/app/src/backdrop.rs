//! The playing song's cover, made once per song on the CPU: the picture itself, a small heavily blurred copy
//! for the backdrop behind the glass (iced has no backdrop blur), and its color (Android's `rememberCoverColor`).

use iced::Color;
use iced::widget::image::Handle;

pub struct Art {
    pub cover: Handle,
    pub blurred: Handle,
    pub color: Color,
}

pub fn art(bytes: &[u8]) -> Option<Art> {
    let picture = image::load_from_memory(bytes).ok()?;
    let small = picture.resize_to_fill(96, 96, image::imageops::FilterType::Triangle).to_rgba8();
    let color = dominant(&picture.resize_to_fill(48, 48, image::imageops::FilterType::Triangle).to_rgb8());
    let soft = image::imageops::blur(&small, 9.0);
    Some(Art { cover: Handle::from_bytes(bytes.to_vec()), blurred: Handle::from_rgba(soft.width(), soft.height(), soft.into_raw()), color })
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
}
