//! MikeTune for Linux: iced (wgpu → Vulkan, native Wayland) over the Rust engine (`miketune-core`).
//! The Android app's wide layout (tablets, computer): the sidebar, the player bar, and the open player in full
//! window; in frosted glass over the blurred cover of the playing song.

mod backdrop;
mod bar;
mod frame;
mod i18n;
mod icons;
mod mpris;
mod pages;
mod player;
mod style;
mod widgets;

use std::collections::HashMap;
use std::time::Duration;

use iced::widget::{column, container, image, row, space, stack};
use iced::{Element, Length, Size, Subscription, Task, Theme};
use miketune_core::{Music, Player, PlayerEvent, Stream, Track};

use style::TEXTE;

fn main() -> iced::Result {
    let mut app = iced::application(App::new, App::update, App::view)
        .title("MikeTune")
        .subscription(App::subscription)
        .theme(|_: &App| Theme::Dark)
        // A see-through window background: what's outside the rounded corners stays transparent
        .style(|_: &App, _: &Theme| iced::theme::Style { background_color: iced::Color::TRANSPARENT, text_color: TEXTE })
        .default_font(style::REGULAR)
        .window(iced::window::Settings {
            size: Size::new(1280.0, 800.0),
            min_size: Some(Size::new(900.0, 560.0)),
            // The app draws its own frame in the GTK theme's colors (see frame.rs); transparent for the round corners
            decorations: false,
            transparent: true,
            // The Wayland app id: the desktop matches it with app.mikeneko.MikeTune.desktop (name, icon in the dock)
            platform_specific: iced::window::settings::PlatformSpecific { application_id: "app.mikeneko.MikeTune".into(), ..Default::default() },
            ..iced::window::Settings::default()
        })
        .antialiasing(true);
    for font in style::FONTS {
        app = app.font(font);
    }
    app.run()
}

/// Where the sidebar leads (its tabs, then the favorites and playlists below them).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Place {
    Home,
    Search,
    Library,
    Account,
    Favorites,
}

/// What the right side of the open player shows.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Panel {
    Lyrics,
    Queue,
    About,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Repeat {
    Off,
    All,
    One,
}

struct App {
    music: Option<Music>,
    player: Option<Player>,
    /// The last problem, shown under the search bar.
    error: Option<String>,
    place: Place,
    /// The player open in full window, and what its right side shows.
    player_open: bool,
    panel: Panel,
    query: String,
    searching: bool,
    /// Whether a search was done (to tell "no results" from "nothing searched yet").
    searched: bool,
    results: Vec<Track>,
    /// What plays: the results list it was started from, and the place in it.
    queue: Vec<Track>,
    index: Option<usize>,
    shuffle: bool,
    repeat: Repeat,
    /// Waiting for the stream of the current song (yt-dlp, then the server's few seconds).
    loading: bool,
    /// Counts the songs asked for: a late stream of an older request is dropped.
    request: u64,
    position: f64,
    duration: f64,
    /// While the progress bar is dragged: where it is (the seek happens on release).
    dragging: Option<f64>,
    volume: f32,
    /// The level the speaker button gives back after muting.
    unmuted: f32,
    thumbnails: HashMap<String, image::Handle>,
    /// The playing song's cover, its blurred copy and its color.
    art: Option<backdrop::Art>,
    frame: frame::Look,
    window: Option<iced::window::Id>,
    focused: bool,
    maximized: bool,
    /// Where the desktop's media controls get what plays (once their server runs).
    mpris: Option<mpris::Link>,
}

#[derive(Debug, Clone)]
enum Message {
    Go(Place),
    OpenPlayer(Option<Panel>),
    ClosePlayer,
    Panel(Panel),
    Query(String),
    Search,
    Results(Result<Vec<Track>, String>),
    Thumbnail(String, Result<Vec<u8>, String>),
    Backdrop(u64, Result<Vec<u8>, String>),
    /// A song of the search results (they become the queue).
    Play(usize),
    /// A song of the queue.
    Jump(usize),
    Stream(u64, Result<Stream, String>),
    Toggle,
    Next,
    Previous,
    Shuffle,
    Repeat,
    Drag(f64),
    Release,
    Volume(f32),
    Mute,
    Tick,
    Key(iced::keyboard::Event),
    Frame(frame::Action),
    Window(iced::window::Id, iced::window::Event),
    Maximized(bool),
    Mpris(mpris::Event),
}

impl App {
    fn new() -> (Self, Task<Message>) {
        let mut error = None;
        let music = Music::new().map_err(|e| error = Some(e)).ok();
        let player = Player::new().map_err(|e| error = Some(e)).ok();
        let app = App {
            music,
            player,
            error,
            place: Place::Search,
            player_open: false,
            panel: Panel::Queue,
            query: String::new(),
            searching: false,
            searched: false,
            results: Vec::new(),
            queue: Vec::new(),
            index: None,
            shuffle: false,
            repeat: Repeat::Off,
            loading: false,
            request: 0,
            position: 0.0,
            duration: 0.0,
            dragging: None,
            volume: 0.8,
            unmuted: 0.8,
            thumbnails: HashMap::new(),
            art: None,
            frame: frame::Look::load(),
            window: None,
            focused: true,
            maximized: false,
            mpris: None,
        };
        if let Some(player) = &app.player {
            player.set_volume(app.volume as f64);
        }
        (app, Task::none())
    }

    fn current(&self) -> Option<&Track> {
        self.index.and_then(|i| self.queue.get(i))
    }

    fn playing(&self) -> bool {
        self.current().is_some() && self.player.as_ref().is_some_and(|p| p.is_playing())
    }

    /// The playing song's color (a warm dark one without a cover).
    fn cover_color(&self) -> iced::Color {
        self.art.as_ref().map(|a| a.color).unwrap_or(style::ROUX_NUIT)
    }

    fn update(&mut self, message: Message) -> Task<Message> {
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
                    frame::Action::Control(frame::Control::Close) => iced::exit(),
                };
            }
            Message::Window(id, event) => {
                self.window = Some(id);
                match event {
                    iced::window::Event::Focused => self.focused = true,
                    iced::window::Event::Unfocused => self.focused = false,
                    iced::window::Event::Resized(_) => return iced::window::is_maximized(id).map(Message::Maximized),
                    _ => {}
                }
            }
            Message::Maximized(maximized) => self.maximized = maximized,
            Message::Mpris(mpris::Event::Ready(link)) => self.mpris = Some(link),
            Message::Mpris(mpris::Event::Command(command)) => {
                use mpris::Command;
                match command {
                    Command::PlayPause => return self.update(Message::Toggle),
                    Command::Next => return self.update(Message::Next),
                    Command::Previous => return self.update(Message::Previous),
                    Command::Volume(volume) => return self.update(Message::Volume(volume as f32)),
                    Command::Raise => return self.window.map(iced::window::gain_focus).unwrap_or_else(Task::none),
                    Command::Quit => return iced::exit(),
                    Command::Play | Command::Pause | Command::Stop => {
                        if let Some(player) = &mut self.player {
                            player.set_playing(matches!(command, Command::Play));
                        }
                    }
                    Command::Seek(by) => self.seek_to(self.position + by),
                    Command::SetPosition(at) => self.seek_to(at),
                }
            }
            Message::Query(query) => self.query = query,
            Message::Search => {
                let query = self.query.trim().to_string();
                let Some(music) = self.music.clone() else { return Task::none() };
                if query.is_empty() {
                    return Task::none();
                }
                self.searching = true;
                self.error = None;
                return Task::perform(async move { music.search(&query).await }, Message::Results);
            }
            Message::Results(result) => {
                self.searching = false;
                self.searched = true;
                match result {
                    Ok(tracks) => {
                        self.results = tracks;
                        return self.load_thumbnails();
                    }
                    Err(e) => self.error = Some(e),
                }
            }
            Message::Thumbnail(url, Ok(bytes)) => {
                self.thumbnails.insert(url, image::Handle::from_bytes(bytes));
            }
            Message::Thumbnail(_, Err(_)) => {}
            Message::Backdrop(request, Ok(bytes)) if request == self.request => {
                self.art = backdrop::art(&bytes);
            }
            Message::Backdrop(..) => {}
            Message::Play(i) => {
                self.queue = self.results.clone();
                return self.start(i);
            }
            Message::Jump(i) => return self.start(i),
            Message::Go(place) => self.place = place,
            Message::OpenPlayer(panel) => {
                if let Some(panel) = panel {
                    self.panel = panel;
                }
                self.player_open = true;
            }
            Message::ClosePlayer => self.player_open = false,
            Message::Panel(panel) => self.panel = panel,
            Message::Shuffle => self.shuffle = !self.shuffle,
            Message::Repeat => {
                self.repeat = match self.repeat {
                    Repeat::Off => Repeat::All,
                    Repeat::All => Repeat::One,
                    Repeat::One => Repeat::Off,
                }
            }
            Message::Mute => {
                // The speaker cuts the sound, and gives back the level it had
                let volume = if self.volume > 0.0 {
                    self.unmuted = self.volume;
                    0.0
                } else if self.unmuted > 0.0 {
                    self.unmuted
                } else {
                    0.5
                };
                return self.update(Message::Volume(volume));
            }
            Message::Key(iced::keyboard::Event::KeyPressed { key: iced::keyboard::Key::Named(iced::keyboard::key::Named::Escape), .. }) => {
                self.player_open = false;
            }
            Message::Key(_) => {}
            Message::Stream(request, result) if request == self.request => match result {
                Ok(stream) => {
                    if let Some(player) = &mut self.player {
                        player.load(stream);
                    }
                }
                Err(e) => {
                    self.loading = false;
                    self.error = Some(e);
                }
            },
            Message::Stream(..) => {}
            Message::Toggle => {
                if let Some(player) = &mut self.player {
                    player.toggle();
                }
            }
            Message::Next => return self.advance(false),
            Message::Previous => {
                // Back to the start of the song after a few seconds, else the song before
                match self.index {
                    Some(i) if self.position < 4.0 && i > 0 => return self.start(i - 1),
                    Some(_) => {
                        if let Some(player) = &self.player {
                            player.seek(0.0);
                        }
                    }
                    None => {}
                }
            }
            Message::Drag(at) => self.dragging = Some(at),
            Message::Release => {
                if let (Some(at), Some(player)) = (self.dragging.take(), &self.player) {
                    player.seek(at);
                    self.position = at;
                }
            }
            Message::Volume(volume) => {
                self.volume = volume;
                if let Some(player) = &self.player {
                    player.set_volume(volume as f64);
                }
            }
            Message::Tick => {
                if self.frame.stale() {
                    self.frame = frame::Look::load();
                }
                let Some(player) = &mut self.player else { return Task::none() };
                let events = player.poll();
                self.position = player.position();
                if let Some(duration) = player.duration() {
                    self.duration = duration;
                }
                if self.loading && self.position > 0.0 {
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
                        playing: player.is_playing(),
                        position: self.position,
                        volume: self.volume as f64,
                    });
                }
                for event in events {
                    match event {
                        PlayerEvent::Ended => return self.advance(true),
                        PlayerEvent::Error(e) => {
                            self.loading = false;
                            self.error = Some(e);
                        }
                    }
                }
            }
        }
        Task::none()
    }

    fn seek_to(&mut self, at: f64) {
        let end = if self.duration > 0.0 { self.duration } else { f64::MAX };
        if let Some(player) = &self.player {
            self.position = at.clamp(0.0, end);
            player.seek(self.position);
        }
    }

    /// Plays the song at `i` of the queue: its stream, and its cover for the backdrop.
    fn start(&mut self, i: usize) -> Task<Message> {
        let (Some(music), Some(track)) = (self.music.clone(), self.queue.get(i).cloned()) else { return Task::none() };
        self.index = Some(i);
        self.request += 1;
        self.loading = true;
        self.error = None;
        self.position = 0.0;
        self.duration = track.duration.unwrap_or(0) as f64;
        if let Some(player) = &mut self.player {
            player.stop();
        }
        let request = self.request;
        let id = track.id.clone();
        let stream_music = music.clone();
        let stream = Task::perform(async move { stream_music.stream(&id).await }, move |r| Message::Stream(request, r));
        let cover = match track.cover.or(track.thumbnail) {
            Some(url) => Task::perform(async move { music.image(&url).await }, move |r| Message::Backdrop(request, r)),
            None => Task::none(),
        };
        Task::batch([stream, cover])
    }

    fn load_thumbnails(&self) -> Task<Message> {
        let Some(music) = self.music.clone() else { return Task::none() };
        Task::batch(
            self.results
                .iter()
                .filter_map(|t| t.thumbnail.clone())
                .filter(|url| !self.thumbnails.contains_key(url))
                .map(|url| {
                    let music = music.clone();
                    let key = url.clone();
                    Task::perform(async move { music.image(&url).await }, move |r| Message::Thumbnail(key.clone(), r))
                }),
        )
    }

    /// The next song: by the button, or because one ended (then "repeat one" plays it again). Shuffle picks any
    /// other song of the queue; at the end, "repeat all" goes back to the first.
    fn advance(&mut self, ended: bool) -> Task<Message> {
        let Some(i) = self.index else { return Task::none() };
        if ended && self.repeat == Repeat::One {
            if let Some(player) = &mut self.player {
                player.seek(0.0);
                player.set_playing(true);
            }
            return Task::none();
        }
        let n = self.queue.len();
        let next = if self.shuffle && n > 1 {
            let nanos = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.subsec_nanos()).unwrap_or(0);
            (i + 1 + nanos as usize % (n - 1)) % n
        } else if i + 1 < n {
            i + 1
        } else if self.repeat == Repeat::All {
            0
        } else {
            return Task::none();
        };
        self.start(next)
    }

    fn subscription(&self) -> Subscription<Message> {
        Subscription::batch([
            iced::time::every(Duration::from_millis(250)).map(|_| Message::Tick),
            iced::window::events().map(|(id, event)| Message::Window(id, event)),
            iced::keyboard::listen().map(Message::Key),
            Subscription::run(mpris::events).map(Message::Mpris),
        ])
    }

    fn view(&self) -> Element<'_, Message> {
        let radius = if self.maximized { 0.0 } else { frame::RADIUS };
        let rounded = iced::Border { radius: iced::border::bottom(radius), ..iced::Border::default() };
        let body: Element<'_, Message> = if self.player_open {
            self.full_player(rounded)
        } else {
            // The backdrop: the blurred cover, or a warm gradient before any song
            let backdrop: Element<'_, Message> = match &self.art {
                Some(art) => image(art.blurred.clone())
                    .width(Length::Fill)
                    .height(Length::Fill)
                    .content_fit(iced::ContentFit::Cover)
                    .border_radius(iced::border::bottom(radius))
                    .into(),
                None => container(space()).width(Length::Fill).height(Length::Fill).style(move |_| container::Style {
                    background: Some(iced::Background::Gradient(
                        iced::gradient::Linear::new(iced::Radians(2.4))
                            .add_stop(0.0, style::ROUX_NUIT)
                            .add_stop(0.55, style::NUIT)
                            .add_stop(1.0, iced::Color::from_rgb8(0x26, 0x24, 0x23))
                            .into(),
                    )),
                    border: rounded,
                    ..container::Style::default()
                }).into(),
            };
            let veil = container(space()).width(Length::Fill).height(Length::Fill).style(move |theme| container::Style { border: rounded, ..style::veil(theme) });
            let layout = column![row![self.sidebar(), self.page()].spacing(8).height(Length::Fill), self.player_bar()].spacing(12).padding(12);
            stack![backdrop, veil, layout].into()
        };
        let window = column![self.frame.header("MikeTune", self.focused, self.maximized, Message::Frame), body];
        let mut layers = stack![window, self.frame.outline(self.maximized)];
        if !self.maximized {
            layers = layers.push(frame::edges(Message::Frame));
        }
        layers.into()
    }
}

/// 3:07, 1:02:45.
fn clock(seconds: f64) -> String {
    let s = seconds.max(0.0) as u64;
    if s >= 3600 { format!("{}:{:02}:{:02}", s / 3600, s / 60 % 60, s % 60) } else { format!("{}:{:02}", s / 60, s % 60) }
}
