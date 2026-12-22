//! Copies of downloaded songs in a folder the user picks, for other players: one file per song, named
//! "Artist - Title", with its title, artist, album, cover and lyrics inside (and the synced lyrics beside it, in a
//! `.lrc` file most players read). Opus sound goes from YouTube's WebM into an Ogg `.opus` file (the same sound,
//! only another box: WebM can't carry those tags); AAC stays in its `.m4a`. Songs already there are left alone.

use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};

use gstreamer as gst;
use gstreamer::prelude::*;
use lofty::picture::{MimeType, Picture, PictureType};
use lofty::prelude::*;
use lofty::tag::Tag;

use crate::lyrics::Lyrics;
use crate::music::Track;
use crate::offline::Offline;

/// How an export goes.
#[derive(Debug, Default)]
pub struct Exporting {
    pub folder: PathBuf,
    pub total: usize,
    pub done: AtomicUsize,
    pub failed: AtomicUsize,
    pub finished: AtomicBool,
}

impl Offline {
    /// Exports the downloaded ones among `tracks` into `folder` (created), in the background.
    pub fn export(&self, tracks: Vec<Track>, folder: PathBuf) -> Arc<Exporting> {
        let tracks: Vec<Track> = tracks.into_iter().filter(|t| self.has(&t.id)).collect();
        let progress = Arc::new(Exporting { folder: folder.clone(), total: tracks.len(), ..Exporting::default() });
        let (offline, shared) = (self.clone(), progress.clone());
        std::thread::spawn(move || {
            let _ = gst::init();
            let _ = std::fs::create_dir_all(&folder);
            for track in &tracks {
                if offline.export_one(track, &folder).is_err() {
                    shared.failed.fetch_add(1, Ordering::Relaxed);
                }
                shared.done.fetch_add(1, Ordering::Relaxed);
            }
            shared.finished.store(true, Ordering::Relaxed);
        });
        progress
    }

    fn export_one(&self, track: &Track, folder: &Path) -> Result<(), String> {
        let source = self.file(&track.id).ok_or("not downloaded")?;
        let opus = source.extension().is_some_and(|e| e == "webm");
        let name = file_name(track);
        let extension = if opus { "opus" } else { "m4a" };
        let target = folder.join(format!("{name}.{extension}"));
        if target.exists() {
            return Ok(());
        }
        // (hidden while it's written; its extension tells the tag reader what it is)
        let part = folder.join(format!(".{name}.part.{extension}"));
        let result = (|| {
            if opus { remux(&source, &part)? } else { std::fs::copy(&source, &part).map(|_| ()).map_err(|e| e.to_string())? }
            let lyrics = self.lyrics(&track.id).flatten();
            tag(&part, track, self.cover(&track.id), lyrics.as_ref())?;
            if let Some(lrc) = lyrics.as_ref().and_then(lrc) {
                let _ = std::fs::write(folder.join(format!("{name}.lrc")), lrc);
            }
            std::fs::rename(&part, &target).map_err(|e| e.to_string())
        })();
        if result.is_err() {
            let _ = std::fs::remove_file(&part);
        }
        result
    }
}

/// "Artist - Title", without the characters file systems refuse.
fn file_name(track: &Track) -> String {
    let artist = track.artists.split(", ").next().unwrap_or(&track.artists);
    let name = if artist.is_empty() { track.title.clone() } else { format!("{artist} - {}", track.title) };
    let clean: String = name.chars().map(|c| if matches!(c, '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|') || c.is_control() { '_' } else { c }).collect();
    let clean = clean.trim().trim_start_matches('.').to_string();
    // (names stay well under the 255 bytes of most file systems)
    let mut cut = clean.len().min(180);
    while !clean.is_char_boundary(cut) {
        cut -= 1;
    }
    if cut == 0 { track.id.clone() } else { clean[..cut].trim_end().to_string() }
}

/// The Opus sound from WebM into Ogg, untouched.
fn remux(source: &Path, target: &Path) -> Result<(), String> {
    let pipeline = gst::parse::launch("filesrc name=src ! matroskademux ! opusparse ! oggmux ! filesink name=sink").map_err(|e| e.to_string())?;
    let pipeline = pipeline.downcast::<gst::Bin>().map_err(|_| "no pipeline")?;
    pipeline.by_name("src").ok_or("no src")?.set_property("location", source.to_string_lossy().to_string());
    pipeline.by_name("sink").ok_or("no sink")?.set_property("location", target.to_string_lossy().to_string());
    pipeline.set_state(gst::State::Playing).map_err(|e| e.to_string())?;
    let bus = pipeline.bus().ok_or("no bus")?;
    let message = bus.timed_pop_filtered(gst::ClockTime::from_seconds(120), &[gst::MessageType::Eos, gst::MessageType::Error]);
    let _ = pipeline.set_state(gst::State::Null);
    match message.map(|m| m.view().clone_error()) {
        Some(None) => Ok(()),
        Some(Some(e)) => Err(e),
        None => Err("remux took too long".into()),
    }
}

trait ErrorText {
    fn clone_error(&self) -> Option<String>;
}

impl ErrorText for gst::MessageView<'_> {
    fn clone_error(&self) -> Option<String> {
        match self {
            gst::MessageView::Error(e) => Some(e.error().to_string()),
            _ => None,
        }
    }
}

/// Title, artist, album, cover and lyrics into the file's own tags.
fn tag(path: &Path, track: &Track, cover: Option<Vec<u8>>, lyrics: Option<&Lyrics>) -> Result<(), String> {
    let mut file = lofty::read_from_path(path).map_err(|e| e.to_string())?;
    let kind = file.primary_tag_type();
    if file.primary_tag_mut().is_none() {
        file.insert_tag(Tag::new(kind));
    }
    let tag = file.primary_tag_mut().ok_or("no tag")?;
    tag.set_title(track.title.clone());
    tag.set_artist(track.artists.clone());
    if let Some(album) = &track.album {
        tag.set_album(album.clone());
    }
    if let Some(bytes) = cover {
        let mime = match bytes.get(..4) {
            Some([0x89, b'P', b'N', b'G']) => MimeType::Png,
            Some([b'R', b'I', b'F', b'F']) => MimeType::Unknown("image/webp".into()),
            _ => MimeType::Jpeg,
        };
        tag.push_picture(Picture::unchecked(bytes).pic_type(PictureType::CoverFront).mime_type(mime).build());
    }
    if let Some(text) = lyrics.and_then(|l| lrc(l).or_else(|| l.plain.clone())) {
        tag.insert_text(ItemKey::Lyrics, text);
    }
    file.save_to_path(path, lofty::config::WriteOptions::default()).map_err(|e| e.to_string())
}

/// Synced lyrics as LRC ("[01:02.30]line").
fn lrc(lyrics: &Lyrics) -> Option<String> {
    if lyrics.synced.is_empty() {
        return None;
    }
    Some(lyrics.synced.iter().map(|l| format!("[{:02}:{:02}.{:02}]{}\n", l.ms / 60000, l.ms / 1000 % 60, l.ms % 1000 / 10, l.text)).collect())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::lyrics::LyricLine;

    #[test]
    fn names_and_lrc() {
        let track = Track { id: "abcdefghijk".into(), title: "What? / Why".into(), artists: "A, B".into(), ..Track::default() };
        assert_eq!(file_name(&track), "A - What_ _ Why");
        let lyrics = Lyrics { synced: vec![LyricLine { ms: 62300, text: "La".into() }], plain: None, instrumental: false };
        assert_eq!(lrc(&lyrics).unwrap(), "[01:02.30]La\n");
    }
}
