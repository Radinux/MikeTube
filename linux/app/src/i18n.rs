//! The app's texts, in English or French (from `LANG`); the same words as the Android app.

pub struct Texts {
    pub home: &'static str,
    pub search_tab: &'static str,
    pub library: &'static str,
    pub account: &'static str,
    pub playlists: &'static str,
    pub favorites: &'static str,
    pub search: &'static str,
    pub empty: &'static str,
    pub no_results: &'static str,
    pub searching: &'static str,
    pub loading: &'static str,
    pub pick: &'static str,
    pub queue_empty: &'static str,
    pub lyrics: &'static str,
    pub queue: &'static str,
    pub about: &'static str,
    pub lyrics_none: &'static str,
    pub artist: &'static str,
    pub album: &'static str,
    pub morning: &'static str,
    pub afternoon: &'static str,
    pub evening: &'static str,
    pub night: &'static str,
    pub for_you: &'static str,
    pub your_mixes: &'static str,
    pub recent: &'static str,
    pub your_library: &'static str,
    pub your_favorites: &'static str,
    pub new_playlist: &'static str,
    pub playlist: &'static str,
    pub playlist_name: &'static str,
    pub playlist_empty: &'static str,
    pub playlist_empty_text: &'static str,
    pub playlist_add: &'static str,
    pub create: &'static str,
    pub cancel: &'static str,
    pub play_all: &'static str,
    /// "%s Mix", with the artist in place of `%s`.
    pub mix_of: &'static str,
    pub mix_of_text: &'static str,
    pub rediscover: &'static str,
    pub rediscover_text: &'static str,
    pub track: &'static str,
    pub tracks: &'static str,
    /// For what the Linux version doesn't have yet.
    pub soon: &'static str,
}

const EN: Texts = Texts {
    home: "Home",
    search_tab: "Search",
    library: "Library",
    account: "Account",
    playlists: "Playlists",
    favorites: "Favorites",
    search: "Song, album, artist…",
    empty: "Search for a song to start listening",
    no_results: "No results",
    searching: "Searching…",
    loading: "Loading…",
    pick: "Pick some music",
    queue_empty: "The queue is empty: start a radio or a track",
    lyrics: "Lyrics",
    queue: "Queue",
    about: "About",
    lyrics_none: "No lyrics",
    artist: "Artist",
    album: "Album",
    morning: "Good morning",
    afternoon: "Good afternoon",
    evening: "Good evening",
    night: "Good night",
    for_you: "For you",
    your_mixes: "Your mixes",
    recent: "Recently played",
    your_library: "Your library",
    your_favorites: "Your favorites",
    new_playlist: "New playlist",
    playlist: "Playlist",
    playlist_name: "Playlist name",
    playlist_empty: "Empty playlist",
    playlist_empty_text: "Add songs from the open player.",
    playlist_add: "Add to a playlist",
    create: "Create",
    cancel: "Cancel",
    play_all: "Play all",
    mix_of: "%s Mix",
    mix_of_text: "%s and similar artists",
    rediscover: "Rediscover",
    rediscover_text: "Songs you love, not played lately",
    track: "track",
    tracks: "tracks",
    soon: "Coming soon to MikeTune for Linux",
};

const FR: Texts = Texts {
    home: "Accueil",
    search_tab: "Recherche",
    library: "Biblio",
    account: "Compte",
    playlists: "Playlists",
    favorites: "Favoris",
    search: "Morceau, album, artiste…",
    empty: "Cherche un titre pour commencer l'écoute",
    no_results: "Aucun résultat",
    searching: "Recherche…",
    loading: "Chargement…",
    pick: "Choisis de la musique",
    queue_empty: "La file est vide : lance une radio ou un morceau",
    lyrics: "Paroles",
    queue: "File d'attente",
    about: "À propos",
    lyrics_none: "Pas de paroles",
    artist: "Artiste",
    album: "Album",
    morning: "Bonjour",
    afternoon: "Bon après-midi",
    evening: "Bonsoir",
    night: "Bonne nuit",
    for_you: "Pour toi",
    your_mixes: "Tes mix",
    recent: "Récemment écoutés",
    your_library: "Ta bibliothèque",
    your_favorites: "Tes favoris",
    new_playlist: "Nouvelle playlist",
    playlist: "Playlist",
    playlist_name: "Nom de la playlist",
    playlist_empty: "Playlist vide",
    playlist_empty_text: "Ajoute des morceaux depuis le grand lecteur.",
    playlist_add: "Ajouter à une playlist",
    create: "Créer",
    cancel: "Annuler",
    play_all: "Tout lire",
    mix_of: "Mix %s",
    mix_of_text: "%s et des artistes proches",
    rediscover: "Redécouvertes",
    rediscover_text: "Des morceaux que tu aimes, pas écoutés depuis un moment",
    track: "titre",
    tracks: "titres",
    soon: "Arrive bientôt dans MikeTune pour Linux",
};

pub fn texts() -> &'static Texts {
    let lang = std::env::var("LC_ALL").ok().filter(|v| !v.is_empty()).or_else(|| std::env::var("LANG").ok()).unwrap_or_default();
    if lang.starts_with("fr") { &FR } else { &EN }
}

impl Texts {
    /// "12 tracks", "1 titre".
    pub fn count(&self, n: usize) -> String {
        format!("{n} {}", if n == 1 { self.track } else { self.tracks })
    }

    /// Hello, by the hour (as on Android: 5–11, 12–17, 18–22, then the night).
    pub fn greeting(&self, hour: u32) -> &'static str {
        match hour {
            5..=11 => self.morning,
            12..=17 => self.afternoon,
            18..=22 => self.evening,
            _ => self.night,
        }
    }
}

/// The local hour (0–23).
pub fn hour() -> u32 {
    let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0) as libc::time_t;
    // SAFETY: localtime_r only writes into the zeroed `tm` it's given
    unsafe {
        let mut tm: libc::tm = std::mem::zeroed();
        if libc::localtime_r(&now, &mut tm).is_null() { 12 } else { tm.tm_hour as u32 }
    }
}
