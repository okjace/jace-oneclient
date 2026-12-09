//! Keeps the chat screens current with Jace Social. Poly+ pushed changes over a
//! websocket; Jace Social is read every 20 seconds instead (one small request), and
//! anything that changed is put on the event bus in the shapes the screens expect.
//! It also tells Jace Social the launcher is open, every 2 minutes, as its API asks.

use std::collections::{HashMap, HashSet};
use std::sync::Arc;
use std::time::Duration;

use uuid::Uuid;

use oneclient_auth::MinecraftAccount;
use oneclient_events::ChatEvent;

use crate::jace::{self, Roster};
use crate::{PlusClient, PlusError, appear_offline, base_url, plus_blocked, social_allowed};

const POLL_INTERVAL: Duration = Duration::from_secs(20);
/// Presence every 6 polls: 2 minutes
const PRESENCE_EVERY: u32 = 6;

const RETRY_DELAY: Duration = Duration::from_secs(20);
const MAX_RETRY_DELAY: Duration = Duration::from_secs(300);

enum Outcome {
    Connected,
    NoAccount,
    Failed,
    Restart,
}

pub(crate) fn spawn(client: Arc<PlusClient>) {
    tokio::spawn(async move {
        let mut delay = RETRY_DELAY;
        loop {
            if plus_blocked() {
                tracing::info!("[jace] Jace Social stays off: terms declined");
                return;
            }

            let mut restart = client.restart_signal();
            let outcome = session(&client, &mut restart).await;
            let restarted = matches!(outcome, Outcome::Restart);
            delay = next_delay(&outcome, delay);
            if restarted {
                continue;
            }

            tokio::select! {
                () = tokio::time::sleep(delay) => {}
                _ = restart.changed() => {}
            }
        }
    });
}

/// The HTTP client for Jace Social and Mojang
pub(crate) fn build_http_client() -> Result<reqwest::Client, reqwest::Error> {
    reqwest::Client::builder()
        .tcp_keepalive(Some(Duration::from_secs(15)))
        .connect_timeout(Duration::from_secs(10))
        .pool_idle_timeout(Duration::from_secs(30))
        .tls_backend_rustls()
        .user_agent(format!(
            "Jace OneClient {} (+https://github.com/okjace/jace-oneclient)",
            env!("CARGO_PKG_VERSION")
        ))
        .no_hickory_dns()
        .build()
}

async fn session(
    client: &PlusClient,
    restart: &mut tokio::sync::watch::Receiver<u64>,
) -> Outcome {
    let account = match current_account(&client.auth).await {
        Ok(Some(account)) => account,
        Ok(None) => {
            client.set_session_account(None);
            return Outcome::NoAccount;
        }
        Err(err) => {
            client.set_session_account(None);
            tracing::warn!("[jace] no account to sign in to Jace Social with: {err}");
            return Outcome::Failed;
        }
    };
    client.set_session_account(Some(account.id));

    let mut connected = false;
    let ended = run(client, &account, &mut connected, restart).await;

    if connected {
        if let Err(err) = jace::report_presence(&account, false).await {
            tracing::debug!("[jace] could not show {} as offline: {err}", account.id);
        }
        client
            .events
            .chat(ChatEvent::ConnectionChanged { connected: false });
    }

    match ended {
        Ok(()) => Outcome::Restart,
        Err(err) => {
            if err.is_unauthorized() {
                jace::forget(account.id).await;
            }
            tracing::warn!("[jace] Jace Social for {} stopped: {err}", account.id);
            if connected {
                Outcome::Connected
            } else {
                Outcome::Failed
            }
        }
    }
}

/// Polls until the account, the endpoint or the consent changes (Ok) or a request fails.
async fn run(
    client: &PlusClient,
    account: &MinecraftAccount,
    connected: &mut bool,
    restart: &mut tokio::sync::watch::Receiver<u64>,
) -> Result<(), PlusError> {
    let endpoint = base_url();
    let mut poll = tokio::time::interval(POLL_INTERVAL);
    poll.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);

    let mut previous: Option<Roster> = None;
    let mut previous_groups: Option<Vec<jace::Group>> = None;
    let mut newest: HashMap<Uuid, i64> = HashMap::new();
    let mut polls: u32 = 0;

    loop {
        tokio::select! {
            _ = poll.tick() => {}
            _ = restart.changed() => return Ok(()),
        }
        if plus_blocked()
            || !social_allowed()
            || base_url() != endpoint
            || account_changed(&client.auth, account.id).await
        {
            return Ok(());
        }

        if polls % PRESENCE_EVERY == 0 && !appear_offline() {
            jace::report_presence(account, true).await?;
        }
        polls = polls.wrapping_add(1);

        let roster = jace::roster(account).await?;
        if !*connected {
            *connected = true;
            client
                .events
                .chat(ChatEvent::ConnectionChanged { connected: true });
            tracing::info!("[jace] connected to Jace Social as {}", account.username);
        }

        for event in roster_changes(previous.as_ref(), &roster, account.id) {
            client.events.chat(event);
        }
        if let Some(previous) = &previous {
            for (player, arrived) in unread_growth(previous, &roster) {
                new_messages(client, account, player, arrived, &mut newest).await;
            }
        }
        previous = Some(roster);

        // Group chats: new ones, renames and new messages. A server without group chats
        // only costs one failed request a poll.
        if let Ok(groups) = jace::groups(account).await {
            if let Some(before) = &previous_groups {
                for event in group_changes(before, &groups) {
                    client.events.chat(event);
                }
                for (group, arrived) in group_growth(before, &groups) {
                    new_group_messages(client, account, group, arrived, &mut newest).await;
                }
            }
            previous_groups = Some(groups);
        }
    }
}

/// New or removed group chats refresh the list; a new name is a rename.
fn group_changes(before: &[jace::Group], now: &[jace::Group]) -> Vec<ChatEvent> {
    let old: HashMap<Uuid, &jace::Group> = before.iter().map(|g| (g.id, g)).collect();
    let mut events = Vec::new();
    let mut membership_changed = before.len() != now.len();
    for group in now {
        match old.get(&group.id) {
            None => membership_changed = true,
            Some(was) => {
                if was.name != group.name {
                    events.push(ChatEvent::GroupRenamed {
                        group_id: jace::group_chat_id(group.id),
                        name: group.name.clone(),
                    });
                }
                if was.members != group.members {
                    membership_changed = true;
                }
            }
        }
    }
    if membership_changed {
        events.push(ChatEvent::RosterChanged);
    }
    events
}

/// Group chats with more unread messages than last time.
fn group_growth(before: &[jace::Group], now: &[jace::Group]) -> Vec<(Uuid, u32)> {
    let old: HashMap<Uuid, u32> = before.iter().map(|g| (g.id, g.unread)).collect();
    now.iter()
        .filter_map(|group| {
            let was = old.get(&group.id).copied().unwrap_or(0);
            let more = group.unread.checked_sub(was).filter(|n| *n > 0)?;
            Some((group.id, more))
        })
        .collect()
}

async fn new_group_messages(
    client: &PlusClient,
    account: &MinecraftAccount,
    group: Uuid,
    arrived: u32,
    newest: &mut HashMap<Uuid, i64>,
) {
    let history = match jace::group_history(account, group, None).await {
        Ok(history) => history,
        Err(err) => {
            tracing::debug!("[jace] could not read new messages in group {group}: {err}");
            return;
        }
    };
    let theirs: Vec<_> = history
        .into_iter()
        .filter(|message| message.sender_id() != account.id)
        .collect();
    let fresh: Vec<_> = match newest.get(&group) {
        Some(seen) => theirs.into_iter().filter(|m| m.id > *seen).collect(),
        None => {
            let skip = theirs.len().saturating_sub(arrived as usize);
            theirs.into_iter().skip(skip).collect()
        }
    };
    let group_id = jace::group_chat_id(group);
    for message in fresh {
        newest.insert(group, message.id.max(newest.get(&group).copied().unwrap_or(0)));
        client.events.chat(ChatEvent::MessageReceived {
            account: account.id,
            group_id,
            message_id: message.id,
            sender: message.sender_id(),
            content: message.body,
            invite_id: None,
            invite_status: None,
        });
    }
}

/// Puts messages that arrived since the last look on the bus.
async fn new_messages(
    client: &PlusClient,
    account: &MinecraftAccount,
    player: Uuid,
    arrived: u32,
    newest: &mut HashMap<Uuid, i64>,
) {
    let history = match jace::history(account, player, None).await {
        Ok(history) => history,
        Err(err) => {
            tracing::debug!("[jace] could not read new messages from {player}: {err}");
            return;
        }
    };
    let theirs: Vec<_> = history
        .into_iter()
        .filter(|message| message.sender_id() != account.id)
        .collect();
    let fresh: Vec<_> = match newest.get(&player) {
        Some(seen) => theirs.into_iter().filter(|m| m.id > *seen).collect(),
        None => {
            let skip = theirs.len().saturating_sub(arrived as usize);
            theirs.into_iter().skip(skip).collect()
        }
    };
    let group_id = jace::chat_id(player);
    for message in fresh {
        newest.insert(player, message.id.max(newest.get(&player).copied().unwrap_or(0)));
        client.events.chat(ChatEvent::MessageReceived {
            account: account.id,
            group_id,
            message_id: message.id,
            sender: message.sender_id(),
            content: message.body,
            invite_id: None,
            invite_status: None,
        });
    }
}

/// Who has more unread messages than last time, and how many more.
fn unread_growth(previous: &Roster, now: &Roster) -> Vec<(Uuid, u32)> {
    let before: HashMap<Uuid, u32> = previous.chats().map(|p| (p.id, p.unread)).collect();
    now.chats()
        .filter_map(|person| {
            let was = before.get(&person.id).copied().unwrap_or(0);
            // Read messages make the count go down: that is not new mail
            let more = person.unread.checked_sub(was).filter(|n| *n > 0)?;
            Some((person.id, more))
        })
        .collect()
}

/// Presence, friend request and friend list changes between two looks.
fn roster_changes(previous: Option<&Roster>, now: &Roster, account: Uuid) -> Vec<ChatEvent> {
    let mut events = Vec::new();
    let Some(previous) = previous else {
        for friend in now.friends.iter().filter(|f| f.online) {
            events.push(ChatEvent::PresenceChanged {
                player: friend.id,
                online: true,
            });
        }
        return events;
    };

    let was_online: HashMap<Uuid, bool> =
        previous.friends.iter().map(|f| (f.id, f.online)).collect();
    for friend in &now.friends {
        if was_online.get(&friend.id).copied().unwrap_or(false) != friend.online {
            events.push(ChatEvent::PresenceChanged {
                player: friend.id,
                online: friend.online,
            });
        }
    }

    let asked_before: HashSet<Uuid> = previous.incoming.iter().map(|p| p.id).collect();
    for request in now.incoming.iter().filter(|p| !asked_before.contains(&p.id)) {
        events.push(ChatEvent::FriendRequestReceived {
            account,
            sender: request.id,
        });
    }

    let ids = |people: &[jace::Profile]| people.iter().map(|p| p.id).collect::<HashSet<_>>();
    if ids(&previous.friends) != ids(&now.friends)
        || ids(&previous.outgoing) != ids(&now.outgoing)
        || ids(&previous.incoming) != ids(&now.incoming)
    {
        events.push(ChatEvent::RosterChanged);
    }
    events
}

pub(crate) async fn current_account(
    auth: &oneclient_auth::AuthService,
) -> Result<Option<MinecraftAccount>, PlusError> {
    if !social_allowed() {
        return Ok(None);
    }

    let Some(account) = auth.default_account_for_launch().await? else {
        return Ok(None);
    };

    Ok(usable(&account, social_allowed()).then_some(account))
}

fn next_delay(outcome: &Outcome, delay: Duration) -> Duration {
    match outcome {
        Outcome::Restart | Outcome::Connected | Outcome::NoAccount => RETRY_DELAY,
        Outcome::Failed => (delay * 2).min(MAX_RETRY_DELAY),
    }
}

pub(crate) fn usable(account: &MinecraftAccount, allowed: bool) -> bool {
    allowed
        && account.is_microsoft()
        && !account.needs_sign_in()
        && !account.access_token.is_empty()
}

async fn account_changed(auth: &oneclient_auth::AuthService, id: Uuid) -> bool {
    match auth.default_account().await {
        Ok(Some(account)) => account.id != id || account.needs_sign_in(),
        Ok(None) => true,
        Err(_) => false,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::jace::Profile;

    fn person(id: u128, online: bool, unread: u32) -> Profile {
        Profile {
            id: Uuid::from_u128(id),
            name: format!("p{id}"),
            online,
            unread,
        }
    }

    #[test]
    fn the_first_look_only_reports_who_is_online() {
        let now = Roster {
            friends: vec![person(1, true, 3), person(2, false, 0)],
            incoming: vec![person(3, false, 0)],
            ..Roster::default()
        };
        let events = roster_changes(None, &now, Uuid::nil());
        assert_eq!(events.len(), 1);
        assert!(matches!(events[0], ChatEvent::PresenceChanged { online: true, .. }));
    }

    #[test]
    fn changes_between_looks_become_events() {
        let before = Roster {
            friends: vec![person(1, true, 0), person(2, false, 0)],
            ..Roster::default()
        };
        let now = Roster {
            friends: vec![person(1, false, 0), person(2, false, 0), person(4, true, 0)],
            incoming: vec![person(3, false, 0)],
            ..Roster::default()
        };
        let events = roster_changes(Some(&before), &now, Uuid::nil());
        let presence = events
            .iter()
            .filter(|e| matches!(e, ChatEvent::PresenceChanged { .. }))
            .count();
        assert_eq!(presence, 2);
        assert!(events.iter().any(|e| matches!(e, ChatEvent::FriendRequestReceived { sender, .. } if *sender == Uuid::from_u128(3))));
        assert!(events.iter().any(|e| matches!(e, ChatEvent::RosterChanged)));
    }

    #[test]
    fn nothing_changed_means_no_events() {
        let roster = Roster {
            friends: vec![person(1, true, 0)],
            ..Roster::default()
        };
        assert!(roster_changes(Some(&roster), &roster, Uuid::nil()).is_empty());
    }

    fn group(id: u128, name: &str, unread: u32) -> jace::Group {
        jace::Group {
            id: Uuid::from_u128(id),
            name: name.to_string(),
            members: vec![Uuid::from_u128(1), Uuid::from_u128(2)],
            unread,
            last_message_at: None,
        }
    }

    #[test]
    fn group_renames_and_new_groups_become_events() {
        let before = vec![group(10, "Builders", 0)];
        let now = vec![group(10, "Base builders", 0), group(11, "New", 0)];
        let events = group_changes(&before, &now);
        assert!(events.iter().any(|e| matches!(e, ChatEvent::GroupRenamed { name, .. } if name == "Base builders")));
        assert!(events.iter().any(|e| matches!(e, ChatEvent::RosterChanged)));
        assert!(group_changes(&now, &now).is_empty());
    }

    #[test]
    fn only_growing_group_unread_counts_mean_new_messages() {
        let before = vec![group(10, "a", 2), group(11, "b", 5)];
        let now = vec![group(10, "a", 4), group(11, "b", 0)];
        assert_eq!(group_growth(&before, &now), vec![(Uuid::from_u128(10), 2)]);
    }

    #[test]
    fn only_growing_unread_counts_mean_new_messages() {
        let before = Roster {
            jace: Some(person(9, true, 1)),
            friends: vec![person(1, true, 2), person(2, true, 5)],
            ..Roster::default()
        };
        let now = Roster {
            jace: Some(person(9, true, 1)),
            friends: vec![person(1, true, 4), person(2, true, 0)],
            others: vec![person(7, false, 1)],
            ..Roster::default()
        };
        let mut growth = unread_growth(&before, &now);
        growth.sort();
        assert_eq!(
            growth,
            vec![(Uuid::from_u128(1), 2), (Uuid::from_u128(7), 1)]
        );
    }
}
