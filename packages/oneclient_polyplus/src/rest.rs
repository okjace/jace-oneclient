//! What the chat screens call. Poly+ (Polyfrost's service, as in OneClient) is always
//! there; Jace Social joins it when the player turns it on. Lists are combined, and
//! anything about one chat or request goes to the service it came from: Jace Social's
//! chats have their own numbers (`jace::chat_for`), everything else is Poly+'s.

use uuid::Uuid;

use crate::jace;
use crate::models::{
    BlockedPlayer, CursorPage, Friend, FriendRequest, GroupMessage, GroupSummary,
    IncomingSessionInvite, PlayerStatus, ResolvedPlayer, SpecialChatStatus,
};
use crate::{PlusClient, PlusError, jace_blocked};

/// Which service a chat or friend request number belongs to.
fn is_jace(id: i32) -> bool {
    jace::chat_for(id).is_ok()
}

/// Jace Social is on (and allowed) for this list.
fn jace_on() -> bool {
    !jace_blocked()
}

/// A Jace Social failure shouldn't hide the Poly+ part of a list.
fn or_empty<T: Default>(what: &str, result: Result<T, PlusError>) -> T {
    result.unwrap_or_else(|err| {
        tracing::debug!("[jace] {what}: {err}");
        T::default()
    })
}

/// Friends on both services appear once.
fn merge_friends(mut poly: Vec<Friend>, jace: Vec<Friend>) -> Vec<Friend> {
    for friend in jace {
        if !poly.iter().any(|f| f.player == friend.player) {
            poly.push(friend);
        }
    }
    poly
}

impl PlusClient {
    /// Conversations, one page at a time. Jace Social's (when on) come first on the first
    /// page; later pages are Poly+'s.
    pub async fn groups_page(
        &self,
        cursor: Option<&str>,
        limit: u64,
    ) -> Result<CursorPage<GroupSummary>, PlusError> {
        if !jace_on() || cursor.is_some() {
            return self.poly_groups_page(cursor, limit).await;
        }
        let (poly, jace) = tokio::join!(
            self.poly_groups_page(cursor, limit),
            self.jace_groups_page(None, limit)
        );
        let jace = or_empty("chats", jace.map(|page| page.items));
        let mut page = match poly {
            Ok(page) => page,
            // Poly+ down or declined: Jace Social's chats still show
            Err(err) if !jace.is_empty() => {
                tracing::debug!("[plus] chats: {err}");
                CursorPage {
                    items: Vec::new(),
                    cursor: None,
                }
            }
            Err(err) => return Err(err),
        };
        let mut items = jace;
        items.append(&mut page.items);
        page.items = items;
        Ok(page)
    }

    /// A direct message opens on Poly+, or on Jace Social for someone who is only a
    /// Jace Social friend.
    pub async fn open_direct_message(&self, player: Uuid) -> Result<GroupSummary, PlusError> {
        if jace_on() && self.jace_only_friend(player).await {
            return self.jace_open_direct_message(player).await;
        }
        self.poly_open_direct_message(player).await
    }

    /// New group chats go to Poly+, unless every member is a Jace Social friend only.
    pub async fn create_group(
        &self,
        name: &str,
        members: &[Uuid],
    ) -> Result<GroupSummary, PlusError> {
        if jace_on() && !members.is_empty() {
            let mut all_jace = true;
            for member in members {
                if !self.jace_only_friend(*member).await {
                    all_jace = false;
                    break;
                }
            }
            if all_jace {
                return self.jace_create_group(name, members).await;
            }
        }
        self.poly_create_group(name, members).await
    }

    pub async fn rename_group(&self, group_id: i32, name: &str) -> Result<(), PlusError> {
        if is_jace(group_id) {
            self.jace_rename_group(group_id, name).await
        } else {
            self.poly_rename_group(group_id, name).await
        }
    }

    pub async fn add_member(&self, group_id: i32, player: Uuid) -> Result<(), PlusError> {
        if is_jace(group_id) {
            self.jace_add_member(group_id, player).await
        } else {
            self.poly_add_member(group_id, player).await
        }
    }

    pub async fn remove_member(&self, group_id: i32, player: Uuid) -> Result<(), PlusError> {
        if is_jace(group_id) {
            self.jace_remove_member(group_id, player).await
        } else {
            self.poly_remove_member(group_id, player).await
        }
    }

    pub async fn messages(
        &self,
        group_id: i32,
        before: Option<i64>,
        limit: Option<u64>,
    ) -> Result<Vec<GroupMessage>, PlusError> {
        if is_jace(group_id) {
            self.jace_messages(group_id, before, limit).await
        } else {
            self.poly_messages(group_id, before, limit).await
        }
    }

    pub async fn send_message(
        &self,
        group_id: i32,
        content: &str,
        idempotency_key: Uuid,
    ) -> Result<GroupMessage, PlusError> {
        if is_jace(group_id) {
            self.jace_send_message(group_id, content, idempotency_key).await
        } else {
            self.poly_send_message(group_id, content, idempotency_key).await
        }
    }

    pub async fn edit_message(
        &self,
        group_id: i32,
        message_id: i64,
        content: &str,
    ) -> Result<GroupMessage, PlusError> {
        if is_jace(group_id) {
            self.jace_edit_message(group_id, message_id, content).await
        } else {
            self.poly_edit_message(group_id, message_id, content).await
        }
    }

    pub async fn delete_message(&self, group_id: i32, message_id: i64) -> Result<(), PlusError> {
        if is_jace(group_id) {
            self.jace_delete_message(group_id, message_id).await
        } else {
            self.poly_delete_message(group_id, message_id).await
        }
    }

    pub async fn mark_read(&self, group_id: i32, message_id: i64) -> Result<(), PlusError> {
        if is_jace(group_id) {
            self.jace_mark_read(group_id, message_id).await
        } else {
            self.poly_mark_read(group_id, message_id).await
        }
    }

    pub async fn friends(&self) -> Result<Vec<Friend>, PlusError> {
        if !jace_on() {
            return self.poly_friends().await;
        }
        let (poly, jace) = tokio::join!(self.poly_friends(), self.jace_friends());
        let jace = or_empty("friends", jace);
        match poly {
            Ok(poly) => Ok(merge_friends(poly, jace)),
            Err(err) if !jace.is_empty() => {
                tracing::debug!("[plus] friends: {err}");
                Ok(jace)
            }
            Err(err) => Err(err),
        }
    }

    /// Removes them on both services.
    pub async fn remove_friend(&self, player: Uuid) -> Result<(), PlusError> {
        let poly = self.poly_remove_friend(player).await;
        if jace_on() && self.is_jace_friend(player).await {
            let jace = self.jace_remove_friend(player).await;
            return poly.or(jace);
        }
        poly
    }

    pub async fn incoming_requests(&self) -> Result<Vec<FriendRequest>, PlusError> {
        let mut requests = self.poly_incoming_requests().await?;
        if jace_on() {
            requests.extend(or_empty("requests", self.jace_incoming_requests().await));
        }
        Ok(requests)
    }

    pub async fn outgoing_requests(&self) -> Result<Vec<FriendRequest>, PlusError> {
        let mut requests = self.poly_outgoing_requests().await?;
        if jace_on() {
            requests.extend(or_empty("requests", self.jace_outgoing_requests().await));
        }
        Ok(requests)
    }

    /// Friend requests go to Poly+, and to Jace Social too when it's on, so the player
    /// is found on whichever they use. It worked if either took it.
    pub async fn send_friend_request(
        &self,
        player: Uuid,
    ) -> Result<Option<FriendRequest>, PlusError> {
        let poly = self.poly_send_friend_request(player).await;
        if !jace_on() {
            return poly;
        }
        let jace = self.jace_send_friend_request(player).await;
        match (poly, jace) {
            (Ok(request), _) => Ok(request),
            (Err(_), Ok(request)) => Ok(request),
            (Err(err), Err(_)) => Err(err),
        }
    }

    pub async fn accept_request(&self, request_id: i32) -> Result<(), PlusError> {
        if is_jace(request_id) {
            self.jace_accept_request(request_id).await
        } else {
            self.poly_accept_request(request_id).await
        }
    }

    pub async fn decline_request(&self, request_id: i32) -> Result<(), PlusError> {
        if is_jace(request_id) {
            self.jace_decline_request(request_id).await
        } else {
            self.poly_decline_request(request_id).await
        }
    }

    pub async fn cancel_request(&self, request_id: i32) -> Result<(), PlusError> {
        if is_jace(request_id) {
            self.jace_cancel_request(request_id).await
        } else {
            self.poly_cancel_request(request_id).await
        }
    }

    pub async fn incoming_session_invites(&self) -> Result<Vec<IncomingSessionInvite>, PlusError> {
        self.poly_incoming_session_invites().await
    }

    pub async fn decline_session_invite(&self, invite_id: i32) -> Result<(), PlusError> {
        self.poly_decline_session_invite(invite_id).await
    }

    pub async fn blocked(&self) -> Result<Vec<BlockedPlayer>, PlusError> {
        self.poly_blocked().await
    }

    /// Blocking is Poly+'s (block on Jace Social in its own app).
    pub async fn block(&self, player: Uuid) -> Result<(), PlusError> {
        self.poly_block(player).await
    }

    pub async fn unblock(&self, player: Uuid) -> Result<(), PlusError> {
        self.poly_unblock(player).await
    }

    pub async fn special_chat(&self) -> Result<SpecialChatStatus, PlusError> {
        self.poly_special_chat().await
    }

    pub async fn status(&self) -> Result<PlayerStatus, PlusError> {
        self.poly_status().await
    }

    /// Online or appear offline, on both services.
    pub async fn set_status(&self, status: PlayerStatus) -> Result<(), PlusError> {
        // remembered even while Jace Social is off, for when it's turned on
        crate::set_appear_offline(status != PlayerStatus::Online);
        let poly = self.poly_set_status(status).await;
        if jace_on() {
            let _ = or_empty("status", self.jace_set_status(status).await);
        }
        poly
    }

    /// Names from Poly+, then Jace Social (and Mojang) for anyone it didn't know.
    pub async fn resolve_players(&self, ids: &[Uuid]) -> Result<Vec<ResolvedPlayer>, PlusError> {
        let mut resolved = match self.poly_resolve_players(ids).await {
            Ok(resolved) => resolved,
            Err(err) if jace_on() => {
                tracing::debug!("[plus] names: {err}");
                Vec::new()
            }
            Err(err) => return Err(err),
        };
        if jace_on() {
            let missing: Vec<Uuid> = ids
                .iter()
                .copied()
                .filter(|id| !resolved.iter().any(|r| r.id == *id))
                .collect();
            if !missing.is_empty() {
                resolved.extend(or_empty("names", self.jace_resolve_players(&missing).await));
            }
        }
        Ok(resolved)
    }

    pub async fn lookup_username(&self, username: &str) -> Result<Option<Uuid>, PlusError> {
        match self.poly_lookup_username(username).await {
            Ok(Some(id)) => Ok(Some(id)),
            poly if jace_on() => match self.jace_lookup_username(username).await {
                Ok(Some(id)) => Ok(Some(id)),
                _ => poly,
            },
            poly => poly,
        }
    }

    pub(crate) async fn is_jace_friend(&self, player: Uuid) -> bool {
        or_empty("friends", self.jace_friends().await)
            .iter()
            .any(|f| f.player == player)
    }

    /// A Jace Social friend who isn't a Poly+ friend.
    async fn jace_only_friend(&self, player: Uuid) -> bool {
        if !self.is_jace_friend(player).await {
            return false;
        }
        !self
            .poly_friends()
            .await
            .is_ok_and(|friends| friends.iter().any(|f| f.player == player))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::RelationshipKind;

    fn friend(id: u128) -> Friend {
        Friend {
            player: Uuid::from_u128(id),
            kind: RelationshipKind::Friend,
            since: chrono::Utc::now().fixed_offset(),
            online: false,
        }
    }

    #[test]
    fn friends_on_both_services_appear_once() {
        let merged = merge_friends(vec![friend(1), friend(2)], vec![friend(2), friend(3)]);
        let ids: Vec<u128> = merged.iter().map(|f| f.player.as_u128()).collect();
        assert_eq!(ids, vec![1, 2, 3]);
    }
}
