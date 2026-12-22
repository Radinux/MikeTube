//! The Settings page (Android's `SettingsScreen`, what makes sense on a computer): tabs General (language, region,
//! lyrics), Music (sound quality when listening and downloading, the downloads' place on the disk) and About.

use iced::widget::{Column, button, column, container, row, scrollable, text};
use iced::{Alignment, Element, Length};

use miketune_core::settings::{Quality, REGIONS};

use crate::style::{self, GRIS, TEXTE};
use crate::{App, Message, i18n};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Tab {
    #[default]
    General,
    Music,
    About,
}

/// What the Settings page changes.
#[derive(Debug, Clone)]
pub enum Change {
    Tab(Tab),
    Language(Option<String>),
    Region(Option<String>),
    Quality(Quality),
    DownloadQuality(Quality),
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
            Change::Tab(tab) => self.settings_tab = tab,
            Change::Language(language) => self.settings.language = language,
            Change::Region(region) => {
                self.settings.region = region;
                // The Home's suggestions come again, for this region
                self.suggested_for = None;
            }
            Change::Quality(quality) => self.settings.quality = quality,
            Change::DownloadQuality(quality) => self.settings.download_quality = quality,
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
        let tabs = row![chip(Tab::General, t.settings_general), chip(Tab::Music, t.settings_music), chip(Tab::About, t.settings_about)].spacing(8);
        let sections: Vec<Element<'_, Message>> = match self.settings_tab {
            Tab::General => vec![self.language_section(), self.lyrics_section()],
            Tab::Music => vec![self.quality_section(), self.downloads_section()],
            Tab::About => vec![self.about_section()],
        };
        let mut content = column![text(t.settings).size(30).font(style::EXTRABOLD).color(TEXTE), tabs].spacing(20).padding([28, 34]).width(Length::Fill);
        for section in sections {
            content = content.push(section);
        }
        container(scrollable(content).style(style::scrollbar).height(Length::Fill).width(Length::Fill))
            .width(Length::Fill)
            .height(Length::Fill)
            .padding(style::inset(24.0))
            .style(style::glass(24.0))
            .into()
    }

    fn language_section(&self) -> Element<'_, Message> {
        let t = i18n::texts();
        let language = self.settings.language.clone();
        let languages = [(None, t.settings_system), (Some("fr"), "Français"), (Some("en"), "English")]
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

fn quality_label(quality: Quality) -> &'static str {
    let t = i18n::texts();
    match quality {
        Quality::High => t.quality_high,
        Quality::Normal => t.quality_normal,
        Quality::Low => t.quality_low,
    }
}

/// On or off: orange when on.
fn switch<'a>(on: bool, message: Message) -> Element<'a, Message> {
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
fn line<'a>(title: &'a str, about: Option<&'a str>, control: Element<'a, Message>) -> Element<'a, Message> {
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
