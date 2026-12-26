//! The app's icons, the same drawings as Android's `MkIcons` (24 px, round 2.1 px strokes or filled shapes),
//! tinted by whoever shows them. Made once.

use std::sync::LazyLock;

use iced::widget::svg::Handle;

fn stroke(path: &str) -> Handle {
    Handle::from_memory(
        format!(
            r#"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><path fill="none" stroke="white" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" d="{path}"/></svg>"#
        )
        .into_bytes(),
    )
}

/// Thicker strokes (the three dots of a menu).
fn thick(path: &str) -> Handle {
    Handle::from_memory(
        format!(
            r#"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><path fill="none" stroke="white" stroke-width="3.2" stroke-linecap="round" stroke-linejoin="round" d="{path}"/></svg>"#
        )
        .into_bytes(),
    )
}

fn fill(path: &str) -> Handle {
    Handle::from_memory(format!(r#"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><path fill="white" d="{path}"/></svg>"#).into_bytes())
}

/// Long and flat (the arrow that lowers the open player), on a 64 × 16 grid.
fn wide(path: &str) -> Handle {
    Handle::from_memory(
        format!(r#"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 56 16"><path transform="translate(2 1.5) scale(.8125)" fill="none" stroke="white" stroke-width="4" stroke-linecap="round" stroke-linejoin="round" d="{path}"/></svg>"#).into_bytes(),
    )
}

/// The notch that comes down from the top edge (124 × 30, in a box of 124 × 32), its joins with the edge rounded inwards.
fn notch_shape(path: &str) -> Handle {
    Handle::from_memory(format!(r#"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 124 32"><path fill="white" d="{path}"/></svg>"#).into_bytes())
}

macro_rules! icons {
    ($($name:ident = $kind:ident($path:literal);)*) => {
        $(
            pub fn $name() -> Handle {
                static ICON: LazyLock<Handle> = LazyLock::new(|| $kind($path));
                ICON.clone()
            }
        )*
    };
}

icons! {
    home = stroke("M4 11l8-7 8 7v9a1 1 0 0 1-1 1h-4v-6H9v6H5a1 1 0 0 1-1-1z");
    search = stroke("M11 4a7 7 0 1 1 0 14a7 7 0 1 1 0-14z M20 20l-4-4");
    library = stroke("M5 4.5v15M9.5 4.5v15M14 5.5l5 13.5");
    person = stroke("M12 4a4 4 0 1 1 0 8a4 4 0 1 1 0-8z M4.5 20.5a7.5 7.5 0 0 1 15 0");
    plus = stroke("M12 5v14M5 12h14");
    heart = stroke("M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z");
    album = stroke("M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18z M12 10a2 2 0 1 1 0 4a2 2 0 1 1 0-4z");
    chevron_right = stroke("M9 6l6 6-6 6");
    playlist_add = stroke("M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z M8 12h8 M12 8v8");
    listen = stroke("M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3z M5.5 11a6.5 6.5 0 0 0 13 0 M12 17.5V21 M8.5 21h7");
    moon = stroke("M20 14.5A8.5 8.5 0 0 1 9.5 4a8.5 8.5 0 1 0 10.5 10.5z");
    more = thick("M12 5.5h.01M12 12h.01M12 18.5h.01");
    check = stroke("M5 12.5l4.5 4.5L19 7.5");
    effects = stroke("M4 21v-7 M4 10V3 M12 21v-9 M12 8V3 M20 21v-5 M20 12V3 M1 14h6 M9 8h6 M17 16h6");
    minus_circle = stroke("M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18z M8 12h8");
    chevron_up = stroke("M6 15l6-6 6 6");
    chevron_left = stroke("M15 6l-6 6 6 6");
    close = stroke("M6 6l12 12M18 6L6 18");
    sort = stroke("M4 7h16 M4 12h11 M4 17h6");
    // The devices (as on Android): Cast, a Bluetooth headset, headphones, the "Listen on" button
    cast = stroke("M2 8V6a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-6 M2 12a8 8 0 0 1 8 8 M2 16a4 4 0 0 1 4 4 M2 20h.01");
    bluetooth = stroke("M7 7.5l10 9-5 4.5V3l5 4.5-10 9");
    headphones = stroke("M4 15v-3a8 8 0 0 1 16 0v3 M4 15h3v5H5.5A1.5 1.5 0 0 1 4 18.5z M20 15h-3v5h1.5a1.5 1.5 0 0 0 1.5-1.5z");
    devices = stroke("M3 6a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z M7 16.5h.01 M14 8a2 2 0 0 1 2-2h3a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2h-3a2 2 0 0 1-2-2z M15.75 15.5a1.75 1.75 0 1 0 3.5 0a1.75 1.75 0 1 0-3.5 0 M17.5 9.5h.01");
    // Downloads: the arrow into the tray, and done
    download = stroke("M12 4v11 M7 10.5l5 5 5-5 M5 20h14");
    downloaded = stroke("M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18z M8 12.5l2.8 2.8L16.5 9.5");
    // Lucide "languages" (ISC license), as on Android
    translate = stroke("M5 8l6 6 M4 14l6-6 2-3 M2 5h12 M7 2h1 M22 22l-5-10-5 10 M14 18h6");
    trash = stroke("M4 7h16 M10 11v6 M14 11v6 M6 7l1 13h10l1-13 M9 7V4h6v3");
    pin = stroke("M9 4h6l-1 5 3 3v2H7v-2l3-3z M12 14v6");
    pencil = stroke("M4 20h4L19 9l-4-4L4 16v4z M13.5 6.5l4 4");
    mix = stroke("M12 12c-2-2.67-4-4-6-4a4 4 0 1 0 0 8c2 0 4-1.33 6-4zm0 0c2 2.67 4 4 6 4a4 4 0 0 0 0-8c-2 0-4 1.33-6 4z");
    bookmark = stroke("M7.5 3.5h9a1.5 1.5 0 0 1 1.5 1.5v15.5l-6-4.2-6 4.2V5a1.5 1.5 0 0 1 1.5-1.5z");
    bookmark_filled = fill("M7.5 3.5h9a1.5 1.5 0 0 1 1.5 1.5v15.5l-6-4.2-6 4.2V5a1.5 1.5 0 0 1 1.5-1.5z");
    heart_filled = fill("M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z");
    expand = stroke("M14 4h6v6M20 4l-7 7M10 20H4v-6M4 20l7-7");
    chevron_down = stroke("M6 9l6 6 6-6");
    settings = stroke("M4 7h9M17 7h3M4 17h3M11 17h9 M15 5a2 2 0 1 1 0 4a2 2 0 1 1 0-4z M9 15a2 2 0 1 1 0 4a2 2 0 1 1 0-4z");
    export = stroke("M12 15V3 M7 8l5-5 5 5 M5 13v6a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-6");
    chevron_wide = wide("M3 4l29 8 29-8");
    notch = notch_shape("M0 0H124Q112 0 112 12V16.5Q112 30 98.5 30H25.5Q12 30 12 16.5V12Q12 0 0 0Z");
    queue = stroke("M7 2h10 M5 6h14 M5 10h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2z");
    lyrics = stroke("M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3z M19 10v2a7 7 0 0 1-14 0v-2 M12 19v3");
    info = stroke("M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18z M12 11v6 M12 7.5h.01");
    shuffle = stroke("M16 3h5v5 M4 20L21 3 M21 16v5h-5 M15 15l6 6 M4 4l5 5");
    repeat = stroke("M17 2l4 4-4 4 M3 11v-1a4 4 0 0 1 4-4h14 M7 22l-4-4 4-4 M21 13v1a4 4 0 0 1-4 4H3");
    repeat_one = stroke("M17 2l4 4-4 4 M3 11v-1a4 4 0 0 1 4-4h14 M7 22l-4-4 4-4 M21 13v1a4 4 0 0 1-4 4H3 M11 10h1v4");
    speaker = stroke("M11 5L6 9H3v6h3l5 4z M15.5 8.5a5 5 0 0 1 0 7 M18.5 5.5a9 9 0 0 1 0 13");
    music = stroke("M9 18V5l12-2v13 M9 18a3 3 0 1 1-6 0a3 3 0 1 1 6 0z M21 16a3 3 0 1 1-6 0a3 3 0 1 1 6 0z");
    play = fill("M8 5.5v13a1 1 0 0 0 1.5.9l10-6.5a1 1 0 0 0 0-1.8l-10-6.5A1 1 0 0 0 8 5.5z");
    pause = fill("M7.5 5h1A1.5 1.5 0 0 1 10 6.5v11A1.5 1.5 0 0 1 8.5 19h-1A1.5 1.5 0 0 1 6 17.5v-11A1.5 1.5 0 0 1 7.5 5z M15.5 5h1A1.5 1.5 0 0 1 18 6.5v11a1.5 1.5 0 0 1-1.5 1.5h-1A1.5 1.5 0 0 1 14 17.5v-11A1.5 1.5 0 0 1 15.5 5z");
    next = fill("M17.5 5h.5a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1h-.5a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z M5 5.5v13a1 1 0 0 0 1.5.9l8.7-6.5a1 1 0 0 0 0-1.8L6.5 4.6A1 1 0 0 0 5 5.5z");
    previous = fill("M6 5h.5a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z M19 5.5v13a1 1 0 0 1-1.5.9L8.8 12.9a1 1 0 0 1 0-1.8l8.7-6.5a1 1 0 0 1 1.5.9z");
}

/// Mikeneko's head as a sticker (Android's `ic_mikeneko`, converted).
pub fn mascot() -> Handle {
    static ICON: LazyLock<Handle> = LazyLock::new(|| Handle::from_memory(include_bytes!("../assets/mascot.svg").as_slice()));
    ICON.clone()
}
