//! The window in the middle of the app (Android's bottom sheets): naming a new playlist, or picking the
//! playlist the playing song goes to. Over a dim veil that closes it.

use iced::widget::{Column, button, column, container, mouse_area, opaque, row, scrollable, space, text, text_input};
use iced::{Alignment, Background, Border, Color, Element, Length, Shadow, Vector};

use crate::style::{self, GRIS, TEXTE};
use crate::widgets::icon;
use crate::{App, Message, Sheet, i18n, icons};

/// The name field (focused when the window opens).
pub const NAME: &str = "playlist-name";

impl App {
    pub fn sheet<'a>(&'a self, sheet: &'a Sheet) -> Element<'a, Message> {
        let t = i18n::texts();
        let content: Element<'a, Message> = match sheet {
            Sheet::NewPlaylist { name, .. } => {
                let field = text_input(t.playlist_name, name)
                    .id(NAME)
                    .on_input(Message::PlaylistName)
                    .on_submit(Message::CreatePlaylist)
                    .size(16)
                    .padding([12, 16])
                    .style(style::field);
                let create = button(text(t.create).size(14).font(style::EXTRABOLD))
                    .on_press_maybe((!name.trim().is_empty()).then_some(Message::CreatePlaylist))
                    .padding([10, 22])
                    .style(style::pill);
                let cancel = button(text(t.cancel).size(14).font(style::BOLD)).on_press(Message::CloseSheet).padding([10, 18]).style(style::capsule(false));
                column![title(t.new_playlist), field, row![space::horizontal(), cancel, create].spacing(10)].spacing(18).into()
            }
            Sheet::AddTo(track) => {
                let new = self.choice(self.art(None, 44.0, 10.0.into(), icons::plus()), t.new_playlist, String::new(), Some(Message::NewPlaylist(Some(track.clone()))));
                let mut list = Column::new().push(new).spacing(2);
                for playlist in self.library.pinned_first() {
                    let inside = playlist.items.iter().any(|t| t.id == track.id);
                    let cover = self.mosaic(&playlist.items, 44.0, 10.0, icons::music());
                    list = list.push(self.choice(cover, &playlist.name, t.count(playlist.items.len()), (!inside).then(|| Message::AddTo(playlist.id.clone()))));
                }
                column![title(t.playlist_add), scrollable(list).style(style::scrollbar).height(Length::Shrink)].spacing(14).into()
            }
        };
        let card = container(content).width(420).max_height(560).padding(22).style(|_| container::Style {
            background: Some(Background::Color(Color::from_rgba8(0x1F, 0x1B, 0x18, 0.97))),
            border: Border { color: style::white(0.1), width: 1.0, radius: 28.0.into() },
            shadow: Shadow { color: style::alpha(Color::BLACK, 0.5), offset: Vector::new(0.0, 16.0), blur_radius: 40.0 },
            ..container::Style::default()
        });
        let veil = mouse_area(container(space()).width(Length::Fill).height(Length::Fill).style(style::filled(style::alpha(Color::BLACK, 0.45), 0.0))).on_press(Message::CloseSheet);
        iced::widget::stack![opaque(veil), container(opaque(card)).center(Length::Fill)].into()
    }

    /// A line to pick: a picture, a name, a count; `None`: already there (greyed).
    fn choice<'a>(&'a self, art: Element<'a, Message>, name: &'a str, count: String, on_press: Option<Message>) -> Element<'a, Message> {
        let color = if on_press.is_some() { TEXTE } else { style::white(0.4) };
        let mut label = column![text(name).size(15).font(style::BOLD).color(color).wrapping(text::Wrapping::None)].spacing(2);
        if !count.is_empty() {
            label = label.push(text(count).size(12).color(GRIS));
        }
        button(row![art, container(label).width(Length::Fill).clip(true)].spacing(14).align_y(Alignment::Center))
            .on_press_maybe(on_press)
            .padding([6, 8])
            .width(Length::Fill)
            .style(style::item(false, 14.0))
            .into()
    }
}

fn title(label: &str) -> Element<'_, Message> {
    row![icon(icons::playlist_add(), 22.0, style::ROUX_CLAIR), text(label).size(20).font(style::EXTRABOLD).color(TEXTE)].spacing(10).align_y(Alignment::Center).into()
}
