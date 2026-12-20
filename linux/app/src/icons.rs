//! The player's icons, drawn as SVG (tinted by the button that holds them).

use iced::widget::svg;

fn handle(path: &'static str) -> svg::Handle {
    svg::Handle::from_memory(format!(r#"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><path fill="white" d="{path}"/></svg>"#).into_bytes())
}

pub fn play() -> svg::Handle {
    handle("M8 5.6v12.8c0 .8.9 1.3 1.6.9l10-6.4a1 1 0 0 0 0-1.8l-10-6.4c-.7-.4-1.6.1-1.6.9z")
}

pub fn pause() -> svg::Handle {
    handle("M7 5h3a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1zm7 0h3a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1h-3a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z")
}

pub fn next() -> svg::Handle {
    handle("M5 6.6v10.8c0 .8.9 1.3 1.6.8l7.6-5.4a1 1 0 0 0 0-1.6L6.6 5.8C5.9 5.3 5 5.8 5 6.6zM17 5h1.5a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H17a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z")
}

pub fn previous() -> svg::Handle {
    handle("M19 6.6v10.8c0 .8-.9 1.3-1.6.8l-7.6-5.4a1 1 0 0 1 0-1.6l7.6-5.4c.7-.5 1.6 0 1.6.8zM7 5H5.5a1 1 0 0 0-1 1v12a1 1 0 0 0 1 1H7a1 1 0 0 0 1-1V6a1 1 0 0 0-1-1z")
}

pub fn search() -> svg::Handle {
    handle("M10.5 3a7.5 7.5 0 0 1 5.9 12.1l4.2 4.2a1 1 0 0 1-1.4 1.4l-4.2-4.2A7.5 7.5 0 1 1 10.5 3zm0 2a5.5 5.5 0 1 0 0 11 5.5 5.5 0 0 0 0-11z")
}

pub fn volume() -> svg::Handle {
    handle("M4 9h3l4.4-3.7c.6-.5 1.6-.1 1.6.8v11.8c0 .9-1 1.3-1.6.8L7 15H4a1 1 0 0 1-1-1v-4a1 1 0 0 1 1-1zm12.5-.9a1 1 0 0 1 1.4.1 6 6 0 0 1 0 7.6 1 1 0 1 1-1.5-1.3 4 4 0 0 0 0-5 1 1 0 0 1 .1-1.4z")
}

pub fn note() -> svg::Handle {
    handle("M9 17.5a3 3 0 1 1-2-2.8V6.3a1 1 0 0 1 .8-1l10-2A1 1 0 0 1 19 4.3v11.2a3 3 0 1 1-2-2.8V8.2l-8 1.6v7.7z")
}
