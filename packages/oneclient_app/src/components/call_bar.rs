//! Jace Social calls in the launcher: a bar at the bottom of the window while a friend rings
//! you, you ring them, you're in a call or in a voice room. It shows on every screen, so a
//! call goes on while you look around (or play: games reach it through the link).

use std::time::{Duration, Instant};

use freya::prelude::*;
use oneclient_polyplus::calls::{self, CallState, CallStatus};

use crate::components::{Button, ButtonVariant};
use crate::theme::{colors, rounded, text_size};
use crate::ui::border_all_color;

const LAYER_LEVEL: u8 = 2;
const BOTTOM_PX: f32 = 20.;
const WIDTH_PX: f32 = 420.;
const RIGHT_PX: f32 = 24.;
/// How long "No answer", "They hung up" and the like stay up
const NOTICE_TIME: Duration = Duration::from_secs(6);

#[derive(PartialEq)]
pub struct CallBar;

fn clock(since: Option<Instant>) -> String {
    let Some(since) = since else {
        return "Connecting...".into();
    };
    let seconds = since.elapsed().as_secs();
    if seconds >= 3600 {
        format!("{}:{:02}:{:02}", seconds / 3600, seconds / 60 % 60, seconds % 60)
    } else {
        format!("{}:{:02}", seconds / 60, seconds % 60)
    }
}

impl Component for CallBar {
    fn render(&self) -> impl IntoElement {
        let mut status = use_state(calls::current);
        // the notice on screen (its number), until it times out
        let mut shown_notice = use_state(|| None::<u64>);
        // ticks the call's clock
        let mut tick = use_state(|| 0u64);

        use_hook(move || {
            let mut rx = calls::status();
            spawn(async move {
                status.set(rx.borrow().clone());
                while rx.changed().await.is_ok() {
                    let next = rx.borrow().clone();
                    if let Some((number, _)) = &next.notice
                        && status.peek().notice.as_ref().map(|(n, _)| *n) != Some(*number)
                    {
                        let number = *number;
                        shown_notice.set(Some(number));
                        spawn(async move {
                            tokio::time::sleep(NOTICE_TIME).await;
                            if *shown_notice.peek() == Some(number) {
                                shown_notice.set(None);
                            }
                        });
                    }
                    status.set(next);
                }
            });
            spawn(async move {
                loop {
                    tokio::time::sleep(Duration::from_secs(1)).await;
                    if status.peek().busy() {
                        let next = tick.peek().wrapping_add(1);
                        tick.set(next);
                    }
                }
            });
        });

        let _ = tick.read();
        let current: CallStatus = status.read().clone();
        let notice = current
            .notice
            .as_ref()
            .filter(|(number, _)| *shown_notice.read() == Some(*number))
            .map(|(_, text)| text.clone());

        let (title, detail, buttons) = match (current.state, &current.room) {
            (CallState::Ringing, _) => (
                format!("{} is calling you", current.peer_name),
                "Jace Social call".to_string(),
                vec![
                    button("Answer", ButtonVariant::Primary, calls::answer),
                    button("Decline", ButtonVariant::Danger, calls::hang_up),
                ],
            ),
            (CallState::Calling, _) => (
                format!("Calling {}...", current.peer_name),
                "Ringing on Jace Social".to_string(),
                vec![button("Cancel", ButtonVariant::Danger, calls::hang_up)],
            ),
            (CallState::InCall, _) => (
                format!("In a call with {}", current.peer_name),
                clock(current.connected.then_some(current.since).flatten()),
                vec![
                    button(
                        if current.muted { "Unmute" } else { "Mute" },
                        if current.muted { ButtonVariant::Primary } else { ButtonVariant::Secondary },
                        calls::toggle_mute,
                    ),
                    button(
                        if current.deafened { "Undeafen" } else { "Deafen" },
                        if current.deafened { ButtonVariant::Primary } else { ButtonVariant::Secondary },
                        calls::toggle_deafen,
                    ),
                    button("Hang up", ButtonVariant::Danger, calls::hang_up),
                ],
            ),
            (CallState::Idle, Some(room)) => {
                let people = room
                    .people
                    .iter()
                    .map(|person| {
                        let mut name = if person.me { "You".to_string() } else { person.name.clone() };
                        if person.deafened {
                            name.push_str(" (deafened)");
                        } else if person.muted {
                            name.push_str(" (muted)");
                        }
                        name
                    })
                    .collect::<Vec<_>>()
                    .join(", ");
                (
                    format!("Voice: {}", room.name),
                    if room.connecting {
                        "Joining...".to_string()
                    } else if people.is_empty() {
                        clock(current.since)
                    } else {
                        format!("{} · {people}", clock(current.since))
                    },
                    vec![
                        button(
                            if current.muted { "Unmute" } else { "Mute" },
                            if current.muted { ButtonVariant::Primary } else { ButtonVariant::Secondary },
                            calls::toggle_mute,
                        ),
                        button(
                            if current.deafened { "Undeafen" } else { "Deafen" },
                            if current.deafened { ButtonVariant::Primary } else { ButtonVariant::Secondary },
                            calls::toggle_deafen,
                        ),
                        button("Leave", ButtonVariant::Danger, calls::leave_room),
                    ],
                )
            }
            (CallState::Idle, None) => match notice {
                Some(text) => (text, String::new(), Vec::new()),
                None => return rect().into_element(),
            },
        };

        let mut row = rect()
            .horizontal()
            .width(Size::fill())
            .spacing(8.)
            .cross_align(Alignment::Center)
            .content(Content::Flex)
            .child(
                rect()
                    .vertical()
                    .width(Size::flex(1.0))
                    .spacing(3.)
                    .child(
                        label()
                            .text(title)
                            .font_size(text_size(13.))
                            .font_weight(FontWeight::MEDIUM)
                            .color(colors::fg_primary())
                            .max_lines(1)
                            .text_overflow(TextOverflow::Ellipsis),
                    )
                    .maybe_child((!detail.is_empty()).then(|| {
                        label()
                            .text(detail)
                            .font_size(text_size(11.))
                            .color(colors::fg_secondary())
                            .max_lines(2)
                            .text_overflow(TextOverflow::Ellipsis)
                    })),
            );
        for button in buttons {
            row = row.child(button);
        }

        let card = rect()
            .vertical()
            .width(Size::px(WIDTH_PX))
            .padding(Gaps::new(12., 14., 12., 14.))
            .spacing(6.)
            .corner_radius(rounded(12.))
            .background(colors::page_elevated())
            .border(border_all_color(1., colors::component_border()))
            .shadow(Shadow::from((0., 6., 24., 0., Color::from_argb(70, 0, 0, 0))))
            .child(row)
            .maybe_child(
                current
                    .busy()
                    .then_some(())
                    .and(current.notice.as_ref().filter(|(number, _)| *shown_notice.read() == Some(*number)))
                    .map(|(_, text)| {
                        label()
                            .text(text.clone())
                            .font_size(text_size(11.))
                            .color(colors::danger())
                            .max_lines(2)
                    }),
            );

        card.position(Position::new_global().bottom(BOTTOM_PX).right(RIGHT_PX))
            .layer(Layer::OverlayLevel(LAYER_LEVEL))
            .into_element()
    }
}

fn button(text: &'static str, variant: ButtonVariant, action: fn()) -> Element {
    Button::new()
        .small()
        .variant(variant)
        .text(text)
        .on_press(move |_| action())
        .into_element()
}
