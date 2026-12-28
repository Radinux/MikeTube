//! The app's screens drawn to PNG files, without a window, a network or a sound: to look at a change.
//!
//! `XDG_DATA_HOME=<empty folder> MIKETUNE_SHOTS=<folder> cargo test -p miketune shots -- --ignored`

use std::path::Path;

use iced::advanced::clipboard;
use iced::advanced::renderer::{Headless, Style};
use iced::mouse::Cursor;
use iced::{Color, Event, Font, Pixels, Point, Size, Theme};
use iced_runtime::user_interface::{Cache, UserInterface};
use miketune_core::{Album, Artist, Collection, Track};

use crate::{App, Kind, List, Message, Panel, Place, Sheet, backdrop, queue, settings, style};

const SCALE: f32 = 1.25;

fn cover(seed: u32) -> Vec<u8> {
    let picture = image::RgbImage::from_fn(240, 240, |x, y| {
        let ring = ((x as f32 - 120.0).hypot(y as f32 - 120.0) / 18.0 + seed as f32).sin() * 0.5 + 0.5;
        let hue = |k: u32| ((seed * 47 + k * 85) % 256) as f32;
        image::Rgb([hue(1), hue(2), hue(3)].map(|c| (c * (0.35 + 0.65 * ring) * (0.5 + y as f32 / 480.0)) as u8))
    });
    let mut png = std::io::Cursor::new(Vec::new());
    picture.write_to(&mut png, image::ImageFormat::Png).unwrap();
    png.into_inner()
}

fn song(i: u32) -> Track {
    let titles = ["Night train", "A quite long song title that never ends, or almost", "Milk and honey", "雨の日", "Снег идёт", "Rooftops"];
    Track {
        id: format!("song-{i:07}"),
        title: titles[i as usize % titles.len()].into(),
        artists: ["The Whiskers", "Calico Club", "Sleepy Paws"][i as usize % 3].into(),
        album: Some("Nine lives".into()),
        duration: Some(150 + i * 7),
        thumbnail: Some(format!("cover-{}", i % 6)),
        album_id: Some("MPREb_test".into()),
        artist_id: Some("UCtest".into()),
        ..Track::default()
    }
}

fn shot(app: &App, renderer: &mut iced::Renderer, name: &str, pointer: Point) {
    let size = Size::new(1280.0, 800.0);
    let mut ui = UserInterface::build(app.view(), size, Cache::new(), renderer);
    let mut messages: Vec<Message> = Vec::new();
    let cursor = Cursor::Available(pointer);
    let redraw = Event::Window(iced::window::Event::RedrawRequested(std::time::Instant::now()));
    // (several times: the first pass tells the backdrop where the cover is, and the pictures load meanwhile)
    for pass in 0..4 {
        if pass > 0 {
            let _ = renderer.screenshot(Size::new(1600, 1000), SCALE, Color::TRANSPARENT);
            std::thread::sleep(std::time::Duration::from_millis(60));
        }
        let _ = ui.update(&[Event::Mouse(iced::mouse::Event::CursorMoved { position: pointer }), redraw.clone()], cursor, renderer, &mut clipboard::Null, &mut messages);
        ui.draw(renderer, &Theme::Dark, &Style { text_color: style::TEXTE }, cursor);
    }
    let physical = Size::new((size.width * SCALE) as u32, (size.height * SCALE) as u32);
    let pixels = renderer.screenshot(physical, SCALE, Color::TRANSPARENT);
    let folder = std::env::var_os("MIKETUNE_SHOTS").expect("MIKETUNE_SHOTS");
    image::RgbaImage::from_raw(physical.width, physical.height, pixels).unwrap().save(Path::new(&folder).join(format!("{name}.png"))).unwrap();
}

#[test]
#[ignore = "draws pictures to look at"]
fn shots() {
    let prefs = miketune_core::data_dir().join("prefs");
    assert!(std::env::var_os("XDG_DATA_HOME").is_some() && !prefs.exists(), "XDG_DATA_HOME must be an empty folder");
    // (a library that exists: the one of the former app, in the home folder, isn't copied here)
    std::fs::create_dir_all(&prefs).unwrap();
    std::fs::write(prefs.join("favoris.json"), "{}").unwrap();
    let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build().unwrap();
    let _inside = runtime.enter();
    for font in style::FONTS {
        iced::advanced::graphics::text::font_system().write().unwrap().load_font(font.into());
    }
    let mut renderer = runtime.block_on(<iced::Renderer as Headless>::new(Font { ..style::REGULAR }, Pixels(16.0), None)).expect("no renderer");
    crate::crisp::set_scale(SCALE);

    let (mut app, _) = App::new();
    assert!(app.library.playlists.is_empty() && app.library.favorites.is_empty(), "not an empty library");
    for i in 0..6 {
        app.thumbnails.insert(format!("cover-{i}"), iced::widget::image::Handle::from_bytes(cover(i)));
    }
    let songs: Vec<Track> = (0..14).map(song).collect();
    app.library.favorites = songs.clone();
    app.library.recent = songs.iter().rev().cloned().collect();
    let playlist = app.library.create_playlist("Sunday morning");
    for track in &songs[..8] {
        app.library.add_to_playlist(&playlist, track);
    }
    let _ = app.update(Message::Show(Default::default()));
    let away = Point::new(700.0, 420.0);
    shot(&app, &mut renderer, "home", away);
    app.remote.pretend("My phone", "phone", Some(&songs[1]), true);
    app.remote.pretend("Living room", "tv", None, false);
    let _ = app.mirror();
    shot(&app, &mut renderer, "home-elsewhere", away);

    app.sheet = Some(Sheet::Devices);
    app.motion.sheet = iced::animation::Animation::new(true);
    shot(&app, &mut renderer, "devices-elsewhere", away);
    app.sheet = None;
    app.motion.sheet = iced::animation::Animation::new(false);
    app.player_open = true;
    app.motion.player = iced::animation::Animation::new(true);
    shot(&app, &mut renderer, "player-elsewhere", away);
    app.player_open = false;
    app.motion.player = iced::animation::Animation::new(false);
    app.remote = Default::default();

    app.new_queue(songs.clone(), Some(List::Page(Place::Playlist(playlist.clone()))));
    app.index = Some(2);
    app.position = 71.0;
    app.duration = 214.0;
    app.art = backdrop::art(&cover(2));
    app.place = Place::Playlist(playlist);
    shot(&app, &mut renderer, "playlist", Point::new(640.0, 60.0));

    app.asked = "calico".into();
    app.query = "calico".into();
    app.kind = Kind::Albums;
    let albums: Vec<Album> = (0..7)
        .map(|i| Album { title: format!("Nine lives, part {i}"), artist: "Calico Club".into(), thumbnail: Some(format!("cover-{}", i % 6)), id: Some("a".into()), url: String::new(), artist_id: None })
        .collect();
    app.found_albums = Some(albums.clone());
    app.place = Place::Search;
    app.error = Some("YouTube didn't answer in time".into());
    shot(&app, &mut renderer, "albums", away);
    app.error = None;

    let artist = Collection { title: "Calico Club".into(), subtitle: String::new(), cover: Some("cover-1".into()), tracks: songs[..4].to_vec(), playlist_id: None, artist_id: None, albums };
    app.collections.insert("UCtest".into(), Ok(artist));
    app.library.toggle_artist(Artist { name: "Calico Club".into(), avatar: None, id: Some("UCtest".into()) });
    app.back.push(Place::Search);
    app.place = Place::Artist("UCtest".into());
    shot(&app, &mut renderer, "artist", away);

    app.place = Place::Settings;
    app.settings_tab = settings::Tab::General;
    shot(&app, &mut renderer, "settings", away);

    app.sleep = Some(queue::Sleep::At(std::time::Instant::now() + std::time::Duration::from_secs(1500)));
    app.sheet = Some(Sheet::Sleep);
    app.motion.sheet = iced::animation::Animation::new(true);
    shot(&app, &mut renderer, "sleep", away);
    app.sheet = Some(Sheet::Track { track: songs[5].clone(), list: List::Queue });
    shot(&app, &mut renderer, "menu", away);
    app.sheet = Some(Sheet::Devices);
    shot(&app, &mut renderer, "devices", away);
    app.sheet = None;

    crate::lights::pretend();
    app.player_open = true;
    app.motion.player = iced::animation::Animation::new(true);
    app.panel = Panel::Queue;
    shot(&app, &mut renderer, "player", Point::new(1000.0, 110.0));
    crate::lights::set_on(false);
    shot(&app, &mut renderer, "player-plain", away);
}
