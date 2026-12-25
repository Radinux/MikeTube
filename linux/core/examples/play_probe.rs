//! Plays the first result muted for a few seconds and prints the position (checks the stream plays).
#[tokio::main]
async fn main() {
    let music = miketune_core::Music::new().expect("client");
    let query = std::env::args().nth(1).unwrap_or_else(|| "forest birds ambient".into());
    let tracks = music.search(&query).await.expect("search");
    let stream = music.stream(&tracks[0].id).await.expect("stream");
    let mut player = miketune_core::Player::new().expect("player");
    player.set_volume(0.0);
    player.stop(true);
    player.load(stream, 0.0);
    for _ in 0..40 {
        tokio::time::sleep(std::time::Duration::from_millis(1000)).await;
        println!("pos {:.1}s dur {:?} events {:?}", player.position(), player.duration(), player.poll());
    }
    player.seek(600.0);
    tokio::time::sleep(std::time::Duration::from_millis(1500)).await;
    println!("after seek: {:.1}s {:?}", player.position(), player.poll());
}
