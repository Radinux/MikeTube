//! Reads the library (migrating the old desktop data the first time) and asks for the "For you" suggestions:
//! `cargo run -p miketune-core --example library`.

use std::collections::HashSet;

use miketune_core::{Library, Music, foryou};

#[tokio::main]
async fn main() {
    let library = Library::open();
    println!("{} favorites, {} playlists, {} recent, {} albums, {} artists", library.favorites.len(), library.playlists.len(), library.recent.len(), library.albums.len(), library.artists.len());
    for playlist in library.playlists.iter().take(5) {
        println!("  {} ({} songs)", playlist.name, playlist.items.len());
    }
    let seeds = foryou::seeds(&library.recent, &library.favorites);
    let known: HashSet<String> = library.favorites.iter().chain(library.recent.iter()).chain(library.playlists.iter().flat_map(|p| p.items.iter())).map(|t| t.id.clone()).collect();
    let loved = library.playlists.iter().flat_map(|p| p.items.iter()).chain(library.favorites.iter()).cloned().collect();
    let music = Music::new().expect("client");
    let started = std::time::Instant::now();
    let suggestions = foryou::suggest(&music, seeds, known, loved, HashSet::new()).await;
    println!("for you ({:.1} s): {} songs", started.elapsed().as_secs_f32(), suggestions.tracks.len());
    for track in suggestions.tracks.iter().take(8) {
        println!("  {} — {}", track.title, track.artists);
    }
    for mix in &suggestions.mixes {
        println!("mix {:?}: {} songs", mix.kind, mix.tracks.len());
    }
}
