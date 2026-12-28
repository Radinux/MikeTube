//! MikeTune for Linux: iced (wgpu → Vulkan, native Wayland) over the Rust engine (`miketune-core`).
//! The Android app's wide layout (tablets, computer): the sidebar, the player bar, and the open player in full
//! window; in Material Design, with the calico colors.

mod account;
mod backdrop;
mod crisp;
mod mosaic;
mod motion;
mod playlist;
mod bar;
mod frame;
mod home;
mod i18n;
mod icons;
mod lights;
mod mpris;
mod pages;
mod player;
mod queue;
mod remote;
mod settings;
mod sheet;
#[cfg(test)]
mod shots;
mod shortcuts;
mod style;
mod widgets;

use std::collections::{HashMap, HashSet};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

use iced::widget::{column, container, image, row, space, stack};
use iced::{Element, Length, Size, Subscription, Task, Theme};
use miketune_core::foryou::{self, Suggestions};
use miketune_core::effects::Preset;
use miketune_core::music::Sound;
use miketune_core::offline::{self, Offline};
use miketune_core::player::Output;
use miketune_core::{Collection, Heard, Library, Lyrics, Music, Player, PlayerEvent, Recognized, Stream, Track, Translation, cast};

use style::TEXTE;

fn main() -> iced::Result {
    let session = miketune_core::session::Session::load(&miketune_core::data_dir());
    let mut app = iced::application(App::new, App::update, App::view)
        .title("MikeTune")
        .subscription(App::subscription)
        .theme(|_: &App| Theme::Dark)
        // A see-through window background: what's outside the rounded corners stays transparent
        .style(|_: &App, _: &Theme| iced::theme::Style { background_color: iced::Color::TRANSPARENT, text_color: TEXTE })
        .default_font(style::REGULAR)
        .window(iced::window::Settings {
            size: Size::new(session.width, session.height),
            maximized: session.maximized,
            min_size: Some(Size::new(900.0, 560.0)),
            // The app draws its own frame in the GTK theme's colors (see frame.rs); transparent for the round corners
            decorations: false,
            transparent: true,
            // The Wayland app id: the desktop matches it with app.mikeneko.MikeTune.desktop (name, icon in the dock)
            platform_specific: iced::window::settings::PlatformSpecific { application_id: "app.mikeneko.MikeTune".into(), ..Default::default() },
            // Closing goes through App::leave: the last changes are saved and sent
            exit_on_close_request: false,
            ..iced::window::Settings::default()
        })
        .antialiasing(true);
    for font in style::FONTS {
        app = app.font(font);
    }
    let result = app.run();
    account::last_push();
    result
}

/// Where the sidebar leads (its tabs, then the favorites and playlists below them), and the pages Home opens.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Place {
    Home,
    Search,
    Library,
    Account,
    Settings,
    Favorites,
    /// One of your playlists (its id).
    Playlist(String),
    /// A mix of "For you" (its id).
    Mix(String),
    /// An album or an artist of YouTube Music (its id).
    Album(String),
    Artist(String),
    /// Adding songs to one of your playlists (its id).
    AddSongs(String),
}

/// A list of songs a song is played from (it becomes the queue).
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum List {
    Results,
    Recent,
    Suggested,
    /// The queue itself.
    Queue,
    /// The songs of a page: favorites, a playlist, a mix, an album, an artist, the Add page's songs.
    Page(Place),
    /// The suggestions under a playlist (its id).
    Suggestions(String),
    /// The live radios of the Home's mood.
    Lives,
}

/// The window in the middle: a new playlist, or adding the playing song to one.
#[derive(Debug, Clone)]
pub enum Sheet {
    NewPlaylist { name: String, add: Option<Track> },
    AddTo(Track),
    /// A song's menu (`list`: where it is, to take it out of a playlist or the favorites).
    Track { track: Track, list: List },
    /// A playlist's options (`confirm`: "Delete" clicked once).
    PlaylistMenu { id: String, confirm: bool },
    Rename { id: String, name: String },
    /// How a playlist is sorted.
    Sort(String),
    Finder(Finder),
    /// Where the sound goes: this computer's outputs, the Cast devices.
    Devices,
    /// The sleep timer.
    Sleep,
}

/// Recognizing the song playing around, step by step (one at a time: the size of `Found` doesn't matter).
#[derive(Debug, Clone)]
#[allow(clippy::large_enum_variant)]
pub enum Finder {
    Listening(f32),
    /// Recognized: looking for it on YouTube Music.
    Matching(Recognized),
    Found { song: Recognized, track: Option<Track>, playlist: Option<String>, fresh: bool },
    NotFound,
    Failed,
    NoMic(String),
}

/// What the right side of the open player shows.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Panel {
    Lyrics,
    Queue,
    Effects,
    About,
}

/// What the library page shows.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Shown {
    #[default]
    All,
    Playlists,
    Albums,
    Artists,
}

/// What the search page lists.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Kind {
    #[default]
    Songs,
    Albums,
    Artists,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Repeat {
    #[default]
    Off,
    All,
    One,
}

impl From<u8> for Repeat {
    fn from(mode: u8) -> Repeat {
        match mode {
            1 => Repeat::All,
            2 => Repeat::One,
            _ => Repeat::Off,
        }
    }
}

struct App {
    music: Option<Music>,
    player: Option<Player>,
    /// The last problem, shown above the player bar for a while (`toast`: which one, and since when).
    error: Option<String>,
    toast: Option<(String, std::time::Instant)>,
    /// The pages opened before this one.
    back: Vec<Place>,
    going_back: bool,
    /// The order the queue plays in, the songs its list gave, and the library's revision they were checked at.
    order: miketune_core::queue::Order,
    source: HashSet<String>,
    source_at: u64,
    /// What was saved for the next launch, and the window's size when it isn't maximized.
    kept: queue::Kept,
    normal_size: Size,
    size: Size,
    sleep: Option<queue::Sleep>,
    place: Place,
    /// The player open in full window, and what its right side shows.
    player_open: bool,
    /// The movements under way (the player sliding, pages and windows coming in, the lyrics gliding).
    motion: motion::Motions,
    panel: Panel,
    query: String,
    searching: bool,
    /// Whether a search was done (to tell "no results" from "nothing searched yet").
    searched: bool,
    results: Vec<Track>,
    /// The search's albums and artists, asked when their tab opens (`asked`: the words searched).
    kind: Kind,
    asked: String,
    found_albums: Option<Vec<miketune_core::Album>>,
    found_artists: Option<Vec<miketune_core::Artist>>,
    /// What plays: the results list it was started from, and the place in it.
    queue: Vec<Track>,
    index: Option<usize>,
    /// The list the queue was made from (its card or tile is lit).
    from: Option<List>,
    shuffle: bool,
    repeat: Repeat,
    /// Waiting for the stream of the current song (yt-dlp, then the server's few seconds).
    loading: bool,
    /// The last press of "previous".
    previous_at: Option<Instant>,
    /// Counts the songs asked for: a late stream of an older request is dropped.
    request: u64,
    /// The start already tried again after an error (its `request`), and where the song goes on.
    retried: Option<u64>,
    resume_from: Option<f64>,
    /// The account's other devices on this network.
    remote: miketune_core::remote::Remote,
    /// The places of the queue's songs before the shuffle, when the queue came shuffled from another device.
    plain: Vec<usize>,
    position: f64,
    duration: f64,
    /// While the progress bar is dragged: where it is (the seek happens on release).
    dragging: Option<f64>,
    volume: f32,
    /// The level the speaker button gives back after muting.
    unmuted: f32,
    thumbnails: HashMap<String, image::Handle>,
    /// The playlists' mosaics made into one picture, by their 4 pictures ([`mosaic::key`]); `mosaics_asked`: looked
    /// for already; `to_compose`: not on disk, made once their 4 pictures are here.
    mosaics: HashMap<String, image::Handle>,
    /// Lyrics by song id (`None`: none found); `lyrics_asked`: on the way or done; `lyric_line`: the synced line
    /// the lyrics panel was last scrolled to.
    lyrics: HashMap<String, Option<Lyrics>>,
    lyrics_asked: HashSet<String>,
    /// The lyrics' translation: on or off (kept), and by song id (`None`: the service didn't answer).
    translate_on: bool,
    translations: HashMap<String, Option<Translation>>,
    translating: HashSet<String>,
    /// Downloads (synced with the library every few seconds).
    offline: Offline,
    offline_synced: std::time::Instant,
    /// The last export (of the list at that place).
    exporting: Option<(Place, std::sync::Arc<miketune_core::export::Exporting>)>,
    /// The settings, the Settings page's tab, and "delete the downloads" waiting for its second click.
    settings: miketune_core::settings::Settings,
    settings_tab: settings::Tab,
    downloads_confirm: bool,
    /// The listening journal; `heard`: the playing song and how long it really played (ms), at which position.
    journal: miketune_core::journal::Journal,
    heard: Option<(Track, f64, f64)>,
    /// The Stats tab's period, and its numbers (computed when shown and after each listen).
    stats_period: miketune_core::journal::Period,
    stats: Option<miketune_core::journal::Stats>,
    /// Streams resolved ahead (the next song, while this one plays), by song id, with when they were given out;
    /// `prefetching`: on the way; `awaiting`: the song started while its stream was on the way.
    streams: HashMap<String, (Stream, std::time::Instant)>,
    prefetching: HashSet<String>,
    awaiting: Option<String>,
    /// The next song, picked ahead (also in shuffle) so its stream can be ready: its place and id.
    next_pick: Option<(usize, String)>,
    /// The "Listen on" window: this computer's outputs, and the Cast devices found while it's open.
    outputs: Vec<Output>,
    discovery: Option<cast::Discovery>,
    cast_devices: Vec<cast::CastDevice>,
    lyric_line: Option<usize>,
    mosaics_asked: HashSet<String>,
    to_compose: HashMap<String, Vec<String>>,
    /// The pictures asked for (not twice).
    requested: HashSet<String>,
    library: Library,
    /// "For you", and the seeds it was made from.
    suggestions: Suggestions,
    suggested_for: Option<String>,
    suggesting: bool,
    /// Albums and artists opened (by id), loaded from YouTube Music.
    collections: HashMap<String, Result<Collection, String>>,
    sheet: Option<Sheet>,
    /// Set to stop the microphone (the recognition window closed).
    listening: Option<Arc<AtomicBool>>,
    /// The music paused for the listening, to start again after.
    resume: bool,
    /// The searches YouTube Music suggests for what is typed, while typing (`typing`).
    terms: Vec<String>,
    typing: bool,
    /// How far each Home shelf is scrolled sideways (its cards fade at the edges).
    shelves: HashMap<&'static str, f32>,
    /// The window's width (the Home's tiles fit it).
    width: f32,
    /// The playing song's cover, its blurred copy and its color.
    art: Option<backdrop::Art>,
    frame: frame::Look,
    window: Option<iced::window::Id>,
    focused: bool,
    maximized: bool,
    /// Where the desktop's media controls get what plays (once their server runs).
    mpris: Option<mpris::Link>,
    /// The YouTube account ([`account`]).
    account: account::Account,
    /// The library page's filter.
    shown: Shown,
    /// The playlists' tools ([`playlist`]).
    tools: playlist::Tools,
    /// The audio effect kept for every song, and the song an effect was picked for alone (as on Android: a
    /// click is for the song playing, the next one gets the kept effect back).
    kept_effect: Preset,
    effect_for: Option<String>,
    /// What the playing sound is (codec, bitrate, sample rate).
    sound: Option<Sound>,
    /// The Home's mood, and the live radios found for each (`None`: on the way).
    mood: String,
    lives: HashMap<String, Option<Vec<Track>>>,
}

#[derive(Debug, Clone)]
enum Message {
    Go(Place),
    Back,
    OpenPlayer(Option<Panel>),
    ClosePlayer,
    /// The window's scale (125 %: 1.25).
    Scale(f32),
    Panel(Panel),
    /// An audio effect for the song playing, or kept for every song.
    Effect(Preset),
    KeepEffect(Preset),
    Query(String),
    Search,
    Results(Result<Vec<Track>, String>),
    /// The search's tab, and what it found (for those words).
    Kind(Kind),
    FoundAlbums(String, Result<Vec<miketune_core::Album>, String>),
    FoundArtists(String, Result<Vec<miketune_core::Artist>, String>),
    Thumbnail(String, Result<Vec<u8>, String>),
    /// The cover of a song (its id).
    Backdrop(String, Result<Vec<u8>, String>),
    /// A song of a list (the list becomes the queue).
    Play(List, usize),
    /// The radio of a song of a list (a recently played song plays again with its mix).
    Radio(List, usize),
    /// The radio's songs, after the song it started from (its id).
    RadioTracks(String, Result<Vec<Track>, String>),
    /// A whole list, in a random order.
    ShuffleAll(List),
    /// A song of the queue.
    Jump(usize),
    QueueRemove(usize),
    /// The sleep timer's window, and its choice (`None`: off).
    SleepMenu,
    Sleep(Option<queue::Sleep>),
    DismissError,
    /// The playing song in or out of the favorites.
    Favorite,
    Suggested(String, Suggestions),
    Collection(String, Result<Collection, String>),
    /// Opens the new playlist window (adding that song to it once made).
    NewPlaylist(Option<Track>),
    /// Opens the "add to a playlist" window for the playing song.
    AddToPlaylist,
    PlaylistName(String),
    CreatePlaylist,
    /// Adds the song of the window to this playlist.
    AddTo(String),
    CloseSheet,
    /// The menu of a song of a list.
    TrackMenu(List, usize),
    PlayNext(Track),
    Enqueue(Track),
    /// Opens the "add to a playlist" window for that song.
    PickPlaylist(Track),
    StartMix(Track),
    /// Takes the song out of the favorites or the playlist (the list it's in).
    RemoveTrack(List, String),
    PlaylistMenu(String),
    Rename(String),
    RenameText(String),
    ConfirmRename,
    Pin(String),
    DeletePlaylist(String),
    /// Saves the open album or artist in the library, or takes it out (its id).
    SaveCollection(String),
    /// The library page's filter.
    Show(Shown),
    /// Erasing the history or all the data (the first click asks to confirm).
    Clear(account::Clear),
    Playlist(playlist::Event),
    /// A mood chosen on the Home, and the live radios found for one.
    Mood(String),
    Lives(String, Result<Vec<Track>, String>),
    Mosaic(String, Option<Vec<u8>>),
    Lyrics(String, Option<Lyrics>),
    /// The translation button of the lyrics.
    Translate,
    /// The "Listen on" window, and its choices.
    Devices,
    PickOutput(String),
    CastTo(cast::CastDevice),
    StopCast,
    Translated(String, Option<Translation>),
    /// A stream resolved ahead.
    Prefetched(String, Result<Stream, String>),
    /// The ⤓ button of a list page: download it, or stop keeping it.
    Download(Place),
    Setting(settings::Change),
    /// Copies of a list's downloaded songs in a folder: asks which (the list's name for its subfolder), then goes.
    Export(Place, String),
    ExportTo(Place, Option<std::path::PathBuf>),
    OpenFolder(std::path::PathBuf),
    /// A lyrics line was clicked: there, in ms.
    SeekLine(u64),
    Recognize,
    Heard(Heard),
    Matched(Recognized, Result<Option<Track>, String>),
    PlayFound(Track),
    OpenFound(String),
    Terms(String, Result<Vec<String>, String>),
    Suggestion(String),
    /// A Home shelf scrolled sideways (its name, its offset).
    Shelf(&'static str, f32),
    Stream(u64, Result<Stream, String>),
    Toggle,
    Next,
    Previous,
    Shuffle,
    Repeat,
    Drag(f64),
    Release,
    Volume(f32),
    VolumeBy(f32),
    SeekBy(f64),
    Mute,
    Tick,
    Remote(remote::Event),
    /// A frame of the screen while something moves.
    Animate(std::time::Instant),
    Key(iced::keyboard::Event),
    Frame(frame::Action),
    Window(iced::window::Id, iced::window::Event),
    Maximized(bool),
    Mpris(mpris::Event),
    Account(account::Event),
}

impl App {
    fn new() -> (Self, Task<Message>) {
        let mut error = None;
        std::thread::spawn(miketune_core::direct::warm_up); // the first song then starts as fast as the others
        let music = Music::new().map_err(|e| error = Some(e)).ok();
        let player = Player::new().map_err(|e| error = Some(e)).ok();
        let library = Library::open();
        let session = miketune_core::session::Session::load(&miketune_core::data_dir());
        let size = Size::new(session.width, session.height);
        let mut app = App {
            music,
            player,
            error,
            toast: None,
            back: Vec::new(),
            going_back: false,
            order: Default::default(),
            source: HashSet::new(),
            source_at: 0,
            kept: queue::Kept::new(session.clone()),
            normal_size: size,
            size,
            sleep: None,
            kind: Kind::default(),
            asked: String::new(),
            found_albums: None,
            found_artists: None,
            place: Place::Home,
            player_open: false,
            motion: motion::Motions::new(),
            panel: Panel::Queue,
            query: String::new(),
            searching: false,
            searched: false,
            results: Vec::new(),
            queue: Vec::new(),
            index: None,
            from: None,
            shuffle: session.shuffle,
            repeat: Repeat::from(session.repeat),
            loading: false,
            previous_at: None,
            request: 0,
            retried: None,
            resume_from: None,
            remote: Default::default(),
            plain: Vec::new(),
            position: 0.0,
            duration: 0.0,
            dragging: None,
            volume: session.volume,
            unmuted: if session.volume > 0.0 { session.volume } else { 0.8 },
            thumbnails: HashMap::new(),
            mosaics: HashMap::new(),
            lyrics: HashMap::new(),
            lyrics_asked: HashSet::new(),
            translate_on: library.translate_lyrics(),
            translations: HashMap::new(),
            translating: HashSet::new(),
            offline: Offline::open(),
            offline_synced: std::time::Instant::now() - Duration::from_secs(60),
            exporting: None,
            settings: miketune_core::settings::Settings::load(),
            settings_tab: settings::Tab::default(),
            downloads_confirm: false,
            journal: miketune_core::journal::Journal::open(),
            heard: None,
            stats_period: Default::default(),
            stats: None,
            streams: HashMap::new(),
            prefetching: HashSet::new(),
            awaiting: None,
            next_pick: None,
            outputs: Vec::new(),
            discovery: None,
            cast_devices: Vec::new(),
            lyric_line: None,
            mosaics_asked: HashSet::new(),
            to_compose: HashMap::new(),
            requested: HashSet::new(),
            library,
            suggestions: Suggestions::default(),
            suggested_for: None,
            suggesting: false,
            collections: HashMap::new(),
            sheet: None,
            listening: None,
            resume: false,
            terms: Vec::new(),
            typing: false,
            shelves: HashMap::new(),
            width: session.width,
            art: None,
            frame: frame::Look::load(),
            window: None,
            focused: true,
            maximized: session.maximized,
            mpris: None,
            account: account::Account::default(),
            shown: Shown::All,
            tools: playlist::Tools::default(),
            mood: String::new(),
            lives: HashMap::new(),
            kept_effect: Preset::Normal,
            effect_for: None,
            sound: None,
        };
        lights::set_on(app.settings.effects);
        app.mood = app.library.mood();
        if !miketune_core::music::MOODS.iter().any(|(id, _)| *id == app.mood) {
            app.mood = miketune_core::music::MOODS[0].0.to_string();
        }
        if let Some(player) = &app.player {
            player.set_volume(app.volume as f64);
        }
        // The mosaics of playlists that don't exist any more are deleted
        let keys: Vec<String> = app.library.playlists.iter().map(|p| home::thumbs(&p.items)).filter(|u| u.len() == 4).map(|u| mosaic::key(&u)).collect();
        let prune = Task::perform(async move { tokio::task::spawn_blocking(move || mosaic::prune(&keys)).await }, |_| Message::Tick);
        let saved = miketune_core::session::Queue::load(&miketune_core::data_dir(), session.song.as_deref());
        let queue = app.restore(session.position, saved);
        let start = Task::batch([queue, app.suggest(), app.library_images(), prune, app.account_start(), app.load_lives()]);
        (app, start)
    }

    fn current(&self) -> Option<&Track> {
        self.index.and_then(|i| self.queue.get(i))
    }

    fn playing(&self) -> bool {
        if let Some(device) = self.remote.elsewhere() {
            return device.playing;
        }
        self.current().is_some() && self.player.as_ref().is_some_and(|p| p.is_playing())
    }

    /// The volume shown and changed: this computer's, the Cast device's, or that of the device that has the sound.
    fn level(&self) -> f32 {
        if let Some(device) = self.remote.elsewhere() {
            return device.volume.unwrap_or(1.0);
        }
        self.player.as_ref().and_then(|p| p.cast_volume()).map_or(self.volume, |v| v as f32)
    }

    /// The playing song's color (a warm dark one without a cover).
    fn cover_color(&self) -> iced::Color {
        self.art.as_ref().map(|a| a.color).unwrap_or(style::ROUX_NUIT)
    }

    fn update(&mut self, message: Message) -> Task<Message> {
        if let Message::Animate(at) = message {
            self.motion.now = at;
            // The lyrics glide by small steps of the scroll
            if !self.motion.lyrics_done {
                self.motion.lyrics_done = !self.motion.lyrics.is_animating(at);
                let y = self.motion.lyrics_at(at);
                return iced::widget::operation::snap_to(player::LYRICS, iced::widget::scrollable::RelativeOffset { x: 0.0, y });
            }
            return Task::none();
        }
        let (open, place, panel) = (self.player_open, self.place.clone(), self.panel);
        let sheet = self.sheet.as_ref().map(std::mem::discriminant);
        let ticked = matches!(message, Message::Tick);
        let task = self.react(message);
        let remote = if ticked { Task::batch([self.sleep_tick(), self.remote_tick()]) } else { Task::none() };
        self.refresh_order();
        let follow = self.follow_source();
        if place != self.place && !std::mem::take(&mut self.going_back) {
            if self.back.last() != Some(&place) {
                self.back.push(place.clone());
            }
            if self.back.len() > 50 {
                self.back.remove(0);
            }
        }
        self.start_motions(open, place, panel, sheet);
        // The sound is only looked at while its wave shows
        if let Some(player) = &self.player {
            player.spectrum().listen((lights::on() && self.player_open || self.remote.wave_wanted()) && player.is_playing());
        }
        Task::batch([task, remote, follow])
    }

    /// Starts the movements for what just changed: the player going up or down, a new page, a new panel, a
    /// window coming in or going away.
    fn start_motions(&mut self, open: bool, place: Place, panel: Panel, sheet: Option<std::mem::Discriminant<Sheet>>) {
        let now = std::time::Instant::now();
        self.motion.now = now;
        if open != self.player_open {
            self.motion.player.go_mut(self.player_open, now);
        }
        if place != self.place {
            self.motion.page = motion::fresh(260, now);
        }
        if panel != self.panel || (!open && self.player_open) {
            self.motion.panel = motion::fresh(240, now);
        }
        let now_sheet = self.sheet.as_ref().map(std::mem::discriminant);
        if now_sheet != sheet {
            if self.sheet.is_some() {
                // A new window (or another one in its place) grows in
                self.motion.closing = false;
                self.motion.sheet = motion::fresh(200, now);
            } else {
                self.motion.closing = true;
                self.motion.sheet.go_mut(false, now);
            }
        }
    }

    fn react(&mut self, message: Message) -> Task<Message> {
        match message {
            Message::Frame(action) => {
                use iced::window;
                let Some(id) = self.window else { return Task::none() };
                return match action {
                    frame::Action::Drag => window::drag(id),
                    frame::Action::ToggleMaximize | frame::Action::Control(frame::Control::Maximize) => window::toggle_maximize(id),
                    frame::Action::Menu => window::show_system_menu(id),
                    frame::Action::Resize(direction) => window::drag_resize(id, direction),
                    frame::Action::Control(frame::Control::Minimize) => window::minimize(id, true),
                    frame::Action::Control(frame::Control::Close) => self.leave(),
                };
            }
            Message::Scale(scale) => crisp::set_scale(scale),
            Message::Window(id, event) => {
                self.window = Some(id);
                match event {
                    iced::window::Event::Focused => {
                        self.focused = true;
                        return self.account_focused();
                    }
                    iced::window::Event::CloseRequested => return self.leave(),
                    iced::window::Event::Unfocused => self.focused = false,
                    iced::window::Event::Opened { size, .. } => {
                        self.width = size.width;
                        self.size = size;
                        return iced::window::scale_factor(id).map(Message::Scale);
                    }
                    iced::window::Event::Rescaled(scale) => crisp::set_scale(scale),
                    iced::window::Event::Resized(size) => {
                        self.width = size.width;
                        self.size = size;
                        return iced::window::is_maximized(id).map(Message::Maximized);
                    }
                    _ => {}
                }
            }
            Message::Maximized(maximized) => {
                self.maximized = maximized;
                if !maximized {
                    self.normal_size = self.size;
                }
            }
            Message::Mpris(mpris::Event::Ready(link)) => self.mpris = Some(link),
            Message::Mpris(mpris::Event::Command(command)) => {
                use mpris::Command;
                match command {
                    Command::PlayPause => return self.update(Message::Toggle),
                    Command::Next => return self.update(Message::Next),
                    Command::Previous => return self.update(Message::Previous),
                    Command::Volume(volume) => return self.update(Message::Volume(volume as f32)),
                    Command::Shuffle(shuffle) => {
                        return self.set_shuffle(shuffle);
                    }
                    Command::Loop(repeat) => {
                        return self.set_repeat(repeat);
                    }
                    Command::Raise => return self.window.map(iced::window::gain_focus).unwrap_or_else(Task::none),
                    Command::Quit => return self.leave(),
                    Command::Play | Command::Pause | Command::Stop => {
                        return self.play_pause(matches!(command, Command::Play));
                    }
                    Command::Seek(by) => self.seek_to(self.position + by),
                    Command::SetPosition(at) => self.seek_to(at),
                }
            }
            Message::Query(query) => {
                self.query = query;
                self.typing = true;
                let mut tasks = Vec::new();
                // Typing in the Home's field goes on in the Search page, with the suggestions
                if self.place != Place::Search {
                    self.place = Place::Search;
                    self.player_open = false;
                    tasks.push(iced::widget::operation::focus(SEARCH));
                    tasks.push(iced::widget::operation::move_cursor_to_end(SEARCH));
                }
                let query = self.query.trim().to_string();
                if query.is_empty() {
                    self.terms.clear();
                } else if let Some(music) = self.music.clone() {
                    tasks.push(Task::perform(async move { (query.clone(), music.suggestions(&query).await) }, |(q, r)| Message::Terms(q, r)));
                }
                return Task::batch(tasks);
            }
            Message::Terms(query, Ok(terms)) if query == self.query.trim() => self.terms = terms,
            Message::Terms(..) => {}
            Message::Suggestion(term) => {
                self.query = term;
                return self.update(Message::Search);
            }
            Message::Search => {
                let query = self.query.trim().to_string();
                let Some(music) = self.music.clone() else { return Task::none() };
                if query.is_empty() {
                    return Task::none();
                }
                // From the title bar's field too: the results show in the Search page
                self.place = Place::Search;
                self.player_open = false;
                self.searching = true;
                self.typing = false;
                self.error = None;
                self.asked = query.clone();
                self.found_albums = None;
                self.found_artists = None;
                let others = self.search_kind();
                return Task::batch([Task::perform(async move { music.search(&query).await }, Message::Results), others]);
            }
            Message::Results(result) => {
                self.searching = false;
                self.searched = true;
                match result {
                    Ok(tracks) => {
                        self.results = tracks;
                        return self.fetch(self.results.iter().filter_map(|t| t.thumbnail.clone()).collect());
                    }
                    Err(e) => self.error = Some(e),
                }
            }
            Message::Kind(kind) => {
                self.kind = kind;
                return self.search_kind();
            }
            Message::FoundAlbums(asked, result) if asked == self.asked => {
                let albums = result.unwrap_or_else(|e| {
                    self.error = Some(e);
                    Vec::new()
                });
                let urls = albums.iter().filter_map(|a| a.thumbnail.as_deref()).map(home::card_size).collect();
                self.found_albums = Some(albums);
                return self.fetch(urls);
            }
            Message::FoundArtists(asked, result) if asked == self.asked => {
                let artists = result.unwrap_or_else(|e| {
                    self.error = Some(e);
                    Vec::new()
                });
                let urls = artists.iter().filter_map(|a| a.avatar.clone()).collect();
                self.found_artists = Some(artists);
                return self.fetch(urls);
            }
            Message::FoundAlbums(..) | Message::FoundArtists(..) => {}
            Message::Account(event) => return self.account_event(event),
            Message::Remote(event) => return self.remote_event(event),
            Message::Thumbnail(url, Ok(bytes)) => {
                self.thumbnails.insert(url, image::Handle::from_bytes(bytes));
                return self.compose_mosaics();
            }
            Message::Lyrics(id, lyrics) => {
                self.lyrics.insert(id, lyrics.filter(|l| !l.is_empty()));
                self.lyric_line = None;
                return Task::batch([self.follow_lyrics(), self.translate_lyrics()]);
            }
            Message::Translate => {
                self.translate_on = !self.translate_on;
                self.library.set_translate_lyrics(self.translate_on);
                return self.translate_lyrics();
            }
            Message::Devices => {
                self.outputs = self.player.as_ref().map(|p| p.outputs()).unwrap_or_default();
                self.discovery = cast::Discovery::start();
                self.cast_devices.clear();
                self.sheet = Some(Sheet::Devices);
            }
            Message::PickOutput(id) => {
                if let Some(player) = &mut self.player {
                    player.stop_cast();
                    player.set_output(&id);
                }
            }
            Message::CastTo(device) => {
                if let Some(player) = &mut self.player {
                    player.cast_to(device);
                }
                // The sound was on another device: this computer has it now, and casts it
                if self.following() {
                    return self.take_here();
                }
            }
            Message::StopCast => {
                if let Some(player) = &mut self.player {
                    player.stop_cast();
                    player.set_volume(self.volume as f64);
                }
            }
            Message::Prefetched(id, result) => {
                self.prefetching.remove(&id);
                let wanted = self.awaiting.as_ref() == Some(&id) && self.current().is_some_and(|t| t.id == id);
                if wanted {
                    self.awaiting = None;
                    return match result {
                        Ok(stream) => self.update(Message::Stream(self.request, Ok(stream))),
                        // (failed ahead: once more, the usual way)
                        Err(_) => self.fetch_stream(),
                    };
                }
                if let Ok(stream) = result {
                    self.streams.insert(id, (stream, std::time::Instant::now()));
                }
            }
            Message::Download(place) => {
                let (key, tracks) = match &place {
                    Place::Favorites => (offline::FAVORITES.to_string(), None),
                    Place::Playlist(id) => (id.clone(), None),
                    Place::Album(id) => (offline::album_key(id), self.collections.get(id).and_then(|c| c.as_ref().ok()).map(|c| c.tracks.clone())),
                    _ => return Task::none(),
                };
                let on = !self.offline.kept(&key);
                self.offline.keep(&key, tracks, on);
                self.sync_downloads();
            }
            Message::Setting(change) => self.change_setting(change),
            Message::Export(place, name) => {
                let title = i18n::texts().export_pick.to_string();
                return Task::perform(
                    async move {
                        let folder = rfd::AsyncFileDialog::new().set_title(title).pick_folder().await;
                        folder.map(|f| f.path().join(export_folder_name(&name)))
                    },
                    move |folder| Message::ExportTo(place.clone(), folder),
                );
            }
            Message::ExportTo(place, Some(folder)) => {
                let tracks = self.tracks_of(&List::Page(place.clone())).map(|t| t.to_vec()).unwrap_or_default();
                self.exporting = Some((place, self.offline.export(tracks, folder)));
            }
            Message::ExportTo(_, None) => {}
            Message::OpenFolder(folder) => {
                let _ = std::process::Command::new("xdg-open").arg(folder).spawn();
            }
            Message::Translated(id, translation) => {
                self.translating.remove(&id);
                self.translations.insert(id, translation);
            }
            Message::SeekLine(ms) => {
                self.seek_to(ms as f64 / 1000.0);
                return self.follow_lyrics();
            }
            Message::Mosaic(key, Some(bytes)) => {
                self.mosaics.insert(key, image::Handle::from_bytes(bytes));
            }
            Message::Mosaic(key, None) => {
                // Not made yet: from its 4 pictures, once they're downloaded
                let urls: Vec<String> = key.split('\n').map(str::to_string).collect();
                self.to_compose.insert(key, urls.clone());
                return Task::batch([self.fetch(urls), self.compose_mosaics()]);
            }
            Message::Thumbnail(_, Err(_)) => {}
            Message::Suggested(key, suggestions) => {
                self.suggesting = false;
                self.suggested_for = Some(key);
                self.suggestions = suggestions;
                let urls = self.suggestions.tracks.iter().chain(self.suggestions.mixes.iter().flat_map(|m| m.tracks.iter().take(8))).filter_map(|t| t.thumbnail.clone()).collect();
                return Task::batch([self.fetch(urls), self.suggest()]);
            }
            Message::Collection(id, result) => {
                let urls = match &result {
                    Ok(c) => c.tracks.iter().filter_map(|t| t.thumbnail.clone()).chain(c.cover.as_deref().map(home::header_size)).chain(c.albums.iter().filter_map(|a| a.thumbnail.as_deref()).map(home::card_size)).collect(),
                    Err(_) => Vec::new(),
                };
                self.collections.insert(id, result);
                return self.fetch(urls);
            }
            Message::Favorite => {
                if let Some(track) = self.current().cloned() {
                    self.library.toggle_favorite(&track);
                }
            }
            Message::NewPlaylist(add) => {
                self.sheet = Some(Sheet::NewPlaylist { name: String::new(), add });
                return iced::widget::operation::focus(sheet::NAME);
            }
            Message::AddToPlaylist => {
                if let Some(track) = self.current().cloned() {
                    return self.update(Message::PickPlaylist(track));
                }
            }
            Message::PickPlaylist(track) => {
                self.sheet = Some(Sheet::AddTo(track));
                let urls = self.library.playlists.iter().flat_map(|p| home::thumbs(&p.items)).map(str::to_string).collect();
                return self.fetch(urls);
            }
            Message::TrackMenu(list, i) => {
                if let Some(track) = self.tracks_of(&list).and_then(|t| t.get(i)).cloned() {
                    self.sheet = Some(Sheet::Track { track, list });
                }
            }
            Message::PlayNext(track) => {
                self.sheet = None;
                return self.play_next(track);
            }
            Message::Enqueue(track) => {
                self.sheet = None;
                return self.enqueue(track);
            }
            Message::StartMix(track) => {
                self.sheet = None;
                return self.radio(track);
            }
            Message::RemoveTrack(list, id) => {
                self.sheet = None;
                match &list {
                    List::Page(Place::Favorites) => {
                        if let Some(track) = self.library.favorites.iter().find(|t| t.id == id).cloned() {
                            self.library.toggle_favorite(&track);
                        }
                    }
                    List::Page(Place::Playlist(playlist)) => {
                        self.library.remove_from_playlist(playlist, &id);
                    }
                    _ => {}
                }
                return self.library_images();
            }
            Message::Show(shown) => self.shown = shown,
            Message::Clear(what) => return self.clear(what),
            Message::Playlist(event) => return self.playlist_event(event),
            Message::Mood(id) => {
                self.library.set_mood(&id);
                self.mood = id;
                self.shelves.remove("lives");
                return Task::batch([self.load_lives(), iced::widget::operation::scroll_to(home::LIVES, iced::widget::scrollable::AbsoluteOffset { x: Some(0.0), y: None })]);
            }
            Message::Lives(mood, result) => {
                let lives = result.unwrap_or_default();
                let urls = lives.iter().filter_map(|t| t.thumbnail.clone()).collect();
                self.lives.insert(mood, Some(lives));
                return self.fetch(urls);
            }
            Message::PlaylistMenu(id) => self.sheet = Some(Sheet::PlaylistMenu { id, confirm: false }),
            Message::Rename(id) => {
                let name = self.library.playlist(&id).map(|p| p.name.clone()).unwrap_or_default();
                self.sheet = Some(Sheet::Rename { id, name });
                return Task::batch([iced::widget::operation::focus(sheet::NAME), iced::widget::operation::move_cursor_to_end(sheet::NAME)]);
            }
            Message::RenameText(text) => {
                if let Some(Sheet::Rename { name, .. }) = &mut self.sheet {
                    *name = text;
                }
            }
            Message::ConfirmRename => {
                if let Some(Sheet::Rename { id, name }) = self.sheet.take() {
                    if name.trim().is_empty() {
                        self.sheet = Some(Sheet::Rename { id, name });
                    } else {
                        self.library.rename_playlist(&id, &name);
                    }
                }
            }
            Message::Pin(id) => {
                self.sheet = None;
                self.library.toggle_pin(&id);
            }
            Message::DeletePlaylist(id) => match &mut self.sheet {
                Some(Sheet::PlaylistMenu { confirm, .. }) if !*confirm => *confirm = true,
                _ => {
                    self.sheet = None;
                    self.library.delete_playlist(&id);
                    if self.place == Place::Playlist(id) {
                        return self.update(Message::Go(Place::Library));
                    }
                }
            },
            Message::SaveCollection(id) => {
                let Some(Ok(c)) = self.collections.get(&id) else { return Task::none() };
                if id.starts_with("UC") {
                    let artist = miketune_core::Artist { name: c.title.clone(), avatar: c.cover.clone(), id: Some(id) };
                    self.library.toggle_artist(artist);
                } else {
                    let url = match &c.playlist_id {
                        Some(list) => format!("https://www.youtube.com/playlist?list={list}"),
                        None => format!("https://music.youtube.com/browse/{id}"),
                    };
                    let album = miketune_core::Album {
                        title: c.title.clone(),
                        artist: c.subtitle.clone(),
                        thumbnail: c.cover.clone(),
                        id: Some(id),
                        url,
                        artist_id: c.artist_id.clone(),
                    };
                    self.library.toggle_album(album);
                }
                return self.library_images();
            }
            Message::PlaylistName(text) => {
                if let Some(Sheet::NewPlaylist { name, .. }) = &mut self.sheet {
                    *name = text;
                }
            }
            Message::CreatePlaylist => {
                if let Some(Sheet::NewPlaylist { name, add }) = self.sheet.take() {
                    if name.trim().is_empty() {
                        self.sheet = Some(Sheet::NewPlaylist { name, add });
                        return Task::none();
                    }
                    let id = self.library.create_playlist(&name);
                    match add {
                        Some(track) => {
                            self.library.add_to_playlist(&id, &track);
                            return self.library_images();
                        }
                        None => return self.update(Message::Go(Place::Playlist(id))),
                    }
                }
            }
            Message::AddTo(id) => {
                if let Some(Sheet::AddTo(track)) = self.sheet.take() {
                    self.library.add_to_playlist(&id, &track);
                    return self.library_images();
                }
            }
            Message::CloseSheet => self.close_sheet(),
            Message::Recognize => {
                self.resume = self.playing();
                let pause = if self.resume { self.play_pause(false) } else { Task::none() };
                return Task::batch([pause, self.listen()]);
            }
            Message::Heard(heard) => {
                if !matches!(self.sheet, Some(Sheet::Finder(Finder::Listening(_)))) {
                    return Task::none();
                }
                let step = match heard {
                    Heard::Progress(progress) => Finder::Listening(progress),
                    Heard::Found(song) => {
                        self.listening = None;
                        self.sheet = Some(Sheet::Finder(Finder::Matching(song.clone())));
                        let cover = self.fetch(song.cover.iter().cloned().collect());
                        let Some(music) = self.music.clone() else { return cover };
                        let (title, artist) = (song.title.clone(), song.artist.clone());
                        let find = Task::perform(async move { music.find_song(&title, &artist).await }, move |r| Message::Matched(song.clone(), r));
                        return Task::batch([cover, find]);
                    }
                    Heard::NotFound => Finder::NotFound,
                    Heard::Failed => Finder::Failed,
                    Heard::NoMic(e) => Finder::NoMic(e),
                };
                if !matches!(step, Finder::Listening(_)) {
                    self.listening = None;
                }
                self.sheet = Some(Sheet::Finder(step));
            }
            Message::Matched(song, result) => {
                if !matches!(self.sheet, Some(Sheet::Finder(Finder::Matching(_)))) {
                    return Task::none();
                }
                let track = result.ok().flatten();
                let (playlist, fresh) = match &track {
                    Some(track) => {
                        let (id, fresh) = self.library.add_found(i18n::texts().found_songs, track);
                        (Some(id), fresh)
                    }
                    None => (None, false),
                };
                self.sheet = Some(Sheet::Finder(Finder::Found { song, track, playlist, fresh }));
                return self.library_images();
            }
            Message::PlayFound(track) => {
                self.resume = false;
                self.close_sheet();
                return self.radio(track);
            }
            Message::OpenFound(id) => {
                self.close_sheet();
                return self.update(Message::Go(Place::Playlist(id)));
            }
            Message::Shelf(key, offset) => {
                self.shelves.insert(key, offset);
            }
            Message::Backdrop(id, Ok(bytes)) if self.current().is_some_and(|t| t.id == id) => {
                self.art = backdrop::art(&bytes);
            }
            Message::Backdrop(..) => {}
            Message::Play(list, i) => {
                let Some(tracks) = self.tracks_of(&list) else { return Task::none() };
                // Songs and live radios don't mix in a queue: the ones of the other kind are left out, the place
                // of the song moves with them
                let live = tracks.get(i).is_some_and(|t| t.live);
                let skipped = tracks.iter().take(i).filter(|t| t.live != live).count();
                let queue = tracks.iter().filter(|t| t.live == live).cloned().collect();
                self.new_queue(queue, Some(list));
                return self.start(i.saturating_sub(skipped));
            }
            Message::Radio(list, i) => {
                let Some(track) = self.tracks_of(&list).and_then(|t| t.get(i)).cloned() else { return Task::none() };
                return self.radio(track);
            }
            Message::RadioTracks(seed, Ok(tracks)) => {
                // Still the queue that radio was asked for
                if self.from.is_none() && self.queue.first().is_some_and(|t| t.id == seed) {
                    self.queue.extend(tracks.into_iter().filter(|t| t.id != seed && !t.live));
                    let pictures = self.fetch(self.queue.iter().filter_map(|t| t.thumbnail.clone()).collect());
                    return Task::batch([pictures, self.repick()]);
                }
            }
            Message::RadioTracks(_, Err(e)) => self.error = Some(e),
            Message::ShuffleAll(list) => {
                let Some(tracks) = self.tracks_of(&list) else { return Task::none() };
                let queue: Vec<Track> = tracks.iter().filter(|t| !t.live).cloned().collect();
                if queue.is_empty() {
                    return Task::none();
                }
                self.shuffle = true;
                self.new_queue(queue, Some(list));
                let i = random(self.queue.len());
                return self.start(i);
            }
            Message::Jump(i) => {
                if let Some(device) = self.remote.elsewhere()
                    && !device.cold
                    && i < self.queue.len()
                {
                    return self.choose_there(i);
                }
                return self.start(i);
            }
            Message::QueueRemove(i) => {
                self.sheet = None;
                return self.remove_from_queue(i);
            }
            Message::SleepMenu => self.sheet = Some(Sheet::Sleep),
            Message::Sleep(sleep) => {
                self.sleep = sleep;
                self.sheet = None;
            }
            Message::DismissError => {
                self.error = None;
                self.toast = None;
            }
            Message::Back => {
                if self.player_open {
                    self.player_open = false;
                    return Task::none();
                }
                while let Some(place) = self.back.pop() {
                    // (a playlist deleted since, the page already open)
                    let gone = matches!(&place, Place::Playlist(id) | Place::AddSongs(id) if self.library.playlist(id).is_none());
                    if !gone && place != self.place {
                        self.going_back = true;
                        self.place = place.clone();
                        return self.open(&place);
                    }
                }
            }
            Message::Go(place) => {
                if self.sheet.is_some() {
                    self.close_sheet();
                }
                self.player_open = false;
                self.place = place.clone();
                return self.open(&place);
            }
            Message::OpenPlayer(panel) => {
                if let Some(panel) = panel {
                    self.panel = panel;
                }
                self.player_open = true;
                self.lyric_line = None;
                return self.follow_lyrics();
            }
            Message::ClosePlayer => self.player_open = false,
            Message::Effect(preset) if self.following() => {
                self.remote.effect(preset, false);
                return self.remote_orders();
            }
            Message::KeepEffect(preset) if self.following() => {
                self.remote.effect(preset, true);
                return self.remote_orders();
            }
            Message::Effect(preset) => {
                self.effect_for = if preset == self.kept_effect { None } else { self.current().map(|t| t.id.clone()) };
                if let Some(player) = &mut self.player {
                    player.set_preset(preset);
                }
            }
            Message::KeepEffect(preset) => {
                self.kept_effect = preset;
                self.effect_for = None;
                if let Some(player) = &mut self.player {
                    player.set_preset(preset);
                }
            }
            Message::Panel(panel) => {
                self.panel = panel;
                self.lyric_line = None;
                return self.follow_lyrics();
            }
            Message::Shuffle => {
                return self.set_shuffle(!self.shuffle);
            }
            Message::Repeat => {
                return self.set_repeat(match self.repeat {
                    Repeat::Off => Repeat::All,
                    Repeat::All => Repeat::One,
                    Repeat::One => Repeat::Off,
                });
            }
            Message::Mute => {
                // The speaker cuts the sound, and gives back the level it had
                let level = self.level();
                let volume = if level > 0.0 {
                    self.unmuted = level;
                    0.0
                } else if self.unmuted > 0.0 {
                    self.unmuted
                } else {
                    0.5
                };
                return self.update(Message::Volume(volume));
            }
            Message::Key(event) => return self.key(event),
            Message::Stream(request, result) if request == self.request => match result {
                Ok(stream) => {
                    let prefetch = self.prefetch_next();
                    self.sound = Some(stream.sound.clone()).filter(|s| !s.line().is_empty());
                    if let Some(player) = &mut self.player {
                        player.load(stream, self.resume_from.take().unwrap_or(0.0));
                    }
                    if let Some(track) = self.current().cloned() {
                        self.library.played(&track);
                    }
                    return prefetch;
                }
                // Once more by itself (the network just back…)
                Err(e) if !miketune_core::blocked(&e) && self.retried != Some(self.request) => return self.retry(0.0),
                Err(e) => {
                    self.loading = false;
                    if let Some(player) = &mut self.player {
                        player.stop(false);
                    }
                    self.error = Some(if miketune_core::blocked(&e) { i18n::texts().youtube_blocked.to_string() } else { e });
                }
            },
            Message::Stream(..) => {}
            Message::Toggle => return self.play_pause(!self.playing()),
            Message::Next => return self.advance(false),
            Message::Previous if self.following() => return self.skip_there(false),
            Message::Previous => {
                // The first press goes back to the start of the song, the next ones (within a few seconds) to the songs before
                let again = self.previous_at.replace(Instant::now()).is_some_and(|at| at.elapsed() < PREVIOUS_AGAIN);
                let live = self.current().is_some_and(|t| t.live);
                if let Some(i) = self.index {
                    // (already at the start, paused, or a live radio: nothing to go back to)
                    if (again || live || self.position < 0.5)
                        && let Some(before) = self.order.before(&self.queue, i, self.shuffle)
                    {
                        return self.start(before);
                    }
                    self.seek_to(0.0);
                }
            }
            Message::Drag(at) => self.dragging = Some(at),
            Message::Release => {
                if let Some(at) = self.dragging.take() {
                    self.seek_to(at);
                }
            }
            Message::Volume(volume) if self.following() => self.remote.set_volume(volume),
            Message::Volume(volume) => {
                // (casting: the device's volume, this computer's stays as it was)
                if self.player.as_ref().is_none_or(|p| p.casting().is_none()) {
                    self.volume = volume;
                }
                if let Some(player) = &self.player {
                    player.set_volume(volume as f64);
                }
            }
            Message::VolumeBy(step) => return self.react(Message::Volume((self.level() + step).clamp(0.0, 1.0))),
            Message::SeekBy(step) => self.seek_to(self.position + step),
            Message::Animate(_) => {}
            Message::Tick => {
                self.keep(false);
                self.toast_tick();
                if self.frame.stale() {
                    self.frame = frame::Look::load();
                }
                let live = self.current().is_some_and(|t| t.live);
                if let Some(discovery) = &self.discovery {
                    self.cast_devices = discovery.devices();
                }
                if self.offline_synced.elapsed() > Duration::from_secs(5) {
                    self.sync_downloads();
                }
                let Some(player) = &mut self.player else { return Task::none() };
                let events = player.poll();
                // (a stopped player answers 0: an error keeps the last place known)
                let reached = self.position;
                if player.is_loaded() {
                    self.position = player.position();
                }
                // The time really heard: the position going forward bit by bit (not paused, not a seek)
                let playing = self.index.and_then(|i| self.queue.get(i)).map(|t| t.id.clone());
                let mut listened = None;
                if let Some((track, ms, last)) = &mut self.heard
                    && playing.as_deref() == Some(track.id.as_str())
                {
                    let step = self.position - *last;
                    let before = *ms;
                    if step > 0.0 && step < 2.0 {
                        *ms += step * 1000.0;
                    }
                    *last = self.position;
                    // Listened to: it goes to the account's history
                    if before < miketune_core::listens::HEARD_MS && *ms >= miketune_core::listens::HEARD_MS && !track.live {
                        listened = Some(track.id.clone());
                    }
                }
                if let Some(duration) = player.duration().filter(|_| !live && player.is_loaded()) {
                    self.duration = duration;
                }
                // (paused while it was on its way: it's there, and waits)
                if self.loading && player.is_loaded() && (self.position > 0.0 || !player.is_playing()) {
                    self.loading = false;
                }
                if let Some(link) = &self.mpris {
                    let track = self.index.and_then(|i| self.queue.get(i));
                    link.send(mpris::Snapshot {
                        key: self.request,
                        title: track.map(|t| t.title.clone()),
                        artist: track.map(|t| t.artists.clone()),
                        album: track.and_then(|t| t.album.clone()),
                        art: track.and_then(|t| t.cover.clone().or_else(|| t.thumbnail.clone())),
                        length: self.duration,
                        playing: self.playing(),
                        position: self.position,
                        volume: self.level() as f64,
                        shuffle: self.shuffle,
                        repeat: self.repeat,
                    });
                }
                let follow = self.follow_lyrics();
                for event in events {
                    match event {
                        PlayerEvent::Ended => {
                            let next = self.advance(true);
                            // The sleep timer waited for this: the next song is ready, and paused
                            if self.sleep == Some(queue::Sleep::EndOfSong) {
                                self.sleep = None;
                                if let Some(player) = &mut self.player {
                                    player.set_playing(false);
                                }
                            }
                            return next;
                        }
                        PlayerEvent::Error(e) => {
                            // Once more by itself, from where it was
                            if e != miketune_core::cast::UNREACHABLE && self.retried != Some(self.request) && self.current().is_some_and(|t| !self.offline.has(&t.id)) {
                                return self.retry(reached.max(self.position));
                            }
                            self.loading = false;
                            if let Some(player) = self.player.as_mut().filter(|p| p.casting().is_none()) {
                                player.stop(false);
                            }
                            self.error = Some(if e == miketune_core::cast::UNREACHABLE {
                                i18n::texts().cast_unreachable.replace("%s", &miketune_core::cast::PORT.to_string())
                            } else {
                                e
                            });
                        }
                        PlayerEvent::CastLost => {
                            self.error = Some(i18n::texts().cast_lost.to_string());
                            if let Some(player) = &self.player {
                                player.set_volume(self.volume as f64);
                            }
                        }
                    }
                }
                return match listened {
                    Some(id) => Task::batch([follow, self.listened(id)]),
                    None => follow,
                };
            }
        }
        Task::none()
    }

    /// Keeps the playing lyrics line in the middle of the lyrics panel (when it changes).
    fn follow_lyrics(&mut self) -> Task<Message> {
        if !self.player_open || self.panel != Panel::Lyrics {
            self.lyric_line = None;
            return Task::none();
        }
        let Some(Some(lyrics)) = self.current().and_then(|t| self.lyrics.get(&t.id)) else { return Task::none() };
        if lyrics.synced.is_empty() {
            return Task::none();
        }
        let line = lyrics.line_at((self.position * 1000.0) as u64);
        if line == self.lyric_line {
            return Task::none();
        }
        // More than a few lines away (a jump in the song, a new song, the panel just shown): no glide
        let far = match (self.lyric_line, line) {
            (Some(a), Some(b)) => a.abs_diff(b) > 3,
            _ => true,
        };
        self.lyric_line = line;
        // The lines sit between two blank margins of half a panel: the place of line i is about i / count
        let y = line.map_or(0.0, |i| i as f32 / lyrics.synced.len().max(1) as f32);
        // A new song or the panel just shown: straight there; otherwise the lines glide
        let now = std::time::Instant::now();
        if far {
            self.motion.lyrics_from = y;
            self.motion.lyrics_to = y;
            self.motion.lyrics = iced::animation::Animation::new(true);
            self.motion.lyrics_done = true;
            return iced::widget::operation::snap_to(player::LYRICS, iced::widget::scrollable::RelativeOffset { x: 0.0, y });
        }
        self.motion.now = now;
        self.motion.glide_lyrics(y, now);
        Task::none()
    }

    fn seek_to(&mut self, at: f64) {
        if self.current().is_some_and(|t| t.live) {
            return;
        }
        let end = if self.duration > 0.0 { self.duration } else { f64::MAX };
        if self.following() {
            self.position = at.clamp(0.0, end);
            return self.remote.seek((self.position * 1000.0) as u64);
        }
        self.remote.moved();
        if let Some(player) = &mut self.player {
            self.position = at.clamp(0.0, end);
            player.seek(self.position);
        }
    }

    /// Notes the song that was playing in the listening journal (how long it really played).
    fn note_listen(&mut self) {
        let Some((track, ms, _)) = self.heard.take() else { return };
        let duration = if self.duration > 0.0 { self.duration * 1000.0 } else { track.duration.unwrap_or(0) as f64 * 1000.0 };
        let at = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0);
        if self.journal.record(&track, ms as u64, duration as u64, at) != miketune_core::journal::Outcome::Ignored && self.stats.is_some() {
            self.stats = Some(self.journal.stats(self.stats_period));
        }
    }

    /// Plays the song at `i` of the queue: its stream, and its cover for the backdrop.
    fn start(&mut self, i: usize) -> Task<Message> {
        let Some(track) = self.queue.get(i).cloned().filter(|_| self.music.is_some()) else { return Task::none() };
        // Another device has the sound: it plays there. (Paused there for long: here)
        if let Some(device) = self.remote.elsewhere() {
            if !device.cold {
                return self.play_there(i, false);
            }
            self.remote.take_over();
        }
        self.note_listen();
        self.heard = Some((track.clone(), 0.0, 0.0));
        self.index = Some(i);
        self.order.started(&track.id);
        self.request += 1;
        self.sound = None;
        // Silent first: a speed changed below isn't heard on the last song
        if let Some(player) = &mut self.player {
            player.stop(true);
            player.describe(cast::Meta { title: track.title.clone(), artist: track.artists.clone(), image: track.cover.clone().or_else(|| track.thumbnail.clone()) });
        }
        // Another song: an effect picked for the last one alone gives way to the kept one
        if self.effect_for.as_ref().is_some_and(|id| *id != track.id) {
            self.effect_for = None;
            if let Some(player) = &mut self.player {
                player.set_preset(self.kept_effect);
            }
        }
        self.loading = true;
        self.error = None;
        self.resume_from = None;
        self.position = 0.0;
        self.duration = track.duration.unwrap_or(0) as f64;
        self.awaiting = None;
        self.next_pick = None;
        let stream = self.fetch_stream();
        Task::batch([stream, self.dress(&track)])
    }

    /// What shows around the playing song: its cover, its color, its lyrics.
    fn dress(&mut self, track: &Track) -> Task<Message> {
        let Some(music) = self.music.clone() else { return Task::none() };
        self.lyric_line = None;
        // A downloaded song: its lyrics and cover from the disk
        if let Some(saved) = self.offline.lyrics(&track.id) {
            self.lyrics_asked.insert(track.id.clone());
            self.lyrics.insert(track.id.clone(), saved.filter(|l| !l.is_empty()));
        }
        let lyrics = if !track.live && self.lyrics_asked.insert(track.id.clone()) {
            let (music, song, id) = (music.clone(), track.clone(), track.id.clone());
            Task::perform(async move { music.lyrics(&song).await }, move |l| Message::Lyrics(id.clone(), l))
        } else {
            Task::none()
        };
        let saved = self.offline.cover(&track.id);
        let id = track.id.clone();
        let cover = match track.cover.clone().or_else(|| track.thumbnail.clone()) {
            _ if saved.is_some() => Task::done(Message::Backdrop(id, Ok(saved.unwrap_or_default()))),
            Some(url) => Task::perform(async move { music.image(&url).await }, move |r| Message::Backdrop(id.clone(), r)),
            None => Task::none(),
        };
        Task::batch([cover, lyrics, self.translate_lyrics()])
    }

    /// The playing song's lyrics translated, when the button is on (once per song; again after a failure when the
    /// button is pressed again).
    fn translate_lyrics(&mut self) -> Task<Message> {
        let Some(music) = self.music.clone() else { return Task::none() };
        let Some(track) = self.current() else { return Task::none() };
        let id = track.id.clone();
        let Some(Some(lyrics)) = self.lyrics.get(&id) else { return Task::none() };
        if !self.translate_on || self.translating.contains(&id) || self.translations.get(&id).is_some_and(Option::is_some) {
            return Task::none();
        }
        let lines: Vec<String> = if lyrics.synced.is_empty() {
            lyrics.plain.as_deref().unwrap_or_default().lines().map(str::to_string).collect()
        } else {
            lyrics.synced.iter().map(|l| l.text.clone()).collect()
        };
        // (a failure is kept as `None`: pressing the button again tries again)
        self.translating.insert(id.clone());
        let target = i18n::language();
        Task::perform(async move { music.translate(&lines, target).await }, move |t| Message::Translated(id.clone(), t))
    }

    /// Play or pause. A song that couldn't be played is asked again.
    fn play_pause(&mut self, play: bool) -> Task<Message> {
        if self.current().is_none() {
            return Task::none();
        }
        if let Some(device) = self.remote.elsewhere() {
            // (it hasn't played for long: the music starts again here)
            if play && device.cold && device.track.is_some() {
                return self.take_here();
            }
            self.remote.set_playing(play);
            return self.remote_orders();
        }
        let Some(player) = &mut self.player else { return Task::none() };
        if play && !self.loading && !player.is_loaded() {
            self.error = None;
            let task = self.retry(self.position);
            // (asked by hand: one more try by itself is allowed)
            self.retried = None;
            return task;
        }
        player.set_playing(play);
        Task::none()
    }

    /// The playing song asked again after an error, to go on at `at` seconds. Once per start: then the error shows.
    fn retry(&mut self, at: f64) -> Task<Message> {
        self.request += 1;
        self.retried = Some(self.request);
        self.resume_from = Some(at).filter(|at| *at > 1.0);
        self.loading = true;
        self.awaiting = None;
        if let Some(player) = &mut self.player {
            player.stop(true);
        }
        self.fetch_stream()
    }

    /// The playing song's stream: downloaded, resolved ahead, on the way, or asked now.
    fn fetch_stream(&mut self) -> Task<Message> {
        let request = self.request;
        let (Some(music), Some(track)) = (self.music.clone(), self.current().cloned()) else { return Task::none() };
        if !track.live {
            if let Some(stream) = self.offline.local(&track.id) {
                return Task::done(Message::Stream(request, Ok(stream)));
            }
            // (YouTube's addresses last a few hours: an hour is safe)
            if let Some((stream, at)) = self.streams.remove(&track.id)
                && at.elapsed() < Duration::from_secs(3600)
            {
                return Task::done(Message::Stream(request, Ok(stream)));
            }
            if self.prefetching.contains(&track.id) {
                self.awaiting = Some(track.id);
                return Task::none();
            }
        }
        let (id, live) = (track.id.clone(), track.live);
        Task::perform(async move { if live { music.live_stream(&id).await } else { music.stream(&id).await } }, move |r| Message::Stream(request, r))
    }

    /// Picks the next song now and resolves its stream while this one plays: the change of song is then immediate.
    fn prefetch_next(&mut self) -> Task<Message> {
        let (Some(music), Some(i)) = (self.music.clone(), self.index) else { return Task::none() };
        if self.repeat == Repeat::One || self.following() {
            return Task::none();
        }
        let Some(next) = self.pick_after(i).filter(|next| *next != i) else { return Task::none() };
        let track = self.queue[next].clone();
        self.next_pick = Some((next, track.id.clone()));
        self.streams.retain(|_, (_, at)| at.elapsed() < Duration::from_secs(3600));
        if track.live || self.offline.has(&track.id) || self.streams.contains_key(&track.id) || !self.prefetching.insert(track.id.clone()) {
            return Task::none();
        }
        let id = track.id.clone();
        Task::perform(async move { music.stream(&id).await }, move |r| Message::Prefetched(track.id.clone(), r))
    }

    /// The songs of every downloaded list, handed to the downloads (they fetch what's missing, delete the rest).
    fn sync_downloads(&mut self) {
        self.offline_synced = std::time::Instant::now();
        let Some(music) = &self.music else { return };
        let mut wanted: Vec<Track> = Vec::new();
        for (key, tracks) in self.offline.lists() {
            if let Some(tracks) = tracks {
                wanted.extend(tracks);
            } else if key == offline::FAVORITES {
                wanted.extend(self.library.favorites.iter().cloned());
            } else if let Some(playlist) = self.library.playlist(&key) {
                wanted.extend(playlist.items.iter().cloned());
            }
        }
        self.offline.sync(wanted, music);
    }

    /// Plays `track` then its radio.
    fn radio(&mut self, track: Track) -> Task<Message> {
        self.new_queue(vec![track.clone()], None);
        if self.remote.elsewhere().is_some_and(|d| !d.cold) {
            // (the device that plays it finds the radio itself)
            return self.play_there(0, true);
        }
        Task::batch([self.start(0), self.ask_radio(track)])
    }

    /// The radio of the song that plays: it comes after it in the queue.
    fn ask_radio(&self, track: Track) -> Task<Message> {
        let Some(music) = self.music.clone() else { return Task::none() };
        let id = track.id.clone();
        Task::perform(async move { music.radio(&id).await }, move |r| Message::RadioTracks(track.id.clone(), r))
    }

    /// Opens the recognition window and listens (again).
    fn listen(&mut self) -> Task<Message> {
        if let Some(stop) = self.listening.take() {
            stop.store(true, Ordering::Relaxed);
        }
        let stop = Arc::new(AtomicBool::new(false));
        self.listening = Some(stop.clone());
        self.sheet = Some(Sheet::Finder(Finder::Listening(0.0)));
        let stream = iced::stream::channel(16, move |mut out: iced::futures::channel::mpsc::Sender<Heard>| async move {
            use iced::futures::SinkExt;
            let (tx, mut rx) = tokio::sync::mpsc::unbounded_channel();
            miketune_core::recognize::listen(tokio::runtime::Handle::current(), stop, move |heard| {
                let _ = tx.send(heard);
            });
            while let Some(heard) = rx.recv().await {
                let _ = out.send(heard).await;
            }
        });
        Task::run(stream, Message::Heard)
    }

    /// Closes the window in the middle; the recognition one stops the microphone and starts the music again.
    fn close_sheet(&mut self) {
        if let Some(stop) = self.listening.take() {
            stop.store(true, Ordering::Relaxed);
        }
        self.discovery = None;
        if matches!(self.sheet.take(), Some(Sheet::Finder(_)))
            && std::mem::take(&mut self.resume)
            && !self.playing()
        {
            if self.following() {
                self.remote.set_playing(true);
            } else if let Some(player) = &mut self.player {
                player.toggle();
            }
        }
    }

    /// Downloads the pictures not asked for yet (covers of lists, cards, the sidebar).
    fn fetch(&mut self, urls: Vec<String>) -> Task<Message> {
        let Some(music) = self.music.clone() else { return Task::none() };
        let fresh: Vec<String> = urls.into_iter().filter(|url| self.requested.insert(url.clone())).collect();
        Task::batch(fresh.into_iter().map(|url| {
            let music = music.clone();
            let key = url.clone();
            Task::perform(async move { music.image(&url).await }, move |r| Message::Thumbnail(key.clone(), r))
        }))
    }

    /// The songs of a list, as they are now.
    fn tracks_of(&self, list: &List) -> Option<&[Track]> {
        match list {
            List::Results => Some(&self.results),
            List::Queue => Some(&self.queue),
            List::Recent => Some(&self.library.recent),
            List::Suggested => Some(&self.suggestions.tracks),
            List::Lives => self.lives.get(&self.mood).and_then(|l| l.as_deref()),
            List::Page(Place::Favorites) => Some(&self.library.favorites),
            List::Page(Place::Playlist(id)) => self.ordered(id),
            List::Page(Place::AddSongs(id)) => self.add_list(id),
            List::Suggestions(id) => self.suggested(id),
            List::Page(Place::Mix(id)) => self.suggestions.mixes.iter().find(|m| &m.id == id).map(|m| m.tracks.as_slice()),
            List::Page(Place::Album(id) | Place::Artist(id)) => self.collections.get(id).and_then(|c| c.as_ref().ok()).map(|c| c.tracks.as_slice()),
            List::Page(_) => None,
        }
    }

    /// What opening a place needs: its pictures, an album or artist from YouTube Music, fresh suggestions.
    fn open(&mut self, place: &Place) -> Task<Message> {
        match place {
            Place::Home => Task::batch([self.library_images(), self.suggest()]),
            Place::Library => self.library_images(),
            Place::AddSongs(id) => self.open_add(id),
            Place::Playlist(id) => {
                let urls = self.tracks_of(&List::Page(place.clone())).map(|t| t.iter().filter_map(|t| t.thumbnail.clone()).collect()).unwrap_or_default();
                let fetch = self.fetch(urls);
                Task::batch([fetch, self.open_playlist(id), self.freshen(miketune_core::sync::What::Playlist(id.clone()))])
            }
            Place::Album(id) | Place::Artist(id) => {
                if self.collections.get(id).is_some_and(|c| c.is_ok()) {
                    return Task::none();
                }
                self.collections.remove(id);
                let Some(music) = self.music.clone() else { return Task::none() };
                let id = id.clone();
                let album = matches!(place, Place::Album(_));
                Task::perform(
                    async move {
                        let result = if album { music.album(&id).await } else { music.artist(&id).await };
                        (id, result)
                    },
                    |(id, result)| Message::Collection(id, result),
                )
            }
            _ => {
                let urls = self.tracks_of(&List::Page(place.clone())).map(|t| t.iter().filter_map(|t| t.thumbnail.clone()).collect()).unwrap_or_default();
                let fetch = self.fetch(urls);
                if *place == Place::Favorites { Task::batch([fetch, self.freshen(miketune_core::sync::What::Favorites)]) } else { fetch }
            }
        }
    }

    /// The pictures of the Home and the library, and the playlists' mosaics.
    fn library_images(&mut self) -> Task<Message> {
        let urls = self.home_images();
        Task::batch([self.fetch(urls), self.playlist_mosaics()])
    }

    /// Looks for the playlists' mosaics on disk (each one once): `Mosaic(key, None)` when it isn't there.
    fn playlist_mosaics(&mut self) -> Task<Message> {
        let keys: Vec<String> = self.library.playlists.iter().map(|p| home::thumbs(&p.items)).filter(|u| u.len() == 4).map(|u| mosaic::key(&u)).collect();
        let fresh: Vec<String> = keys.into_iter().filter(|k| self.mosaics_asked.insert(k.clone())).collect();
        Task::batch(fresh.into_iter().map(|key| {
            Task::perform(
                async move {
                    let bytes = tokio::task::spawn_blocking({
                        let key = key.clone();
                        move || mosaic::load(&key)
                    })
                    .await
                    .ok()
                    .flatten();
                    (key, bytes)
                },
                |(key, bytes)| Message::Mosaic(key, bytes),
            )
        }))
    }

    /// Makes the mosaics whose 4 pictures are all here.
    fn compose_mosaics(&mut self) -> Task<Message> {
        let ready: Vec<String> = self
            .to_compose
            .iter()
            .filter(|(_, urls)| urls.iter().all(|u| matches!(self.thumbnails.get(u), Some(image::Handle::Bytes(..)))))
            .map(|(key, _)| key.clone())
            .collect();
        Task::batch(ready.into_iter().filter_map(|key| {
            let urls = self.to_compose.remove(&key)?;
            let cells: Vec<Vec<u8>> = urls
                .iter()
                .filter_map(|u| match self.thumbnails.get(u) {
                    Some(image::Handle::Bytes(_, bytes)) => Some(bytes.to_vec()),
                    _ => None,
                })
                .collect();
            Some(Task::perform(
                async move {
                    let bytes = tokio::task::spawn_blocking({
                        let key = key.clone();
                        move || mosaic::compose(&key, &cells)
                    })
                    .await
                    .ok()
                    .flatten();
                    (key, bytes)
                },
                // A picture that can't be read: the mosaic stays drawn from its 4 pictures
                |(key, bytes)| match bytes {
                    Some(bytes) => Message::Mosaic(key, Some(bytes)),
                    None => Message::Tick,
                },
            ))
        }))
    }

    /// The pictures of the Home and the library: favorites, playlists (their first one: the mosaic is apart),
    /// recently played, saved albums and artists.
    fn home_images(&self) -> Vec<String> {
        let library = &self.library;
        let mut urls: Vec<String> = library.favorites.iter().chain(library.recent.iter()).filter_map(|t| t.thumbnail.clone()).collect();
        urls.extend(library.playlists.iter().filter_map(|p| home::thumbs(&p.items).first().map(|u| u.to_string())));
        urls.extend(library.albums.iter().filter_map(|a| a.thumbnail.as_deref()).map(home::card_size));
        urls.extend(library.artists.iter().filter_map(|a| a.avatar.clone()));
        urls
    }

    /// The albums or artists of the search, when their tab is open and they weren't asked yet.
    fn search_kind(&self) -> Task<Message> {
        let (Some(music), asked) = (self.music.clone(), self.asked.clone()) else { return Task::none() };
        match self.kind {
            _ if asked.is_empty() => Task::none(),
            Kind::Albums if self.found_albums.is_none() => Task::perform(async move { (asked.clone(), music.search_albums(&asked).await) }, |(q, r)| Message::FoundAlbums(q, r)),
            Kind::Artists if self.found_artists.is_none() => Task::perform(async move { (asked.clone(), music.search_artists(&asked).await) }, |(q, r)| Message::FoundArtists(q, r)),
            _ => Task::none(),
        }
    }

    /// The live radios of the Home's mood, once a session.
    fn load_lives(&mut self) -> Task<Message> {
        if self.lives.contains_key(&self.mood) {
            return Task::none();
        }
        let Some(music) = self.music.clone() else { return Task::none() };
        let Some((_, query)) = miketune_core::music::MOODS.iter().find(|(id, _)| *id == self.mood) else { return Task::none() };
        self.lives.insert(self.mood.clone(), None);
        let mood = self.mood.clone();
        Task::perform(async move { music.lives(query).await }, move |r| Message::Lives(mood.clone(), r))
    }

    /// Asks for "For you" again when its seeds changed (one request at a time).
    fn suggest(&mut self) -> Task<Message> {
        let seeds = foryou::seeds(&self.library.recent, &self.library.favorites);
        let key = foryou::key(&seeds);
        let Some(music) = self.music.clone() else { return Task::none() };
        if self.suggesting || seeds.is_empty() || self.suggested_for.as_deref() == Some(key.as_str()) {
            return Task::none();
        }
        self.suggesting = true;
        let library = &self.library;
        let known: HashSet<String> =
            library.favorites.iter().chain(library.recent.iter()).chain(library.playlists.iter().flat_map(|p| p.items.iter())).map(|t| t.id.clone()).collect();
        let loved: Vec<Track> = library.playlists.iter().flat_map(|p| p.items.iter()).chain(library.favorites.iter()).cloned().collect();
        let recent: HashSet<String> = library.recent.iter().map(|t| t.id.clone()).collect();
        Task::perform(async move { foryou::suggest(&music, seeds, known, loved, recent).await }, move |s| Message::Suggested(key.clone(), s))
    }

    /// The next song: by the button, or because one ended (then "repeat one" plays it again). Shuffle picks any
    /// other song of the queue; at the end, "repeat all" goes back to the first.
    fn advance(&mut self, ended: bool) -> Task<Message> {
        let Some(i) = self.index else { return Task::none() };
        if self.following() {
            return self.skip_there(true);
        }
        if ended && self.repeat == Repeat::One {
            if let Some(player) = &mut self.player {
                player.seek(0.0);
                player.set_playing(true);
            }
            return Task::none();
        }
        // The one picked ahead (its stream may be ready), if it's still there
        if let Some((next, id)) = self.next_pick.take()
            && self.queue.get(next).is_some_and(|t| t.id == id)
            && next != i
        {
            return self.start(next);
        }
        match self.pick_after(i) {
            Some(next) => self.start(next),
            None => Task::none(),
        }
    }

    fn subscription(&self) -> Subscription<Message> {
        Subscription::batch([
            // Faster while synced lyrics show: their line changes on time; and while a song gets ready, to start it at once
            iced::time::every(Duration::from_millis(if self.loading { 50 } else if self.player_open && self.panel == Panel::Lyrics { 100 } else { 250 })).map(|_| Message::Tick),
            iced::window::events().map(|(id, event)| Message::Window(id, event)),
            iced::keyboard::listen().map(Message::Key),
            // The mouse's "back" button
            iced::event::listen_with(|event, _, _| match event {
                iced::Event::Mouse(iced::mouse::Event::ButtonPressed(iced::mouse::Button::Back)) => Some(Message::Back),
                _ => None,
            }),
            // Every frame of the screen, only while something moves
            if self.motion.moving() { iced::window::frames().map(Message::Animate) } else { Subscription::none() },
            Subscription::run(mpris::events).map(Message::Mpris),
            // The account: what changed here is sent a little after, and all of it is read again now and then
            iced::time::every(Duration::from_secs(2)).map(|_| Message::Account(account::Event::Tick)),
            // …and at once when another device on the network says it changed something
            Subscription::run(account::nearby).map(Message::Account),
        ])
    }

    fn view(&self) -> Element<'_, Message> {
        let radius = if self.maximized { 0.0 } else { frame::RADIUS };
        let rounded = iced::Border { radius: iced::border::bottom(radius), ..iced::Border::default() };
        // The open player slides up from the player bar, and back down
        let up = motion::at(&self.motion.player, self.motion.now);
        let body: Element<'_, Message> = if self.player_open && up >= 1.0 {
            self.full_player(rounded)
        } else {
            // A plain dark background (the cover's colors stay in the player bar and the open player)
            let background = container(space()).width(Length::Fill).height(Length::Fill).style(move |_| container::Style {
                background: Some(iced::Background::Color(style::NUIT)),
                border: rounded,
                ..container::Style::default()
            });
            let page = motion::rise(self.page(), motion::at(&self.motion.page, self.motion.now), 18.0);
            let layout = column![row![self.sidebar(), page].spacing(8).height(Length::Fill), self.player_bar()].spacing(12).padding(12);
            let main = stack![background, layout];
            if up > 0.0 { main.push(motion::slide_up(self.full_player(rounded), up)).into() } else { main.into() }
        };
        let window = column![self.frame.header("MikeTune", self.focused, self.maximized, Message::Frame), body];
        let mut layers = stack![window];
        if let Some(error) = &self.error {
            layers = layers.push(widgets::toast(error));
        }
        // The centered window grows in over a veil that darkens; once closed, the veil fades out
        let shown = self.motion.sheet.interpolate(0.0f32, 1.0, self.motion.now);
        if let Some(sheet) = &self.sheet {
            layers = layers.push(self.sheet(sheet, shown));
        } else if self.motion.closing && shown > 0.0 {
            layers = layers.push(container(space()).width(Length::Fill).height(Length::Fill).style(style::filled(iced::Color::from_rgba(0.0, 0.0, 0.0, 0.45 * shown), 0.0)));
        }
        layers = layers.push(self.frame.outline(self.maximized));
        if !self.maximized {
            layers = layers.push(frame::edges(Message::Frame));
        }
        layers.into()
    }
}

/// A list's name as a folder name (no slashes, not hidden).
fn export_folder_name(name: &str) -> String {
    let clean: String = name.chars().map(|c| if matches!(c, '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|') || c.is_control() { '_' } else { c }).collect();
    let clean = clean.trim().trim_start_matches('.').to_string();
    if clean.is_empty() { "MikeTune".into() } else { clean }
}

/// A second press of "previous" within this time goes to the song before.
const PREVIOUS_AGAIN: Duration = Duration::from_secs(4);

/// The search field (Ctrl+F focuses it).
pub const SEARCH: &str = "search";

/// A number from 0 to `n - 1` (shuffle), from the clock's nanoseconds.
fn random(n: usize) -> usize {
    let nanos = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.subsec_nanos()).unwrap_or(0);
    nanos as usize % n.max(1)
}

/// 3:07, 1:02:45.
fn clock(seconds: f64) -> String {
    let s = seconds.max(0.0) as u64;
    if s >= 3600 { format!("{}:{:02}:{:02}", s / 3600, s / 60 % 60, s % 60) } else { format!("{}:{:02}", s / 60, s % 60) }
}
