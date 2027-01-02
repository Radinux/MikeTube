# Mikeneko: technical notes (to pick the work back up)

This file explains **how** and **why** changes were made, so that anyone picking the project up
doesn't have to rediscover everything.
- What users see, version by version → `README.md` ("What's new").
- What is left to do or to check → `FIXES.md`.
- Here: the architecture, the files, the choices and the pitfalls.

Code comments are in French.

---

## 0. Build, signing, size, animation speed

- **Two apps since 4.0.0** (Gradle product flavors, dimension `app`, one `:app` module):
  - `tune` = **MikeTune**, the music: `applicationId` `app.mikeneko` (the old Mikeneko id, so it
    replaces Mikeneko and keeps its data), version in `app/version-tune.properties`.
  - `tube` = **MikeTube**, the videos: `app.mikeneko.tube`, version in `app/version-tube.properties`,
    same signing key.
  - **Separate source sets** (4.0.0): `src/main` holds what both apps use (data and sync, backup,
    the player core `PlayerHolder` and its audio effects, settings General / Sync / About, shared
    components); `src/tune` holds the music UI (`MusicPages`, `MusicWindow`, `MusicDock`, lyrics,
    romanizer and translation, song recognition, TuneMyMusic import `PlaylistImport`, `MusicSettings`)
    and `src/tube` the video UI (home and For you `ForYou`, player, Shorts, channels, subscriptions,
    comments, video library, `VideoSettings`). Each app has its own `ui/MikenekoRoot.kt` (MikeTune:
    Music / Account / Settings / Downloads with `GlassDock` and `TUNE_TABS`; MikeTube: the video
    routes with `FloatingDock`). What the shared code asks of each app goes through
    `app.mikeneko.Flavor` (one per source set: menus to close, content to refresh, shaders to warm up,
    extra import formats, background work) and, in settings, `FLAVOR_SETTINGS_TABS` /
    `flavorSettingsItems` / `CREDITS` / `FlavorImport*`. Tests of tune-only code are in `src/testTune`.
    A shared file must not reference a flavor file: both flavors must compile
    (`compileTuneDebugKotlin` and `compileTubeDebugKotlin`).
  - `BuildConfig.MUSIC` / `BuildConfig.VIDEO` remain for small differences in shared code (the sister
    app row in About, the update channel, the new-video notifications). The app name is a `resValue`; the strings that name the app live in
    `src/<flavor>/res/values(-fr/-es/-ja)/strings_name.xml` (one copy per app, keep both in step), as do
    `whats_new_title` / `whats_new_body`. Link filters: `src/<flavor>/AndroidManifest.xml`
    (MikeTune: music.youtube.com, MikeTube: the video hosts).
  - Both apps have an **Account** tab (`Route.Compte` = `AccountContent`: profile + one row per
    settings tab); settings open from there and go back to it.
  - One app plays one kind: MikeTune plays songs only (links too, audio only), MikeTube videos only, so
    the old "parking" of music behind a video (and back) is gone.
  - Data is NOT split: both apps sync the same encrypted Gist and read the same backup format
    (the sync merges and never erases, so each app keeps the other's data untouched). That is also
    how video data reaches MikeTube: connect GitHub or import a backup.
  - `./gradlew assembleRelease` builds and bumps both; `assembleTuneRelease` / `assembleTubeRelease`
    one. APKs: `app/build/outputs/apk/<flavor>/release/app-<flavor>-arm64-v8a-release.apk`.
- **Versioning**: `app/version-<flavor>.properties` (before 4.0.0: `app/version.properties`) holds the version of the next release build; every
  `assembleRelease` / `installRelease` uses it, then prepares the next one (last digit +1,
  `versionCode` +1). New feature: `minor` +1 and `patch=0` by hand. No upper limit on `minor` or
  `patch` (since 2.12: x.20.0 and beyond are fine; until 2.11 the rule was no x.20, so 1.19 → 2.0.0).
  **1.x was the beta; 2.0.0 is the first stable version.** `major` only goes up for a real big
  milestone, decided by the user.
- **ABIs**: one APK per CPU, `arm64-v8a` for phones and `x86_64` for the emulator; no 32-bit.
- **Release key**: official releases are signed with `~/.config/mikeneko/mikeneko-release.jks`, its
  password in `~/.config/mikeneko/signing.properties` (path can be changed with the
  `MIKENEKO_SIGNING` variable). Without that file, the release build is signed with the debug key.
  Back the key up: without it, no update can be installed on top of an existing install. SHA-256:
  `0F:0B:6E:19:0A:E7:2C:34:63:A0:20:03:61:12:9D:54:F9:F4:B8:6B:CF:DC:70:8A:09:99:3B:03:A7:96:83:DC`.
- **Size**: release APK arm64 ~59 MB (~50 MB of Python + ffmpeg for yt-dlp, ~8 MB of code after R8);
  the debug APK is neither shrunk nor compressed (~120 MB). yt-dlp installs itself (~125 MB unpacked
  in `no_backup/`) only the first time the Downloaded tab opens, and checks for its update at most
  once a day. Thumbnails: disk cache capped at 64 MB (`MikenekoApp.newImageLoader`). Downloaded files
  go to `Download/Mikeneko/Music` and `Download/Mikeneko/Videos` since 3.8.0 (`data/DownloadFolder.kt`), so
  they no longer count in the app's data; before, they sat in `Android/data/app.mikeneko/files/Movies`
  and `Music` (moved once, still read).
- **Dependencies**: all versions are in `gradle/libs.versions.toml`; keep **NewPipeExtractor** up to
  date (it follows YouTube's changes).
- **Animation speed**: `MainActivity` hands `setContent` its own recomposer (`fixedSpeedRecomposer()`
  in `ui/AnimationSpeed.kt`) with a fixed `MotionDurationScale`, so every Compose animation (menus and
  popups included) runs at the same speed whatever the phone's animation scale (only exception:
  animations turned off in accessibility). `ANIMATION_SPEED = 2`: `tween(400)` really lasts 200 ms
  (springs too). `delay()` never followed this scale: never sync an animation step with a `delay()`.
- **Liquid glass details** (`ui/glass/LiquidGlass.kt`): the video uses a `TextureView`
  (`res/layout/player_texture.xml`) so the glass can refract it. The music dock and its window are a
  single pane (`MusicDockWindow`) whose size follows `MusicPlayerState.expand` (0 = pill, 1 = window):
  the finger pulls it, a spring settles it; the window's content is built at its final size and only
  clipped by the pane, so the player isn't laid out again on every frame.
- **Google account code**: removed in 2.1.3; `data/GoogleAccount.kt` and the Google Cloud Console
  procedure are still in commit `11811f8`. Since MikeTune 4.3.0 / MikeTube 4.1.0 there is a YouTube account
  again, by cookies instead of the API (see "YouTube account" at the end).

---

## 1. Working conventions

- The app's **default language is English**; translations live in `values-fr`, `values-es` and
  `values-ja` (main `strings.xml` + `arrays.xml`, and each flavor's `strings_name.xml`).
- **Every shipped change = a new version.**
  - `patch` and `code` go up on their own with every `assembleRelease`, `installRelease` or
    `bundleRelease` (`app/build.gradle.kts`).
  - For a **new feature**: set `minor+1` and `patch=0` by hand in `app/version.properties` before
    building.
  - Careful: even `assembleRelease --dry-run` bumps the version. If that happens, put `patch` and
    `code` back by hand.
- **Releasing a version**:
  1. `./gradlew assembleRelease`, signed with the release key (see below).
  2. Check the APK: `aapt2 dump badging` (versionName) and `apksigner verify --print-certs`
     (SHA-256 `0f0b6e19…`).
  3. Commit, push, then publish the release on this repository (section 8 quinquies), with each APK's profile:
     `app/build/outputs/apk/<flavor>/release/baselineProfiles/0/app-<flavor>-<abi>-release.dm`, renamed like its APK
     (`MikeTune-4.8.0.dm`, `MikeTune-4.8.0_armeabi-v7a.dm`). Installing by adb: `adb install-multiple x.apk x.dm`, or
     `adb shell cmd package compile -m speed-profile -f <package>` afterwards.
  4. Update `README.md` ("What's new") and `FIXES.md`.
  5. For a version that brings something users should know about, rewrite `whats_new_body` (each flavor's
     `strings_name.xml`, 4 languages) **and change `whats_new_id`**: the "What's new" page shows it once after
     the update (section 8 duodecies).
- **After every install**, launch the app and check that it runs (`pidof app.mikeneko`,
  `dumpsys dropbox --print data_app_crash` for crashes). 1.12.0 crashed at startup and the error was
  only noticed afterwards.
- When a UI element is named loosely in a bug report, **take a screenshot first**. Example: "Up next"
  meant the full screen panel, not the portrait list, and the misreading cost two versions
  (1.14.3 → 1.14.5).
- Playback tests:
  - few video loads, with calm videos, so as not to get blocked by YouTube;
  - never work around YouTube's anti-bot checks (section 2).
- **Release key**: outside the project, in `~/.config/mikeneko/`. Never print its password.
- Emulator: an x86_64 AVD (APK `app-x86_64-release.apk`). If the install answers
  `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, uninstall the old test copy first. Close the emulator after
  testing (`adb emu kill`).

---

## 2. YouTube: blocks and the extractor (1.10.3)

- **Symptom**: "Source error" when starting a video.
- **Probable cause**: NewPipeExtractor 0.26.5's "n-sig" decryption was outdated.
- **Fix**: `gradle/libs.versions.toml` → `newpipeExtractor = "6cb36e9823"`, the **dev** commit of
  Nov 2 taken from JitPack, which contains #1545, #1556 and #1520.
  - API consequence: `Description.HTML` became **`Description.Type.HTML`** (`Description` is now a
    record). Files touched: `data/Comments.kt` and `player/PlayerHolder.kt`.
  - **To do**: go back to an official release as soon as one after 0.26.5 ships.
- **"Sign in to confirm you're not a bot"**: a temporary block of the network's IP address. It is
  **not worked around**.
  - A "web" PoToken through a WebView BotGuard (as described in the yt-dlp guide) is useless
    here, since NewPipeExtractor's `PoTokenProvider` only asks for Android/iOS tokens.
  - What really helps:
    - the n-sig fix;
    - the offline cache (section 4): a cached song no longer asks for a stream;
    - preloading with reuse.
    - **4.17.0 / MikeTube 4.10.0: `YouTubeRest`** (`data/`). `YouTubeRepository.stream` recognises the refusal
      (`SignInConfirmNotBotException`, HTTP 429), throws `YouTubeBusy` (a readable message) and starts a 30 min rest: calls with
      `background = true` (next song, the one after, shorts ahead, TV previews, details of offline songs, albums) fail at once, and
      `PlaylistDownloads` waits for its end without counting a failure. What the user plays is always asked; a success ends the rest.
    - Budget: under ~300 `stream` calls an hour for one network, all devices together. `TrackTags.fillAlbums` was at 900
      (one per 4 s): now `VideoItem.album` first, then one per 30 s. Downloads: 2.5 s apart for the first 30, then 10 s.

---

## 3. Music: library (1.11)

- `data/MusicLibrary.kt` (singleton `get(context)`, prefs `bibliotheque_musique`):
  - content: YouTube Music albums and playlists (`MusicCollection`) and artists (`ChannelItem`);
  - functions: `toggleAlbum`, `toggleArtist`, `hasAlbum`, `hasArtist`, and `addAll` for import;
  - two artists are the same if they have the same URL, or the same name when the URL is missing
    (an artist coming from a song).
- `ui/screens/MusicUi.kt`:
  - `MusicPage.Library`;
  - `enum LibraryFilter { All, Playlists, Albums, Artists, Downloaded }`, kept in
    `MusicState.libraryFilter`.
- `ui/screens/MusicPages.kt`:
  - `MusicLibraryContent`, plus the `SaveAlbumButton`, `SaveArtistButton` and `SaveCapsule` buttons on
    album and artist pages;
  - on the Music home, the "Your library" quick access tile and `Shelf(onMore)`;
  - `SquareCard(round)` for round artists.

---

## 4. Hidden offline cache (1.12)

**Idea**: everything the player reads from YouTube goes through a Media3 cache private to the app
(nothing in the gallery or in the files). What was played in full plays again **without a network**.

### `player/OfflineCache.kt`

Four stores (`enum Store`):

| Store | Folder | Size | Eviction |
| --- | --- | --- | --- |
| `Music` | `cacheDir/hors_ligne/musique` | 1 GB | LRU (`LeastRecentlyUsedCacheEvictor`) |
| `Videos` | `cacheDir/hors_ligne/videos` | 1 GB | LRU |
| `SavedMusic` | `filesDir/hors_ligne/playlists_musique` | unlimited | never (`NoOpCacheEvictor`) |
| `SavedVideos` | `filesDir/hors_ligne/playlists_videos` | unlimited | never |

- The stores share a single `StandaloneDatabaseProvider`.
- `warmUp()` opens them in the background at startup (`MikenekoApp`): reading a `SimpleCache` index
  on the first song would block the screen.
- **Stable keys**: YouTube URLs change every time, so every stream gets a key
  `setCustomCacheKey("<id>:<a|v|m><itag>")`: `a` for audio, `v` for video only, `m` for the
  "all-in-one" (muxed) video.
- **Index per store** (SharedPreferences): for each videoId, an `Entry` (url, title, channel,
  thumbnail, `audioKey`, `videoKey`, height, `at`).
- Functions:
  - `entry()` only returns the entry if the streams are **complete** in the cache (`complete()` uses
    `ContentMetadata.getContentLength` + `isCached`);
  - `playable(url, audioOnly)` looks in the downloaded playlists' store first, then in the playback
    cache;
  - `source(entry)` builds a `ProgressiveMediaSource` on a `CacheDataSource` **without upstream** (a
    gap = an error), merging video + audio if needed;
  - `prune()` only removes entries **older than an hour** whose cache is empty. A recent entry can be
    empty because the preloaded song hasn't started yet; a first version deleted them by mistake;
  - `clear()` (Settings) only empties `Music` and `Videos`; downloaded playlists stay.

### The rest

- `player/MediaSources.kt`:
  - `build(..., cache)` returns `Built(source, height, audioKey, videoKey)` and reads through
    `OfflineCache.factory(cache, upstream)` (`FLAG_IGNORE_CACHE_ON_ERROR`);
  - `bestVideo(streams, limit)` picks the video stream;
  - `downloadPlan(info, audioOnly, maxHeight)` returns the same keys for playlist downloads.
- `player/MusicLoadControl.kt`: a **subclass** of `DefaultLoadControl` that loads the whole song (audio
  only, not live, up to 20 min and 40 MB). The song thus ends up in the cache even if it isn't played
  to the end.
  - **Pitfall (1.12.0 crashed at startup)**: writing `LoadControl by base` in Kotlin does **not**
    delegate the Java interface's `default` methods, hence the error
    `getBackBufferDurationUs not implemented`. Extend `DefaultLoadControl` instead (1.12.1).
- `player/PlayerHolder.kt`:
  - `.setLoadControl(MusicLoadControl())`;
  - `play()` checks the cache **first** (music: `OfflineCache.playable`; video: the `SavedVideos`
    store);
  - if video extraction fails, it falls back on the `Videos` cache;
  - added functions: `rememberOffline`, `playOffline`, `offlineNowPlaying` and `fillDetails`, which
    completes the info in the background when the network comes back;
  - preloading (`Preloaded(..., offline)`) and `adoptPreloaded` handle an offline entry.
- Settings (`SettingsScreen.kt`, `OfflineSection`): store sizes and a button to clear them. Write the
  full name `OfflineCache.Store` (there is another `cache` in that file).

---

## 5. Downloaded playlists (1.13)

- `player/PlaylistDownloads.kt`: two instances, `PlaylistDownloads.music` and
  `PlaylistDownloads.videos`.
  - Functions: `init` (in `MikenekoApp`), `setDownloaded(id, on)`, and the `playlists`, `saved`,
    `current` and `busy` StateFlows.
  - A **single sequential worker** does the downloads:
    - a 2.5 s pause between two songs (to stay discreet with YouTube);
    - a retry 10 min after an error;
    - if the stream is already complete in the playback cache, it **copies** it; otherwise it
      downloads it with `CacheWriter`;
    - videos are capped at **720p**.
  - `busy` is wired to `MainActivity.busy()` (no cleanup during a download) and to
    `PlaybackService.onTaskRemoved`.
- `ui/screens/PlaylistDownloadButton.kt`:
  - `PlaylistDownloadCircle` on your own music playlists;
  - `PlaylistDownloadCapsule` on the Library's video playlists;
  - `DownloadedMark`, the small mark on each song;
  - a dialog confirming before removing downloads.
- `LibraryScreen.kt`: `PlayButtons` + `ShuffleVideosButton`, shuffle on video playlists,
  "Watch later" and "Liked" (1.13.1).

### Title and play button following the scroll (1.13.2 → 1.13.6)

- `MusicUi.kt`:
  - `class PageBar(title, onPlay, owner, passed: State<Float>)`;
  - `MusicState.bar` and `MusicState.barProgress` (0 outside the pages).
- `MusicPages.kt`, `PageBarEffect(state, list, title, onPlay)`:
  - progress = `(offset − (header size − bar − FADE_LEAD)) / FADE`, with `FADE = 90.dp` and
    `FADE_LEAD = 20.dp`;
  - this tuning was validated on the phone: leave it alone.
- **A single play button (1.15.3)**: the pill's small button was removed (an empty slot remains, a
  `Spacer` of `PLAY_SMALL`). `PlayAnchor` (`MusicUi.kt`) computes where the header's big button is:
  from the list's `layoutInfo` (top of the header), the button's position in the header and
  `MusicState.barPill` (the pill without its animation). Over `PLAY_TRAVEL = 56.dp` of scrolling, it
  slides and goes from 58 to 42 dp into the pill (y = place + travel·(1−t)², slowing down as it
  arrives). At t = 0 the header's button is drawn; as soon as t > 0, it is `TravellingPlayButton`
  (`RadioOverlay`), and the header's one goes to alpha 0. No `onGloballyPositioned` during scrolling
  for the position: it would be one frame late. The pill's fade (FADE / FADE_LEAD) is unchanged.
- **Pages' Shuffle (1.15.3)**: `ShuffleButton` is a toggle, on when `PlayerHolder.shuffle` is true and
  every song of the page is in the queue.
- **Pitfall (1.13.2, the bar never showed)**: a `derivedStateOf` read **only in a `SideEffect`**
  doesn't trigger recomposition. Read it during composition.
- **Offline = only what is downloaded (1.15.5)**: `OfflineCache.playable` only uses the playback cache
  (`Music` / `Videos`, the hidden cache of 1.12) when there is a network (`ConnectivityManager`,
  permission `ACCESS_NETWORK_STATE`). Without a network, only the `SavedMusic` / `SavedVideos` stores
  play. Before, after "Remove", a song already played in full stayed playable offline, which made the
  removal look broken. 1.15.4 deleted those songs from the cache on removal: that's reverted (the
  cache saves requests to YouTube), and it covered neither a playlist removed earlier nor a song played
  again afterwards. The player keeps the current song and its neighbours in memory
  (`MusicLoadControl`): those can finish playing without a network.

---

## 6. More liquid glass (1.14)

Reminder: a `LiquidGlass` only shows what is **behind** it. It must live in the `…Overlay` layer,
above the backdrop source, never inside it.
Parameters: `backdrop`, `cornerRadius`, `bezel`, `refraction`, `tint`, `frost` (the frosted glass
blur) and `onClick`.

### Glass pill and capsules

- **Music pages** (`MusicScreen.kt`, `MusicHeader`): a 50 dp glass pill, with the title and a 42 dp
  orange play button. Its alpha, translation and scale follow `barProgress`, and the reads go through
  `graphicsLayer`.
  - Taps going through the pill (1.14.1): once active, the pill consumes taps with
    `pointerInput { detectTapGestures { } }`.
- **`GlassChip`** (`ui/components/Components.kt`):
  - height 44 dp, `cornerRadius` 22;
  - Roux tint at 0.82 when the capsule is selected, otherwise `0x38100D0B`.
- **`GlassChipsRow`** (`MusicScreen.kt`): the music library filters and the music search kinds (when
  not typing). The "tabs" item of `MusicSearchContent` was removed.
- **Home** (`HomeScreen.kt`):
  - the categories moved into `HomeOverlay`, in `HomeCategories(state, backdrop)`;
  - the content follows them with `HomeState.categoriesShift`, updated by a `snapshotFlow` on the
    list;
  - in the list, a 56 dp `Spacer` (`CATEGORIES_HEIGHT`) keeps their place;
  - the capsules are moved with **`offset { }`** and not `graphicsLayer`, so the glass's
    `onGloballyPositioned` follows;
  - the search sort and filters are `GlassChip`s too;
  - **Vertical drag on a capsule (1.15.1)**: the glass layer is above the list, so Compose doesn't pass
    it the gesture. The `LazyRow` carries `Modifier.scrollable(list, Vertical)` on the list's
    `LazyListState`, and, before it, `Modifier.pullToRefresh(...)` with the same
    `PullToRefreshState`. `HomeState.list`, `pull`, `refreshing` and `onRefresh` are filled by a
    `SideEffect` of the content. The row is **never removed**: it stays empty once gone, because
    removing it would cut the gesture and its momentum. Its shift is bounded (`categoriesShift` is
    `MAX` when the list is scrolled down).
- The dark veil of `RadioOverlay` was removed.

### Light frost on every glass (4.0.0)

`LiquidGlass` always chains a blur of at least `LIGHT_FROST` (4 dp) under the AGSL refraction on
Android 13+ (Android 12 already blurred), and draws a white veil over the tint: `FROST_VEIL` (5 %)
with blur, `FROST_VEIL_FLAT` (12 %) below Android 12, where no blur exists, so the glass is still
visible there. If the music window lags again, measure (section 0) before touching it: the blur is
one more pass per glass piece.

### Lighter frosted glass (1.14.2)

- `SearchSuggestions.kt`: tint `0x70`, bezel 20, frost 26.
- `CommentsUi.kt`: tint `0x80`, frost 32.

### Player suggestions

- **Portrait (1.14.3/1.14.4)**: the "Up next" list under the video was removed from
  `PlayerScreen.kt`. Only a margin remains when there is a playlist or suggestions.
  - `ui/components/PlaylistDrawer.kt` became a tabbed drawer: `PlaylistDrawer(backdrop, onOpen)`, with
    `DrawerTab { Playlist, UpNext }` and `DrawerTabChip`.
  - Tapping a suggestion closes the drawer and starts the video. In `MikenekoRoot`,
    `onOpen = { openVideo(it.url) }`.
  - Clear glass: tint `0x9E120F0D`, **no frost**, and a text shadow through
    `CompositionLocalProvider(LocalTextStyle)`.
  - The drawer was kept, but since 1.17.1 only for videos from a playlist; the "Up next" list came
    back into the page (1.17.0), under the comments.
- **Full screen (1.14.5/1.14.6)**: `FullscreenSuggestions.kt`.
  - **Clear liquid glass, NOT frosted**: no frost, tint `0x4D100D0B`, and a shadow under the title.
  - Centred: `side = max(left inset, right inset of safeDrawing)`, then
    `padding(horizontal = side + 12.dp)`. The notch no longer shifts the panel to one side.

---

## 7. Subscriptions: Takeout import fixed (1.14.7)

- **Bug**: "no channels" with Google Takeout's `abonnements.csv` in French. The file starts with a BOM
  and its header is in French, while the parser looked for English columns.
- `data/Subscriptions.kt` (`SubscriptionImport`):
  - the BOM is removed;
  - dispatch: `MikenekoBackup.looksLike` means an XML backup, `{` NewPipe's JSON, and everything else
    is read as Takeout CSV;
  - Takeout is read **ignoring the header**: on each line, a field that looks like
    `UC[A-Za-z0-9_-]{22}` or a channel URL gives the id, and the title is the last field that is
    neither the id nor a URL;
  - the `csvFields` parser handles quoted fields.
- Verified on the emulator with a French CSV.

---

## 8. Mikeneko backup in .xml (1.15.0)

> 3.7.0: manual backups are now `.mikeneko` files (see 8 bis below); the XML described here is still
> read by the import and still used by device-to-device sync (LocalSync, GitHubSync, AutoSync), so a
> device not yet updated keeps syncing. `Content` gained `settings`, `app`, `date`.

`data/Backup.kt`, object `MikenekoBackup`:
- `export(context, out, appVersion)`;
- `read(input)` / `read(text)` returns a `Content`;
- `import(context, content)` returns `Added` (the number of items added per category);
- `looksLike(text)`.

Format (`android.util.Xml`, serializer and pull parser):

```xml
<mikeneko version="1" app="1.15.0" date="…">
  <subscriptions><channel id="" name="" url="" avatar=""/></subscriptions>
  <playlists kind="music|videos">
    <playlist name=""><video url="" title="" channel="" thumbnail="" duration="" live=""/></playlist>
  </playlists>
  <library><album …/><artist …/></library>
  <favorites>…</favorites> <later>…</later> <liked>…</liked>
</mikeneko>
```

- Import **merges** and never replaces. It relies on `Playlists.merge(name, items)`,
  `VideoLibrary.addLater` / `addLiked`, `Favorites.addAll` and `MusicLibrary.addAll`.
- Reimporting the same file adds nothing (verified on the emulator).
- Settings → Backup section: Export (`CreateDocument("text/xml")`, named `mikeneko-<date>.xml`) and
  Import (`OpenDocument`), with toasts.
- The Subscriptions screen accepts the .xml too, but only takes the subscriptions from it.

- 1.18.0: importing subscriptions from other apps (`SubscriptionImport`: NewPipe, FreeTube, Takeout,
  and our .xml) left the Subscriptions tab for `BackupSection` ("Import subscriptions", above the
  Mikeneko export / import). In `SubscriptionsContent`, `AccountCard` only shows if
  `GoogleAccount.ENABLED`; with no channel, an `EmptyCat` and an "Import" capsule (`onOpenSettings` →
  `Route.Reglages`).
- 1.18.1: subscription avatars. Takeout (CSV) and the RSS feed don't provide any. They come:
  - in passing, with no request: `PlayerHolder.play()` (the video's channel avatar) and a channel page
    (`ChannelScreen`), through `SubscriptionStore.setAvatar`;
  - in the background: `SubscriptionAvatars.fill` (`Subscriptions.kt`), started by the Subscriptions
    tab, one channel every 4 s, at most 30 per launch, with `YouTubeRepository.channelAvatar` (the
    channel page only, the smallest image ≥ 176 px). The pace is chosen to go easy on YouTube.

---

## 8 bis. Video resume (1.16.0)

- `data/WatchPositions.kt`: SharedPreferences `reprise_videos`, video id → `position;date`, at most 10
  (the oldest go out). Under 10 s or less than 20 s from the end: the entry is deleted (it will start
  over). Respects "history paused"; cleared by "Clear history".
- `PlayerHolder`:
  - saves (`saveVideoPosition`) on pause, at the end, before switching streams (`setCurrent`), on
    `stop()`, and every 10 s during playback (in case the app is killed);
  - `play()`: a video requested without a position (`startAtMs == 0`) resumes at the kept position.
- **Pitfall**: ExoPlayer calls its listeners during `setMediaSource` (`onIsPlayingChanged(false)`),
  while `nowPlaying` is still the old video. The new one's position would have been saved under the
  old id. Hence `positionOwner`: set to null in `setCurrent` (after saving the old position), and set
  again by `ownPosition()` right after `nowPlaying.value = …` (online and offline video).
- 1.17.0: the entry also keeps the duration (`position;date;duration`); `WatchPositions.progress()` is
  a `StateFlow` id → fraction, read by `WatchProgressBar` (`Components.kt`), laid in `VideoThumbnail`
  and in the history's small card (`LibraryScreen`). 1.16.0 entries, without a duration, get no bar.
- 1.17.0: suggestions are also in the player page (`PlayerContent`, under the comments,
  `CompactVideoRow`, without the thumbnail morph); the page scrolls back to the top on every new
  video. 1.17.1: `PlaylistDrawer` only shows for a video from a playlist; a single video only has the
  page's list.

---

## 8 ter. Rotation: only the video rotates (1.19.0)

- `MainActivity.setVideoRotation`: on the player screen (or in full screen), the window switches to
  `ROTATION_ANIMATION_JUMPCUT` (Android no longer animates the rotation); elsewhere
  `ROTATION_ANIMATION_ROTATE`. Called by `MikenekoRoot` (`onVideoScreen`).
- `MikenekoRoot` decides full screen **during composition**, when the orientation changes (no longer
  in a `LaunchedEffect`): otherwise, without Android's animation to hide it, a frame of the portrait
  player stretched to landscape showed. `onFullscreenChanged` runs in a `SideEffect`.
- `ui/components/RotationMorph.kt`: start = the inverse of the screen rotation (`Display.rotation`,
  old → new, brought to ±90°). To full screen: the video box starts sideways, at 9/16, in place of the
  portrait video (`portraitVideo`, kept even when the portrait player is gone), on the left or right
  depending on the direction. To portrait: sideways in the centre at 16/9, then to its place, `zIndex`
  above the page and a black veil fading out. `tween(700)` (~350 ms in reality).
- The full screen button (`toggleFullscreen`) no longer switches before the rotation: it forces the
  orientation, and the orientation change does the switch (safety net: after 1 s).
- 1.19.1 → 1.19.2: the mini player (`MiniPip`, `Video.kt`) is a **calico** cat head, like the logo:
  `CatHeadFrame` draws the white silhouette (`catHeadPath`, a polygon with rounded corners
  `roundedPolygon`), two patches (`clipPath` on the head), dark grey (`GrisChat`) on the left and
  orange (`RouxChat`) on the right, outline `Contour`, shadow; inside of the ears dark on the left,
  light on the right. Ears 30 dp high, 52 dp wide at the base, tip 13 dp from the edge (straight,
  extending the sides). Video 168 dp, 6 dp frame: `MiniPipSize` = 180 × 136.5 dp. The shapes were
  checked with a PIL rendering of the same geometry before installing.
- 1.19.3 → 1.19.4: `Pelage.Violet` is removed from the palette. Backgrounds without an image (`Cover`,
  the music pill and window, `rememberCoverColor`'s default, comment avatars, the ⋮ menu's thumbnail)
  are `RouxNuit`, icons / initials `RouxClair`.
- 1.19.5: music (`MusicWindow.kt`) no longer reads `PlayerHolder.nowPlaying` as is but `musicNow()`
  (nothing if it's a video); during a video, the pill shows `parkedTrack()` (the song set aside, found
  in the queue), its ▶ calls `restoreParkedMusic(autoPlay = true)`, and opening the window brings it
  back paused. The play buttons no longer touch the video.
- 1.19.6: `PlayerHolder.parkVideo()` (entering Music: pause + `parkedVideo` = URL and position) and
  `restoreParkedVideo()` (leaving: nothing if the video is still loaded, otherwise
  `play(…, autoPlay = false)`), called by `MikenekoRoot`. The mini player isn't shown on
  `Route.Musique`. The video doesn't come back while music plays. The set-aside music no longer
  reloads when entering Music while a video is loaded (the pill shows it, 1.19.5).
- 1.19.7: `MiniPip`: `LaunchedEffect(controls, poke)` hides the controls after `MINI_CONTROLS_MS`
  (3 s), `poke` restarted by play / pause. 1.19.8: veil, buttons and time bar in a fading
  `AnimatedVisibility` (340 / 480 ms, like the big player).
- No x.20: 1.19 was followed by 2.0.0.

---

## 8 quater. Landscape player page (2.0.0)

- `PlayerContent` is split into three pieces (`header`, `videoArea(modifier)`, `details`): portrait = a
  scrolling column (as before); landscape = a `Row`: on the left (60 % since 2.0.2) the centred video,
  rounded corners (the header is no longer there); on the right (40 %) the scrolling `details`.
  `RotationMorph.portraitVideo` is only updated in portrait.
- `MainActivity.applyFullscreen` returns whether the screen will rotate. Leaving full screen: portrait
  is forced only if landscape had been forced by the button and never "released" (phone kept upright,
  `releaseWhen == Hold.LANDSCAPE`); otherwise `releaseOrientation()` and it stays in landscape.
  `toggleFullscreen` switches right away when the screen doesn't rotate.
- `RotationMorph` only starts when entering or leaving full screen (`wasFullscreen != fullscreen`);
  `ROTATION_ANIMATION_JUMPCUT` only in full screen or on the player's portrait page: the landscape page
  rotates to portrait with Android's animation.
- Opening a video in landscape doesn't go full screen (automatic full screen only triggers when the
  orientation changes).
- 2.0.1: the progress bar moved from `details` into the video (`videoArea`): in the controls layer, a
  `Column` at the bottom (time + buttons, then `ProgressWithSegments` with sponsors, preview and
  marking); controls hidden, a 3 dp line (`progress.fraction`) fading. No auto-hide during a drag
  (`scrubbing`) or a marking (`marking`). Subtitles raised to 0.34.
- 2.0.2: in landscape, `header()` is no longer shown; the "minimise" arrow is a `GlassCircleButton` at
  the top left of the controls layer. Columns 60 % / 40 %.
- 2.0.3: in landscape, `statusBarSpacePadding()` only on the info column (the video centres on the full
  height), and `pullToMinimize` (drag down → mini player) on the video.
- 2.0.4: `RotationMorph.startZoom(toFullscreen)` (called by `toggleFullscreen` when the screen doesn't
  rotate, in landscape on the player): same `token` / `progress`, but without rotation. Full screen:
  the box starts at the size and place of `landscapeVideo` (the landscape page's video); back: the
  page's video starts from the size of the full screen picture, in the centre (`landscapeVideo(…)`),
  with the black veil. `videoArea` gets its `shape` and clips **after** the transformation; the left
  column goes above the info one (`zIndex`) during the zoom.

---

## 8 sexies. MikeTune downloads without yt-dlp (4.1.0)

- yt-dlp brings Python (13 MB) and ffmpeg (34 MB) into the APK: 47 of MikeTune's 72 MB. MikeTune only
  needs audio (APK 72 → 18 MB), and YouTube already serves it in two good formats, so it no longer converts anything:
  `youtubedl-android` is a `tubeImplementation` dependency, and `src/tune/.../data/Downloads.kt` replaces
  the yt-dlp one (same API: `Format`, `Task`, `tasks`, `enqueue`, `cancel`, `DEFAULT_FORMAT`, so the shared
  `DownloadsScreen` and the "busy" checks of `MainActivity` / `PlaybackService` work for both apps).
- Steps: `YouTubeRepository.stream` (NewPipe) → `MediaSources.fileAudio(info, opus)` (original track,
  highest bitrate, the other family if the asked one is missing) → read through `ChunkedDataSource`
  (2 MB ranges, like the player: YouTube throttles single long reads) into the staging folder →
  `MediaExtractor` hands out the packets (WebM Opus or fragmented MP4 AAC) → written by
  `AudioFiles.kt`: `OggOpusWriter` (RFC 7845: OpusHead copied from the WebM `csd-0`, OpusTags with
  TITLE / ARTIST / ALBUM and the cover as METADATA_BLOCK_PICTURE, granule = 48 kHz samples counted from the
  TOC byte of each packet, CRC 0x04C11DB7) or `M4aWriter` (plain MP4: ftyp, mdat, then moov with one chunk,
  `esds` from the AAC config, `udta/meta/ilst` ©nam ©ART ©alb covr) → `DownloadFolder.publish`.
- Tags: the same song found on YouTube Music by its title (same video id), else the video's title and the
  channel without "- Topic"; the cover is its album's, cropped square, at most 1000 px, JPEG.
- SponsorBlock: packets whose timestamp falls in a cut segment are skipped (no re-encoding; a cut lands on
  a packet boundary, 20 ms for Opus, ~23 ms for AAC).
- No MP3 (Android has no MP3 encoder) and no FLAC (a lossless copy of a lossy source). Checked with
  ffprobe / ffmpeg on generated files and on two real downloads in the emulator, also read by Android's media scanner (decode without error, tags, identical cover, also a 700 KB cover
  spanning many Ogg pages); `AudioFilesTest` checks page CRCs, granules and the MP4 box layout.

## 8 septies. Lyrics kept with downloads, smooth progress, vinyl (4.1.0)

- File downloads embed the lyrics the player would show (`LyricsRepository.find`): LRC text when synced
  (`Lyrics.toLrc`), else plain text; Opus comment `LYRICS=`, M4A item `©lyr` (both read by ffprobe).
  `EmbeddedLyrics.read` reads them back for local files in `LyricsSheet`, before any network lookup.
- Offline playlists / albums: `OfflineLyrics` (started by `Flavor.start`) follows
  `PlaylistDownloads.music.saved`, fetches the lyrics of each saved song once (pause 1.5 s, only with a
  validated network; offline is never recorded as "no lyrics") and keeps them in `LyricsStore`
  (`files/paroles/<id>.json`, or `<id>.aucune` retried after a week). `LyricsRepository.find` reads the
  store before the network. Lyrics of songs no longer downloaded are deleted.
- Progress: `rememberPlayerFraction` re-reads the player position every frame while playing (Media3
  estimates the position between internal updates) and `ProgressWithSegments` takes `progress: () -> Float`,
  read in the draw and layout phases only, so nothing recomposes per frame. `DockProgressBand` does the same.
  Before, both polled every 250 ms and moved in small steps.
- Vinyl: speed = (BPM / 120)^2.5 clamped to ×0.35..×2.5, still eased over ~1 s.

## 8 octies. Recommendations, genres, listening stats, constant progress (4.2.0)

- `ListeningJournal` (src/main, `files/ecoute.json`, 3000 tracks max, oldest dropped): per track, listens to the
  end (`plays`), partial listens, skips and the last listen. `PlayerHolder.watchListening` measures the time
  really played of each audio track (pauses excluded, × playback speed) and records it when the next track
  takes its place; length from the queue item, else the player. `ListeningJournal.outcome`: < 1 s ignored;
  ≥ 80 % (or ≤ 20 s from the end of a track of 1 min+) = complete; < 30 s and < half = skip; else partial
  (`ListeningJournalTest`). The first run seeds it from the 30 « recently played ».
- **4.16.0: `TasteEngine` (src/tune, pure, `TasteEngineTest`) replaces `Recommender` for "For you", the mixes and the
  automatic mix**; `Recommender.rank` stays for the suggestions under a playlist, and the seeds and cache key described below are gone. Ideas from
  InterTune's engine (GPL-3.0), rewritten for our journal, without its online learning of the weights.
  - `TasteProfile`: from `ListeningJournal.events` (now with a 5th field `a` = brought by the automatic mix, worth half). A listen's
    value = share heard (0 under 30 s, 1 from 80 %) − half of an early exit; activation = Σ value × (hours + 1)^−0.5, 3 listens per
    session at most (sessions are 30 min apart). Skip habit per artist and song over 90 days: log2(usual keep rate / its keep
    rate), a burst of skips counts once; ≥ 0.9 = refused, never for a liked song. Also: 8 moments of the week, overplayed this week,
    artists skipped twice in the session.
  - Seeds: 12 drawn by lot from the session, earlier today, recent likes, most present (half at this time of the week), 2 per artist;
    those of the last 3 h step back.
  - `TasteMemory`: every radio received (`files/radios.json`, 120, also those of the automatic mix through `Flavor.radioReceived`) and the
    cards seen 1 s on screen (`files/proposes.json`, 14 days). With 6 known seeds' radios the row is built at once and
    3 more are asked in the background; else 6 are asked first.
  - Row: lanes `Related` 12, `Artist` 7, `Again` 4, `Rediscover` 4, `Explore` 3; the lane furthest behind its share goes next, its
    best half first, the rest drawn by score; 2 per artist and 4 places apart, 3 per seed, one version of a song.
  - Signed in, `AccountHome.songs()` is one more radio (weight 0.8). Rebuilt after 2 h, or 3 listens and 30 min.
  - On demand (4.17.0): `MusicForYou.refresh` (pull down on `MusicHome`, `TvRefreshButton` on TV). Other seeds (the last ones step
    back), at most 3 new radios (6 when starting out) given 5 s, the account's home read again, and `TasteEngine.build(skip = …)`: the songs of the last 3
    rows only come back, at the end, when fewer than 15 others are found. `CatRefreshIndicator` is now shared (`ui/components`). On TV,
    `TvShelf(first = …)` sends the focus to the first song, with the button on its left; only while that card is composed.
  - Automatic mix: `Flavor.tuneMix` filters each page; after a skip `PlayerHolder.retuneMix` drops refused songs from the queue, only
    those the mix added (`mixAdded`) and never the next one, already prepared. MikeTube keeps YouTube's mix as is.
- `Recommender` (src/tune, pure, `RecommenderTest`): track score = (complete + 0.4 × partial − 0.7 × skip)
  halved every 45 days, + 1.5 when in a playlist; « disliked » = 2+ skips and more skips than listens (never
  suggested). Seeds = the 2 latest full listens + the best-scored tracks, 6 max, 2 per artist. `MusicForYou`
  fetches each seed's YouTube Music radio (6 requests instead of 3); a candidate scores Σ seed weight ×
  (1 − rank / 30), × 1.5 per extra radio that suggests it, × artist taste (up to +30 % for loved artists, up
  to −60 % with the artist's skip rate). Not suggested: playlist tracks, anything played in the last 3 weeks.
  2 tracks per artist max, ≥ 10 % artists never played. Artist mixes: the 3 favourite artists that have a
  seed. Rediscoveries: playlist tracks and tracks played 2+ times, not in the last 3 weeks, weighted random
  draw (same all day). Cache key = the favourite artists (6 h); the home re-reads the journal off the main
  thread at each new track and only asks YouTube again when that key changes.
- Journal events: every recorded listen is also appended to `files/ecoute.log` (`at;key;playedMs;c|p|s`, the
  last 100 000 kept) and entries keep `totalMs`; the first run's seed from « recently played » adds no event.
- Genres (`Genres`, src/tune, `files/genres.json`): MusicBrainz artist search (`artist:"X" OR alias:"X"`, a
  result with score ≥ 90 whose name, sort name or an alias matches once normalized) then the artist's
  `genres` (else genre-like `tags`). Spaces must be `%20` and `inc=genres%20tags`: MusicBrainz rejects `+`.
  1.1 s between requests, a User-Agent with the app version and repository (no personal data), only on a
  validated network; journal artists first (most played), then playlist artists; a pass every 10 min; not
  found = retried after 30 days, errors (non-404) retried next pass. `GenreFamily`: 18 broad families, a
  MusicBrainz genre goes to the first family with a keyword as a whole word (`dub` ≠ `dubstep`, `dance` ≠
  `dancehall`); an artist gets its top family and the second one if it weighs at least half (`GenresTest`).
  Uses: `TrackTags.Sort.Genre` (family rank, then artist; a genre chip on each row), genre mixes in
  `MusicForYou` (3 favourite families by artist taste: loved tracks of the family interleaved with new tracks
  from the radios of seeds of that family, 8+ tracks; the cache key includes the families).
- Stats (`ListeningStats`, pure, `ListeningStatsTest`; `MusicStats.kt`, Settings tab `Stats`, MikeTune only):
  4 weeks per day, 6 months per week, all time per month (36 max); time per hour of day; top artists by time,
  top songs by non-skip listens, top genres (time split between an artist's two families), most skipped (2+),
  average BPM weighted by time, BPM buckets and top Camelot keys from `TrackTags`. Computed on IO, again when
  genres or tags change.
- Progress (music player, pill band): `smoothPlayerProgress` advances at a constant speed: anchor position +
  frame time elapsed × playback speed; it re-anchors on the player only when off by more than 300 ms (a seek,
  buffering) or when the duration changes. Re-reading `currentPosition` every frame (4.1.0) still moved in
  small irregular jumps.
- A full-screen player (window edge to edge, corners squaring off, dock sliding away) was tried in 4.2.0 and
  removed: the user preferred the window.
- Leaving Music (Account, settings, downloads) closes the music search (`go()` in `MikenekoRoot`).
- Lyrics translation, 4.2.3 (`GeniusLyrics`, src/tune; jsoup 1.23.2 made visible to MikeTune, the version
  NewPipeExtractor already ships): only when the lyrics contain kana, kanji or hangul. `api/search/multi` with
  « artist title » → the first `song` hit whose primary artist and title match loosely (normalized NFKC,
  letters/digits only) and isn't a « Genius … » translation page; `api/songs/{id}` → `translation_songs`, the one
  in the app language, else English. Both pages: `div[data-lyrics-container=true]` minus
  `[data-exclude-from-selection=true]`, `<br>` = new line, `[Section]` lines split the parts. Pairing: line by line
  if both have as many lines, else sections matched in order by name (looking up to 2 ahead), kept when their
  line counts are equal. Our lines → Genius' original lines: exact key, else bigram Dice ≥ 0.6. Fewer than a third
  found → nothing (4.2.4: then the English translation is tried too). 4.2.6: sections matched by name whose line counts
  differ (`blocks`) go to runs of as many of our consecutive lines whose joined text is the whole section. Search (4.2.4): titles compared without
  brackets / « feat. »; another spelling of the artist is accepted for an identical title on the first hit; when
  only « Genius … » translation pages come back, `api/songs/{id}` → `song_relationships` `translation_of` gives the
  song. `Translation.genius` → « Translation: Genius community » on the source line.
  `LyricsTranslator.translate(lines, target, artist, title)` runs it next to the machine
  translation; English results go through the machine translator into the app language; lines Genius lacks keep
  the machine translation; `source` stays the machine-detected language (for « already in your language »).
## 8 quinquies. Updates from GitHub (2.1.0, moved in 2.6.7)

- **4.0.0: one repository per app**, `Radinux/MikeTune` and `Radinux/MikeTube`, both holding the same
  full source (push to both: remotes `origin` = MikeTune, `tube` = MikeTube). Each publishes only its own
  app's releases, tags `v<version>`. `AppUpdates.TUNE` / `TUBE` hold the repository, the tag prefix and the
  APK name prefix; an app lists `/repos/<its repo>/releases?per_page=30`, keeps published releases (no
  drafts or prereleases) with its tag and an APK named `MikeTune…` / `MikeTube…`, and takes the highest
  version (`AppUpdatesTest`). Settings › About opens the app's own repository and the sister app's latest
  release.
- `Radinux/Mikeneko` (2.6.7 to 3.11, code and releases) is **archived**, its README points to the two new
  repositories. Its last release, `v4.0.0` = **MikeTune 4.0.0** (APK `MikeTune-4.0.0.apk`, the only APK),
  is how installed Mikeneko 3.x move over: they read `/releases/latest` of that repository and its first
  APK, and MikeTune keeps the `app.mikeneko` id and the signing key. Before that, from 2.1.0 to 2.6.6, the
  APKs were on `Radinux/Mikeneko-releases` (archived too). No token in the APK (it would be extractable).
- **Publishing**: build, commit, push to both repositories, copy the APK to `MikeTune-<version>.apk`, then
  `gh release create v<version> MikeTune-<version>.apk --repo Radinux/MikeTune --target main --title "MikeTune <version>" --notes "<What's new>"`
  (same with `tube` / `MikeTube`). The tag name must be `v` + versionName (the tag also marks the exact
  source of the APK, for the GPL); the APK name must start with the app's name.
- 2.1.2: `UpdatePill` (a glass pill at the top, "Mikeneko X is ready · Update", ✕ later) as soon as
  the APK is downloaded; it replaces the toast. And `UpdateRow`'s buttons are in a `FlowRow` (text
  `maxLines = 1`, `softWrap = false`): in a `Row`, "What's new" got squashed and wrapped letter by
  letter.
- **Play Protect** triggers on every new version installed outside the Play Store (unknown file,
  unverified developer, `REQUEST_INSTALL_PACKAGES` permission). The app cannot and must not avoid it.
  Clean options: scan / send for scanning, or Google's developer verification (linking `app.mikeneko`
  and the signing key to a verified identity).
- `update/AppUpdates.kt`: `checkIfDue` (once a day, `MikenekoRoot`), API `releases/latest` (404 =
  nothing published = up to date), digit-by-digit comparison with the installed versionName, download
  into `cacheDir/mises_a_jour`, then `PackageInstaller` with
  `setRequireUserAction(USER_ACTION_NOT_REQUIRED)` (Android 12+: an app can update itself without a
  tap, same signature, if it was granted `REQUEST_INSTALL_PACKAGES` once). `UpdateReceiver` gets the
  answer (confirmation to show before Android 12, or an error).
- Automatic install in `MainActivity.onStop` (installing closes the app), unless music is playing;
  otherwise "Install now" in Settings › About (`UpdateRow`).
- Installing without a press also needs `UPDATE_PACKAGES_WITHOUT_USER_ACTION` in the manifest (added in 4.8.0 / 4.5.0): without
  it, Android shows its confirmation, and none at all when the app is in the background.
- **Compilation profile** (4.8.0 / 4.5.0): an update installed from an APK alone stays `verify` (`dumpsys package dexopt`)
  until the device's idle optimization, so it lags. `AppUpdates` also downloads `<same name as the APK>.dm` from the release
  (`Release.profileUrl`, Android 12+) and writes it in the same install session: Android then gives `speed-profile`, reason
  `install-dm`. No `.dm`, or a failed install with it (`sans_profil`): the APK alone, as before. A `.dm` only fits the APK
  built with it.
- On TV (`ui/tv/TvUpdate`, 4.8.0 / 4.5.0): checked at each opening (10 min apart at least), shown in a `Dialog` (its own window:
  `TvRoot` takes the focus back otherwise), installed as soon as downloaded. Found more than 15 s after opening: left to
  `onStop`. `essais` counts the installs tried for a version (2 at most). An app can't reopen itself after its update
  (starts from the background are blocked).
- Leaving the app on TV (4.8.0 / 4.5.0): `MainActivity.watchIdle` closes it after 5 min doing nothing (`IDLE_CLEAR_TV_MS`; 15 on
  phones), looked at every minute. An update being downloaded counts as work (`busy`).
- To test the update: a debug build signed with the release key (`-Pmikeneko.debugWithReleaseKey`), a lower version and code in
  `version-tube.properties`, and `Tv.detect` forced to true.

---

## 8 sexies. Big cleanup (2.1.3, `nettoyage` branch)

A deep cleanup of old code and merging of related pieces, done on a branch so that `main` (= 2.1.2)
stayed untouched. Nothing was meant to change on screen.

- **Google account removed**: `data/GoogleAccount.kt`, the comment bar (`CommentBar`, replies,
  `Comments.addMine`), `AccountCard` and the Subscriptions account button, the Settings'
  `AccountSection`, `SubscriptionStore.connected/setConnected`, the `Account` / `Send` icons, and the
  `play-services-auth` + `kotlinx-coroutines-play-services` dependencies. The subscriptions' `google`
  preference stays in old installs' prefs (no effect).
- **Split files** (same package, nothing renamed in the API):

  | Before | After |
  | --- | --- |
  | `PlayerScreen.kt` (1066 l.) | `PlayerScreen.kt` (page), `FullscreenPlayer.kt`, `PlayerControls.kt` (progress, centre buttons, autoplay, CC, fades) |
  | `MusicWindow.kt` (1181 l.) | `MusicWindow.kt` (pane + gesture), `MusicPlayerState.kt`, `MusicDock.kt` (pill), `MusicPlayerContent.kt` (open window, details), `MusicQueue.kt` (queue) |
  | `MusicPages.kt` (970 l.) | `MusicPages.kt` (album, artist, playlist, downloaded, your music), `MusicHome.kt`, `MusicSearch.kt`, `MusicPageHeader.kt` |
  | `PlayerHolder.kt` (1459 l.) | `PlayerHolder.kt`, `PlayerTypes.kt` (`NowPlaying`, `SettingsPage`, `SleepTimer`, `Repeat`), `VideoFrames.kt` (transition frame between video screens) |

  What was `private` and is now used across files became `internal`. `PlayerHolder` is still a big
  object: the rest shares too much private state to be moved out safely.
- **Radio → Music** in the Music tab's code: `RadioScreen.kt` → `MusicScreen.kt`, `RadioState` →
  `MusicState`, `RadioPage` → `MusicPage`, `RadioOverlay/Header/Content/Home` → `Music…`,
  `Route.Radio` → `Route.Musique` (the variable in `MikenekoRoot`: `musicPages`). Still "radio": a
  video's Radio button (`onRadio`, a real YouTube radio), `MkIcons.Radio`, `R.string.radio` /
  `error_play_radio`.
- **Merged duplicates**: `formatClock(ms)` (in `data/Models.kt`) replaces the music's `clock()` and the
  `formatDuration(x / 1000).ifEmpty { "0:00" }`; `shareLink` replaces the music's private `share`;
  `lerp` comes from `androidx.compose.ui.util`; the `musicKindLabel`/`kindLabel` and
  `libraryFilterLabel`/`filterLabel` pairs are now a single function each.
- **Unused code removed**: `CatEars`, `VideoLibrary.isLater/isLiked`, about fifty strings (EN + FR,
  including the `radio_*` ones and `tab_downloads`).
- **Tidying**: unused imports removed (~200), fully qualified names replaced by imports (~140; except
  `androidx.compose.animation.AnimatedVisibility`, written in full on purpose inside a `Column` so as
  not to pick the `ColumnScope` version), imports sorted, indentation of re-wrapped blocks fixed
  (whitespace only).
- **Pitfall met**: a cut by text pattern first took away the Subscriptions' channel row and filters
  (the end pattern was further down); restored from `HEAD`. Always reread the `git diff` of a
  deletion.

---

## 8 septies. Shorts player (2.2.0)

A full screen player like YouTube's; next shorts = the original list, then the suggestions.

- `ui/screens/ShortsPlayer.kt`:
  - `object Shorts`: `offer(list)` keeps the last 8 shown lists containing shorts (home and search
    through a `SideEffect`, a channel's Shorts tab and subscriptions on tap); `start(url)` (called by
    `openVideo`) finds the list containing the video and opens a `Session(items, index)` if it's a
    short (`VideoItem.isShort`, or a `/shorts/` link), otherwise resets the session to null.
  - `ShortsPlayer`: `VerticalPager`; the settled page (`settledPage`) starts
    `PlayerHolder.play(…, short = true)` (except the first, already started by `openVideo`). Near the
    end, the `related` items that are shorts get appended. Each page: thumbnail below,
    `VideoSurface(lastFrame = false)` only on the playing page (otherwise it would show the previous
    short's frame).
- `PlayerHolder.play(short = true)`: `REPEAT_MODE_ONE` + `loop`, no reading of `WatchPositions` nor
  `positionOwner` (a short doesn't replace a video in the resume list). `stop()` resets
  `playingShort` to false.
- `MikenekoRoot`: `Route.Lecteur` shows `ShortsPlayer` when `Shorts.session != null` (with only
  `CommentsPanel` above); `closeShorts()` stops playback and goes back to `beforePlayer`;
  `videoScreen` excludes shorts (no automatic full screen when rotating).
- 2.2.1: lists don't always know a video is a short (subscriptions RSS feed, "For you": `isShort`
  false). `NowPlaying.isShort` comes from `StreamInfo.isShortFormContent`, or failing that from an
  upright video (highest stream: width < height) of 3 min or less. A `LaunchedEffect(now)` in
  `MikenekoRoot` then calls `Shorts.adopt(now)` and `PlayerHolder.becomeShort()` (loop, no more
  resume): the player page gives way to Shorts.

- 2.3.0, "Your shorts": `VideoLibrary.shorts` (prefs `bibliotheque`, key `shorts`, loaded with
  `isShort = true`), `toggleShort` / `removeShort` / `addShorts`; bookmark `MkIcons.Bookmark` /
  `BookmarkFilled` in `ShortActions`; `LibraryPage.Shorts` → `ShortsPage` (a grid of `ShortCard`, now
  `internal` in `ChannelScreen.kt`, calling `Shorts.offer(shorts)` before opening); `MikenekoBackup`
  exports / imports `<shorts>`.
- 2.3.0, "No shorts": `AppSettings.hideShorts` (prefs `reglages`, `shorts_masques`).
  `VideoItem.looksShort` = `isShort` or a `/shorts/` URL (the subscriptions RSS only gives that).
  Filtered in `Feedback.allows` (home, "For you", player suggestions: `related` items are filtered on
  load), `SearchFilters.accepts`, the subscriptions list, a channel's tabs (read without observing:
  inside the `LazyColumn`) and the "Your shorts" tile.

---

## 8 octies. The "Mikeneko fixes list" (2.4.0)

- Shorts blocker: `VideoItem.looksShort` also counts videos of 1 to 60 s; the subscriptions RSS reads
  `<link href=…/shorts/…>`; `isShort` is kept in the lists' JSON (`toTrackJson`, key `short`) and the
  history's (`WatchHistory`, whose `related` items feed "For you": that's how shorts came back).
- `tracksSummary(tracks)` (`MusicSearch.kt`): count + total duration; `TrackRow(number)` is no longer
  used by albums.
- Covers: `Playlist.cover` (a path in `filesDir/pochettes`, a new name for every photo for Coil's
  cache); `Playlist.coverModel()` = the file, otherwise `PlaylistArt(4 URLs)`, otherwise the first
  cover. `PlaylistArtFetcher` (+ `Key`, registered in `MikenekoApp`) builds the 512 px mosaic with the
  `ImageLoader`. `Cover`, `PageHeader`, `SquareCard`, `QuickTile`, `CollectionRow` and
  `rememberCoverColor` now take an `Any?` model. The music pages' header buttons are in a `FlowRow`
  (they no longer get squashed).
- Lyrics: an `Animatable` `drag` as `translationY`, a `NestedScrollConnection` (the rest of the drag
  when the lyrics are at the top) and a drag on the top bar; closes past 120 dp or on a quick fling.
  Lyrics open: `view.keepScreenOn` (DisposableEffect).
- `StatusBarBand` (`MikenekoRoot`): a black `Canvas` the height of `statusBarSpace` + 34 dp (22 dp in
  2.4.0), minus a rectangle with rounded top corners (`PathOperation.Difference`), only if the status
  bar is shown and outside Shorts.
- More transparent music: `PlayerWindowContent`'s veil at alpha 0.55 → 0.8, dimming of the page behind
  0.38 → 0.22.

---

## 8 nonies. Music spectrum (2.5.0)

- `player/AudioSpectrum.kt`: `SpectrumRenderersFactory` (passed to `ExoPlayer.Builder`) builds a
  `DefaultAudioSink` with a `TeeAudioProcessor(AudioSpectrum)`: the PCM goes through unchanged, and a
  copy goes to `AudioSpectrum.handleBuffer` (audio thread). No `Visualizer` (it would need
  `RECORD_AUDIO`). Mono, a ring of 1024 samples, radix-2 FFT with a Hann window 30 times a second, 40
  logarithmic bands from 40 Hz to 16 kHz (each band's peak in dB, −60…0 dB → 0…1, treble raised by up
  to 6 dB), smoothing rise 0.65 / fall 0.2. Computed only while `listening` (set by the spectrum
  composable when the window is open).
- 2.5.2: `DefaultAudioSink` passes sound in chunks (~4 per second, when the AudioTrack has room):
  analysing on arrival stuttered. Now `handleBuffer` only fills a mono ring of 65,536 samples
  (`written` counts the total, `epoch` changes on every `flush`); and the composable moves a real-time
  playhead (`withFrameNanos`, only while playing), 0.5 s behind `written` (≈ the sound still in the
  speaker's buffer), and calls `bandsAt(playhead)` on every frame; the `Canvas` rereads a frame counter
  (redraw only).
- 2.5.3, pill (`MusicDockRow`): the cover no longer moves (`Crossfade`); only the text (`TrackText`)
  follows `swipe`, and the neighbour (`nextItem` / `previousItem`, the queue loops like `playAt`; on
  the right after 3 s, it is the current song, which "previous" restarts) is drawn at
  `swipe ± (width + 40 px)`. Confirmed swipe: the neighbour finishes its travel to 0, it is kept in
  `landed` (shown right away), then `swipe` goes back to 0 and `next` / `previous` is started;
  `landed` fades when `now` or `pending` catches up (2 s at most).
- 2.5.3, music window: `settle` springs 0.66/58 → 0.8/80 (opening) and 0.62/75 → 0.86/110 (closing): a
  single small overshoot.

---

## 8 decies. Music "For you" and "Your mixes" (2.6.0)

- `data/MusicForYou.kt`: seeds = the 3 most frequent artists (`cleanArtist(channel)`) in
  `MusicHistory` (last 30), with their latest song; `Music.mix(id)` for each (in parallel). "For you"
  = the mixes interleaved, without ids already played or in a playlist (30 at most). Mixes kept if ≥ 4
  songs: `GeneratedMix("mix:artist", …)`; plus "Rediscover" (your playlists minus recent plays, a
  shuffle stable over the day). `TimedCache` of 6 h, key = the seed artists.
- 4.2.5: in MikeTune `Music.mix` = `YTMusic.radio` (YouTube Music `next`, playlist `RDAMVM<id>`,
  `isAudioOnly`; continuation = `nextRadioContinuationData`, carried as `Page("ytmusic:radio", token)`; any failure
  → YouTube's RD mix). The radio has the type of its seed (song → official songs, music video → music videos, no
  `counterpart` anonymously), so a non-official seed is first swapped for `YTMusic.songVersion` (search « artist
  title », official song of the same artist with the same `titleKey`, else the same duration ± 2 s). Seed and its
  official version are dropped. `MusicForYou` drops `SongVersions.otherVersion` (another address for a song in
  your playlists or history: same artist + same title without « Artist - », or duration ± 1 s unless both are
  official) and keeps each `SongVersions.key` once. `Flavor.MUSIC_RADIO` = false in MikeTube.
- UI: `MusicHome` (`produceState` on the last song played: `cached` otherwise `load`), "For you"
  shelves (`SquareCard`, plays the list from the tapped song) and "Your mixes" (`PlaylistArt` mosaic);
  `MusicPage.Generated(mix)` → `GeneratedMixContent` (header, shuffle,
  "Keep" = `Playlists.merge(title, songs)`).
- 2.6.0, yt-dlp: in release, `YoutubeDL.init` → `ZipUtils.unzip` threw `ExceptionInInitializerError`
  (no message) ← "class … is not a concrete class": R8 broke Apache Commons Compress (zip extra fields
  created by reflection). `proguard-rules.pro` keeps `org.apache.commons.compress.**` and
  `org.apache.commons.io.**`. Reproduced then verified on the emulator (`Medium_Phone_API_37.0`, x86_64
  APK, Library › Downloads). `Downloads` now writes the error to the log (`Log.e`), shows kind +
  message + cause (`describe`), and `prepare` retries after a failure (`ready` recreated).
- 2.6.1: on the phone, downloads then failed with a Python trace ("frozen runpy,
  _run_module_as_main") while the same link in FLAC worked on the emulator. Likely cause: a Python /
  yt-dlp install damaged by the earlier failed attempts. `repair()` deletes
  `no_backup/youtubedl-android/packages/python` and `yt-dlp`, the `pythonLibVersion` preference (prefs
  `youtubedl-android`) and `maj_ytdlp`, then calls `initPython` / `init_ytdlp` (public); a single
  retry. `readableError` shows the last `ERROR:` line (or the trace's last line); `Log.e` keeps
  everything. If it fails again: `adb logcat | grep -A40 "téléchargement raté"`. After the 2.6.1
  update, downloads worked on the phone: the damaged-install hypothesis holds (the automatic repair
  was enough).

---

## 8 undecies. Spectrum wave in liquid glass (2.6.2 → 2.6.6)

- `SpectrumWave` (`ui/screens/MusicPlayerContent.kt`): behind the music window's content, aligned to
  the bottom, 28 % of its height in portrait, 46 % in landscape. It replaces the bars above the
  progress bar (2.5.0), which pushed the buttons too low. It doesn't show the progress (that's the
  progress bar's job).
- Colour: `rememberCoverColor` (the same as the window's veil, which is darkened), brightened in HSV
  (value 0.95), crossfading between songs.
- `ui/glass/LiquidWave.kt` (Android 13+): an AGSL shader receives the 40 crest heights as
  `uniform float crest[40]` and redoes the same curve as `quadraticTo` through the midpoints
  (quadratic B-spline, straight segments at both ends). Under the crest: refraction of the backdrop,
  tint and transparency fading towards the bottom, a highlight on the crest. The shader is compiled
  once as a test (`liquidWaveSupported`): if it fails, the wave drawn with a `Canvas` comes back
  instead of crashing.
- AGSL: no variable array index outside a loop, hence `at(k)` walking the 40 points.
- 2.6.6: the wave must refract **the page behind the window** (`MusicDockWindow`'s `Backdrop`, passed
  to `PlayerWindowContent` as `page`), not the window veil's `Backdrop`. With the veil, it redrew it on
  top of itself: opaque, and the refraction of a blurred gradient is invisible.
- 4.11.0: from 4.4.2 to 4.10 the wave refracted the veil (window without refraction); it refracts the page again, blurred (9 dp) and
  veiled in an inner layer of its own, under the layer that carries the wave's shader. TV and wide player: still their own background.

---

## 8 duodecies. New "For you" and "What's new" page (2.7.0)

Common recommendation principles: two stages (candidates, then ranking), aimed at watch time;
completion as a strong signal, interests picked at the start, diversity and exploration; fatigue for
things shown without engagement. Collaborative
filtering is impossible locally, but YouTube's related videos already are one, computed over all its
users: the point is to take them from the videos really watched.

- `data/Interests.kt`: the profile, computed on demand. `watchWeight(entry)` = engagement × recency
  (half-life 30 days); engagement from `WatchHistory.Entry.watched` (< 10 % → 0.1, ≥ 80 % → 1,
  unknown → 0.6). Likes +2, "Watch later" and video playlists +1, subscriptions +0.8 on the channel,
  "Not interested" −1.5 on the channel and −0.9 on its title's words (fading over 60 days), chosen
  tastes +1.5 on their queries' words (weaker as history grows: ÷ (1 + strength/10)). Topics = title
  words + tags, lowercased, accents removed, without stop words (EN/FR + YouTube noise) nor the
  channel's own name; a word seen on a single channel is damped. `topicMatch` / `channelMatch` give
  −1…1.
- `data/WatchHistory.kt`: entries keep `watched` (max fraction, from `PlayerHolder.saveVideoPosition`
  → `recordProgress`) and up to 10 `tags`; 200 entries (60 before), only the 60 most recent keep their
  related videos (file size); `loaded` tells when the file has been read.
- `data/Tastes.kt`: 20 themes (`taste_*` labels, `taste_q_*` query arrays, EN/FR), the chosen set,
  `skipped`, and a per-install `seed`.
- `data/Impressions.kt`: fatigue. `HomeContent` reports the For you cards that become visible
  (at most once per 30 min per video); score × 0.55^(views − 1), dropped after 5 views, forgotten
  after 10 days; saved when the feed leaves the screen; cleared with the history.
- `data/ForYou.kt`: personal candidates = related videos of the 25 most weighted watched entries +
  subscriptions' new uploads; score × (1 + 0.9·topicMatch + 0.5·channelMatch) × random 0.85–1.15 ×
  `Feedback.penalty` × fatigue; `diversify`. Discovery (1 in 5, `mix`): a random query of 1 chosen
  taste (3 when cold), one strong profile topic plus the word that most often goes with it in watched
  titles, surprise topics to fill a budget of 3 searches (4 when cold), and "one thing leads to
  another"; results filtered (views, ≥ 60 s), sorted by topic match + randomness, 6 per query. The
  random generator is seeded with `Tastes.seed` (stable for 10 min unless refreshing). No more
  `YouTubeRepository.home()` (trending kiosks + fixed searches, the same for everyone).
- `ui/components/TastesPicker.kt`: `TasteChips` (clay capsules, in the list = the glass source, so no
  glass) and `TastesPicker`, shown by `HomeContent` instead of the For you feed when history is
  loaded and empty, no taste is chosen and it wasn't skipped (no request meanwhile). Settings ›
  For you and history › Your tastes uses `TasteChips` too.
- `update/WhatsNew.kt`: `WhatsNew.pending` compares the installed versionName with the last one seen
  (prefs `nouveautes`); a first install (`firstInstallTime == lastUpdateTime`) counts as seen.
  `WhatsNewSheet` (frosted glass panel over a veil, in `MikenekoRoot` above everything) shows
  `whats_new_title` / `whats_new_body`.
- Checked on the emulator (fresh install): tastes page, then a feed from the chosen tastes
  ("Because you like Science"), no crash. French strings: use ’ rather than `&apos;` (aapt fails on
  an unescaped apostrophe).

---

## 8 terdecies. Import from TuneMyMusic (2.8.0)

- `data/PlaylistImport.kt`. TuneMyMusic doesn't document its file formats; a real export (1219
  lines) had `Track name, Artist name, Album, Playlist name, Type, ISRC`, then a service id column, UTF-8
  with a BOM, every field quoted, `Type` = Playlist / Favorite (liked songs, playlist "Favorite
  Songs") / Artist (followed artists: the name is in `Track name`, no artist) / Album (saved albums:
  the album name in `Track name`). Artist names can contain `,` or `&` ("OH, HAYIR!", "W&W"): never
  split them. The parser finds columns by name, picks `,` `;` or tab from the header, handles quotes;
  without a known header it reads "Artist - Title" lines (TXT).
- `preview()` → `Preview.groups` (one per playlist and kind, duplicates already merged in the
  counts) → `PlaylistImportPicker` (checkboxes, searches and minutes estimate; everything ticked if
  ≤ 150 searches, nothing otherwise) → `start()`.
- One search per distinct song (`key` = normalized artist + title without feat./remaster/live…),
  `Music.songs` then, if nothing matches, `YouTubeRepository.search` (ASMR, podcasts…). Best result:
  title word overlap + 0.35 if an artist word is in the channel or title, accepted from 0.6. Artists:
  `Music.artists` (exact normalized name first); albums: `Music.collections(…, Albums)` (≥ 0.8).
  Adaptive speed (2.10.2; before, one search every 2 s): 3 workers take tasks from a queue
  (`MAX_PARALLEL`), 250 ms pause; every error or timeout lowers the allowed parallel searches by one
  and doubles the pause (up to 1 search, 4 s); 20 successes in a row speed up again. 5 failures in a
  row (errors or timeouts, not "no match") stop the import (`Result.refused`). Measured on the
  emulator: 72 searches in 26 s. `estimateSeconds` = 0.6 s per search. Results are merged at the end, even after a stop: `Playlists.merge` per
  playlist (skipping songs already there), `MusicLibrary.addAll` for artists and albums.
- `busy` keeps the app from clearing itself in the background (`MainActivity.busy`,
  `PlaybackService.onTaskRemoved`). UI: `PlaylistImportProgress` under the Settings row,
  `PlaylistImportSummary` dialog at the end.
- Checked on the emulator with the real export (pushed to Download): picker groups, progress,
  summary. A full import of that file would be ~1100 searches (~40 min): import a few playlists at a
  time.

---

## 8 quattuordecies. Colors, Material 3, video quality and orientation (2.9.0)

- **Colors**: `ui/theme/Theme.kt`: `Accent` (7 presets: base / light / dark / night, no purple) and
  `Appearance` (Compose states `accent`, `amoled`, filled by `AppSettings.init`, saved as `accent` /
  `amoled`). `Pelage.Roux/RouxClair/RouxFonce/RouxNuit` and `Nuit/Coussin/Bord` are getters on
  `Appearance`, so everything reading them redraws when the setting changes; the cat's colors
  (`RouxChat`, `GrisChat`) stay calico. `MikenekoTheme` builds the Material 3 color scheme from them
  (`secondaryContainer` = Bord tinted 22 % with the accent, for tonal buttons). Settings ›
  Appearance: color swatches + pure black switch.
- **Material 3**: `Capsule` (Components.kt) = `Button` when selected, `FilledTonalButton` otherwise;
  player actions = `FilledTonalButton` with icon, like/dislike = a two-part pill in the button colors;
  tastes = `FilterChip`; downloads, SponsorBlock marker, bedtime reminder, What's new = Material
  buttons; the undo bar = `inverseSurface`. Still clay: `Tag` (small labels) and the dock's selection
  drop (inside the glass).
- **Video quality**: `MediaSources.autoMaxHeight` is now a getter: on an unmetered network, the first
  YouTube tier ≥ the screen's short side (1264 → 1440), otherwise ≤ the screen (as before), always
  720…1440. `bestVideo` compares tier, then "decoded in hardware" (`codecRank >= 3`), then **bitrate**,
  then codec and fps. Downloads use the same Auto limit.
- **Morph without freeze**: `VideoFrames.live(width)` grabs the current frame of the attached
  TextureView (`getBitmap(reuse)`, 640 px wide, one reused Bitmap). The destination screen is only
  hidden by alpha during the morph, so it already receives frames; `VideoMorphLayer` swaps the photo
  for the live frame on every screen frame once `firstFrames` moved and the video plays.
- **Swipe to the mini player**: `pullToMinimize` (PlayerScreen) uses `awaitVerticalTouchSlopOrCancellation`
  and only takes downward drags (upward ones go to the page scroll); in portrait it's on the video too,
  only when the page is at the top.
- **Orientation**: `MainActivity.physical` remembers how the phone is really held (orientation sensor,
  even with Android's auto-rotate off). Leaving full screen with the phone held sideways forces
  `SENSOR_LANDSCAPE` with `Hold.UNTIL_PORTRAIT` (released when the phone is turned upright). Before,
  the decision depended on `releaseWhen`, which only switched once the sensor had seen landscape
  *with auto-rotate on*, so it often forced portrait.
- Pitfall: in Python `re.sub`, a `\\n` in the replacement becomes a real newline; Android then turns it
  into a space (the 2.8.0 import summary lost its line breaks). Use a function as replacement.

---

## 8 quindecies. Notifications and connected capsules (2.10.0)

- `update/Notifier.kt`: channels `mises_a_jour` and `nouvelles_videos` (created in `MikenekoApp`),
  `WatchWorker` (WorkManager 2.12, `enqueueUniquePeriodicWork("veille", KEEP)`, every 2 h with a
  network). It checks:
  - the channels whose bell is on (`SubscriptionStore.bells`, prefs `abonnements` key `cloches`,
    off by default): `SubscriptionFeed.latest(listOf(sub))` (RSS, or the channel's Videos tab if RSS
    is down), notifies what was published after the last check (`cloches_vues`, per channel; the
    first check only records), 3 per channel at most, no live streams, no shorts with "No shorts",
    nothing already watched; thumbnail through Coil (`BigPictureStyle`); a tap opens the video
    (`ACTION_VIEW` to `MainActivity`).
  - an update once a day (`AppUpdates.latest()`), notified once per version (`maj_annoncee`);
    `AppUpdates.download` also notifies when the APK is ready (`maj_prete`). A tap opens the app with
    `EXTRA_UPDATE` → `AppUpdates.check`.
  - Nothing is posted without the permission (`Notifier.allowed`).
- `ui/components/BellButton.kt`: `FilledIconToggleButton` next to Subscribe (only when subscribed),
  on the player page and the channel page; asks for `POST_NOTIFICATIONS` (Android 13+) when turned on.
  Unsubscribing turns the bell off.
- `ConnectedChip` (Components.kt) replaces `GlassChip` and option rows of `Capsule`: 44 dp high, 22 dp
  side padding, 3 dp gap (`CONNECTED_GAP`), outer ends rounded and inner corners 6 dp, the selected
  one animates to a full pill in `primary`. The home categories, search sort (with the Filters chip
  apart), search filter options, music library filters and kinds, channel tabs, subscriptions filters.
- Lighter colors: `secondaryContainer` = cream mixed 30 % with the accent's light color, text `Encre`.
- 2.10.1: Subscribe and the bell are one split pill: `ConnectedChip(first = true, last = !subscribed,
  pillWhenSelected = false)` + `BellButton` (a `ConnectedChip` with an icon only, `last = true`).
  `WhatsNew.pending` ignored patch updates (same major.minor) until 4.6.1: it now shows the page once per
  `whats_new_id` (flavor `strings_name.xml`). Change that id whenever `whats_new_body` is rewritten.

---

## 8 sexdecies. Smoother music dock (2.10.3)

- `MusicDockWindow` read `state.expand.value` in composition (for the dimming veil): the whole dock
  recomposed on every animation frame. Now `derivedStateOf { open || expand > 0.01 }`.
- `MusicPlayerState.dragTo` / `stop` launch with `CoroutineStart.UNDISPATCHED`: the pane moves in the
  same frame as the finger (before, every move waited for the next main-thread turn).
- The window background no longer uses `Modifier.blur(60.dp)` (a RenderEffect recomputed on every
  frame, twice since the background is also recorded as the buttons' backdrop): the cover is loaded
  at 48 px and stretched (`FilterQuality.Low`), which looks blurred for free.
- 2.10.4: `SpectrumWave` still moves its playhead on every frame, but computes the bands and redraws
  (`frame++`, a new RenderEffect for `LiquidWave`) at most every 33 ms (`WAVE_FRAME_NANOS`): the
  open window no longer keeps the GPU busy on every frame (system animations lagged).

---

## 8 septdecies. Playlist management (2.11.0)

- `MyPlaylistContent` (MusicPages.kt): `editing` (rememberSaveable, back leaves it). Normal: download
  circle, Shuffle, and an Add | Edit split pill (`ConnectedChip`); song rows with ⋮ and the downloaded
  mark, no drag handle. Editing: `PlaylistEditPanel` (MusicPageHeader.kt: `OutlinedTextField` renaming
  live, Cover / Mosaic chips, Delete playlist touched twice, Done), rows with a leading ⊖
  (`TrackRow(leading = …)`, `Playlists.remove(id, index)`) and the drag handle. Deleting pops the
  playlist and its Add page from `MusicState.pages`.
- `MusicPage.AddSongs(id)` → `AddSongsContent`: suggestions = `Music.mix(videoId)` of 3 random songs
  of the playlist, interleaved, without the songs it had when the page opened, 40 at most; a search
  field (`Music.songs`, 400 ms debounce). Trailing `FilledTonalIconButton` + / `FilledIconButton` ✓
  (removes again). Tapping a row plays it.
- Music player: a Video `ActionSlot` → `onWatchVideo(url, position)` (MusicDockWindow → MikenekoRoot):
  the window folds and `openVideo(url, startAtMs)` opens the video at the music's position (the music
  is set aside as when any video starts).
- 2.11.2: a separate `reordering` mode (Add | Edit | Reorder pill): handles only, a hint and Done;
  Edit keeps name, cover, delete and the ⊖ buttons. `Playlists.add` inserts at the top.
  `ReorderState` auto-scrolls: given a scope and the hidden top / bottom insets (top bar, docks), when
  the dragged row is within `edge` of the visible area, a frame loop calls `list.scrollBy` (up to
  22 px per frame, faster closer to the edge), adds the scrolled amount to the drag offset (the row
  stays under the finger) and swaps rows as it goes; it stops at the end of the list or on release.
- 2.11.4: modes `details` (`PlaylistEditPanel`: name, cover, delete) and `songsEdit` (⊖ + handles,
  hint, Done); the Add | Edit | Details pill moved to `PageHeader(below = …)` (a new slot under the
  play button row), equal widths (`ConnectedChip(sidePadding = 8.dp)`), icons Pencil / Info.
  `MusicState.playlistFilter`: the top-right ⋮ of a playlist became a search (`PlaylistFilterField`,
  glass, in place of the title pill); the list shows matching titles / artists with their original
  indices; editing is turned off while filtering; back closes the search first.
  (2.11.6: replaced, see below.)
- 2.11.6: `ReorderState` follows the finger: `finger` (viewport coordinates, set to the row's centre
  on start, + every drag delta; unchanged by auto-scroll since the finger doesn't move on screen),
  the row drawn centred on it (`offset = finger − (slot + size/2)`), the swap target = the row under
  the finger, and the auto-scroll speed from the finger's position in zones of `edge` (110 dp) before
  the top bar / docks, quadratic up to 26 px per frame (2.11.7: the maximum, 64 px per frame, is
  reached when the finger gets to the top bar / docks line; at the top the finger stops around the
  bar, where the speed was only a third of the maximum). After a swap, `awaiting` blocks new swaps until
  the list is laid out again (or 100 ms): two drag events in the same frame used to swap twice and
  undo the move.
- 2.11.5: the music window background has no image any more, only the cover-color gradient (the 48 px
  cover stretched since 2.10.3 looked pixelated). The page bar pill's tap blocker is a separate
  `PillTapBlocker` composable shown once the pill is visible: adding / removing a `pointerInput` on
  the `LiquidGlass` itself rebuilt the pane mid-scroll (a short stutter of the travelling play button).
- 2.11.8: the header play button's `onGloballyPositioned` (called on every scroll frame) rewrote
  `PlayAnchor.inHeader / left / listTop` every time; `listTop` is a difference of two scrolling
  positions, so it changed by a rounding each frame and re-laid out the travelling play button. Only
  written now when it moves by more than half a pixel. Clue: no stutter in Edit mode, where the header
  has no play button.
- 2.11.9: no more travelling play button (`TravellingPlayButton` removed, `PlayAnchor` no longer
  used by the header). Two states: the header button (plain, scrolls with the page) and
  `PillPlayButton` in the top pill (`AnimatedVisibility` fade + scale, shown when
  `barProgress > 0.6`, in its own composable so only it recomposes).
- 2.11.10: the real cause of the music pages' scroll stutter (found by the user): any never-ending
  animation inside the page redraws it every frame, and the glass pill above with it. Two of them:
  `DownloadedMark`'s indeterminate `CircularProgressIndicator` (stuck forever when the app was
  removed from recents mid-download: the process stays alive for the download, gets frozen by the
  system, and the connection hangs without finishing or failing) and `PlayingBars`, which animated
  even while paused (hence "only with a song loaded"). Now: `PlaylistDownloads` exposes `progress`
  (2 % steps from `CacheWriter`'s progress listener), the mark is a determinate ring read at draw
  time in its own composable; `PlayingBars` draws still bars when `PlayerHolder.isPlaying` is false.
  Downloads have a watchdog: no byte for 45 s → `CacheWriter.cancel()` + closing the data source
  from a separate thread; still stuck 20 s later → the work is abandoned (`generation` bumped so the
  old one stops if it wakes up, item retried 10 min later) and a new worker starts.
  `MainActivity.onStart` calls `PlaylistDownloads.resume()` so a frozen download is detected within
  ~10 s. HTTP connect/read timeouts set to 15 s.
- 2.11.11: the travelling play button is back (2.11.8 code: `TravellingPlayButton` + the header's
  anchor with 0.5 px thresholds); the 2.11.9 `PillPlayButton` sometimes left the pill empty, and the
  stutter it was meant to fix came from the never-ending animations (2.11.10). `Tag` is a flat
  Material 3 `Surface` (8 dp corners, secondaryContainer colors) instead of `clay`. Music Moods: a
  `ConnectedChip` group (`Shelf(gap = CONNECTED_GAP)`) instead of gradient cards. `MusicDockWindow`
  warms the window up 1.5 s after launch: `liquidWaveSupported` touched (wave shader compiled) and
  `PlayerWindowContent` placed for 4 frames at alpha 0.004 (at 0 the renderer skips it), so its first
  real draw (display lists, image uploads, shader pipelines) no longer happens mid-animation.
- 2.11.12: `PlaylistDownloads` checks and fallbacks. `saved` = index entries whose streams are
  whole in the store (`OfflineCache.entry`), checked at start and on every sync; listed-but-broken
  entries are forgotten and downloaded again. Every download is checked the same way before counting.
  Failures: back-off 30 s / 2 min / 10 min / 30 min (`retryJob` comes back at the earliest retry, the
  worker itself stops so the app can still idle-clear); `ExtractionException` 3 times, or 5 failures
  that aren't network errors (cause chain: UnknownHost, Connect, SocketTimeout, SSL, stall…) →
  `unavailable` (persisted). Network errors never exhaust the tries. `resume()` clears `retryAt`.
  Turning a playlist's download off and on again retries its unavailable songs. The entry is stored
  under the requested id (not `info.id`, which could differ and made the entry look unwanted, so it
  was deleted and downloaded again forever). UI: complete = done + unavailable >= total; the ring
  pales while waiting for a retry (`working` flow); unavailable rows get a grey cross.
- 2.11.13: `MusicPage.EditSongs(id)` / `EditSongsContent`: title row + hint outside the
  `LazyColumn` (the list clips the dragged row, its viewport starts under them, so `topInset` = 0 and
  a finger above the list means full scroll speed). Edit mode removed from `MyPlaylistContent`.
  Moves change a local `mutableStateListOf` and are saved once on drop (`ReorderState.onDrop` →
  `Playlists.setItems`): before, every swap re-serialized all playlists to JSON on the main thread and
  re-ran the download sync, so the row lagged behind the finger. `ReorderState.settle`: swapping with
  the first visible item calls `requestScrollToItem(first, offset)` first, otherwise the LazyList
  keeps that item's key in place and jumps with it (the "top" bug). Checked on the emulator: song
  dragged from the middle and held above the list → scrolled to the top, became first, order saved.
- 2.11.14: music player Video button removed (`onWatchVideo` gone from `PlayerWindowContent`, `MusicDockWindow` and the root; `watch_video` string removed). `openVideo(url, startAtMs)` kept.
- 2.11.16: `RotationMorph.startZoom(toFullscreen = false)` no longer needs `landscapeVideo` up front:
  the first time, the landscape player page had never been laid out, so the zoom was skipped. `animate()`
  now waits (video held at its start) for `landscapeVideo` (400 ms max) and two frames before running,
  so the page's heavy first layout frames don't eat the animation.
- 2.11.17: `RotationMorph.landscapeVideo` / `portraitVideo` are snapshot state: the video's
  `graphicsLayer` re-runs as soon as the page reports its place. As plain vars, on the first exit
  the layer ran once with `null` (video drawn small at its page place during the hold frames), then
  jumped to fullscreen size when the progress started. While the place is still unknown the video is
  hidden (alpha 0) instead.
- 2.11.18: the real cause of the jump: the centre controls' `lift` (keeps them clear of the bottom
  row) came from `videoHeight` / `bottomBar` measured with `onSizeChanged`; on the first frame both
  were 0, giving a 38 dp lift, corrected one frame later (buttons jumped up and back). `lift` is now 0
  until both are measured. The controls overlay is also at alpha 0 while `RotationMorph.running`
  (`derivedStateOf`), fading back in over 200 ms.
- 2.11.19: the 2.11.18 controls fade during `RotationMorph` removed, so the `lift` fix can be seen on its own.
- 2.11.20: resumed videos stayed black (`Source error`, player IDLE) and play did nothing. Cause:
  the playback cache key was `id:kind+itag`, but YouTube serves different files under one itag
  (the "DRC" audio variant of itag 140/251, re-encodes). Resuming mid-video read the cached start
  of one file and fetched the rest of another (different length). Fixes: `OfflineCache.key` now
  appends the content length (`ItagItem.contentLength`, else the `clen=` URL parameter), so old
  partial entries are simply not reused; `bestAudio` drops `isDrc` tracks unless nothing else is
  left; `PlayerHolder.onPlayerError` calls `retry()` once per playback (forgets the video's played
  cache via `OfflineCache.forgetPlayed`, asks YouTube for fresh streams, same position, without
  letting the errored player's position overwrite the resume point); `togglePlay` on an errored
  (IDLE) player calls `retry()` too, since `play()` alone does nothing there. Checked on the
  emulator: resume at 11 min plays; Wi-Fi off + seek far ahead → `Source error`; Wi-Fi on + play →
  plays again at the same position.
- 2.12.0: bell notifications. Before, `Notifier.checkNewVideos` kept only the newest publish date
  per channel (`cloches_vues`) and announced anything newer. When RSS failed (even for one channel,
  `SubscriptionFeed.rssDownUntil` switches every channel to the Videos tab for 30 min), the tab's
  dates are approximations computed from "1 year ago" / "12 days ago" *at fetch time*, so they move
  forward on every check and land after the stored real date: old videos were re-announced, and the
  stored date drifted. Now `cloches_videos` keeps the last 80 video ids per channel (RSS and tab
  ids merged); a video is announced only if its id was never seen AND its date is less than 3 days
  old (unknown date = EPOCH = skipped); an empty/failed fetch changes nothing. First check of a
  channel only records. The worker runs every hour (`ExistingPeriodicWorkPolicy.UPDATE` so phones
  with the old 2 h schedule switch). Testing tip: WorkManager ignores a forced JobScheduler run of
  a periodic job that isn't due; delete `no_backup/androidx.work.workdb*` (debug build, run-as)
  and relaunch to get an immediate first run.
- 2.12.0: updates: `AppUpdates.CHECK_EVERY_MS` = 4 h, checked from `MainActivity.onStart` (launch
  and every return to the app) instead of a `LaunchedEffect` at launch; the background check
  (`Notifier.checkUpdate`) uses the same interval.
- MikeTube 4.10.0: pictures in comments. NewPipe skips them: `CommentImages` reads them from the same `next` answer, in
  `NewPipeDownloader` (no extra request). `commentSurfaceEntityPayload.imageAttachmentViewModel.commentImageAttachmentViewModel` (`width`,
  `height`, `image.sources`), tied to the comment by `commentViewModel.commentSurfaceKey` → `commentId`. GIFs come as animated WebP:
  coil-gif's `AnimatedImageDecoder` (API 28+), added in `MikenekoApp`.
- 2.13.0: comments. `CommentsPreview` + the glass `CommentsPanel` over the page became
  `CommentsCard(resetKey = info.url)` in the player page: folded it shows the count and the first
  comment; tapped, it grows (`animateContentSize`) to a fixed height (62% of the screen, 320–620 dp)
  holding the same `CommentList` (a LazyColumn with a bounded height inside the page's
  `verticalScroll`, so nested scrolling works: the list scrolls first, the page at its ends).
  `BringIntoViewRequester` scrolls the page to show the whole card once it has grown; `BackHandler`
  folds it; a new video folds it. `CommentsPanel` is now only used by the Shorts player
  (`Comments.open`). Checked on the emulator.
- 2.14.0: channel search and Popular. NewPipe has neither (no search tab, and its
  `YoutubeChannelTabExtractor.getPage` only reads `appendContinuationItemsAction`, while the sort
  chips answer with `reloadContinuationItemsCommand`). `data/ChannelBrowse.kt` sends the InnerTube
  `browse` requests itself through NewPipe's helpers (`YoutubeParsingHelper.prepareDesktopJsonBuilder`
  + `getJsonPostResponse`, same client and headers): search = `browseId` + params
  `EgZzZWFyY2jyBgQKAloA` + `query` (read only the selected tab, the header holds other lists);
  Popular = the Videos tab (`EgZ2aWRlb3PyBgQKAjoA`), then the token of the 2nd sort chip (always
  Latest, Popular, Oldest; `chipViewModel`, or the old `chipCloudChipRenderer`); more pages =
  `continuation` token from `continuationItemRenderer`. Items are parsed with NewPipe's public
  `YoutubeStreamInfoItemExtractor` (`videoRenderer`) and `YoutubeStreamInfoItemLockupExtractor`
  (`lockupViewModel` of type VIDEO). Pitfall: in a channel's tabs the lockups have no channel row, so
  NewPipe reads the views row as the uploader name: the channel name is forced on every item.
  nanojson is added as a direct dependency at the exact version NewPipeExtractor requires (it was
  only on the runtime classpath). UI: `ChannelSearch` (query / submitted) shared by `ChannelOverlay`
  (magnifier → glass field, ✕) and `ChannelContent` (results replace the channel header and tabs;
  back closes it, from `MikenekoRoot`); `POPULAR` is a pseudo tab kind after Videos. Subscriptions:
  magnifier next to the title, `folded()` (lowercase, accents removed) filters the avatars row and
  the feed. Checked on the emulator.
- 2.15.0: playlist sort and BPM / Camelot. The user chose local analysis (no outside database) and
  albums read in the background. `data/TrackTags.kt`: per track (`trackKey` = video id, or the file
  URL) bpm, camelot, album, `analyzed`, `albumChecked`, in prefs `tags_morceaux`; `TrackTags.sorted`
  (Collator, unknown values last, stable); `fillAlbums` reads `YouTubeRepository.stream` one song every
  4 s (30 s after an error, not marked) and `albumNameFrom` on its description; `PlayerHolder.play`
  also stores the album of a song it plays (the StreamInfo is already there). `Playlist.sort` (JSON
  `sort`) = `TrackTags.Sort.id`; dragging in Edit mode saves that order and switches back to My order;
  removal is by URL (the shown list can be sorted). `player/TrackAnalysis.kt` (`TrackAnalyzer`): one
  low-priority thread; a song is analysed only if it is whole on the phone (local file, or
  `OfflineCache` SavedMusic / Music entry, copied to a temp file), so a song played gets analysed
  ~40 s / 120 s after it starts (`watch`, the whole track is cached by `MusicLoadControl`).
  MediaExtractor + MediaCodec → mono, box-decimated to ~11 kHz, 90 s from the middle (intro skipped).
  `player/TrackDsp.kt` (pure Kotlin, JUnit tests in `app/src/test`, `./gradlew testDebugUnitTest`):
  tempo = log spectral flux (1024 / hop 128), local-mean removal, autocorrelation, every 0.1 BPM from
  60 to 200 scored on its 4 first multiples × a log-Gaussian prior around 120, then the double tempo
  if it explains ≥ 70 % as well (174 not 87); key = chromagram 55 Hz–1.76 kHz (8192 / hop 4096,
  triangular weight around each semitone, each frame normalised) correlated with KeyFinder's major /
  minor profiles, mapped to Camelot. Real check on the emulator: Get Lucky 116 BPM (10A: its Bm–D–F♯m–E
  is listed as F♯ minor 11A or B dorian), Uptown Funk 115 BPM 7B (D minor 7A is the usual answer:
  relative major / minor is the typical miss, same wheel number).
- 2.15.1: the sort capsule row became `SortButton` (Capsule, next to Shuffle and in Edit mode) opening
  `MusicSheet.SortPlaylist` → `SortMenu` in `MusicSheetHost` (check on the current sort, a
  description per option, the "not analysed yet / albums" note at the bottom). New icon `MkIcons.Sort`.
- 2.15.2: `LyricsSheet(anchor)`: `MusicPlayerState.lyricsAnchor` = window bounds of the player's
  button capsule (`onGloballyPositioned` in `MusicPlayerContent`). One `Animatable` (0 = capsule, 1 =
  open; spring) lerps the glass rect (left / top / size / corner radius) from the anchor to the open
  panel (bottom, 78 %, pulled down by `drag`); the sheet stays composed until it is back to 0. The
  content is laid out at the open size (no reflow), top-aligned, clipped by the glass and faded in
  over the second half. `Music.albumOf` now keeps only albums whose artist matches the song's artist
  or one credited in the description (`creditedArtistsFrom`, `folded`): a single shares the song's
  name and the album search could return another artist's album.
- 2.15.3: the lyrics drag no longer translates the panel: `drag` / `travel` (open height minus the
  capsule's) is subtracted from the morph progress (`p = progress × (1 − pulled)`), so the panel shrinks
  in place towards the capsule under the finger. On release past 120 dp (or a fling > 1500 px/s)
  `onClose` → the close effect snaps `progress` to the shrunk value, resets `drag`, and springs to 0
  with the finger's velocity; otherwise `drag` springs back to 0.
- 2.16.0: `Accent` is a data class (was an enum): `Accent.presets` (3 new: Sora, Yuzu, Hojicha) and
  `Accent.custom(color)`, which derives `light` / `dark` / `night` from the color's HSV. Prefs:
  `accent` = preset id or `perso`, `accent_perso` = ARGB; `Appearance.custom` keeps the custom color
  even when a preset is chosen (its bubble stays). `ui/components/ColorWheelDialog`: sweep gradient of
  hues (clockwise, like the finger angle with y down) + radial fade to grey at the centre; tap or drag
  sets hue (angle) and saturation (distance, at least 0.12); the value is fixed at 0.92 so the dark text
  of selected buttons stays readable; the "Use it" button previews the color.
- 2.17.0: local sync (`data/LocalSync.kt`, UI `ui/screens/SyncDialog.kt` + `SyncSection`). No account,
  no server; idea from LocalSend (announce on the LAN, talk directly), simpler. Payload = the
  `MikenekoBackup` XML both ways, merged with `MikenekoBackup.import` (merge-only). Transport: one TCP
  connection, length-prefixed frames; door = `ServerSocket(53318)` (random port if taken), announced
  with NSD/mDNS `_mikeneko._tcp` (TXT `id`, `nom`, `pin` = showing a PIN). Handshake: hello (protocol,
  `pin` / `lien`, device id, base64 name, ephemeral P-256 public key) both ways → ECDH → HKDF-SHA256
  (salt = SHA-256 of both public keys, host first; info = `mikeneko-sync|pin|<PIN>` or
  `…|lien|<secret>`) → AES-GCM with per-direction counter nonces. The joiner sends an encrypted
  proof; the host answers `ok` encrypted, or `non` / `inconnu` in clear. Wrong PIN = GCM failure; 5
  failures → new PIN. After a PIN sync both store a link (peer id, name, 32-byte secret = HKDF of the
  same exchange, last sync, last host:port reached). `LocalSync.start` (app start) keeps the door,
  the announce and the discovery running while links exist (or the sync screen is open), restarts them
  on network changes, and `autoLoop` (every 30 s) syncs a linked peer seen on the network: the smaller
  device id initiates, at most every 5 min, again every 15 min (the other one as a fallback after
  30 min). `syncNow` uses the discovered address or the last one reached. `unlink` sends a `Goodbye` right away
  when the peer is reachable (link handshake, then the sealed `mikeneko-adieu` instead of the backup:
  only the real partner can say it) and the peer forgets the link; otherwise the peer gets `inconnu`
  at the next meeting (if this device still has its door open) and unlinks too. The host side doesn't take the outgoing-sync mutex
  (two devices starting at once would wait for each other until the timeout). Pitfall: the join must
  run in `LocalSync`'s own scope: in the PIN screen's scope it was cancelled as soon as the screen
  switched to "Syncing…", so the joiner never imported. Known limit: a short PIN without PAKE lets an
  active man-in-the-middle present during the pairing minute guess it offline. Test setup: two
  emulators (Pixel_10 + Medium_Phone) share the virtual Wi-Fi 10.0.2.0/24, so mDNS works between them;
  `adb forward` + "Type its address" also works.
- 2.18.0: profile (`data/Profile.kt` = `ProfileStore`, prefs `profil`; images copied into
  `filesDir/profil`, photo 512 px, banner 1600 px, new file name each time). Frames are drawn by
  `ui/components/ProfileAvatar` (Canvas behind the photo for ears / glow, in front for rings, flowers,
  gems, stars; the whole is the photo × 1.44). The Calico ears don't use `drawEar` (its 6 dp white
  stroke swallowed a small ear): own rounded triangle, contour proportional to the radius, smaller pink
  inside. `ProfileCard` (top of Settings, the photo overlaps the banner through a `layout` that removes
  the gap) and `ProfileEditor` (dialog). `LocalSync.deviceName()` = the nickname, else the model.
- 2.19.0: GitHub account (`data/GitHubSync.kt`, UI `ui/screens/GitHubUi.kt` + `GitHubSection` in
  Settings). OAuth **device flow** with the public client ID of the "Mikeneko" OAuth app (no client
  secret in the app, so the app's "Expire user access tokens" must stay off: refreshing needs the
  secret). Scope `gist`. Token and sync key are sealed with an AndroidKeyStore AES-GCM key
  (`mikeneko-github`), prefs `github`; a restored backup on another phone can't open them and simply
  looks signed out. Locker = secret Gist with file `mikeneko-sync.json` = JSON
  `{mikeneko, version, updated, data}`, `data` = base64(nonce 12 + AES-GCM(gzip(backup XML)))`, AAD
  `mikeneko-gist|1`, AES key = HKDF-SHA256 of the 20-char sync key (alphabet without 0/O/1/I/L). Sync =
  read, decrypt, `MikenekoBackup.import`, export, encrypt, PATCH (POST when there is no Gist; a 404
  makes it look again / recreate). Content over 1 MB comes `truncated`: read `raw_url`. 401 → signed
  out, "sign in again". `MainActivity.onStart/onStop` → `syncIfDue` (10 min gap). A device that finds
  the Gist without the key shows "type the sync key". `LocalSync.exchange` now sends one more sealed
  frame after the backups (`{"cle": …}`) and adopts the peer's key when it has none; wrapped in
  `runCatching` so 2.17/2.18 peers (which neither send nor read it) still sync.
- 2.19.1: `MikenekoBackup` also writes `<tastes skipped>` + `<taste id>`, `<history>` + `<watched url title
  channel channelId at part tags="a|b">` (no related videos: the file would grow a lot) and
  `<positions>` + `<position id ms at duration>`. Import: `Tastes.merge` (union, marks the topics page
  passed), `WatchHistory.merge` (union by URL, newest date and biggest watched part win, capped at 200),
  `WatchPositions.merge` (newest wins, capped at 10); history and positions are skipped when history is
  paused on the receiving device. `WatchHistory.ensureLoaded()` (synchronized) because a sync can
  arrive before the background file read. Limit: merge never deletes, so a history cleared on one
  device comes back from a linked device that still has it.
- 2.19.2: `data/AutoSync.kt` (started in `MikenekoApp`). It merges every StateFlow the backup carries
  (`drop(1)` each) and, on a change, starts one countdown per target: 30 s → `LocalSync.syncPresent`
  (linked peers seen on the network, 15 s gap per peer), 60 s → `GitHubSync.syncNow`. Changes during a
  countdown ride along (the watched part moves every 10 s during a video: one sync a minute, not six).
  No ping-pong: each target keeps the SHA-256 of the full export (`fingerprint`, version left empty) of
  what it last synced; an import changes the flows but not the fingerprint, so nothing leaves again. For
  GitHub the fingerprint is taken right before the export that gets written (a change during the upload
  is then seen as new); the export holds today's date, so one extra sync can happen after midnight.
  `GitHubSync.foreground(visible)` from `onStart/onStop` polls `syncIfDue` every 3 min (gap now 1 min),
  `AutoSync.leaving` sends what is still waiting. A poll that finds the locker byte-identical to our
  export doesn't PATCH it (no useless Gist revisions).
- 2.20.0, Shorts tab: `Route.Shorts` (second in the enum, so the slide direction follows the dock).
  `FloatingDock` builds its tab list from `AppSettings.hideShorts` (rail height = 73 dp per tab).
  `ShortsTab` (in `ShortsPlayer.kt`) loads `data/ShortsFeed` (RSS shorts of the subscriptions + searches
  "<top topic> shorts" and "#shorts" kept when `looksShort`, interleaved, watched ones last) and starts a
  `Shorts.Session(tab = true)`: no close button, no BackHandler, texts 92 dp higher in portrait (above
  the dock), nothing is playing yet so the first page starts playback itself. In `MikenekoRoot`, one
  `LaunchedEffect(route, hideShorts)` ends the session and stops playback when the tab is left; the mini
  player and the parked-video restore skip `Route.Shorts`; the dock hides under the comments panel.
- 2.20.0, shorts preloading: `player/ShortsPreload`. `window(items, index)` on every settled page keeps
  the StreamInfo of `index-2..index+3` (map id → Deferred, loads are NOT cancelled by a swipe: the one
  being fetched is often the short just reached) and a worker writes the first 2 MB of video + 384 KB
  of audio of the next 3 into the Videos cache with `CacheWriter`, using `MediaSources.downloadPlan`
  (same stream choice and same cache keys as `build`, so playback reads them back). `PlayerHolder.play`
  asks `ShortsPreload.info(url)` first when `short`, and `remember(info)` keeps the current one for
  going back (its media is already in the cache since it just played). Cleared by `Shorts.end()`.
  Related shorts are appended when fewer than 3 remain ahead.
- 2.20.0, settings tabs: fixed header (title + chip row) above the `LazyColumn`, `SettingsTab` enum
  picks the sections; a sticky header inside the list would have slid under the status bar.
- 2.21.0: the Shorts tab lost the dock (`showDock` / `railShown` skip `Route.Shorts`); `beforeShorts`
  (set in `selectTab`) is where the back button and system back return. `PlayerHolder.holdSpeed(on)` +
  `boosted` flow: 2× while a finger stays down, the chosen speed comes back on release (never on live
  or music). Videos: `TapToSeekLayer` wraps the first `waitForUpOrCancellation` in
  `withTimeout(longPressTimeoutMillis)`; a timeout = hold, and that gesture is not a tap. Shorts:
  `detectTapGestures(onLongPress = on, onPress = { tryAwaitRelease(); off })`. `HoldSpeedBadge` shows
  "2×". Quality: `qualityLabel` shows `playingQuality` when a fixed quality is asked, and the quality
  page ticks the row that plays when the asked one isn't offered. A short whose page throws
  `ContentNotAvailableException` is removed from the session list (the play effect is also keyed on
  the URL of the settled page, so the next one starts on the same page).
- 2.21.1: the lyrics morph (2.15.2/2.15.3) moved to `ui/components/MorphSheet` (anchor rect in window
  coordinates → open panel, veil, pull-down to close with the nested-scroll connection, content kept at
  its open size and clipped). `heightFraction = null` wraps the content (its height is measured with
  `onSizeChanged`), `maxWidth` centres a narrower panel, the IME counts in the bottom inset, `canPull`
  blocks the pull while a queue row is being moved (the auto-scroll of a reorder would drag the panel).
  Users: `LyricsSheet`, `QueueSheet` (same anchor: the player's button capsule), `MusicSheetHost`
  (anchor = that capsule when the music window is open, else a capsule at the bottom of the screen) and
  `CommentsPanel` (anchor = the bubble button of the short, published through `ShortComments.anchor`).
- 2.22.0, press feedback: `PressIndication` (`ui/theme/Clay.kt`), an `IndicationNodeFactory` provided as
  `LocalIndication` inside `MikenekoTheme`, so every plain `clickable` gets it (those with
  `indication = null` or `jellyClickable` keep theirs; Material buttons and switches keep their ripple).
  It scales the content in the draw phase (at most 5 dp per side) and adds a 10 % white veil.
- 2.22.0, top-bar capsule of music pages: `PageBar.progress` = max(header passed, travel of the play
  button). Before, the capsule waited for the bottom of the header while the button followed its own
  position, so with rows under the button (Shuffle, Keep, Add | Edit…) the button reached the bar
  while the capsule was still transparent. Positions (`PlayAnchor.left/listTop`, `MusicState.barPill`)
  are now taken in the space of the overlay layer (`MusicState.overlayRoot`, `localPositionOf`) instead
  of the root: a root position captured during the tab's enter animation (translated and scaled layer)
  stayed wrong afterwards.
- 2.22.0, music dock: a third layer in the glass draws the cover between the pill (48 dp) and the
  window's cover (`MusicPlayerState.coverInWindow`, measured in the window content's space); both real
  covers are hidden while `coverFlying`. It is laid out once at the big size and scaled down (sharp
  image, no remeasure per frame) and moves linearly with the glass (an eased flight left the glass
  through the top and got clipped). `stretchGesture` settles the glass in a `finally`: a gesture cut
  by a restarted `pointerInput` used to leave it half-open, pill faded and window not shown yet.
  3.11.0: the flying cover was removed at the user's request (and the pill's cover became a round
  vinyl, which a square flight no longer matched); `coverInWindow` / `coverFlying` are gone, each
  cover simply fades with its layer.
- 2.23.0, removals in sync: `data/Deletions` keeps marks `key → (time, gone | back)` in prefs
  `suppressions` (kept one year, 5000 at most), initialised first in `MikenekoApp`. Stores mark what
  the user removes (`gone`) and what comes back after having been removed (`back`); nothing is marked
  otherwise, so a new device still receives everything. Keys: `s:` channel id, `p:<m|v>:<name>`
  playlist, `i:<m|v>:<name>\u0001<video id>` playlist track, `al:` album url, `ar:` artist, `f:` `l:`
  `k:` `h:` favorite / later / liked / saved short, `t:` topic, `H*` / `P*` = history / resume points
  cleared at that time. `Playlists` diffs its key set in `update()` (not for `move`); a deleted or
  renamed playlist leaves one mark, not one per track. The backup XML carries `<removed><gone k at
  back/>` (key in URL-safe base64; older versions ignore the tag). `MikenekoBackup.import(sync = true)`
  (LocalSync and GitHubSync): merge the marks (newest wins), drop locally what is marked gone inside
  `Deletions.applying { }` (no new marks), then import the peer's content filtered by the marks. A file
  imported by hand uses `sync = false`: everything is added and marks turn to `back`. Limits: device
  clocks are compared; something removed on A and added independently on B after that (never removed
  on B) is still removed on B; a peer older than 2.23 keeps sending removed items, which are filtered
  here as long as the mark lives.
- 2.23.0, play button of music pages: `PlayAnchor.spot` no longer lerps diagonally over the last 56 dp.
  The button follows the list all the way (`y = max(free.y, slot.y)`); between 150 and 66 dp under its
  slot it slides sideways to the slot's x and shrinks (smoothstep), then rises straight into the
  capsule. The diagonal path crossed the search button at the right of the capsule.
- 2.23.1: `PlayingBars` no longer uses an infinite transition. Its own frame loop advances a time
  value only while the track plays and `PlayingBarsClock.scrolling` is false; `PageBarEffect` sets that
  flag from `list.isScrollInProgress`. Reason: any animated draw inside a page re-records the backdrop
  layer and redraws every glass on each frame; on the playing playlist this ran during the play
  button's trip to the top bar (reported on the phone as a short stutter, not measurable on the
  emulator). If it persists, look at the header item re-entering the list (220 dp cover, cover color).
- 3.0.2: `ui/BootScreen.kt`, an overlay above `MikenekoRoot` (set in `MainActivity.setContent`, hidden in
  PiP). `BootScreen.ready()` is called by `HomeContent` once `shownVideos != null || needsTastes`, and by
  `MainActivity` when started from a link; the overlay waits for it (4 s max), lets thumbnails arrive
  250 ms, fills its ring, then fades and scales up. `gone` is process-wide, so a rotation or coming back
  doesn't show it again. To hide the jump from Android 12+'s splash, `values-v31/themes.xml` sets
  `windowSplashScreenAnimatedIcon` to `drawable/splash_icon.xml` (the mascot inset 30.9 %, i.e. 110 of
  the 288 dp icon area, centred) and the overlay draws the same 110 dp cat at the window centre on the
  same `#141210` (even with pure black on). The ring follows real time (`SystemClock`, not the
  animation clock): `0.9 × (1 − e^(−t/1.4 s))`, then 400 ms (Compose time) to full.
  4.2.2: the logo comes from `Flavor.BootLogo` / `Flavor.BOOT_LOGO_SIZE` (ring = logo + 40 dp). MikeTube: the
  110 dp cat as above. MikeTune: `ui/BootVinyl.kt`, 160 dp — `boot_vinyl_disc` (the record of
  `docs/miketune-logo.svg` without its sheen, cropped to the disc) turned by `rotationZ` from frame time,
  smoothstep spin-up to 200°/s (33⅓ rpm) in 0.8 s, under a still `boot_vinyl_sheen`; its
  `drawable/splash_icon.xml` insets `splash_vinyl` (record + sheen) by 22.22 % (160 of 288 dp), so Android's
  splash and the overlay match at angle 0. WebP, xxhdpi + xxxhdpi. `MusicHome` calls `BootScreen.ready()` on
  first composition (MikeTune never called it before, so it always waited the 4 s maximum).
  4.8.0 / 4.5.0, new icons: sources `docs/miketune-logo.svg` and `docs/miketube-logo.svg` (their 512 square = the 72 dp visible of
  108). Rendered to 3456 px, then reduced (bitmaps rather than vectors: the edges of `clip-path` aren't smoothed on Android).
  Boot logo: 192 dp (Android's splash circle), the 496 units at the middle of the icon; the record turns behind
  `boot_vinyl_cat`, which replaces the sheen; the cat's outline is the splash background, `#141210`; inset 16.67 %.
  4.9.0: the record is `boot_vinyl_spin.xml`, an `AnimatedVectorDrawable` in an `ImageView`: it runs on the render thread, so
  the main thread composing the home page can't stall it (the Compose `rotationZ` did). Its patches are cut at the rim in the
  path data, not with `clip-path`. The ring is still Compose.
  MikeTube 4.8.0: `ui/BootPlay.kt`, same frame and size (192 dp). `boot_play_morph.xml` morphs a path of 4 rounded corners (triangle:
  the tip counts as two); the coat is still, covered by the background color pierced with that path (`evenOdd`), so its edge is
  smooth. The two bars are a second path that opens in the middle. The render thread doesn't loop a sequence: restarted by a callback.
  4.12.2 / 4.8.0: more patches (orange, black, brown `#8F4E2B`), drawn in the two `docs/*-logo.svg`, from which everything is rendered.
  `boot_vinyl_spin.xml` has two more, under the cat at angle 0: they must stay inside its outline, or the splash and the record differ.
  MikeTube 4.9.0: the group turns by 90° per morph (`anim/boot_turn.xml`, an overshoot) while it hops (`translateY`). Three morphs make 270°, so the file holds 4
  cycles (3 whole turns, 10.1 s) to start again without a jump. The shapes are written in the turning frame, counter-rotated, with their
  corners shifted by one per step: each one lands upright. The slit between the pause bars is transparent while closed (a hairline showed).
- 3.0.2: `BarsGlow` (FullscreenPlayer.kt): `PlayerHolder.videoAspect` (from `onVideoSizeChanged`) gives
  the Fit rect of the picture; the backdrop layer (whole screen, bars included) is scaled around the
  centre so the picture covers the screen ×1.1, recorded into a 1/8 layer with a 36 dp / 8 blur
  (`TileMode.Clamp`), faded toward the screen edges on a second small offscreen layer (alpha 0.8), then
  drawn back up under `clipRect(picture, ClipOp.Difference)`. Skipped when the bars are under 4 dp.
- 3.0.1: `ui/components/ImageCropper.kt`: full-screen `AnimatedDialog`, decodes ≤ 2048 px upright
  (`android.media.ExifInterface` on the stream), window = largest rect of the aspect with 20 dp
  margins; scale ≥ cover scale (≤ ×8), zoom around the centroid, offsets clamped so the image covers
  the window; even-odd veil path + white outline (oval or 18 dp round rect); crop = window mapped back
  through scale/offset, then shrunk to maxSide (512 photo, 1600 banner). `ui/components/ImageViewer.kt`
  + `largeImage(url)` (`=sNN` → `=s1024` on YouTube image URLs).
- 3.0.0 (the user's call: a major change of audio format): `MediaSources.bestAudio` takes the
  highest-bitrate Opus stream (`MediaFormat.WEBMA_OPUS` / `OPUS` / codec "opus", itag 251 ~160 kb/s
  48 kHz) before M4A (itag 140, AAC ~128 kb/s 44.1 kHz), for music and for the sound of videos. The
  offline cache key holds the itag and the file size, and offline playback rebuilds from each saved
  entry's own keys, so AAC files downloaded before stay playable. `TrackAnalysis` decodes through
  MediaExtractor / MediaCodec: format-agnostic, Opus included. Premium 256 kb/s AAC needs a signed-in
  Premium account: out of reach.
- 3.0.0: import matching (`PlaylistImport.matchScore`, tested by `ImportMatchTest`). Before: score =
  share of the wanted title words found + 0.35 if ANY artist word appeared, threshold 0.6, so a
  same-title song by anyone passed, and « Title (Remix) » scored 1. Now: 0 unless one credited artist
  (split on , & / ; + x and et feat ft with) is in the channel (minus « - Topic ») or the title as
  whole words (or the channel, ≥ 4 chars, inside the artist name); 0 if the result has a DERIVED word
  the wanted title lacks; else min(common / wanted, common / got) on cleaned titles minus video
  « dressing » words and the artist's own words. Ties keep YouTube's order.
- 2.26.1: custom colors. `Appearance.customs` (all of them, prefs `accents_perso` = comma-separated
  ARGB ints; migrated from the single `accent_perso`) and `Appearance.custom` (the one used by the
  accent when its id is `Accent.CUSTOM`). `AppSettings.addCustomAccent` / `replaceCustomAccent` /
  `removeCustomAccent(color)`; the settings keep `editing: Color?` (null = the « + »).
- 4.3.1: `DisplayRate` on a TV (`applyOnTv`): asks for nothing (mode id 0 = the mode set in the TV's settings), except
  during a video when the system's « match content frame rate » setting is « always ». `matching` never returns less
  than 50 Hz (25 fps → 50 Hz): the interface is drawn at the same rate as the video.
- 2.26.1: `ui/DisplayRate.kt` (attached in `MainActivity.onCreate`). The video goes through a
  `TextureView`, so ExoPlayer's own `Surface.setFrameRate` has no effect on the display: the window's
  `preferredDisplayModeId` is set instead (same resolution modes only). Rule: no video → 90 Hz (or the
  fastest mode ≤ 90); video → lowest mode that shows each frame a whole number of times (within
  0.5 Hz), else 60 Hz; unknown fps → 60 Hz. fps = `VideoStream.fps` of the stream `MediaSources.build`
  picked (`Built.fps`, 0 for audio / HLS), stored in `PlayerHolder.videoFps` on play and on quality
  change. The user's phone (Honor) reported `peak-refresh-rate: 60 Hz` for Mikeneko before this:
  the maker's per-app policy may still win.
  Seen on the phone with 2.26.1: the window asked for mode 2 (90 Hz) but the display stayed at 60:
  `dumpsys display` › DisplayModeDirector votes showed `PRIORITY_DEFAULT_REFRESH_RATE` max 60 (the
  maker's default for unknown apps) + `PRIORITY_APP_REQUEST_BASE_MODE_REFRESH_RATE` 90: the mode
  request doesn't lift the render cap. 2.26.2 adds `View.requestedFrameRate` (Android 15+) on the decor
  view, `android.R.id.content` and the Compose view: a layer vote SurfaceFlinger may honor within the
  app-request range, which ignores the low-priority default vote. (`preferredMin/MaxDisplayRefreshRate`
  would be the direct way but they are hidden API.)
- 2.26.0: `update/Tutorial.kt`. `Tutorial.check` runs once, before « What's new » (called from
  `WhatsNew.pending` and `TutorialSheet`): shown if prefs `tutoriel/vu` is unset AND (fresh install,
  or `WhatsNew.everSeen` false = data cleared); otherwise marked seen (existing users get « What's
  new »). When shown it marks « What's new » seen. Full-screen overlay in `MikenekoRoot` above
  everything: `HorizontalPager` of 6 pages, dots, *Skip* (hidden on the last page), back = skip.
  *Import now* sets `SettingsStart.tab` (a StateFlow the open settings also follow) to Sync. The
  startup `POST_NOTIFICATIONS` request waits for `Tutorial.open` to be false. Replay: About.
  Gestures described were checked in code: `TapToSeek` (±10 s, more taps add 10 s, hold = 2×),
  `pullToMinimize` (swipe down → mini player).
  4.2.4: the pages come from `Flavor.TUTORIAL_PAGES` (each app its own; `TutorialPage.import` = the page with
  *Import now*), the welcome page shows `Flavor.BootLogo`. MikeTune strings: `src/tune/res/values*/strings_tuto.xml`.
- 2.26.0: video page action row: `FilledTonalButton` measures 48 dp (minimum touch target) for a 40 dp
  shape; the custom like capsule is 40 dp, so a top-aligned Row put it 4 dp higher. Center the row.
- 2.25.0: playback hiccup suspects. `PlayerHolder` saves the video position every 10 s
  (`WatchPositions.save` → new `_progress` map, `WatchHistory.recordProgress` → new `_entries` list
  when +2 %). Readers of the whole value recomposed each time: every `WatchProgressBar` (now a
  per-card `derivedStateOf`) and `HomeFeed`'s `historyEmpty` (now `derivedStateOf { isEmpty() }`).
  Rule: a StateFlow that changes during playback must not be read whole by a big composable.
- 2.25.0 → 3.1.0 (diagnostic, removed in 3.1.1 once the freezes were gone): `player/PlaybackLog.kt` was an `AnalyticsListener` writing to
  `getExternalFilesDir/lecture.log` (256 KB, keeps the newer half) on a single-thread executor:
  BUFFERING/READY with `totalBufferedDuration`, `onAudioUnderrun`, dropped frames (≥ 5), load errors,
  loads slower than 2 s, discontinuities, format changes, player / audio sink errors, plus PLAY and
  SPONSORBLOCK_SKIP lines from `PlayerHolder`. Read with
  `adb shell cat /sdcard/Android/data/app.mikeneko/files/lecture.log` (3.1.1 deletes the file at launch).
  `PlaybackLog.checkStall` (called by the 400 ms SponsorBlock watcher) logs `STALL <ms>` when the
  position advances less than a third of wall time while READY and playing, with the audio output
  (bluetooth / wired / speaker). A Bluetooth A2DP hiccup stalls the AudioTrack clock, and the video
  (synced to it) freezes with it: ExoPlayer sees no underrun and no buffering. Useful checks:
  `dumpsys audio` (focus history, output device) and `dumpsys media.audio_flinger` (output thread
  underruns).
  2.26.1: picture-only freezes (sound goes on) are on the display side: the video goes through a
  `TextureView` composed by the app's RenderThread, so a slow UI or RenderThread frame freezes the
  picture while ExoPlayer and the audio carry on. `PlaybackLog.watchFrames` (FrameMetrics listener on
  the activity window, own HandlerThread) logs `SLOW_FRAME` ≥ 100 ms with delay / input / anim
  (Compose recomposition) / layout / draw / sync / issue / swap / gpu. `dumpsys gfxinfo app.mikeneko`
  gives the global histogram.
  3.0.2: an emulator Perfetto trace during a video showed the UI thread nearly idle and the RenderThread
  redrawing the whole window for each video frame. `AmbientGlow` was the biggest part: a 70 dp blur on a
  full-size offscreen layer, redone every video frame. It now records the video into a `GraphicsLayer`
  `GLOW_SCALE` (8) times smaller each way, blurs it there (radius / 8), applies the fade and the alpha on a
  second small offscreen layer, and draws that scaled back up (bilinear: invisible on a blur). Emulator:
  44 → 27 ms per frame (16 ms without the glow). Measure with `dumpsys gfxinfo app.mikeneko reset`, 20 s
  on the video page, then `dumpsys gfxinfo app.mikeneko`.
  3.1.0, the actual cause: the whole window froze (comments too), `SLOW_FRAME 641ms delay=633` with every
  other phase small. FrameMetrics' UNKNOWN_DELAY is the time before the UI thread even starts the frame,
  so the UI thread was busy with non-frame work. It hit 60 s after the video started (`AutoSync`'s GitHub
  delay, armed by the new history entry) and ~1.5 s after launch (the foreground sync): `GitHubSync` and
  `LocalSync` ran `MikenekoBackup.import` on `Dispatchers.Main` at every sync, merging the whole backup
  even when the other side had not changed. Now each keeps the SHA-256 of the content last seen (`vu` in
  the `github` prefs, `vu_<device id>` in `synchro`) and skips the merge when it is the same. A real
  change still merges on the main thread (the stores are single-threaded). The 3.1.0 log also had a
  main-thread watchdog (ping every 100 ms, stack after 300 ms): a quick way to name such a culprit.
- 2.25.0: `ui/components/SearchMorph.kt`. One `LiquidGlass` whose bounds are lerped in a `layout {}`
  modifier (read at layout time, no recomposition per frame) between the 50 dp circle (right edge,
  `closedEnd` from the right) and the open capsule (left edge to `openEnd`, default 60 dp = the ✕).
  Progress = a spring shared through `rememberSearchMorph`; `FadeUnderSearch` fades what the capsule
  covers (logo, title, mic, settings) and stops composing it when open; `AppearWithSearch` brings the
  ✕. The search fields became `BoxScope` content (`MusicSearchField`, `PlaylistFilterField`,
  `ChannelSearchField`, Home's inline field); their touch handler moved to `glassModifier`. Home: the
  ✕ takes the settings slot (`closedEnd = 60 dp`). Music playlist page: the pill keeps its exact bounds
  (end padding 10 + 50 dp) so the travelling play button still lands right.
- 2.25.0: song recognition. `data/SongRecognizer.kt`: `SongSignature` = Kotlin port of ShazamIO 0.4's
  pure-Python generator (itself from SongRec): 16 kHz mono s16, Hann(2050)[1:-1] window, 2048-point
  FFT every 128 samples (own radix-2), peak spreading over 256-frame ring buffers, peaks in 4 bands,
  binary format (48-byte header, magic 0xCAFE2580, CRC-32 from byte 8, TLV per band) as a data URI.
  ShazamIO 0.4 has a typo that never fills the 3.5-5.5 kHz band (`5500 < f <= 5500`); SongRec fills it,
  so the port does (`3500 < f <= 5500`). `SongSignatureTest` checks the bytes against the Python
  reference on a synthetic signal (md5) and can dump the URI of a raw PCM file (env vars) for a manual
  check against the service. `SongRecognizer.recognize(uri, ms)` = ShazamIO's POST (same URL, headers,
  JSON); `track.title` / `subtitle` / `images.coverarthq`. Unofficial: it can break or be blocked.
  `data/FoundSongs.kt`: `SongListener.listen` records with `AudioRecord` (MIC, 16 kHz) and asks the
  service at 4, 7, 10 and 13 s (the fingerprint is read on the recording thread, only the request runs
  aside, each wrapped in `runCatching` so a failure doesn't cancel the scope); stops at the first match;
  `Failed` only if no request ever succeeded. `FoundSongs.add` keeps the playlist id in prefs
  (`morceaux_trouves`), falls back to the name, recreates it if deleted; the YouTube Music track comes
  from `PlaylistImport.findSong(title, artist)`. `ui/screens/SongFinder.kt`: `AnimatedDialog`, pauses
  our playback while listening and resumes it on close unless *Play* started the found song.
  New permission: `RECORD_AUDIO` (asked on first use). Icon `MkIcons.Listen`.
- 2.25.0: `AppSettings.removeCustomAccent()` (drops `accent_perso`, `Appearance.custom = null`, back to
  Calico if the accent was the custom one). `ColorWheelDialog(onRemove)` shows *Delete* only when opened
  from the custom bubble (`editingCustom`), not from the « + ». The bubble uses `combinedClickable`
  (long-press = edit).
- 2.24.0: lyrics offset. `LyricsOffsets` (prefs `paroles_decalage`, key = track url, ms added to each
  line time, ±120 s, local only). `LyricsSheet` holds `offset` / `adjusting` per track; `SyncedLyrics`
  uses `timeMs + offset` for the current line and the seek; in adjust mode a line tap sets
  `offset = position - 300 ms (reaction) - line.timeMs`. `SyncBar` = Earlier / value / Later (±500 ms),
  Reset. `LyricsRepository.best()` sorts the candidates within 8 s by |duration gap| (it said "closest"
  but took the first synced one in LRCLIB's order). LRCLIB copies one LRC onto every version of a song
  (Let's Go – Jaden Bojsen: 8 identical LRCs from 148 s to 193 s), so even the right duration can be
  mistimed. Automatic alignment by listening was considered: needs an on-device speech / vocal model,
  heavy and unreliable on loud electronic tracks; not done.
- 2.23.4: `ui/components/AnimatedDialog.kt`. A Compose `Dialog` vanishes the moment it leaves the
  composition, and the platform dim goes with it. `AnimatedDialog` keeps the window during the exit:
  a `MutableTransitionState` drives the card (fade + scale) and its own scrim (window dim set to 0 and
  window animations off in a `SideEffect`, `decorFitsSystemWindows = false`, `safeDrawingPadding` so the
  keyboard still pushes the card). Closing always goes through the `DialogClose` handed to the content
  (back, tap outside, buttons); `onDismissRequest` (or the lambda passed to `close { }`) runs only once
  the exit is idle, and the window is then dropped (`gone`) even if the caller keeps it composed.
  `AnimatedAlertDialog` rebuilds Material 3's `AlertDialog` layout (24 dp padding, 28 dp corners,
  headlineSmall / bodyMedium, buttons right-aligned). New dialogs: use these, not `Dialog`/`AlertDialog`.
- 2.23.3: `PageHeader` puts the title column (weight 1f) and the play button in one Row, then the
  `actions()` FlowRow full width under it. The play button's `onGloballyPositioned` (PlayAnchor
  inHeader / left / listTop) is unchanged: it measures wherever the button lands, so the travelling
  button follows the new place. `TrackTagChips(compact = true)` only uses its Row when
  `screenWidthDp / fontScale >= 380`, otherwise the Column (fits in the cover's height).
- 2.23.2: `ShuffleButton.playingThis` was `tracks.all { t -> queue.any { sameTrack(...) } }` inside
  `remember(queue, tracks)`: recomputed each time the header item re-enters the LazyColumn, O(n²) with
  two regex per `sameTrack`. Only slow when the list IS the queue (otherwise `all` stops at the first
  missing track) and big, hence "only on the playlist that plays, only when large". Now a HashSet of
  `trackKey`. Lesson: a per-frame suspect (the bars, 2.23.1) was not the cause; ask for the size.
- Emulator tip (2026-11-10): with `-gpu swiftshader_indirect` the emulator itself crashes when the
  music window opens; `-gpu host` works again.
- Emulator tip: if screenshots turn black and the app "isn't responding" while its main thread just
  waits for vsync, the emulator's GPU is stuck: restart it with `-gpu swiftshader_indirect`.

---

## 8 octodecies. Music metadata from YouTube Music (4.0.0)

Before, music search went through NewPipeExtractor's YouTube Music filters, which return plain YouTube
items: the "artist" was the uploading channel ("Artist - Topic", "ArtistVEVO", a label), there was no
album, and the album was guessed from the description and then searched by name (same-title albums got
mixed up). Playing a song then replaced its title, artist and cover with the video's.

- `data/YTMusic.kt`: a small InnerTube client, `WEB_REMIX` (`music.youtube.com/youtubei/v1/search` and
  `/browse`, POST JSON, `hl`/`gl` from `AppLocale`, OkHttp client of `NewPipeDownloader`). Search filters
  are the YouTube Music `params` strings (songs, videos, albums, artists, playlists). `YTMusicParser`
  reads `musicResponsiveListItemRenderer` rows: title run (`watchEndpoint.videoId`, `musicVideoType`),
  artist runs (`browseId` `UC…`), album run (`MPREb_…`), duration; album pages
  (`musicResponsiveHeaderRenderer` + `secondaryContents` shelf, `microformat` for the `OLAK5uy_` playlist),
  artist pages (`musicImmersiveHeaderRenderer`, first shelf = top songs, carousels with `MPREb_` cards =
  albums and singles). Thumbnails are rewritten from 60 px to 544 px. Tested in `YTMusicParserTest`.
- `Music.songs/collections/artists/album` try YouTube Music first and fall back to NewPipe (mix and lives
  stay on NewPipe). A saved album with only its `OLAK5uy_` URL gets its `MPREb_` id from `/browse
  VL<playlist>` (`YTMusic.albumIdOf`, most common album id of its tracks).
- `cleanArtist` strips " - Topic" (and its translations) and a trailing "VEVO" (a glued name is split on
  case: "TaylorSwiftVEVO" → "Taylor Swift"). Applied at parse time.
- Model: `VideoItem.album / artistId / albumId / musicType`, `MusicCollection.albumId / artistId`,
  `NowPlaying.album / albumId / artistId`. Persisted in `toTrackJson`/`trackFromJson` (playlists, history,
  favorites, video library), `MusicLibrary`, the XML backup/sync (`Backup.kt`) and `.mikeneko` files
  (`BackupFile.kt`). All optional: old data reads fine.
- **Canonical metadata** (`PlayerHolder.canonicalTrack` / `NowPlaying.canonical()`): for audio (not
  lives), the queue item whose URL matches is the truth. `StreamInfo` only gives the streams and the
  extras (related, chapters, description); it never overwrites title, artist, album or cover. Same in the
  media session (`MediaSources.build(track = …)`), the playback cache entry (`rememberOffline`) and
  downloads (`PlaylistDownloads.download`). With an `artistId`, the player's artist card opens
  `/browse UC…` and its photo comes from there.
- Album sort uses `VideoItem.album` first (then the `TrackTags` album from the description), and keeps
  same-name albums apart by `albumId`.
- **Import** (`PlaylistImport.findSong`): the CSV's `ISRC` column (also `Album`, a duration column if any)
  is read. ISRC search first (title score ≥ 0.5), then `"$artist - $title"`, then YouTube Music videos.
  Every result must pass `accepts`: artist similarity ≥ 0.8 (best pair of credited artists, Levenshtein
  on folded names without "the", "topic", "vevo", "official") and duration within 4 s when both are known.
  Ranking: ATV (official album track) first, then title score, then same album, then YouTube Music's order.

### One cover per song (4.0.0)

- `data/AlbumArt.kt`: the album (`MPREb_…`) is the source of truth for a song's artwork. Covers are
  learned from album search results and album pages (`sure`), artist page album cards, and ATV song rows
  (their image is the album cover; only kept while nothing better is known). Persisted in the
  `pochettes_albums` prefs (≤ 4000). `want(albumId)` fetches an unknown album page, one at a time with a
  250 ms pause, once per album and session (triggered by a row, the pill or the player showing a song
  whose album is known but not its cover).
- `AlbumArt.of(url, albumId, videoId)` → `Artwork(url, key)`: known album cover → key `album:<id>`;
  a googleusercontent/ggpht image with an album id → same key; otherwise the song's image with key
  `video:<id>`. Google images are rewritten to `=w544-h544-l90-rj` (square 544 px).
- `ui/components/ArtworkFetcher.kt`: Coil `Fetcher.Factory<Artwork>` delegates to the network fetcher of
  the URL with `options.copy(diskCacheKey = "pochette:" + key)`, and a `Keyer<Artwork>` gives the same
  memory key (Coil still adds the size extras, so a small list bitmap is not reused for the big player).
  `rememberArtwork(track | album | nowPlaying)` follows `AlbumArt.covers`. Used by track rows, album rows
  and headers, home cards, playlist mosaics, the pill vinyl and color, the player cover, halo and
  background color: all the same image under the same key.
- Player: `NowPlaying.canonical()` takes `AlbumArt.urlOf(track)` as thumbnail; a cover learned later
  updates the current `NowPlaying` (`AlbumArt.covers` collector in `PlayerHolder.init`). The media session
  artwork, the playback cache entry and downloads use the same URL. The video thumbnail is only a
  fallback when the song has no known artwork.

### Artist pages (4.0.0)

`YTMusic.artist` reads the artist page, then the full song list behind the "Top songs" title
(`VLOLAK5uy_…` playlist, ~100 ATV tracks with album runs). `YTMusicParser.bestSongs` dedupes by
`titleKey` (folded title without feat., edit, remaster, version, official video/audio/lyric brackets)
and keeps the best version: ATV (+8), album in the first album carousel = main albums (+4) or elsewhere
in the discography (+2), credited to the artist (+1). Order stays YouTube Music's. The name-search
fallback goes through the same dedupe. The main albums' pages (first carousel, up to 12, fetched in parallel and cached) are added
to the candidates: YouTube Music's song list often gives a song only in a compilation or a later single,
not in the album it came out on. Album-page tracks used to be labelled ATV,
but an album page gives the OMV id (the video) wherever one exists: since 4.6.1 `YTMusic.album` reads the album's
`VLOLAK5uy_…` playlist too and `YTMusicParser.withOfficial` swaps each video for the song at the same place. On equal priority, the row with a
duration wins (top-song rows have none).

### Downloaded albums (4.0.0)

`PlaylistDownloads.music` also downloads saved albums: id `album:<album URL>`
(`PlaylistDownloads.albumId`). Turning it on (`AlbumDownloadCircle` on the album page, which also saves
the album) stores the album's track list in the downloads prefs (`albums`, track JSON), so the album page
opens offline and the download does not depend on YouTube Music. A reloaded album page refreshes the list
(`refreshAlbum`). Removing the album from the library drops its download, like a deleted playlist.

## 8 novodecies. Listen together (MikeTune 4.18.0)

Idea and several mechanisms from InterTune (GPL-3.0), rewritten. `data/room/` is pure Kotlin (no Android), `data/Together.kt` puts it on
`PlayerHolder`, `ui/components/TogetherUi.kt` is the window. MikeTune for Linux doesn't have it (empty twins in `desktop/`).

- **Transport** (`RoomRelays`): five public Nostr relays at once over WebSocket, ephemeral kind 21873 (relays pass it on, they don't keep it), each
  event taken once. Measured in January 2027: 50 to 200 ms one way. Relays demand a BIP-340 signature (`Schnorr`, tested with the official vectors); the key
  is random and lasts as long as the room. What a relay sends before its `EOSE` is from the past and ignored.
- **Secrecy** (`RoomSeal`): the code (12 signs, about 59 bits) goes through PBKDF2 (100 000 rounds) and gives both the AES-256-GCM key and the
  room's tag, so the tag doesn't help guessing the code. The sender's public key is authenticated with the text. Everything read from others is checked
  (`RoomState.read`, `RoomSongs.read`): ids, lengths, covers from YouTube's hosts only.
- **Who decides**: one person leads, their player is the truth and is described in `RoomState` (at each change, then every 5 s). Guests' actions go
  to the leader (`tell`) with a number; the state says the last number obeyed, and older states don't undo what was just done (`waiting`, 4 s at
  most). A song picked by a guest loads on their phone but waits for the leader, so that everyone starts together.
- **Staying in step**: `ClockGap` (echoes, median of the 5 fastest), then `PositionLock` every 250 ms: nothing under 60 ms, one 2–4 % change of speed (pitch kept)
  for exactly the time needed up to 450 ms, a jump beyond, never two within 6 s.
- **Silent guest** (4.18.1): a song shown isn't always a song loaded (`RoomPlayer.ready`: copied from a device that left, or a player in error). `tick` loads it
  again instead of asking for play, and never reads that state as someone's pause. `mayTry` spaces the attempts (3, 6, 12, 24 s; 5 at most per song).
- **Leaving**: the leader names the next one; if they go silent for 20 s, the oldest member still heard takes over. `turn` grows each time: if two people think they
  lead, the highest wins.
- `PlayerHolder`: what the room makes the player do runs with the `FromRoom` coroutine element (or inside `Together.quietly`), so it isn't sent back
  to the leader. A pause that didn't come from the app's buttons only concerns this phone (`RoomPhase.Apart`). No crossfade in a room. The room sits above `NearbyPlay`: with
  the sound on your TV, the TV follows too, to about 2 s.
- `RoomSessionTest` runs three fake phones (different clocks, load times and network delays) in virtual time.

**The wave during a cast** (4.18.0). `hearCast` runs while `SpectrumWave` is active and the app visible (`repeatOnLifecycle`): a second
ExoPlayer at volume 0 (`CastWaveRenderersFactory`: no effects, the device doesn't play them) reads the paused player's current item from the
cache and feeds `AudioSpectrum` / `BeatDetector`. It follows `Cast.progress()`: a seek beyond 200 ms, at most one every 2 s, its lead learned
from the last one. It never asks YouTube for a song's page: one that is neither in the player nor in the cache has no wave (bytes still missing from the cache
are fetched from the stream already open). `WaveHead` moves at
`waveSpeed()` and says `dry` after 0.6 s without sound.

## 9. Compose and Android pitfalls to remember

- A **`derivedStateOf` read only in a `SideEffect`** doesn't trigger recomposition: read it during
  composition.
- For an animation following the scroll pixel by pixel, read the state in **`graphicsLayer { }`**:
  that avoids a recomposition per frame.
- `RowScope.AnimatedVisibility`: implicit receiver error in a nested `Row`. Replaced by
  `animateFloatAsState` + `graphicsLayer`.
- For a moving glass element, use `offset { }`, not `graphicsLayer`, otherwise the position seen by
  the glass doesn't follow.
- Kotlin delegation of a Java interface (`by`): `default` methods are **not** delegated; extend the
  concrete class.
- A duplicate string in `strings.xml` fails the build. Example: the old `music_library` ("Your music")
  was removed.
- `ANIMATION_SPEED = 2`: `tween(400)` really lasts 200 ms; `delay()` doesn't follow this scale.
- **Centring on the screen inside a block with `safeDrawing`** (1.17.2, full screen "Up next"): in
  landscape, the notch gives a bigger margin on one side, so the block's middle isn't the screen's.
  Shift by `(right − left) / 2` of the `safeDrawing` margins. And no `Spacer(weight)` on each side:
  that centres in the remaining space, not on the screen.
- **Centring the landscape dock rail** (2.6.2 → 2.6.5): with the status bar hidden, centre it on the
  whole screen (no top or bottom padding); with it shown, pad the top by the status bar height only,
  so it centres between the status bar and the bottom. A bottom padding for the navigation bar moved
  the centre up.
- **A node that is no longer placed (`place` skipped) no longer receives the pointer**, even
  mid-gesture, nor its release (`HitPathTracker` checks `isPlaced` on every event). 1.15.1 bug, fixed
  in 1.15.2: the music window (`MusicWindow.kt`) is only placed above 30 % open; when folding it
  through its scroll (`scrollConnection`), the finger went below 30 %, the scroll never received the
  release, `onPreFling` never came and the pane froze around 0.26–0.29. Now the window stays placed
  while `MusicPlayerState.pulling` is true (an observed state). On top of that, `endPull()` settles
  the pane when the finger lifts without a fling, because a cancelled gesture doesn't trigger
  `onPreFling` (`Draggable` → `processDragCancel`).

---

## 10. Open leads (details in FIXES.md)

- To check on a phone:
  - 1.10.3's Source error;
  - the visuals of 1.14.0, 1.14.1, 1.14.2 and 1.14.6, and dragging on the home capsules (1.15.1);
  - offline, only downloaded items play, even a removed playlist (1.15.5);
  - resuming the last 10 videos after closing (1.16.0);
  - the thumbnails' progress bar and the suggestions in the player page (1.17.0);
  - reimporting a real Takeout `abonnements.csv`.
- Suggested but not chosen yet:
  - importing the `youtube.com/feed/channels` page saved as .mhtml from Chrome (an idea taken from
    youtube-subscription-extractor).
- Go back to an official NewPipeExtractor release when it ships.
- 3.2.0: music settings. `AudioQuality` (High/Normal/Low) in `AppSettings`; `MediaSources.bestAudio` picks within
  the Opus family (else AAC, else all) the max bitrate, the max ≤ 100 kb/s, or the min; only for `audioOnly`
  builds and music `downloadPlan`s (a video's sound stays the best). Playback uses
  `AppSettings.musicQuality(context)` = mobile setting when `ConnectivityManager.isActiveNetworkMetered`, else the
  Wi-Fi one. Cache keys contain the itag, so another quality is another cache entry; downloaded/cached entries
  keep playing as they are. Crossfade (`PlayerHolder`, « Le fondu enchaîné », redone in 4.2.1): a 100 ms check
  while playing; at `fade + CROSSFADE_PREPARE_MS` (3 s) before the end, with a preloaded next item, `incoming` (a
  plain ExoPlayer, no audio focus, same effects and speed) prepares the NEXT item from its MediaItem
  (`customCacheKey` → `MediaSources.cachedAudio` on the music cache, `mikeneko-hors-ligne://` →
  `OfflineCache.sourceForKey`, local files → `DefaultMediaSourceFactory`) at 0, paused. At `fade` before the end it
  starts; the main player keeps playing the leaving song untouched to its natural end; equal-power ramps driven by
  the leaving song's position (so they follow speed and stalls). At the auto transition the main player is on the
  next item (the usual `adoptPreloaded` path) at volume 0: `handOver` seeks it to `incoming`'s position + the
  measured seek latency, checks the offset after 350 ms, retries with the corrected latency (4 tries), and once
  within 12 ms crosses the two copies of the same song over 120 ms; else a plain seek to `incoming`'s position.
  One try per track end (`crossfadeTried`). Until 4.2.1 the main player jumped to the next song at the start of the
  fade and the leaving song was restarted in the second player, an audible splice at full volume.
  `endCrossfade()` in `play()`, `stop()`, cast and the song-change fade; `player.volume` is otherwise always 1.

## 8 bis. One import button and the `.mikeneko` file (3.7.0)

- `data/BackupFile.kt`: ZIP with `manifest.json` (`format` = `mikeneko-backup`, `version` = 2, `app`,
  `date`, `counts` per `Part`) and `data.json` (org.json, same fields as `Content`; settings typed as
  `{"b"|"i"|"l"|"f"|"s"|"set": value}` per prefs file). `Part` = Subscriptions, MusicPlaylists,
  VideoPlaylists, Library, Saved, History (history + positions + tastes), Settings; `only(content, parts)`
  filters, `count(content, part)` counts (a playlist counts its tracks). Removals are not written (sync
  only). Tests: `BackupFileTest` (round trip, parts, detection) — needs `testImplementation
  org.json:json` because android.jar only has stubs.
- `data/Importer.kt`: `detect(bytes, name)` by content, in this order: `.mikeneko` zip → other zip =
  unknown → binary (NUL / U+FFFD in the first 4 KB) = unknown → old XML backup → `SubscriptionImport`
  (needs UC ids or a JSON `subscriptions` list) → `PlaylistImport.preview` last (a TXT « Artist - Title »
  looks like many things). Files over 64 MB are refused.
- `data/SettingsBackup.kt`: a fixed key list per prefs file (`reglages`, `lecteur`), never language,
  SponsorBlock user id, accounts or sync keys. `apply` writes them, then `AppSettings.init` and
  `PlayerHolder.readSettings` (split out of `PlayerHolder.init`, which also starts coroutines).
- `MikenekoBackup.collect` builds the `Content` from the stores (history without `related`);
  `newCounts` computes what is new here per part for the preview; `importAll` applies settings when
  present (only when ticked) and reports `Added.settings`.
- UI `ui/screens/ImportUi.kt`: `rememberImportFile()` (OpenDocument `*/*` → detect → `BackupPreview` with
  a checkbox per part showing « total · new », settings unticked by default / `SubscriptionsPreview` /
  the existing `PlaylistImportPicker`; unknown → toast) and `rememberExportBackup()` (CreateDocument
  `application/octet-stream`, `mikeneko-<date>.mikeneko`). Used by Settings › Sync › Backup (Import a
  file, Export) and Settings › Music (Import playlists, same detector).

## 8 ter. The media API (watches, companion apps) (3.10.0)

Mikeneko exposes what plays and its controls through the standard Android media session (Media3
`MediaSession` in `player/PlaybackService.kt`, exported). Anything that speaks to Android media sessions
can read and drive it: a smartwatch bridge (the watch maker's app, Gadgetbridge…), or your own companion app.

**Connect**
- Media3 (recommended): `MediaController.Builder(context, SessionToken(context, ComponentName("app.mikeneko",
  "app.mikeneko.player.PlaybackService"))).buildAsync()`; no permission needed, the service accepts every controller.
- Platform API: `MediaSessionManager.getActiveSessions(listener)` (needs a notification listener, as watch
  bridges already have), then the `MediaController` of package `app.mikeneko`.

**Read** (`MediaController.mediaMetadata` / platform `getMetadata()`)
- title, artist, artwork (`artworkUri`; the platform metadata carries the bitmap `METADATA_KEY_ALBUM_ART`
  / `ART`), duration; state, position and speed from the player / `PlaybackState`.
- The playlist of the current song: extras `app.mikeneko.PLAYLIST` (name) and `app.mikeneko.PLAYLIST_ID`
  (`favoris` for the Favorites playlist, the playlist id otherwise); also the album field when the song has
  none (what watches show under the title) and the queue title (`playlistMetadata.title` / `getQueueTitle()`).
  The playlist is the user playlist (or Favorites) that contains the song and overlaps the queue most
  (`PlayerHolder.currentPlaylist`, memoised); null for a song outside any playlist and for videos.

**Browse and pick** (the session is a `MediaLibraryService`; manifest actions
`androidx.media3.session.MediaLibraryService` and `android.media.browse.MediaBrowserService`): with a Media3
`MediaBrowser` (same `SessionToken`), `getLibraryRoot()` → `root`; `getChildren("root")` → the playlists
(Favorites first, then the user's; browsable and playable, title, track count, artwork of the first song),
media ids `pl:<id>` (`pl:favoris` for Favorites); `getChildren("pl:<id>")` → its songs in playlist order,
media ids `pl:<id>/<n>` (title, artist, album = playlist name, artwork, track number). Lives are left out.
To play: `browser.setMediaItem(item)` then `play()`: a song starts its playlist from it, a playlist from its
first song, played by Mikeneko itself (`SkipPlayer` intercepts `pl:` ids → `PlayerHolder.playFromLibrary`
→ `playQueue`). Code: `player/MediaLibraryTree.kt`, `LibraryCallback` in `PlaybackService.kt`.

**Drive**: play, pause, `seekTo(ms)`, next / previous (the queue's, or related videos for a video).
Changes are pushed to the controller (`Player.Listener.onMediaMetadataChanged`,
`onIsPlayingChanged`…): no polling needed.

## YouTube account and two-way sync (MikeTune 4.3.0, MikeTube 4.1.0)

**Sign-in** (`ui/screens/YouTubeAccountUi.kt`): a warning dialog first (YouTube may suspend the account),
then a full-screen WebView on `accounts.google.com/ServiceLogin?service=youtube&continue=…` (YouTube Music
for MikeTune, YouTube for MikeTube). The user agent loses its `; wv` and `Version/…` marks. When a page of
`youtube.com` finishes with a `SAPISID` cookie, the cookies of `https://www.youtube.com` go to
`YouTubeAccount.completeSignIn`, which checks them with `account/account_menu` (name, handle, avatar); the
WebView's cookies and storage are then wiped.

**Calls** (`data/YouTubeAccount.kt`): InnerTube `WEB` (www.youtube.com) or `WEB_REMIX` (music.youtube.com)
with `Cookie`, `Authorization: SAPISIDHASH <s>_<sha1("<s> <SAPISID> <origin>")>`, `X-Goog-AuthUser: 0`,
`X-Origin`/`Origin`. `Set-Cookie` in the answers replaces the account's cookies (only names already in the jar).
A 401 signs out. The cookies are sealed with AES-GCM by a key of the Android keystore (`Vault`), in the prefs
`compte_youtube`; a lost key (restored backup) means signed out. Playback never uses the account.

**Reading pages** (`AccountParser`): YouTube mixes old renderers (`playlistVideoRenderer`, `videoRenderer`,
`channelRenderer`) and, since late 2025, `lockupViewModel` (playlist pages, home) and
`continuationItemViewModel` (whose `continuationCommand` wraps another one). The parser walks the whole tree for
both. The next page is the **first** continuation token in page order (a second one lower down leads to other
shelves). The account's own playlists come from `playlist/get_add_to_playlist` (the "Save to…" list), minus
WL and LL.

**Sync** (`data/AccountSync.kt`): a three-way comparison per list (`SyncMerge`): the app's keys, the account's,
and the base (what both had after the last sync, prefs `compte_youtube_synchro`). Missing on one side and not
in the base = added on the other side; missing on one side and in the base = removed there. No base = union,
nothing removed. More than 5 removals that are more than half of the base are held back (an empty or misread
page never wipes a library). A failed removal stays in the base and is tried again.
- Full sync (reads the account): at launch if the last one is older than 15 min, after signing in, and on
  « Sync now ». Push (reads only the playlists added to or reordered): 8 s after a change to a synced list, only what changed since the base.
- MikeTube: `FEchannels` ↔ subscriptions (`subscription/subscribe|unsubscribe`), `VLLL` ↔ liked videos
  (`like/like|removelike`), `VLWL` ↔ Watch later and playlists (`browse/edit_playlist`, `ACTION_ADD_VIDEO`,
  `ACTION_REMOVE_VIDEO_BY_VIDEO_ID`).
- MikeTube's likes without MikeTune's songs (4.5.0, `likedVideos`, `LikedSongs`): `VLLL` minus `VLLM`, except what is already
  here or in the base. Songs already here leave: audio versions (`ATV`), and at the first pass those not in the watch history
  (kept in `jaime:morceaux`); never those liked by hand (`jaime_main`). The base loses them first, on disk, and no
  `Deletions` mark is left: either would unlike them on the account, so in MikeTune too.
- MikeTune: `VLLM` (music) ↔ favorites, `FEmusic_liked_albums` ↔ saved albums (saving = liking the album's
  `OLAK5uy_` playlist), playlists. Artists are no longer synced (4.4.4): `FEmusic_library_corpus_artists` is the channel
  subscriptions, so MikeTune artists became MikeTube subscriptions and back.
- Playlists: each local playlist is linked to an account playlist (`liens:m|v`, local id → playlist id),
  created private (`playlist/create`, 50 videos per call), renamed (`ACTION_SET_PLAYLIST_NAME`) and deleted
  (`playlist/delete`); an unlinked local playlist first takes an unlinked account playlist of the same name.
  Items use the same three-way merge (`base:pl:<id>`); names: the side that changed since the base wins.
  Local files (not YouTube ids) are never sent.
- A playlist's page (4.5.1): only `musicPlaylistShelfRenderer` / `musicPlaylistShelfContinuation` /
  `appendContinuationItemsAction` is read (`AccountParser.shelf`). The page's `sectionListRenderer` continuation is the
  suggestions: under 100 songs it's the only token, and 4.3.0 to 4.5.0 followed it. Leftovers go at the first sync
  that keeps an order (`SyncMerge.release`: up to 12 removals the half-of-the-list safety would hold back). On the
  web pages (MikeTube), a video without a `setVideoId` when others have one is left out. Linked playlists are read
  ahead, 4 at a time.
- Order of the playlists (4.5.0, `SyncOrder`, twin `linux/core/src/order.rs`): the account's order at the last
  sync is kept (`ordre:<id>`; Linux: `orders` in `account_sync.json`). The side whose order differs from it wins
  (this one if both do). Never kept: the Android app's order wins, on Linux the account's. Songs new at the end of
  the account's playlist go on top, latest first (`ACTION_ADD_VIDEO` always appends). The account is reordered with
  the fewest `ACTION_MOVE_VIDEO_BEFORE` (`setVideoId`, `movedSetVideoIdSuccessor`; without it: at the end), whose
  ids come from the playlist's page (`playlistItemData.playlistSetVideoId`, `setVideoId` on the web pages) and from
  the answer to an add (`playlistEditVideoAddedResultData`). An unknown id: nothing is moved, the next sync tries
  again. A push reads the playlist first, only if something was added or moved here. A playlist just created reads
  empty for a few seconds. Checked on a real account with a throwaway playlist (ignored tests `on_account`).
- Signing out forgets every base: another account starts again with a union.
- Since MikeTune 4.7.0 / MikeTube 4.4.0 (replaces the timings above):
  - `foreground` (MainActivity `onStart`/`onStop`): full sync on return if the last is older than 30 s, then every 5 min.
    `freshen(localId)`: the opened playlist only, 20 s apart. Push 2 s after a change.
  - `attente` (prefs) is set at the change itself and cleared before a push; `flush` returns false on a network problem and
    `update/SyncWorker` (WorkManager, network constraint) tries again. Sends run in the object's own scope: a cancelled
    caller never cuts one in half.
  - `Sender`: a refusal skips the item, an `IOException` (also 429 and 5xx) stops the list, whose base is saved
    before the error goes up. Only reads are retried in `YouTubeAccount.call`: an edit may have gone through.
  - `SyncRecent` (`envois:<list>`, 2 min): keys just sent. `settle` turns a read into what the account really has:
    minus fresh removals, plus fresh additions, rows without a title (unavailable songs), and everything known when the
    list wasn't read to the end. A read that shows the change drops its mark. `ordonnee:<id>`: same idea for the order.
  - `doute:<list>`: more than 10 removals count only if a sync at least 60 s later still sees them.
  - A linked playlist missing from the account's list is deleted here only if its page is empty or refused.

**Recommendations** (`AccountHome`): signed in, MikeTube's « For you » is the account's `FEwhat_to_watch` (3
pages, without what was watched, « Not interested » or tired videos; the local feed when it gives fewer than 8),
and MikeTune's « For you » songs are the song rows of the account's `FEmusic_home` (the app's own mixes stay).

- 4.4.8: car mode (MikeTune only). `res/xml/automotive_app_desc.xml` (`<uses name="media"/>`) declared by the
  `com.google.android.gms.car.application` meta-data in `src/tune/AndroidManifest.xml`. `PlaybackService` was
  already a `MediaLibraryService`; when the browser is a car app (`MediaLibraryTree.isCar`, by package name) the
  root is `voiture` with two children (car tabs: 4 max): the Favorites playlist and `voiture:playlists`, plus
  content-style extras (browsable grid, playable list). Car artwork goes through `ArtworkProvider`
  (`content://<applicationId>.pochettes/?u=<https url>`, exported, only googleusercontent / ytimg / ggpht hosts,
  files in `cacheDir/pochettes_voiture`, 400 max). Apps not installed from a store only show up in the car once
  the car app's developer settings allow unknown sources.

## Wide layout: tablets in landscape and the computer (MikeTune)

- `wideLayout(config)` (`app/mikeneko/ui/WideLayout.kt`): at least 840 dp wide **and** 500 dp tall. A phone in
  landscape (about 400 dp tall) keeps its dock rail and pill; a tablet held upright keeps the portrait layout.
  The root provides `LocalWideLayout` (MikeTube never sets it), read by `columnsFor` to leave the sidebar's width.
- `MikenekoRoot` (tune), when wide: content inset by `SIDEBAR_SPACE` on the left; `WideSidebar` (glass: the dock's
  four tabs, then favourites and your playlists, which open alone on the Music page); `WidePlayerBar` along the
  bottom on every screen (track → opens the player, controls + seekable progress, lyrics, queue, volume through
  `AppVolume`: media volume on Android, the GStreamer volume on Linux); `WidePlayer` instead of `MusicDockWindow`.
- `WidePlayer` uses the same `MusicPlayerState` (`expand` rises and fades it in; back / Escape / the chevron
  collapse it). Left: cover with its lights, title, progress, transport, devices / sound / timer, actions plateau
  (its bounds are `lyricsAnchor`, so the effects sheet grows out of it as on the phone). Right: tabs
  (`MusicPlayerState.widePanel`) over the lyrics, the queue or the artist / album cards, always visible.
- The music window's state (`MusicPlayerState`) is also kept outside the composition (`leftWindow`, 4.16.0), because the activity
  can be destroyed while the playback service goes on; it is only used when a song is still loaded. The effect that
  closes the window on a change of route no longer runs for the first route shown.
- The lyrics line being sung (4.16.0) has the cover's color through `readable` (`Neumorphic.kt`; same rule in Linux's
  `backdrop.rs`, tested there for every hue): the cover's hue, lightened until its luminance reaches 0.5, because the player
  behind it has that hue too. Not `vivid`, which forces a saturation and turns grey covers red.
- Lyrics and queue bodies are `LyricsPanel` / `QueuePanel`, which take a `frame`: the phone wraps them in its
  `MorphSheet` (unchanged), the wide player puts them straight in a column, without title or close button.

## MikeTune on TV (`app/src/tune/java/app/mikeneko/ui/tv/`, 4.6.0)

- Shared by both apps, in `src/main/.../ui/tv`: `TvBase` (`Tv.detect`, `tvFocus`, pills, round buttons, `TvRail`),
  `TvIndication`, `TvSearchBar`, `TvAccount`. Each flavor has its own `TvRoot`, chosen by `MainActivity` when `Tv.detect` is
  true. The desktop build leaves out `ui/tv/**`.
- `TvRoot` keeps the screen, the opened pages (`MusicPage`) and the player stacked and composed; the hidden ones refuse the
  focus (`onEnter` + `cancelFocusChange`), so `focusRestorer` finds the chosen item again. `TvActions` is what screens can ask.
- The loaders are the phone's: `rememberAlbumTracks`, `rememberArtistMusic`, `rememberSortedTracks`.
- Search: the songs row waits for its results before anything shows, and every row has its item from the start. A row
  inserted above the first visible item is scrolled out of view.
- `TvTrackMenu` ignores OK until a fresh key press: opened by holding OK, the held key would pick the first line.
- Speed (measured on a PowerVR 32-bit streamer, debug build, 8 s of player): `LiquidWave` + the cover's blur redone every
  frame = 159 frames; path-drawn wave (`LocalTv`) + blur in its own static layer = 399. The static blur is also used on phones.
- `showTv` isn't called: phones would take MikeTune for a MikeTube they can cast to.

## MikeTube on TV (`app/src/tube/java/app/mikeneko/ui/tv/`, 4.2.0)

- Same APK. `Tv.detect` (UiModeManager in television mode, or `FEATURE_LEANBACK`) is checked once at the top of
  the tube `MikenekoRoot`, which then hands over to `TvRoot` and returns: none of the phone UI (dock, Shorts,
  sheets, tutorial, update pill) is composed on TV. The manifest (tube) adds `LEANBACK_LAUNCHER`, a 320 × 180
  `tv_banner` and marks leanback / touchscreen / microphone as not required.
- Layout: overscan margins `Tv.SAFE_H` / `Tv.SAFE_V` (48 / 27 dp); the screen is about 960 × 540 dp. `TvRoot`
  keeps the browse screens composed under the player (alpha 0, `focusProperties.onEnter` cancels focus while the
  player is open), so closing the player and requesting focus on the browse group lets the nested
  `focusRestorer`s land back on the card that was opened. At start, focus goes to the current rail item
  (a plain enter would pick the topmost rail item, Search, and switch tabs).
- QR sign-in: `TvAccount` (signed out) calls `LocalSync.showPin(context, account = true)` and draws
  `LocalSync.qrCode(waiting)` = `mikeneko-tv:<ipv4>:<port>:<pin>` with ZXing (`tubeImplementation`, Apache-2.0).
  The phone (`ConnectTvRow` in `YouTubeAccountUi.kt`, hidden on leanback devices) reads it with
  `play-services-code-scanner` (`GmsBarcodeScanning`, no camera permission; needs Google Play services),
  `LocalSync.parseQrCode`, then the warning and the sign-in WebView on `www.youtube.com` (even in MikeTune).
  The cookies go through `LocalSync.joinForAccount` = a normal PIN pairing (`Mode.Pin(code, account)`) whose
  extras JSON carries `compte`; the host accepts it only with `byPin && accountWanted` and runs
  `YouTubeAccount.completeSignIn` + `AccountSync.syncNow`. The phone never stores those cookies: a fresh
  session per device, because two devices sharing one cookie jar end up invalidating each other when Google
  rotates `__Secure-*PSIDTS`. Desktop: `LocalSync` and `YouTubeAccountUi` have twins, so nothing changes there.
- Audio languages (4.3.1): `MediaSources.audioLanguages` (streams grouped by `audioTrackId`; empty when there is only one),
  `PlayerHolder.audioLanguages` / `audioLanguage` (null = original) / `setAudioLanguage`. A dub has the same itag as the
  original, so it is read outside the cache. `wantedDub` keeps the choice when the same video reloads after an error.
- `AutoRetries` (4.3.1): playback errors restart after 0, 2 then 5 s, at most 3 times until a minute passes without one.
- TV panels (4.3.1): `PlaybackProgress` is only read inside `TimeLine` and while drawing `ProgressTrack`, never in `TvPlayer`;
  comments' HTML is converted on `Dispatchers.Default` and the list is composed once the panel has slid in.
  `app/src/main/baseline-prof.txt` covers all of `app.mikeneko`: installed from an APK the app is only `verify`
  (`dumpsys package dexopt`), then `speed-profile` after the device's idle optimization.
- `TvPreview` (4.3.1): in `TvVideoCard`, after 5 s of focus, 15 s of the video (counted from the first frame). Its own
  short-lived `ExoPlayer`, audio track disabled, ≤ 480p, no cache, no history; the stream is looked up from 3 s on.
  Only composed while the app is resumed and `PlayerHolder` neither plays nor loads. Off in the player's Up next.
- Cast to the TV (4.3.0, a session): `TvRoot` calls `LocalSync.showTv` while it is on screen (4.3.1; mDNS attribute
  `tv=1`, read into `Peer.tv`), linked or not. On the phone `Cast.watchTvs` browses while a cast button is shown, even
  without any link, and `Cast.tvs` lists every TV seen as `CastDevice(mikeTube = true)` (tube only,
  `Flavor.TV_REMOTE`), first in `CastPicker`, which hides the CASTV2 entry with the same address or name; `Cast` routes its commands to `TvRemote` instead of the CASTV2
  channel, so `PlayerHolder`, the player page, the notification and the volume keys need nothing special.
  - First cast to a TV that isn't linked (4.3.1): hello mode `demande` makes the TV show a 6-digit code (`castPin`,
    2 minutes, hidden after 5 wrong tries or with Back), then `codecast` pairs with it. The secret goes to `liens_cast`
    on both sides, apart from the sync links: it opens a cast session and nothing else. If the TV no longer knows the
    phone, the phone forgets the link and asks for a code again.
  - Wire: hello mode `telecommande`, the usual ECDH + link-secret proof, then `LocalSync.Pipe`: sealed JSON both ways
    for as long as the cast lasts. The TV starts with `{"pret":true}` (an older one closes: "open and up to date?").
    Phone → TV: `lire` (url, pos, n, playlist), `reprendre`, `pause`, `aller`, `vitesse`, `volume`, `cran` (one volume
    step, works with HDMI-controlled sound), `stop`, `ping` after 4 s of silence. TV → phone (`TvReceiver.state`): at
    once on a change (looked at every 200 ms), else every second. 15 s of silence closes; `TvRemote` retries 6 times,
    the TV keeps playing meanwhile.
  - `n` numbers the `lire`s and comes back in the state: a state with an older number is about the previous video.
    `TvReceiver.pending` announces the asked video while it loads. After a command the phone ignores the TV's
    position / pause for 700 ms.
  - Another video on the TV (autoplay, remote control): `PlayerHolder.followTv` opens its page on the phone, paused.
    The TV chains videos itself (`castFinished` isn't used) and skips sponsors with its own settings.
  - Hello mode `lecture` (one sealed `{"url","pos"}`) is still answered, for phones before 4.3.0. The MikeTube app
    must be open on the TV: its door only opens with the app.
- `TvRoot` provides `LocalIndication = TvIndication` (fill + cream outline on focus): every `clickable` that uses
  the default indication (Account, Settings rows and chips) shows focus without changing its code. Material
  buttons that hard-code `ripple()` (dialog `TextButton`s) only get a faint veil: give them `Modifier.tvFocusRing()`
  (4.8.0 / 4.5.0). The outline is cream: never leave a cream background on an unselected button (`UpdateRow` turns cream on focus).
- Shorts on TV (4.5.0): `TvShorts` (30 min cache) fills the row on Home from `ShortsSearch`, which parses the web search's
  `gridShelfViewModel > shortsLockupViewModel` (NewPipeExtractor ignores it; `ShortsFeed` uses it too). `TvRoot` holds the list and
  the current url (`playShort` / `stepShort`) and shows `TvShortsPlayer` instead of `TvPlayer`. Keys are handled in
  `onPreviewKeyEvent`, by where the focus is (video, buttons, comments). The backdrop is the thumbnail under a still
  `BlurEffect` (API 31+), not the video. Hidden with *No Shorts*.
- Level on TV (4.8.0 / 4.5.0): `LoudnessReader` picks `loudnessDb` (offset from −14 LUFS) out of YouTube's player response,
  `Loudness` turns it into a gain (music to −14 LUFS, videos to −23; only ever lowers), `LevelAudioProcessor` applies it last, with a
  0.3 s glide. Without a measure: −5 dB for music, −9 dB for videos. Not known yet whether the extractor's client gets `loudnessDb`.
- Search: the rail's Search tab; `TvSearchEntry` (Home, top left) switches to it with a `TvSearchStart`
  (query from the mic, or `edit` to open the keyboard); `TvSearchPage` = field (focusable
  only while editing, so focus alone never pops the keyboard) + mic, recent searches, suggestions, then
  creators (`searchFirst` channels + `searchChannels`) and videos (`searchMore` paging).
- Pages over the content: `TvRoot.pages` (`TvPage.Channel`), a stack. Lower pages and the
  tab content stay composed (alpha 0, `onEnter` cancelled) so Back lands where the focus was. Switching tab
  clears the stack.
- `LocalTv` (main, `SettingsScreen.kt`) is provided by `TvRoot`; settings rows that make no sense on a TV
  check it. `shownProfile()` (`ProfileUi.kt`) swaps in the YouTube account's avatar/banner/name in MikeTube.
- `TvIndication` draws the shape declared by `Modifier.focusShape(shape, inset)` (main,
  `ui/components/FocusShape.kt`), put just before `clickable`: a `TraversableNode` found with
  `findNearestAncestor`. Undeclared items get 12 dp corners. Settings rows use 18 dp corners inset 4 dp, so
  the outline follows the 22 dp card corners instead of being clipped.
- Lost focus (focused item removed) is caught by `onFocusChanged` on the root and sent back to the content.
- Player (`TvPlayer.kt`): `ControlsRow` is a `Box` with three aligned groups (focus moves geometrically);
  the bottom block is offset by `UP_NEXT_HIDDEN` until the up-next row has focus. Panels (`Panel`) sit on the
  right with `focusProperties { exit = Cancel }` so focus stays inside; Back closes the panel first. The
  channel button sets `channelOverPlayer` in TvRoot: a translucent `TvChannel` layer over the player, which
  gets `covered = true` (controls hidden, no focus grabs, its Back disabled).
- Layout: `Row { Rail; content }`; the rail animates its width (76 ↔ 240 dp) and the content (`weight(1f)`)
  narrows with it instead of being covered.
- Subscriptions (`TvSubscriptions.kt`): channel `LazyColumn` (focus selects, like the rail) + header + video grid
  (feed videos of that channel, or `YouTubeRepository.channelLatest` when the feed has none). "Channel page" pushes
  a `TvPage.Channel` (`TvChannelRef`).
- Rail: a tab is shown as soon as its item gets focus; Back from content goes to the rail, from the rail to Home,
  then leaves. Account and Settings reuse `AccountContent` / `SettingsContent` as they are.
- Data: `TvHome` reuses the phone home categories (`CATEGORIES`, `cachedCategory`, `loadCategory`, now
  `internal` in `HomeScreen.kt`), `TvSubscriptions` the `SubscriptionFeed`, `TvLibrary` the history, Watch later,
  likes and playlists. Shorts are filtered out of the video rows (4.5.0: they have their own, see below). Library videos play on in their list
  (`PlayerHolder.videoPlaylist`), the others on YouTube's suggestions.
- `TvPlayer`: one `onPreviewKeyEvent` on a focusable root. Media keys always; with the controls hidden, OK /
  arrows act directly; with them shown, keys go to the buttons and restart the 5 s auto-hide. A key-up whose
  key-down didn't pass through the player is swallowed: otherwise the OK that opened the video, released after
  focus moved to the play button, would count as a click (Compose `clickable` fires on key-up).
- The Google TV Streamer (Android 14, 1920 × 1080 at 320 dpi = 960 × 540 dp) only lists `armeabi-v7a,armeabi`:
  the splits now include `armeabi-v7a`. Releases must attach it as `<App>-<ver>_armeabi-v7a.apk`, with an
  underscore: apps before 4.2.0 (MikeTube) / 4.5 (MikeTune) take the first `<App>…apk` asset, and GitHub lists assets by
  name, not by upload order. With `-armeabi-v7a` (MikeTube up to 4.3.3) the 32-bit one came first. `AppUpdates.releaseFrom` takes the
  `armeabi-v7a` asset only when `Build.SUPPORTED_64_BIT_ABIS` is empty, and offers nothing to such a device if the
  release has none.

## MikeTune for Linux (`desktop/`, prototype)

- **The app's own screens, not a copy.** `desktop/build.gradle.kts` (`sharedSources`, a Sync task) copies
  `app/mikeneko/{data,settings,ui,update}/**`, `Flavor.kt` and `player/PlayerTypes.kt` from `app/src/main` and
  `app/src/tune` into `build/generated/shared`, and compiles them as they are. `MikenekoRoot` (tune) is the window
  content; a window of at least 840 × 500 dp shows the wide layout (see above), a smaller one the phone's
  landscape layout.
- **Android APIs get a desktop twin with the same name** in `desktop/src/android/kotlin`, in their original
  packages: `Context` (one `DesktopContext`), `SharedPreferences` (JSON files in `~/.local/share/MikeTune/prefs`,
  written on a background thread, flushed at exit), `Intent` (view → browser, share → clipboard), `Resources` /
  `Configuration` (window size in dp, landscape when wider than tall), `Toast`, `Uri`, `Bitmap` / `BitmapFactory`
  (Skia), `RuntimeShader` / `RenderEffect` (AGSL is SkSL: the liquid glass shaders run as is through Skia's
  `RuntimeEffect`), `android.graphics.Color` (HSV), `Xml` (kXML, like Android), `LruCache`, `ConnectivityManager`
  (always online), `Formatter`, `HtmlCompat`, `stringResource` / `painterResource`, `BackHandler` (Escape),
  activity result launchers (the desktop file picker), `android.icu` (ICU4J).
- **App files that cannot work on a computer get a twin file** at the same path in `desktop/src/twins/kotlin`;
  the Sync task leaves the original out. Each twin keeps the original's API: `PlayerHolder` (same flows and
  functions, over GStreamer `AudioEngine`), `AppLocale`, `LocalSync`, `Downloads`, `AppUpdates`, `Notifier`,
  `LocalMusic`, `FoundSongs`, `OfflineCache`, `PlaylistDownloads`, `Cast`, audio effects / spectrum (no-op),
  `CoverColor` and `PlaylistArt` (Coil gives Skia bitmaps on desktop), `ImageCropper` (centre crop),
  `AudioOutput`, `YouTubeAccountSection`, `DisplayRate`, `AnimationSpeed`. A change to a twinned file in the app
  must be mirrored in its twin when it changes the API.
- **`Platform.DESKTOP`** (`app/mikeneko/Platform.kt`, `false`; its desktop twin says `true`) is for the few
  places where a mouse needs something a finger doesn't: in a low window (phone landscape layout) the player
  shows the portrait's arrow notch (no swipe down to collapse with a mouse).
- **Window frame** (`WindowFrame`): the window is undecorated and transparent (`ComposeWindow.isTransparent`), so
  its corners can be rounded (14 dp, square when maximised). The app draws a 34 dp title bar: drag to move
  double click to maximise, minimise / maximise / close buttons. Moving (title bar) and resizing (6 dp edges,
  16 dp corners) are handed to the window manager with `_NET_WM_MOVERESIZE`, like GTK / Chromium frameless
  windows, so GNOME's snapping works (ComposeWindow's own resizer did nothing under XWayland; its thickness is
  set to 0). `WindowManager` sends it on Java's own X connection (`XToolkit.getDisplay()`, under `awtLock`),
  after `XUngrabPointer` (Java holds the implicit grab from the press), to the peer's X window; it then posts
  a synthetic button release, since the real one goes to the window manager. Needs the `--add-opens` of
  `java.awt`, `sun.awt`, `sun.awt.X11` (build.gradle.kts). JNA `boolean` is passed as -1, which X rejects:
  Xlib flags are `Int`. Outside X11, the title bar moves the window with `setLocation`.
- **`R` and `BuildConfig` are generated** (`desktopR`): one id per string, plurals, array, drawable and font of the
  app's `res`, `app_name` = MikeTune; texts (all languages), drawables and fonts copied to the resources.
  `BuildConfig.VERSION_NAME` comes from `app/version-tune.properties`.
- **Animation speed:** the app's durations are written for a 2× clock (`AnimationSpeed.kt`). The window is a
  `ComposeWindow` created with the same `MotionDurationScale` (½) in its coroutine context.
- **Scale:** under GNOME Wayland, X11 apps are asked to draw at `Xft.dpi / 96` (×2 for a 125 % screen) but Java
  only reads `GDK_SCALE`. `Scale` reads `xrdb`, gives the integer part to Java (`sun.java2d.uiScale`) and the rest
  to Compose's density, then applies the user's zoom (Ctrl + / − / 0, 125 % by default, kept in prefs).
  `MIKETUNE_SCALE` forces a value; `MIKETUNE_DEBUG=1` prints the scale actually applied. `installLinux` must
  keep executable bits (`jspawnhelper`: without it, no `ProcessBuilder`, so no `xrdb`). The window's minimum size is 320 × 200 dp at the current zoom, so tiling extensions can give it a third or a quarter of the screen (below 840 × 500 dp the phone's layouts show: portrait when taller than wide, landscape otherwise, with the player's arrow notch: `Platform.DESKTOP`) (updated, and
  the window enlarged, when zooming in); zoom is capped where that minimum would not fit the screen.
- **Sound:** GStreamer `playbin` through gst1-java-core (JNA), audio only, the NewPipe user agent set on the HTTP
  source (`SOURCE_SETUP`). Same stream choice as the app (`Streams.best`: original track, no DRC, Opus first).
- **MPRIS** (dbus-java, native unix socket): bus name `org.mpris.MediaPlayer2.miketune`, `Properties` implemented by
  hand, `PropertiesChanged` sent on track / state changes, fed by `PlayerHolder`. `Quit` exits through the Swing
  thread: calling `exitProcess` from the D-Bus thread hangs.
- **Checks without a window:** `--check [query]` (search, stream, silent GStreamer playback, mix) and
  `--snapshot file.png` (the real UI rendered off screen at 1280 × 800, empty data in a temp folder).
  `desktop/src/test`: the twins (texts, prefs, HSV, bitmaps, XML).
- **Vulkan mode (`--vulkan`, menu entry "MikeTune (Vulkan)"):** the same interface without Compose Desktop's
  window (`desktop/.../vulkan/`). Skiko 0.156 draws Linux windows with OpenGL only, but its Skia is built with the
  Vulkan backend (`DirectContext.makeVulkan`, `BackendRenderTarget.makeVulkan`), so the app draws itself:
  - **Window:** SDL3 through LWJGL 3.4 (`lwjgl-sdl`, `lwjgl-vulkan`), native Wayland when available (X11
    otherwise), borderless and transparent; `SDL_HINT_APP_ID` = `miketune` ties it to `miketune.desktop`.
  - **Rendering (`VulkanRenderer`):** instance, device and swapchain (FIFO, premultiplied alpha for the rounded
    corners) made with LWJGL, handed to Skia. Each frame wraps the acquired image as UNDEFINED (the whole
    interface is redrawn), Skia draws and submits, then our own barrier moves the image to PRESENT_SRC on the
    same queue (Skiko does not expose Skia's "flush for present") and the present waits on its semaphore. The
    acquire waits on a fence, which paces the loop to the display.
  - **Compose (`VulkanApp`):** a `CanvasLayersComposeScene` driven by a `FrameRecomposer`, both internal Compose
    APIs (`@InternalComposeUiApi`), plus `registerSkikoComposeImplementation()`, which Compose's own window does
    by itself. Everything runs on the thread of the SDL loop (`UiLoop`), which also becomes `Dispatchers.Main`
    (`MainFactory`, a `MainDispatcherFactory` that outranks the Swing one only in this mode). The loop sleeps in
    `SDL_WaitEvent` when nothing animates; other threads wake it with an SDL user event.
  - **Input:** keys become AWT `KeyEvent`s (what Compose Desktop reads in `KeyEvent.key`), text input becomes
    KEY_TYPED events; mouse and wheel become pointer events. SDL reports touchpad scrolling as continuous wheel
    values (1 = 10 px), the mouse wheel as multiples of 1/120: a run of continuous values is sent to Compose as a
    pan gesture (PanStart / PanMove / PanEnd), which scrolls by the pixel and flings when the fingers lift. SDL
    does not pass Wayland's `axis_stop`, so the gesture ends after 50 ms without motion.
  - **Window frame:** `WindowFrame` takes a `FrameHost` (`AwtFrameHost` for Compose Desktop, the SDL one here).
    Under SDL the title bar and edges are hit-test areas (`SDL_SetWindowHitTest`): the compositor moves and
    resizes the window itself (GNOME snapping included). Double-click on the title bar does nothing there (SDL
    hands the press to the compositor).
  - **Hidden window:** when GNOME suspends it (minimized, other workspace), SDL sends OCCLUDED: nothing is
    presented (Vulkan would wait for the display forever) and the interface keeps running at 10 frames per
    second until EXPOSED.
  - **Checks:** `MIKETUNE_DEBUG=1` prints the GPU, video driver, scale and frame rate;
    `MIKETUNE_VULKAN_SNAPSHOT=file.png` reads one frame back from the GPU after 8 s.
- **Not there yet:** the player page and other screens still need checking one by one; downloads, offline
  cache, local sync, account sign-in, song recognition, equalizer, gapless.


## MikeTune for Linux, native rewrite (`linux/`, Rust + iced)

- Workspace: `linux/core` (`miketune-core`: no UI, meant to be reusable, e.g. the DSP later on Android through JNI)
  and `linux/app` (`miketune`: iced 0.14, wgpu → Vulkan, native Wayland).
- **Search and metadata**: rustypipe 0.11 (`Music::search`, YouTube Music "songs" filter).
- **Stream addresses**: yt-dlp (`Music::stream`, `-f bestaudio -j`, `--js-runtimes node`). rustypipe 0.11.4 (and its
  git main, Dec 2026) can't solve the current player script ("could not get deobf data" for every client but iOS),
  and iOS URLs without a PO token stop after ~1 MB (403). `rustypipe-botguard` builds against `openssl-3`
  (`OPENSSL_INCLUDE_DIR=/usr/include/openssl-3 OPENSSL_LIB_DIR=/usr/lib/openssl-3`) but didn't help.
  yt-dlp lookup: `$MIKETUNE_YTDLP`, then (debug builds) `linux/target/tools/ytdlp/bin/yt-dlp`, then the PATH.
- **Reading the stream** (`player.rs`, `RangeReader`): googlevideo only serves bounded ranges, given in the URL
  (`&range=a-b`, 512 KB per request); a plain GET (what `souphttpsrc` does) gets 302 → 403. The URL is bound to
  the IP that asked for it (`ip=`), so the HTTP client (ureq, blocking, on GStreamer's thread) uses the same IP
  family. TV-client URLs answer 403 until `available_at` (≈ 5 s after yt-dlp gives them): the reader waits.
  Bytes go to `playbin` through `appsrc://` in random-access mode; the demuxer jumps around in 4 KB pieces, so the
  last downloaded range is cached.
- **Look**: the window behind the panels is the theme's warm gradient under a dark veil; panels are translucent
  white with a light edge (`style::glass`). The cover's color (`backdrop.rs`, Android's `rememberCoverColor`)
  tints only the player bar (60 %) and the open player (the blurred cover behind the whole window was dropped at
  the user's request).
  Liquid glass (shader) comes later.
- **Layout** = Android's `WideLayout.kt` (sidebar 236 px radius 30, player bar 80 px radius 28, open player
  46/54 split): `pages.rs` (sidebar + pages), `bar.rs`, `player.rs`, shared pieces in `widgets.rs`. Icons are
  `MkIcons`' paths (`icons.rs`), the mascot is `ic_mikeneko.xml` converted to `assets/mascot.svg`, the font is the
  app's M PLUS Rounded (`assets/fonts`, same files as `res/font`: the Google Fonts originals subset with fontTools, U+0400–045F added for Russian; each weight is its own family name, see `style.rs`). `backdrop::art` decodes a
  cover once: picture, blurred copy, dominant color (port of `CoverColor.kt`).
- **Library** (`core/src/library.rs`): the Android app's files and format, in `~/.local/share/miketune-rs/prefs`:
  `favoris.json`, `playlists.json`, `musique_recente.json` (30 songs), `bibliotheque_musique.json` (saved albums
  and artists, read only for now). Each file is a SharedPreferences-like object whose values are JSON text
  (`{"liste":{"t":"s","v":"[…]"}}`), songs written as `toTrackJson` (url, title, channel, thumbnail, live, duration,
  short, album/artistId/albumId/musicType). The first launch copies the Compose prototype's files from
  `~/.local/share/MikeTune/prefs`. Saves go through one writer thread (in order, temp file + rename), so a
  250-song playlist never holds the screen. Covers: stored at 544 px, shown at 240 (`music::sized`).
- **Search field** (`pages.rs`, `search_row`): glass capsule + microphone disc, on the Home's greeting line and on
  top of the Search page (field id `search`, Ctrl+F). Typing moves to the Search page (focus + cursor to the end
  by id) and asks `Music::suggestions` (rustypipe `music_search_suggestion`) for each keystroke; an answer for an
  older text is dropped.
- **Lyrics** (`core/src/lyrics.rs` = `Lyrics.kt` + `YTMusicLyrics.kt`, without Genius/translation/romaji/offset
  yet): `next` → the `MPLYt…` browse id → `browse` with `ANDROID_MUSIC` (`timedLyricsData`), else `WEB_REMIX`
  (`musicDescriptionShelfRenderer`). Raw InnerTube calls live in `core/src/innertube.rs` (same client versions as
  Android; `hl`/`gl` from `$LANG`). The panel (`player.rs`, `lyrics_view`) puts half-panel margins above and
  below the lines, so `snap_to(i / count)` centers line i; `follow_lyrics` runs on each tick (100 ms while the
  lyrics show) and only scrolls when the line changes.
- **Playlist mosaics** (`app/src/mosaic.rs`): key = the 4 first distinct thumbnail URLs joined by `\n`; file =
  FNV-1a of the key (stable across Rust versions) in `$XDG_CACHE_HOME/miketune-rs/mosaics`. `playlist_mosaics`
  looks each key up once (`mosaics_asked`); missing → `to_compose`, its 4 pictures fetched, composed off the UI
  thread (`spawn_blocking`) from the `image::Handle::Bytes` already downloaded. `App::mosaic` draws the cached
  picture, else the 4 cells (mixes always use the cells). `prune` at launch keeps only current playlists' files.
- **Song recognition** (`core/src/recognize.rs` = `SongRecognizer.kt` + `SongListener`): the same ShazamIO
  fingerprint port (FFT 2048 every 128 samples, peaks of four bands, CRC-32 + base64) and request. The microphone
  runs on a thread of its own (appsink pulled every 200 ms, requests spawned on the tokio runtime); an
  `AtomicBool` stops it when the window closes. The app gets the steps through `iced::stream::channel`
  (`Message::Heard`, progress at most every 1 %). `Music::find_song` = a lighter `PlaylistImport.findSong`
  (80 % of the title's and the first artist's words). `Library::add_found` keeps the "Found songs" id in
  `morceaux_trouves.json` (raw string, like Android's `putString`). `core/examples/recognize.rs` recognizes a file.
- **Home** (`app/src/home.rs`) = `MusicHome.kt`: greeting by hour (`libc::localtime_r`), quick tiles (library,
  favorites, 3 pinned-first playlists, then recent songs; 2–4 a row from the window width), shelves For you / Your
  mixes / Recently played / Your library / Your favorites (horizontal scrollables: the wheel still scrolls the page,
  Shift + wheel or a touchpad scrolls the shelf). No scrollbar: each card's opacity comes from its center's
  distance to an edge (150 px ramp, 12 % minimum), weighted by how much is left that way, from the offset each
  shelf reports through `on_scroll` and the width computed from the window (`Opened` / `Resized`). A recent song plays with its radio (`Message::Radio`, like
  `playMix`). Not ported: moods and live stations (the player can't play live streams yet). Playlist covers are
  the 2×2 mosaic of their first 4 different covers (each corner image rounded on its outer corner).
- **For you** (`core/src/foryou.rs`), lighter than `MusicForYou.kt` (no listening journal or genres yet): seeds
  = the last 3 songs played then the newest favorites (5 max), one `music_radio_track` each (spawned together,
  ~1.7 s); songs ranked by how many radios give them and how high, minus what you have, 2 per artist; an artist
  mix for each of the first 3 seeds; "Rediscover" = playlist and favorite songs not played lately, a stable
  order per day. Asked again when the seeds change (on opening Home).
- **List pages**: favorites, a playlist, a mix, an album (`music_album`) or an artist (`music_artist`, top songs)
  share one page (header with the cover, Play all, shuffle; then the rows). `Message::Play(List, i)` names the
  list rather than carrying its songs, so the rows don't clone a playlist each frame. The open player has the
  heart and "Add to a playlist" (`sheet.rs`: a centered window over a dim veil, `opaque` so clicks don't go
  through; Esc closes it first).
- **iced image corners**: in iced 0.14 `image(...).border_radius(r)` with different corners comes out turned 180°
  (the image shader's SDF reads `[top_left, top_right, bottom_right, bottom_left]` as bottom-right, bottom-left,
  top-left, top-right). Always pass non-uniform image radii through `style::image_corners`; quads (containers)
  are right.
- **Round panels don't clip**: a container's radius only shapes its background; a scrollable inside keeps its
  rectangle. Inset it by `style::inset(radius)` so the scrolled content and its bar stay inside the corners.
- **Window frame** (`app/src/frame.rs`): `decorations: false` + `transparent: true`; the app draws a libadwaita-like
  header bar (36 px, thinner than libadwaita's 47 on request; 24 px round window buttons, 15 px corners, 1 px outline). Colors: `--headerbar-bg-color`,
  `--headerbar-fg-color`, `--headerbar-backdrop-color` declared on `:root` in the user's `gtk-4.0/gtk.css`
  (including `@media (prefers-color-scheme: …)` blocks; `var()`, `@define-color`, hex and `rgb()` resolved), else
  libadwaita's defaults. Color scheme and `button-layout` come from the settings portal through `gdbus` (same path
  natively and in the Flatpak, which gets `--filesystem=xdg-config/gtk-4.0:ro`). The file's mtime is checked on
  each tick, so a theme regenerated from the wallpaper repaints the bar. No shadow: winit can't set the window
  geometry, so a shadow margin would count as part of the window.
- **MPRIS** (`app/src/mpris.rs`, crate `mpris-server` on zbus/tokio): its `Player` isn't `Send`, so it runs on its
  own thread (current-thread tokio runtime + `LocalSet`), started by an iced `Subscription::run` stream that first
  hands the app a `Link` (snapshot sender), then forwards the desktop's commands as messages. The app sends a
  full `Snapshot` each 250 ms tick; the thread diffs it (metadata when the song or its length changes, status,
  volume, position) and emits `Seeked` when the position jumps more than the clock explains. Track ids are
  `/app/mikeneko/MikeTune/track/<request>`. `Shuffle` and `LoopStatus` go both ways (snapshot fields + `connect_set_*`). The Flatpak owns the name with `--own-name`.
- **Install**: one id everywhere, `app.mikeneko.MikeTune` (Wayland app id set in `main.rs`, desktop file, icon).
  Native: `linux/install.sh` (binary in `~/.local/share/miketune-rs/bin`, its own yt-dlp venv in
  `~/.local/share/miketune-rs/yt-dlp`, upgraded at each install; removes the Compose prototype's menu entries).
  Flatpak: `linux/flatpak/app.mikeneko.MikeTune.yml` on Freedesktop 26.08 (its GStreamer has opus, matroska,
  isomp4, libav, pipewire, pulse), Node from the node24 extension copied in `/app/node`, yt-dlp's self-contained
  zip app (includes `yt_dlp_ejs`, the JS solver; bump its URL + sha256 when YouTube breaks it); cargo builds with
  network allowed (local only; Flathub would need flatpak-cargo-generator sources). The runtime has no `pitch`
  (SoundTouch): `soundtouch` 2.4.1 (cmake) and only `ext/soundtouch` of gst-plugins-bad at the runtime's GStreamer
  version (1.28.6: bump with the runtime) are built, `libgstsoundtouch.so` in `/app/lib/gstreamer-1.0` (on the
  runtime's `GST_PLUGIN_SYSTEM_PATH`).
- **Menus** (`sheet.rs`): `Sheet::Track { track, list }` (the list says whether "Remove" applies: favorites or a
  playlist), `Sheet::PlaylistMenu { id, confirm }` (Delete asks a second click), `Sheet::Rename`. `track_row`
  takes an optional menu message, shown as a ⋮ button and bound to the right click (`mouse_area`); the queue panel
  has none. `Library` gained `remove_from_playlist`, `rename_playlist`, `delete_playlist`, `toggle_pin`,
  `toggle_album` and `toggle_artist` (artists written back as `bibliotheque_musique` › `artistes`, the Android
  format); `Collection` carries an album's `playlist_id` and `artist_id` so a saved album keeps its
  `playlist?list=OLAK5uy_…` address (what the account's sync likes).
- **Playing bars** (`widgets.rs`, `playing_bars`): a custom iced widget (feature `advanced`) that animates itself:
  on `Event::Window(RedrawRequested(now))` it stores the time and calls `shell.request_redraw()` while the song
  plays, so only the frames it needs are drawn (no app-wide timer). Heights follow `0.25 + 0.75·sin²` with three
  periods (380/520/440 ms); paused, fixed heights.
- **Playlist page tools** (`app/src/playlist.rs` = `MyPlaylistContent`, `AddSongsContent`, `EditSongsContent`,
  `PlaylistSuggestions.kt`): the sort is `Playlist.sort` (`titre`/`artiste`/`album`, the Android ids; genre, BPM
  and key need the phone's analysis, not here), applied by `library::sorted` (stable, lowercase) and cached per
  playlist until `Library::revision()` changes (checked after each `update`), so lists, playback and the song menu
  use the shown order. Suggestions: seeds = up to 3 songs picked from them (weights 3, 2.3, 1.6), the playlist's 2
  first (1.2), 4 at random (1.0); each seed's radio (`music.radio`, kept per seed) votes for its songs, weighted
  by rank; the 6 best not in the playlist. The Add page interleaves 3 random seeds' radios (40 songs) and searches
  after 400 ms without typing (a request counter drops stale answers). Edit mode moves with arrows (no drag in
  iced yet) and writes once per move.
- **Moods and live radios** (`core/src/music.rs` `MOODS`, `lives`, `live_stream`; `app/src/home.rs` `moods`,
  `lives_shelf`) = `Music.AMBIANCES` / `Music.lives`: a plain YouTube search (`rp.query().search::<VideoItem>`),
  the live ones first (else all). The stream: yt-dlp `-f 93/94/92/91/95/96/b` on youtube.com (a live only has HLS
  formats with picture; 93 = 360p carries 128 kb/s AAC-LC, the lower ones 48 kb/s HE-AAC), handed to `playbin` as
  its `uri` (hlsdemux2 follows the playlist; the video goes to the fakesink) instead of our `appsrc` reader.
  `Stream.live` picks the path. The duration GStreamer reports for a live is ignored, seeking is off. The mood is
  saved like Android's `radio` › `ambiance` (`prefs/radio.json`). `List::Play` keeps only the tapped item's kind
  (songs or radios) in the queue.
- **Audio effects** (`core/src/effects.rs` = `AudioEffects.kt`, every number kept, Xstrm Bass included): `Preset`,
  `Chain` (biquads RBJ, reverb, look-ahead limiter at −0.3 dBFS, bass harmonics/slam/ducker, sub-octave, Haas,
  early reflections, 8D pan, old radio), `Processor` (the 2 s crossfade of up to 4 leaving sounds, `smooth` /
  `unsmooth`). In `core/src/player.rs` it's playbin's `audio-filter`: `audioconvert ! capsfilter(F32LE, 2 ch) !
  pitch ! audioconvert`, with a pad probe on the capsfilter's src that runs the processor on each buffer (rate from
  the caps event; a flush resets the tails unless it's our own speed change). The preset is an atomic shared with
  the app. Speed + pitch: GStreamer's `pitch` (SoundTouch, gst-plugins-bad) takes a seek's rate as its tempo (the
  sink gets rate 1, applied rate = speed) and its `pitch` property lowers the notes as much. Positions stay in the
  song's time; its duration query comes back in played time (× speed to undo). Gotcha: on a rate change it reads
  the seek position at old rate ÷ new rate, so we ask `position × new ÷ old`. A new song starts at rate 1 and gets
  the speed once the pipeline settles (`poll`). No `pitch` element: the speed presets are hidden. Seeks are
  `ACCURATE` now (`KEY_UNIT` landed on the WebM cue before, up to ~10 s early). The kept effect / the song's own
  effect follow `PlayerHolder.keepAudioPreset` / `setAudioPreset` (a hold of 3 s on the phone = the pin here).
- **Sound info**: `music::Sound` from yt-dlp's `acodec` / `abr` / `asr` (`opus` → Opus, `mp4a.40.2` → AAC…), shown
  under the open player's buttons.
- **Several accounts** (`core/src/account.rs` › `identities`, `parse_identities`): `GET /getAccountSwitcherEndpoint`
  (JSON after `)]}'`) lists the browser's sessions as `accountItem`s: `authuser=N` in `accountSigninToken.signinUrl`,
  `datasyncIdToken` = `gaia||` (an account's own channel) or `page||gaia` (a brand account's). The signed calls send
  `X-Goog-AuthUser: N` (+ `X-Goog-PageId: page`). rustypipe would take the browser's default account (it reads
  `SESSION_INDEX` from a page): its client is built on an in-memory `CacheStorage` that starts with the
  `auth_cookie` (cookie, `session_index`, `channel_syncid`, `user_syncid`), nothing on disk. `account.json` keeps
  the `datasyncId` (an id, not a secret). Switching empties the synced lists + `account_sync.json` (a first merge
  with nothing) and is refused while a sync runs or a change waits; ticks don't sync while signing in. Without a
  channel (`hasChannel: false`), the library browse fails in rustypipe ("missing field contents"). Signing in is
  two steps: `browser_accounts` (cookies + the list, nothing signed yet: `signed_in()` also needs the account's
  rustypipe client) then `use_account`; the app shows the list in between when more than one account has a channel.
  `sign_in` does both with the kept `datasyncId` (launch); a kept account without one is asked again.
- **Reading the account's playlists** (`core/src/account.rs` › `playlist_items`, `shelf`, `song`): rustypipe
  0.11.4's `music_playlist` fails on the account's own playlists (`twoColumnBrowseResultsRenderer`: header in
  `tabs`, songs in `secondaryContents › musicPlaylistShelfRenderer`; errors "album playlist containing items from
  different albums" / "playlist without header"). Read as `AccountSync.Remote.playlistItems` + `YTMusicParser.song`
  do: signed `browse VL<id>` (WEB_REMIX), then `browse {continuation}` with the shelf's own token only (the page's
  `sectionListRenderer` continuation is the suggestions). Liked songs (`LM`) still go through rustypipe. Its
  account client gets a visitor id at build (`VISITOR_DATA` of music.youtube.com; the `__Secure-YEC` cookie it
  reads first comes empty now, and its fetch `unwrap`s on a 302). The sync runs in a `tokio::spawn` (a panic = an
  error) and returns `Synced { changes, error }`: each part saves its bases, so its changes are applied even when a
  later part fails.
- **Song start time** (`core/src/music.rs` › `stream`, `core/src/player.rs` › `RangeReader::download`): yt-dlp's
  default run took ~3.5 s and gave a stream answering 403 until `available_at` (~5 s later: yt-dlp's
  `playback_wait`); the reader slept until then, so 8–10 s before any sound. Now first with
  `--extractor-args youtube:skip=hls;player_skip=js` (~2 s, stream served at once, full speed, whole file
  checked), else the full run; and the reader asks every 250 ms until `available_at` + 2 s instead of sleeping
  (served ~2 s after the answer). Tried and dropped: rustypipe's player (only the iOS client still answers, and
  without a PO token its stream stops after the first 512 KB with 403), a resident yt-dlp process (~0.5 s won).
  Pages (search, album, artist, radio) take 0.3–0.8 s. The app resolves the next song while one plays
  (`prefetch_next`, the shuffle's pick made ahead in `next_pick`; streams kept an hour; a song started while its
  stream is on the way waits for it: `awaiting`).
- **Downloads** (`core/src/offline.rs`, a port of `PlaylistDownloads`): lists kept in `offline/index.json`
  (`favoris`, playlist ids, `album:<id>` with its songs) with the songs on disk (`<id>.webm|m4a`, size, codec);
  read back only if the file has its size, `.part` leftovers deleted at start. The app hands the songs of every
  kept list to `sync` every 5 s (missing ones queued, others deleted); one worker thread (own tokio runtime for
  yt-dlp) downloads through `RangeReader`, 1 s between songs, a failure retried later, 3 failures = left out
  until the list is kept again. A downloaded song plays as a `file://` stream: `RangeReader` reads the file, so
  the player and the Cast server need nothing else.
- **Lyrics translation** (`core/src/lyrics.rs` › `Music::translate`, `app/src/player.rs` › `lyrics_view`): the
  Android app's `LyricsTranslator` service (`translate_a/single`, `client=gtx`, no key), the non-empty lines in one
  request (`dt=t`), the language found in `[2]`. The romanization (`dt=rm`) comes back as ONE line with the breaks
  removed, so a second request sends only the lines of another alphabet joined by " ¶ " (kept through it) and cuts
  the answer there. Nothing shown when the lyrics are already in the app's language (`same_language`). Genius's
  human translations (Android 4.2.3) aren't ported. Button kept in `paroles.json` › `traduire`.
- **Cast reachability**: the HTTP server listens on `cast::PORT` (47100, another free port if taken) so a firewall
  rule can name it, and counts the device's connections; a non-live LOAD with no new connection within 12 s sets
  `cast::UNREACHABLE`, shown by the app with the port. `MIKETUNE_CAST_LOG=1` prints the CASTV2 messages (not the
  heartbeats) and the HTTP requests on stderr. The ignored test `cast::serving::serves_ranges` reads ranges from
  the server on the loopback. On Android, `CastChannel.send` queues its writes on a single writer thread (they
  came from the main thread for play/pause/seek: `NetworkOnMainThreadException`, caught, closing the channel);
  `close()` closes the socket on that thread after the queued writes, so a disconnection's STOP still goes out.
- **Listening journal** (`core/src/journal.rs`): Android's `ListeningJournal` / `ListeningStats` rules (outcome
  thresholds, top 10, skipped = 2+ skips, bars of 28 days / 26 weeks / up to 36 months, local time via chrono).
  `journal/ecoutes.log` appended per listen (`at;id;ms;c|p|s`), trimmed to the newest 20 000;
  `journal/morceaux.json` the titles and first artists. The app counts the time heard from the position moving
  forward by less than 2 s per tick (pauses, seeks and loading left out), and notes it when another song starts
  or the app quits. Stats are computed when the tab or period is picked and after each listen, not per frame.
- **Settings** (`core/src/settings.rs`, page `app/src/settings.rs`): `reglages.json` (`langue`, `region`,
  `qualite`, `qualite_telechargements`), held in statics so `innertube::locale()` (InnerTube `hl`/`gl`),
  `Music::query()` (rustypipe `lang`/`country`, which defaulted to en/US before) and `i18n::language()` read
  them without passing state around; a change applies to the next request and the UI redraws in the new
  language at once. Quality = yt-dlp's `-f`: High `bestaudio` (Opus 251 ~130–160 kb/s), Normal
  `bestaudio[abr<=96]` (Opus 250 ~65 kb/s), Low `249/worstaudio` (Opus ~50 kb/s); `stream_at` takes it, the
  offline worker uses the download quality. A region change clears `suggested_for` so Home asks again.
- **Export** (`core/src/export.rs`): folder from `rfd` (desktop portal, so the Flatpak gets a writable document
  path), subfolder named after the list. Opus: WebM → Ogg with `matroskademux ! opusparse ! oggmux` (no
  re-encoding; WebM can't carry the tags players read), AAC: the `.m4a` copied. Tags written with `lofty`
  (Vorbis comments / MP4 ilst): title, artist, album, front cover, lyrics (LRC text when synced). Written as a
  hidden `.<name>.part.<ext>` (lofty picks the format from the extension), renamed when tagged; existing files
  skipped.
- **"Not a bot" check** (`core/src/music.rs` › `blocked`): yt-dlp's "Sign in to confirm you're not a bot" comes
  when a network asks for many player responses in a short time (seen after ~300 downloads with 1 s pauses; gone
  by itself the next day). `stream` then skips its second (full) run; the offline worker puts the song back
  first and rests 30 min (`Progress::resting`), and waits 8–20 s between songs (yt-dlp's docs put the guest
  limit around 300 videos an hour). Account cookies are not handed to yt-dlp: it would write them to a file.
- **Downloaded covers and lyrics** (`core/src/offline.rs`): `<id>.cover` (the bytes `Music::image` gets) and
  `<id>.lyrics.json` (`{"synced": [[ms, text]…], "plain", "instrumental"}` or `null`), written after the sound;
  the lyrics file marks them done, and songs without it are completed first (no stream asked, 1 s apart).
  `App::start` takes both from there. The sound is kept as YouTube serves it (Opus/WebM or AAC/M4A): no MP3.
- **Movements** (`app/src/motion.rs`): `iced::animation::Animation<bool>` per movement (player, page, panel,
  sheet, lyrics), started in `App::update` by comparing the state before and after `react` (player open, place,
  panel, kind of sheet), so no call site has to know. `window::frames()` is subscribed only while one moves
  (judged at the last frame's time, so the final frame lands). Moving is drawn with the `float` widget
  (translate / scale, drawn as an overlay: no layout change): the player slides by its own height, pages rise
  18 px, panels 14 px, sheets scale from 0.94. A closed sheet's veil fades alone (iced has no opacity for a whole
  card). The lyrics glide by sending `snap_to` at each frame (450 ms ease in-out); jumps of more than 3 lines snap.
- **Volume** (`core/src/player.rs` › `set_volume`): a `volume` element at the end of the audio filter. playbin's
  own `volume` is handed to `pulsesink` (stream volume), and PipeWire plays a burst of the buffered sound when a
  corked stream's volume changes: heard as a blip when moving the slider while paused. The sink's volume is set
  to 1 at start (the sound server may have kept a lower one for the app).
- **Sound outputs** (`core/src/player.rs` › `outputs` / `set_output`): the playbin's `audio-sink` is `pulsesink`
  (also through PipeWire's Pulse server, and the Flatpak's `--socket=pulseaudio`): its `device` moves the stream
  live, `current-device` tells where it plays. Listed through `pulsedeviceprovider` directly (the device monitor
  hides it behind the PipeWire provider, whose `pipewiresink` can't move live). Setting `device` back to none
  doesn't return to the default: there is no "automatic" entry, the current one is ticked.
- **Cast** (`core/src/cast.rs`, a port of `cast/Cast.kt`, `CastChannel.kt`, `CastServer.kt`): mDNS through
  `mdns-sd` (`_googlecast._tcp`, TXT `fn` / `md` / `ca` bit 0 = video), only while the window is open; CASTV2 over
  rustls (ring) with a verifier that skips the device's certificate chain but checks the handshake signatures; one
  thread per session (100 ms socket reads, commands from a channel, PING and GET_STATUS every 5 s). The stream is
  served by a small HTTP server on this computer (ranges, CORS, the last published stream only) reading through
  the player's own `RangeReader` (YouTube only answers `&range=` requests); WebM for Opus, MP4 for AAC; a live's
  HLS playlist goes to the device as it is. The `Player` routes play/pause/seek/position/volume/end of song to
  the session while casting, so the app's code doesn't change; `stop_cast` reloads the stream here at the device's
  position (`resume_at`, applied once the pipeline settles). A lost session gives `PlayerEvent::CastLost`.
- **Erasing data** (`app/src/account.rs` › `clear`, `Library::clear_history` / `clear_all`): two clicks (the first
  arms the button). "All" also deletes `account_sync.json` (`account::forget_sync`): with the sync's bases kept, the
  empty library would read as "everything was removed" and be sent to the account; without them the next sync is a
  first merge and brings the account's lists back. Disabled while a sync runs.
- **YouTube account** (`core/src/account.rs`, `app/src/account.rs`): sign-in reads the youtube.com cookies of the
  web browser through yt-dlp's `extract_cookies_from_browser` (it decrypts Chromium's store through the desktop
  keyring), run with the bundled yt-dlp venv's Python (`core/src/browser_cookies.py`, embedded with
  `include_str!`): every Firefox-family and Chromium-family profile it finds (native and Flatpak paths), most
  recently used first, the one used last time before; the first with `SAPISID`/`__Secure-3PAPISID` wins. Kept on
  disk: `<data>/account.json` (source profile, name, handle, avatar) and `<data>/account_sync.json` (bases,
  playlist links and names, erased and ignored ids, last full sync); the cookies stay in memory and are read again
  at each launch. Signed calls: InnerTube with `SAPISIDHASH <s>_<sha1("s SAPISID origin")>` (WEB for
  `account/account_menu`, `playlist/*`, `browse/edit_playlist`; WEB_REMIX for `like/*`), renewed cookies taken
  from `Set-Cookie`. Reads (liked songs `LM`, playlists, saved albums) use rustypipe's authenticated queries on a
  second `RustyPipe` built with `no_storage()`: the main client keeps its cache in a file, and
  `user_auth_set_cookie` would write the cookie into it. The sync ports `AccountSync.kt` (`plan`/`next_base`,
  `SAFE_REMOVALS`, playlist links, erased/ignored, `musical` = a quarter of ATV songs): it works on a snapshot of
  the library and returns `Change`s that `Library::apply` makes. `Library::revision()` grows at each save of the
  favorites, playlists or albums; when to send and to read: see
  « the account sync » below. In the Flatpak: read-only `--filesystem` for the Firefox-family and Chromium-family profile
  folders (+ the keyrings' D-Bus names for the Chromium ones), and the script imports `yt_dlp` from the bundled zip
  app (its path in argv[2], put in `sys.path` when the import fails). The Flatpak's data is its own
  (`~/.var/app/app.mikeneko.MikeTune/data/miketune-rs`): the account's sync fills its library.
- Checks without the UI: `cargo run -p miketune-core --example probe -- "query"`, `--example play_probe` (plays
  muted, prints the position, seeks), `--example library` (reads the library, builds "For you"), `--example
  account` (signs in from the browser and counts the account's lists, changing nothing).

- 4.3.2: the TV player uses a `SurfaceView` (`R.layout.player_surface`, `VideoSurface(ownSurface = true)`). With the
  phone's `TextureView` each video frame goes through the UI thread and the interface's 1920x1080 buffer: a late
  frame of the interface (first composition of the controls, a panel) froze the picture, and 4K was scaled down.
  `VideoFrames` has no picture of it (no morph or glass over the video on TV). ExoPlayer's frame-rate strategy is OFF on
  a TV: with its own surface it could ask for another display rate; `DisplayRate` decides. `TvPreview` keeps the
  `TextureView` (fade and rounded corners in a card).

## The queue follows its playlist (4.6.1)

- `PlayerHolder.queueSource` = ids of the list given to `setQueue`. `Playlists.update` (music) and `Favorites` call
  `PlayerHolder.removedFromList(before, after)`; `data/QueueSource.gone` says what leaves the queue: nothing unless every
  source song was in that list and they are at least half of it (an album also present in a big playlist stays whole).
- The playing song is kept; `syncPreload` then prepares the right next one. Only removals follow, not additions or a new
  order. `desktop/`'s twin does the same; the Rust app (`linux/`) doesn't yet.

## The media session during a cast (4.6.1)

- `cast/CastSessionPlayer.kt`, a Media3 `SimpleBasePlayer` over `Cast`. Not media3-cast's `CastPlayer`: it only drives
  sessions opened by Google's Cast SDK (Play services), and this app speaks CASTV2 itself, plus its own link to MikeTube on TV.
- `PlaybackService` holds one `SkipPlayer` per player and sets `session.player` from `Cast.session` (also at creation, if a
  cast is already on). The queue and index stay in `PlayerHolder`, shared by both; position and play/pause go through
  `Cast.load(play)` one way and `PlayerHolder.castStopped(atMs, play)` the other.
- The state is a snapshot (`PositionSupplier.getExtrapolating`) rebuilt at each `Cast.changes`: a live supplier would hide
  seeks from Media3, which compares the old and new positions. `Cast.load` resets duration and speed until the first status.
- Volume: `PLAYBACK_TYPE_REMOTE`, 20 steps; when the TV's level is unknown (`volumeFixed`), only up and down.
- System UI's output chip still says « This phone »: it needs a routing session (MediaRouter), which the app doesn't have.

## MikeTune for Linux: a song's address (`linux/core/src/direct.rs`)

- One `player` request with the client yt-dlp picks when it skips YouTube's player script; its addresses need no script and
  no token. `Music::stream_at` tries it first, then yt-dlp (quick, then full).
- The visitor id decides. From `VISITOR_DATA` of `www.youtube.com`: the whole song is served. From an answer's
  `responseContext`: the first megabyte, then 403. None: « Sign in to confirm you're not a bot » at times. A good one is kept
  12 h (`<data>/visitor`) and replaced as soon as it's refused; `checked` reads the last byte before the address is used.
- `RangeReader`: on an HTTP error, `direct::again` gets a new address for the same `itag` and size (`Stream.source`), and the
  read goes on. The app itself retries once per start (`App::retry`) and seeks back to where it was.
- Range size (128, 256 or 512 KB) makes no real difference to the start: 512 KB kept.
- Real checks: `cargo test -p miketune-core direct::tests::real -- --ignored --nocapture`, and `songs_start` (muted player).

## Recently played and the account (MikeTune 4.10.1)

`AccountListens` (Android), `listens.rs` (Linux). Sent: a signed `player` call as `WEB_REMIX` gives `videostatsPlaybackUrl`; without
`signatureTimestamp` (days since 1970, minus one) it answers UNPLAYABLE. Read: `FEmusic_history`, grouped by period, no times. The
songs above the known order are new (`fresh`), and get a time just after the song below them, so they sort among those played here.
YouTube has no push: with the app in front, the history (one request) and the list on screen are polled every 30 s, a full sync runs
every 2 min; nothing is polled in the background. Songs saved before 4.10.1 have a small number instead of a time. The first read brings 10 songs at most.

**The full-screen music window** (4.17.0, `MusicWindow.kt`). Still the pill's glass being stretched, with its 34 dp corners: open, it overshoots the
screen by 12 dp on every side (`WINDOW_OVERHANG`), which puts the corners and their rim outside without changing the shape. The content gets the
free edges (overshoot, status bar, gesture bar, camera) as `edges`. The dock and the status band follow `music.expand` in `graphicsLayer`, so nothing
recomposes during the gesture.
**The beat's light** (`CoverLights.kt`): `BeatLights` keeps the last 3 waves; `glowAt(distance)` adds them up and `BeatGlow` draws them as a single
radial gradient per frame (no blur). The blurred square it replaces had a visible edge. Test: `BeatLightsTest`.

**Lyrics and the versions of a song** (4.17.0, `data/LyricsTempo.kt`). Measured on a song and its slowed version: the speed between the two sounds (×0.891)
is the ratio of their lengths, while YouTube Music gave both the same lyrics times. So for two takes with a different speed in their titles:
- `agreement`: 1 when the times follow the ratio of the lengths, −1 when the same lines fall at the same moment (one has the other's times), 0 when
  nothing can be said. Two takes with the same speed word are never rescaled: another edit (longer outro) rightly has the same times.
- `intruders`: takes that contradict ours. One that agrees is enough to keep ours; the original needs two against it.
- Other takes come from one LRCLIB search (base title + first artist), asked at the same time as YouTube Music's lyrics, 2 s at most.
  YouTube Music's own versions (`siblings`, up to 3) are only read after a contradiction, or for a tagged version without synced lyrics.
- `Lyrics.checked` is kept in `LyricsStore`: older saved lyrics are checked once, when opened with a known length and a network.
- `best` no longer takes an LRCLIB entry of another speed (on a short song, a slowed version fits in the 8 s tolerance).
Tried on the real song (original, Slowed, Ultra Slowed, Sped Up) and six ordinary ones, unchanged. Test: `LyricsTempoTest`.

**Chapters on the video** (MikeTube 4.10.0): `NowPlaying.chapters` (already read by the extractor) feeds `ProgressWithSegments(chapters = …)` and the
TV's `ProgressTrack`. `cutAtChapters` clips the gaps out of the bar; `chapterCuts` leaves out parts under 6 dp, so a 100-track mix isn't dotted.
`CurrentChapter` opens `SettingsPage.Chapitres` in the player's sheet; on TV, `Panel.Chapters`. `List<Chapter>.at` gives the current one. Plain icons
on the video: `VideoIconButton` (the icon over a dark copy of itself); `GlassCircleButton` stays for previous / play / next / full screen.

**Slowed and Ultra Slowed** (4.16.0). Measured on a song and its official "slowed" and "ultra slowed" versions: the original resampled by 10/9 and
10/7, aligned (a drift of 6 millionths), then compared band by band. The transfer is flat (within 0.05 dB from 25 Hz to 8 kHz, coherence 0.99 in
the mid range) and the impulse response has nothing after 1 ms above the noise of the codec: no EQ, no reverb, no compression, only the speed
(×0.9000, ×0.7000), with the notes going down as much. So these presets have no EQ. By
  choice, they add a light reverb: 2.2 s as heard, 14 dB under the song, which moves the tone by about 0.2 dB.
- **Android**, `player/TapeSpeed.kt`: `TapeSpeedProcessor` replaces Sonic for speed and pitch together (Sonic draws straight lines between the
  samples). 64-tap windowed sinc (Kaiser, β = 9), 512 phases with linear interpolation of the weights; faster than 1, the cutoff goes down. During
  a preset's glide ExoPlayer drains and flushes its chain at each step: the processor keeps its samples and its place, so there is no gap.
  `TapeChain` gives Sonic only what is left (the manual speed, notes unchanged). All speed presets use it.
- **Linux**, `Speed` in `linux/core/src/player.rs`: SoundTouch's curve is good at low frequencies only, so `pitch` works at 192 kHz between two
  `audioresample` (quality 10), only when the preset changes the speed.
- **End of stream** (4.17.0): `AudioProcessingPipeline` calls `queueEndOfStream` on a processor again at every pass while the one before it has
  ended. `TapeSpeedProcessor` added its 32 frames of silence at each call, so `drainToEndOfStream` never finished: endless silence, with the
  position moving on. It now pads once per flush (`ended`), and an empty `queueInput` no longer clears what waits to be taken. It only showed
  outside a glide (`gliding` false), which a quick second choice caused: the cancelled ramp's `finally` ran after the new one had set the flag.
  Only the current ramp clears it now. Test: `theChainEnds`, with the real pipeline.
- Tests: `TapeSpeedTest`, `slowed_keeps_the_treble` (level and stray sounds of pure notes, glide without a step).

**The TV's volume from the phone** (4.15.0): over HDMI, `setStreamVolume` does nothing, but `adjustStreamVolume` is passed on to the TV or the
amplifier (HDMI-CEC). A TV says `cr` in its state; the phone's volume buttons then send the order `cran` (`d`: 1 or -1), at most one per
100 ms. Nobody knows the TV's level: no bar is shown. The slider keeps `PlayerHolder.gain`.

**Opening MikeTune on a TV** (4.15.0, `cast/TvOpener.kt`, `TvOpening` in `CastUi.kt`; Android only): the network remote of Android TV / Google
TV ("Android TV Remote" v2), protobuf messages with a varint length, over TLS with a certificate on each side. No library: the few fields are
written by hand (`Proto`), and so is the self-signed certificate (Android only makes them inside its keystore).
- Port 6467 pairs: the TV shows 6 hexadecimal characters; SHA-256 of both public keys and the last 4 must start with the first 2, so a wrong
  code is seen here, before sending. The TV's certificate is kept and is the only one accepted afterwards (the same on both ports).
- Port 6466 commands: after `remote_start` (a wake-up key first if the TV sleeps), the link `miketune://open`, which only opens the app. A
  refused certificate means the TV forgot the phone: a code again.
- Then the phone waits up to 20 s for that TV in `NearbyPlay.devices` and gives it the sound (`playOn`). Without the same YouTube account, for
  a video, a file of the phone or a speaker: the Cast player directly.

**One playback for all the devices** (4.13.0; Android `data/NearbyPlay.kt` + `NearbyMessage.kt`, `linux/core/src/remote.rs` +
`linux/app/src/remote.rs`; MikeTune only). JSON messages through the same multicast as *Devices nearby* (so no firewall port to open), in a
TXT record named `mikeneko-play.local`, AES-256-GCM with a key made from the account's id (SHA-256 of `mikeneko play 1 <id>`); each packet is
sent twice, its nonce tells the copy.
- **Who has the sound.** Every device says its state (`etat`) on each change and every 5 s; silent for 16 s, it is gone. The one with the
  sound adds its song and `d`, the time it took the sound (always later than the latest one heard of). `soundHolder` / `sound_holder` sorts by
  (playing, `d`, really had it, id): the same answer everywhere, so two sounds never last. The others say `suit` (they follow).
- **Following.** The local player is emptied and `PlayerHolder`'s flows (Linux: `App`'s fields) become a copy: the screens don't know the
  difference. The functions that command the player start with "following? then send an `ordre`". What is asked shows at once (`expect`), the
  state that comes back confirms.
- **The queue** has a version in the state (`f`, with the song's place `x`). A follower that doesn't have it asks (`vue`); it is sent to all, in
  720-byte compressed parts, and the missing ones are asked again. At most 460 songs around the current one. `u`: the order before the shuffle.
- **A queue to play** (`file`, then `manque` / `recu`): a song started on a follower, or the sound moved to another device. The receiver takes
  the sound; the last holder sees it in its state and starts following: nobody is told to stop. For 2.5 s after sending a song, what the
  holder still says about the one before is ignored.
- **Leaving.** An app that closes says `fin`; the others keep the song paused, all with the same `d`, marked *cold*. A cold holder, or one paused
  for 10 minutes, doesn't get the music back: "play" starts it where it is pressed. A holder that is stopped closes the player everywhere.
- Linux doesn't reorder its queue when shuffling (it picks the next song): a queue that arrives shuffled is put back in order with `u`.

**Shared playback: effects, wave, volume, latency** (4.14.0). `etat` also has `fx`/`fk` (the song's effect, the kept one), `on` (a follower
whose player is open) and `u` (the UDP port for direct messages); `file` has `fx`/`fk`; the order `effet` {v, j: kept for all}.
- *Wave*: while a follower says `on`, the holder sends `onde` {v: song, p: place of the first frame, b: base64 of n × 40 bytes, one frame
  per 50 ms of song, c: [[offset, strength × 100]]}, a few frames at a time, sent once. The frames are of sound already decoded but not heard
  yet (about 0.5 s on Android, the sink's buffer on Linux), so they arrive ahead; a follower shows them by its own position in the song,
  120 ms late (`NearbyWave`, `Tap::far_*`).
- *Latency*: multicast over Wi-Fi waits for the access point's DTIM beacon and isn't acknowledged. Messages now also go by unicast to the
  port each Android device tells; the nonce drops the copy. The Linux app sends directly but only listens to multicast (firewalls).
  `suivant`/`precedent` carry the expected song (`v`), which the follower shows at once; other states are ignored for 2.5 s. A swipe sends its
  order before its animation (`NearbyPlay.slide`), and what the device answers meanwhile waits for the cover to land. `PlayerHolder.lookAhead`
  keeps the stream of the song after the preloaded one: the same number of requests to YouTube, one song earlier.
- *TV volume*: `mFullVolumeDevices` includes HDMI, where `setStreamVolume` changes the index and not the sound. `PlayerHolder.gain` is
  applied to `ExoPlayer.volume` (squared), on top of the fades, which now set `level`.

**Devices nearby** (`linux/core/src/nearby.rs`, Android `data/NearbySync.kt`). After a change went through on the account, the app sends a
small signed multicast message saying which kind of thing changed (`music`, `music-history`, `video`, `video-history`); the devices of the
same account read that part again. No content travels: YouTube stays the only source, so a lost or forged message can't damage anything.
The message is a valid mDNS answer (TXT, lifetime 0) to `224.0.0.251:5353`, which default firewalls accept. The HMAC key comes from the
account's `datasyncId` (in `account/account_menu` answers only, not in YouTube Music pages). Sent twice (Wi-Fi drops multicast), the
history's again 6 s later (it takes a few seconds to show). Android listens only with the app in front (multicast lock). At most 20
messages are heeded in 5 minutes. Networks that isolate their devices (guest Wi-Fi) fall back on polling.

## Rows of videos on TV (MikeTube 4.6.1)

`TvRows` builds them once for Home and the player (kept 30 min, published row by row): related items already stored in the watch history,
the subscriptions feed, then at most four searches. A video is in one row only; `without` takes out those already shown above. In the
player they are one `LazyColumn` under the controls, pushed down until it gets the focus; the controls don't hide while it has it.

## Up next on TV (MikeTube 4.6.0)

`UpNext.mix` takes turns between the video's related items (two), the last For you feed and the cached subscriptions, without shorts, live
or watched videos. `PlayerHolder.endPage`, set by `TvPlayer` while it is on screen, is asked first when a video ends; `TvNextPage` then runs
the 5 s countdown, which stops for good when its card loses the focus or the app is left. With autoplay off, the page has no countdown.

## Leaving the app on TV (MikeTune 4.9.0, MikeTube 4.6.0)

`MainActivity.wantsPip` is false on TV. `onStop` pauses a video at once, as on phones; music 0.8 s later, unless `ACTION_DREAMING_STARTED`
came in between (the screen saver also stops the activity) or the app came back.

## The account's picture and banner (MikeTune 4.9.0, MikeTube 4.6.0)

`YouTubeAccount.refreshProfile`, at each full sync: name, handle and photo from `account/account_menu` (photo asked at `=s512`); the
banner from the channel's page, once an hour. A failed read changes nothing and doesn't fail the sync. `shownProfile` puts them over
the app's own profile. Linux: `Music::banner`, after each sign-in; the last one is kept in `account.json`.

## Account sync: old copies, big removals, watch history (MikeTune 4.9.0, MikeTube 4.6.0)

- **Never synced from here** (`base == null`): `SyncMerge.follow` (`follow` in `account.rs`). If more than half of the local playlist
  is on the account, it is an old copy: what only it has is removed here, not sent. Otherwise both are merged, as before. A page
  not read to its end does nothing at that point. Favorites and albums are still merged.
- **Big removals**: `held` now only covers a side that is empty while the base had more than 5 items. `doubtful` asks for two
  syncs, 60 s apart, above 10 removals or above half of the list (more than 5).
- **Backups from other devices** (`Backup.importSync`): playlists in `AccountSync.linked` are skipped, for additions and removals.
  A device that only uses the GitHub locker can therefore no longer change such a playlist.
- **Watch history** (`AccountHistory`): reads `FEhistory` (`WEB`): one `itemSectionRenderer` per day, `lockupViewModel` cards,
  `startPercent` for the part watched. There is no time of day: `HistoryMerge.date` finds the day from the title (day number or
  weekday name, going back from the previous section). What is new since the last read is the head of the list (`fresh`).
  To send: a signed `player` call gives `videostatsPlaybackUrl` and `videostatsWatchtimeUrl`, called with
  `ver`, `cpn`, `el`, `cmt`, `len` (and `st`, `et`). What couldn't leave waits in the sync's preferences and goes with `SyncWorker`.
  Shorts, live streams and music ("- Topic" channels) are left out.

## MikeTune for Linux: the account sync (`linux/core/src/sync.rs`)

- Same rules as Android's `AccountSync` + `SyncRecent`; `account.rs` keeps the signed calls, the readers, `plan` and
  `next_base`. `What`: `Push` (only sends), `Full`, `Favorites` or `Playlist(id)` (one list read, its page was opened).
- `Music::sync` writes nothing: it gives `changes` and the next `State`. The app calls `Library::apply` then
  `Library::commit(state)`; both go through the library's writer thread, in this order. The next sync waits for
  `Library::written()` before it reads `account_sync.json`. Each part works on its own copy of the state, put together at the end.
- `Fault`: `Offline` (network, 429, 5xx) stops the list, `Refused` skips the item, `SignedOut`. Only reads are retried.
- The account's lists are read by `playlist_page` (`VLLM` for the likes) and `saved_albums`, no longer by rustypipe: they tell
  whether the list was read to its end, and which rows have no title (songs no longer available).
- Closing goes through `App::leave` (`exit_on_close_request: false`); `account::last_push` runs after iced has returned.
- Tests: `sync_tests.rs`, a small HTTP server that answers like YouTube (`Music::server`). `a_real_sync_is_calm` (ignored)
  prints what a full sync would do on the real account, with every change refused (`READ_ONLY`).

## MikeTune for Linux: a change of song (`linux/core/src/player.rs`)

- `stop(play)` → `load(stream, at)`. In between `loaded` is false: `playbin` still holds the last song, so play and pause
  are only noted (`playing`), and applied by `load`.
- A speed other than 1 or a place other than 0 takes a seek: the pipeline is then prerolled in PAUSED (`starting`), moved,
  and set to PLAYING by `poll` (every 50 ms while a song loads). Otherwise it goes straight to PLAYING.
- The effects are emptied at `STREAM_START`: a pipeline going through NULL sends no flush.
- Test `changes_of_song` (ignored): to record in a PipeWire of its own with a null sink, songs made of known tones.
- Icons: `app/src/crisp.rs`, not iced's `svg` widget, whose picture (size rounded up) and place (corners rounded) can differ
  by a pixel: with its nearest-pixel sampling, a row or column is then lost. The scale comes from the window's events.

## MikeTune for Linux: following a Cast device (`cast::follow`)

- `IDLE` without an `idleReason` = the device is loading the song (`extendedStatus: LOADING`): ignored. Only `FINISHED` and
  `ERROR` close a `mediaSessionId` for good. A status whose `contentId` isn't the song asked last is ignored.
- The server keeps the last 4 songs published: the device may ask for one when the next is already sent.
- Test `casts_and_obeys` (ignored): needs a simulated CASTV2 device on `CAST_PORT`.

## MikeTune for Linux: the visual effects (`app/src/liquid.wgsl`, `liquid.rs`, `core/src/spectrum.rs`)

- One shader for four shapes: the pages' backdrop, a pane of glass on it, the open player's backdrop (cover color, light, wave),
  a pane of glass on that one. iced gives a shader no access to what's drawn under it: the glass computes the backdrop again
  where its edge sends the light. So only the backdrop is refracted, never the content: no glass on sheets and menus.
- A pane is the first child of a `stack!` in a container that keeps its plain style (`liquid::glass`): with the software renderer,
  which ignores shaders, or with the effects off, that style shows.
- The cover's light: the cover in 8 x 8 colors joined by a cubic B-spline in the shader, no blurred texture.
- `SCENE` (static) carries the backdrop's and the cover's places and the sound's levels from the widgets to the shader.
- The sound: the probe of `audio_filter` notes the last 2.7 s after the effects, dated with the segment's running time (already the
  time heard: the segment's rate is the effect's speed, applied after the probe), and the bass hits before them. The screen reads the moment `current_running_time` gives. Only
  while the open player shows a song playing. Casting: `cast::watch` decodes the song once more, silently, around the place the
  device tells, and `Tap::follow` gives that place as the clock.
- 60 redraws a second only then (`request_redraw_at`); they don't rebuild the view.
- `app/src/shots.rs` (ignored test) draws the screens to PNG files without a window. It needs `XDG_DATA_HOME` on an empty folder, and
  writes an empty `favoris.json` there first: `Library::open` otherwise copies the former app's library from the home folder.

## MikeTune for Linux: the session and the queue (`core/src/session.rs`, `core/src/queue.rs`, `app/src/queue.rs`)

- `session.json` (volume, shuffle, repeat, window, song, place) and `queue.json` (500 songs at most) in the data folder; the song
  comes back paused.
- `Order` is the shuffle: what was heard and what comes, so a song returns only when all have played and *previous* goes back in it.
  *Play next* goes before the shuffled order.

## MikeTune for Linux: effects and volume on a Cast device (`core/src/render.rs`, `core/src/cast.rs`)

- With a preset other than Normal, the song published is a `Rendering`: decoded, through the local player's `audio_filter`, served as
  a 48 kHz 16-bit WAV. A byte is a time and the size is known from the start, so the device can jump: a request away from what's
  ready starts another pipeline there. About 50 s are kept per place read, 3 places at most.
- The speed is `pitch`'s `rate` property there (the local player uses a seek's rate, to change it while playing). The device counts in
  played time: `Session` converts with `Status.speed`.
- `RECEIVER_STATUS` without `applications` (some answers to `SET_VOLUME`) says nothing about our app: only a list without it closes
  the session. `SET_VOLUME` goes out every 150 ms at most, and the levels told within 1 s of a change are ignored.
- `controlType: fixed`: the volume is asked from the media channel instead (not tried on such a device).
