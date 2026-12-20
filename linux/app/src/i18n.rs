//! The few texts of the app, in English or French (from `LANG`).

pub struct Texts {
    pub search: &'static str,
    pub empty: &'static str,
    pub no_results: &'static str,
    pub searching: &'static str,
    pub loading: &'static str,
    pub nothing_playing: &'static str,
}

const EN: Texts = Texts {
    search: "Search songs, artists…",
    empty: "Search for a song to start listening",
    no_results: "No results",
    searching: "Searching…",
    loading: "Loading…",
    nothing_playing: "Nothing playing",
};

const FR: Texts = Texts {
    search: "Rechercher des titres, des artistes…",
    empty: "Cherche un titre pour commencer l'écoute",
    no_results: "Aucun résultat",
    searching: "Recherche…",
    loading: "Chargement…",
    nothing_playing: "Rien en lecture",
};

pub fn texts() -> &'static Texts {
    let lang = std::env::var("LC_ALL").ok().filter(|v| !v.is_empty()).or_else(|| std::env::var("LANG").ok()).unwrap_or_default();
    if lang.starts_with("fr") { &FR } else { &EN }
}
