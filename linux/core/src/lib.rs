//! MikeTune's engine for Linux: YouTube Music access ([`music`]) and playback ([`player`]).
//! No UI here, so the same code can later serve other front ends.

pub mod music;
pub mod player;

pub use music::{Music, Stream, Track};
pub use player::{Player, PlayerEvent};

/// Where MikeTune for Linux keeps its data (`$XDG_DATA_HOME/miketune-rs`, else `~/.local/share/miketune-rs`).
pub fn data_dir() -> std::path::PathBuf {
    let base = std::env::var_os("XDG_DATA_HOME")
        .map(std::path::PathBuf::from)
        .or_else(|| std::env::var_os("HOME").map(|home| std::path::PathBuf::from(home).join(".local/share")))
        .unwrap_or_else(|| std::path::PathBuf::from("."));
    base.join("miketune-rs")
}
