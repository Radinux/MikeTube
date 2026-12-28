//! MikeTune's engine for Linux: YouTube Music access ([`music`]), playback ([`player`]) and what you keep
//! ([`library`]: favorites, playlists, recently played).
//! No UI here, so the same code can later serve other front ends.

pub mod account;
pub mod cast;
pub mod export;
pub mod journal;
pub mod settings;
pub mod direct;
pub mod effects;
pub mod foryou;
pub mod innertube;
pub mod library;
pub mod listens;
pub mod lyrics;
pub mod music;
pub mod nearby;
pub mod remote;
mod order;
pub mod offline;
pub mod player;
pub mod queue;
mod render;
pub mod session;
pub mod spectrum;
pub mod recognize;
pub mod sync;

pub use library::{Album, Artist, Library, Playlist};
pub use lyrics::{LyricLine, Lyrics, Translation};
pub use music::{Collection, Music, Stream, Track, blocked};
pub use player::{Player, PlayerEvent};
pub use recognize::{Heard, Recognized};

/// Where MikeTune for Linux keeps its data (`$XDG_DATA_HOME/miketune-rs`, else `~/.local/share/miketune-rs`).
pub fn data_dir() -> std::path::PathBuf {
    let base = std::env::var_os("XDG_DATA_HOME")
        .map(std::path::PathBuf::from)
        .or_else(|| std::env::var_os("HOME").map(|home| std::path::PathBuf::from(home).join(".local/share")))
        .unwrap_or_else(|| std::path::PathBuf::from("."));
    base.join("miketune-rs")
}
