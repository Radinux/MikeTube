//! MikeTune for Linux: iced (wgpu → Vulkan, native Wayland) over the Rust engine (`miketune-core`).
//! First step: search, a queue from the results, and the player bar, in frosted glass.

mod backdrop;
mod frame;
mod i18n;
mod icons;
mod mpris;
mod style;

use std::collections::HashMap;
use std::time::Duration;

use iced::widget::{button, column, container, image, row, scrollable, slider, space, stack, svg, text, text_input};
use iced::{Alignment, Element, Length, Size, Subscription, Task, Theme};
use miketune_core::{Music, Player, PlayerEvent, Stream, Track};

use style::{GRIS, TEXTE};

fn main() -> iced::Result {
    iced::application(App::new, App::update, App::view)
        .title("MikeTune")
        .subscription(App::subscription)
        .theme(|_: &App| Theme::Dark)
        // A see-through window background: what's outside the rounded corners stays transparent
        .style(|_: &App, _: &Theme| iced::theme::Style { background_color: iced::Color::TRANSPARENT, text_color: TEXTE })
        .window(iced::window::Settings {
            size: Size::new(1120.0, 740.0),
            min_size: Some(Size::new(720.0, 480.0)),
            // The app draws its own frame in the GTK theme's colors (see frame.rs); transparent for the round corners
            decorations: false,
            transparent: true,
            // The Wayland app id: the desktop matches it with app.mikeneko.MikeTune.desktop (name, icon in the dock)
            platform_specific: iced::window::settings::PlatformSpecific { application_id: "app.mikeneko.MikeTune".into(), ..Default::default() },
            ..iced::window::Settings::default()
        })
        .antialiasing(true)
        .run()
}

struct App {
    music: Option<Music>,
    player: Option<Player>,
    /// The last problem, shown under the search bar.
    error: Option<String>,
    query: String,
    searching: bool,
    /// Whether a search was done (to tell "no results" from "nothing searched yet").
    searched: bool,
    results: Vec<Track>,
    /// What plays: the results list it was started from, and the place in it.
    queue: Vec<Track>,
    index: Option<usize>,
    /// Waiting for the stream of the current song (yt-dlp, then the server's few seconds).
    loading: bool,
    /// Counts the songs asked for: a late stream of an older request is dropped.
    request: u64,
    position: f64,
    duration: f64,
    /// While the progress bar is dragged: where it is (the seek happens on release).
    dragging: Option<f64>,
    volume: f32,
    thumbnails: HashMap<String, image::Handle>,
    backdrop: Option<image::Handle>,
    frame: frame::Look,
    window: Option<iced::window::Id>,
    focused: bool,
    maximized: bool,
    /// Where the desktop's media controls get what plays (once their server runs).
    mpris: Option<mpris::Link>,
}

#[derive(Debug, Clone)]
enum Message {
    Query(String),
    Search,
    Results(Result<Vec<Track>, String>),
    Thumbnail(String, Result<Vec<u8>, String>),
    Backdrop(u64, Result<Vec<u8>, String>),
    Play(usize),
    Stream(u64, Result<Stream, String>),
    Toggle,
    Next,
    Previous,
    Drag(f64),
    Release,
    Volume(f32),
    Tick,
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
            query: String::new(),
            searching: false,
            searched: false,
            results: Vec::new(),
            queue: Vec::new(),
            index: None,
            loading: false,
            request: 0,
            position: 0.0,
            duration: 0.0,
            dragging: None,
            volume: 0.8,
            thumbnails: HashMap::new(),
            backdrop: None,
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
                self.backdrop = backdrop::blurred(&bytes);
            }
            Message::Backdrop(..) => {}
            Message::Play(i) => {
                self.queue = self.results.clone();
                return self.start(i);
            }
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
            Message::Next => {
                if let Some(i) = self.index.filter(|i| i + 1 < self.queue.len()) {
                    return self.start(i + 1);
                }
            }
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
                        PlayerEvent::Ended => return self.update(Message::Next),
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

    fn subscription(&self) -> Subscription<Message> {
        Subscription::batch([
            iced::time::every(Duration::from_millis(250)).map(|_| Message::Tick),
            iced::window::events().map(|(id, event)| Message::Window(id, event)),
            Subscription::run(mpris::events).map(Message::Mpris),
        ])
    }

    fn view(&self) -> Element<'_, Message> {
        let radius = if self.maximized { 0.0 } else { frame::RADIUS };
        let content = column![self.search_bar(), self.results_panel(), self.player_bar()].spacing(16).padding(22);
        let backdrop: Element<'_, Message> = match &self.backdrop {
            Some(handle) => image(handle.clone())
                .width(Length::Fill)
                .height(Length::Fill)
                .content_fit(iced::ContentFit::Cover)
                .border_radius(iced::border::bottom(radius))
                .into(),
            None => container(space()).width(Length::Fill).height(Length::Fill).style(move |_| container::Style {
                background: Some(iced::Background::Gradient(
                    iced::gradient::Linear::new(iced::Radians(2.4))
                        .add_stop(0.0, iced::Color::from_rgb8(0x3A, 0x26, 0x18))
                        .add_stop(0.55, style::NUIT)
                        .add_stop(1.0, iced::Color::from_rgb8(0x26, 0x24, 0x23))
                        .into(),
                )),
                border: iced::Border { radius: iced::border::bottom(radius), ..iced::Border::default() },
                ..container::Style::default()
            }).into(),
        };
        let veil = container(space()).width(Length::Fill).height(Length::Fill).style(move |theme| container::Style {
            border: iced::Border { radius: iced::border::bottom(radius), ..iced::Border::default() },
            ..style::veil(theme)
        });
        let window = column![self.frame.header("MikeTune", self.focused, self.maximized, Message::Frame), stack![backdrop, veil, content]];
        let mut layers = stack![window, self.frame.outline(self.maximized)];
        if !self.maximized {
            layers = layers.push(frame::edges(Message::Frame));
        }
        layers.into()
    }

    fn search_bar(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let field = text_input(t.search, &self.query)
            .on_input(Message::Query)
            .on_submit(Message::Search)
            .size(17)
            .padding(4)
            .style(style::search);
        let mut bar = column![container(
            row![svg(icons::search()).width(20).height(20).style(|_, _| svg::Style { color: Some(GRIS) }), field]
                .spacing(12)
                .align_y(Alignment::Center),
        )
        .padding([12, 18])
        .style(style::glass(26.0))];
        if let Some(error) = &self.error {
            bar = bar.push(text(error.clone()).size(13).color(style::ROUX)).spacing(8);
        }
        bar.into()
    }

    fn results_panel(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let message = |s: &'static str| container(text(s).size(15).color(GRIS)).center(Length::Fill);
        let inner: Element<'_, Message> = if self.searching {
            message(t.searching).into()
        } else if self.results.is_empty() {
            message(if self.searched { t.no_results } else { t.empty }).into()
        } else {
            let playing_id = self.current().map(|c| c.id.as_str());
            let rows = self.results.iter().enumerate().map(|(i, track)| self.track_row(i, track, playing_id == Some(track.id.as_str())));
            scrollable(column(rows).spacing(2).padding([10, 14])).style(style::scrollbar).height(Length::Fill).into()
        };
        container(inner).width(Length::Fill).height(Length::Fill).style(style::glass(24.0)).into()
    }

    fn track_row<'a>(&'a self, i: usize, track: &'a Track, playing: bool) -> Element<'a, Message> {
        let subtitle = match &track.album {
            Some(album) => format!("{} · {}", track.artists, album),
            None => track.artists.clone(),
        };
        let line = row![
            self.cover(track.thumbnail.as_deref(), 46.0, 10.0),
            column![
                text(&track.title).size(15).color(if playing { style::ROUX } else { TEXTE }).wrapping(text::Wrapping::None),
                text(subtitle).size(13).color(GRIS).wrapping(text::Wrapping::None),
            ]
            .spacing(3)
            .width(Length::Fill),
            text(track.duration.map(|d| clock(d as f64)).unwrap_or_default()).size(13).color(GRIS),
        ]
        .spacing(14)
        .align_y(Alignment::Center);
        button(line).on_press(Message::Play(i)).padding([7, 10]).width(Length::Fill).style(style::row(playing)).into()
    }

    /// A rounded cover, or a music note on glass while it loads.
    fn cover(&self, url: Option<&str>, size: f32, radius: f32) -> Element<'_, Message> {
        match url.and_then(|u| self.thumbnails.get(u)) {
            Some(handle) => image(handle.clone()).width(size).height(size).content_fit(iced::ContentFit::Cover).border_radius(radius).into(),
            None => container(svg(icons::note()).width(size * 0.45).height(size * 0.45).style(|_, _| svg::Style { color: Some(GRIS) }))
                .center(size)
                .style(style::glass(radius))
                .into(),
        }
    }

    fn player_bar(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let current = self.current();
        let playing = self.player.as_ref().is_some_and(|p| p.is_playing());

        let (title, subtitle) = match current {
            Some(track) => (track.title.clone(), if self.loading { t.loading.to_string() } else { track.artists.clone() }),
            None => (t.nothing_playing.to_string(), String::new()),
        };
        let now = row![
            self.cover(current.and_then(|c| c.thumbnail.as_deref()), 58.0, 12.0),
            column![
                text(title).size(15).color(TEXTE).wrapping(text::Wrapping::None),
                text(subtitle).size(13).color(GRIS).wrapping(text::Wrapping::None),
            ]
            .spacing(3),
        ]
        .spacing(14)
        .align_y(Alignment::Center)
        .width(Length::FillPortion(3));

        let icon = |handle: svg::Handle, size: f32, primary: bool| {
            svg(handle).width(size).height(size).style(move |_, _| svg::Style { color: Some(if primary { style::ENCRE } else { TEXTE }) })
        };
        let controls = row![
            button(icon(icons::previous(), 22.0, false)).on_press(Message::Previous).padding(10).style(style::round(false)),
            button(icon(if playing { icons::pause() } else { icons::play() }, 26.0, true))
                .on_press_maybe(current.map(|_| Message::Toggle))
                .padding(14)
                .style(style::round(true)),
            button(icon(icons::next(), 22.0, false)).on_press(Message::Next).padding(10).style(style::round(false)),
        ]
        .spacing(14)
        .align_y(Alignment::Center);

        let at = self.dragging.unwrap_or(self.position);
        let length = self.duration.max(at).max(1.0);
        let progress = row![
            text(clock(at)).size(12).color(GRIS),
            slider(0.0..=length, at, Message::Drag).on_release(Message::Release).step(0.5).style(style::bar),
            text(clock(self.duration)).size(12).color(GRIS),
        ]
        .spacing(12)
        .align_y(Alignment::Center);
        let middle = column![controls, progress].spacing(8).align_x(Alignment::Center).width(Length::FillPortion(5));

        let volume = row![
            svg(icons::volume()).width(20).height(20).style(|_, _| svg::Style { color: Some(GRIS) }),
            slider(0.0..=1.0, self.volume, Message::Volume).step(0.01_f32).width(120).style(style::bar),
        ]
        .spacing(10)
        .align_y(Alignment::Center);
        let right = container(volume).align_right(Length::FillPortion(2));

        container(row![now, middle, right].spacing(24).align_y(Alignment::Center))
            .padding([14, 22])
            .width(Length::Fill)
            .style(style::glass(28.0))
            .into()
    }
}

/// 3:07, 1:02:45.
fn clock(seconds: f64) -> String {
    let s = seconds.max(0.0) as u64;
    if s >= 3600 { format!("{}:{:02}:{:02}", s / 3600, s / 60 % 60, s % 60) } else { format!("{}:{:02}", s / 60, s % 60) }
}
