//! The Settings page (Android's `SettingsScreen`, what makes sense on a computer): tabs General (language, region,
//! lyrics), Music (sound quality when listening and downloading, the downloads' place on the disk), Stats (the
//! listening journal's numbers, as Android's `MusicStats`) and About.

use iced::widget::{Column, button, column, container, row, scrollable, text};
use iced::{Alignment, Element, Length};

use miketune_core::journal::{Period, Stats, Unit};
use miketune_core::settings::{Quality, REGIONS};

use crate::style::{self, GRIS, TEXTE};
use crate::{App, Message, i18n};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Tab {
    #[default]
    General,
    Music,
    Stats,
    About,
}

/// What the Settings page changes.
#[derive(Debug, Clone)]
pub enum Change {
    Tab(Tab),
    Period(Period),
    Language(Option<String>),
    Region(Option<String>),
    Quality(Quality),
    DownloadQuality(Quality),
    Effects(bool),
    /// "Recently played" synced with the account.
    Listens(bool),
    /// Deletes every downloaded song: on the second click.
    ClearDownloads,
    Open(&'static str),
}

const SOURCE: &str = "https://github.com/Radinux/MikeTune";
const SISTER: &str = "https://github.com/Radinux/MikeTube/releases/latest";
/// Thanks to… (what this app uses).
const CREDITS: &[(&str, &str)] = &[
    ("RustyPipe", "https://codeberg.org/ThetaDev/rustypipe"),
    ("yt-dlp", "https://github.com/yt-dlp/yt-dlp"),
    ("iced", "https://iced.rs"),
    ("GStreamer", "https://gstreamer.freedesktop.org"),
    ("LRCLIB", "https://lrclib.net"),
    ("Lofty", "https://github.com/Serial-ATA/lofty-rs"),
    ("M PLUS Rounded 1c", "https://fonts.google.com/specimen/M+PLUS+Rounded+1c"),
    ("Lucide", "https://lucide.dev"),
];

impl App {
    pub fn change_setting(&mut self, change: Change) {
        if !matches!(change, Change::ClearDownloads) {
            self.downloads_confirm = false;
        }
        match change {
            Change::Tab(tab) => {
                self.settings_tab = tab;
                self.stats = (tab == Tab::Stats).then(|| self.journal.stats(self.stats_period));
                return;
            }
            Change::Period(period) => {
                self.stats_period = period;
                self.stats = Some(self.journal.stats(period));
                return;
            }
            Change::Language(language) => self.settings.language = language,
            Change::Region(region) => {
                self.settings.region = region;
                // The Home's suggestions come again, for this region
                self.suggested_for = None;
            }
            Change::Quality(quality) => self.settings.quality = quality,
            Change::DownloadQuality(quality) => self.settings.download_quality = quality,
            Change::Effects(on) => {
                self.settings.effects = on;
                crate::liquid::set_on(on);
            }
            Change::Listens(on) => self.settings.listens = on,
            Change::ClearDownloads => {
                if self.downloads_confirm {
                    self.offline.clear();
                    self.downloads_confirm = false;
                } else {
                    self.downloads_confirm = true;
                }
                return;
            }
            Change::Open(url) => {
                let _ = std::process::Command::new("xdg-open").arg(url).spawn();
                return;
            }
        }
        self.settings.save();
    }

    pub fn settings_page(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let chip = |tab: Tab, label: &'static str| {
            let on = self.settings_tab == tab;
            button(text(label).size(14).font(if on { style::EXTRABOLD } else { style::BOLD }))
                .on_press(Message::Setting(Change::Tab(tab)))
                .padding([9, 16])
                .style(style::capsule(on))
        };
        let tabs = row![chip(Tab::General, t.settings_general), chip(Tab::Music, t.settings_music), chip(Tab::Stats, t.settings_stats), chip(Tab::About, t.settings_about)].spacing(8);
        let sections: Vec<Element<'_, Message>> = match self.settings_tab {
            Tab::General => vec![self.language_section(), self.effects_section(), self.lyrics_section(), shortcuts_section()],
            Tab::Music => vec![self.quality_section(), self.downloads_section()],
            Tab::Stats => self.stats_sections(),
            Tab::About => vec![self.about_section()],
        };
        let mut content = column![text(t.settings).size(30).font(style::EXTRABOLD).color(TEXTE), tabs].spacing(20).padding([28, 34]).width(Length::Fill);
        for section in sections {
            content = content.push(section);
        }
        crate::liquid::panel(scrollable(content).style(style::scrollbar).height(Length::Fill).width(Length::Fill))
    }

    fn language_section(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let language = self.settings.language.clone();
        let languages = std::iter::once((None, t.settings_system)).chain(i18n::LANGUAGES.map(|(code, name)| (Some(code), name)))
            .into_iter()
            .map(|(code, label)| choice(label, language.as_deref() == code, Message::Setting(Change::Language(code.map(str::to_string)))));
        let region = self.settings.region.clone();
        let mut regions = vec![choice(t.settings_region_auto, region.is_none(), Message::Setting(Change::Region(None)))];
        regions.extend(REGIONS.iter().map(|(code, name)| choice(name, region.as_deref() == Some(*code), Message::Setting(Change::Region(Some(code.to_string()))))));
        card(
            t.settings_language_section,
            vec![
                line(t.settings_language, None, row(languages).spacing(6).into()),
                below(t.settings_region, Some(t.settings_region_text), iced::widget::Row::from_vec(regions).spacing(6).wrap().vertical_spacing(6).into()),
            ],
        )
    }

    fn lyrics_section(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        card(t.settings_lyrics_section, vec![line(t.translate, Some(t.settings_translate_text), switch(self.translate_on, Message::Translate))])
    }

    fn effects_section(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let on = self.settings.effects;
        card(t.visual_effects, vec![line(t.liquid_glass, Some(t.liquid_glass_text), switch(on, Message::Setting(Change::Effects(!on))))])
    }

    fn quality_section(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let options = |current: Quality, make: fn(Quality) -> Change| {
            row(Quality::ALL.into_iter().map(move |q| choice(quality_label(q), q == current, Message::Setting(make(q))))).spacing(6).into()
        };
        card(
            t.settings_sound_section,
            vec![
                line(t.settings_quality, Some(t.settings_quality_text), options(self.settings.quality, Change::Quality)),
                line(t.settings_download_quality, Some(t.settings_download_quality_text), options(self.settings.download_quality, Change::DownloadQuality)),
            ],
        )
    }

    fn downloads_section(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let (songs, bytes) = self.offline.usage();
        let size = format!("{} · {}", t.count(songs), i18n::size(bytes));
        let asking = self.downloads_confirm;
        let clear = button(text(if asking { t.confirm_again } else { t.settings_downloads_clear }).size(14).font(style::EXTRABOLD).color(if asking { style::ENCRE } else { style::ROUX_CLAIR }))
            .on_press_maybe((songs > 0).then_some(Message::Setting(Change::ClearDownloads)))
            .padding([9, 18])
            .style(style::capsule(asking));
        card(t.settings_downloads_section, vec![line(t.settings_downloads_size, Some(t.settings_downloads_text), text(size).size(14).font(style::BOLD).color(TEXTE).into()), line(t.settings_downloads_clear_title, Some(t.settings_downloads_clear_text), clear.into())])
    }

    fn about_section(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let link = |title: &'static str, about: &'static str, url: &'static str| {
            let open = button(text(t.settings_open).size(14).font(style::BOLD)).on_press(Message::Setting(Change::Open(url))).padding([9, 18]).style(style::capsule(false));
            line(title, Some(about), open.into())
        };
        let credits = CREDITS.iter().map(|(name, url)| button(text(*name).size(13).font(style::BOLD)).on_press(Message::Setting(Change::Open(url))).padding([7, 14]).style(style::capsule(false)).into());
        card(
            t.settings_about,
            vec![
                line("MikeTune", Some(t.settings_version_text), text(env!("CARGO_PKG_VERSION")).size(14).font(style::BOLD).color(TEXTE).into()),
                link(t.settings_source, t.settings_source_text, SOURCE),
                link(t.settings_sister, t.settings_sister_text, SISTER),
                below(t.settings_credits, None, iced::widget::Row::from_iter(credits).spacing(6).wrap().vertical_spacing(6).into()),
            ],
        )
    }
}

impl App {
    fn stats_sections(&self) -> Vec<Element<'_, Message>> {
        let t = i18n::texts();
        let periods = [(Period::Weeks4, t.stats_4w), (Period::Months6, t.stats_6m), (Period::All, t.stats_all)]
            .into_iter()
            .map(|(p, label)| choice(label, self.stats_period == p, Message::Setting(Change::Period(p))));
        let mut sections = vec![row(periods).spacing(8).into()];
        let Some(s) = &self.stats else { return sections };
        if s.is_empty() {
            sections.push(card(t.stats_time, vec![text(t.stats_empty).size(14).color(GRIS).into()]));
            return sections;
        }
        sections.push(time_card(s));
        let top = s.top_artists.first().map_or(1, |a| a.ms.max(1));
        let artists = s.top_artists.iter().enumerate().map(|(i, a)| ranking(format!("{}. {}", i + 1, a.item), None, i18n::duration(a.ms / 60_000), Some(a.ms as f32 / top as f32))).collect();
        sections.push(card(t.stats_top_artists, artists));
        let top = s.top_tracks.first().map_or(1, |a| a.count.max(1));
        let tracks = s
            .top_tracks
            .iter()
            .enumerate()
            .map(|(i, r)| ranking(format!("{}. {}", i + 1, r.item.title), Some(r.item.artist.clone()), t.plays(r.count), Some(r.count as f32 / top as f32)))
            .collect();
        sections.push(card(t.stats_top_tracks, tracks));
        if !s.skipped.is_empty() {
            let skipped = s.skipped.iter().map(|r| ranking(r.item.title.clone(), Some(r.item.artist.clone()), t.skips(r.count), None)).collect();
            sections.push(card(t.stats_skipped, skipped));
        }
        sections
    }
}

/// The time listened: the total, a bar per day / week / month, and the hours of the day.
fn time_card(s: &Stats) -> Element<'_, Message> {
    let t = i18n::texts();
    let caption = |label: &'static str| text(label).size(12).font(style::EXTRABOLD).color(GRIS);
    let per = match s.unit {
        Unit::Day => t.stats_per_day,
        Unit::Week => t.stats_per_week,
        Unit::Month => t.stats_per_month,
    };
    let since = s.bars.first().map(|(d, _)| t.stats_since.replace("%s", &i18n::date(*d))).unwrap_or_default();
    let hours = row(["0 h", "6 h", "12 h", "18 h"].into_iter().map(|h| text(h).size(11).color(GRIS).width(Length::Fill).into()));
    card(
        t.stats_time,
        vec![
            column![
                text(i18n::duration(s.total_ms / 60_000)).size(34).font(style::EXTRABOLD).color(TEXTE),
                text(t.stats_summary.replace("%1", &s.tracks.to_string()).replace("%2", &s.artists.to_string())).size(13).color(GRIS),
            ]
            .spacing(2)
            .into(),
            column![caption(per), bars(s.bars.iter().map(|(_, ms)| *ms).collect()), text(since).size(11).color(GRIS)].spacing(8).into(),
            column![caption(t.stats_hours), bars(s.hours.to_vec()), hours].spacing(8).into(),
        ],
    )
}

/// A chart of rounded bars, the highest at full height; the empty ones stay a line.
fn bars<'a>(values: Vec<u64>) -> Element<'a, Message> {
    const HEIGHT: f32 = 84.0;
    let max = values.iter().copied().max().unwrap_or(0).max(1);
    let gap = if values.len() > 30 { 2.0 } else { 4.0 };
    let columns = values.into_iter().map(|v| {
        let height = (HEIGHT * v as f32 / max as f32).max(3.0);
        let color = if v > 0 { style::ROUX } else { style::white(0.08) };
        container(container(iced::widget::space()).width(Length::Fill).height(height).style(style::filled(color, 4.0))).height(HEIGHT).align_bottom(HEIGHT).width(Length::Fill).into()
    });
    row(columns).spacing(gap).height(HEIGHT).into()
}

/// A line of a ranking: the name (and artist), the value on the right, and a bar of its share below (`None`: no
/// bar).
fn ranking<'a>(title: String, subtitle: Option<String>, value: String, share: Option<f32>) -> Element<'a, Message> {
    let mut words = column![text(title).size(14).font(style::BOLD).color(TEXTE).wrapping(text::Wrapping::None)].width(Length::Fill).clip(true);
    if let Some(subtitle) = subtitle {
        words = words.push(text(subtitle).size(12).color(GRIS).wrapping(text::Wrapping::None));
    }
    let mut line = column![row![words, text(value).size(12).font(style::BOLD).color(GRIS)].spacing(10).align_y(Alignment::Center)].spacing(5);
    if let Some(share) = share {
        let filled = (share.clamp(0.02, 1.0) * 1000.0) as u16;
        let bar = row![
            container(iced::widget::space()).width(Length::FillPortion(filled)).height(5).style(style::filled(style::ROUX, 3.0)),
            iced::widget::space().width(Length::FillPortion(1000 - filled.min(999))),
        ];
        line = line.push(container(bar).width(Length::Fill).style(style::filled(style::white(0.08), 3.0)));
    }
    line.into()
}

fn shortcuts_section<'a>() -> Element<'a, Message> {
    let key = |label: &'static str| text(label).size(13).font(style::EXTRABOLD).color(style::ROUX_CLAIR);
    let lines = crate::shortcuts::list().into_iter().map(|(keys, what)| row![container(key(keys)).width(110), text(what).size(14).font(style::BOLD).color(TEXTE)].align_y(Alignment::Center).into()).collect();
    card(i18n::texts().shortcuts, lines)
}

fn quality_label(quality: Quality) -> &'static str {
    let t = i18n::texts();
    match quality {
        Quality::High => t.quality_high,
        Quality::Normal => t.quality_normal,
        Quality::Low => t.quality_low,
    }
}

/// On or off: orange when on.
pub(crate) fn switch<'a>(on: bool, message: Message) -> Element<'a, Message> {
    iced::widget::toggler(on)
        .on_toggle(move |_| message.clone())
        .size(24)
        .style(|_, status| {
            let (on, hover) = match status {
                iced::widget::toggler::Status::Active { is_toggled } => (is_toggled, false),
                iced::widget::toggler::Status::Hovered { is_toggled } => (is_toggled, true),
                iced::widget::toggler::Status::Disabled { is_toggled } => (is_toggled, false),
            };
            iced::widget::toggler::Style {
                background: iced::Background::Color(if on { style::ROUX } else { style::white(if hover { 0.2 } else { 0.14 }) }),
                background_border_width: 0.0,
                background_border_color: iced::Color::TRANSPARENT,
                foreground: iced::Background::Color(if on { style::CREME } else { style::white(0.85) }),
                foreground_border_width: 0.0,
                foreground_border_color: iced::Color::TRANSPARENT,
                text_color: None,
                border_radius: None,
                padding_ratio: 0.12,
            }
        })
        .into()
}

/// A choice among a few: a capsule, orange when chosen.
fn choice<'a>(label: &'a str, on: bool, message: Message) -> Element<'a, Message> {
    button(text(label).size(13).font(if on { style::EXTRABOLD } else { style::BOLD })).on_press(message).padding([7, 14]).style(style::capsule(on)).into()
}

/// A setting on one line: its name (and what it does) on the left, its control on the right.
pub(crate) fn line<'a>(title: &'a str, about: Option<&'a str>, control: Element<'a, Message>) -> Element<'a, Message> {
    let mut words = column![text(title).size(15).font(style::BOLD).color(TEXTE)].spacing(3).width(Length::Fill);
    if let Some(about) = about {
        words = words.push(text(about).size(13).color(GRIS));
    }
    row![words, control].spacing(16).align_y(Alignment::Center).into()
}

/// A setting with its control below (many choices).
fn below<'a>(title: &'a str, about: Option<&'a str>, control: Element<'a, Message>) -> Element<'a, Message> {
    let mut words = column![text(title).size(15).font(style::BOLD).color(TEXTE)].spacing(3);
    if let Some(about) = about {
        words = words.push(text(about).size(13).color(GRIS));
    }
    column![words, control].spacing(10).into()
}

/// A section: its title, then its settings, on a light card.
fn card<'a>(title: &'a str, lines: Vec<Element<'a, Message>>) -> Element<'a, Message> {
    let mut section: Column<'a, Message> = column![text(title).size(18).font(style::EXTRABOLD).color(TEXTE)].spacing(18).max_width(760);
    for line in lines {
        section = section.push(line);
    }
    container(section).padding(22).width(Length::Fill).max_width(804).style(style::filled(style::white(0.04), 22.0)).into()
}
