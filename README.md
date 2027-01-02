<div align="center">

<img src="docs/miketune-logo.svg" width="120" alt="MikeTune icon: a calico record with a sleeping cat">
<img src="docs/miketube-logo.svg" width="120" alt="MikeTube icon: a calico play button with a sleeping cat">

# MikeTune & MikeTube 三毛猫

ฅ^•ﻌ•^ฅ **Two free YouTube apps for Android, made of liquid glass** ✧･ﾟ<br>
No ads · YouTube account optional · with cat ears (=^･ω･^=)

[![MikeTune](https://img.shields.io/github/v/release/Radinux/MikeTune?style=for-the-badge&color=E07A2E&label=MikeTune)](https://github.com/Radinux/MikeTune/releases/latest)
[![MikeTube](https://img.shields.io/github/v/release/Radinux/MikeTube?style=for-the-badge&color=8A8580&label=MikeTube)](https://github.com/Radinux/MikeTube/releases/latest)
![Android 8+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)
[![License GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-55504D?style=for-the-badge)](LICENSE)

### [🎧 Download MikeTune (music)](https://github.com/Radinux/MikeTune/releases/latest) · [📺 Download MikeTube (videos)](https://github.com/Radinux/MikeTube/releases/latest)

</div>

Formerly **Mikeneko** (until 3.11). Since 4.0.0 it is two apps built from this same code:
**MikeTune** for music (it replaces Mikeneko and keeps its data) and **MikeTube** for videos. The code
lives in both repositories, [Radinux/MikeTune](https://github.com/Radinux/MikeTune) and
[Radinux/MikeTube](https://github.com/Radinux/MikeTube); each one publishes its own app's releases.

---

## 🌸 What it can do (ﾉ◕ヮ◕)ﾉ✧

- 🗡️ **No ads**, with **SponsorBlock** skipping sponsors and intros on its own (the "paw swipe")
  and the **dislikes** from Return YouTube Dislike.
- 🏯 **"For you" home feed** computed on the phone: it learns your topics from what you really
  watch, like and save, starts from the tastes you pick, and never shows everyone the same feed.
  Plus a **shorts blocker**.
- 📜 **Subscriptions without an account**: import from NewPipe, FreeTube or Google Takeout, filter by
  channel, "Unwatched".
- 🎧 **A real music player**: YouTube Music (songs, albums, artists, playlists), auto Mix,
  "For you" and "Your mixes" (pull down for new ones), synced lyrics, a dancing spectrum wave, your own playlists.
- 🎶 **Bring your music**: import your playlists, liked artists and saved albums
  from other music apps through a TuneMyMusic export (CSV or TXT), duplicates merged.
- 💾 **Mikeneko backup** (`.mikeneko`): your whole Mikeneko in one file, to move to a new phone or keep
  safe (details below).
- 🍙 **Downloads**: in MikeTune, songs in YouTube's original sound (Opus or M4A, no conversion) with title,
  artist, album and cover; in MikeTube, yt-dlp (video, MP3, FLAC, Opus, M4A). Sponsors cut out, offline listening.
- 🐾 **PiP mini player** with cat ears inside the app, and real system PiP when you leave it.
- 🔮 **Liquid glass**: dock, buttons and music window in glass that refracts the screen (Android 13+).
- 💮 Comments with pictures and GIFs, chapters on the progress bar, channel and playlist pages, a **Library** (history, watch later, likes).
- 🌙 **"Did you see the time?"** after an hour of watching (－_－) zzZ
- 🎨 **Your colors**: 7 accent colors (Calico, Sakura, Ocean, Matcha, Cherry, Mint, Amber), a pure
  black background for OLED screens, and Material 3 buttons.
- 🔔 **Notifications**: a bell next to Subscribe for a channel's new videos, and a heads-up when an
  update is available.
- 🍥 **Automatic updates** from GitHub, in 🇬🇧 English, 🇫🇷 French, 🇪🇸 Spanish, 🇯🇵 Japanese and 🇷🇺 Russian (from MikeTune 4.9 and MikeTube 4.6).

## 🎴 Install (｀・ω・´)ゞ

1. Download the latest APK: [MikeTune](https://github.com/Radinux/MikeTune/releases/latest) for music,
   [MikeTube](https://github.com/Radinux/MikeTube/releases/latest) for videos
   (`arm64-v8a`, for every recent phone). Mikeneko 3.x updates itself to MikeTune.
2. Open it on the phone and allow the install.
3. That's it: the app then updates itself ٩(◕‿◕)۶

Official APKs are signed with the key whose SHA-256 fingerprint is
`0F:0B:6E:19:0A:E7:2C:34:63:A0:20:03:61:12:9D:54:F9:F4:B8:6B:CF:DC:70:8A:09:99:3B:03:A7:96:83:DC`.

### MikeTune for Linux, native (Rust, in progress)

MikeTune for Linux is being rewritten in Rust in `linux/`: an [iced](https://iced.rs) interface (native Wayland
window, drawn with Vulkan through wgpu) over an engine with no UI (`linux/core`): YouTube Music search through
[rustypipe](https://codeberg.org/ThetaDev/rustypipe), playback through GStreamer. Stream addresses come from
[yt-dlp](https://github.com/yt-dlp/yt-dlp) (with Node.js), which keeps up with YouTube's player changes. First
So far: the Android app's wide layout (sidebar, player bar, open player) in Material Design with the calico colors (the player bar tinted by the cover), with the sound's wave and the cover's light in the
open player (Settings › General turns the effects off), search with suggestions, songs, albums and artists, Home (For you, your mixes, recently played, your library), favorites and playlists (same
file format as the Android app; add songs from suggestions, edit, sort), album and artist pages, synced lyrics (YouTube Music, LRCLIB), song recognition from the microphone (into "Found
songs"), moods with live radios, lyrics translation, sound outputs (Bluetooth included) and Cast, downloads (playlists, favorites, albums), the phone's 18 audio effects (Slowed, Ultra Slowed, 8D, Xstrm Bass…), the desktop's media controls (MPRIS), keyboard shortcuts, a sleep timer, the queue found again at the next launch, and an optional YouTube account (the one of your web browser) synced
both ways with your favorites, playlists and albums. Devices with the same account on the same
network tell each other when something changes, so it shows up everywhere within seconds.

Cast: the device fetches the song from the computer on TCP port 47100. If a firewall is on, open that port (with
ufw: `sudo ufw allow 47100/tcp`).

Ready-made Flatpak: `MikeTune-linux-<version>.flatpak` in the MikeTune releases (tags `linux-v…`), installed with
`flatpak install --user MikeTune-linux-<version>.flatpak` (the Freedesktop runtime comes from Flathub).

Or build it, two ways, both under the id `app.mikeneko.MikeTune`:

```sh
cd linux
./install.sh          # native: builds it, gives it its own yt-dlp, adds MikeTune to the app menu
flatpak-builder --user --install --force-clean --state-dir=target/flatpak/state \
    target/flatpak/build flatpak/app.mikeneko.MikeTune.yml     # Flatpak: yt-dlp, Node.js and SoundTouch bundled
```

The native build needs GStreamer (`gstreamer`, `gst-plugins-good`, `gst-plugins-base`, `gst-libav`; `gst-plugins-bad`
for the live radios and the speed of the Slowed / Sped Up effects), Python 3 and Node.js. For development, `cargo run -p miketune` uses a yt-dlp installed in `linux/target/tools/ytdlp`
(`python3 -m venv target/tools/ytdlp && target/tools/ytdlp/bin/pip install "yt-dlp[default]"`).

### MikeTune for Linux, Compose prototype (paused)

A desktop version of MikeTune lives in `desktop/`. It shows the app's own screens (the wide layout shared with
tablets: sidebar, player bar and a full-screen player, compiled from the same source files as the phone) in a desktop window, plays through GStreamer (`gstreamer`,
`gst-plugins-good`, `gst-libav`) and answers the keyboard's media keys and the desktop's media widget (MPRIS).
Escape goes back; Ctrl + / Ctrl − / Ctrl 0 zoom the interface. `--vulkan` (menu entry "MikeTune (Vulkan)",
experimental) opens a native Wayland window drawn with Vulkan instead. Phone-only features (downloads, local sync,
account sign-in, song recognition) are not there yet.

```sh
./gradlew :desktop:run              # try it
./gradlew :desktop:installLinux     # install it in ~/.local/share, with a menu entry
```

## 🎌 What's new ⸜(｡˃ ᵕ ˂ )⸝♡

### MikeTune 4.11 · MikeTube 4.7

- **Devices that find each other**: with the same YouTube account on the same Wi-Fi, a change made on one shows up on the others within a
  few seconds, while the app is open there.
- **Your phone's Material colors** (Android 12+), in Settings › Appearance.
- **MikeTune's player**: lyrics in the cover's place (the line being sung in the cover's color), swipe the big cover to change songs (left and right on the cover with a TV remote),
  a flash of light on every beat, liquid glass again on the window and its wave; *previous* goes back to the start of the song first.
- **At launch**, MikeTune's record spins until the covers are loaded.

### MikeTune 4.8 · MikeTube 4.5

- **New icons**: a calico record and a calico play button, each with the same sleeping cat; MikeTune's record spins behind the cat at startup.
- **No more slow app after an update**: updates come with their compilation profile, used from the next update on.
- **On TV**: updates install when the app opens, a softer sound level, and leaving the app pauses the music or the video, then closes it 5 minutes later.
- **MikeTube on TV**: a Shorts row and a player made for them, and a Categories tab; Home keeps *For you* and Shorts.
- **Up next on TV** (MikeTube 4.6.0): when a video ends, a page shows the next one, which starts after 5 seconds; move to another video to stop
  the countdown.
- **Rows of videos on TV** (MikeTube 4.6.1): below the player and on Home, go down through varied rows: up next, because you watched…, your
  subscriptions, your topics, a surprise.
- MikeTube: shorts found by search are back, and MikeTune's favorites no longer land in the liked videos.

### MikeTube 4.2

- **MikeTune on TV** (4.6.0, Android TV, Google TV): install the same APK (32-bit TVs: the one ending in `armeabi-v7a`). Your home rows,
  library and search driven by the remote, and a full-screen player with the lyrics next to the cover. *Back* leaves the
  player and the music goes on: it stays at the top left. Hold *OK* on a song for its menu. Sign in with the
  QR code of the Account tab.
- **MikeTube on TV** (Android TV, Google TV): install the same APK, it appears in the TV launcher with an interface
  made for the remote. A side rail (Search, Home, Subscriptions, Library, Account, Settings), rows of videos under
  a big preview of the one you're on, search by keyboard or voice, and a full-screen player: OK to pause, left /
  right to skip 10 seconds, up / down for the controls, captions, quality and Up next. Stay 5 seconds on a video for a silent 15-second preview (4.3.1).
  Its quick settings hold the quality, audio language, subtitles, speed, autoplay and loop. Shorts have their own row on Home and their own player: up and down change the short.
- **Audio language** (4.3.1): on a dubbed video, pick the language in the player's settings; the next video starts in its
  original language again.
- **Listen together** (MikeTune 4.18.0): the same song at the same moment on several people's phones, wherever they are. Create a room from the
  player's devices button; the others scan its QR code (also shown on TV), open the link or type the code. Everyone can control the music, the queue and
  the audio effects, or only you. No account and no server of ours: each phone plays the song from YouTube itself, and what plays goes, encrypted,
  through public Nostr relays. They see your IP address and that a room exists, never the music or the names.
- **One playback on all your devices** (MikeTune 4.13.0, and MikeTune for Linux): with the same YouTube account on the same Wi-Fi, your phone,
  TV and computer show the same song, the same queue, at the same place, and only one has the sound. Open the player on any of them to command
  it (next, pause, queue, shuffle, volume); in the *Devices* list, tap a device to move the sound there. Files of a device only play on it.
  A TV where MikeTune is closed is in the list too: the app opens there by itself (4.15.0; the TV shows a code the first time).
- **Slowed and Ultra Slowed** (MikeTune 4.16.0, and MikeTune for Linux): like the official slowed versions of a song: ×0.9 and ×0.7, lower
  notes, and only a light reverb added. The effects that change the speed keep all the treble.
- **Direct cast to MikeTube on TV** (4.3.1): with MikeTube open on the TV, tap the cast button on the phone and pick
  the TV; the first time, type the code it shows. It plays the video itself, at its own quality; the phone becomes the remote (play/pause, seek, next,
  speed, volume keys) and follows what you pick with the TV's remote. Both need MikeTube 4.3.1.
- MikeTune 4.5.0: the YouTube account sync now keeps the order of your playlists on every device.
- **Sign in on TV with a QR code**: the TV's Account tab shows a code; on your phone, Settings › Sync › Connect a
  TV scans it and you sign in there, with the phone's keyboard. The TV gets its own session (and its library
  syncs with the phone's from then on).
- **Send videos to the TV**: while MikeTube is open on the TV, a cast button appears next to the search loupe on the phone.
  Pick the TV and every video you open plays there (the one already playing continues on the TV).

### MikeTune 4.4

- **Bubble dock** (MikeTune and MikeTube): the selected tab sits in a glass bubble that swells under your finger,
  magnifies the tabs like a lens and follows your finger from tab to tab.
- **New player**: a bigger cover with an ambient light in its own colours, a one-line scrolling title, big
  playback symbols, and under them a Devices button (this phone, Bluetooth, cast devices), the sound info and the
  sleep timer.
- **« Not for me »**: the cross next to the heart hides a song from suggestions for 30 days.
- **Playlist suggestions**: 6 songs at the end of each playlist, with a +; the next ones follow what you add.
- Playlist total times are right (missing durations are filled in), the vinyl spins at turntable speeds set by
  the audio effect, and voices are a bit more forward in Slowed + Reverb.
- MikeTune 4.4.3 · MikeTube 4.1.1: account sync fixes (deleted playlists no longer come back; MikeTune imports
  only the account's music playlists) and buttons that press in with a light vibration and a jelly rebound.
- MikeTune 4.4.4: songs that only exist as videos (nightcore, remixes) are found again, official tracks first;
  lyrics of official tracks use their real artist and title; artists are no longer synced with the account
  (following an artist on YouTube is a channel subscription, they showed up in MikeTube's subscriptions).
- MikeTune 4.4.7: official music videos show up in song search, right under their song; artist pages use the
  artist's own channel picture instead of an album cover; Genius translations line up the same on every version
  of a song.
- MikeTune 4.4.8: car mode. MikeTune shows up on the car screen as a music app, with your Favorites and
  playlists (and their covers).
- MikeTune 4.4.9: voice commands and search in the car; songs and likes from the YouTube account arrive at the
  top of the list instead of the bottom.

### MikeTune 4.3 · MikeTube 4.1

- **Optional YouTube account** (Settings › YouTube account), synced both ways. MikeTube: subscriptions, liked
  videos, Watch later and playlists. MikeTune: liked songs, playlists and saved albums (artists stay in the app: following an
  artist on YouTube is a channel subscription, it would mix them with the video subscriptions). What you add
  or remove in the app goes to your account, and what changes on your account comes back to the app. Once
  signed in, the video home and the music « For you » come from your account's recommendations.
- Read the warning before signing in: YouTube doesn't allow unofficial apps to use an account, and it may
  suspend or close the account. A secondary account is safer. Since MikeTube 4.6.0, the videos you watch are added to your
  account's history (unless the history is paused); since MikeTune 4.10.1, the songs you listen to go to its YouTube Music history, and
  *Recently played* follows on your other devices (a switch in the account card turns it off).
- MikeTune 4.3.1: lighter liquid glass with rounder edges. 4.3.2: new music player buttons (big bare symbols
  for playback, simple tonal buttons with a rim in the cover colour for the rest, a bouncy press with a micro
  vibration), a « Not for me » cross that hides a song from suggestions for 30 days, and voices a bit more
  forward in Slowed + Reverb.

### 4.2

- MikeTune 4.2.0: **better recommendations**. A listening journal on the phone notes which songs you play to
  the end, which you skip, and when; « For you » ranks the YouTube Music radios of your best-loved songs
  itself: songs suggested by several radios first, artists you love a bit higher, artists you skip lower,
  never a song you keep skipping, 2 songs per artist at most and a little discovery. Artist mixes follow your
  favourite artists, and Rediscover brings back songs you love but haven't played in three weeks.
- **Genres**: MikeTune learns each artist's music genre from MusicBrainz (an open music database; only the
  artist's name is sent, one request a second, in the background). Playlists can be **sorted by genre**, and
  « For you » adds a mix for each of your 3 favourite genres (your favourites of that genre and new songs
  like them).
- **Listening stats** (Settings › Stats), over 4 weeks, 6 months or all time: listening time per day, week
  or month, time of day, top artists, songs and genres, the songs you skip the most, average tempo and
  favourite keys. All computed on the phone from the listening journal.
- The progress bars of the music player and of the music pill advance at a **constant speed**.
- The **crossfade** is redone: the song plays to its end while fading out, and the next one fades in from its
  start over the chosen time.
- MikeTune has a **new icon** (a vinyl record with a calico cat on its label) and a new **boot animation**: the
  record spins up like on a turntable. It also starts faster: the boot screen no longer waits 4 seconds.
- **Better translations of Japanese, Korean and Chinese lyrics**: the translate button now uses the translations
  written by people on Genius when the song has one (only the artist and title are sent to find it). In your
  language when there is one; otherwise the English one, then put into your language, which is far more
  accurate than translating straight from Japanese. Lines Genius doesn't have keep the automatic translation.
- Lyrics are now found for songs whose title names the guest in YouTube's language (« (with …) », « (avec …) »…),
  and Genius finds more songs (title in another script, artist spelt differently).
- Audio effects: a tap applies an effect to the song playing only; hold your finger 3 seconds on it to keep it for
  every song, until you leave the app.
- Switching audio effects now takes 2 seconds: the old sound melts into the new one and the speed glides like a
  turntable, so you hear the change. Slowed + Reverb is less muffled.
- Crossfade: the sound no longer cuts when the next song takes over.
- The playlist your music comes from shows the little dancing bars, like the song playing.
- MikeTune's mixes and « For you » now come from YouTube Music's radio: official songs with their album cover,
  instead of music videos. The same song no longer shows up twice with two different covers.
- **A new tutorial for each app**: MikeTune presents lyrics, sound effects, crossfade and stats instead of the video
  player; MikeTube no longer talks about music.
- New icons for the queue, lyrics and add-to-playlist buttons, which looked alike.
- Leaving Music now closes the search.

### 4.1

- MikeTune 4.1.0: **four times lighter** (72 MB → 18 MB): its downloads no longer use yt-dlp,
  Python or ffmpeg. A downloaded song keeps **YouTube's original sound, with no conversion**: Opus (the best
  sound, `.opus`) or AAC (`.m4a`), with its title, artist, album and cover from YouTube Music; sponsor parts
  are still cut out. MP3 and FLAC are gone from MikeTune for now (MikeTube keeps them).
- **Lyrics saved with downloads**: written inside downloaded files (LRC when synced: `LYRICS` in Opus,
  `©lyr` in M4A, read by MikeTune and other players), and kept next to the songs of downloaded playlists
  and albums, so they show offline.
- The vinyl's speed follows the tempo much more (×0.35 to ×2.5 instead of ×0.67 to ×1.33).
- The progress bars of the music player and of the music pill move every frame instead of 4 times a second.
- The whole app runs at **120 frames per second** (60 in 4.0), and the music player's wave follows every frame.
- The GitHub sync merges playlists in one pass: it no longer freezes the app for a moment with long playlists.

### 4.0

- 4.0.0: **Mikeneko becomes two apps**: **MikeTune** for music (it replaces Mikeneko and keeps all its
  data) and **MikeTube** for videos (a new app). MikeTune opens straight on the music, with its own dock (Home,
  Search, Library, Account; the music pill sits above it, settings are in Account); MikeTube has Home, Shorts, Subscriptions, Library and Account. Video data reaches MikeTube through
  the GitHub sync or a backup. Each app has its own repository and updates from its own releases
  ([MikeTune](https://github.com/Radinux/MikeTune), [MikeTube](https://github.com/Radinux/MikeTube));
  the Mikeneko repository is archived. In the code, each app keeps only its own screens.
- New **About** page in both apps: the cat, the version, what the app does, updates, the tutorial, the
  sister app, the source code and the projects each app thanks.
- All liquid glass gets a **light frost** (a soft blur under the refraction and a milky veil), so the glass
  stands out everywhere, also before Android 13.
- The cover and its halo hit harder on stronger bass punches (the punch strength now follows how sharp
  and how loud it is).
- Music now comes **straight from YouTube Music**: every song shows its real artist and album (no more
  "Artist - Topic" or "VEVO" names), artist pages show the artist's own songs, albums and photo, and two
  albums with the same name no longer get mixed up. A song's title, artist, album and cover stay the
  ones you saw in the list while it plays.
- **Imports find the right song more often**: by its ISRC code when the file has one, otherwise only a
  result whose artist really matches and whose length is within 4 seconds, preferring the official album
  track.
- **Translated lyrics**: the translate button in the lyrics sheet shows, under each line, its translation
  into the app's language (a free online translation service, no key or account; only the lyrics are
  sent), and first its version in the Latin alphabet when it's in another script. Nothing is added to
  lyrics already in the app's language. Japanese is read word by word with its context (Kuromoji and
  its IPADIC dictionary, in MikeTune only: about 13 MB) and written in Hepburn romaji; Korean, Chinese
  (pinyin), Cyrillic, Greek, Arabic, Thai and the rest through Android's own transliterator (Android 10+).
- **Lyrics come from YouTube Music first**, for the exact song playing, synced line by line most of the
  time; LRCLIB stays as the fallback (songs YouTube Music has no lyrics for, or only plain text).
- The **vinyl of the little player spins with the music**: its speed follows the song's tempo (found from
  the bass hits, 120 BPM = normal speed, from ×0.67 to ×1.33) and the playback speed, and eases from one
  speed to the next.
- The whole app runs at **60 frames per second**, and the music player's wave and halo stay at 60 even
  while the volume bar, the notification shade or the control center is on top (they used to drop to 30).
- **Saved albums can be downloaded** (the ⤓ button on the album page) and open without a network.
- **One cover per song, everywhere**: lists, the music pill and the player all show the cover of the
  song's album, sharp and square, instead of a video frame in one place and another picture elsewhere.
- **Artist pages list all of the artist's songs**, each only once, in its official album version rather
  than a clip, a single re-upload or a compilation.

### 3.11

- 3.11.7: the cover and its halo **hit on every bass punch**: punches are found in the sound itself, before
  the audio effects, as sudden rises of the bass, and land exactly in time with the music.
- 3.11.6: updates only pick this app's own releases and APK, to prepare the split into two apps (music
  and video) in 4.0.
- 3.11.5: the music player is much lighter on the phone's graphics chip (about 4× less work per frame for
  the wave and the cover halo): it keeps up at 60 frames per second, and the phone's own panels stay smooth.
- 3.11.5: while the phone's volume bar or control center is shown, the cover halo and the wave **stay on
  screen** and keep moving, at 30 frames per second, instead of disappearing.
- 3.11.1: the **spectrum wave** of the music player moves at 60 frames per second (was 30).
- 3.11.1: the phone's **volume bar, notification shade and control center** no longer stutter while the
  music player is open: the player pauses its cover halo and wave while they are shown.
- 3.11.0: the **little music player** shows the song as a **vinyl** that spins while it plays, the cover
  as its label, and a **band runs along the capsule's outline** to show how far into the song you are.
- 3.11.0: the **cover halo** stays close to the cover, without the color split, and no longer covers the
  buttons at the top of the player; the cover no longer flies between the little player and the window.
- 3.11.0: swiping the little player to change songs no longer shows another song for a moment before the
  right one.

### 3.10

- 3.10.0: **watches and companion apps** see the playlist of the current song, drive playback, and can browse
  your playlists to pick a song; how to connect is in TECHNICAL-NOTES.
- 3.10.0: the **cover halo** is brighter and wider; the Cast and sleep timer buttons no longer touch.

### 3.9

- 3.9.2: the **cover lights** are now the cover itself flowing past its edges like through a liquid that
  ripples with the bass, its colors splitting apart, fading into a soft halo with no outline (Android 13+).
- 3.9.1: the **Favorites** playlist holds songs only; favorite live radios stay in their own section of the
  Music page.
- 3.9.1: the **cover lights** are redone as light behaving like a ferrofluid: spikes of light shoot out from
  behind the cover on each beat and fall back vibrating, as if a magnet were shaking under it.
- 3.9.0: the **music player buttons** are neumorphic: in the color of the window, raised, and they sink in when
  pressed (shuffle and repeat stay pressed in when on).
- 3.9.0: **lights behind the cover** in the music player: a glow that breathes with the bass, light beams that
  turn like stage spotlights, and a flash each time the beat hits.

### 3.8

- 3.8.1: **Deep Bass** works like a « bass boosted » track: deep bass pushed up, the octave below added, and
  the rest of the song stepping back each time the bass hits. **Xstrm Bass** keeps its punch, with a lighter
  version of that step-back.
- 3.8.1: the music player's **panels** (lyrics, queue, effects, menus) are Material 3, in the colors of the
  cover; in landscape they take the full height.
- 3.8.1: changing song is now a **quick fade** (the old song fades out fast, the new one fades in), without
  the two songs overlapping.
- 3.8.0: the **music player buttons** are Material 3 (the play button turns into a rounded square while
  playing); in landscape the title gets its whole row and the button bar is no longer cut off.
- 3.8.0: on playlist and album pages, the **play button** is two buttons: one in the header, one in the top
  bar that appears as you scroll (no more travelling button).
- 3.8.0: a **Favorites** playlist, always there and never deletable: every song you heart lands in it; it can
  be downloaded for offline listening like any playlist.
- 3.8.0: the **Downloads** screen lists every file you downloaded, to open or delete.
- 3.8.0: Music no longer has a « Downloaded » playlist: a downloaded song is a file on your phone; offline
  listening in the app is for downloaded playlists and albums.
- 3.8.0: **downloads go to Download/Mikeneko** (Music and Videos), easy to find in any file manager and kept
  if the app is uninstalled; earlier downloads are moved there.
- 3.8.0: **Deep Bass** replaces Ultra Bass: extra-deep sub-bass around 30–35 Hz, felt more than heard
  (headphones, subwoofer). **Xstrm Bass** brings the voices further forward.
- 3.8.0: **changing song fades**: next, previous or a song picked in a list or the queue blend into each
  other over 2 seconds (the old song keeps playing while the new one loads).
- 3.8.0: the **crossfade** no longer replays the end of the previous song over a song you just picked.

### 3.7

- 3.7.1: **Xstrm Bass** reshaped: cut hard below 48 Hz, rising to its peak at 68 Hz, then a rounded
  descent down to 250 Hz.
- 3.7.0: **Xstrm Bass** now pushes the whole 50–68 Hz zone, not just 68 Hz.
- 3.7.0: **one Import button** that recognizes the file by itself (Mikeneko backup, NewPipe / FreeTube /
  Google Takeout subscriptions, TuneMyMusic playlists) and shows what it found before importing; the
  backup becomes a **`.mikeneko`** file (compressed, with your settings, and parts to tick on import).
- 3.7.0: Settings: **Hide status bar** is now in General (Appearance), **Import playlists** in Music,
  **No Shorts** in For you.
- 3.7.0: in landscape, the **music pill** sits on the left; the **audio effect name** moved between the two
  times under the progress bar, so the play buttons are no longer cut off.
- 3.7.0: in landscape with the status bar hidden, **every tab starts higher** (no empty band left for the
  hidden bar).
- 3.7.0: swiping up or down on the **home category capsules** scrolls the list the right way (it was reversed).
- 3.7.0: in landscape, the **dock with the Shorts tab** no longer touches the top and bottom of the screen.
- 3.7.0: **swiping the video down** to the mini player shows the previous screen underneath right away,
  the player becoming a card with rounded corners.
- 3.7.0: the **audio effects** menu of the music player grows out of the button bar like the queue and
  lyrics, with a close button.

### 3.6

- 3.6.0: **cleaner audio effects**: switching effect mid-song is a short blend instead of a click; a
  new look-ahead limiter turns loud peaks down gently instead of squashing them (nothing above
  −0.3 dBFS); 8D Audio also delays the far ear a little, so the sound really seems to turn around your
  head; Ultra Bass adds gentle bass harmonics, heard even on small speakers and earbuds.
- 3.6.0: **Xstrm Bass hits much harder**: a +10 dB peak at 68 Hz, the bass band pumped up and saturated so
  every kick slams at full level, and growling harmonics (136, 204 Hz) that carry the note even where the
  speaker runs out of breath.

- 3.6.0: **casting fixed**: the app no longer drops the session on its own (a volume change could end it
  while the TV kept playing, leaving the app out of sync); it asks the device where it is every 3 s;
  play/pause tapped while a song loads is applied once it starts; the volume slider is smooth; a lost
  connection is announced. A **"Playing on …" capsule** in the theme color shows in the music player
  (tap it for volume and stop).
- 3.6.0: the **audio effect** name sits on its own centered line under the sound details, in the theme
  color, so it no longer pushes the audio output off screen.

### 3.5

- 3.5.0: **Xstrm Bass**, a new audio effect for small speakers with passive radiators: a +7 dB bass
  peak aimed at 68 Hz, where those radiators answer loudest, the rumble below ~40 Hz cut (they can't
  play it, it only pushes the cone and triggers the speaker's own limiter), mono bass, a slight dip
  around 300 Hz to keep it clear.

### 3.4

- 3.4.0: **Chromecast**, without Google services (the way VLC does it): send your music and videos to a
  Chromecast, a Google TV or a Cast speaker on your Wi‑Fi with the screen-with-waves button in the music
  player, the video page or full screen. Videos go in HD (up to 1080p), downloaded songs and phone files
  too; a speaker gets the sound of a video. The phone becomes the remote: play/pause, seek, next,
  SponsorBlock, and the volume keys drive the device. *Stop casting* resumes on the phone where the TV was.
- 3.4.0: audio effects: a bit less reverb.

### 3.3

- 3.3.0: **audio effects for music**: 16 presets — Slowed + Reverb, Sped Up, Nightcore, 360 Spatial, 8D,
  Bass Boost, Ultra Bass, Crispy Clear, V-Balance, Vocal, Warm, Wide Stereo, Muffled, Old Radio, Lo-Fi.
  Tap the sliders button in the music player. Slowed / Sped Up / Nightcore / Lo-Fi change speed and
  pitch together (like a record); the rest is computed by Mikeneko itself, so it sounds the same on
  every phone, with a soft limiter so nothing clips. Music only, remembered, shown in the sound line.

### 3.2

- 3.2.2: **deleting the playlist that is playing** stops the music (a deleted video playlist leaves the
  *Up next* drawer); **swiping right on the music capsule** always goes to the previous song (it used to
  restart the current one after 3 s).
- 3.2.1: **Music has its own tab** in Settings (crossfade, sound quality, downloads).
- 3.2.1: in landscape, the **tabs are on the right**; the *What's new* panel keeps its button visible.
- 3.2.1: the floating mini player has **play/pause top-left** and **expand in the middle**, and it now
  grows into the full player with a **simple zoom**.
- 3.2.0: **crossfade**: the next song starts while the current one fades out (Settings › Music, 2 to
  12 s, off by default).
- 3.2.0: **sound quality** for music on Wi‑Fi, on mobile data and for downloads: High (~160 kb/s),
  Normal (~70 kb/s) or Data saver (~50 kb/s). Changing it also applies to songs already kept: they are
  fetched or downloaded again in the new quality (a downloaded song stays playable until its new file
  is ready).
- 3.2.0: the music player shows the **sound playing** (« Opus · 160 kb/s · 48 kHz ») and **where it
  goes** (your Bluetooth device's name, wired headphones, phone speaker).
- 3.2.0: **swipe down** to close the video settings (now with a visible closing animation) and the music
  menus from the song's banner.
- 3.2.0: the paw tells **what it skipped**: an intro, credits, a sponsor…

### 3.1

- 3.1.1: **select albums and artists too**: in your music library, long-press a saved album or artist
  (or a playlist), tick others, then *Remove* them all at once.
- 3.1.1: **import keeps the version you asked for**: a « slowed + reverb », live or remix song in your
  file no longer becomes the original song.
- 3.1.1: smoother opening of the music capsule; the music home greeting no longer runs under the mic
  button; the *Play* button of a recognized song is no longer squeezed.
- 3.1.1: the temporary playback log is removed (the freezes it was hunting are fixed), and its file is
  deleted from the phone.
- 3.1.0: **pin playlists to the top**: in your music library, long-press a playlist and tap the pin
  (or *Pin to top* in its *Details* panel); for a video playlist, *Pin to top* on its page. Pinned
  playlists come first everywhere (library, music home, *Add to playlist*) with a small pin.
- 3.1.0: **no more short freezes of the whole app** (picture and scrolling stopping for about half a
  second, roughly once a minute during a video, and right after opening the app) when GitHub sync or
  a linked device is on: a sync no longer re-merges your whole library when nothing changed on the
  other side.

### 3.0

- 3.0.2: **ambient mode in full screen**: when a video doesn't have the shape of your screen, its
  black bars take a soft glow of its colors (never over the picture). The glow of the video page is
  also much lighter to draw.
- 3.0.2: **start screen**: Mikeneko shows its cat with a progress ring while Home gets its videos,
  then fades out onto a ready page.
- 3.0.1: **delete several playlists at once**: in your music library, long-press a playlist, tick
  the others (or *All*), then *Delete*.
- 3.0.1: **crop your profile photo and banner**: after picking an image, move and pinch it in a
  round (photo) or wide (banner) frame, then *Use*. Photos taken sideways come upright.
- 3.0.1: **tap a channel's picture** on its page to see it large, in a rounded square.
- 3.0.1: the profile window's buttons wrap to a new line instead of running off the screen.
- **Music in Opus**: songs (and the sound of videos) now come in YouTube's best Opus stream, around
  130-160 kb/s at 48 kHz, finer than the ~128 kb/s AAC used until now. AAC remains the fallback,
  and songs you already downloaded keep playing offline as they are.
- **Playlist import picks the right songs**: the artist must really match (one of the credited
  artists is enough), titles are compared both ways, and remixes, covers, live, slowed or karaoke
  versions are skipped unless the original title asks for them. A song with the same name by someone
  else is no longer added: it shows up in the "not found" list instead.
- **Your profile opens from the Mikeneko capsule** at the top of Home (it did nothing); the big
  profile card is gone from the top of Settings.
- **Settings in landscape**: the title and the tabs sit in a column on the left, the content gets
  the whole height.

### 2.26

- **A tutorial on first launch** (and after clearing the app's data): a few pages on what Mikeneko
  does, how to bring your subscriptions and music, the player's gestures, music, and syncing your
  devices. *Skip* is always there, and *Settings › About › Replay the tutorial* brings it back.
  The notification prompt now waits until it is closed.
- 2.26.1: **the app asks for a 90 Hz screen**, and while a video plays the screen follows the
  video's own pace: 60 Hz for 30 or 60 fps videos, 50 Hz for 25 or 50 fps ones when the screen has
  it (60 Hz otherwise), 120 Hz for 24 fps films. The phone has the last word.
- 2.26.2: the 90 Hz request also asks for the frame rate itself (Android 15+): asking for the
  screen mode alone left some phones at 60 Hz.
- 2.26.1: **as many colors of your own as you like**: the « + » now adds a new bubble each time
  (it used to overwrite the same one), and every one of them stays editable: long-press it (or tap
  it again once chosen) to change it in place or delete it.
- Video page: the like button sits level with the buttons next to it (it was 4 dp higher).

### 2.25

- **What's this song?** The new microphone button next to the search in Music listens for a few
  seconds and names the song playing around you. It goes straight into a **Found songs** playlist,
  ready to play or download. Only a fingerprint of the sound leaves the phone, never the sound
  itself; your own music pauses while it listens.
- **Search buttons stretch into the search bar**: on Home, Music, your playlists and channel pages,
  the glass magnifier now grows into the search capsule (and shrinks back into it when closed),
  instead of a capsule popping up next to it. The ✕ stays a separate button.
- 2.25.1: the temporary playback log also notices when a video stops moving while it should be
  playing, to track down rare very short freezes.
- Fewer hiccups while a video plays: saving its position every 10 s no longer redraws every
  thumbnail on screen, nor the whole Home feed behind the player.
- **Your own color can be deleted**: long-press its bubble (or tap it again once chosen) to open the
  color wheel, then *Delete*. If it was the app's color, Calico comes back.

### 2.24

- **Lyrics out of sync? Fix them in one tap.** In the lyrics, tap *Out of sync?*, then tap the line you
  hear right now: every line moves to match. *Earlier* / *Later* nudge them by half a second, and the
  shift is remembered for that track. Some lyrics in the free database are timed for another version
  of the song and copied onto all of them (seen: 13 s late).
- Lyrics now really pick the version closest to the track's length (before: the first synced one
  found, which could be another version with a longer intro).

### 2.23

- **Sync remembers what you remove.** Unfollow a channel, delete a playlist, take a track out of one,
  remove an album, an artist, a favorite, a liked or saved video, a For you topic, or clear your
  history: your linked devices and your GitHub locker now remove it too. Before, sync only added,
  so the device that still had it sent it back. Put something back later and it comes back
  everywhere. Importing a backup file by hand still restores everything it contains.
- **Play button of playlists and albums**: it now enters its capsule from below. It first shifts to
  the side and shrinks while still under the bar, then rises straight into place, so it no longer
  passes in front of the search button.
- 2.23.4: **every pop-up window now closes smoothly** (confirmations, sync, GitHub, profile, color
  wheel, import, bedtime reminder): it fades and shrinks a little while the dimmed background clears,
  instead of vanishing at once.
- 2.23.3: on a **narrow screen or with a bigger system font**, the header of a playlist or album
  keeps its shape: the play button now sits next to the title and the capsules get their own row
  below (a capsule wrapping to a second line left the button floating in between), and the two tags
  of a track (key and tempo) stack when side by side they would leave the title only a few letters.
- 2.23.2: the real cause of the play button stutter when scrolling back to the top of a **big playlist
  that is playing** (around 140 tracks and more): the Shuffle capsule compared every track of the
  playlist with every track of the queue each time the header came back on screen. It is now a single
  pass.
- 2.23.1: on the playlist that is playing, the little animated bars of the current track now hold
  still while the page scrolls (they were redrawing the whole page and its glass on every frame, right
  when the play button travels to the top bar) and move again as soon as it stops.

### 2.22

- **Everything reacts under your finger**: list rows, round buttons, capsules and cards shrink a
  little and light up when touched, then bounce back.
- **Music player**: when the little player opens into the window, its cover flies and grows up to the
  big cover (and back). The little player can no longer stay stuck half-open after an interrupted
  gesture.
- **Play button of playlists and albums**: its capsule in the top bar now arrives with it. Before, on
  pages with buttons under the play button, it could sit alone at the top with no capsule around it,
  or land beside its place after switching tabs.

### 2.21

- **Hold to speed up**: keep a finger on a video or a short and it plays at **2×** until you let go
  (a small "2×" shows at the top).
- The **Shorts tab is full screen**: the dock hides, and a back button at the top left brings you
  back where you were.
- A short that was deleted or made private is skipped instead of staying frozen on its thumbnail.
- Fixed: with a default quality higher than what a video offers, the player now shows the quality
  that is really playing (the best available), not the one asked for.
- 2.21.1: the **queue**, the **Add to playlist** menu (and the other music menus) and the **comments
  of a short** now open like the lyrics: the glass panel grows out of the button you touched and
  folds back into it, and you can pull it down to close it.

### 2.20

- **Shorts tab** in the dock: a feed of shorts from the channels you follow, mixed with shorts on the
  topics you watch most, already seen ones last. The dock stays on screen; leaving the tab stops the
  short. The tab disappears with Settings › For you › **No Shorts**.
- **Shorts start right away**: the next 3 are prepared while you watch (their page is read and the
  start of the video is already stored), and the previous 2 stay ready when you swipe back.
- **Settings in tabs**: General, Playback, For you, Sync, About, instead of one very long page. The
  title and the tabs stay at the top.

### 2.19

- **Optional GitHub account** (Settings › GitHub account) to sync your devices **anywhere**, not only
  on the same Wi-Fi. Sign in with a code typed on github.com/login/device: no password, nothing secret
  in the app, and Mikeneko can only touch your Gists.
- Your backup goes to a **secret Gist** on your account, **encrypted on the phone first** (AES-GCM with
  a 20-character sync key): GitHub only sees scrambled text. Sync on opening and leaving the app (at
  most every 10 minutes) and with **Sync now**; nothing is erased, everything is merged.
- Another device needs the sync key: a device **linked by PIN gets it by itself**, otherwise type it
  (Settings › GitHub account › Sync key).
- In the profile editor: **Use my GitHub name and photo**.
- 2.19.1: sync (PIN or GitHub) and the backup file now also carry your **watch history**, your **resume
  points** and your **For you topics**: a freshly synced device skips the topics page and its For you
  starts from what you watch elsewhere.
- 2.19.2: **sync as you go**. A new subscription, a playlist change, a watched video… reaches your
  linked devices on the same network about 30 seconds later and your GitHub locker about a minute
  later, without touching Sync. While the app is open the locker is checked every 3 minutes for what
  your other devices sent, and whatever is still waiting leaves when you quit the app.

### 2.18

- **Your profile**, at the top of Settings, still without an account or a server: a nickname, a photo,
  a banner, and a **frame** around the photo: Calico (the logo's cat ears), Sakura, Gold, Halo (in
  your theme color), Starry, or none. Your linked devices see your nickname.

### 2.17

- **Sync between your devices, without an account or a server**: in Settings › Sync, one device shows
  a PIN made up on the spot, the other types it (6th digit = go). Both then have everything:
  subscriptions, playlists, music library, favorites, watch later, likes, shorts (nothing is erased,
  everything is merged).
- **Linked for good**: after that, the two devices sync again **by themselves** whenever they are on
  the same private network (any of them: home, a hotspot…) while Mikeneko is open, then every 15
  minutes. Each linked device has **Sync now** and **Stop syncing** in Settings.
- Private: the devices talk directly on the local network, encrypted (one-time keys + the PIN, then a
  shared secret). The idea comes from LocalSend.

### 2.16

- **Your own theme color**: in Settings › Appearance, the **+** bubble opens a color wheel (hue around
  the circle, softer towards the middle, with a preview on the button itself); your color gets its own
  bubble, tap it again to change it.
- **Three more colors**: Sora (sky blue), Yuzu (citrus green) and Hojicha (roasted tea brown).

### 2.15

- **Automatic sort for your playlists**: My order, A–Z, Artist, Album, BPM or **Camelot** (the
  harmonic mixing wheel: 1A, 1B, 2A…), kept as songs are added. Play all follows the sort.
- 2.15.3: pulling the lyrics down no longer slides them as a block: they stay in place and shrink
  towards the button capsule under your finger (like the music dock), then fold into it.
- 2.15.2: the **lyrics** grow out of the player's button capsule and fold back into it when closed
  (they used to slide down as one solid block); the song's **album** is only shown when it is by the
  same artist (a single could open another artist's album with the same name).
- 2.15.1: the sorts are in a **Sort** menu (button next to Shuffle, and in Edit mode), with a line
  explaining each one; the button shows the sort in use.
- **BPM and key tags** in Edit mode (and at the end of each row when sorted by BPM or Camelot),
  the key coloured like its slot on the Camelot wheel.
- Tempo and key are **computed in the app from the sound itself** (no outside service, no extra
  YouTube request): downloaded songs and songs already played are analysed; the others after their
  first listen. Albums are read from each song's YouTube page, slowly in the background.

### 2.14

- **Search your subscriptions**: a magnifier next to the Subscriptions title filters the channels
  (by name) and the videos (by title or channel) as you type, ignoring case and accents.
- **Search a channel's videos**: a magnifier in the channel page's top bar searches only that
  channel's videos.
- **Popular tab** on channel pages: the channel's most viewed videos, right after Videos.

### 2.13

- **Comments right in the video page**: tapping Comments stretches the card in place to a fixed
  height, and you scroll the comments inside it (no more window over the page). Tap its title, or
  go back, to fold it. The Shorts player keeps its comments window.

### 2.12

- **Bell notifications redone**: no more alerts for videos that are months or years old; a new video
  is announced once, only if it came out less than 3 days ago, and channels are checked every hour
  (was every 2 hours).
- **Updates checked every 4 hours** (was once a day), also when you come back to the app.

### 2.11

- **Easier playlist management**: under your own playlist, an **Add | Edit** split pill.
  - **Add** opens a page with songs suggested from the playlist's own songs (YouTube Music mixes of
    3 of them, without what's already in it) and a search, a + on every song (✓ once added, tap again
    to remove);
  - **Edit**: the name (edited live), the cover (photo or mosaic), Delete playlist, a ⊖ on the left of
    every song to remove it in one tap, and the handle to reorder. Reordering is no longer active the
    rest of the time (songs moved by accident).
- 2.11.1: texts cleaned up (no other app names in the app).
- 2.11.20: a video resumed where you left it no longer stays black: its saved part no longer mixes with a different YouTube file, and a failed playback reloads by itself (or with the play button).
- 2.11.19: the controls stay visible during that animation again (the jump itself is fixed).
- 2.11.18: leaving fullscreen, the play / skip buttons no longer jump up: the controls hide during the animation and fade back in.
- 2.11.17: no more jump of the video and its buttons at the start of that zoom.
- 2.11.16: in landscape, leaving fullscreen for the first time zooms smoothly too (it was instant).
- 2.11.15: shorter dock labels: Follow (English), Abos and Biblio (French).
- 2.11.14: the Video button of the music player is gone (little used, and it didn't work well).
- 2.11.13: editing a playlist's songs has its own page (like Add): the title and Done stay at the
  top, a moved song no longer slides over the cover and title, stays under the finger, and the list
  scrolls up properly when you drag toward the top.
- 2.11.12: playlist downloads redone. A song that can't be downloaded (removed, private, blocked)
  no longer keeps the button "in progress" forever: after a few tries it gets a small grey cross and
  the playlist counts as downloaded ("Downloaded · 1 unavailable"). Failed songs are retried later
  and later, and right away when you come back to the app; downloaded songs are checked again.
- 2.11.11: the play button of music pages travels again from the header to the top pill (it could
  vanish from the pill). Duration and LIVE labels on thumbnails and the music Moods row now use the
  Material 3 style. The first opening of the music window after launch no longer stutters.
- 2.11.10: scrolling music pages no longer stutters. The real cause was a download left stuck after
  quitting the app mid-download: its spinning mark never stopped. Stuck downloads now restart on
  their own, the mark fills up with the progress, and the "playing" bars stop while paused.
- 2.11.9: the play button of music pages has two states only, both tappable: in the header, or in
  the top pill once the header has scrolled under the bar (it appears there with a short fade). No
  more travelling animation between the two.
- 2.11.8: no more stutter of the play button on music pages during a fast scroll.
- 2.11.7: moving a song scrolls at full speed as soon as the finger reaches the top bar (too slow at
  the top).
- 2.11.6: **moving a song** redone: it stays exactly under your finger, and the scroll speed near the
  top / bottom depends on where your finger is (faster closer to the edge).
- 2.11.5: the music window's background is only the cover's color (the stretched cover image looked
  pixelated); the play button no longer stutters when the page bar appears during a fast scroll.
- 2.11.4: the playlist pill is **Add | Edit | Details**, under the play button: **Edit** is for the
  songs (⊖ to remove, ≡ to move), **Details** for the playlist itself (name, cover, delete). A
  **search** in the playlist replaces the ⋮ at the top right. While moving a song, it stays between
  the top bar and the docks: no need to reach the status bar to scroll (the move used to stop there).
- 2.11.2: **Reorder** is its own mode (Add | Edit | Reorder), apart from Edit; added songs go to the
  **top** of the playlist; while dragging a song near the top or bottom, the list **scrolls by
  itself**.

### 2.10

- **Notifications** (there were none before):
  - a **bell** next to Subscribe (video and channel pages): turned on, a notification for each new
    video of the channel, checked in the background every ~2 hours through its RSS feed, even with the
    app closed (off by default);
  - **updates**: a notification when a new version is available (checked once a day in the
    background) or downloaded and ready to install.
- Every row of capsules (home categories, search sort and filters, music filters, channel tabs,
  subscriptions filters) is a **connected Material 3 group**: capsules almost touching, rounded ends,
  the selected one a full pill in the accent color; a bit wider.
- **Lighter colors**: tonal buttons and unselected capsules are a light cream tinted with the accent.
- 2.10.4: the spectrum wave is drawn at 30 frames per second (it used every screen frame): less
  graphics work while the music window is open, so system animations stay smooth.
- 2.10.3: the **music dock animation** is smoother: no more whole-dock recomposition on every frame,
  the pane follows the finger without delay, and the window's blurred cover no longer costs a blur
  on every frame.
- 2.10.2: **music imports about 8× faster**: up to 3 searches at once, slowing down by itself as
  soon as YouTube resists (72 searches in 26 s instead of ~3.5 min).
- 2.10.1: **Subscribed and the bell form one split pill** (video and channel pages); the "What's new"
  page no longer shows again for a bug-fix version.

### 2.9

- **Your colors**: Settings › Appearance, an accent color to pick (Calico, Sakura, Ocean, Matcha,
  Cherry, Mint, Amber) and a pure black background for OLED screens. Buttons and capsules are now
  **Material 3**; the liquid glass stays.
- **Cleaner videos**: on Wi-Fi, Auto quality picks the YouTube step above your screen (1440p on a
  1264-line screen), like the YouTube app; at equal resolution, the stream with the highest bitrate
  the phone decodes in hardware. Dark scenes were blocky in 1080p.
- The video **keeps playing while it flies** between the mini player and the player (it froze for
  about a second).
- **Swipe the video down** to the mini player in portrait too (only downward: upward still scrolls).
- A **Share** button under the video.
- Leaving full screen while holding the phone sideways **stays in landscape**, even with Android's
  auto-rotate off (it often went back to portrait).
- The import summary and the "What's new" page keep their line breaks.

### 2.8

- **Import your music from other services**: Settings › Music › Import playlists. Export your
  library from another music app with [TuneMyMusic](https://www.tunemymusic.com) to a CSV or
  TXT file, then tick the playlists to import (with the number of songs and the estimated time).
  - every song is found on YouTube Music (or among videos if it isn't a YouTube Music song), at an
    adaptive speed so YouTube doesn't block you (since 2.10.2); the import runs in the background and
    can be stopped, what was found is kept;
  - liked artists and saved albums go to Your library;
  - **duplicates are merged**: a song repeated in a playlist, a song already in the Mikeneko playlist
    of the same name, two lines landing on the same video; a song in several playlists is searched
    only once;
  - at the end, a summary lists what couldn't be found.

### 2.7

- **A brand new "For you"**, still computed on the phone:
  - it learns from what you **really watch** (a video closed after a few seconds barely counts),
    your likes, "Watch later" and playlists, and understands **topics**, not only channels;
  - on a new phone, you **pick your tastes** first (editable in Settings › For you and history);
  - no more trending videos that everyone gets: discovery (about 1 video in 5) comes from your own
    topics, and every phone gets its own feed;
  - a video shown again and again without being opened slowly goes away.
- A **"What's new" page** shows up once after each update.

### 2.6

- **Music "For you" and "Your mixes"** on the Music home: songs to discover from your favourite
  artists' mixes, an "*Artist* Mix" per favourite artist and **Rediscover** (songs from your
  playlists you haven't played in a while). **Keep** turns a mix into a real playlist.
- **Downloads fixed**: yt-dlp installs again in release builds, and a broken Python install is
  repaired and retried automatically. Errors show their real cause.
- The music spectrum becomes a **liquid glass wave** rising behind the music controls, in the
  cover's colour (Android 13+; a drawn wave on older versions).
- In landscape, the **dock** is centred properly, with or without the status bar.
- 2.6.7: **the source code is public** and releases live in this repository; Settings › About links
  to it. The old [Mikeneko-releases](https://github.com/Radinux/Mikeneko-releases) repository is
  archived (its APKs stay downloadable).

### 2.5

- A **music spectrum** dancing with the song's frequencies, analysed inside the player (no
  microphone needed), smooth on every frame.
- In the **music pill**, swiping shows the next (or previous) song's title right away; the music
  window opens and closes with a single small bounce.

### 2.4

- **Shorts blocker fixed** (shorts slipped through "For you" and subscriptions).
- Music playlists show their **song count and total duration**; playlist covers from a photo, or a
  **mosaic** of the first 4 covers.
- **Lyrics** close by pulling them down, and keep the screen on while open.
- A black band with rounded corners behind the status bar when it's shown; a more transparent music
  player.

<details>
<summary><b>🏮 The clan archives: versions 2.3 → 2.0, and the 1.x beta</b></summary>

- **2.3**: "Your shorts" (bookmarks in the Shorts player, a grid in the Library) and a "No shorts"
  setting.
- **2.2**: a **Shorts player**: upright full screen, loop, swipe for the next one.
- **2.1.8 → 2.1.12**: filled Like thumb, clearer update pill that leaves on its own, search capsules
  that scroll away with the results.
- **2.1.3 → 2.1.7**: big code cleanup; Google sign-in and Play Services removed (the APK depends on no
  Google service).
- **2.1.0 → 2.1.2**: **automatic updates** from GitHub, installed without a tap (Android 12+) when you
  leave the app.
- **2.0**: **first stable version**. A real **landscape player page**, the progress bar inside the
  video, a zoom into full screen.

**The beta (1.x)**: everything before 2.0 was the beta.

- **1.19**: only the video rotates into full screen; the mini player becomes a **calico cat head**;
  videos and music no longer get mixed up; mini player controls hide on their own.
- **1.18**: subscription import moved to Settings › Backup; channel pictures fill in by themselves.
- **1.17**: progress bar on started videos' thumbnails; suggestions in the player page.
- **1.16**: resume where you left off in your last 10 videos (200 since MikeTube 4.3.3).
- **1.15**: Mikeneko **.xml backup** (export / import); French Takeout import fixed; offline = only
  what is downloaded.
- **1.14**: **more liquid glass**: glass pills and capsules, clear glass drawers and "Up next" panel.
- **1.13**: **download your own playlists** for offline listening.
- **1.12**: hidden **offline cache**: what was played in full replays without a network.
- **1.11**: a **music library** with filters, saved albums and artists.
- **1.10**: the Music home in rows; a NewPipeExtractor dev build fixing "Source error".
- **1.9**: the music player takes the **cover's colour**.
- **1.8**: landscape redesign: side dock, multi-column lists.
- **1.7**: thumbnail previews while dragging the seek bar.
- **1.6**: scrolling music window (artist and album), buffered part on the progress bar, the previous
  song kept loaded.
- **1.5**: the next song is preloaded (no gap between songs).
- **1.4**: a video sets the music aside and gives it back paused; the app clears itself after 15 min
  idle in the background.
- **1.3**: **autoplay** of the next video; release signing key.
- **1.2**: the **Library** tab: history, watch later, likes, video playlists, downloads.
- **1.1**: Radio becomes a **real music player** with a liquid glass dock; channel pages; a much
  lighter APK; the same animation speed on every phone.

</details>

## ⚔️ Build it

1. A recent Android Studio, JDK 17 or newer.
2. **File › Open** → the `Mikeneko` folder, and let Gradle sync.
3. Run on a phone or an emulator (Android 8.0 minimum, **Android 13+ for the real liquid glass**).

Since 4.0.0 the project builds two apps: **MikeTune** (music, `tune`) and **MikeTube** (videos, `tube`).
From the command line: `./gradlew assembleRelease` (both) or `assembleTuneRelease` / `assembleTubeRelease`, then
`adb install -r app/build/outputs/apk/tune/release/app-tune-arm64-v8a-release.apk` (`tube` for MikeTube,
`x86_64` for the emulator).
Without the release key, your build is signed with the debug key.

📜 More in the project scrolls: `TECHNICAL-NOTES.md` (how and why, pitfalls, release procedure) and
`FIXES.md` (to do / to check).

## 🍣 What's inside

| Feature | Where |
| --- | --- |
| Home (NewPipe kiosk, search with suggestions and filters, categories) + floating glass header | `ui/screens/HomeScreen.kt`, `ui/screens/SearchResults.kt` |
| Subscriptions separate from the home, in chronological order, filter by channel, "Unwatched"; fallback if YouTube's RSS goes down | `ui/screens/SubscriptionsScreen.kt`, `data/Subscriptions.kt` |
| Channel pages: banner, Videos / Shorts / Live / Playlists tabs, playlist pages | `ui/screens/ChannelScreen.kt` |
| Import without an account: NewPipe (.json), FreeTube (.db), Google Takeout (.csv) | `data/Subscriptions.kt` |
| Mikeneko backup: export / import of everything in one `.xml` file | `data/Backup.kt` |
| Import from other music services (TuneMyMusic CSV / TXT) | `data/PlaylistImport.kt`, `ui/screens/PlaylistImportUi.kt` |
| Video player: glass buttons and chapters on the video, automatic SponsorBlock ("paw swipe"), dislikes, channel + "Subscribe", autoplay | `ui/screens/PlayerScreen.kt`, `FullscreenPlayer.kt`, `PlayerControls.kt`, `player/` |
| Shorts player | `ui/screens/ShortsPlayer.kt` |
| "Mark a segment": send sponsors, intros, credits… to SponsorBlock (anonymous) | `ui/components/SegmentMarker.kt`, `data/CommunityApis.kt` |
| Comments (read-only, no account: replies, links and timestamps) | `data/Comments.kt`, `ui/components/CommentsUi.kt` |
| In-app PiP mini player (video + cat ears) and real system PiP when leaving the app | `ui/components/Video.kt`, `MainActivity.kt` |
| Music: the music dock stretches into a liquid glass window, screen-off playback; a video sets the music aside | `ui/screens/MusicWindow.kt` (+ `MusicDock`, `MusicPlayerContent`, `MusicQueue`, `MusicPlayerState`), `player/PlaybackService.kt` |
| Music: YouTube Music search, auto Mix, moods, "For you" and "Your mixes" | `data/Music.kt`, `data/MusicForYou.kt`, `data/TasteEngine.kt`, `ui/screens/MusicPages.kt` (+ `MusicHome`, `MusicSearch`) |
| Spectrum wave in liquid glass behind the music controls | `ui/glass/LiquidWave.kt`, `player/AudioSpectrum.kt` |
| Your own playlists, offline downloads, synced lyrics (LRCLIB) | `data/Playlists.kt`, `player/PlaylistDownloads.kt`, `data/Lyrics.kt` |
| Music: recognize the song playing around you, into a "Found songs" playlist | `data/SongRecognizer.kt`, `data/FoundSongs.kt`, `ui/screens/SongFinder.kt` |
| Library: history, watch later, liked, your shorts, video playlists | `ui/screens/LibraryScreen.kt`, `data/VideoLibrary.kt` |
| Downloads: MikeTune writes the original Opus / AAC itself (`src/tune/.../data/Downloads.kt`, `AudioFiles.kt`); MikeTube uses yt-dlp (`src/tube/.../data/Downloads.kt`) | `ui/screens/DownloadsScreen.kt` |
| Settings: language, region, playback, SponsorBlock, history, bedtime reminder, backup, updates | `ui/screens/SettingsScreen.kt`, `settings/` |
| Automatic updates from this repository's releases | `update/AppUpdates.kt` |
| Notifications: new videos (channel bells), updates, background check | `update/Notifier.kt`, `ui/components/BellButton.kt` |
| "For you": local algorithm (interest profile, tastes, YouTube suggestions, subscriptions, fatigue) | `data/ForYou.kt`, `data/Interests.kt`, `data/Tastes.kt`, `data/Impressions.kt` |
| "What's new" page after an update | `update/WhatsNew.kt` |

### 🔮 The liquid glass ✧･ﾟ

The screen content is recorded into a "backdrop" layer, and each piece of glass redraws it through an
**AGSL shader** (`ui/glass/LiquidGlass.kt`, Android 13+): a bulging squircle edge, inward refraction,
a small rainbow fringe. Android 12 gets frosted glass, older versions simple tinted glass. Golden
rule: a piece of glass must never be **inside** the source it refracts, which is why screens are split
into `…Content` (what scrolls) and `…Overlay` (what is made of glass).

## 🗾 Languages

The app is in English, French, Spanish, Japanese and Russian (English is the default everywhere else). To add
a language (German, for example):

1. Copy `app/src/main/res/values/strings.xml` and `arrays.xml` to `app/src/main/res/values-de/`, and each
   app's `app/src/tune/res/values/strings_name.xml` / `app/src/tube/res/values/strings_name.xml` to
   `values-de/` next to it, then translate every string (keep the `%1$s`, `%1$d`).
2. Add `"de" to "Deutsch"` to `AppLocale.LANGUAGES` (`settings/AppLocale.kt`), and to `decimalComma` if
   the language writes 1,5.

Japanese counts views and subscribers by 万 (10,000) and 億 (100 million): `formatCount` in
`data/Models.kt`.

The home categories' searches (`query_*`) are translated strings too: they bring videos in the right
language.

## 💾 The Mikeneko backup

**Settings › Sync › Export to a file** writes a `.mikeneko` file with everything you built up in the
app:

- subscriptions;
- music and video playlists (with their songs and videos);
- saved albums and artists, favourite radios;
- "Watch later", liked videos and "Your shorts";
- your For you topics, watch history and resume positions;
- your settings (theme color, sound quality, SponsorBlock, crossfade… — never your language, accounts
  or sync keys).

**Import a file** is the one import button for everything: pick any file and Mikeneko recognizes it from
its content — a `.mikeneko` backup (or an older `.xml` one), subscriptions from NewPipe (.json), FreeTube
(.db) or Google Takeout (.csv), or a TuneMyMusic playlist export (CSV or TXT). Before importing it shows
what it found: for a backup, each part with how many items it holds and how many are new here, to tick
or untick (settings are unticked by default, since they replace yours). Import **merges**: it adds what
is missing and never erases anything (a playlist with the same name gets the songs it lacks).

The file is a ZIP archive with a `manifest.json` (format, version, app, date, counts per part) and a
`data.json` holding the content, so other tools can read it too. Code: `data/BackupFile.kt` (format),
`data/Importer.kt` (detection), `data/Backup.kt` (`MikenekoBackup`: collect, merge; device-to-device sync
still uses the XML so older versions keep syncing).

## 🌑 YouTube account: optional (￢_￢)

Without an account, subscriptions are imported from NewPipe (.json), FreeTube (.db), Google Takeout (.csv)
or a Mikeneko backup (Settings › Sync › Import a file), and comments are read without an account.

Since MikeTune 4.3 / MikeTube 4.1 you can also sign in to YouTube (Settings › YouTube account). You sign in on
the official sign-in page inside the app; the app keeps only the account's cookies, encrypted with a key of
the phone's keystore, and never puts them in backups, device sync or the GitHub locker. **YouTube doesn't
allow unofficial apps to use an account: it may suspend or close it. Use a secondary account if you care
about yours.** MikeTune adds the songs you listen to
to your YouTube Music history; turn it off in the account card to send nothing. MikeTube adds the videos you
watch, and where you stop, to your account's history; pause the history in Settings to send nothing.

## 🎋 Structure

```
app/src/main/   code shared by both apps (data, sync, player core, common settings)
app/src/tune/   MikeTune only (music screens, lyrics, imports)
app/src/tube/   MikeTube only (video screens, Shorts, comments, For you)

app/src/main/java/app/mikeneko/
├── MikenekoApp.kt          NewPipe init, thumbnail cache (yt-dlp installs on demand)
├── MainActivity.kt         edge-to-edge, shared links, system PiP, full screen, cleanup after 15 min (TV: 5)
├── data/                   NewPipe, SponsorBlock, RYD, subscriptions, Library, music, downloads
├── player/                 shared ExoPlayer, Media3 sources, playback service, audio spectrum
├── update/                 automatic updates from GitHub releases
└── ui/
    ├── MikenekoRoot.kt     navigation, dock, mini PiP
    ├── glass/              liquid glass (AGSL): panes and the spectrum wave
    ├── components/         dock, capsules, video cards, ⋮ menu, playlist drawer, mini PiP
    ├── screens/            Home, Subscriptions, Channels, Music, Library, Player, Shorts, Settings
    └── theme/              "fur" palette + M PLUS Rounded 1c font
```

Code comments are in French. Ideas and bug reports are welcome in the issues.

## 🙇 Credits: arigatō!

- [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPL-3.0): that's why
  Mikeneko is GPL-3.0 too.
- [SponsorBlock](https://sponsor.ajay.app), [Return YouTube Dislike](https://returnyoutubedislike.com).
- [youtubedl-android](https://github.com/yausername/youtubedl-android) / yt-dlp.
- [ShazamIO](https://github.com/dotX12/ShazamIO) (MIT) and [SongRec](https://github.com/marin-m/SongRec)
  (GPL-3.0): the audio fingerprint used to recognize songs is a Kotlin port of their algorithm.
- [Kuromoji](https://github.com/atilika/kuromoji) (Apache-2.0) and its IPADIC dictionary (NAIST, IPADIC
  license): reading Japanese lyrics to write them in romaji (MikeTune).
- [LRCLIB](https://lrclib.net): free synced lyrics, the fallback when YouTube Music has none.
- [InterTune](https://github.com/ItzSkyeYT/InterTune) (GPL-3.0): the ideas behind the recommendation engine (`TasteEngine`, MikeTune)
  and "Listen together" (room codes, public Nostr relays, the way phones stay in step).
- [Genius](https://genius.com): its community translations of song lyrics, used to translate Japanese, Korean and
  Chinese lyrics (MikeTune).
- [MusicBrainz](https://musicbrainz.org) (open music database, CC0 data): the music genre of artists (MikeTune).
- [ZXing](https://github.com/zxing/zxing) (Apache-2.0): the sign-in QR code MikeTube shows on TV.
- **M PLUS Rounded 1c** font (The M+ FONTS Project Authors), SIL Open Font License 1.1, trimmed to
  Latin, Cyrillic, kana and "三毛猫".

## 📄 License

Mikeneko — a free YouTube client for Android
Copyright (C) 2026 Kirby

This program is free software: you can redistribute it and/or modify it under the terms of the GNU
General Public License as published by the Free Software Foundation, either version 3 of the
License, or (at your option) any later version. It uses NewPipeExtractor, itself under GPL-3.0.
Full text: [LICENSE](LICENSE).

---

<div align="center">
<i>"I don't watch ads. I slice them."</i> 🗡️🌑<br><br>
<sub>ฅ^•ﻌ•^ฅ 三毛猫 <i>mikeneko</i>: "calico cat" in Japanese · free software under GPL-3.0</sub>
</div>
