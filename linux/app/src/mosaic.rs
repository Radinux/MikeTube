//! A playlist's cover (the 2×2 mosaic of its first 4 pictures) made once into one picture, kept in memory and in
//! `$XDG_CACHE_HOME/miketune-rs/mosaics/`: as long as the first 4 songs stay the same, it is neither drawn from
//! 4 pictures again nor are these downloaded at the next launch.

use std::collections::HashSet;
use std::path::PathBuf;

/// One cell's side in pixels (the mosaic is twice as large: sharp at 168 px on a 2× screen).
const CELL: u32 = 240;

/// The mosaic's key: its 4 pictures, in order.
pub fn key(urls: &[&str]) -> String {
    urls.join("\n")
}

fn dir() -> PathBuf {
    std::env::var_os("XDG_CACHE_HOME")
        .map(PathBuf::from)
        .or_else(|| std::env::var_os("HOME").map(|home| PathBuf::from(home).join(".cache")))
        .unwrap_or_else(|| PathBuf::from("."))
        .join("miketune-rs/mosaics")
}

/// The file of a key (FNV-1a: the same name from one version of the app to the next).
fn file(key: &str) -> PathBuf {
    let hash = key.bytes().fold(0xcbf2_9ce4_8422_2325u64, |h, b| (h ^ b as u64).wrapping_mul(0x0100_0000_01b3));
    dir().join(format!("{hash:016x}.jpg"))
}

/// The mosaic made earlier, if any.
pub fn load(key: &str) -> Option<Vec<u8>> {
    std::fs::read(file(key)).ok()
}

/// Makes the mosaic from the 4 pictures' bytes (in order) and saves it; gives its JPEG.
pub fn compose(key: &str, cells: &[Vec<u8>]) -> Option<Vec<u8>> {
    let mut canvas = image::RgbImage::new(CELL * 2, CELL * 2);
    for (i, bytes) in cells.iter().enumerate().take(4) {
        let picture = image::load_from_memory(bytes).ok()?.resize_to_fill(CELL, CELL, image::imageops::FilterType::Lanczos3).to_rgb8();
        image::imageops::replace(&mut canvas, &picture, (i as u32 % 2 * CELL) as i64, (i as u32 / 2 * CELL) as i64);
    }
    let mut jpeg = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut jpeg, 90).encode_image(&canvas).ok()?;
    let path = file(key);
    let _ = std::fs::create_dir_all(dir());
    let temporary = path.with_extension("tmp");
    if std::fs::write(&temporary, &jpeg).is_ok() {
        let _ = std::fs::rename(&temporary, &path);
    }
    Some(jpeg)
}

/// Deletes the mosaics no playlist uses any more (`keys`: the current ones).
pub fn prune(keys: &[String]) {
    let keep: HashSet<PathBuf> = keys.iter().map(|k| file(k)).collect();
    let Ok(entries) = std::fs::read_dir(dir()) else { return };
    for entry in entries.flatten() {
        if !keep.contains(&entry.path()) {
            let _ = std::fs::remove_file(entry.path());
        }
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn stable_file_names() {
        // FNV-1a of "a": a fixed name whatever the Rust version
        assert_eq!(super::file("a").file_name().unwrap(), "af63dc4c8601ec8c.jpg");
        assert_ne!(super::file("a\nb"), super::file("b\na"));
    }
}
