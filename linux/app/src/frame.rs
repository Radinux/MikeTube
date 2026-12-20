//! The window frame, drawn by the app: GNOME draws none on Wayland, and winit's fallback frame ignores the
//! GTK theme. So: a header bar in the colors of the user's GTK theme (libadwaita's variables, read from
//! `~/.config/gtk-4.0/gtk.css`, light or dark as the desktop asks), the window buttons in the desktop's order,
//! rounded corners and resize edges.

use std::collections::HashMap;
use std::path::PathBuf;
use std::process::Command;
use std::time::SystemTime;

use iced::widget::{button, column, container, mouse_area, row, space, stack, svg, text, text_input};
use iced::window::Direction;
use iced::{Alignment, Background, Border, Color, Element, Font, Length, border, font, mouse};

/// libadwaita's corner radius of windows.
pub const RADIUS: f32 = 15.0;
/// The header bar: thinner than libadwaita's 47 px (user request).
const HEIGHT: f32 = 36.0;
const EDGE: f32 = 6.0;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Control {
    Minimize,
    Maximize,
    Close,
}

#[derive(Debug, Clone)]
pub enum Action {
    Drag,
    ToggleMaximize,
    Menu,
    Resize(Direction),
    Control(Control),
}

/// What the header bar needs from the desktop.
pub struct Look {
    pub bg: Color,
    pub fg: Color,
    /// The header bar of an unfocused window.
    pub backdrop: Color,
    pub dark: bool,
    pub left: Vec<Control>,
    pub right: Vec<Control>,
    /// When the theme file was last written (matugen rewrites it when the wallpaper changes).
    modified: Option<SystemTime>,
}

impl Look {
    pub fn load() -> Self {
        let dark = portal("org.freedesktop.appearance", "color-scheme").map(|v| v.trim() != "2").unwrap_or(true);
        let layout = portal("org.gnome.desktop.wm.preferences", "button-layout").unwrap_or_else(|| ":close".into());
        let (left, right) = layout.split_once(':').unwrap_or(("", layout.as_str()));
        let css = std::fs::read_to_string(theme_file()).unwrap_or_default();
        let (vars, defines) = variables(&css, dark);
        let pick = |var: &str, define: &str, fallback: Color| {
            vars.get(var)
                .and_then(|v| resolve(v, &vars, &defines, 0))
                .or_else(|| defines.get(define).and_then(|v| resolve(v, &vars, &defines, 0)))
                .unwrap_or(fallback)
        };
        // libadwaita's own colors when the theme doesn't set them
        let (bg, fg, backdrop) = if dark {
            (rgb(0x2e, 0x2e, 0x32), Color::WHITE, rgb(0x22, 0x22, 0x26))
        } else {
            (Color::WHITE, Color { a: 0.8, ..rgb(0, 0, 6) }, rgb(0xfa, 0xfa, 0xfb))
        };
        Look {
            bg: pick("--headerbar-bg-color", "headerbar_bg_color", bg),
            fg: pick("--headerbar-fg-color", "headerbar_fg_color", fg),
            backdrop: pick("--headerbar-backdrop-color", "headerbar_backdrop_color", backdrop),
            dark,
            left: controls(left),
            right: controls(right),
            modified: modified(),
        }
    }

    /// Whether the theme file changed since it was read.
    pub fn stale(&self) -> bool {
        modified() != self.modified
    }

    /// The header bar: title in the middle, window buttons where the desktop puts them, `search` at the right end
    /// (before the buttons when they're on the right).
    pub fn header<'a, M: Clone + 'a>(&self, title: &'a str, focused: bool, maximized: bool, search: Element<'a, M>, on: impl Fn(Action) -> M) -> Element<'a, M> {
        let fg = if focused { self.fg } else { Color { a: self.fg.a * 0.5, ..self.fg } };
        let bg = if focused { self.bg } else { self.backdrop };
        let buttons = |list: &[Control]| {
            row(list.iter().map(|&c| control(c, fg, maximized, on(Action::Control(c))))).spacing(10).align_y(Alignment::Center)
        };
        let sides = row![buttons(&self.left), space::horizontal(), search, buttons(&self.right)]
            .spacing(12)
            .height(Length::Fill)
            .align_y(Alignment::Center)
            .padding([0, 8]);
        let title = container(text(title).size(14.7).font(Font { weight: font::Weight::Bold, ..Font::DEFAULT }).color(fg)).center(Length::Fill);
        let radius = if maximized { 0.0 } else { RADIUS };
        let bar = container(stack![title, sides].height(Length::Fill)).height(HEIGHT).width(Length::Fill).style(move |_| container::Style {
            background: Some(Background::Color(bg)),
            border: Border { radius: border::top(radius), ..Border::default() },
            ..container::Style::default()
        });
        mouse_area(bar).on_press(on(Action::Drag)).on_double_click(on(Action::ToggleMaximize)).on_right_press(on(Action::Menu)).into()
    }

    /// A search field for the header bar: a capsule in the bar's text color, like a libadwaita search entry.
    pub fn search<'a, M: Clone + 'a>(&self, focused: bool, id: &'static str, placeholder: &'a str, value: &'a str, on_input: impl Fn(String) -> M + 'a, on_submit: M) -> Element<'a, M> {
        let fg = if focused { self.fg } else { Color { a: self.fg.a * 0.5, ..self.fg } };
        let field = text_input(placeholder, value).id(id).on_input(on_input).on_submit(on_submit).size(13).padding(0).style(move |_, _| {
            text_input::Style {
                background: Background::Color(Color::TRANSPARENT),
                border: Border::default(),
                icon: fg,
                placeholder: Color { a: fg.a * 0.55, ..fg },
                value: fg,
                selection: Color { a: 0.35, ..fg },
            }
        });
        let glass = svg(crate::icons::search()).width(15).height(15).style(move |_, _| svg::Style { color: Some(Color { a: fg.a * 0.7, ..fg }) });
        container(row![glass, field].spacing(8).align_y(Alignment::Center))
            .width(260)
            .height(26)
            .padding([0, 11])
            .align_y(Alignment::Center)
            .style(move |_| container::Style {
                background: Some(Background::Color(Color { a: 0.1, ..fg })),
                border: Border { radius: 13.0.into(), ..Border::default() },
                ..container::Style::default()
            })
            .into()
    }

    /// A thin outline around the window (libadwaita draws one so dark windows stand out from dark ones behind).
    pub fn outline<'a, M: 'a>(&self, maximized: bool) -> Element<'a, M> {
        let color = if self.dark { Color { a: 0.07, ..Color::WHITE } } else { Color { a: 0.1, ..Color::BLACK } };
        let radius = if maximized { 0.0 } else { RADIUS };
        container(space()).width(Length::Fill).height(Length::Fill).style(move |_| container::Style {
            border: Border { color, width: if maximized { 0.0 } else { 1.0 }, radius: radius.into() },
            ..container::Style::default()
        }).into()
    }
}

/// Invisible strips along the sides and corners that resize the window.
pub fn edges<'a, M: Clone + 'a>(on: impl Fn(Action) -> M) -> Element<'a, M> {
    let edge = |w: Length, h: Length, d: Direction, cursor: mouse::Interaction| -> Element<'a, M> {
        mouse_area(container(space()).width(w).height(h)).on_press(on(Action::Resize(d))).interaction(cursor).into()
    };
    let (e, fill) = (Length::Fixed(EDGE + 4.0), Length::Fill);
    let (thin, n) = (Length::Fixed(EDGE), mouse::Interaction::ResizingVertically);
    let w = mouse::Interaction::ResizingHorizontally;
    let (down, up) = (mouse::Interaction::ResizingDiagonallyDown, mouse::Interaction::ResizingDiagonallyUp);
    column![
        row![edge(e, thin, Direction::NorthWest, down), edge(fill, thin, Direction::North, n), edge(e, thin, Direction::NorthEast, up)],
        row![edge(thin, fill, Direction::West, w), space::horizontal(), edge(thin, fill, Direction::East, w)].height(fill),
        row![edge(e, thin, Direction::SouthWest, up), edge(fill, thin, Direction::South, n), edge(e, thin, Direction::SouthEast, down)],
    ]
    .into()
}

/// A window button as libadwaita draws it: a 24 px circle, faintly filled, with a 16 px symbol.
fn control<'a, M: Clone + 'a>(c: Control, fg: Color, maximized: bool, message: M) -> Element<'a, M> {
    let path = match c {
        Control::Minimize => "M4.5 11.5h7",
        Control::Maximize if maximized => "M5.5 6.5h5v5h-5zM6.5 4.5h5v5",
        Control::Maximize => "M4.5 4.5h7v7h-7z",
        Control::Close => "M4.5 4.5l7 7M11.5 4.5l-7 7",
    };
    let icon = svg::Handle::from_memory(
        format!(r#"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16"><path fill="none" stroke="white" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" d="{path}"/></svg>"#)
            .into_bytes(),
    );
    button(svg(icon).width(16).height(16).style(move |_, _| svg::Style { color: Some(fg) }))
        .width(24)
        .height(24)
        .padding(4)
        .on_press(message)
        .style(move |_, status| {
            let alpha = match status {
                button::Status::Hovered => 0.15,
                button::Status::Pressed => 0.3,
                _ => 0.1,
            };
            button::Style {
                background: Some(Background::Color(Color { a: alpha, ..fg })),
                border: border::rounded(12),
                ..button::Style::default()
            }
        })
        .into()
}

fn controls(side: &str) -> Vec<Control> {
    side.split(',')
        .filter_map(|name| match name.trim() {
            "minimize" => Some(Control::Minimize),
            "maximize" => Some(Control::Maximize),
            "close" => Some(Control::Close),
            _ => None,
        })
        .collect()
}

/// A desktop setting through the settings portal (works the same inside the Flatpak sandbox).
fn portal(namespace: &str, key: &str) -> Option<String> {
    let out = Command::new("gdbus")
        .args(["call", "--session", "--timeout", "2", "--dest", "org.freedesktop.portal.Desktop"])
        .args(["--object-path", "/org/freedesktop/portal/desktop", "--method", "org.freedesktop.portal.Settings.ReadOne", namespace, key])
        .output()
        .ok()?;
    // "(<uint32 1>,)" or "(<'appmenu:minimize,maximize,close'>,)"
    let s = String::from_utf8(out.stdout).ok()?;
    let inner = s.trim().strip_prefix("(<")?.strip_suffix(">,)")?;
    Some(match inner.split_once('\'') {
        Some((_, rest)) => rest.trim_end_matches('\'').to_string(),
        None => inner.rsplit(' ').next()?.to_string(),
    })
}

/// The user's GTK 4 stylesheet (in the Flatpak, the host's ~/.config/gtk-4.0 is shared read-only).
fn theme_file() -> PathBuf {
    let config = std::env::var_os("HOST_XDG_CONFIG_HOME")
        .or_else(|| if std::env::var_os("FLATPAK_ID").is_some() { None } else { std::env::var_os("XDG_CONFIG_HOME") })
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from(std::env::var_os("HOME").unwrap_or_default()).join(".config"));
    config.join("gtk-4.0/gtk.css")
}

fn modified() -> Option<SystemTime> {
    std::fs::metadata(theme_file()).and_then(|m| m.modified()).ok()
}

/// The `--name: value` declared on `:root` (in the media blocks that match the color scheme too), and the
/// `@define-color name value` of older themes.
fn variables(css: &str, dark: bool) -> (HashMap<String, String>, HashMap<String, String>) {
    let mut css = css.to_string();
    while let Some(start) = css.find("/*") {
        let end = css[start..].find("*/").map(|e| start + e + 2).unwrap_or(css.len());
        css.replace_range(start..end, "");
    }
    let (mut vars, mut defines) = (HashMap::new(), HashMap::new());
    // Each open block: whether declarations in it count
    let mut blocks: Vec<bool> = Vec::new();
    let mut buf = String::new();
    for c in css.chars() {
        match c {
            '{' => {
                let head = buf.trim();
                let parent = blocks.last().copied().unwrap_or(true);
                let counts = if let Some(query) = head.strip_prefix("@media") {
                    let query = query.replace(' ', "");
                    if query.contains("prefers-color-scheme:dark") {
                        dark
                    } else if query.contains("prefers-color-scheme:light") {
                        !dark
                    } else {
                        false
                    }
                } else {
                    head.split(',').any(|s| s.trim() == ":root")
                };
                blocks.push(parent && counts);
                buf.clear();
            }
            '}' => {
                declare(&buf, blocks.last().copied().unwrap_or(false), &mut vars);
                blocks.pop();
                buf.clear();
            }
            ';' => {
                let statement = buf.trim();
                if blocks.is_empty() {
                    if let Some(rest) = statement.strip_prefix("@define-color")
                        && let Some((name, value)) = rest.trim().split_once(char::is_whitespace) {
                            defines.insert(name.to_string(), value.trim().to_string());
                        }
                } else {
                    declare(statement, blocks.last().copied().unwrap_or(false), &mut vars);
                }
                buf.clear();
            }
            _ => buf.push(c),
        }
    }
    (vars, defines)
}

fn declare(statement: &str, counts: bool, vars: &mut HashMap<String, String>) {
    if !counts {
        return;
    }
    if let Some((name, value)) = statement.trim().split_once(':')
        && name.trim().starts_with("--") {
            vars.insert(name.trim().to_string(), value.trim().to_string());
        }
}

/// A CSS color: `var(--x[, fallback])`, `@name`, `#hex`, `rgb()/rgba()`, a few names.
fn resolve(value: &str, vars: &HashMap<String, String>, defines: &HashMap<String, String>, depth: u8) -> Option<Color> {
    if depth > 16 {
        return None;
    }
    let v = value.trim();
    if let Some(inner) = v.strip_prefix("var(").and_then(|r| r.strip_suffix(')')) {
        let (name, fallback) = inner.split_once(',').map(|(n, f)| (n, Some(f))).unwrap_or((inner, None));
        return vars
            .get(name.trim())
            .and_then(|x| resolve(x, vars, defines, depth + 1))
            .or_else(|| fallback.and_then(|f| resolve(f, vars, defines, depth + 1)));
    }
    if let Some(name) = v.strip_prefix('@') {
        return defines.get(name).and_then(|x| resolve(x, vars, defines, depth + 1));
    }
    if let Some(hex) = v.strip_prefix('#') {
        let digits: Vec<u8> = hex.chars().map(|c| c.to_digit(16).map(|d| d as u8)).collect::<Option<_>>()?;
        let channels: Vec<u8> = match digits.len() {
            3 | 4 => digits.iter().map(|d| d * 17).collect(),
            6 | 8 => digits.chunks(2).map(|p| p[0] * 16 + p[1]).collect(),
            _ => return None,
        };
        let a = channels.get(3).map(|&a| a as f32 / 255.0).unwrap_or(1.0);
        return Some(Color::from_rgba8(channels[0], channels[1], channels[2], a));
    }
    if let Some(inner) = v.strip_prefix("rgba(").or_else(|| v.strip_prefix("rgb(")).and_then(|r| r.strip_suffix(')')) {
        let parts: Vec<&str> = inner.split(|c: char| c == ',' || c == '/' || c.is_whitespace()).filter(|p| !p.is_empty()).collect();
        let number = |p: &str, scale: f32| -> Option<f32> {
            match p.strip_suffix('%') {
                Some(pct) => pct.parse::<f32>().ok().map(|x| x / 100.0),
                None => p.parse::<f32>().ok().map(|x| x / scale),
            }
        };
        let r = number(parts.first()?, 255.0)?;
        let g = number(parts.get(1)?, 255.0)?;
        let b = number(parts.get(2)?, 255.0)?;
        let a = parts.get(3).and_then(|p| number(p, 1.0)).unwrap_or(1.0);
        return Some(Color::from_rgba(r, g, b, a));
    }
    match v {
        "white" => Some(Color::WHITE),
        "black" => Some(Color::BLACK),
        "transparent" => Some(Color::TRANSPARENT),
        _ => None,
    }
}

const fn rgb(r: u8, g: u8, b: u8) -> Color {
    Color::from_rgb8(r, g, b)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_the_dark_header_bar_color() {
        let css = ":root { --md-surface-container: #ecefe5; }\n@media (prefers-color-scheme: dark) { :root { --md-surface-container: #1d211b; } }\n/* x */ :root { --headerbar-bg-color: var(--md-surface-container); } window { --headerbar-bg-color: red; }";
        let (vars, defines) = variables(css, true);
        assert_eq!(resolve(&vars["--headerbar-bg-color"], &vars, &defines, 0), Some(Color::from_rgb8(0x1d, 0x21, 0x1b)));
        let (vars, defines) = variables(css, false);
        assert_eq!(resolve(&vars["--headerbar-bg-color"], &vars, &defines, 0), Some(Color::from_rgb8(0xec, 0xef, 0xe5)));
    }

    #[test]
    fn reads_older_defines() {
        let (vars, defines) = variables("@define-color headerbar_bg_color rgba(10, 20, 30, 0.5);", true);
        assert_eq!(resolve("@headerbar_bg_color", &vars, &defines, 0), Some(Color::from_rgba(10.0 / 255.0, 20.0 / 255.0, 30.0 / 255.0, 0.5)));
    }
}
