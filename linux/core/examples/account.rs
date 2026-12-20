//! Signs in from the browser and counts the account's lists, changing nothing.
#[tokio::main]
async fn main() {
    let music = miketune_core::Music::new().unwrap();
    let saved = music.sign_in(String::new(), String::new()).await;
    match saved {
        Ok(Some(saved)) => println!("signed in: name {} chars, handle {}, avatar {}", saved.profile.name.chars().count(), saved.profile.handle.is_some(), saved.profile.avatar.is_some()),
        Ok(None) => return println!("no browser signed in"),
        Err(e) => return println!("error: {e}"),
    }
    println!("{:?}", music.peek().await);
}
