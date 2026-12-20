//! `cargo run -p miketune-core --example probe -- "query"`: searches, prints the results and the
//! stream URL of the first one (no sound).
#[tokio::main]
async fn main() {
    let query = std::env::args().nth(1).unwrap_or_else(|| "lofi rain".into());
    let music = miketune_core::Music::new().expect("client");
    let tracks = music.search(&query).await.expect("search");
    for t in tracks.iter().take(5) {
        println!("{} — {} [{:?}s] cover={}", t.title, t.artists, t.duration, t.cover.as_deref().unwrap_or("-"));
    }
    if let Some(first) = tracks.first() {
        match music.stream(&first.id).await.map(|s| s.url) {
            Ok(url) => println!("stream ok: {}…", &url[..url.len().min(60)]),
            Err(e) => println!("stream error: {e}"),
        }
    }
}
