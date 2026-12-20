//! MPRIS: the desktop's media controls (GNOME's media panel, media keys, headset buttons) see and drive MikeTune.
//!
//! The D-Bus server (`mpris-server`, not `Send`) lives on its own thread. The app sends it a snapshot of what
//! plays on each tick; the thread only tells D-Bus what changed. Commands from the desktop come back to the
//! app as a subscription.

use std::time::Instant;

use iced::futures::SinkExt;
use iced::futures::Stream;
use mpris_server::{LoopStatus, Metadata, PlaybackStatus, Player, Time, TrackId};

use crate::Repeat;
use tokio::sync::mpsc;

/// The bus name ends with this: `org.mpris.MediaPlayer2.MikeTune` (the Flatpak owns it by name).
const BUS_SUFFIX: &str = "MikeTune";

#[derive(Debug, Clone)]
pub enum Event {
    /// The server runs: where to send the snapshots.
    Ready(Link),
    Command(Command),
}

#[derive(Debug, Clone, Copy)]
pub enum Command {
    Play,
    Pause,
    PlayPause,
    Stop,
    Next,
    Previous,
    /// Moves by this many seconds.
    Seek(f64),
    /// Goes to this second.
    SetPosition(f64),
    Volume(f64),
    Shuffle(bool),
    Loop(Repeat),
    Raise,
    Quit,
}

/// What plays, as the desktop shows it.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Snapshot {
    /// Changes with each song started (the D-Bus track id is made from it).
    pub key: u64,
    pub title: Option<String>,
    pub artist: Option<String>,
    pub album: Option<String>,
    pub art: Option<String>,
    /// Seconds; 0 when not known yet.
    pub length: f64,
    pub playing: bool,
    pub position: f64,
    pub volume: f64,
    pub shuffle: bool,
    pub repeat: Repeat,
}

#[derive(Debug, Clone)]
pub struct Link(mpsc::UnboundedSender<Snapshot>);

impl Link {
    pub fn send(&self, snapshot: Snapshot) {
        let _ = self.0.send(snapshot);
    }
}

/// The subscription's stream: starts the server, then yields the desktop's commands.
pub fn events() -> impl Stream<Item = Event> {
    iced::stream::channel(32, async |mut output| {
        let (commands_tx, mut commands) = mpsc::unbounded_channel();
        let (snapshots_tx, snapshots) = mpsc::unbounded_channel();
        let started = std::thread::Builder::new().name("mpris".into()).spawn(move || serve(commands_tx, snapshots));
        if started.is_err() {
            return;
        }
        let _ = output.send(Event::Ready(Link(snapshots_tx))).await;
        while let Some(command) = commands.recv().await {
            if output.send(Event::Command(command)).await.is_err() {
                break;
            }
        }
    })
}

fn serve(commands: mpsc::UnboundedSender<Command>, mut snapshots: mpsc::UnboundedReceiver<Snapshot>) {
    let Ok(runtime) = tokio::runtime::Builder::new_current_thread().enable_all().build() else { return };
    let local = tokio::task::LocalSet::new();
    local.block_on(&runtime, async move {
        let player = match Player::builder(BUS_SUFFIX)
            .identity("MikeTune")
            .desktop_entry("app.mikeneko.MikeTune")
            .can_raise(true)
            .can_quit(true)
            .can_play(true)
            .can_pause(true)
            .can_go_next(true)
            .can_go_previous(true)
            .can_seek(true)
            .can_control(true)
            .build()
            .await
        {
            Ok(player) => player,
            Err(e) => {
                eprintln!("MPRIS unavailable: {e}");
                return;
            }
        };
        let on = |command: Command| {
            let commands = commands.clone();
            move |_: &Player| {
                let _ = commands.send(command);
            }
        };
        player.connect_play(on(Command::Play));
        player.connect_pause(on(Command::Pause));
        player.connect_play_pause(on(Command::PlayPause));
        player.connect_stop(on(Command::Stop));
        player.connect_next(on(Command::Next));
        player.connect_previous(on(Command::Previous));
        player.connect_raise(on(Command::Raise));
        player.connect_quit(on(Command::Quit));
        let tx = commands.clone();
        player.connect_seek(move |_, offset| {
            let _ = tx.send(Command::Seek(offset.as_micros() as f64 / 1e6));
        });
        let tx = commands.clone();
        player.connect_set_position(move |_, _, at| {
            let _ = tx.send(Command::SetPosition(at.as_micros() as f64 / 1e6));
        });
        let tx = commands.clone();
        player.connect_set_volume(move |_, volume| {
            let _ = tx.send(Command::Volume(volume.clamp(0.0, 1.0)));
        });
        let tx = commands.clone();
        player.connect_set_shuffle(move |_, shuffle| {
            let _ = tx.send(Command::Shuffle(shuffle));
        });
        let tx = commands;
        player.connect_set_loop_status(move |_, status| {
            let repeat = match status {
                LoopStatus::None => Repeat::Off,
                LoopStatus::Track => Repeat::One,
                LoopStatus::Playlist => Repeat::All,
            };
            let _ = tx.send(Command::Loop(repeat));
        });
        tokio::task::spawn_local(player.run());

        let mut last = Snapshot::default();
        let mut last_time = Instant::now();
        while let Some(now) = snapshots.recv().await {
            let same_track = (now.key, &now.title, now.length) == (last.key, &last.title, last.length);
            if !same_track {
                let _ = player.set_metadata(metadata(&now)).await;
            }
            if now.playing != last.playing || now.title.is_some() != last.title.is_some() {
                let status = match (&now.title, now.playing) {
                    (None, _) => PlaybackStatus::Stopped,
                    (_, true) => PlaybackStatus::Playing,
                    (_, false) => PlaybackStatus::Paused,
                };
                let _ = player.set_playback_status(status).await;
            }
            if now.shuffle != last.shuffle {
                let _ = player.set_shuffle(now.shuffle).await;
            }
            if now.repeat != last.repeat {
                let status = match now.repeat {
                    Repeat::Off => LoopStatus::None,
                    Repeat::One => LoopStatus::Track,
                    Repeat::All => LoopStatus::Playlist,
                };
                let _ = player.set_loop_status(status).await;
            }
            if now.volume != last.volume {
                let _ = player.set_volume(now.volume).await;
            }
            let at = Time::from_micros((now.position * 1e6) as i64);
            player.set_position(at);
            // A jump the clock doesn't explain is a seek: tell the desktop so its progress bar follows
            let expected = last.position + if last.playing { last_time.elapsed().as_secs_f64() } else { 0.0 };
            if same_track && (now.position - expected).abs() > 1.5 {
                let _ = player.seeked(at).await;
            }
            last = now;
            last_time = Instant::now();
        }
    });
}

fn metadata(now: &Snapshot) -> Metadata {
    let mut metadata = Metadata::new();
    if now.title.is_none() {
        return metadata;
    }
    metadata.set_trackid(TrackId::try_from(format!("/app/mikeneko/MikeTune/track/{}", now.key)).ok());
    metadata.set_title(now.title.clone());
    metadata.set_artist(now.artist.clone().map(|a| [a]));
    metadata.set_album(now.album.clone());
    metadata.set_art_url(now.art.clone());
    if now.length > 0.0 {
        metadata.set_length(Some(Time::from_micros((now.length * 1e6) as i64)));
    }
    metadata
}
