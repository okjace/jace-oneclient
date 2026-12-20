//! The Call button on friends: in every one-to-one chat's header and on each friend in the
//! Friends tab. A Jace Social friend rings on Jace Social (the call bar shows it); a Poly+
//! friend gets an invite to your Poly+ party, whose voice runs in game, and a small popup says
//! so with a button to start the game. Offline friends show the button greyed out.

use freya::prelude::*;
use oneclient_polyplus::calls::{self, CallRoute};
use uuid::Uuid;

use crate::components::{Button, Icon, IconType, TooltipPlacement, use_tooltip_anchor};
use crate::hooks::{settled_or_loading, use_clusters, use_dispatch};
use crate::i18n::{t, tf};
use crate::theme::{colors, rounded};
use crate::utils::default_cluster;

use super::common::ROW_RADIUS_PX;
use super::people::{dialog, dialog_title};

#[derive(PartialEq)]
pub(super) struct CallButton {
    pub player: Uuid,
    pub name: String,
    pub online: bool,
}

/// What the popup says: the words, and whether to offer starting the game.
type Popup = Option<(String, bool)>;

impl Component for CallButton {
    fn render(&self) -> impl IntoElement {
        let dispatch = use_dispatch();
        let clusters = settled_or_loading(&use_clusters()).unwrap_or_default();
        let mut hovered = use_state(|| false);
        let mut busy = use_state(|| false);
        let mut popup = use_state(|| None::<(String, bool)>);

        let player = self.player;
        let name = self.name.clone();
        let online = self.online;
        let tip = if online {
            t("oneclient.chat.friends.call").to_string()
        } else {
            tf("oneclient.chat.friends.call_offline", &[&name])
        };
        let tooltip = use_tooltip_anchor(Some(tip.clone().into_boxed_str()), TooltipPlacement::default());
        let hot = hovered() && online;

        let ring = name.clone();
        let button = rect()
            .width(Size::px(30.))
            .height(Size::px(30.))
            .center()
            .corner_radius(rounded(ROW_RADIUS_PX))
            .background(if hot { colors::ghost_overlay() } else { Color::TRANSPARENT })
            .cursor(if online { CursorIcon::Pointer } else { CursorIcon::NotAllowed })
            .opacity(if online { 1. } else { 0.4 })
            .a11y_alt(tip)
            .on_pointer_over(move |_| hovered.set(true))
            .on_pointer_out(move |_| hovered.set(false))
            .on_press(move |e: Event<PressEventData>| {
                e.stop_propagation();
                if !online || busy() {
                    return;
                }
                busy.set(true);
                let who = ring.clone();
                spawn(async move {
                    let result = calls::call_or_invite(player, who.clone()).await;
                    busy.set(false);
                    let next: Popup = match result {
                        Ok(CallRoute::Ringing) => None,
                        Ok(CallRoute::PartyInvite) => {
                            Some((tf("oneclient.chat.friends.call_in_game", &[&who]), true))
                        }
                        Err(err) => Some((err, false)),
                    };
                    popup.set(next);
                });
            })
            .child(
                Icon::new(IconType::Phone01)
                    .size(16.)
                    .color(colors::fg_primary().with_a(if hot { 255 } else { 178 })),
            );

        let shown = (*popup.read()).clone().map(|(text, offer_game)| {
            let close = EventHandler::new(move |()| popup.set(None));
            let launch = dispatch.clone();
            let game = default_cluster(clusters.clone(), None);
            let body = rect()
                .vertical()
                .width(Size::fill())
                .spacing(14.)
                .child(dialog_title(&tf("oneclient.chat.friends.call_title", &[&name]), close.clone()))
                .child(
                    label()
                        .text(text)
                        .font_size(crate::theme::text_size(13.))
                        .color(colors::fg_secondary()),
                )
                .child(
                    rect()
                        .horizontal()
                        .spacing(8.)
                        .maybe_child(game.filter(|_| offer_game).map(|cluster| {
                            let id = cluster.id;
                            Button::new()
                                .primary()
                                .on_press(move |_| {
                                    launch.launch_cluster(id);
                                    popup.set(None);
                                })
                                .text(tf("oneclient.chat.friends.call_start_game", &[&cluster.name]))
                        }))
                        .child(
                            Button::new()
                                .secondary()
                                .on_press(move |_| popup.set(None))
                                .text(t("oneclient.chat.common.close")),
                        ),
                )
                .into_element();
            dialog(close, Size::auto(), body)
        });

        rect()
            .child(tooltip.attach(button))
            .maybe_child(shown)
    }
}
