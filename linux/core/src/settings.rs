//! The settings (`reglages.json` in the app's data): the app's language, the region YouTube Music picks its
//! songs and charts for, the sound quality when listening and when downloading. Read once at start; each change
//! is saved and applies at once (the language and region to the next requests, the quality to the next song).

use std::sync::RwLock;
use std::sync::atomic::{AtomicU8, Ordering};

use serde_json::{Value, json};

/// How good the sound is (and how much it weighs).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Quality {
    /// The best YouTube has (Opus ~160 kb/s).
    #[default]
    High,
    /// Opus ~70 kb/s.
    Normal,
    /// The lightest (Opus ~50 kb/s, else the lightest there is).
    Low,
}

impl Quality {
    pub const ALL: [Quality; 3] = [Quality::High, Quality::Normal, Quality::Low];

    /// yt-dlp's format choice.
    pub(crate) fn format(self) -> &'static str {
        match self {
            Quality::High => "bestaudio",
            Quality::Normal => "bestaudio[abr<=96]/bestaudio",
            Quality::Low => "249/worstaudio/bestaudio",
        }
    }

    fn key(self) -> &'static str {
        match self {
            Quality::High => "haute",
            Quality::Normal => "normale",
            Quality::Low => "basse",
        }
    }

    fn from_key(key: Option<&str>) -> Quality {
        Quality::ALL.into_iter().find(|q| Some(q.key()) == key).unwrap_or_default()
    }

    fn index(self) -> u8 {
        Quality::ALL.iter().position(|q| *q == self).unwrap_or(0) as u8
    }
}

/// The regions offered (YouTube's codes), each with its own name.
pub const REGIONS: &[(&str, &str)] = &[
    ("FR", "France"),
    ("BE", "Belgique"),
    ("CH", "Suisse"),
    ("CA", "Canada"),
    ("US", "United States"),
    ("GB", "United Kingdom"),
    ("DE", "Deutschland"),
    ("ES", "España"),
    ("IT", "Italia"),
    ("PT", "Portugal"),
    ("BR", "Brasil"),
    ("MX", "México"),
    ("JP", "日本"),
    ("KR", "한국"),
    ("RO", "România"),
    ("MA", "Maroc"),
    ("RU", "Россия"),
    ("UA", "Україна"),
    ("KZ", "Қазақстан"),
];

#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Settings {
    /// `fr`, `en`; `None`: the system's.
    pub language: Option<String>,
    /// A code of [`REGIONS`]; `None`: the system's.
    pub region: Option<String>,
    pub quality: Quality,
    pub download_quality: Quality,
    /// The liquid glass, the wave and the lights of the open player.
    pub effects: bool,
    /// "Recently played" goes to the account and comes from it.
    pub listens: bool,
}

static LANGUAGE: RwLock<Option<String>> = RwLock::new(None);
static REGION: RwLock<Option<String>> = RwLock::new(None);
static QUALITY: AtomicU8 = AtomicU8::new(0);
static DOWNLOAD_QUALITY: AtomicU8 = AtomicU8::new(0);

impl Settings {
    /// The saved settings (and they apply).
    pub fn load() -> Settings {
        let saved: Value = std::fs::read(crate::data_dir().join("reglages.json")).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(Value::Null);
        let settings = Settings {
            language: saved["langue"].as_str().map(str::to_string),
            region: saved["region"].as_str().map(str::to_string),
            quality: Quality::from_key(saved["qualite"].as_str()),
            download_quality: Quality::from_key(saved["qualite_telechargements"].as_str()),
            effects: saved["effets"].as_bool().unwrap_or(true),
            listens: saved["ecoutes_compte"].as_bool().unwrap_or(true),
        };
        settings.apply();
        settings
    }

    /// Saves them, and they apply.
    pub fn save(&self) {
        self.apply();
        let text = json!({
            "langue": self.language,
            "region": self.region,
            "qualite": self.quality.key(),
            "qualite_telechargements": self.download_quality.key(),
            "effets": self.effects,
            "ecoutes_compte": self.listens,
        });
        let _ = std::fs::create_dir_all(crate::data_dir());
        let _ = std::fs::write(crate::data_dir().join("reglages.json"), text.to_string());
    }

    fn apply(&self) {
        *LANGUAGE.write().unwrap() = self.language.clone();
        *REGION.write().unwrap() = self.region.clone();
        QUALITY.store(self.quality.index(), Ordering::Relaxed);
        DOWNLOAD_QUALITY.store(self.download_quality.index(), Ordering::Relaxed);
    }
}

/// The language chosen in the settings (`None`: the system's).
pub fn language() -> Option<String> {
    LANGUAGE.read().unwrap().clone()
}

/// The region chosen in the settings (`None`: the system's).
pub fn region() -> Option<String> {
    REGION.read().unwrap().clone()
}

/// The quality of the songs listened to.
pub fn quality() -> Quality {
    Quality::ALL[QUALITY.load(Ordering::Relaxed) as usize % 3]
}

/// The quality of the songs downloaded.
pub fn download_quality() -> Quality {
    Quality::ALL[DOWNLOAD_QUALITY.load(Ordering::Relaxed) as usize % 3]
}
