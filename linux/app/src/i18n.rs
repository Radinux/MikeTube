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
    soon: "Arrive bientôt dans MikeTune pour Linux",
};

pub fn texts() -> &'static Texts {
    let lang = std::env::var("LC_ALL").ok().filter(|v| !v.is_empty()).or_else(|| std::env::var("LANG").ok()).unwrap_or_default();
    if lang.starts_with("fr") { &FR } else { &EN }
}
