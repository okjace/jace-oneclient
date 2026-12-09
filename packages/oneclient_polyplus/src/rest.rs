//! The chat screens' calls, answered by Jace Social (see `jace.rs`): friends, direct
//! messages, group chats and presence. Game invites and "special chat" were Poly+
//! features Jace Social doesn't have, so those stay empty.

use chrono::Utc;
use reqwest::Method;
use uuid::Uuid;

use oneclient_auth::MinecraftAccount;

use crate::jace::{self, Chat, Group, Profile, RawGroupMessage, RawMessage};
use crate::models::{
    BlockedPlayer, CursorPage, Friend, FriendRequest, GroupKind, GroupMessage, GroupSummary,
    IncomingSessionInvite, PlayerStatus, RelationshipKind, ResolvedPlayer, SpecialChatStatus,
};
use crate::{PlusClient, PlusError, session};

fn summary(profile: &Profile) -> GroupSummary {
    GroupSummary {
        id: jace::chat_id(profile.id),
        kind: GroupKind::Dm,
        name: None,
        members: vec![profile.id],
        last_message: None,
        unread: profile.unread > 0,
        special: false,
        awaiting_reply: false,
    }
}

fn group_summary(group: &Group) -> GroupSummary {
    GroupSummary {
        id: jace::group_chat_id(group.id),
        kind: GroupKind::Group,
        name: Some(group.name.clone()),
        members: group.members.clone(),
        last_message: None,
        unread: group.unread > 0,
        special: false,
        awaiting_reply: false,
    }
}

fn group_message(raw: RawGroupMessage) -> GroupMessage {
    GroupMessage {
        id: raw.id,
        sender: raw.sender_id(),
        content: raw.body,
        sent_at: raw.created_at,
        edited_at: raw.edited_at,
        session_invite: None,
    }
}

fn group_path(group: Uuid) -> String {
    format!("/api/v1/groups/{group}")
}

fn message(raw: RawMessage) -> GroupMessage {
    GroupMessage {
        id: raw.id,
        sender: raw.sender_id(),
        content: raw.body,
        sent_at: raw.created_at,
        edited_at: raw.edited_at,
        session_invite: None,
    }
}

impl PlusClient {
    /// Every conversation at once (Jace Social doesn't page them): unread first, then
    /// people who are online, then by name. The Jace bot stays on top.
    pub async fn groups_page(
        &self,
        _cursor: Option<&str>,
        _limit: u64,
    ) -> Result<CursorPage<GroupSummary>, PlusError> {
        let account = self.account().await?;
        let (roster, groups) = tokio::join!(jace::roster(&account), jace::groups(&account));
        let roster = roster?;
        // Group chats are newer than Jace OneClient's first Jace Social version; a server
        // without them still gives the direct messages
        let groups = groups.unwrap_or_else(|err| {
            tracing::debug!("[jace] no group chats: {err}");
            Vec::new()
        });
        let mut people: Vec<&Profile> = roster.friends.iter().chain(roster.others.iter()).collect();
        people.sort_by(|a, b| {
            (b.unread > 0)
                .cmp(&(a.unread > 0))
                .then(b.online.cmp(&a.online))
                .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
        });
        let mut items: Vec<GroupSummary> = roster.jace.iter().map(summary).collect();
        items.extend(groups.iter().filter(|g| g.unread > 0).map(group_summary));
        items.extend(people.iter().filter(|p| p.unread > 0).map(|p| summary(p)));
        items.extend(groups.iter().filter(|g| g.unread == 0).map(group_summary));
        items.extend(people.iter().filter(|p| p.unread == 0).map(|p| summary(p)));
        Ok(CursorPage {
            items,
            cursor: None,
        })
    }

    pub async fn open_direct_message(&self, player: Uuid) -> Result<GroupSummary, PlusError> {
        let roster = jace::roster(&self.account().await?).await?;
        let known = roster.chats().find(|profile| profile.id == player).cloned();
        Ok(summary(&known.unwrap_or(Profile {
            id: player,
            name: String::new(),
            online: false,
            unread: 0,
        })))
    }

    /// A group chat with friends (up to 10 people including you). Jace Social names it
    /// after its members when `name` is empty.
    pub async fn create_group(
        &self,
        name: &str,
        members: &[Uuid],
    ) -> Result<GroupSummary, PlusError> {
        #[derive(serde::Deserialize)]
        struct Created {
            group: CreatedGroup,
        }
        #[derive(serde::Deserialize)]
        struct CreatedGroup {
            id: Uuid,
            name: String,
        }
        let account = self.account().await?;
        let body = serde_json::json!({
            "name": name.trim(),
            "members": members.iter().map(|m| m.simple().to_string()).collect::<Vec<_>>(),
        });
        let created: Created =
            jace::json(&account, Method::POST, "/api/v1/groups", Some(&body)).await?;
        let mut everyone = vec![account.id];
        everyone.extend(members.iter().copied().filter(|m| *m != account.id));
        Ok(group_summary(&Group {
            id: created.group.id,
            name: created.group.name,
            members: everyone,
            unread: 0,
            last_message_at: None,
        }))
    }

    pub async fn rename_group(&self, group_id: i32, name: &str) -> Result<(), PlusError> {
        let group = self.group(group_id)?;
        let body = serde_json::json!({ "name": name.trim() });
        jace::send(&self.account().await?, Method::PATCH, &group_path(group), Some(&body)).await?;
        Ok(())
    }

    pub async fn add_member(&self, group_id: i32, player: Uuid) -> Result<(), PlusError> {
        let group = self.group(group_id)?;
        let body = serde_json::json!({ "uuid": player.simple().to_string() });
        let path = format!("{}/members", group_path(group));
        jace::send(&self.account().await?, Method::POST, &path, Some(&body)).await?;
        Ok(())
    }

    /// Your own ID leaves the group; the owner can remove anyone else.
    pub async fn remove_member(&self, group_id: i32, player: Uuid) -> Result<(), PlusError> {
        let group = self.group(group_id)?;
        let path = format!("{}/members?uuid={}", group_path(group), player.simple());
        jace::send(&self.account().await?, Method::DELETE, &path, None).await?;
        Ok(())
    }

    fn group(&self, group_id: i32) -> Result<Uuid, PlusError> {
        match jace::chat_for(group_id)? {
            Chat::Group(group) => Ok(group),
            Chat::Player(_) => Err(PlusError::Rejected {
                code: "not_a_group".to_string(),
                message: "That's a direct message, not a group chat.".to_string(),
            }),
        }
    }

    pub async fn messages(
        &self,
        group_id: i32,
        before: Option<i64>,
        _limit: Option<u64>,
    ) -> Result<Vec<GroupMessage>, PlusError> {
        let account = self.account().await?;
        Ok(match jace::chat_for(group_id)? {
            Chat::Player(player) => jace::history(&account, player, before)
                .await?
                .into_iter()
                .map(message)
                .collect(),
            Chat::Group(group) => jace::group_history(&account, group, before)
                .await?
                .into_iter()
                .map(group_message)
                .collect(),
        })
    }

    pub async fn send_message(
        &self,
        group_id: i32,
        content: &str,
        _idempotency_key: Uuid,
    ) -> Result<GroupMessage, PlusError> {
        #[derive(serde::Deserialize)]
        struct Sent {
            message: RawMessage,
        }
        #[derive(serde::Deserialize)]
        struct SentToGroup {
            message: RawGroupMessage,
        }
        let account = self.account().await?;
        match jace::chat_for(group_id)? {
            Chat::Player(player) => {
                let body =
                    serde_json::json!({ "to": player.simple().to_string(), "body": content });
                let sent: Sent =
                    jace::json(&account, Method::POST, "/api/v1/messages", Some(&body)).await?;
                Ok(message(sent.message))
            }
            Chat::Group(group) => {
                let body = serde_json::json!({ "body": content });
                let path = format!("/api/v1/channels/{group}/messages");
                let sent: SentToGroup =
                    jace::json(&account, Method::POST, &path, Some(&body)).await?;
                Ok(group_message(sent.message))
            }
        }
    }

    pub async fn edit_message(
        &self,
        group_id: i32,
        message_id: i64,
        content: &str,
    ) -> Result<GroupMessage, PlusError> {
        let account = self.account().await?;
        let body = serde_json::json!({ "body": content });
        jace::send(
            &account,
            Method::PATCH,
            &message_path(group_id, message_id)?,
            Some(&body),
        )
        .await?;
        let now = Utc::now().fixed_offset();
        Ok(GroupMessage {
            id: message_id,
            sender: account.id,
            content: content.to_string(),
            sent_at: now,
            edited_at: Some(now),
            session_invite: None,
        })
    }

    pub async fn delete_message(&self, group_id: i32, message_id: i64) -> Result<(), PlusError> {
        jace::send(
            &self.account().await?,
            Method::DELETE,
            &message_path(group_id, message_id)?,
            None,
        )
        .await?;
        Ok(())
    }

    pub async fn mark_read(&self, group_id: i32, _message_id: i64) -> Result<(), PlusError> {
        let account = self.account().await?;
        match jace::chat_for(group_id)? {
            Chat::Player(player) => {
                let body = serde_json::json!({ "with": player.simple().to_string() });
                jace::send(&account, Method::POST, "/api/v1/messages/read", Some(&body)).await?;
            }
            Chat::Group(group) => {
                let path = format!("/api/v1/channels/{group}/read");
                jace::send(&account, Method::POST, &path, Some(&serde_json::json!({}))).await?;
            }
        }
        Ok(())
    }

    pub async fn friends(&self) -> Result<Vec<Friend>, PlusError> {
        let roster = jace::roster(&self.account().await?).await?;
        let now = Utc::now().fixed_offset();
        Ok(roster
            .friends
            .iter()
            .map(|friend| Friend {
                player: friend.id,
                kind: RelationshipKind::Friend,
                since: now,
                online: friend.online,
            })
            .collect())
    }

    pub async fn remove_friend(&self, player: Uuid) -> Result<(), PlusError> {
        self.drop_relation(player).await
    }

    pub async fn incoming_requests(&self) -> Result<Vec<FriendRequest>, PlusError> {
        let roster = jace::roster(&self.account().await?).await?;
        Ok(requests(&roster.incoming))
    }

    pub async fn outgoing_requests(&self) -> Result<Vec<FriendRequest>, PlusError> {
        let roster = jace::roster(&self.account().await?).await?;
        Ok(requests(&roster.outgoing))
    }

    /// Jace Social takes a Minecraft name (#name) even for players who haven't used it yet,
    /// so a known name is sent rather than the ID.
    pub async fn send_friend_request(
        &self,
        player: Uuid,
    ) -> Result<Option<FriendRequest>, PlusError> {
        let account = self.account().await?;
        let name = match jace::known_name_for(player) {
            Some(name) => Some(name),
            None => jace::minecraft_name(player).await,
        };
        let body = match name {
            Some(name) => serde_json::json!({ "name": format!("#{name}") }),
            None => serde_json::json!({ "uuid": player.simple().to_string() }),
        };
        jace::send(&account, Method::POST, "/api/v1/friends", Some(&body)).await?;
        Ok(Some(FriendRequest {
            id: jace::chat_id(player),
            player,
            created_at: Utc::now().fixed_offset(),
        }))
    }

    pub async fn accept_request(&self, request_id: i32) -> Result<(), PlusError> {
        self.respond(request_id, true).await
    }

    pub async fn decline_request(&self, request_id: i32) -> Result<(), PlusError> {
        self.respond(request_id, false).await
    }

    /// Game invites ran through the Poly+ mod; Jace Social has none.
    pub async fn incoming_session_invites(&self) -> Result<Vec<IncomingSessionInvite>, PlusError> {
        Ok(Vec::new())
    }

    pub async fn decline_session_invite(&self, _invite_id: i32) -> Result<(), PlusError> {
        Ok(())
    }

    pub async fn cancel_request(&self, request_id: i32) -> Result<(), PlusError> {
        self.drop_relation(jace::player_for(request_id)?).await
    }

    pub async fn blocked(&self) -> Result<Vec<BlockedPlayer>, PlusError> {
        Ok(Vec::new())
    }

    pub async fn block(&self, _player: Uuid) -> Result<(), PlusError> {
        Err(PlusError::Rejected {
            code: "unsupported".to_string(),
            message: "Blocking isn't in Jace OneClient yet. Remove them as a friend, or block them in the Jace Social app.".to_string(),
        })
    }

    pub async fn unblock(&self, _player: Uuid) -> Result<(), PlusError> {
        Ok(())
    }

    pub async fn special_chat(&self) -> Result<SpecialChatStatus, PlusError> {
        Ok(SpecialChatStatus::default())
    }

    /// Jace Social shows you online while the launcher is open (see `session.rs`).
    pub async fn status(&self) -> Result<PlayerStatus, PlusError> {
        Ok(if crate::appear_offline() {
            PlayerStatus::Offline
        } else {
            PlayerStatus::Online
        })
    }

    pub async fn set_status(&self, status: PlayerStatus) -> Result<(), PlusError> {
        let online = status == PlayerStatus::Online;
        crate::set_appear_offline(!online);
        jace::report_presence(&self.account().await?, online).await
    }

    pub async fn resolve_players(&self, ids: &[Uuid]) -> Result<Vec<ResolvedPlayer>, PlusError> {
        let account = self.account().await.ok();
        let mut resolved = Vec::with_capacity(ids.len());
        for id in ids {
            let mut name = jace::name_of(*id);
            if name.is_none()
                && let Some(account) = &account
            {
                name = jace::jace_name(account, *id).await;
            }
            if name.is_none() {
                name = jace::minecraft_name(*id).await;
            }
            if let Some(username) = name {
                resolved.push(ResolvedPlayer { id: *id, username });
            }
        }
        Ok(resolved)
    }

    pub async fn lookup_username(&self, username: &str) -> Result<Option<Uuid>, PlusError> {
        jace::minecraft_id(username).await
    }

    async fn respond(&self, request_id: i32, accept: bool) -> Result<(), PlusError> {
        let player = jace::player_for(request_id)?;
        let body = serde_json::json!({ "uuid": player.simple().to_string(), "accept": accept });
        jace::send(
            &self.account().await?,
            Method::POST,
            "/api/v1/friends/respond",
            Some(&body),
        )
        .await?;
        Ok(())
    }

    async fn drop_relation(&self, player: Uuid) -> Result<(), PlusError> {
        jace::send(
            &self.account().await?,
            Method::DELETE,
            &format!("/api/v1/friends?uuid={}", player.simple()),
            None,
        )
        .await?;
        Ok(())
    }

    async fn account(&self) -> Result<MinecraftAccount, PlusError> {
        session::current_account(&self.auth)
            .await?
            .ok_or(PlusError::NoAccount)
    }
}

fn requests(people: &[Profile]) -> Vec<FriendRequest> {
    let now = Utc::now().fixed_offset();
    people
        .iter()
        .map(|person| FriendRequest {
            id: jace::chat_id(person.id),
            player: person.id,
            created_at: now,
        })
        .collect()
}

/// Direct messages and group messages are edited and deleted at different addresses.
fn message_path(group_id: i32, message_id: i64) -> Result<String, PlusError> {
    Ok(match jace::chat_for(group_id)? {
        Chat::Player(_) => format!("/api/v1/messages/direct/{message_id}"),
        Chat::Group(_) => format!("/api/v1/messages/{message_id}"),
    })
}

/// Jace Social in the browser: every chat, group and call, from any computer.
#[must_use]
pub fn web_link() -> String {
    format!("{}/app", crate::base_url().trim_end_matches('/'))
}

/// A link that starts a call with this chat on the Jace Social website: a direct call to
/// the friend, or the group chat's voice room. None for a chat the app doesn't know.
#[must_use]
pub fn call_link(group_id: i32, title: &str) -> Option<String> {
    let name = jace::urlencode(title);
    Some(match jace::chat_for(group_id).ok()? {
        // #profile opens their profile (with its Call button) on websites from before #call
        // the Jace bot answers messages, not calls
        Chat::Player(player) if player == Uuid::from_u128(0xace) => return None,
        Chat::Player(player) => {
            let id = player.simple();
            format!("{}#profile={id}&call={id}&name={name}", web_link())
        }
        Chat::Group(group) => format!("{}#join_voice={group}&server=&name={name}", web_link()),
    })
}
