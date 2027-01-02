# Mikeneko: fix list

Items marked "to check on the phone" are built and published but not confirmed on a real device yet.

## Done

- [x] MikeTune 4.18.1 (to check with two phones): **listen together: someone who joined could stay silent until the next song**. Three cases, each reproduced with simulated
  phones: the song was already shown on their phone but not loaded, YouTube refused it once (never tried again), or the player's error was
  taken for a pause asked by that person. The song is now really loaded again, up to 5 times, further and further apart.
- [x] MikeTune 4.18.0 (to check on the phone): **the long flat arrow is back at the top of the music window**, only as a sign that you pull down to close it: no
  background, no button. It fades out when scrolling to the artist and album.
- [x] MikeTune 4.18.0 (to check while casting): **the wave and the beating cover move during a cast too**. The sound plays on the device, not on
  the phone: they moved for half a second with the previous sound, then froze. While the player is on screen, the phone now reads the
  song again from its cache, muted, in step with the device (`PlayerHolder.hearCast`). Without sound to show, the wave falls instead of freezing.
- [x] MikeTune 4.18.0: **with a slowed effect, the wave and the beating cover no longer jerk**. The wave's playhead moved at normal speed through
  slowed sound: it caught up with it 1 to 5 s after opening the player, then waited for each packet of sound. It now follows the effect's
  speed (`WaveHead`, tested). A screen closing late can't stop the new one's wave either.
- [x] MikeTune 4.18.0 (phone, tablet, TV; to check with two phones): **listen together**. The same song at the same moment on several people's
  phones, wherever they are: devices button, then "Listen together". One creates a room; the others scan its QR code, open the invitation link or
  type the code. Everyone can pause, skip, seek, pick songs, edit the queue and choose the audio effects (or only the person leading, with a
  switch). A call or the notification's pause only stops your own phone. If the person leading leaves or disappears, the next one takes
  over. On TV the room's QR code shows on the screen. Based on InterTune's (GPL-3.0). Checked with three simulated phones, and the messages with real relays; not yet with real phones.
- [x] 4.17.1 (MikeTune) / 4.10.1 (MikeTube): the progress bar's pill looked dirty: the bar showed twice through the glass, once sharp and once
  blurred. It is now clear glass that really bends the bar: its two ends flare
  against the rounded sides, and a small gap separates what is played from the rest. Checked in pictures, not on a phone.
- [x] MikeTune 4.17.0 (phone, tablet; to check on the phone): **the music window is full screen**, portrait and landscape. The dock and the black
  status bar band leave as it opens, following the finger. No more arrow at the top: pull the window down or go back to close it. The action bar
  is a Material pill cut into segments, and so are "Not for me" and the heart. The sleep timer is always at the end of the pill; devices and share
  (new icon) are above it, on either side of the sound quality.
- [x] MikeTune 4.17.0 (to check on the phone): **the beat's light stopped in a band right above and below the cover**. It is now one long gradient,
  up to the top of the screen and down over the controls, and each beat takes 2 s to fade (0.9 before) without cutting the previous one.
- [x] MikeTune 4.17.0 (to check on the phone): **the artist's picture under the player took seconds to show**. It was only asked for when scrolling,
  and waited for the artist's whole page (every song, up to 12 albums). It is now a single request, sent when the player opens.
- [x] MikeTune 4.17.0: **glass that stayed a little smaller** when it stopped being a button while pressed (the music pill turning into the window).
- [x] MikeTune 4.17.0 and MikeTube 4.10.0 (phone, tablet; to check on the phone): **the search field stayed selected after Enter**. Only the
  keyboard was closed: the cursor and its drop stayed on screen, even over the player. The field is now released when the search starts and
  whenever the keyboard closes. Same for the searches inside a playlist, a channel, the subscriptions, and when adding songs.
- [x] MikeTune 4.17.0 (phone, tablet, TV; to check on the phone): **lyrics more and more out of sync on a song that also exists slowed**.
  YouTube Music had given the original (1:20) the times of its slowed version (1:30): 7 s late at the end, which no fixed shift can fix.
  The app now compares the versions of a song and puts such times right. Versions without synced lyrics (Ultra Slowed, Sped Up…) get them
  from another version. Lyrics saved with downloaded songs are checked the next time they are opened online. MikeTune for Linux doesn't
  have it yet.
- [x] MikeTune 4.17.0 (phone; to check on the phone): **shifting the lyrics' timing no longer wastes the space**. The help took two lines, the
  translate and ✓ buttons lay over "Earlier" and "Later", "Later" was cut, and the lyrics lost a third of their height. Everything is now on
  one line where the lyrics fade out (reset, −, the shift, +, ✓), with a short hint above, and the lyrics keep their full height.
- [x] MikeTune 4.17.0 (to check on the phone): **changing audio effects quickly cut the sound while the song went on**. Reproduced in a test:
  when the speed changed again during its glide, the slowed sound was asked for its last samples and padded them with silence each time
  it was asked, so it never ended. Since 4.16.0; the same could happen when changing the playback speed with Slowed on.
- [x] MikeTube 4.10.0 (phone, tablet, TV; to check on the devices): **chapters on the video**. The bar is split at each chapter, the current
  one is named next to the time and above the preview while dragging; a tap on its name opens the list. On TV, the name is above the
  bar and a button opens the list. The list in the page stays.
- [x] MikeTube 4.10.0 (phone, tablet; to check on the phone): **no more glass capsules on the video**, except for previous, play, next and full
  screen. Settings, captions, cast, minimize, "Up next" and the mini player's close button are plain icons, over a light shade at the
  top and bottom of the video. Shorts keep their buttons.
- [x] MikeTube 4.10.0 (phone, tablet, TV; to check on the devices): **pictures and GIFs in the comments**, replies included. On the phone,
  a tap shows them bigger. They play on Android 9 and later (still before).
- [x] MikeTune 4.17.0, MikeTube 4.10.0 (to check over a few days): **"Sign in to confirm you're not a bot" / LOGIN_REQUIRED when playing, even
  signed in**. It isn't the account, which playback doesn't use: YouTube blocks the network for a while after too many songs asked. The
  app was asking too much: opening a playlist read the page of every song, one every 4 s, to find its album (up to 900 an hour; the block
  comes around 300), and during a block the next songs and the downloads kept asking. Now the album known from YouTube Music is used,
  the rest is read every 30 s, downloads slow down after 30 in a row, and nothing is asked in the background for 30 minutes after a
  refusal. The message says what it is, and blocked downloads are no longer marked as unavailable.
- [x] MikeTune 4.17.0 (phone, tablet, TV; to check on the devices): **new suggestions on demand**. Home, pulled down, changes "For you"
  and the mixes right away; on TV, a round button at the start of "For you" does it. What the last three rows showed is left out, so it
  is never the same list again. MikeTune for Linux doesn't have it yet.
- [x] MikeTune 4.16.0 (phone, tablet, TV; to check with real listening): **recommendations rebuilt**, on ideas from
  [InterTune](https://github.com/ItzSkyeYT/InterTune). Signed in, "For you" was only a copy of the account's YouTube Music home: what was
  played or skipped in the app changed nothing. It now blends new songs close to what you play, loved artists, recent favourites,
  forgotten songs and a few new artists; it follows the current session, changes every couple of hours, and drops what is skipped or
  shown several times without being played. The automatic mix, which took YouTube's radio as it came, leaves out the artists you keep
  skipping, other versions of songs in the queue and what was just heard. MikeTune for Linux still has its simpler version.
- [x] MikeTune 4.16.0 (to check on the phone): leaving the app with the music window open, then coming back, could show it closed: Android
  can destroy the screen in the background while the music goes on. The window, and the lyrics in it, now come back as they were left.
  A shared link that starts the app also keeps the window it opens.
- [x] MikeTune 4.16.0 (phone, tablet, TV) and MikeTune for Linux: the lyrics line being sung takes the cover's color, lightened until it
  reads well. A grey cover gives white.
- [x] MikeTune 4.16.0 and MikeTune for Linux: Slowed is tuned again, from a song and its two official versions: ×0.9 (it was ×0.85), and
  no more treble, voice or bass boost. New effect: Ultra Slowed, ×0.7. Less than 0.05 dB between the slowed sound and the official versions
  from 25 Hz to 8 kHz. Both keep a light reverb on top, 14 dB under the song (it was 6).
- [x] The effects that change the speed lost treble and added stray sounds (on Android: −2.9 dB at 15 kHz, stray sounds at −22 dB for a 10 kHz
  note). Now 0.0 dB and −88 dB. "Normal" gives back exactly the samples it gets, too.
- [x] MikeTune 4.15.0: with the music on the TV, the phone's volume buttons only turned the app down there. They now turn the TV itself up and
  down, as they do with MikeTube. The slider in the *Devices* list still sets the music's own level in the app.
- [x] MikeTune 4.15.0: a TV where MikeTune is closed only got the generic Cast player. Tapping it in the phone's *Devices* list now opens
  MikeTune there first, then moves the music to it. The TV shows a code to type the first time. "Cast without the app" keeps the old way,
  also used for a TV that has no network remote or no MikeTune.
- [x] MikeTune 4.14.1: the lyrics ran ahead on the devices that copy the playback. The one with the sound said "playing" while its sound was
  still loading, so the others already counted the time, until its next message 5 s later; the clock only shows whole seconds, the lyrics
  gave it away. It now says so when the sound really starts, and once more a second later. The manual shift of a song's lyrics is also
  the same on all of them.
- [x] MikeTube 4.9.0: at startup, the button hops and makes a quarter turn with a small bounce each time it changes shape (triangle, square, pause);
  its coat turns with it. The landscape tabs have the liquid bubble too.
- [x] MikeTune 4.14.0 (phone, tablet, TV) and MikeTune for Linux: **the shared playback, completed**.
  - The audio effects are shared: one picked on any device applies where the sound is, shows on all, and moves with the sound. A slowed or
    sped-up song also keeps its right place on the devices that copy it (Android told its speed without the effect's).
  - The wave and the lights on the beat move on the devices without the sound: the one that plays sends them what is about to be heard,
    only while a player is open elsewhere.
  - The TV's volume can be set from the other devices. Over HDMI the system's volume does nothing, so the music itself is turned down in
    the app; the TV's Devices list has the same slider. The phone's volume keys show the level they set.
  - Next, previous and swipes made on another device: the order leaves as the finger lifts, straight to the device (not only by multicast,
    which Wi-Fi holds back), the new song shows at once, the fade is shorter there, and the song after the next one is made ready.
  - Phone in landscape: the player takes the full height, all its buttons show without scrolling (devices and timer join the tray), it
    has the arrow that lowers it, the page fades out next to the tabs, and the tabs have the liquid bubble (MikeTube's landscape dock too).
- [x] MikeTune 4.13.0 (phone, tablet, TV) and MikeTune for Linux: **one playback for all the devices**. With the same YouTube account on the
  same Wi-Fi, they all show the same song, the same queue, at the same place; only one has the sound. The full player opens on every one of
  them, and its buttons (next, pause, seek, queue, shuffle, repeat, volume) command the device that plays, whose name shows in place of the
  artist. A song started anywhere plays on the device that has the sound; picking another one in the Devices list moves the sound there.
  When that device leaves, the song stays on the others, paused, and goes on where "play" is pressed. Limits: files of a device only play
  on it; effects and speed stay those of each device; the sound wave is flat where there is no sound; every device needs this version.
  Tested: the choice of the device (both languages), three devices passing the sound with lost packets (Linux). **To check on real devices**.
- [x] MikeTune 4.13.0 on TV: **a new layout**. No more side bar: what plays at the top left, Home / Search / Library in the middle, settings
  and the account at the right. On the home, the focused shortcut shows large at the top with its cover behind, eight shortcuts (favorites,
  playlists, mixes, last songs), then the shelves. Seen in a picture; the remote's way through it is **to check on the TV**.
- [x] MikeTube 4.8.0: **a new startup**: the play button of the icon morphs into a square, then into a pause button, and again, while the cat
  sleeps in front. It stays at least 1.4 s, the time to see the pause button. To check on the phone and TV.
- [x] Both apps, 4.12.2 / 4.8.0, and MikeTune for Linux: **more calico patches on the icons**, brown ones too: the record of MikeTune, the
  play button of MikeTube (launcher, TV banner, splash). The record that spins at startup also has patches where the cat hides it at rest.
- [x] MikeTune 4.12.2: the beat's light **spreads**: on each beat a wave of the cover's color leaves its edge, slows down as it goes out,
  and fades with a long soft end (0.9 s). The flash at the edge stays. To check on the phone and TV.
- [x] MikeTune 4.12.2 (phone, tablet, TV) and MikeTune for Linux: **pick a device, the music plays there**. In the Devices list, a tap on
  another device moves the music to it, a tap on *This phone* brings it here, at the same place with the queue; it also works between two
  other devices, without coming through this one. No more *Listen here* / *Send my music* under each device. A device with MikeTune
  open is no longer listed a second time as a cast target. On the phone, the capsule has a Devices button instead of the headphones, and
  the time. **On TV**: the "Your devices" shelf is gone; the capsule of the side bar shows the song, the device that plays, the progress
  and the time; OK on it opens the same list when the music is elsewhere, and the player has a Devices button. The remote's playback
  keys then command the other device. Tested: the orders (Linux side), the Linux list seen in a picture. **To check on real devices**.
- [x] MikeTune 4.12.1 (phone, tablet, TV) and MikeTune for Linux: what plays on another device shows **in the music capsule itself** (the
  player bar on wide screens) instead of a card on Home: its song, the device's name, and its **progress, live**. The buttons go to that
  device: pause, next, *Listen here*; on wide screens also previous and the progress bar. A tap opens the Devices window, where *This
  phone* brings this device's own music back. After *Send my music*, the player folds and the capsule shows where it plays. On TV, the
  cards of "Your devices" have the live progress. Tested: the orders and the choice of what to show; the Linux bar seen in a picture.
  **To check on real devices**: the capsule on the phone, the tablet bar, the TV cards. Every device needs 4.12.1 for the progress.
- [x] MikeTune 4.12.1 (phone): the other devices show **the phone's own name** (the one in its system settings) instead of the profile's
  username, which is the same everywhere. Names in the sync settings don't change. To check on the phone.
- [x] MikeTune 4.12.0 (phone, TV) and MikeTune for Linux: **the music goes from one device to another**. With the same YouTube account on
  the same network, each device shows what the others play: a card on Home while another one plays and nothing plays here, a shelf on
  TV, and "Your devices" in the Devices window. They can be paused or played from there; *Listen here* goes on at the same place with
  the queue, *Send my music* does the reverse. The device that gives only pauses once the other has the queue. Tested: the packets are
  the same on both sides, a whole transfer with lost packets (Linux side). Confirmed on
  real devices: the music resumed on the TV at the right place. **Still to check**: the other directions, with the computer too.

- [x] Both apps, 4.11.1 / 4.7.1: the tab dock's capsule **stays a pill when held** (it grew taller with fixed corners: almost a square) and
  is **liquid**: it stretches between the finger and a tail that lags behind, thins out, then catches up with a wobble; pulled up or
  down, it follows a little. On quick taps it stays swollen at least 280 ms, so the trip shows. To check on the phone.
- [x] MikeTune 4.11.1 (phone): the lyrics take **the whole area above the title**, edge to edge (4.11.0 kept them in the cover's square: with
  the romanized line and the translation, only one sentence fit on a shorter screen, partly faded). The home's covers no longer
  show as colored patches through the wave.
- [x] Both apps, Android 12+: **the phone's Material colors** (from the wallpaper) as a choice in Settings › Appearance: accent,
  backgrounds and tonal buttons use the system's own tones (`ui/theme/SystemColors.kt`), read again each time the app comes back.
- [x] MikeTune (phone): **lyrics in the cover's place** instead of a window over the player: the lyrics button swaps the cover for
  the text alone, centered, fading at the top and bottom (`LyricsInPlace`), and back; the light behind dims meanwhile. The controls
  stay under it, the tray's button lights up. Where the lyrics come from is now said in Settings › About.
- [x] MikeTune (phone and TV): the boot screen's record **spins until the covers are loaded** (`ui/BootCovers.kt` counts the images
  loading): at least 2 s, then at most 3 s more for the covers; 7 s in all at worst, without network.
- [x] MikeTune: the open music window and its wave are **liquid glass again** (as before 4.4.0): the edges bend the page behind, and the
  wave bends it too, softened and darkened so no sharp bits of the page show. Both have more convex edges, with light and shade on the window's rim. The beat's flash and
  the rim's light keep the cover's vivid color (no white added).
- [x] MikeTune: a **flash of light around the cover on every beat**, in the cover's bright color, on top of the ambient light. To check on
  the phone and the TV.
- [x] MikeTune: **swipe the big cover** of the open player to change songs (left: next, right: previous), the neighbor's cover following
  the finger. On TV, the cover takes the focus (up from the buttons): ← and → change songs, OK pauses. To check on the phone and the TV.
- [x] MikeTune, Android and Linux: the **previous button** always goes back to the start of the song first; pressed again within 4 s, it
  goes to the song before, and so on. Notification, headset and media keys too.
- [x] MikeTune, MikeTube and MikeTune for Linux: **devices with the same YouTube account on the same network tell each other** when they
  change something on it, so the others read it at once (a few seconds instead of 30 s to 2 min), while the app is open. Tested between
  two programs on one computer; to check between a phone, a TV and a computer.
- [x] MikeTune for Linux: **Material Design instead of the liquid glass**. Same layout, plain warm surfaces, pill-shaped menu, chips for
  the filters, an orange main button, upright slider handles, thin scrollbars; titles too long end with "…". The wave of the sound and
  the light around the cover stay in the open player (Settings › General turns them off).
- [x] MikeTune, Android and Linux: **Recently played syncs with the YouTube account**, both ways: a song heard for 10 s goes to the YouTube
  Music history, and songs from other devices take their place in the row. A switch in the account card turns it off.
- [x] Account sync **closer to live** while the app is on screen: the history and the open playlist are read every 30 s, everything every
  2 minutes (5 before). Changes made here still leave after 2 s.
- [x] MikeTube on TV: **several rows of videos, one below the other**, in the player, on the page at the end of a video and on Home: because
  you watched…, subscriptions, topics, tastes, a surprise. They replace the row of shorts that 4.6.0 put in the player. To check on the TV.
- [x] MikeTube on TV: when a video ends, an **Up next page** shows the next one, which starts after 5 seconds; moving to another video stops
  the countdown. The player's suggestions are **more varied** (YouTube's, For you and the subscriptions, two videos per channel at first),
  with a row of **shorts** below. To check on the TV.
- [x] On TV: leaving the app **pauses the music too**, and videos no longer go on in a small window. The screen saver doesn't pause the
  music. To check on the TV.
- [x] The **YouTube profile picture and banner** in MikeTune too (Android 4.9.0 and Linux; MikeTune left them out). In both apps they
  stayed those of the day of the sign-in: they are now read again with the sync, and the picture is no longer blurry.
- [x] MikeTune (Android 4.9.0, Linux) and MikeTube 4.6.0: the account sync **brought removed songs back** and kept unwanted ones.
  - taking out more than half of a playlist was taken for a fault, and never sent (nor received). It goes through now; only a side
    that is suddenly empty is doubted, and many removals seen on the account need two syncs that agree;
  - a device that signed in again, or was just linked, sent its old copy of a playlist to the account: songs removed since, and
    the suggestions that versions before 4.5.1 took for songs, came back everywhere. When most of its songs are already
    on the account, the account's list now wins;
  - the GitHub locker and linked devices no longer add to (or remove from) playlists that are synced with the account.
  Reproduced and checked on a simulated account (Linux) and by unit tests (Android). Unwanted songs already on the account stay
  until they are removed by hand. To check on the phone and the TV; every device needs the new version.
- [x] MikeTube 4.6.0: the **watch history syncs with the YouTube account**, both ways, with where each video was stopped. Nothing is
  sent or read while the history is paused; erasing it here doesn't erase the account's. Reading was checked against a real
  history page's shape; sending is not tried on a real account yet.
- [x] MikeTune for Linux: the wave and the lights of the open player follow the Cast device too. To check: in time with the speaker.
- [x] MikeTune for Linux: no volume in the open player, which covers the player bar. It's now under the buttons, and in the list of
  devices while casting.
- [x] MikeTune for Linux: casting **ignored the audio effects**. The computer now makes the sound with its effect and sends that to
  the device (not on live radios). Picking another effect while casting starts the song again from where it was.
- [x] MikeTune for Linux: changing the **volume while casting** ended the session on devices whose answer doesn't list their apps, and
  the slider showed the computer's volume. It now shows and sets the device's own. Both checked on a simulated device only.
- [x] MikeTune for Linux: **the phone's visual effects**. Panels in liquid glass (bent edges, light on the rim, a glow under the
  pointer); in the open player, the sound's wave, the cover's light behind it, and a cover that beats with the bass. Drawn by
  the graphics card, still when nothing plays; a switch in Settings › General. To check on screen: smoothness and sync.
- [x] MikeTune for Linux: the queue, the volume, shuffle, repeat, the window's size and the place in the song are found again at the
  next launch, paused, ready to go on.
- [x] MikeTune for Linux: shuffle plays every song once before any comes back, and *previous* returns to the song really heard before.
  *Play next* was ignored in shuffle; songs of the queue can now be removed, and follow the playlist they come from.
- [x] MikeTune for Linux: search finds albums and artists too, an artist's page lists their albums, and a song's menu leads to
  its artist and album. *Back* (button, Alt ←, the mouse's back button).
- [x] MikeTune for Linux: keyboard shortcuts (listed in Settings › General), sleep timer, volume with the mouse wheel.
- [x] MikeTune for Linux: a playback error only showed on the Search page; it now shows above the player bar everywhere. Closing the
  app while casting stops the speaker (not tested on a device yet).
- [x] MikeTune (next version, 4.9.0): the queue no longer offers *Auto mix* while a playlist, an album or the favorites play. It
  stays for a song started alone and for a mix. To check on the phone.
- [x] MikeTune (next version, 4.9.0): the record of the boot screen stuttered, above all on a TV: it was animated on the thread that
  builds the home page at the same moment. Android's render thread now turns it by itself. To check on the TV.
- [x] Both apps (next versions, MikeTune 4.9.0 and MikeTube 4.6.0): **Russian**, with its plurals, its searches for the topics of
  *For you*, and Russia, Ukraine and Kazakhstan among the regions. The apps' rounded font now has the Cyrillic letters.
- [x] MikeTune for Linux: **Japanese and Russian**, next to English and French (Settings › General).
- [x] New icons for both apps (next versions, MikeTune 4.8.0 and MikeTube 4.5.0; MikeTune for Linux too): a play button and a
  record in calico fur, each with the same sleeping cat. TV banners, themed icons and MikeTune's boot screen follow: the
  record spins behind the cat, which stays still.
- [x] MikeTube on TV (next version, 4.5.0): Home only holds *For you* and a row of Shorts; the categories have their own tab.
- [x] MikeTube on TV (next version, 4.5.0): a player made for Shorts: the upright video in a frame in the middle, over its own
  blurred picture, title on the left, buttons on the right (channel, subscribe, like, dislike, comments, save). Up and down
  change the short, OK pauses, right goes to the buttons, and comments open beside the video. The layout was checked on an
  emulator with still pictures only (YouTube refused playback there); playback and comments still to be checked on the TV.
- [x] MikeTube, phones too: YouTube changed how it lists shorts in its search, and none came back. They are read again.
- [x] Both apps on TV (next versions, 4.8.0 and 4.5.0): louder than the other apps. The sound was played raw, without the
  leveling YouTube applies. Videos are now 9 dB lower and music 5 dB lower, or by the song's or video's own measure when YouTube
  gives it (not confirmed yet). Phones unchanged. To check by ear on the TV.
- [x] Both apps on TV (next versions, MikeTune 4.8.0 and MikeTube 4.5.0): Settings › About, no way to tell whether *Check now* was
  selected (cream outline on a cream button). It is now outlined, and filled only when selected; it also stays in place while
  checking, instead of vanishing and losing the selection. Confirmation dialogs: a clear outline on the selected button.
- [x] Both apps (next versions, MikeTune 4.8.0 and MikeTube 4.5.0): slow after each update, above all on a TV. Android compiled the
  new version only once the device was idle, at night. The update now comes with its compilation profile, so Android compiles
  it while installing. Checked on an emulator (`speed-profile`, `install-dm`); the lag itself still to be confirmed on the TV.
- [x] MikeTune and MikeTube on TV (next versions, 4.8.0 and 4.5.0): the apps close 5 minutes after being left (15 on phones,
  unchanged). Not while music plays, nor during a download, an update's included.
- [x] MikeTune and MikeTube on TV (next versions, 4.8.0 and 4.5.0): updates are made when the app opens. A new version found
  then downloads on screen and installs at once; Back or *Later* leaves it for when the app is left, as before. Not when a
  link opens a video or a song, nor when something plays; after two installs that failed, no more screen for that version.
  The app closes to install: it has to be opened again. Checked on an emulator with the real MikeTube 4.4.0: 13 s from
  opening to installed, no press; not yet on a TV.
- [x] Both apps, phones too: updates meant to install without a press asked for a confirmation: the permission
  `UPDATE_PACKAGES_WITHOUT_USER_ACTION` was missing.
- [x] MikeTune for Linux: casting to a speaker, the sound played but the app stayed at 0:00, paused, and its buttons did
  nothing. A device may say it's idle while it loads a song: the app took it for the end of the song and ignored the rest.
  Also, with two songs picked in a row, the first one's error no longer stops the second. Checked against a simulated
  device (play, pause, seek, next, paused while loading); not yet on a real speaker.
- [x] MikeTune for Linux: all the icons are drawn on whole pixels, whatever the screen's scale (at 125 %, most had steps).
- [x] MikeTune for Linux: a long title ran under the buttons of the player bar. It now ends with « … », there and on the player page.
- [x] MikeTune for Linux: wrong sounds when the song changes. Four causes, each heard in a recording of the player's output,
  then gone:
  - with a preset that changes the speed (Slowed, Sped up, Nightcore, Lo-fi), a song started at normal speed, then started
    over at the right one. It is now prepared silently, and only then heard;
  - with any preset, a bit of the last song came out at the start of the next;
  - play pressed while a song was on its way started the last one again; pause pressed then was forgotten;
  - a song asked again after an error was heard from its start before going back to its place.
  Play after an error now asks for the song again. The same changes on a Cast device aren't tried yet.
- [x] MikeTune for Linux: the arrow that closes the player was jagged on a screen at 125 %: its height fell between two
  pixels, and a row of it was dropped. Same shape, now drawn on whole pixels.
- [x] MikeTube (next version, 4.5.0): MikeTune's favorites showed up in the liked videos. A heart in MikeTune is a like on the
  account, and YouTube keeps all likes in one list. What YouTube Music counts as music no longer comes into MikeTube, and
  songs that already came leave its list, without touching the likes on the account (MikeTune's favorites stay). A clip
  liked in MikeTube itself stays; one liked on YouTube's site no longer comes. Not tried on a real account yet.
- [x] MikeTune for Linux: the YouTube account sync redone with the rules of the Android 4.7.0 one:
  - the account is read on every return to the window (30 s apart at least) and every 5 min while it is in front (15 behind
    other windows); opening a playlist or the favorites reads that list at once;
  - a change leaves after 2 s instead of 8. Closing the window waits for a running sync and sends the last changes (8 s at
    most each); one that can't be sent is tried again, and at the next launch;
  - what was just sent wins for 2 min over an account that still shows the old state; a list cut short removes nothing;
    more than 10 removals need two syncs that agree;
  - favorites, albums and playlists go together, playlists are read 6 at a time, songs sent up to 50 at once, and a failure
    in one list doesn't stop the others;
  - what a sync remembers is written after the library: closed in between, songs never received looked removed.

  Checked against a simulated account (18 playlists, 2,520 songs, 0.1 s per answer: 0.8 s; old answers, cut lists,
  outages, refused songs, app closed: nothing lost or doubled), and by reading a real one (19 playlists in 2.5 s) with
  sending turned off. Changes sent to a real account aren't tried yet.
- [x] MikeTune for Linux: songs were slow to start and often failed with « http status: 403 ». Every song ran yt-dlp (about
  3 s), and YouTube sometimes gave an address that stops after the first megabyte. The app now asks YouTube itself, as the
  Android app does: sound after 0.6 to 0.9 s, up to 2 s on some first tries, instead of about 3.5. The address is checked
  before use, a refused one is replaced in the middle of the song without stopping it, any other error is retried once from
  the same place, and yt-dlp stays as a way out. Checked with real songs in the app's player, muted; not yet in the
  installed app.
- [x] MikeTune 4.7.0 / MikeTube 4.4.0: the YouTube account sync was slow and lost changes. Found and fixed:
  - the account was only read when the app started from scratch: back in an app kept in memory, nothing changed. It is now
    read on every return to the app (30 s apart at least) and every 5 min while it is on screen; opening a playlist
    or the favorites reads that list at once;
  - a change that couldn't be sent (no network, app closed right after) waited for the next change. It is now remembered
    and sent as soon as there is network, even with the app closed (`SyncWorker`);
  - YouTube shows a change a few seconds late: read too soon, a song just added was removed here. What was just
    sent now wins for 2 min (`SyncRecent`);
  - a list cut short could remove songs here: it is read again, and more than 10 removals need two syncs that agree;
  - a song added while the sync was writing the same list could be lost: one change at a time now;
  - one list failing stopped the others, a single refusal signed out, and a sync cut in the middle could make a playlist twice;
  - lists were synced one after the other and songs sent one by one: now together, and up to 50 songs at once.

  Measured on an emulator with a simulated account (18 playlists, 2,520 songs, 0.4 s per answer): first sync over 22 s → 3.5 s,
  next ones 8 s → 3.5 s, 30 songs added 18 s → 2 s. Not tried on a real account yet.
- [x] MikeTune and MikeTube: while casting, the notification, watches and other controllers showed « paused, 0:00 ». The media
  session stayed on the phone's own player. It now shows and drives the cast device: playing or paused, position,
  length, seek, next, volume. A paused song is cast paused; *Stop casting* goes on playing on the phone if the device
  was playing; a lost connection leaves the phone paused. Checked on an emulator against a simulated receiver that
  speaks the Cast protocol, not yet on a real device; MikeTube with a TV not tried.
- [x] MikeTune: a song removed from the playlist (or the favorites) being played stayed in the queue and still came up. The
  queue was a copy made when the playlist was started. Removed songs now leave it at once, whether removed here or by
  the sync; the song playing finishes. Tested by unit tests only: to check on the phone.
- [x] MikeTune: a song added from an album (or from an artist page, which uses the albums) was saved as its music video, and
  showed up as such on another device after the account sync. YouTube Music's album pages give the video wherever
  one exists; the app labelled it as the album's song. The songs now come from the album's own playlist. Checked on
  the real answers for three albums (43 songs, 2 right before, 43 now); not tried on a phone yet. Songs saved before keep their video.
- [x] MikeTune and MikeTube: the "What's new" page still told about 4.4 (MikeTune) and 4.1 (MikeTube). Rewritten in the
  four languages. It now shows once each time its text changes, instead of following the version number: no old text
  after an update, and corrected notes do get shown.
- [x] MikeTune on TV (4.6.0, user asked): the same APK now has a remote-driven interface on Android TV and Google TV.
  Side rail with what's playing on top, home rows, library, search (songs, artists, albums, playlists; voice too), album,
  artist and playlist pages, a song menu (hold OK), QR code sign-in, and a full-screen player with lyrics, queue, effects
  and sleep timer. Tried on the TV with a debug build and no account: search, artist page, player, queue, song menu,
  Account, Settings. The player went from about 18 to 48 frames per second after lightening the wave and the cover's
  light; release build not measured. Still to try: a signed-in account with real playlists, voice search.
- [x] MikeTube (user asked): unfinished videos resume where you left them for your last 200 videos, like the history,
  instead of the last 10.
- [x] MikeTube on TV: the video froze when the buttons or the quick settings appeared. The video was drawn by the same
  thread as the interface, so each late frame of the interface held the video too. It now has its own surface, shown
  by the TV's hardware. Videos above 1080p also get their real definition: before, they were drawn at the
  interface's 1080p. Checked on an emulator with a local video (buttons, settings, back from Home), then confirmed on the TV.
- [x] MikeTune 4.5.1: the YouTube account sync put YouTube's suggestions into your playlists. Under a playlist of fewer
  than 100 songs, YouTube Music lists about 7 suggestions; they were read as its next page, so other songs came on
  top at each sync. Only the playlist's own list is read now, and the first sync takes out the suggestions still
  there. Playlists are also read four at a time, without those extra pages: the sync is shorter. Not tried on a
  real phone yet. MikeTube gets the same reading.
- [x] MikeTune and MikeTube, Android and Linux: the YouTube account sync mixed up the order of playlists. The app puts
  an added song on top, YouTube at the end, and only the songs were synced, never their order: a device that read the
  playlist from the account had the latest songs at the bottom. Several songs added at once were also sent in random
  order (Linux) or backwards (Android). The order is now synced both ways, moved songs included.
- [x] MikeTune for Linux: the settings icon is now the same sliders as in MikeTube.
- [x] MikeTube on TV: freezes when opening the comments or the quick settings. Android ran the app uncompiled on the TV
  (its own code had no compile profile; it has one now, used once the TV has been idle after the install), each comment's HTML was
  converted while drawing, and the whole player was redrawn 4 times a second for the time bar. Not measured on a TV yet.
- [x] MikeTube on TV: quick settings redone as a short menu (quality, audio language, subtitles, speed, autoplay, loop),
  each with its current value and its own list. Back returns to the menu.
- [x] MikeTube, phone and TV: choose the audio language of a dubbed video, and on TV the subtitle language too.
- [x] A video or song that YouTube refuses for a moment (error 403) is restarted up to 3 times a minute, instead of once and
  then staying stopped.
- [x] MikeTube on TV: staying 5 seconds on a video plays a silent 15-second preview of it in its card (Home,
  Subscriptions, Library, Search). Nothing goes to the history, and nothing plays while another video does.
- [x] MikeTube on TV: a 25 fps video switched the whole TV from 4K at 60 Hz to 4K at 25 Hz. The app picked the lowest
  matching mode, which phones don't have but TVs do, and ignored the TV's own setting. It now leaves the TV's mode
  alone, unless « match content frame rate » is set to « always » in the TV's settings; then never under 50 Hz.
- [x] MikeTube: casting to the TV opened a plain video player instead of the MikeTube app. A TV that had never been
  linked wasn't announced at all, so the cast picker only offered the TV's built-in receiver. Now any TV with
  MikeTube open shows up in the picker by itself, and the built-in receiver of that same TV is hidden. The first time,
  the TV shows a 6-digit code to type on the phone; after that it connects straight away. This only allows casting:
  nothing is synced. Tried with two copies of the app on an emulator (code, play, pause, seek, volume, video changed
  on the TV, stop), not yet with a real phone and TV.
- [x] MikeTube 4.3.0: direct cast between MikeTube on the phone and MikeTube on a linked TV. The TV shows up first in
  the cast picker, plays the video itself and stays connected: the phone shows its position and drives play / pause,
  seek, next, speed and volume; it follows what is picked with the TV's remote, sends its playlist along, and
  reconnects by itself after a network cut. (Before: only the video's address was sent.)
- [x] Cast to a Chromecast: the video in progress continues from where the phone was, not from the start.
- [x] Cast cut off at the first pause or song change (Android, MikeTune and MikeTube): play / pause / seek were
  written to the device from the main thread, where Android forbids the network; the write failed and the
  connection closed. Writes now go through their own thread.
- [x] MikeTune for Linux: Cast never really played behind a firewall (the device couldn't fetch the song from the
  computer, while the app looked like it was playing). The song is now served on a fixed port, TCP 47100, and if
  the device doesn't come for it within 12 s the app says so, with the port to open (`sudo ufw allow 47100/tcp`).
- [x] MikeTune for Linux: listening stats (Settings › Stats, as on Android): a journal of each song heard (time
  really played, heard through / partly / skipped), over 4 weeks, 6 months or all time: listening time with a
  chart per day / week / month and per hour, top artists, top songs, most skipped. Erasing the history empties
  them too. (No genres or tempo yet: they need MusicBrainz and the audio analysis.)
- [x] MikeTune for Linux: a Settings page (sidebar), as on Android where it makes sense on a computer: General
  (app language, YouTube Music region, lyrics translation), Music (sound quality when listening and for
  downloads, downloads' size on disk and deleting them all) and About (version, source code, MikeTube, credits).
- [x] MikeTune for Linux: « Export » on a downloaded list copies its songs into a folder picked with the desktop's
  folder dialog, one file per song named "Artist - Title" with title, artist, album, cover and lyrics inside (plus
  a `.lrc` file for synced lyrics), for other players.
- [x] MikeTune for Linux: when YouTube asks to prove we're not a robot (too many songs asked from one network), a
  clear message instead of yt-dlp's text, no second try that would ask again, and downloads rest half an hour
  ("paused" on the button); downloads now wait 8 to 20 s between two songs. Each downloaded song also keeps its
  cover and lyrics (fetched for the songs downloaded before), so they show without network.
- [x] MikeTune for Linux: the open player is lowered by Android's notch (a long flat arrow in a notch of the
  cover's color, top center) instead of a round button; movements: the player slides up from the player bar and
  back down, pages and the player's panels rise into place, centered windows grow in over a darkening veil, and
  the synced lyrics glide from line to line.
- [x] MikeTune for Linux: changing the volume while paused no longer lets a moment of the song out (the volume is
  now applied by the app before the output, not by the sound server).
- [x] MikeTune for Linux: songs start much faster (about 2.5 s instead of 8 to 10: the stream is resolved without
  YouTube's player script and read as soon as it's served, instead of waiting the announced delay), the next song
  is ready before the change (also in shuffle), and downloads: the ⤓ button of a playlist, the favorites or an
  album keeps its songs on the computer (they start at once, even offline), kept in line with the list.
- [x] MikeTune for Linux: the lyrics' Translate button (as on Android: each line in the Latin alphabet when it's
  written in another one, then translated into the app's language; the choice is kept), and "Listen on" (the
  Devices button of the player bar and the open player): this computer's sound outputs, a Bluetooth headset among
  them once paired, switched while playing, and the Cast devices of the network, as the Android app casts (without
  Google's services; the stream is served by the computer).
- [x] MikeTune for Linux, Flatpak: the YouTube account works there too (read-only access to the web browsers'
  profiles; yt-dlp imported from the bundled program), and the speed effects (Slowed, Sped Up, Nightcore, Lo-Fi)
  get their GStreamer element, built in the Flatpak.

- [x] MikeTune for Linux: the account's sync brought nothing back. Three causes: the library used to read
  playlists can't read the page of a playlist the account made any more (each failed after ~5 s, the sync took
  almost 2 minutes and brought no playlist); it could crash while fetching a visitor id, which left the sync
  "running" forever; and when a part failed, what the parts before had read was dropped while their memory was
  saved (the next sync would have taken those songs as removed here). Playlists are now read as on Android, the
  sync can't stay stuck, and what was read is always applied. A full sync of 18 playlists takes ~11 s.

- [x] MikeTune for Linux: signing in asks which account first when several (with a YouTube channel) are signed in
  the web browser, instead of taking the browser's default one. An account kept from before this asks once too.

- [x] MikeTune for Linux: with several Google accounts signed in the web browser, "Change account" on the Account
  page lists them (picture, name, @handle) and picks one; it was always the browser's first. The choice is kept.
  The library here becomes the new account's (emptied, then filled by the sync), so one account's lists never go
  to another. Accounts without a YouTube channel are shown greyed: YouTube doesn't give their lists.

- [x] MikeTune for Linux: a Data section on the Account page: "Erase the history" (Recently played emptied, For you
  starts over) and "Erase all data" (favorites, playlists, saved albums and artists, history, on this computer only).
  A second click confirms. Signed in, the account's lists come back at the next sync (it starts again from a merge).

- [x] MikeTune for Linux: the Account page's content sits in the middle of the panel (it was centered in a
  720 px column stuck to the left).

- [x] MikeTune for Linux: the audio effects, as on the phone. An Effects tab in the open player (and a button in the
  player bar, lit when an effect plays): the same 17 presets with the same sound (the Android DSP ported to Rust).
  A click picks an effect for the song playing; the pin keeps it for every song. Changing effect during a song
  crossfades in 2 s. Slowed / Sped Up / Nightcore / Lo-Fi change speed and pitch together, like a record. Under
  the player's buttons, what the sound is (codec · kb/s · kHz). Fixed on the way: seeking landed up to ~10 s
  before the asked place (the seek snapped to the stream's previous key point); it's exact now.

- [x] MikeTune for Linux: the Home's moods and live radios, as on the phone. A row of mood capsules (lofi, chill,
  jazz… remembered) and a "Live · <mood>" shelf of 16:9 cards with their LIVE tag and the heart when saved.
  Live radios now play (also from the favorites): GStreamer follows the HLS stream, the player shows LIVE in
  place of the progress bar, no seeking, no lyrics. Songs and radios don't mix in one queue.

- [x] MikeTune for Linux: the playlist page as on the phone. Add | Edit | Details under the header: Add opens a
  page to search songs or pick among songs suggested from the playlist (✓ takes one back out); Edit removes songs
  (⊖) and moves them (arrows); Details opens the playlist's menu (rename, pin, delete). A Sort button (my order,
  A–Z, artist, album; saved with the playlist, the Android ids) and a Suggestions section under the songs, where
  each song added with + steers the next ones. Added songs go on top, as on Android. The song playing shows
  moving bars in the lists, the tiles and the cards (still while paused).

- [x] MikeTune for Linux (user request: close the remaining gaps with the phone app): a song's menu (the ⋮ at the
  end of each row, or a right click): play next, add to queue, add to a playlist, start a mix, remove from the
  favorites or the playlist. A playlist's ⋮ button: rename, pin to top / unpin, delete (click twice). Album and
  artist pages get the Save / Saved capsule (saved albums sync with the account). The library page has the
  All / Playlists / Albums / Artists filters.
- [x] MikeTune for Linux (user request): the YouTube account, as on Android. Signing in uses the account of the
  user's web browser (its youtube.com cookies, read through the bundled yt-dlp, again at each launch: nothing
  secret is written by MikeTune, only which browser profile and the account's name and picture). The Account page
  shows the profile, the last sync, "Sync now" and "Sign out". The sync goes both ways like Android's: favorites ↔
  liked songs, playlists ↔ the account's own playlists (linked by id, matched by name the first time, renames both
  ways, deleted ones never imported again, video playlists left aside), saved albums ↔ the library's albums; a
  three-way merge against the last sync's base, with the same guard (more than half of a list to remove at once:
  nothing removed). Changes made here are sent 8 s after the last one; the account is read again every 15 min.
- [x] MikeTune for Linux (user request): lyrics in the open player, as on Android: YouTube Music's own for the
  song first (synced line by line, from its Android client), else LRCLIB (closest length within 8 s, synced first,
  then without "feat.", then a free search). Synced lyrics follow the song (the playing line larger and bright,
  the sung ones dimmer, kept in the middle of the panel); a click on a line goes there. Plain text otherwise.
  Fetched when a song starts, kept for the session.
- [x] MikeTune for Linux (user request): playlist covers are cached. The 2×2 mosaic of the first 4 pictures is
  made once into one 480 px JPEG (`~/.cache/miketune-rs/mosaics/`), kept until those 4 pictures change; at the
  next launch it is read from disk and only each playlist's first picture is downloaded (sidebar, tiles).
  Mosaics of deleted or changed playlists are removed at launch.
- [x] MikeTune for Linux (user request): the cover's colors stay in the player bar (tinted at 60 %) and the open
  player; the window behind the panels keeps the theme's warm gradient instead of the blurred cover.
- [x] MikeTune for Linux (user request): song recognition, as on Android. A microphone button beside the search
  field opens a window that listens up to 13 s (GStreamer `autoaudiosrc`, 16 kHz mono), sends the fingerprint at
  4, 7, 10 and 13 s and stops at the first answer; the music pauses while listening and starts again on close.
  The song is looked up on YouTube Music (its title and artist words must match, official audio first) and goes
  into the "Found songs" playlist (same `morceaux_trouves` file as Android); Play starts it with its radio.
- [x] MikeTune for Linux (user request): search suggestions while typing (YouTube Music's), in a glass list under
  the field; a click searches it. Typing in the Home's field goes on in the Search page.
- [x] MikeTune for Linux (user request): the search field sits on the Home's greeting line, at the right (where
  the phone has its search circles), and on top of the Search page; Ctrl+F focuses it (opening the Search page
  from elsewhere). The title bar shows only the title and the window buttons. (First tried in the title bar,
  then in a bar of its own under it.)
- [x] MikeTune for Linux (user request): thinner title bar, 36 px instead of libadwaita's 47 (buttons 8 px from
  the sides).
- [x] MikeTune for Linux (user report): shuffle and repeat didn't work from the desktop's media controls. MPRIS
  now publishes `Shuffle` and `LoopStatus` (Off ↔ None, One ↔ Track, All ↔ Playlist) and takes their changes.
- [x] MikeTune for Linux (user request): no horizontal scrollbars on the Home shelves. iced can't fade a region,
  so the cards fade one by one by where they are: a card whose center nears an edge gets fainter (down to 12 %)
  while the shelf goes on that way, which tells there's more (`App::fade`, offsets from `on_scroll`).
- [x] MikeTune for Linux (user report): scrolled covers and the scrollbar went over the glass panels' round
  corners. iced doesn't clip a container's content to its corners, so the scrolled list (Home, pages, search
  results, the open player's panel) now sits inset by `style::inset(radius)` (radius × (1 − 1/√2), rounded up),
  which keeps its rectangle inside the rounding.
- [x] MikeTune for Linux (user report): once a song played, the window's bottom corners went square and round
  corners showed at the top, under the title bar. iced 0.14's image shader reads per-corner radii in the opposite
  order of its quads (a 180° turn), so the blurred backdrop's bottom rounding was drawn at its top; the quick tiles'
  pictures and the mosaics' cells were rounded on the wrong corners too. `style::image_corners` gives images the
  turned radii.
- [x] MikeTune for Linux (Rust, user request): Home and the library, ported from `MusicHome.kt`. Greeting, quick
  tiles, For you (songs and mixes from the radios of your last songs and favorites), Recently played (a song plays
  again with its radio), Your library (new playlist, favorites, playlists with their mosaic cover, saved albums and
  artists) and Your favorites. Favorites, playlists and recently played use the Android app's file format; the
  Compose prototype's data is copied over on first launch. Pages for favorites, a playlist, a mix, an album or an
  artist (Play all, shuffle). The sidebar lists the playlists, its "+" makes a new one; the open player gets the
  heart and "Add to a playlist".
- [x] MikeTune for Linux (user report): the cover was blurry in the open player. Search results only list small
  covers; YouTube Music's image servers give any size asked in the address, so the player's cover is asked at
  1200 × 1200 (`music::large`, the Android app's `YTMusic.large` asks 544 for phones).
- [x] MikeTune for Linux (Rust, user request): the Android app's wide layout, ported to iced. Glass sidebar (mascot
  and name, Home / Search / Library / Account, then Favorites and playlists), player bar (song, shuffle / previous /
  play / next / repeat with the progress under them, lyrics, queue, volume with mute, open), and the open player in
  full window (cover framed in cream, title, progress, transport; Lyrics / Queue / About tabs on the right; Esc
  closes it), over a gradient from the cover's color. M PLUS Rounded font, the app's icons and mascot, the cover's
  dominant color (same rules as Android) tints the player bar. Shuffle and repeat (off / all / one) work. Home,
  Library, Account, Favorites and lyrics show "coming soon" until their logic is ported.
- [x] MikeTune for Linux (Rust, user request): MPRIS. The desktop's media controls (GNOME's media panel, media
  keys, headset buttons) show the song with its cover and drive play/pause, next, previous, seek and volume
  (`org.mpris.MediaPlayer2.MikeTune`, desktop entry `app.mikeneko.MikeTune`).
- [x] MikeTune for Linux (Rust, user request): the window frame follows the GTK theme. GNOME draws no frame on
  Wayland and winit's fallback ignores the theme, so the app draws its own header bar: libadwaita's
  `--headerbar-*` colors (or `@define-color headerbar_*`) from `~/.config/gtk-4.0/gtk.css`, light or dark as the
  desktop's color scheme says, the window buttons in the desktop's `button-layout`, rounded corners, a dimmed bar
  when unfocused, drag / double-click / right-click on the bar, resize edges. Reloaded when the stylesheet changes.
- [x] MikeTune for Linux: native install script and Flatpak, both as `app.mikeneko.MikeTune`.
- [x] MikeTune for Linux (Rust, user report): a song stopped after ~20 s and the next one started. At the edge of
  a 512 KB downloaded range the reader gave GStreamer fewer bytes than asked, which the demuxer takes for the end
  of the file. Reads now always return the full size asked (crossing into the next range), and the last 4 ranges
  are kept since the demuxer often steps back a little
- [x] MikeTune for Linux, native rewrite started (user request): Rust + iced in `linux/` (Wayland, Vulkan through
  wgpu). Search on YouTube Music, play from the results (next, previous, seek, volume, next song at the end), in
  frosted glass over the blurred cover of the playing song
- [x] MikeTube on TV (user request): the channel button in the player no longer stops the video. The channel
  page opens over it on a translucent background while the video keeps playing behind; Back returns to the
  video with its controls. Choosing a video on that page plays it
- [x] MikeTube on TV (user report): after a voice search the app jumped back to Home. Coming back from the
  voice window, focus re-entered the side rail, whose focus restorer picked the last rail item touched
  (Home, when the search was started from there), and rail items switch tab on focus. Entering the rail now
  always lands on the shown tab, and after another window closes the focus goes back into the screen
- [x] MikeTube on TV (user request): new player layout. Title, channel, views and date at the top left; at
  the bottom the time and progress bar, then the channel picture (opens its page), Description and the bell
  (subscribe) on the left, play/pause in the middle, like, dislike (shows fewer like it), comments and watch
  later grouped on the right with captions and settings. Up next peeks at the bottom and slides up when
  focused. Description, comments and settings (quality, speed) open in a panel on the right. Up from the
  progress bar now hides the controls
- [x] MikeTube on TV (user requests): the Search tab is back in the side rail (the Home bar and mic open it).
  The focus outline now follows each item's real shape: items declare it with `Modifier.focusShape` (circle,
  pill, chip corners; full-width settings rows get an outline inset inside their rounded card) instead of
  one radius for everything. Settings: coming back to the tabs lands on the last visited one; in About the
  header can take the focus so the page scrolls back to the top, and "Check" now says the result in a
  message (an up-to-date check used to change nothing on screen)
- [x] MikeTube on TV (user report): the channel page looked frozen. While it loaded it had nothing to focus,
  so the focus stayed on the hidden screen below and the arrows moved there. The page now has a
  Subscribe / Unsubscribe button from the first frame, and opening a page retries moving the focus onto it
- [x] MikeTube on TV (user request): search has its own page again. The bar and mic at the top left of Home
  only open it (OK: keyboard ready; mic: straight to the results). The page shows recent searches, YouTube
  suggestions while typing, then creators (OK opens the channel page) and videos, loading more while
  scrolling. Back closes the channel page, then the search page
- [x] MikeTube on TV (user report): the keyboard popped up as soon as the focus passed over the Home search
  bar. The bar is now only selected on focus; OK makes the field editable and opens the keyboard
- [x] MikeTube on TV (user requests): search field and mic moved to the top left of Home (the Search tab is
  gone; Back closes the results). The Account tab keeps only the essentials: the profile, the QR sign-in or,
  signed in, the last sync with "Sync now" and "Sign out". Settings drop what a TV can't use (custom colors
  from the touch color wheel, status bar, GitHub, import/export files, downloads, ambient mode, tutorial,
  back arrow). The focus outline now uses rounder corners (up to 28 dp, pill-shaped on small items) so it no
  longer sticks out past rounded corners. When the focused button disappears, focus goes back into the screen
  instead of landing on the side rail (which switched the tab back to Account)
- [x] MikeTube: signed in to YouTube, the profile shows the account's channel picture, banner (from the
  channel page) and name (when no nickname is set)
- [x] MikeTube on TV (user request): Subscriptions redone as channels on the left (All channels first, then by
  latest upload; focus picks one) and their videos on the right, with a "Channel page" button on top that opens
  the creator page (banner, avatar, subscribers, every video with paging). The side rail is fully opaque and
  no longer covers the screen: the screen on the right narrows while the rail is open
- [x] MikeTube (user request): a cast button next to the search loupe sends videos to MikeTube on a linked TV, over
  the app's own local protocol. It shows up when a linked TV announces itself on the network; once a TV is
  picked (orange button), every video opened on the phone plays on the TV, and a video already playing moves
  there at the same position
- [x] MikeTube on TV (user request): sign in with a QR code. The TV's Account tab shows a QR code (address, port
  and PIN of a local sync pairing in "account" mode); on the phone, Settings › Sync › Connect a TV scans it with
  the Google Play code scanner (no camera permission), opens the usual YouTube sign-in, and sends the new
  session's cookies to the TV inside the encrypted pairing. The phone keeps nothing, so the TV has its own
  session; both devices end up linked like a PIN pairing. Release builds crashed on "Connect a TV" (R8 full mode
  emptied ML Kit's reflective components, `SharedPrefManager` was null): keep rules in `proguard-rules.pro`
- [x] MikeTube on TV (user report: Account and Settings could only be scrolled): their rows were focused by the
  remote but Material's focus veil is invisible from the couch; on TV every ordinary button now gets a light
  fill and a cream outline when focused (`TvIndication`). The open side rail is opaque so content doesn't show
  through it. Settings tabs open as soon as the remote focuses them, like the rail (user request)
- [x] MikeTube on TV (user request, Android TV / Google TV, MikeTube 4.2.0): the same APK shows up in the TV
  launcher (banner, leanback, no touchscreen or microphone required) and switches to a remote-control interface:
  a side rail (Search, Home, Subscriptions, Library, Account, Settings) that opens with labels when focused, rows
  of videos under a large preview of the focused one, search with the TV keyboard, voice search and
  suggestions, and a full-screen player (OK play / pause, left / right 10 s, media keys, progress bar,
  previous / next video, captions, quality, Up next). Shorts are left out for now. The Google TV Streamer runs a
  32-bit userspace, so there is now an `armeabi-v7a` APK too; the updater takes the `-armeabi-v7a` asset on
  32-bit-only devices and the other one everywhere else
- [x] MikeTune for Linux (user request, Vulkan rendering without Compose Desktop's window): `--vulkan` and the menu
  entry "MikeTune (Vulkan)" open an SDL3 window (native Wayland) where Skia draws the same interface with Vulkan;
  touchpad scrolling by the pixel with inertia, compositor moves and resizes, fractional scaling; the usual
  window stays the default
- [x] MikeTune for Linux (user request, to tile it narrower): the window can shrink to 320 dp wide; taller than
  wide, it shows the phone's portrait layout
- [x] MikeTune for Linux (user report: the rounded window could no longer be resized, nor snapped by GNOME):
  moving and resizing now go through the window manager (`_NET_WM_MOVERESIZE`), like other frameless windows
- [x] MikeTune for Linux (user request): rounded window corners, with the app's own title bar (move, double
  click to maximise, minimise / maximise / close); the window can shrink to 830 × 200 dp (the phone's landscape
  layout shows below 840 × 500)
- [x] Wide layout for tablets in landscape and for the computer (MikeTune): at least 840 × 500 dp, the dock and
  the pill give way to a glass sidebar (tabs, favourites, playlists) and a player bar along the bottom (track,
  controls, progress, lyrics, queue, volume). The open player fills the screen: cover and controls on the left,
  lyrics / queue / about always visible on the right. Phones, in portrait and landscape, are unchanged
- [x] MikeTune for Linux (user report: still too small at max zoom): `installLinux` copied the app without its
  file permissions, so the runtime's `jspawnhelper` could not run and Java could start no program (`xrdb`, for
  the screen scale): the installed app stayed at ×1. Executable bits are now restored after the copy.
  `MIKETUNE_DEBUG=1` prints the scale actually applied
- [x] MikeTune for Linux (user report: a small window breaks the layout): the window can't go below 860 × 540 dp
  at the current zoom (it grows when zooming in), and zoom stops where that minimum would no longer fit the screen
- [x] MikeTune for Linux (user report: the import message never went away; no arrow to close the player):
  desktop messages now disappear after 2.5 s (4.5 s when long) on a visible bubble; the player in landscape gets
  the portrait's arrow notch on Linux only (`Platform.DESKTOP`, false on Android: the phone is unchanged)
- [x] MikeTune for Linux shows the app's real interface (user asked: the prototype had its own UI while the app
  already has a landscape mode). The app's screens are compiled as they are; Android APIs and phone-only files
  get desktop twins with the same names (Android app unchanged). Interface scale follows GNOME's (Xft.dpi) and
  can be zoomed with Ctrl + / − / 0 (user report: too small). See TECHNICAL-NOTES « MikeTune for Linux »
- [x] MikeTune for Linux, prototype (user asked): `desktop/` module, Compose Desktop. Reuses the app's YouTube /
  YouTube Music files, texts (4 languages), fonts and icons as they are; GStreamer for sound, MPRIS for media
  keys, Favorites and playlists in `~/.local/share/MikeTune`, `.mikeneko` import. `MusicIds.kt` split out of
  `Music.kt` (no Android in it). See TECHNICAL-NOTES « MikeTune for Linux »
- [x] MikeTune 4.4.9 (user report: songs added on the account landed at the bottom of a 207-track playlist,
  so adding them again only said « already in »): songs and likes the account sync brings in now go to the top,
  like an add made in the app (playlist additions reversed, the account lists them oldest first; liked songs
  kept in the account's newest-first order)
- [x] MikeTune 4.4.9 (user asked): voice commands in the car (and on the phone): « play … on MikeTune ». A
  playlist of that name, else a library song (whole title, and the artist if said), else YouTube Music's first
  song and its mix; nothing precise: what was playing resumes, else Favorites shuffled. The car screen also gets
  search (`SEARCH_SUPPORTED`; `onSearch` / `onGetSearchResult`: matching playlists, library songs, then YouTube
  Music songs, `recherche:<id>` items played with their mix). Voice arrives as a media item with only a
  `searchQuery` (session) or as `MEDIA_PLAY_FROM_SEARCH` (activity, declared by MikeTune only) (`VoiceSearch`)
- [x] MikeTune 4.4.8 (user asked): car mode. MikeTune declares itself as a media app for the car screen
  (`automotive_app_desc.xml` + `com.google.android.gms.car.application` in the tune manifest; MikeTube, video,
  doesn't). The car gets its own library root with two tabs, Favorites and a Playlists folder (playlists in a
  grid, tracks in a list); a watch keeps the old root. The car only reads `content://` artwork: `ArtworkProvider`
  serves the covers (YouTube image hosts only, cached, 400 files max) (`MediaLibraryTree`, `PlaybackService`)
- [x] MikeTune 4.4.7: with the translation on, lines that Genius writes as one (YouTube Music's « くりかえす »
  alone four times) are shown joined on one line (« くりかえす、くりかえす、… », at the first one's time) with its
  translation and romanization, as in lyrics that write it that way. Before (4.4.6), the translation sat under
  the first piece and the others stayed bare, so the album track and the official video still read differently
  (`LyricsJoin`)
- [x] MikeTune 4.4.5: Genius translations were wrong when our lyrics split a Genius line into several lines
  (YouTube Music's lyrics write « くりかえす » or « ふらくたる » alone four times where Genius has one line): each
  piece looked enough like the whole line to take its whole translation (« 'Round and 'round » under every
  « くりかえす »), so two versions of the same song (album track, official video) showed different translations.
  Now consecutive lines that make up a Genius line get its translation once (under the first, nothing under the
  others), a line only takes the translation of a Genius line of similar length, and a section split into more
  lines than its translation puts one translated line at the start of each repetition (`GeniusLyrics.align`)
- [x] MikeTune 4.4.5: an artist's picture could be an album cover. YouTube Music's artist page for some artists
  is their auto-generated « - Topic » channel, whose header image is an album cover (rusino: the « FOUND FOOTAGE »
  single). The artist page now uses the profile picture of the artist's YouTube channel (WEB `browse`,
  `channelMetadataRenderer.avatar`: for a Topic channel, the picture of the artist's own channel), YouTube Music's
  image only as a fallback; a saved artist keeps the new picture (`YTMusic.channelAvatar`,
  `MusicLibrary.updateAvatar`)
- [x] MikeTune 4.4.5: the official music video of a song could never be found: the Songs search only returns
  album tracks (ATV), and the video (OMV) can have another sound, cover and title (e.g. a Japanese album title
  and an English video title). The Songs search now also asks YouTube Music's Videos tab (in parallel) and puts
  each official music video right under its song (same artist, and same title or duration within 2 s); official
  videos without a song come last (5 at most). They are labelled « Music video » in track rows
  (`Music.search`, `YTMusicParser.withClips`, `TrackRow`)
- [x] MikeTune 4.4.4: artists saved in MikeTune showed up in MikeTube's subscriptions. Following an artist on
  YouTube is a channel subscription: the artist sync subscribed the account to each MikeTune artist, and
  MikeTube's subscription sync brought them in (and MikeTube's channels could come back as MikeTune artists).
  MikeTune no longer syncs artists with the account (`AccountSync.run`); they stay in the app (and its GitHub
  sync). Subscriptions already made are left alone (the app can't tell them from ones made on YouTube):
  unsubscribing in MikeTube removes them from the account and no longer touches MikeTune's artists.
- [x] MikeTune 4.4.4: song search falls back to YouTube Music's unfiltered search when the Songs tab finds
  nothing (nightcore, remixes, fan uploads that only exist as videos), official tracks (ATV) first. The unfiltered
  response puts each result in its own `itemSectionRenderer` (checked on a live response) and starts the second
  column with the result type (« Song • », « Video • »), dropped (`YTMusic.songs`, `YTMusicParser.searchItems`,
  `song(typeLabel)`, `officialFirst`). Radios already took the official version of each entry (`counterpart`)
  and replaced a non-official seed by its official track.
- [x] MikeTune 4.4.4: lyrics of an official track (ATV) use its artist and title as they are. Before, a title like
  « Song - Remastered 2011 » was split at the dash and « Song » was sent as the artist (`guessSong(official)`)
- [x] MikeTube 4.1.1 / MikeTune 4.4.3 (user asked): the glass buttons (player controls, captions, top bar…) and
  the jelly cards press like the music player's buttons: pushed in as a whole with a light vibration, then a
  jelly rebound, fully visible even on a very quick tap. Before: squashed downwards like a drop
  (`LiquidGlass` press, `jellyClickable`)
- [x] MikeTune 4.4.3: the account sync imported every playlist of the account into MikeTune, video playlists
  included (the account doesn't tell music from video playlists). An account playlist is now imported only if at
  least a quarter of its items are official music (album tracks, official music videos: `musicVideoType` ATV / OMV
  / OFFICIAL_SOURCE_MUSIC); the others are remembered (`ignorees:` in the sync prefs) and never fetched again.
  Deleting in MikeTune a video playlist imported before only removes it from MikeTune: it stays on the account
  and in MikeTube (`AccountSync.playlists`, `musical`)
- [x] MikeTune 4.4.3 / MikeTube 4.1.1: playlists deleted in the app came back with the YouTube account sync.
  After deleting a playlist on the account, the sync forgot it; the account still lists a deleted playlist for a
  while (or the deletion didn't take), so the next full sync imported it again. Deleted playlist ids are now
  remembered (`effacees:` in the sync prefs, last 500): never imported again, and deleted again on the account
  while it still lists them (`AccountSync.playlists`)
- [x] MikeTune 4.4.2 / MikeTube 4.1.0 (user asked, from a screen recording): the tab dock's selection is a glass
  capsule. Finger down, it swells into a bubble taller than the dock (it overflows), magnifies what is under it
  like a lens (a zoomed copy of the tabs + the glass shader's magnification on Android 13+) and follows the
  finger from tab to tab; released, it settles on the nearest tab, selects it and flattens back. A tap: it
  swells, travels and settles. The tab under the bubble takes the theme colour. Tabs keep their accessibility
  click (semantics). The landscape rail keeps the cream drop (`FloatingDock.kt`: `BubbleDock`)
- [x] MikeTune 4.4.2 (user reported): leaving the search by the Home / Library tab could leave the old text in
  the search bar: the keyboard sent back the word being typed (end of composition) right after the search was
  cleared. The field now ignores input once the search is closed, and opening the search always starts empty
- [x] MikeTune 4.4.2 (user didn't like the halo, asked for an ambient « smart lighting »): the light around the
  player's cover is now a blurred, enlarged, slightly more saturated copy of the cover behind it (each side glows
  with its own edge colour, like a TV backlight), breathing with the bass and pulsing on beats; no more additive
  white AGSL liquid halo (shader removed). Before Android 12: a glow in the cover colour
- [x] MikeTune 4.4.2 (user asked): 14 dp between the scrolling title and the cross / heart (it ran right up to them)
- [x] MikeTune 4.4.2 (user: keep the frosted glass, not opaque): the open music window keeps the frosted glass
  (the blur), only the liquid edge refraction fades out as it opens; the solid fill of 4.4.0 is gone
  (`LiquidGlass(liquid)`: 0 = blur only, no refraction shader)
- [x] MikeTune 4.4.2 (user asked): the player's layout reaches the bottom of the window, 8 dp above it so the actions tray isn't clipped (no « Artist » peek; the
  details are still there by scrolling), with more room between the arrow and the cover; the spectrum wave
  refracts the window's own background instead of the page behind it (bits of the page showed through it now
  that the window isn't glass)
- [x] MikeTune 4.4.2 (user asked): a longer, flatter arrow in a seamless notch in the cover colour (slightly darkened) hanging from the window's top edge (inward-curved joins), drawn above the cover's halo where it got lost, and a bigger
  cover: tighter spacing around it, under the progress bar and above the actions tray, and a smaller details
  peek (44 → 36 dp)
- [x] MikeTune 4.4.2 (user: the tab dock must not hide): the tab dock stays visible with the player open, and
  sits lower (bottom margin 20 → 6 dp); the capsule and the open window follow it down (`TAB_DOCK_BOTTOM`,
  `MUSIC_DOCK_BOTTOM` 98 → 84 dp). The window stops above the dock again (`windowBottom` = the capsule's bottom)
- [x] MikeTune 4.4.2 (user asked): the sound line (codec, bitrate, sample rate, and the output: Bluetooth device,
  headphones or cast device) sits between the Devices button and the moon, on two centred lines (the « Playing
  on … » capsule under it is gone, the Devices button turns orange instead); the song title is one scrolling
  line (`basicMarquee`); a wide, flat bare arrow is back at the top centre to fold the player, with some room between it and the cover
- [x] MikeTune 4.4.1 (user: the cover was still the same size): the cover was limited by the height, not the
  width. The open music window now reaches the bottom of the screen (`WindowGeometry.windowBottom`; the tab dock
  slides away while the player is open), ~88 dp more for the cover
- [x] MikeTune 4.4.0 (user asked): no more minimize arrow in the music player (nor the « Music » label next to
  it): the cover takes the room. The player still closes by swiping down, with back, or by tapping above it
- [x] MikeTune 4.4.0 (user asked): the sleep timer and cast buttons moved under the playback controls, symbol only
  (theme colour when active). Cast became a broader « Devices » button: « Listen on » lists this phone (speaker,
  wired headphones or the connected Bluetooth device, read from `AudioManager` without Bluetooth permission),
  « Bluetooth » (an app can't connect a Bluetooth device itself: it opens the system output switcher on
  Android 14+, `MediaRouter2.showSystemOutputSwitcher`, else the Bluetooth settings), then the Wi-Fi cast
  devices; tapping this phone stops casting (`player/AudioOutputs.kt`, `DevicesButton`, `CastPicker(outputs)`)
- [x] MikeTune 4.4.0 (user asked): bigger cover in the music player (full content width instead of 90 %, less
  space above and below); the « Not for me » cross is hidden on a liked song and comes back when the heart is
  removed
- [x] MikeTune 4.4.0 (user reported): playlist total times were wrong because some songs had no duration
  (imports, sync, older versions). Missing durations are now found when a playlist or the favourites open: from
  the listening journal first, then from YouTube Music (`YTMusic.duration`: « next » with only the video id
  returns just that song with its length; 4 at a time, saved in batches of 16 so the total updates as it goes),
  and the player saves the duration of a song that had none when it plays (`data/TrackDurations.kt`,
  `Playlists/Favorites.fillDurations`)
- [x] MikeTune 4.4.0 (user asked): the open music window is no longer liquid glass: the glass fades out as the
  window appears and a solid fill in the cover colour takes its place (no refraction or blur to compute while
  it's open); the closed capsule stays glass (`LiquidGlass(glass, solid)`)
- [x] MikeTune 4.4.0 (user asked): the capsule's vinyl is back on real turntable speeds instead of following the
  song's tempo, set by the audio effect: 16 rpm in Slowed, 45 in Sped up, 78 in Nightcore, 33⅓ otherwise,
  easing from one to the other (`vinylSpeed`)
- [x] MikeTune 4.4.0 (user asked): a « Suggestions » section at the end of each of your playlists: 6 songs that
  could fit, each with a + on the right. Adding one puts it in the playlist and the suggestions refresh, steered
  by what you picked: the songs added from the suggestions are the heaviest seeds (the latest the most), then
  the 2 newest songs of the playlist and a few random ones. Candidates come from the seeds' YouTube Music radios
  (cached, so an add only fetches one new radio) and are ranked by `Recommender.rank` (listening journal,
  2 per artist), without « Not for me » songs (`data/PlaylistSuggestions.kt`, `MyPlaylistContent`)
- [x] MikeTune 4.3.2 (user asked): the 5 playback buttons (shuffle, previous, play/pause, next, repeat) keep only
  their symbol, bigger (30 / 42 / 62 / 42 / 30 dp), with no background, shadow or rim (`NeuButton(bare = true)`);
  the press still sinks, bounces and vibrates. Active shuffle/repeat: theme colour with a dot below. The other
  player buttons keep the Material look
- [x] MikeTune 4.3.2 (user asked, after the jelly and pop tries): the music player's buttons are simple Material
  ones: a solid tonal fill (the play button in the theme colour), a little light and shadow (a soft hardware
  shadow, a light top / dark bottom gradient) and a rim in a dynamic colour: the cover colour made vivid
  (`vivid`, `LocalNeuAccent`), so it changes with the song. Same sink-and-bounce press as before
  (`Neumorphic.kt`: `tonal`, `NeuButton`). The actions tray is a lighter tonal plate with the same rim
- [x] MikeTune 4.3.2 (user asked for something « pop » after trying jelly buttons): the music player's buttons
  are cartoon "pop" keys: a flat face in a bold colour (the play button in the theme colour, the others in a
  light tone of the cover colour) with a lighter band at the top, a crisp white shine at the top left and a
  dark rim, sitting on a darker 5 dp edge that gives the thickness. Pressing moves the face down onto its edge
  (micro vibration), releasing pops it back slightly higher before it settles; quick taps play it all. Flat
  fills only: no blur, no soft shadow (`Neumorphic.kt`: `pop`, `NeuButton`). The actions tray is a flat pop
  plate with a 3 dp edge and no shine
- [x] MikeTune 4.3.2 (user asked): Slowed + Reverb with the voices a bit more forward: +3 dB presence bell
  around 2.5 kHz (Q 0.8), pre-gain −2 → −2.5 dB against clipping
- [x] MikeTune 4.3.2 (user asked): a « Not for me » cross next to the heart in the music player: the song isn't
  suggested for 30 days (For you, generated mixes, YouTube Music radios, autoplay), then comes back; the player
  skips to the next song. `data/NotForMe.kt` (prefs `pas_pour_moi`: track key → end of the ban), filtered in
  `Music.mix` and `MusicForYou` (whose cache key follows `NotForMe.version`)
- [x] MikeTune 4.3.2 (user asked, from a reference picture of glossy candy buttons): the music player's
  neumorphic buttons became jelly buttons: a solid domed colour (the play button in the theme colour, the
  others in a lighter tone of the cover colour), lighter at the top, darker towards the edges and the
  bottom, a bright highlight that follows the button's outline (an arc inset from the edge, strongest at the top right, fading away), a soft hardware shadow below. No blur and no
  `setShadowLayer` (lighter for the GPU). Pressed: sinks a bit and darkens. The play button stays round
  while playing (no more rounded square). Puffier (user asked for more 3D): a clearly lighter core, much darker edges and bottom, a
  thick dark rim, a stronger shadow. Tap feedback: the button sinks into the screen (smaller from its
  centre, smaller shadow, a bit darker) with a micro vibration, then bounces slightly bigger and wobbles back
  like jelly; a very quick tap still plays it all (the
  press finishes before the rebound). The actions tray is a flatter
  jelly (`Neumorphic.kt`: `jelly`, `jellyTone`, `NeuButton`)
- [x] MikeTune 4.3.1 / MikeTube 4.1.0 (user asked): no more rainbow fringe (per-colour offset) in the liquid
  glass shader (`LiquidGlass.kt`) nor in the spectrum wave (`LiquidWave.kt`): it couldn't be seen; one
  texture read instead of three
- [x] MikeTune 4.3.1 / MikeTube 4.1.0 (user asked): lighter liquid glass for the GPU, with a more convex edge:
  no texture read past the bezel's maths in the flat middle, the rounded box's normal computed directly
  (4 extra distances per pixel before), the bend reaches deeper into the bezel (`s²` instead of `s^2.5`)
  and is 1.5× stronger. If the new AGSL doesn't compile on a phone, the previous shader is used
  (`LIQUID_GLASS_AGSL_SAFE`). Not seen on a screen yet: to check on the phone
- [x] MikeTune 4.3.0 / MikeTube 4.1.0 (user asked): optional YouTube account through a WebView sign-in, with a
  warning first (unofficial apps may get the account suspended). Two-way sync (MikeTube: subscriptions,
  liked videos, Watch later, video playlists; MikeTune: liked songs, playlists, saved albums, artists) and,
  once signed in, the account's recommendations for the video home and the music « For you ». Not tested
  against a real account by the developer side: to check on the phone (`YouTubeAccountTest`)
- [x] MikeTune 4.2.0 (user asked): better music recommendations: a listening journal (listens to the end,
  partial listens, skips) and a local ranking of the YouTube Music radios of the best-loved tracks (shared
  suggestions first, liked artists up, skipped ones down, 2 per artist, some discovery); smarter mixes and
  rediscoveries (`ListeningJournalTest`, `RecommenderTest`)
- [x] MikeTune 4.2.0 (user asked): music genres of artists from MusicBrainz (playlists sorted by genre, genre
  mixes) and listening stats in Settings › Stats (time per day/week/month and hour, top artists, songs and
  genres, most skipped, tempo and keys) (`GenresTest`, `ListeningStatsTest`)
- [x] MikeTune 4.2.0 (user report): the queue, lyrics and add-to-playlist buttons of the music player looked
  alike (three icons made of horizontal lines) → a stack of cards, a microphone, a circled « + » (`MkIcons`)
- [x] MikeTube 4.0.1 (user asked): its own launcher icon — a calico cat head shaped like a play button (rounded
  rectangle whose top corners become ears, red play triangle, whiskers) on red; vector foreground and themed-icon
  layer in `src/tube/res` (inside the 66 dp safe zone). Kept as an evocation, not a copy of YouTube's logo
- [x] MikeTune 4.2.7 (user asked): 2 s transitions between audio presets, to hear the change. In
  `PresetAudioProcessor` the old sound (its effect chain, or the dry sound) fades into the new one over 2 s
  (was 8 ms), on a smoothstep curve; switching again mid-fade keeps every leaving sound at its current share
  (`Leaving` layers, the new one's share placed with `unsmooth`), all fading at the same rate (at most 4), so
  quick switches never jump. The preset speed / pitch (Slowed, Sped Up, Nightcore, Lo-Fi) glides over the same
  2 s (`PlayerHolder.fxSpeed`, 40 ms steps, only while playing). (`switchingPresetFadesOverTwoSeconds`; the
  « no jump » test still passes with switches every 0.1 s)
- [x] MikeTube 4.0.3 (user asked): in the video player (not full screen), the settings button moved from the
  bottom row to the top right, next to the autoplay switch (`PlayerScreen`)
- [x] MikeTune 4.2.8 (user asked): an audio effect tapped plays for the current song only; holding a finger 3 s
  on it keeps it for every song (the row fills with orange, a vibration, a pin on the kept effect, saved as
  before in `lecteur/effet_audio`). `PlayerHolder.keptPreset` + `presetTrack` (the song a tapped effect was
  chosen for); `watchPresetTrack`: on another song the kept effect comes back (same 2 s transition).
  `PresetRow` (main, `ui/components`) is shared by the music player's effects sheet and the player settings
  page; TalkBack: click = this song, long click = keep. Then (user asked): leaving the app resets to Normal — the
  kept effect is no longer saved (`effet_audio` removed at launch, dropped from the settings backup), and
  `reset()` (app swiped away from recents) puts everything back to Normal
- [x] MikeTune 4.2.7 (user report: the sound crackled during preset transitions): every playback-speed change
  makes ExoPlayer drain and `flush` its audio processors (`DefaultAudioSink.setAudioProcessorPlaybackParameters`
  → `setupAudioProcessors`); the 2 s speed glide changed it every 40 ms, so `PresetAudioProcessor` reset its
  reverb and ended its fade 25 times a second. While the speed glides (`AudioEffects.gliding`, until 600 ms after
  the last step) `onFlush` keeps the chains and the fade; steps every 80 ms
- [x] MikeTune 4.2.7 (user asked): the playlist the music comes from shows the dancing bars (`PlayingBars`) like
  the song playing — library rows (`CollectionRow(playing)`), home cards (`SquareCard(playing)`, bars on the
  cover) and quick tiles, for favorites, your playlists and your mixes. `PlayingFrom`: a list plays if the song
  playing is in it and all its songs are in the queue; the biggest such list wins (a playlist whose songs are
  all in the favorites)
- [x] MikeTune 4.2.7 (user report: with crossfade the sound cut when the next song took over): the crossfade
  followed the songs by their index in the player's list, but at the transition `adoptPreloaded` removes the
  older kept song and every index moves back by one — the fade loop then thought the old song was still
  playing (same index), put the main player back to full volume at the start of the next song and muted the
  second player. Songs are now followed by `MediaItem`. `handOver` no longer gives up while the main player
  loads after its seek (15 s instead of 3, the second player keeps playing), and its last try (6 now) also ends
  with a fade (400 ms) instead of a dry seek that cut the sound
- [x] MikeTune 4.2.7 (user report: Slowed + Reverb a bit too muffled): the 10 kHz low-pass (biting from about
  5 kHz, on top of the ×0.85 pitch drop) is removed, +3 dB high shelf above 5 kHz, low shelf +2 → +1 dB
- [x] MikeTune 4.2.6 (user report: the chorus of « ループザルーム » kept the machine translation though Genius has
  it): Genius' original chorus has 6 lines, its English translation 4, our (LRCLIB) lyrics 4 — sections with
  different line counts were dropped. `GeniusLyrics.blocks`: those sections as (whole text key, translated
  lines); `align` gives them to as many of our consecutive non-blank lines whose joined text is the section's
  (exact or Dice ≥ 0.85), every occurrence (`GeniusLyricsTest`; the song: 21/29 → 29/29 lines from Genius)
- [x] MikeTune 4.2.5 (user report: the same song twice in the favorites, with two covers — the official song
  from the artist page and the music video proposed by « For you »): MikeTune's mixes (player auto-mix, « For
  you » radios, playlist suggestions) now come from YouTube Music's radio (`YTMusic.radio`: `next` with
  `RDAMVM<id>`, parsed by `YTMusicParser.radio`, continuation in a `Page("ytmusic:radio", token)`), not from
  YouTube's RD mix (music videos). That radio follows the type of its seed, so a seed that isn't an official
  song is first replaced by its official song (`YTMusic.songVersion`: same artist, same title key or same
  duration ± 2 s); the seed and its official version are dropped from the result. « For you » also skips other
  versions of songs you already have (`SongVersions`: same artist, and same title without « Artist - » / version
  mentions, or same duration ± 1 s when one of them isn't official) and keeps each song once. `titleKey` also
  drops « (avec / con / mit …) ». MikeTube keeps YouTube's mixes (`Flavor.MUSIC_RADIO`). (`SongVersionsTest`;
  parser checked on saved responses: song seed → 50 official songs, clip seed → clips, hence `songVersion`;
  checked on the emulator: the auto-mix of « アイドル » is all official songs with album covers)
- [x] MikeTune 4.2.4 / MikeTube 4.0.2 (user report: the tutorial no longer fit): each app has its own pages
  (`Flavor.TUTORIAL_PAGES`, `TutorialPage` public in `update/Tutorial.kt`); the welcome page shows the app's boot
  logo (the spinning vinyl in MikeTune, the cat in MikeTube). MikeTune: no more video-player gestures,
  SponsorBlock or « For you » topics; new pages Lyrics (synced, Latin alphabet, translations) and Sound
  (effects, crossfade), stats on the Music page (`src/tune/res/values*/strings_tuto.xml`). MikeTube: no more
  music page, no music-playlist import line. Checked on the emulator
- [x] MikeTune 4.2.4 (found while checking Genius): no lyrics for songs whose title has the guest in YouTube's
  language, « ループザルーム (avec Hatsune Miku) » — `stripFeat` only knew « feat. / ft. ». It now also drops
  « (avec / with / con / com / mit / met / z / с … ) », in brackets only (`GeniusLyricsTest`)
- [x] MikeTune 4.2.4: Genius search more forgiving — title compared without brackets / « feat. », artist written
  differently (« ルシノ » for « rusino ») accepted when the title is identical on the first hit, and when the search
  only returns Genius translation pages, their `translation_of` relation leads to the song; the app-language
  translation is skipped for the English one when it can't be aligned. The lyrics source line says
  « Translation: Genius community » when Genius gave lines (2 lines allowed). Checked in the app on the emulator
  (rusino, « ループザルーム »: 21/29 lines from Genius' English translation, then into French)
- [x] MikeTune 4.2.3 (user report: a wrong translation of Japanese lyrics): human translations from Genius for
  lyrics in kana / kanji / hangul (`GeniusLyrics`, `GeniusLyricsTest`) — search by artist + title, the song's
  `translation_songs` in the app language else English (then English → app language by the machine
  translator), lyrics pages read with jsoup, original and translation paired section by section, our lines
  matched on Genius' original lines (exact, else bigram Dice ≥ 0.6); unmatched lines keep the machine
  translation. Checked live on a YOASOBI song: Spanish 56/56 lines, English 27/56 (via repeated choruses)
- [x] MikeTune 4.2.2 (user asked): new boot animation for MikeTune — the vinyl of the icon instead of the cat, on
  Android's splash screen (`src/tune/res/drawable/splash_icon.xml`, 160 dp of 288) then in `BootScreen` at the same
  place, where it spins up like a turntable to 33⅓ rpm while its sheen stays still (`ui/BootVinyl.kt`,
  `Flavor.BootLogo`); MikeTube keeps the cat. Also: MikeTune never called `BootScreen.ready()`, so the boot screen
  always stayed its 4 s maximum; the music home now calls it
- [ ] MikeTune 4.2.1 (user report: the crossfade was bad): redone the way the user describes it — the current song
  plays to its natural end in the main player while fading out, the next one starts from the beginning in a second
  player while fading in; then the main player takes the next song over, muted, lined up on the second player
  (measured seek latency, ≤ 12 ms) and crosses over in 120 ms. Before, the leaving song was restarted in the second
  player at the start of the fade, an audible splice — to check by ear
- [x] MikeTune 4.2.1 (user asked): a new launcher icon for MikeTune, drawn by the author (a vinyl record with a
  calico cat head on the label, pink background), polished (calico colours, grooves, soft sheen, each ear in one
  piece); source `docs/miketune-logo.svg`, bitmap foreground and themed-icon layer in `src/tune/res`; MikeTube
  keeps the cat head
- [x] MikeTune 4.2.0 (user report): the player's artist card kept the previous artist's photo after a track
  change (and the artist page opened from it showed that artist's name over the new artist's songs):
  `produceState` keeps its value when its keys change, and only fetched when the value was null → keyed on the
  artist id
- [x] MikeTune 4.2.0: a full-screen music player was tried (edge to edge, dock sliding away) and removed: the
  user preferred the window
- [x] MikeTune 4.2.0 (user report): the progress bars were still not smooth in 4.1.0 (the player position re-read
  every frame moves in small irregular jumps) → constant advance from an anchor, frame time and playback speed
  (`smoothPlayerProgress`)
- [x] MikeTune 4.2.0 (user report): the music search stayed open with its text and results after leaving
  Music (Account tab, settings): now closed when leaving

- [x] MikeTune 4.1.0 (user asked): lyrics saved with downloads (embedded in files, stored for offline playlists /
  albums); vinyl tempo effect exaggerated; smooth progress bars (player + pill). To check by ear/eye on the phone
- [x] MikeTune 4.1.0: no more yt-dlp / Python / ffmpeg in MikeTune (user asked, ~47 MB less): downloads keep the
  original Opus or AAC with tags and cover, written by the app; MP3/FLAC dropped for now (user: maybe later)
- [x] 4.0.0: one GitHub repository per app (Radinux/MikeTune, Radinux/MikeTube, same code in both); updates and
  About links follow; Radinux/Mikeneko archived after a last release (MikeTune 4.0.0) that moves Mikeneko 3.x over
- [x] 4.0.0: each app keeps only its own code (user asked): the music UI moved to `src/tune`, the video UI to
  `src/tube`, one `MikenekoRoot` per app, shared code reaches the app through `Flavor`; dead code removed
  (music/video "parking", old video home feed, unused helpers, icons and 13 unused strings, unused imports)
- [x] 4.0.0: Spanish and Japanese app languages, in MikeTune and MikeTube (user asked): `values-es` / `values-ja`
  (strings, plurals, search arrays, per-app `strings_name.xml`), `AppLocale.LANGUAGES`, more content regions
  (MX, AR, CO); decimal comma in Spanish (`AppLocale.decimalComma`); Japanese counts in 万/億
  ("15万回視聴"). Lyrics sheet: translate button on the left, sync button on the right
- [x] Wrong artist / album and "- Topic" names in the music: search, albums and artists from YouTube Music
  itself (4.0.0), canonical song metadata never replaced by the video's
- [x] Download saved albums (4.0.0)
- [x] Different covers for the same song in search, artist pages, library and player (4.0.0)
- [x] Artist pages: duplicates, clips and compilations before the official album tracks (4.0.0)
- [x] Swiping the music pill in a playlist went back to the same early track every time (4.0.0): the
  drag gesture (`pointerInput(canSwipe)`) kept the neighbors from when swiping became possible; it now
  calls the current handler (`rememberUpdatedState`) and targets the expected queue position
- [x] 4.0.0: the "Romanized" capsule becomes a translate icon button (user asked): on → under each line the
  romanized version (non-Latin scripts) then the translation into `AppLocale.language()`
  (`data/LyricsTranslator.kt`: one POST per song to a free keyless web translation endpoint, `sl=auto`, lines
  joined by "\n" and split back, one line at a time if the count differs; detected language at index 2;
  nothing shown when it is already the app language). Saved (`paroles`/`traduire`, off by default), cached 6 h
- [x] 4.0.0: lyrics sheet footer squashed the lyrics once the Romanized button was there (seen on the phone):
  the source text had `weight(1f)` next to two buttons, got ~0 width and wrapped one letter per line → a
  row taller than the sheet. Buttons now in a right-aligned `FlowRow`, the source on its own single line.
  Romaji: a word ending in っ lost it before the next word (終わっ + た → "owata") → carried over ("owatta")
- [x] 4.0.0: romanized lyrics under each line (user asked; Japanese with kanji chosen, +13 MB): `data/Romanizer.kt`;
  Japanese (lyrics with any kana) → `JapaneseReadings` (tune flavor: Kuromoji IPADIC tokenizer, readings in
  context, `SoftReference`, R8 keep: it loads its .bin next to its classes; tube flavor: stub) → own Hepburn
  (`kanaToRomaji`: digraphs, っ doubles, ー repeats the vowel; particles は/へ/を → wa/e/o; auxiliaries and
  suffixes glued to their word); other scripts → ICU `Any-Latin` (API 29+). Toggle saved (`paroles`/`romanise`,
  on by default), computed on `Dispatchers.Default`. Packaging excludes Kuromoji's duplicate META-INF files
- [x] 4.0.0: lyrics from YouTube Music first (`YTMusic.lyrics`): WEB_REMIX `next` gives the lyrics tab
  (`MPLYt…`); its `browse` with the `ANDROID_MUSIC` client (7.27.52) returns `timedLyricsData` (line + start
  ms, "♪" → empty line); the web client only gets plain text (`musicDescriptionShelfRenderer`). Order:
  YouTube Music synced > LRCLIB synced > YouTube Music plain > LRCLIB plain; cached by video id
- [x] 4.0.0: pill vinyl speed follows the music (user asked): `BeatDetector.tempo` = median of the
  intervals between the last bass hits (< 10 s, ≥ 6 intervals), each folded into 80–160 BPM; detection now
  runs with the player closed too, on its own sample clock (`clock`; `AudioSpectrum.written` only moves
  while the player is open), beat events for the screen only recorded while it's open; tempo forgotten
  12 s after a flush with no measure (no hits). `DockVinyl`: × tempo/120 (0.67–1.33) × `playbackSpeed()`,
  eased over ~1 s. TEMP `beats.csv` journal removed. Test: `BeatDetectorTempoTest` (synthetic kicks)
- [x] 4.0.0: the 60 Hz request was ignored, the phone kept MikeTune at 120 Hz (perfetto: ~120 frames/s,
  RenderThread ~8 ms per frame, so about half missed the 8.3 ms budget → stutter, worst while opening /
  closing the player). The window asked for the 60 Hz mode (display manager: base mode 60, render range
  0–60) but on Android 15+ `AndroidComposeView` overwrites its `requestedFrameRate` every frame with the
  votes of its layers (none → no preference). Now `Modifier.preferredFrameRate(DisplayRate.rate)` at the
  Compose root (every layer votes the wanted rate), `preferredRefreshRate` on the window, and touch boost
  off (`setFrameRateBoostOnTouchEnabled(false)`)
- [x] 4.0.0: freezes (200–450 ms frames, UI thread) when opening / closing the music player, worse when
  spammed: every `LiquidGlass` (~15 in the player), the wave and the cover halo compiled their own AGSL
  `RuntimeShader` when they appeared, on the UI thread. Now one shader per kind for the whole app
  (`sharedGlassShader`, `sharedWaveShader`, `coverLightsShader`), compiled once in the background at app
  start (`warmUpGlassShaders`, `warmUpCoverLights`). Sharing is safe: each user sets its uniforms then
  builds its `RenderEffect` right away on the UI thread, and the effect copies them
- [x] 4.0.0: app display at 60 Hz (`DisplayRate.APP_HZ`, was 90: the 15 ms wave gate then drew every
  other frame, ~45 fps) and no 30 fps slow-down under the phone's overlays (`WAVE_SLOW_FRAME_NANOS` and
  `ui/SystemOverlay` removed); stable on the phone
- [x] Swiping back to a searched song in its auto-mix played another track (4.0.0): the frozen gesture
  kept the mix's last track as "previous" (the queue wraps around), and "previous" at the start of a mix
  also wrapped to its end. At the seed, swiping back / previous now restarts the seed

- [x] Rotating the video → automatic full screen
- [x] The screen turned off during video playback
- [x] Search bar: the text scrolls
- [x] Subscriptions menu: capsules too close together
- [x] Back from anywhere → first the home, then back again to quit
- [x] Double tap to skip forward/back 10 s, without showing the buttons
      (`ui/components/TapToSeek.kt`, normal player + full screen, chained taps)
- [x] "Subscriptions" and "Download" labels overflowing their bubble
- [x] Previous / next video buttons on the video, in portrait and full screen (instead of ±10 s)
      (next = first suggestion, previous = the session's history)
- [x] Visual feedback when pressing glass buttons (squash + bounce, `LiquidGlass`)
- [x] The play/pause button stays visible while loading, with a spinning ring
- [x] "Bubble" capsule removed; dragging down from "Now playing" turns the video into a bubble
- [x] Full screen: slide up → "Up next" panel (carousel of suggestions, "Up next ⌃" capsule)
      (`ui/screens/FullscreenSuggestions.kt`)
- [x] Bug: while paused, going through the bubble (or switching video screen) advanced the video by
      one frame (`PlayerHolder.pausedFrame` + a snapshot kept by `VideoSurface` until playback resumes)
- [x] Pull to refresh on the home (spinning cat, new videos at the top, no cache)
- [x] For you: ~5 % surprises (random topic 🎲 or "one thing leads to another"), `ForYou.surprises`
- [x] French video titles translated to English: NewPipe 0.26.5 forced en-GB for YouTube
      → language set per request (`YouTubeRepository.localized()`), French abbreviated views/dates
      rewritten for NewPipe (`YouTubeFrench.kt`)
- [x] Search bar: a letter typed quickly got erased ("tarte" → "trte")
- [x] Search: YouTube suggestions while typing + history (swipe left to delete)
      (`ui/screens/SearchSuggestions.kt`, `data/SearchHistory.kt`)
- [x] Sorted search: "Best" (recent and popular rise), "Recent", "Most viewed";
      2 pages up front then more while scrolling (`ui/screens/SearchResults.kt`)
- [x] Search: "Channels" row + channel page with "Subscribe" and its videos (`ui/screens/ChannelScreen.kt`)
- [x] Search: "Filters" button (date, duration, shorts), glass panel
- [x] Poor results: original French titles, more results, suggestions, sort, filters
- [x] Startup: the ~900 KB YouTube page is no longer downloaded 7 times (`YouTubeRepository.ensureClient`)
- [x] "One thing leads to another" surprise without a request: it no longer quietly loads the page of an
      unwatched video
- [x] "Cat clay" style (`ui/theme/Clay.kt`): capsules, tags, player buttons and thumbnails in
      claymorphism; "water drop" press (squashed then bounce) everywhere; "plop" on selection;
      a drop that slides and stretches in the dock; a bouncing cat for loading
- [x] Animation to / from the mini player redone (`VideoMorph.kt`): arc flight, spring (~1 s),
      stretch with speed, tilt, shadow, squashed wobbly landing, ears going "boing"
- [x] Closing the mini player: it inflates then pops like a bubble into droplets (`MiniPip`, `Video.kt`)
- [x] Tab transitions: the new screen slides in the dock's direction with a bounce (`MikenekoRoot`)
- [x] Buttons with a dark clay outline + drop press: subscription import, bedtime reminder, downloads,
      mark a segment, "Undo" bar, comments
- [x] The phone's status bar hidden in the app (setting, on by default), layout unchanged
- [x] The dock no longer hides while scrolling
- [x] Subscriptions: unsubscribe (tap the avatar → "Unsubscribe" → "Sure? Tap again")
- [x] Subscriptions: avatar ears spread apart and rounded (`drawEar(round = …)`)
- [x] Mini player: ears spread towards the corners, tilted outwards and rounded
- [x] Wrong subscriber counts in millions ("3 subscribers"): "3,9 M d'abonnés" misread, fixed in
      `YouTubeFrench.kt`

### Done on Nov 3 and 4 (versions 1.1.0 → 1.15.0)

- [x] Radio renamed Music; music dock window: no more empty glass when pulling too far (the pane
      stretches with its content); spring tuned
- [x] Stable volume off during music, back on for videos if it was on
- [x] Video player buttons and loading: fade in / fade out
- [x] Same animation speed on every phone (`ANIMATION_SPEED`, ui/AnimationSpeed.kt)
- [x] Visual feedback when tapping a video: the thumbnail flies to the player
- [x] Home: the categories scroll away
- [x] Search: keyboard right away, ✕ clears without closing, scrolling puts the suggestions away,
      history / suggestions appear and leave smoothly
- [x] Empty subscriptions: YouTube's RSS feed returns 404 → fallback through the channels' Videos tab
- [x] Subscriptions: open a channel's page (long press on the avatar or "See channel")
- [x] Channel page: banner, badge, expandable description, Videos / Shorts / Live / Playlists tabs
- [x] Channel playlists: page, "Play all", auto chaining, glass drawer in the player
- [x] Player: tappable channel avatar + "Subscribe" on the right
- [x] Dock: Home goes back to the "For you" feed, Subscriptions to the list of all channels
- [x] Music: "audio output" button removed (it was useless)
- [x] Lighter app: APK 174 → 59 MB (one APK per CPU, R8 release), yt-dlp installed on demand,
      capped thumbnail cache
- [x] Removing the app from recent apps stops the music and frees the memory (everything starts over)
- [x] Library (instead of Downloads): history, watch later, liked, video playlists,
      downloads; videos' ⋮ menu available everywhere
- [x] Autoplay of the next video + switch (settings, and on the video at the top right)
- [x] Automatic versions (`app/version.properties`) and release key (outside the project, ~/.config/mikeneko)

- [x] 1.4.0: music dock only in Music; a video sets the music aside (resumed paused when back in
      Music); the app clears itself after 15 min idle in the background (verified on the phone)
- [x] 1.5.0: next song loaded in advance (instant transition and "next", verified on the phone)
- [x] 1.6.0: scrolling music window: artist (to their page) and the song's album (to the album)
- [x] 1.6.1: crash when opening the artist from the player (duplicate "loading" key in the artist page)
- [x] 1.6.2: the last song played stays loaded (instant "previous", verified on the phone)
- [x] 1.6.3: tapping Music in the dock goes back to the Music home
- [x] 1.6.4: a video started during music got replaced by the next song (verified on the phone)
- [x] 1.6.5: the progress bar shows what is already loaded (transparent white)
- [x] 1.6.6: automatic full screen in landscape broken when a language is chosen in the app (verified on the phone)
- [x] 1.7.0: video preview while dragging the seek bar (verified on the phone)
- [x] 1.8.x: landscape interface (dock as a left column, lists in columns, music dock and window adapted)
- [x] 1.9.0: music redesign step 1 (player in the cover's colours, song rows, album headers)
- [x] 1.10.2: tapping the current song again restarts it without reloading it
- [ ] 1.10.3: "Source error" on launch: NewPipeExtractor on the dev code (n-sig fix) — to confirm
      (go back to an official NewPipeExtractor release as soon as one ships after 0.26.5)
- [x] APK 1.15.0 signed with the release key: `Mikeneko-1.15.0.apk` (older APKs removed)
- [x] APK 1.17.2 (Nov 5): `Mikeneko-1.17.2.apk`, replacing 1.15.0
- [x] APK 1.18.1 (Nov 5): `Mikeneko-1.18.1.apk`, replacing 1.17.2
- [x] APK 2.0.4 (Nov 5): `Mikeneko-2.0.4.apk`, replacing 1.18.1
- [x] APK 2.1.0 (Nov 5): `Mikeneko-2.1.0.apk`, replacing 2.0.4, and release v2.1.0 on Radinux/Mikeneko-releases
- [x] APK 2.1.2 (Nov 5): `Mikeneko-2.1.2.apk`, replacing 2.1.0, and release v2.1.2


## To do

- [x] MikeTune 4.0.0: freezes seen as « the capsule freezes » (the vinyl is the only moving thing; the phone's gfxinfo shows
  ~15 frames of 350 ms to 1 s in an hour). Not the GitHub sync (one gist write in that hour); the phone keeps no app logs
  (`persist.log.tag=S`). 4.1.0 ships a TEMPORARY main-thread watchdog (`player/FreezeLog.kt`, src/tune): stacks of the UI
  thread while blocked > 300 ms + blocking GC, in `Android/data/app.mikeneko/files/gels.log`. Pull it after a freeze,
  fix, then remove FreezeLog and its call in `Flavor.start`
  First log (9 freezes): 7 × 0.4–1.2 s with the UI thread waiting in `HardwareRenderer.nSyncAndDrawFrame` (render
  side, no app code), 1 × PlayerSettingsSheet composition (306 ms), 1 × the GitHub sync merge (656–695 ms, seen twice):
  `Playlists.merge` compared every received track with every track of the playlist through `sameTrack` (a regex
  per comparison), on the main thread → now one pass with a `trackKey` set (also `VideoLibrary.addMissing` and
  `Favorites.addAll`; `TrackKeyTest`). 120 Hz was tried against the render-side freezes: no effect (still 0.4–0.6 s
  waits in nSyncAndDrawFrame / relayoutWindow), kept for its smoothness. Those freezes are not seen on an older
  phone running 4.0.0: they look specific to the device (its display driver / system), not to app work
  → 4.1.1: still ~1 a minute on 4.1.0, all waiting on the system (drawing or window layout), and the same freezes
  show in MikeTube: they come with the phone's Android 17 system update, not the app. FreezeLog is removed with its
  call in `Flavor.start`, and its `gels.log` / `gels.old.log` files are deleted at launch

### Music: rest of the redesign (chosen on Nov 3, finished on Nov 4)
- [x] 1.10: Music home in rows (greeting, quick access, recently played, playlists, moods, live)
- [x] 1.11.0: music library (All / Playlists / Albums / Artists / Downloaded filters, save albums and artists) (verified on the phone)
- [x] 1.12.1: hidden offline cache (music and videos played offline, no exposed files)
- [x] 1.13.0: download button on your own playlists (music then videos), offline listening in the app
- [x] 1.13.1: Shuffle on video playlists (and Watch later, Liked)
- [x] 1.13.6: scrolling down a music playlist, the title and the play button come progressively into the top bar (verified on the phone)

### More liquid glass (Nov 4)
- [ ] 1.14.0: glass pill on music pages, glass capsules (home categories, search sort, music library
      filters, music search kinds) — to check on the phone
- [ ] 1.14.1: taps went through a music playlist's glass pill — to check on the phone
- [ ] 1.14.2: search history / suggestions and comments: lighter frosted glass — to check on the phone
- [ ] 1.14.6: full screen "Up next" in clear liquid glass, not frosted, and centred — to check on the phone
- [x] 1.14.4: the portrait player's suggestions in a clear glass drawer (Playlist / Up next tabs) — kept
- [ ] 1.15.1: home categories: a vertical drag starting on a capsule now scrolls the list (and pull to
      refresh at the top) — to check on the phone
- [x] 1.15.2: the music pane sometimes got stuck between pill and window (when folding it down) —
      verified on the phone
- [x] 1.15.3: music pages: a single play button, sliding from the header into the top pill (instead
      of a second one appearing) — verified on the phone
- [x] 1.15.3: playlists' Shuffle turns on and off (before, it could only turn on) — verified on the phone
- [ ] 1.15.5: removing a playlist's download: its songs still played offline (hidden cache of played
      songs). Decision: without a network, only downloaded items play — to check on the phone

### Playback (Nov 5)
- [ ] 1.16.0: keep the position of the last 10 videos to resume after closing — to check on the phone
- [ ] 1.17.0: progress bar on started videos' thumbnails — to check on the phone
- [ ] 1.17.0: suggestions in the player page too (under the comments), not only in the drawer — to check on the phone
- [ ] 1.17.1: the bottom drawer only for videos from a playlist (a single video: suggestions in the page) — to check on the phone
- [x] 1.17.2: full screen: the "Up next" button wasn't centred — verified on the phone
- [ ] 1.18.0: subscription import moved to Settings › Backup (the card looked out of place in Subscriptions) — to check on the phone
- [x] 1.18.1: channel pictures didn't show in Subscriptions (import without avatars) — seen on the phone: the first ones arrive
- [ ] 1.19.0: automatic full screen: rotate only the video, not the whole interface — to check on the phone
- [ ] 1.19.1 → 1.19.2: new mini player (PiP) design as a calico cat head (logo colours), bigger rounder ears — to check on the phone
- [ ] 1.19.3 → 1.19.4: no more purple (music, comments, ⋮ menu): dark orange instead — to check on the phone
- [ ] 1.19.5: start a video then go to Music: the pill showed (and controlled) the video — to check on the phone
- [ ] 1.19.6: the video mini player hides (paused) in Music and comes back on the other tabs — to check on the phone
- [ ] 1.19.7 → 1.19.8: the mini player's buttons didn't hide on their own, and the time bar stayed visible; now with a fade — to check on the phone
- [x] 2.0.0: landscape player page; leaving a video in landscape no longer forces portrait — seen on the phone
- [ ] 2.0.1: the progress bar inside the video (portrait and landscape) — to check on the phone
- [ ] 2.0.2: in landscape, the "Now playing" row took too much space (arrow moved onto the video) — to check on the phone
- [ ] 2.0.3: in landscape, video recentred and drag down for the mini player (the gesture had disappeared with the "Now playing" row) — to check on the phone
- [ ] 2.0.4: in landscape, zoom between the page and full screen (no more abrupt switch) — to check on the phone
- [x] 2.1.0: automatic updates from GitHub (Radinux/Mikeneko-releases) — 2.1.1 downloaded and installed itself; Play Protect triggers on every version (expected, see the notes)
- [x] 2.1.1: automatic download from GitHub — seen on the phone ("Mikeneko 2.1.1 is ready")
- [ ] 2.1.2 (arrived on its own on the phone): "Update" pill as soon as the APK is downloaded; Settings › About buttons no longer squashed ("What's new" letter by letter)
- [ ] 2.11.5: music window background = cover color only (no pixelated image); no stutter of the play button when the page bar appears — to check on the phone
- [ ] 2.11.7: full scroll speed as soon as the finger reaches the top bar / the docks (the top was too slow; the bottom was fine) — to check on the phone
- [x] 2.11.6: moving a song redone — bottom verified on the phone, top too slow (→ 2.11.7)
- [ ] 2.11.6 (details): moving a song redone (the song stays under the finger, scroll speed from the finger's position, no double swap) — verified on the emulator (row centred ~25 px from the finger while the list scrolled); to check on the phone
- [x] 2.11.16: landscape, first exit from fullscreen zooms smoothly (was instant) — confirmed on the phone, but the video buttons jumped at the start (→ 2.11.17)
- [x] 2.11.17: no jump of the video at the start of the landscape fullscreen exit zoom — the centre buttons still jumped (→ 2.11.18)
- [ ] 2.25.0: recognize a song (like the big recognition apps, with its own "Found songs" playlist instead of linking an account) → mic button next to the Music search — Kotlin fingerprint identical byte for byte to ShazamIO 0.4's on a test signal (unit test), the Kotlin fingerprint of a 10 s clip was recognized by the service ("Let's Go"); on the emulator: mic permission, listening screen, "No match" on silence. Not run: the found card, the YouTube Music lookup, the playlist add: to check on the phone
- [ ] 3.0.0: imported playlist ~85-90 % right, the rest are other songs with the same or a close title → `PlaylistImport.matchScore`: artist required when known (any credited artist, whole words, accents folded), title similarity both ways (`min(common/wanted, common/got)`) without feat / remaster / video dressing, derived versions (remix, cover, live, slowed, karaoke, 8D…) rejected unless the wanted title has them; threshold 0.6 — `ImportMatchTest` (12 cases) passes. Already imported wrong songs stay: remove them or delete the playlist and import again
- [ ] 3.0.2: ambient mode in full screen too, in the black bars → `BarsGlow` in `FullscreenPlayer`: the video stretched to the screen edges, blurred on a layer 8× smaller each way, stronger next to the picture and softer toward the edges, drawn only outside the picture (`clipRect` Difference); follows the Ambient mode setting, fades in after the rotation morph — compiled, not run (the laptop couldn't take more emulator runs): to check on the phone
- [ ] 3.0.2: a start screen like YouTube's, to hide the videos loading at launch, with a progress ring around the cat → `ui/BootScreen.kt` over the whole app at cold start: the cat where Android 12+'s own splash puts it (`values-v31/themes.xml` + `drawable/splash_icon.xml`: same cat, no circle, same 110 dp), the name and a ring that fills fast then slows, completes when Home has its videos (or after 4 s at most, or at once when opened from a link), then fades out — splash → cat → filled Home verified on the emulator before the ring was added; the ring: compiled, not run: to check on the phone
- [ ] 4.0.0: About page redone for both apps (user): mascot card with name, version and per-app tagline, update row, tutorial, sister app (releases page), source code + license, per-app credits as pills (MikeTune: NewPipe Extractor, yt-dlp, LRCLIB, Media3, font, Lucide; MikeTube: + SponsorBlock, Return YouTube Dislike, no LRCLIB). Light frost on every LiquidGlass (user: glass must stay visible before Android 13): blur ≥ 4 dp chained under the refraction + 5 % white veil (12 % below Android 12). Installed on the phone; watch the music window for lag
- [ ] 4.0.0: MikeTube gets the Account tab too (user): Home / Shorts / Subscriptions / Library / Account; the ⚙ of the video home is gone (settings live in Account), the search circle takes the edge. To check on the phone
- [ ] 4.0.0: MikeTune gets its own dock (user): Home / Search / Library (playlists, albums, artists) / Account, the music pill above it as before the split; Account = profile card + one row per settings tab (GitHub login shown under Sync); the ⚙ next to the music search is gone. To check on the phone
- [ ] 4.0.0: split into MikeTune (music, `app.mikeneko`) and MikeTube (videos, `app.mikeneko.tube`) via product flavors (TECHNICAL-NOTES section 0): both start and run on the emulator, to check on the phone. Not done yet: own launcher icons (to redo for both), a « move my videos to MikeTube » helper beyond sync/backup
- [ ] Beats follow-up: the level was measured over a single 5 ms hop, so it shook by ~10 dB with the bass wave itself (false onsets in the troughs blocked real ones, user's 3-punch passage at 0:20–0:30): now a 27 ms window, rise vs the lowest of 32–48 ms before, 100 ms apart, strength = half sharpness (4→14 dB) and half loudness vs the song's loudest recent punches; cover up to +7 % and halo response squared. TEMP `beats.csv` log still in `BeatDetector` / `SpectrumWave`: remove before the release
- [ ] 3.11.7: bass punches don't always make the cover react (user) → the old beat guess ran per screen frame on the 0–1 dB bass level after the effects (Xstrm/Deep Bass + limiter pinned the lows at the top, a held bass looked like a kick, the 6 « bass bands » read the same two 47 Hz FFT bins): new `player/BeatDetector`, a tee placed BEFORE `PresetAudioProcessor`, low-passes at 150 Hz, measures bass energy every 256 samples (~5 ms), flags an onset when the dB level jumps above the lowest of the previous ~20 ms by more than the usual rise of the last second (mean + 2.5 × mean deviation, at least 4 dB, above −50 dB, 110 ms apart), timestamps it in `AudioSpectrum.written` coordinates; `SpectrumWave` hands the strongest onset passed by the playhead to `BeatLights.feed(beat)` → `kick`. No unit tests (user: will judge on the phone)
- [ ] 3.11.6: split into MikeTune (music) and MikeTube (video), step 1 (user: two separate apps, MikeTune inherits the current install, both start at 4.0.0, separate releases, icons redone later) → the updater lists releases and keeps only its own tag (`tune-v`, legacy `v`) and APK (`MikeTune`, `Mikeneko`), highest version wins (`AppUpdatesTest`, 6 cases). MikeTube releases must be published with `--latest=false` for installs older than 3.11.6
- [x] 3.11.5: the real cause of the overlay lag, measured on the phone over adb (`dumpsys gfxinfo framestats`, temporary on/off switches): the open music window needed ~38 ms of GPU per frame (wave ~16 ms, halo ~9 ms), so the app capped at ~26 fps and starved the system panels. `LiquidWave` AGSL did 9 loops of 40 per pixel to find the crest (3 `crestY` calls × 3 `at()` lookups) even above the wave: now pixels above the highest crest return at once (`top` uniform), one loop that breaks after the 3 needed points, slope from the spline's derivative instead of two more lookups. `CoverLights` returns black at once beyond the halo's reach. Measured with everything shown: GPU 38 → 6–10 ms per frame, p90 65 → 20–28 ms, ~60 fps; control center over the open window: system jank 5.8 → 2.1 %, p95 44 → 19 ms, p99 85 → 46 ms
- [ ] 3.11.5: the 3.11.1 overlay fix hid the halo and the wave (user: never wanted elements hidden; locating the overlay's area isn't possible for an app — no API gives other windows' bounds short of an accessibility service, and the overlay blurs our pixels under it anyway) → they stay and keep moving, the wave loop just drops to 30 fps (`WAVE_SLOW_FRAME_NANOS`, read through `rememberUpdatedState` so the playhead doesn't restart) while `covered`; the halo follows since it redraws on each wave frame
- [ ] 3.11.1: the wave at 60 fps (user) → `WAVE_FRAME_NANOS` 33 → 15 ms (every other frame at 120 Hz); every per-frame smoothing made time-based (`AudioSpectrum.bandsAt(steps)`, `BeatLights.feed` via `1 − (1 − k)^(dt·30)`) so rises and falls keep their 30 fps feel
- [ ] 3.11.1: the phone's overlays (volume bar, control center) lose frames while the music window is open (user) → while something of the phone is on top, the window drops its AGSL (no `CoverLights`, no `SpectrumWave`, spectrum analysis off, `BeatLights.calm()`): window focus lost (shade, control center, dialogs), or the volume bar (it takes no focus: `ui/SystemOverlay` listens to `android.media.VOLUME_CHANGED_ACTION` between onStart and onStop and counts the bar as shown 3.5 s after the last change)
- [ ] 3.11.0: swiping the mini capsule sometimes showed the wrong song before the right one (user) → three causes in `MusicDockRow`: the swipe launched « the next in the queue » rather than the song it had shown (two quick swipes, the first still in its fade-out, showed one song and started another): it now starts the shown song itself (`chooseInQueue` on its index); at the end of the queue in mix mode the neighbour wrapped to the first song while the real next was a new mix track: no neighbour is shown there and the title stays hidden until the new song is known; the shown song was dropped after 2 s if it wasn't current yet (fade-out + YouTube request can take longer): 8 s
- [ ] 3.11.0: music player: the top buttons were under the halo (user) → the cover box is drawn first (`zIndex(-1f)`, portrait and landscape), so the halo goes under the top row
- [ ] 3.11.0: remove the halo's chroma dispersion and limit its size (user) → one sample instead of three in the AGSL shader; drawing area 2.8 → 1.6 × the cover, reach 0.2–0.4 × half the cover (was 0.65–1.6), strength ×1.2–2.2, a hard smoothstep cut-off between 0.25 and 0.45 × half the cover, blur 18 → 10 dp (fallback glow: radius 1.7 → 1.35, blur 30 → 14 dp)
- [ ] 3.11.0: remove the cover that follows when the capsule shrinks (user) → the 2.22.0 flying cover is gone both ways (`coverInWindow` / `coverFlying` removed): the window's cover fades with the window, the pill's vinyl with the pill
- [ ] 3.11.0: the mini cover as a vinyl (user) → `DockVinyl`: black disc with fine grooves, the cover as a round 26 dp label, a still sweep-gradient reflection, a centre hole; turns at 33⅓ rpm on the real clock (not the 2× animation clock), only while playing and while the pill is visible
- [ ] 3.11.0: a band along the mini capsule's outline for the song's progress (user) → `DockProgressBand`: a stadium path from top centre, clockwise, faint track + accent-light segment via `PathMeasure.getSegment`; position read 4×/s while playing and visible, draw-only invalidation
- [ ] 3.10.0: the watch app must browse the playlists and pick a song (user): `PlaybackService` is now a Media3 `MediaLibraryService` (+ manifest actions) with a browse tree (`MediaLibraryTree`: `root` → playlists `pl:<id>`, Favorites first → songs `pl:<id>/<n>`, lives left out); picking → `SkipPlayer` intercepts `set/addMediaItems` with `pl:` ids → `PlayerHolder.playFromLibrary` → `playQueue` from that song. Documented in TECHNICAL-NOTES 8 ter — never exercised by a real controller yet
- [ ] 3.10.0: a media API for the user's Bluetooth watch side project (read the state, drive playback): the exported Media3 session already gave title, artist, artwork, duration, position, state, play/pause/seek/next/previous; added the current song's playlist (`PlayerHolder.currentPlaylist`: the user playlist or Favorites containing the song that overlaps the queue most, memoised) via `SkipPlayer.getMediaMetadata` extras `app.mikeneko.PLAYLIST` / `PLAYLIST_ID`, the album field when empty, and `getPlaylistMetadata` (queue title). Documented in TECHNICAL-NOTES 8 ter
- [ ] 3.10.0: Cast and sleep timer still touching (user, screenshot: centers 156 px apart for 154 px buttons) → the 3.9.1 fix never applied: the neumorphic `CastButton` branch didn't pass its `modifier` (the 16 dp end padding) to `NeuButton`, which had no `modifier` parameter. `NeuButton(modifier = …)` added and passed
- [ ] 3.10.0: liquid cover halo barely visible on the phone (measured +30–60 levels over the background; a dark band of the cover gave a dark halo) → in the shader the sampled color is re-saturated (×1.6 around its luma), brightened (screen-like 1 − (1 − c)²) and floored at 0.18, the halo reaches 0.65–1.6 × half the cover (was 0.32–0.84) and its strength is ×1.3–2.8 before clamping (was 0.55–1.3), blur 14 → 18 dp, drawing area 2 → 2.8 × the cover
- [ ] 3.9.2: cover lights, again (user, in turn: the ferrofluid « looks like a sun »; a light circle placed by the dominant frequency; the circular-spectrum visualizer vibe; finally « liquid refraction of the cover's UVs, chroma dispersion, halo without outlines »): `CoverLights` now extends the cover image itself. An AGSL `RuntimeShader` (Android 13+, as a `RenderEffect` on a layer 2× the cover holding the cover image) gives every point around the cover the color of the cover near its edge, sampled deeper the farther out (light bent through a liquid), with a slow liquid wave (3 sines on the angle, stronger with bass and beats); red, green and blue are sampled at slightly different radii (chromatic dispersion, wider with distance and bass); it fades out exponentially (reach 0.32–0.84 × half the cover with bass and beats), then a 14 dp blur removes every edge; additive. Shader or uniform failure → falls back to a blurred cover-colored glow (also used before Android 13), never a crash. Previous bars / particles / outline removed (the 48-level spectrum and particles are still computed but unused)
- [ ] 3.9.1: the little « playing » bars of the current track froze while a music page scrolled (user) → that freeze (2.23.1, `PlayingBarsClock`) only protected the travelling play button, gone since 3.8.0: removed, the bars keep moving (draw-only invalidation)
- [ ] 3.9.1: music player: Cast and sleep timer buttons too close (user) → 8 → 16 dp apart (portrait top row), and 10 → 16 dp between the buttons under the cover in landscape (the neumorphic shadows made them touch)
- [ ] 3.9.1: no lives in the Favorites playlist (user: favorite live radios have their own section on the Music page): `FavoritesContent`, the library row and the home card count / show songs only; the offline download already skipped lives
- [ ] 3.9.1: cover lights redone (user: 3.9.0's were ugly; then « like bullet impacts pushing out of the cover with a strong fade », then « not one, like lava », then « like a ferrofluid reacting to a vibrating magnet, but looking like light »): rotating beams, white ring and impact rectangles gone. `CoverLights` now draws a light ferrofluid: a rounded-square mass (superellipse, the cover's shape, hidden just behind it) with a crown of 18 spikes; each spike is an under-damped spring (~3.6 Hz, damping 15) pulled toward 0.22 × bass and kicked up on every beat with its own gain (0.55–1.45), so spikes shoot out and fall back vibrating; a slow spin and a 23 rad/s tremble keep it alive. Filled with a radial light gradient (near white against the cover → cover color → transparent at the tips), additive (`BlendMode.Plus`), twice: a halo blurred 34 dp and a core blurred 9 dp (Android 12+; no blur before). Canvas 1.9× the cover. The cover still thumps (+3.5 %)
- [ ] 3.9.0: music player buttons in neumorphism (user asked, after the 3.8.0 Material 3 ones): `ui/components/Neumorphic.kt` — `Modifier.neumorphic(shape, fill, pressed)` draws the shape in the window's color with a dark shadow bottom-right and a light one top-left (`Paint.setShadowLayer`, GPU-drawn from Android 9; before, only the gradient shows) and a soft convex gradient, inverted (concave, no shadow) when pressed; `NeuButton` (scale 0.97 while pressed, `checked` keeps it pressed). `LocalNeuBase` = cover color 62 % toward night (the middle of the window gradient), provided by the music player. Previous / next / heart / minimize / timer / Cast = raised circles, play = raised in the theme color (circle ↔ rounded square kept), shuffle / repeat = pressed in when on (theme-colored icon + dot), the action bar = a tray carved into the window
- [ ] 3.9.0: lights behind the music player's cover hitting with the bass and the beats (user asked): `BeatLights` is fed by the spectrum wave loop (already analysing at 30 fps while the window is open): `bass` = smoothed mean of the 6 lowest bands (~40–100 Hz), `kick` = 0.55–1 when the bass jumps > 0.05 above its slow average (and > 0.35, ≤ 5 per second), then × 0.8 per frame; `phase` turns 0.12–0.62 rad/s with the bass. `CoverLights` (Canvas behind the cover, cover color brightened): a radial halo breathing with the bass, 8 rotating light beams (stage spotlights) brighter on beats, a white shockwave ring leaving the cover on each beat; the cover itself scales up to +3.5 % on beats. Read in the draw phase only (no recomposition). Beat thresholds tuned blind — to check on the phone with bass-heavy songs
- [ ] 3.8.1: Deep Bass rebuilt on the recipe measured on a « bass boosted » track the user sent (at its drop: 30–70 Hz +10–12 dB, 100–250 Hz −4/−5, mids/highs −15/−20 dB while the bass hits (envelope correlation −0.73), bass mono (L/R 0.45 → 0.99), an 808 nearly pure sine at 55–59 Hz with octave dives to 37 Hz, crest factor 10 → 4.6 dB): HP 24 dB/oct 18 Hz, low shelf 75 Hz +10 dB, peak 40 Hz +3, dip 180 Hz −4 (Q 0.7), mono < 120 Hz, `SubOctave` (50–110 Hz band, flip-flop on rising zero crossings × envelope → square at f/2, smoothed by 55 Hz low-pass, mix 0.9), `BassDucker` (above a 120 Hz LR4 split, up to −10 dB when the bass envelope reaches 0.35, 4 ms attack / 150 ms release), −10 dB pre-gain, look-ahead limiter. Xstrm Bass stays the punch variant (validated curve unchanged) with a light `BassDucker` (−4 dB, full at 0.4). New test: octave below appears (64 → 32 Hz), 1 kHz ducked by > 40 % with bass — to check by ear
- [ ] 3.8.1: the music player's sheets (lyrics, queue, audio effects, track / playlist menus) become Material 3 panels tinted with the cover (user asked): `MorphSheet(material = color)` draws an M3 `Surface` (28 dp corners, tonal + shadow elevation, M3 drag handle 32×4 dp) instead of the glass, still morphing out of the button bar; `musicSheetColor()` = the now-playing cover color darkened 68 % toward #0E0C0B (white text stays readable). In landscape these panels take the full height, at most 640 dp wide (lyrics used to show two lines). Shorts comments keep the glass sheet
- [ ] 3.8.1: the 3.8.0 song-change fade (the old song went on in a second player and crossed the new one) was « still horrible, even worse »; the user chose a simple quick fade without overlap: the current song fades out in 300 ms, the switch happens, and the new song fades in over 700 ms (quadratic) as soon as it really plays (≤ 8 s of loading). No second player any more for manual changes (`switchTail` gone); the optional automatic crossfade at the end of a song is unchanged — to check by ear
- [ ] 3.8.0: music player buttons in Material 3 (user: the « glass » circles showed no glass on the window's plain background): previous / next / heart / minimize / sleep timer = `FilledTonalIconButton` (translucent white container, white icon; heart rose when liked, timer accent when on), play = `FilledIconButton` in the theme color whose shape goes from circle (paused) to rounded square (playing), shuffle / repeat = `IconToggleButton` (theme color + dot when on), the action bar = an M3 `Surface` with `IconButton`s, Cast = `CastButton(material = true)` (the video players keep the glass one)
- [ ] 3.8.0: landscape music window (screenshot): the title shared its row with 4 buttons and was down to a few letters, and the action bar was cut at the bottom → minimize / Cast / sleep timer sit under the cover (which shrinks to leave them room), the title row only keeps the heart, the gap above the action bar is 10 dp in landscape; with the status band gone (3.8.0) the window is ≈ 38 dp taller
- [ ] 3.8.0: play button of music pages (playlists, albums…) made of two objects instead of one travelling animation (user asked): the header has its own big button that scrolls with the page, the glass pill of the top bar its own small one (42 dp, appears with the pill, a tap only counts once the pill is shown); `TravellingPlayButton` removed, the pill's tap blocker now sits under the glass so the pill button gets its taps. `PlayAnchor` only drives the pill's arrival now
- [ ] 3.8.0: a « Favorites » playlist (user: hearted songs go into a playlist the app creates, which can't be deleted): the heart's `Favorites` store shown as a playlist — `MusicPage.Favorites` (header, play, shuffle, offline download button, track rows with the downloaded mark; the track menu offers « Remove from favorites »), first row of the library playlists, quick tile and card on the Music home. No delete / rename / Infos panel, no multi-select. Offline download: `PlaylistDownloads` accepts the reserved id `Favorites.PLAYLIST_ID` (« favoris ») and follows the favorites list. Same store as before, so sync and backups are unchanged
- [ ] 3.8.0: no more « Downloaded » playlist in Music (user: a downloaded song is a file in the phone's storage, not a playlist in the app; offline in the app = downloaded playlists/albums only): removed the quick tile and the « Your library » card on the Music home, the « Downloaded » filter and row in the library, and the page itself (`MusicPage.Downloads`). Song downloads still go to Download/Mikeneko/Music; they're listed (open / delete) on the Downloads screen
- [ ] 3.8.0: a downloaded file couldn't be deleted from the app (user): the Downloads screen only listed this session's tasks with an « Open » button (empty after a restart, never a delete), and only music could be deleted (Music › Downloaded, double tap). Now the Downloads screen lists every downloaded file on the phone (`DownloadFolder.allFiles`: Download/Mikeneko + the old private folders, newest first) with size, format and folder, « Open » and a trash button (tap twice), which deletes the file, tells the media scanner and refreshes Music › Downloaded; finished tasks move into that list. Header says where files are saved
- [ ] 3.8.0: downloads were hidden in the app's private folder (Android/data/app.mikeneko/files/Music|Movies/Mikeneko, gone on uninstall) → now in **Download/Mikeneko/Music** and **Download/Mikeneko/Videos** (`data/DownloadFolder.kt`): yt-dlp still works in a private staging folder per task, the finished file is moved there (`publish`: rename or copy+delete, free name « title (2) », media scan), the staging folder is then emptied. Android 11+ writes and reads its own files there by path without permission; Android 8–10 need WRITE_EXTERNAL_STORAGE (maxSdk 29, `requestLegacyExternalStorage`), otherwise files go to the old private folder as before. Old downloads are moved once (`migrate`, prefs flag, retried if a file fails). `LocalMusic` reads both the new and old music folders; deleting a song also tells the media scanner. FileProvider gained `external-path Download/Mikeneko/` for « Open ». Files written by a previous install aren't owned any more and won't be listed (Android hides other apps' files) — to check on the phone
- [ ] 3.8.0: Xstrm Bass gets more voice (user asked; its validated bass curve is unchanged): +2 dB at 1.1 kHz (Q 0.9), +4 dB at 3 kHz (Q 0.8) → about +3 to +4.4 dB from 1 to 4 kHz
- [ ] 3.8.0: Ultra Bass replaced by **Deep Bass**, extra deep (user asked): high-pass 24 dB/oct at 20 Hz (−8 dB at 12 Hz), low shelf 60 Hz +9 dB, peak 35 Hz +5 dB, dips at 120 Hz (−2) and 280 Hz (−3), mono below 100 Hz, −9 dB pre-gain, no saturation → ≈ +12.5 dB at 30–35 Hz, +8 at 20 Hz, flat by 100 Hz. Enum `DeepBass`, id `deep_bass`; a saved `ultra_bass` choice opens Deep Bass. `BassHarmonics` now only serves Xstrm Bass
- [ ] 3.8.0: 2 s fade when the user changes song (next, previous, a song picked in a list or the queue, a mix started): `withSwitchFade` — the leaving song goes on in a second player (`startTail`, shared with the crossfade: same effects and speed, started exactly where the main player is) at full volume while the new one loads (≤ 8 s), then equal-power fade over 2 s. Not for natural track ends (that's the crossfade setting). Stops on pause, video, stop, cast
- [ ] 3.8.0: crossfade bug (user: it replays the end at the wrong moment) → during an automatic crossfade, the second player finishing the previous song was never stopped when the user picked another song or pressed next/previous (playAt's fast paths for the preloaded / kept track didn't call `endCrossfade`, and the fade loop only stopped on pause), so the old ending kept playing over the chosen song. Now the fast paths end it, and the loop stops as soon as the main player leaves the track it moved to; `endCrossfade` only resets the volume when a fade was running — to check by ear
- [ ] 3.7.1: Xstrm Bass reshaped to the user's curve: below 48 Hz cut hard (`Biquad.highPass48`, 8th-order Butterworth at 46 Hz: 40 Hz −3 dB, 35 Hz −12, 30 Hz −24), 48→68 Hz rising +7 → +12 dB with the peak at 68 (peak 68 Hz +8 dB Q 1.0), 70→250 Hz rounded descent (low shelf 150 Hz +4 dB: +10 dB at 90, +4 at 150, +1 at 250), flat above; the 50 Hz peak and the 300 Hz dip are gone. Fitted against the target by a small grid search — to check by ear
- [ ] 3.7.0: one Import button that recognizes the file (user asked: single button + preview + a smarter backup file): `Importer.detect` (`.mikeneko`, old .xml, NewPipe/FreeTube/Takeout subscriptions, TuneMyMusic CSV/TXT, else « not recognized »); preview before import (backup: parts to tick with « total · new », settings unticked by default; subscriptions: « N channels, M new »; playlists: the existing picker); new `.mikeneko` backup (ZIP: manifest + JSON data, compressed, includes a safe list of settings, versioned), XML still read and still used by sync for older devices. The three old buttons (import subscriptions, import playlists, import backup) are gone from Backup; Music › Import playlists uses the same detector. `BackupFileTest` (7) — to check on the phone: export, re-import (nothing new), import on a fresh install
- [ ] 3.7.0: settings reorganized: « Hide status bar » moved from Playback to General › Appearance; « Import playlists » (TuneMyMusic, with its picker, progress and summary) moved from Sync › Backup to the end of the Music tab (`MusicImportRow`); « No Shorts » moved from Playback to For you (it filters feeds and the dock, not playback)
- [ ] 3.7.0: landscape: the collapsed music pill moves to the bottom left (was bottom right, against the dock rail)
- [ ] 3.7.0: the audio effect name on its own line (3.6.0) pushed the play controls out of the music window (seen cut in landscape) → it now sits centered in the time row, between elapsed and duration, theme color, ellipsized: no extra height. With the landscape top band removed, the window is also ≈ 38 dp taller — to check on the phone
- [ ] 3.7.0: landscape: header, capsules and videos sat too low on Home, Follow, Library and Music → every page keeps the status bar's height on top even when it's hidden (`statusBarSpace` = `statusBarsIgnoringVisibility`, so nothing goes under the camera in portrait); in landscape the camera is on the side, so that ≈ 38 dp band was dead space. Now `statusBarSpace` is 0 in landscape when the « hide status bar » setting is on (follows the setting, not the transient bar, so nothing jumps); everything using it moves up at once — to check on the phone
- [ ] 3.7.0: swiping down from the home category capsules scrolled the list the wrong way (content went up) → the chips forward vertical drags with `Modifier.scrollable(list, Vertical)`, whose default direction is the opposite of a real list's (`ScrollableDefaults.reverseDirection` is true for a vertical list); now `reverseDirection = true` (home categories and search sort chips), which should also let pull-to-refresh start from the capsules — to check on the phone
- [ ] 3.7.0: landscape with the Shorts tab in the dock: the dock rail touched the top and bottom screen edges → `DockRail` is `heightIn(max = 73.dp × tabs).fillMaxHeight()` with no vertical margin: 4 tabs fit, 5 tabs (≈ 365 dp) are taller than the phone's landscape height, so it filled it edge to edge. Now 12 dp top/bottom margins + the bottom safe-drawing inset in `MikenekoRoot`; the tabs shrink to fit — to check on the phone
- [ ] 3.7.0: swiping the video down to the mini player showed only the dark background behind it, the previous screen appeared on release → the root rendered one route at a time (`when (route)`). Now `VideoMorph.pull` (set by `PlayerContent`) makes `MikenekoRoot` compose `beforePlayer` under the player while it is pulled (≠ 0, so also during the spring back), in the same keyed slot it uses after minimizing (not rebuilt on release; read through `derivedStateOf` so the root doesn't recompose every drag frame; not for Shorts). The player page got its own opaque background and rounds its corners (up to 28 dp) as it is pulled; after a pull the morph doesn't fade the page in (`Morph.fadePage`) — to check on the phone (smoothness of the first drag frame on a heavy home)
- [ ] 3.7.0: the music player's audio effects button opened the generic settings sheet (slides up from the bottom, back arrow) instead of morphing out of the button capsule like the queue and lyrics, and had no close X → new `EffectsSheet` (`ui/screens/MusicEffects.kt`, `MorphSheet` anchored on the capsule, title + X, same rows), `MusicPlayerState.effectsOpen` (closed with the window). The settings menu entry still opens the old page — to check on the phone
- [ ] 3.7.0: Xstrm Bass pushed across 50–68 Hz (user asked): high-pass 40 → 33 Hz, the single 68 Hz +10 dB peak replaced by two peaks (50 Hz +8 dB Q 1.4, 68 Hz +8 dB Q 1.4) → plateau ≈ +12–13 dB from 50 to 68 Hz (50 Hz: +6 → +12 dB), still −8 dB at 25 Hz — to check by ear
- [ ] 3.6.0: cast was unusable (user: changing the volume closed things right away, a song started from the app played but couldn't be controlled / the app wasn't in sync, no indicator of the cast target). Likely cause: any RECEIVER_STATUS without our app (`findApp == null`) ended the session — including statuses without an `applications` list, e.g. after SET_VOLUME — and `onClosed` never stopped the device, so the TV kept playing while the app thought it was local. Now: closed only if the list is present and our `sessionId` is gone (`appClosed`); `GET_STATUS` poll every 3 s; LOAD resets `mediaSessionId` with a floor so statuses of the replaced media are ignored; play/pause before the new media's first status is queued (`wanted`) instead of silently dropped; volume via `setVolume` (absolute, ≤ 1 message / 150 ms, device echoes ignored for 1 s); toast « Lost the connection to … »; `CastIndicator` capsule « Playing on … » (theme color, opens the picker) in the music player — to check on the phone with the Google TV and the speaker — Nov 16: audio casting confirmed working by the user; video casting still to check
- [ ] 3.6.0: music player sound line: the audio effect name pushed the audio output off screen → effect on its own centered line below, theme color
- [ ] 3.6.0: Xstrm Bass much harder (user wants the bass to really slam): 68 Hz peak 7 → 10 dB (Q 1.2 → 1.0), 300 Hz dip −2 → −3 dB, new `BassSlam` (band < 120 Hz through `cap·tanh(x·gain/cap)`, gain 1.6, cap 0.6: quiet bass raised, loud bass squashed to a constant slam) + `BassHarmonics` (now parameterised: < 100 Hz, harmonics 110–450 Hz, drive 3, odd 3.5, even 1.2). Measured on 68 Hz + 1 kHz at equal level: 68 Hz +7 → +12 dB over 1 kHz, 136/204 Hz harmonics at −2/−3 dB; the look-ahead limiter keeps it under −0.3 dBFS — to check by ear on the user's passive-radiator speaker
- [ ] 3.6.0: audio effects engine, four improvements (all in `player/AudioEffects.kt`, still Kotlin: the audio loop allocates nothing, a native rewrite would bring no audible gain): (1) preset change mid-song = 8 ms crossfade between the old chain (or the dry sound) and the new one in `PresetAudioProcessor`, no click; (2) `Limiter`: look-ahead limiter replacing the tanh soft knee — 5 ms look-ahead (= 5 ms latency), ceiling −0.3 dBFS, ~40 ms release, stereo-linked; sliding minimum (monotonic queue) → slow release → moving average of the same length, so no peak can pass; (3) 8D: interaural delay up to 0.65 ms on the far ear, on top of the constant-power pan; (4) Ultra Bass: `BassHarmonics` — sub (< 80 Hz, 24 dB/oct) through tanh (odd) + square (even), only the 100–400 Hz harmonics added back, original bass untouched. `AudioEffectsTest`: +2 tests (ceiling held on full-scale bursts, no jump when switching presets mid-stream) — to check by ear on the phone
- [ ] 3.5.0: audio effect « Xstrm Bass » (`AudioPreset.XstrmBass`, id `xstrm_bass`) for small speakers with passive radiators, which answer loudest around 68 Hz: 24 dB/oct high-pass at 40 Hz (below the radiators' range: only excursion and the speaker's own limiter pumping), +7 dB peak at 68 Hz (Q 1.2), −2 dB at 300 Hz (Q 0.9), mono below 120 Hz, −6 dB pre-gain + the soft limiter. Net: 68 Hz ≈ +7 dB over the mids, 30 Hz ≈ −9 dB. Covered by `AudioEffectsTest` (loops over every preset) — to check by ear on the phone with a passive-radiator speaker
- [ ] 3.4.0: Chromecast (music and videos), without Google Play Services, the way VLC does it: `cast/` — NsdManager discovery of `_googlecast._tcp` (name, model, « ca » bit 0 = has video), the Cast v2 protocol spoken directly (`CastChannel`: TLS to port 8009, hand-written protobuf CastMessage, CONNECT / heartbeat / LAUNCH of the Default Media Receiver CC1AD845 / LOAD / PLAY / PAUSE / SEEK / SET_VOLUME / STOP, MEDIA_STATUS parsing), and a small HTTP server on the phone (`CastServer`: byte ranges, CORS) that serves the stream from the offline cache with the network behind it (same cache keys as the local player), a downloaded track, or a phone file. Music: the chosen audio stream (Opus WebM or AAC). Videos: H.264 ≤ 1080p video-only + AAC audio described in a DASH manifest built from NewPipe's init/index ranges (`MediaSources.dashManifest`), else the 360p muxed stream; a live is its HLS URL. A sound-only device (speaker) gets the sound of a video. While casting, the phone player stays paused: play/pause/seek/skip/SponsorBlock/system controls go to the device, progress comes from its status, the queue advances when the device finishes, volume keys drive the device; crossfade and audio effects don't apply on the device. Cast button in the music player (top), the video page and full screen; « Playing on … » over the video. `CastMessageTest` (protobuf round-trip, byte layout) — to check on the phone with the user's Google TV Streamer and Cast speaker
- [ ] 3.4.0: audio effects: a bit less reverb — Slowed + Reverb wet 0.25 → 0.20, 8D and Muffled 0.15 → 0.12, same decay
- [ ] 3.3.0: audio effects for music (from the user's presets_audio_dsp.txt): 16 presets — Normal, Slowed + Reverb, Sped Up, Nightcore, 360 Spatial, 8D, Bass Boost, Ultra Bass, Crispy Clear, V-Balance, Vocal, Warm, Wide Stereo, Muffled, Old Radio, Lo-Fi. Picked from a new sliders button in the music player (or its settings panel menu), remembered; the active one shows in the sound line. Speed AND pitch via PlaybackParameters (no keylock) for Slowed 0.85, Sped Up 1.18, Nightcore 1.24, Lo-Fi 0.96, multiplied with the speed setting; the rest is `PresetAudioProcessor` (a BaseAudioProcessor before the spectrum tee, also in the crossfade player): RBJ biquads (shelves, peaks, 24 dB/oct cascades), mono bass < 150 Hz, Mid/Side width, 15 ms Haas cross-delay with a −3 dB 6 kHz dip, early reflections, Freeverb-style reverb with a high-passed input, 8D auto-pan (7 s, bass centred), tanh bass/tube saturation, pink noise −38 dB + ±0.2 % wow, soft limiter (knee −1 dB) on every preset. Music only (videos untouched). `AudioEffectsTest`: every preset finite and < 0 dBFS at 44.1/48 kHz on a loud bass-heavy signal, Normal bit-exact, silence stays silent (except the radio hiss), mono→stereo, multichannel left alone — to check by ear on the phone
- [ ] 3.2.2: swiping the music dock to the right went back to the start of the song after 3 s of play (like the Previous button) → the swipe always goes to the previous track (`PlayerHolder.previous(restartFirst = false)`), and the title sliding in is that track. Checked on the emulator: after 12 s on track B, a swipe right plays track A from 0
- [x] 3.2.2: deleting the music playlist that is playing left it playing → `Playlists.delete` tells `PlayerHolder.playlistDeleted`: if all its tracks are in the queue (the same rule as « this list is the one playing ») and the current track — or the one parked by a video — is one of them, the music stops and the queue/mix empties. A deleted video playlist leaves the « Up next » drawer (the video itself goes on). Checked on the emulator (local test tracks): deleting the playing playlist from the library → media session PLAYING → NONE, dock gone
- [ ] 3.2.1: expanding the mini player into the full player is now a plain zoom (straight line, eased, no arc, tilt, stretch, overshoot, landing squish or shadow); shrinking to the mini player and a thumbnail flying to the player keep their cartoon flight (`VideoMorph.Morph.zoom`)
- [ ] 3.2.1: floating mini player: play/pause and expand swapped (play/pause top-left, expand in the middle)
- [ ] 3.2.1: Settings: Music has its own tab (between Playback and For you), no longer a section of Playback
- [ ] 3.2.1: landscape: the tab rail is now on the RIGHT (content inset, music pill/window insets and the rail's slide-in follow); the « What's new » panel kept its « Nice! » button off-screen in landscape (text up to 380 dp + cat + title > ~370 dp of height) → no cat in landscape, the text shrinks and scrolls (`weight(fill = false)`), the button always shows — to check on the phone
- [ ] 3.2.0: changing a music quality applies to what is already kept: each offline entry now records its quality (`Entry.quality`, older ones count as High); the played cache drops a track kept in another quality than the current Wi-Fi/mobile one and plays/keeps it again in the new one; downloaded playlists re-download every track whose quality differs from the download quality (the old file stays playable offline until the new one replaces it, then its data is removed; a played-cache copy is only reused if it has the right quality) — to check on the phone
- [ ] 3.2.0: music player shows, under the progress bar, the sound playing (« Opus · 160 kb/s · 48 kHz ») and where it goes (the Bluetooth device's name, wired headphones, USB, phone speaker). Format from the current item's selected audio track (`onTracksChanged`, not the decoder, which reads the next gapless item seconds early); kb/s from the stream if declared, else file size (last part of the cache key « id:a251:size », or the local file) × 8 / duration. Output: `AudioManager.getAudioDevicesForAttributes(USAGE_MEDIA)` on Android 13+ (else the likeliest connected output), refreshed by an `AudioDeviceCallback` and on each track — to check on the phone
- [ ] 3.2.0: Settings › Playback › Music: crossfade (Off, 2-12 s), sound quality on Wi-Fi and on mobile data (metered network), download quality — High ≈ 130-160 kb/s Opus (as before, the default everywhere), Normal = best ≤ 100 kb/s (Opus ~70), Data saver = lowest (Opus ~50); Opus first at each level, AAC if none. Music only (videos keep the best sound). Crossfade: when a music track has `fade` + 400 ms left and the next one is preloaded, a second ExoPlayer (`tail`, no audio focus) prepares the leaving track from the cache at the position it will reach, starts there, and the main player jumps to the preloaded next track (queue/screen switch then); volumes cross with an equal-power curve (sin/cos). Pause, a new playback or stop end it (main volume back to 1). Not for very short tracks (< 2×fade + 5 s), repeat-one, end of queue or the end-of-track timer — to check on the phone (by ear)
- [ ] 3.2.0: the SponsorBlock skip message always said « Sponsor skipped », even for an intro → one message per category (sponsor, self-promo, subscribe reminder, intro, credits, preview, non-music part, tangent)
- [ ] 3.2.0: video settings panel (gear): swipe down to close, like the music menus (from the handle or anywhere on the panel, or by pulling further once its list is at the top; past 120 dp or a fast flick it closes, otherwise it springs back)
- [ ] 3.2.0: video settings panel (gear) had no visible closing animation → its fade-out (200) ended before its slide-down (260), so at ANIMATION_SPEED 2 it vanished in ~100 ms; now it slides down (360, FastOutLinearIn) and only fades at the end (160 after 200) — to check on the phone
- [ ] 3.2.0: music sheets (track menu, « Add to a playlist »…): swiping down now closes them from the track banner and the titles too, not only from the handle (the `MorphSheet` handle modifier is on the whole content; scrolling lists keep their scroll and close once at the top) — to check on the phone
- [ ] 3.1.1: lag opening the music capsule (after quick track changes) → phone log + Perfetto trace: each opening = one frame with ~86 ms of GPU (CPU side 7 ms, the RenderThread waits in eglSwapBuffers), the next ~94 (waiting for it), then ~20-30 ms per frame; identical every time. Before opening the GPU only had 3-8 ms per frame (low clock) and the window's surfaces are freed while it is not placed. Now the window is placed and drawn invisibly (alpha 0.004) as soon as the finger is down on the closed pill (not for a sideways swipe), kept 300 ms after release, and placed from the very start of the opening (was: past 30 %), so that work happens during the press. Also: the 3.1.0 « MAIN_BLOCKED ~1000 ms » lines after each track start were false alarms of the watchdog (it slept 1 s while nothing played and counted that sleep). In-app « What's new » rewritten for 3.1 (forgotten in 3.1.0) — to check on the phone
- [ ] 3.1.1: music home: the greeting (« Good afternoon ») ran under the mic button (its end padding only made room for the search circle) → room for both circles, one line that shrinks down to 18 sp if needed. Song finder result: « See playlist », « Close » and « Play » on one row squeezed Play into a vertical word → Play is now full width on its own row, the two text buttons under it — to check on the phone
- [ ] 3.1.1: import picked the original for a derived version (« Golden Brown Slowed + reverb » → « Golden Brown ») although searching finds the exact one → title cleaning could drop the version words with their bracket (« (Slowed + Reverb Version) ») so the search only returned originals, and the matcher only rejected derived results when NOT asked, never the original when a derived version WAS asked. Now the derived words stay in the query, and a wanted derived version needs at least one of its words in the result (6 new `ImportMatchTest` cases). Already-imported wrong tracks stay as they are: re-import or replace them — to check on the phone
- [ ] 3.1.1: multi-selection in the music library also takes saved albums and artists (it was playlists only): long-press any of them, tick others (playlists, albums, artists mixed), *All* takes everything the current filter shows, then *Remove* (playlists are deleted, albums/artists leave the library, marked removed for the sync); the pin button only shows when only playlists are ticked — to check on the phone
- [ ] 3.1.1: the temporary playback log (`PlaybackLog`, 2.25.0 → 3.1.0) is removed with all its hooks, and its file `lecture.log` is deleted at launch: no freeze seen on 3.1.0
- [ ] 3.1.0: pin playlists to the top (music and video): long-press in the music library → pin button in the selection bar (all chosen already pinned → unpin), « Pin to top » chip in a music playlist's Edit panel, « Pin to top » capsule on a video playlist's page; pinned ones come first (library lists, music home tiles, add-to-playlist sheets) with a small pin mark. `Playlist.pinned`, saved with the playlist, local to the phone (not in the sync) — to check on the phone
- [x] 3.1.0: the rare whole-app freezes (picture AND scrolling stop ~0.65 s) → found in the phone log: `SLOW_FRAME 641ms delay=633` with nothing else slow = the UI thread was busy with non-frame work, not drawing/GPU; it hit exactly 60 s after the video started (the `AutoSync` GitHub delay, armed by the history entry of the new video), and the same 750 ms freeze ~1.5 s after each launch (the foreground sync). Cause: both syncs (`GitHubSync`, `LocalSync`) run `MikenekoBackup.import` on the main thread every time, merging the whole backup (playlists, history with related videos…) even when the other side has not changed — during a video the history changes every 10 s, so a sync (and a freeze) once a minute, plus the 3-minute poll. Fix: the SHA-256 of what the gist held after the last sync (`vu` in the `github` prefs) and of what each linked device last sent (`vu_<id>` in `synchro`); same content → no merge. A real change from another device still merges on the main thread (to keep the stores single-threaded): rare now. To confirm on the phone (the main-thread watchdog below names the code if a freeze remains)
- [ ] 3.1.0 (TEMPORARY): the freeze is NOT video only — comments being scrolled froze at the same time, outside full screen → the whole window stops redrawing, so the decoder is out; it is either the UI thread blocked by app code, or the drawing/GPU side. `PlaybackLog` now has a main-thread watchdog while something plays (a background thread pings the UI thread every 100 ms; after 300 ms without an answer it logs `MAIN_BLOCKED` with the UI thread's stack, then `MAIN_FREE` with how long it stayed blocked), blocking-GC counters on `SLOW_FRAME`/`MAIN_BLOCKED` lines, and a `DISPLAY_MODE` line whenever `DisplayRate` switches the refresh rate (a mode switch can freeze the screen; but freezes predate 2.26.1). After the next freeze: SLOW_FRAME with a MAIN_BLOCKED stack → app code on the UI thread; SLOW_FRAME without one (big sync/issue/swap/gpu) → drawing/GPU
- [ ] 3.0.2 (TEMPORARY): picture freezes, seen only in full screen → full screen draws nothing but the video, so not the UI; suspects: the decoder falling behind (Auto picks 1440p at the highest bitrate on Wi-Fi) or the display. ExoPlayer only reports dropped frames by batches of 50, so `PlaybackLog` now logs `VIDEO_DROPPED` from the decoder counters every ~0.4 s (count, longest run, format, decoder inits). After the next freeze: read lecture.log; if drops line up with it, try Auto capped at 1080p
- [ ] 3.0.1: profile window: capsules ran off the screen (phone screenshot, large font: « Use my GitHub name and… » cut, « Remove the banner » outside) → one FlowRow, shorter GitHub label; no crop page for photo / banner → `ui/components/ImageCropper` (round 1:1 / 3:1 frame, pinch + drag, image always covers the frame, EXIF rotation, `ProfileStore.setAvatar/setBanner(bitmap)`); channel picture → tap opens `ImageViewer` (1024 px, rounded square) — all verified on the emulator (test image cropped and applied, Kurzgesagt avatar shown large and closed by a tap)
- [ ] 3.0.1: long-press a playlist to select several and delete them → selection mode in the music library (long-press enters, taps toggle, bar with ✕ / count / All / Delete under the filters, back cancels), confirmation, same side effects as a single delete (custom cover file, open pages closed; offline downloads are dropped by PlaylistDownloads.sync) — verified on the emulator: 3 playlists, 2 selected and deleted, the third kept
- [ ] 3.0.0: what is the music's audio quality → it was the best M4A (AAC ~128 kb/s, 44.1 kHz, seen in the playback log); now the highest-bitrate Opus first (~130-160 kb/s, 48 kHz), AAC as fallback; offline entries keep their exact AAC key so old downloads still play — verified on the emulator: a song played as audio/opus 48000 Hz. The user called it 3.0.0 (major format change)
- [ ] 3.0.0: didn't like the profile card in Settings, and the Mikeneko capsule did nothing → the capsule opens `ProfileEditor`, `ProfileCard` removed — verified on the emulator
- [ ] 3.0.0: Settings in landscape, tabs should be on the side → title + tabs in a 210 dp left column, content on the right (safe-drawing sides) — verified on the emulator in landscape
- [ ] 2.26.1: the « + » of the colors always overwrote the same single custom color, and a validated color couldn't be changed → a list of custom colors (`Appearance.customs`, prefs `accents_perso`, the old `accent_perso` becomes the first): « + » adds, long-press / tap again edits in place (and selects) or deletes — verified on the emulator: two colors added side by side, the first one changed in place by long-press while the second stayed
- [ ] 2.26.1: app at 90 Hz, video at its own rate (the phone showed Mikeneko capped at 60 Hz by the system, panel 60/90/120, no 50 Hz) → `ui/DisplayRate.kt`: window `preferredDisplayModeId` = 90 Hz, or during a video the lowest mode that is a whole multiple of its fps (30/60 → 60, 24 → 120, 25/50 → 50 if any, else 60); fps from the chosen NewPipe stream (`Built.fps` → `PlayerHolder.videoFps`) — compiled, not run: check with `dumpsys display` / `dumpsys SurfaceFlinger` on the phone (the maker's frame-rate policy may override). On the phone (2.26.1): the window does ask for 90 Hz (mode 2) but the display stays at 60: the system's default vote caps unknown apps at 60 → 2.26.2 also asks a frame rate on the views (Android 15+): to check again with dumpsys
- [ ] 2.26.0: no tutorial for a first launch or after a reset → 6 skippable pages (`update/Tutorial.kt`), shown on a fresh install or when the data was cleared, not after an update; replay in Settings › About; the notification prompt waits for it — verified on the emulator after `pm clear`: all pages, Skip, Let's go then the tastes page and the prompt, Replay, Import now opening Settings › Sync
- [ ] 2.26.0: like button higher than the buttons next to it on the video page (seen on a phone screenshot: Material buttons keep a 48 dp touch height for 40 dp shown, the row was top-aligned) → row centered vertically: to check on the phone
- [ ] 2.25.0: rare, very short freezes while a video plays → two recompositions found that come back during playback: every `WatchProgressBar` read the whole `WatchPositions` map (rewritten every 10 s) and Home's feed read the whole `WatchHistory` list (rewritten at each +2 % watched) just for `isEmpty()`; both now `derivedStateOf`. Cause not proven (not reproducible here, no playback tests on the VM): to check on the phone, then look at buffering if it persists. Then reported: the sound cuts too and the rest of the app stays smooth, so it's the player itself → TEMPORARY `player/PlaybackLog.kt` (buffering with time ahead, audio underruns, dropped frames, slow/failed loads, jumps incl. SponsorBlock skips, format changes) into `Android/data/app.mikeneko/files/lecture.log`, to pull with adb after a freeze; remove once the cause is found. First log (2.25.0): no buffering, no underrun, no jump, no audio focus taken by anything; sound goes to Bluetooth A2DP whose system output counted 118 underruns → suspect Bluetooth dropouts (the picture follows the audio clock). Added a STALL detector (position not advancing while READY + playing, with the audio output) and PLAYING lines to confirm. Then the user had a freeze WITHOUT Bluetooth: not Bluetooth (speaker output: 0 system underruns, nothing in the log either) → 2.25.1 ships the STALL detector to measure the next one. Next freeze (2.25.1): no STALL, and the user corrected: the SOUND CONTINUES, only the picture freezes → display side (the video is drawn through a TextureView inside the UI). `dumpsys gfxinfo` on the phone: 32 % janky frames, many "slow issue draw commands", GPU bimodal 4 / 11 ms, and a few 650-700 ms frames (+150-300 ms ones) = the freezes. 2.26.1 (TEMPORARY): SLOW_FRAME lines (FrameMetrics ≥ 100 ms, per-phase breakdown) in the same log. Emulator trace (3.0.2): during a video the UI thread does almost nothing (0.4 ms per frame), the whole cost is on the RenderThread/GPU, redone for every video frame; ambient mode alone tripled it (44 ms per frame vs 16 ms without it on the emulator, 99th percentile 65 vs 32) → the glow is now blurred on a layer 8× smaller each way, then stretched (same look): 27 ms, 99th percentile 34, GPU commands per frame 21 → 6.5 ms. The 650 ms frames could not be reproduced on the emulator, so the cause is still not proven: to check on the phone (and the SLOW_FRAME log after a freeze)
- [ ] 2.25.0: the glass search button should become the capsule by stretching, not pop a capsule next to it (✕ kept as a separate circle) → `SearchMorph` on Home, Music, personal playlists and channel pages — verified on the emulator: Home, Music and a playlist open, type, clear and close back to the circle; the feel of the stretch: to check on the phone
- [ ] 2.25.0: no way to delete the custom color → *Delete* in the color wheel when opened on the custom bubble (tap it again once chosen, or long-press it); falls back to Calico if it was the accent — compiled, not run: to check on the phone
- [ ] 2.24.0: synced lyrics 13 s late on a "Topic" track (Let's Go – Jaden Bojsen, 2:39) → LRCLIB has 8 synced entries for it (2:28 to 3:13), all the same copied LRC; the 2:39 one is picked but its timing is off. Lyrics sheet: *Out of sync?* mode (tap the line heard now = offset, Earlier / Later ±0.5 s, Reset), offset saved per track; `best()` now takes the closest duration — compiled, not run (needs a playing track): to check on the phone
- [ ] 2.23.4: pop-up windows without a closing animation → all 10 dialogs (5 confirmations + sync, GitHub ×3, profile, color wheel, bedtime reminder) go through `AnimatedDialog`: fade + slight shrink, own dim fading out — verified on the emulator that profile, color wheel and clear-history confirm open and close, look as before, and that the app takes taps right after closing; the exit itself is too short for screenshots: to check on the phone
- [ ] 2.23.3: narrow screen / bigger system font: play button floating between two lines of capsules, track tags squeezing the title to a few letters → play button next to the title, capsules on their own full-width row; the two tags stack unless width / fontScale ≥ 380 dp — built, not run on the emulator with a bigger font: to check on the phone
- [ ] 2.23.2: stutter of the play button at the top of a big playlist (140+ tracks) that is playing → `ShuffleButton` checked "is this list the queue" in O(n²) with a regex per comparison, on every return of the header; now one pass over id sets — cause found by reading the code after the size condition was reported; not measured before / after: to confirm on the phone
- [ ] 2.23.1: brief stutter of the play button when scrolling back to the top, only on the playlist that is playing → the playing-track bars freeze while a music page scrolls — the stutter itself could not be reproduced on the emulator (same frame times with and without music); verified there that the bars move when the page is still and are frozen during a scroll; to confirm on the phone
- [ ] 2.23.0: sync propagates removals (subscriptions, playlists and their tracks, albums, artists, favorites, later, liked, saved shorts, topics, cleared history / resume points); play button enters the capsule from below — verified with two linked emulators: a channel unfollowed on one disappeared from the other at the next automatic sync and was not sent back; the button rising into the capsule seen on a mix page. Not run: putting something back after removing it, playlists and history removals, the GitHub locker path, a page with the search button: to check on the phone
- [ ] 2.22.0: press feedback everywhere (shrink + light), music dock reworked (flying cover, always settles), play button of music pages and its top-bar capsule arrive together — verified on the emulator: a pressed row shrinks and lights up, the cover flies inside the glass and stays sharp, on a mix page the capsule is fully there when the button reaches it; to check on the phone (feel of the press feedback, landscape)
- [ ] 2.21.1: queue, music menus (Add to playlist…) and shorts comments open with the lyrics animation (grow out of the button, fold back, pull down to close) — verified on the emulator: comments from the bubble button, queue and Add to playlist from the player's button bar, lyrics still fine after the refactor; to check on the phone
- [ ] 2.21.0: Shorts tab without the dock + back button top left; holding a short or a video = 2× while held; quality label shows what really plays when the default is higher than the video's best; unavailable shorts are skipped — verified on the emulator for the Shorts part (dock hidden, back returns to Home, 2× badge while held and gone on release, a dead short replaced by the next one); the hold on normal videos and the quality label were not run there: to check on the phone
- [ ] 2.20.0: Settings split into 5 tabs; Shorts tab in the dock (hidden by No Shorts); shorts: next 3 preloaded, previous 2 kept ready — verified on the emulator: 5-tab dock, feed plays under the dock, a prepared short starts in ~0.2 s instead of ~1.2 s (forward and back), No Shorts brings the dock back to 4 tabs, settings tabs switch; landscape not tried: to check on the phone
- [ ] 2.19.2: sync as you go — a change starts a sync with the linked devices present (30 s later) and with the GitHub locker (1 min later), locker checked every 3 min while the app is open and on leaving, no rewrite when the locker already holds the same content — compiles, not run on a device yet: to check on the phone
- [ ] 2.19.1: sync and backup carry the watch history (without suggestions), resume points and For you topics (+ "topics page passed") — verified with two emulators: the empty device got the 4 history entries and 8 topics, its topics page disappeared; to check on the phone
- [ ] 2.19.0: optional GitHub account (device flow, client ID `Ov23li382cqk2S1o0ScM`), encrypted sync through a secret Gist, sync key shared over PIN links, profile import from GitHub — verified on the emulator: Settings section, real device code from GitHub, PIN sync between two new builds still works (extra key frame); the Gist sync itself needs a real sign-in: to check on the phone
- [ ] 2.18.0: local profile (nickname, photo, banner, 6 frames) at the top of Settings; nickname = name shown to linked devices — verified on the emulator (card, editor, frames; photo picking not tried there); to check on the phone
- [ ] 2.17.0: local sync by PIN (no account, no server), linked devices re-sync by themselves on the same private network, Sync now / Stop syncing per device — verified with two emulators (PIN pairing both ways, link sync without PIN found by mDNS, automatic re-sync); to check on two real devices
- [ ] 2.16.0: custom theme color (+ bubble → color wheel, own bubble, kept after restart) and 3 more presets (Sora, Yuzu, Hojicha) — verified on the emulator; to check on the phone
- [x] 2.15.3: lyrics pulled down shrink in place towards the button capsule under the finger (like the music dock), fold into it on release (far or fast), else reopen — tested by the user on the emulator
- [ ] 2.15.2: lyrics panel grows out of / folds back into the player button capsule (was a solid block sliding down); album in the player details only if same artist (a single opened an unrelated album with the same name) — verified on the emulator (-gpu host: swiftshader crashes the emulator when the music window opens); to check on the phone
- [ ] 2.15.1: the sorts in a Sort menu (glass sheet, a check on the one in use, a line for each) instead of a row of capsules — verified on the emulator; to check on the phone
- [ ] 2.15.0: playlist auto sort (My order, A–Z, Artist, Album, BPM, Camelot) + BPM / Camelot tags in Edit mode, analysed in the app — verified on the emulator (Get Lucky 116 BPM 10A, Uptown Funk 115 BPM 7B, albums found, BPM sort saved); to check on the phone
- [ ] 2.14.0: search in Subscriptions (channels + videos, live filter), search inside a channel, Popular tab (most viewed) on channel pages — verified on the emulator; to check on the phone
- [ ] 2.13.0: comments in the video page: the card stretches in place to a fixed height, scrolling inside it (no more window) — verified on the emulator; to check on the phone
- [ ] 2.12.0: bell notifications for year-old videos while brand new ones were missing — redone (known video ids per channel, nothing older than 3 days, hourly check); verified on the emulator (3 fresh videos notified, none for a channel whose videos are 12+ days old); to check on the phone
- [ ] 2.12.0: updates checked every 4 hours (launch, return to the app, background) — to check on the phone
- [ ] 2.11.20: resumed videos (progress bar on the thumbnail) stayed black with "Source error", play did nothing — fixed (cache key with the file size, DRC audio set aside, automatic reload on error, play reloads an errored player); verified on the emulator; to check on the phone
- [ ] 2.11.19: centre buttons no longer jump on fullscreen exit (first-frame lift fixed; controls visible during the morph, the 2.11.18 fade removed) — to check on the phone
- [x] 2.11.13: separate Edit songs page; dragged song stays under the finger, no jump at the top, saved on drop — verified on the emulator and on the phone
- [x] 2.11.12: playlist download button stuck "in progress" when everything was downloaded — downloads verified, back-off retries, unavailable songs, retry on return to the app — confirmed on the phone
- [x] 2.11.11: travelling play button back; Material 3 duration / LIVE labels and Moods row; first music window opening after launch warmed up — confirmed on the phone
- [x] 2.11.10: scroll stutter on music pages = never-ending animations (stuck download spinner after quitting mid-download, "playing" bars while paused); download watchdog + determinate ring + still bars when paused — confirmed on the phone
- [ ] 2.11.9: play button with two states (header / top pill, appearing with a fade), no travelling animation — to check on the phone
- [ ] 2.11.8: play button stutter during fast scroll on music pages (no stutter in Edit mode, where the header has no play button) — fixed by not rewriting its anchor values every frame; to check on the phone
- [ ] 2.11.4: Add | Edit (songs: remove + move) | Details (name, cover, delete) under the play button, search in the playlist (top right), dragged song kept below the top bar — verified on the emulator (drag held at the very top: list scrolled up, song became first; search "david"); to check on the phone
- [ ] 2.11.2: Reorder as its own mode, added songs at the top, auto-scroll while dragging near the edges — verified on the emulator (drag held at the bottom: the list scrolled to the end, the song moved there); to check on the phone
- [ ] 2.11.0: playlist Add | Edit (suggestions + search page, edit mode with name, cover, delete, one-tap remove, reorder only there), Video button in the music player — verified on the emulator (Add/Edit pill, edit mode, suggestions, + → ✓, 19 → 20 tracks); Video button to check on the phone
- [ ] 2.10.4: spectrum wave at 30 fps (system animations lagged a little with the music window open) — to check on the phone
- [x] 2.10.3: smoother music dock animation (pill ↔ window) — verified on the phone, much smoother
- [x] 2.10.2: faster music import (adaptive, 3 searches at once) — verified on the emulator: 72 searches in 26 s (was ~3.5 min), 19/19 songs, 52/53 artists
- [x] 2.10.1: Subscribed | bell as one split pill — verified on the phone
- [ ] 2.10.0: bell next to Subscribe (new video notifications, checked every ~2 h in the background) and update notifications — to check on the phone (turn a bell on, wait for a new video)
- [x] 2.10.0: connected Material 3 capsule rows, wider, lighter tonal colors — verified on the emulator
- [ ] 2.9.0: Share button on the video page; swipe down on the portrait video → mini player; leaving full screen in landscape stays in landscape; live video during the mini player morph (no freeze) — to check on the phone
- [ ] 2.9.0: dark scenes no longer blocky (Auto = step above the screen on Wi-Fi, highest bitrate at equal resolution) — to check on the phone with the same video as on YouTube
- [x] 2.9.0: accent colors + pure black background (Settings › Appearance), Material 3 buttons and capsules — verified on the emulator (Ocean + black)
- [ ] 2.8.0: import a TuneMyMusic export (CSV / TXT): pick playlists, songs found on YouTube Music, artists and albums to the library, duplicates merged — verified on the emulator with a real export (ASMR + Favorite Albums: 8/9 songs, 11/12 albums); to check on the phone with a bigger import
- [ ] 2.7.0: new "For you" (interest profile from watch time, likes, saved videos, topics; tastes page on a new phone; no more shared trending feed; fatigue) — to check on the phone
- [ ] 2.7.0: "What's new" page once after an update — to check on the phone (it should show right after updating to 2.7.0)
- [ ] 2.6.7: releases and update checks moved to Radinux/Mikeneko (public source) — to check on the phone: the next update arrives from the new repository
- [x] 2.6.6: glass wave refracting the page behind the window, more transparent (2.6.4's glass didn't show and the wave was quite opaque) — verified on the phone
- [x] 2.6.5: landscape dock centred on the screen (status bar hidden) or between the status bar and the bottom (shown) — verified on the phone
- [x] 2.6.4: wave in the cover's colour — verified on the phone; the glass didn't show (fixed in 2.6.6)
- [x] 2.6.3: more colourful wave, fading towards the bottom, without the progress inside — verified on the phone (replaced by the glass wave)
- [x] 2.6.2: spectrum as a continuous wave behind the music window (buttons no longer pushed down) — verified on the phone
- [x] 2.6.2: landscape dock below the status bar (no longer clipped) — verified on the phone
- [x] 2.6.1: download with a Python trace on the phone: Python / yt-dlp reinstalled and automatic retry — works on the phone
- [x] 2.6.0: downloads: "yt-dlp could not be installed" fixed (R8 broke Commons Compress) — verified on the emulator then on the phone
- [ ] 2.6.0: Music "For you" (suggested songs) and "Your mixes" (Artist mix, Rediscover, Keep as playlist) — to check on the phone
- [x] 2.5.3: music pill: fixed cover, next title visible from the start of the drag; music window with a single small bounce — verified on the phone
- [x] 2.5.0 → 2.5.2: music frequency spectrum above the progress bar — smooth, verified on the phone
- [ ] 2.4.0 (list from the phone): shorts blocker fixed ("For you", subscriptions, ≤ 1 min) — to check on the phone
- [ ] 2.4.0: number of songs + total duration of music playlists; no more numbers (cut after 99) — to check on the phone
- [ ] 2.4.0: playlist covers: imported photo, otherwise a mosaic of 4 covers — to check on the phone
- [ ] 2.4.0: lyrics panel closed by pulling it down, and the screen stays on while they're open — to check on the phone
- [ ] 2.4.0 → 2.5.1: black band with inverted rounded corners behind the shown status bar (rounder in 2.5.1) — to check on the phone
- [ ] 2.4.0: more transparent music player — to check on the phone
- [ ] 2.3.0: "No shorts" setting (Settings › Playback) hiding every short — to check on the phone
- [ ] 2.3.0: "Your shorts": bookmark in the Shorts player, separate list in the Library (grid, ✕ to remove) — to check on the phone
- [ ] 2.2.1: a short from subscriptions / "For you" opened in the normal player: recognised once loaded — to check on the phone
- [ ] 2.2.0: Shorts player (upright full screen, loop, swipe for the next one, Like / comments / share) — to check on the phone
- [ ] 2.1.12: the update pill leaves on its own after 6 s (it hid the top of the screen) — to check on the phone
- [ ] 2.1.10: video search sort capsules moving up and fading with the results (like the home categories) — to check on the phone
- [x] 2.1.10: update pill cut off ("Mikeneko 2.…") with a larger font: two lines + "Install" button — seen on the phone with 2.1.11
- [ ] 2.1.8: the player's "Like" thumb turns filled when the video is liked (on top of the orange capsule) — to check on the phone
- [ ] 2.1.4 → 2.1.6: in portrait, "next" touched the settings button; 2.1.4 moved them far too high, 2.1.6 moves them up just enough (6 dp gap) — to check on the phone
- [ ] 2.1.3: big code cleanup, nothing should change on screen. Go around: home, subscriptions (channel row, filters, unsubscribe), portrait / landscape / full screen player, mini player, music (pill, window, queue, lyrics, album / artist / search pages), comments (read-only), settings — to check on the phone

### Music: next ideas (Nov 7)
- [x] Import playlists exported with TuneMyMusic as a CSV or TXT file, duplicates
      merged (2.8.0)

### Subscriptions and backup (Nov 4)
- [x] 1.14.7: the Google Takeout import found no channel (CSV header in French) — verified on the emulator
- [x] 1.15.0: Mikeneko .xml import/export file (Settings → Backup) — verified on the emulator
- [ ] Re-import a real Takeout `abonnements.csv` on a phone — to check
- [ ] Idea, not chosen yet: import the `youtube.com/feed/channels` page saved from Chrome (.mhtml),
      without Takeout or a PC (inspired by youtube-subscription-extractor)

### Video player
- [x] Show the description, the release date and the time since release (seen on the phone on Nov 4)
- [x] Suggest other videos you might like: "Up next" (glass drawer in portrait since 1.14.3, a panel
      to slide up in full screen)

### Radio
- [x] Full dock on the Radio + a "music dock" (current station) above it, also on the other tabs while
      the radio plays (`MusicDock`)
- [x] Turn it into a real music player (chosen on Nov 1, verified on the emulator):
  - [x] Queue chaining on its own at the end of a song; shuffle; repeat (off / all / one);
        "previous" goes back to the start after 3 s; next/previous in the notification and on earphones
  - [x] Progress bar + time in the big player (not for live streams)
  - [x] Music search (YouTube Music via NewPipe): songs, albums, artists, playlists (`data/Music.kt`)
  - [x] Auto Mix: from a song, an endless queue of similar tracks (YouTube's "RD" playlist)
        — verified on the phone on Nov 3 (chains with the app on screen and in the background)
  - [x] More moods: 12 capsules (lofi, jazz, classical, chill…), one search per mood
  - [x] Downloads (MP3/FLAC/Opus/M4A) played in the Radio, offline (`data/LocalMusic.kt`)
  - [x] Your own playlists + reorder the queue / playlist by dragging the ≡ handle (`data/Playlists.kt`)
  - [x] Lyrics (LRCLIB, synced when possible, tap a line to jump there) (`LyricsSheet.kt`)
  - [x] Music search: suggestions while typing + a history separate from the videos'
  - [x] Big player replaced (Nov 3): the music dock stretches into a liquid glass window when pulled
        up (or tapped), folds down; main dock visible, works on every tab

## Set aside

- [ ] "Sign in to confirm you're not a bot" (Nov 1): YouTube temporarily blocked playback from the
      network's IP address (not an app bug). Wait a few hours; mobile data works. This block is not
      worked around: the app only reduces its own traffic (see above) and long playback test sessions
      are avoided.
      Nov 4: the "web" PoToken (WebView BotGuard) wouldn't help as is:
      NewPipeExtractor only asks for Android/iOS tokens. What already helps: the n-sig fix (1.10.3) and
      the offline cache (1.12: a cached song no longer asks for a stream).

- [x] "Could not connect to Google" error: no Google account at all any more (removed in the big
      cleanup, 2.1.3, along with Play Services)
