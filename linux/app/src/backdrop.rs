//! The backdrop behind the glass: the cover of the playing song, shrunk and blurred heavily (done once
//! per song on the CPU: iced has no backdrop blur, the glass panels then sit on an already soft picture).

use iced::widget::image::Handle;

/// Decodes `bytes`, blurs them into a small soft picture (the GPU scales it up smoothly).
pub fn blurred(bytes: &[u8]) -> Option<Handle> {
    let picture = image::load_from_memory(bytes).ok()?;
    let small = picture.resize_to_fill(96, 96, image::imageops::FilterType::Triangle);
    let soft = image::imageops::blur(&small.to_rgba8(), 9.0);
    Some(Handle::from_rgba(soft.width(), soft.height(), soft.into_raw()))
}
