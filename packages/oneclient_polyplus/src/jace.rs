//! Jace Social, the service behind Jace OneClient's friends, messages and online status.
//! It replaces Polyfrost's Poly+ backend; the rest of this crate keeps Poly+'s shapes so
//! the chat screens work unchanged.
//!
//! Signing in works like joining a Minecraft server: Jace Social hands out a one-time
//! server ID, the app tells Mojang's session server it joined it, and Jace Social asks
//! Mojang whether that is true. The Minecraft token never leaves for Jace.
//! API: <https://jace-social.vercel.app/api/v1> (`docs/api.md` in the Jace Social source).

use std::collections::HashMap;
use std::sync::{LazyLock, Mutex, PoisonError};

use chrono::{DateTime, FixedOffset};
use reqwest::{Method, StatusCode};
use serde::Deserialize;
use serde::de::DeserializeOwned;
use uuid::Uuid;

use oneclient_auth::MinecraftAccount;

use crate::{PlusError, REQUEST_TIMEOUT, api, base_url, plus_blocked};

const MOJANG_JOIN_URL: &str = "https://sessionserver.mojang.com/session/minecraft/join";

/// Jace Social sessions by Minecraft account
static SESSIONS: LazyLock<tokio::sync::Mutex<HashMap<Uuid, String>>> =
    LazyLock::new(|| tokio::sync::Mutex::new(HashMap::new()));

/// The session token for this account, signing in when there is none (or `stale` was refused).
pub(crate) async fn token(
    account: &MinecraftAccount,
    stale: Option<&str>,
) -> Result<String, PlusError> {
    let mut sessions = SESSIONS.lock().await;
    if let Some(token) = sessions.get(&account.id)
        && stale != Some(token.as_str())
    {
        return Ok(token.clone());
    }
    let token = sign_in(account).await?;
    sessions.insert(account.id, token.clone());
    Ok(token)
}

pub(crate) async fn forget(account: Uuid) {
    SESSIONS.lock().await.remove(&account);
}

async fn sign_in(account: &MinecraftAccount) -> Result<String, PlusError> {
    if plus_blocked() {
        return Err(PlusError::ConsentRequired);
    }
    if !account.is_microsoft() {
        return Err(PlusError::OfflineAccount);
    }
    let http = api::client()?;

    #[derive(Deserialize)]
    struct Start {
        server_id: String,
    }
    #[derive(Deserialize)]
    struct Finish {
        token: String,
    }

    let start = http
        .post(format!("{}/api/v1/auth/start", base_url()))
        .timeout(REQUEST_TIMEOUT)
        .send()
        .await?;
    if !start.status().is_success() {
        return Err(PlusError::LoginRejected {
            username: account.username.clone(),
            status: start.status().as_u16(),
        });
    }
    let server_id = start.json::<Start>().await?.server_id;

    let join = http
        .post(MOJANG_JOIN_URL)
        .timeout(REQUEST_TIMEOUT)
        .json(&serde_json::json!({
            "accessToken": account.access_token,
            "selectedProfile": account.id.simple().to_string(),
            "serverId": server_id,
        }))
        .send()
        .await?;
    if !join.status().is_success() {
        return Err(PlusError::JoinRejected {
            status: join.status().as_u16(),
        });
    }

    let finish = http
        .post(format!("{}/api/v1/auth/finish", base_url()))
        .timeout(REQUEST_TIMEOUT)
        .json(&serde_json::json!({ "name": account.username, "server_id": server_id }))
        .send()
        .await?;
    if !finish.status().is_success() {
        return Err(PlusError::LoginRejected {
            username: account.username.clone(),
            status: finish.status().as_u16(),
        });
    }
    tracing::info!("[jace] signed in to Jace Social as {}", account.username);
    Ok(finish.json::<Finish>().await?.token)
}

/// A signed-in request to Jace Social's API (`path` starts at /api/v1).
pub(crate) async fn send(
    account: &MinecraftAccount,
    method: Method,
    path: &str,
    body: Option<&serde_json::Value>,
) -> Result<reqwest::Response, PlusError> {
    let url = format!("{}{path}", base_url());
    let mut stale: Option<String> = None;
    loop {
        let token = token(account, stale.as_deref()).await?;
        let mut request = api::client()?
            .request(method.clone(), &url)
            .timeout(REQUEST_TIMEOUT)
            .bearer_auth(&token)
            .header("Accept", "application/json");
        if let Some(body) = body {
            request = request.json(body);
        }
        let response = request.send().await?;
        if response.status() == StatusCode::UNAUTHORIZED && stale.is_none() {
            stale = Some(token);
            continue;
        }
        if !response.status().is_success() {
            let status = response.status().as_u16();
            let text = response.text().await.unwrap_or_default();
            // Jace Social's errors are {"error": "what went wrong"}, written for people
            let message = serde_json::from_str::<serde_json::Value>(&text)
                .ok()
                .and_then(|v| v.get("error").and_then(|e| e.as_str()).map(str::to_string));
            return Err(match message {
                Some(message) if (400..500).contains(&status) && status != 401 && status != 404 => {
                    PlusError::Rejected {
                        code: status.to_string(),
                        message,
                    }
                }
                _ => PlusError::Api { status, body: text },
            });
        }
        return Ok(response);
    }
}

pub(crate) async fn json<T: DeserializeOwned>(
    account: &MinecraftAccount,
    method: Method,
    path: &str,
    body: Option<&serde_json::Value>,
) -> Result<T, PlusError> {
    Ok(send(account, method, path, body).await?.json::<T>().await?)
}

/// Jace Social writes player IDs without dashes; anything that isn't one is skipped.
fn parse_id(raw: &str) -> Option<Uuid> {
    Uuid::parse_str(raw).ok()
}

/// Someone as Jace Social shows them (`publicProfile` on the server), with what we use.
#[derive(Debug, Clone, Deserialize)]
pub(crate) struct RawProfile {
    uuid: String,
    #[serde(default)]
    name: String,
    #[serde(default)]
    online: bool,
    #[serde(default)]
    minecraft_name: Option<String>,
    #[serde(default)]
    unread: u32,
    #[serde(default)]
    deleted: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct Profile {
    pub id: Uuid,
    pub name: String,
    pub online: bool,
    pub unread: u32,
}

impl RawProfile {
    fn into_profile(self) -> Option<Profile> {
        let id = parse_id(&self.uuid)?;
        let name = self
            .minecraft_name
            .filter(|name| !name.is_empty())
            .unwrap_or(self.name);
        remember_name(id, &name);
        (!self.deleted).then_some(Profile {
            id,
            name,
            online: self.online,
            unread: self.unread,
        })
    }
}

/// GET /api/v1/friends
#[derive(Debug, Default, Deserialize)]
struct RawRoster {
    #[serde(default)]
    jace: Option<RawProfile>,
    #[serde(default)]
    friends: Vec<RawProfile>,
    #[serde(default)]
    others: Vec<RawProfile>,
    #[serde(default)]
    incoming: Vec<RawProfile>,
    #[serde(default)]
    outgoing: Vec<RawProfile>,
}

/// Everyone the player knows on Jace Social, in one request.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub(crate) struct Roster {
    /// The official Jace bot, which anyone can message
    pub jace: Option<Profile>,
    pub friends: Vec<Profile>,
    /// People with a chat who aren't friends
    pub others: Vec<Profile>,
    pub incoming: Vec<Profile>,
    pub outgoing: Vec<Profile>,
}

fn profiles(raw: Vec<RawProfile>) -> Vec<Profile> {
    raw.into_iter().filter_map(RawProfile::into_profile).collect()
}

pub(crate) async fn roster(account: &MinecraftAccount) -> Result<Roster, PlusError> {
    let raw: RawRoster = json(account, Method::GET, "/api/v1/friends", None).await?;
    Ok(Roster {
        jace: raw.jace.and_then(RawProfile::into_profile),
        friends: profiles(raw.friends),
        others: profiles(raw.others),
        incoming: profiles(raw.incoming),
        outgoing: profiles(raw.outgoing),
    })
}

impl Roster {
    /// Everyone there is a chat with: the Jace bot, friends, then others.
    pub fn chats(&self) -> impl Iterator<Item = &Profile> {
        self.jace
            .iter()
            .chain(self.friends.iter())
            .chain(self.others.iter())
    }
}

/// A direct message (DM_COLUMNS on the server)
#[derive(Debug, Clone, Deserialize)]
pub(crate) struct RawMessage {
    pub id: i64,
    pub sender: String,
    pub body: String,
    pub created_at: DateTime<FixedOffset>,
    #[serde(default)]
    pub edited_at: Option<DateTime<FixedOffset>>,
}

impl RawMessage {
    pub fn sender_id(&self) -> Uuid {
        parse_id(&self.sender).unwrap_or_default()
    }
}

#[derive(Debug, Deserialize)]
struct History {
    #[serde(default)]
    messages: Vec<RawMessage>,
}

/// The newest 50 messages with `player` before `before`, oldest first.
pub(crate) async fn history(
    account: &MinecraftAccount,
    player: Uuid,
    before: Option<i64>,
) -> Result<Vec<RawMessage>, PlusError> {
    let mut path = format!("/api/v1/messages?with={}", player.simple());
    if let Some(before) = before {
        path.push_str(&format!("&before={before}"));
    }
    Ok(json::<History>(account, Method::GET, &path, None).await?.messages)
}

/// Jace Social's conversations are one-to-one, each keyed by the other player. The chat
/// screens key conversations by a number, so each player gets one for as long as the app
/// runs. Friend requests use the same number.
#[derive(Default)]
struct Registry {
    ids: HashMap<Uuid, i32>,
    players: HashMap<i32, Uuid>,
    names: HashMap<Uuid, String>,
    by_name: HashMap<String, Uuid>,
}

static REGISTRY: LazyLock<Mutex<Registry>> = LazyLock::new(|| Mutex::new(Registry::default()));

fn registry() -> std::sync::MutexGuard<'static, Registry> {
    REGISTRY.lock().unwrap_or_else(PoisonError::into_inner)
}

pub(crate) fn chat_id(player: Uuid) -> i32 {
    let mut registry = registry();
    if let Some(id) = registry.ids.get(&player) {
        return *id;
    }
    let id = i32::try_from(registry.ids.len()).unwrap_or(i32::MAX - 1) + 1;
    registry.ids.insert(player, id);
    registry.players.insert(id, player);
    id
}

pub(crate) fn player_for(chat_id: i32) -> Result<Uuid, PlusError> {
    registry()
        .players
        .get(&chat_id)
        .copied()
        .ok_or_else(|| PlusError::Rejected {
            code: "not_found".to_string(),
            message: "That conversation isn't open any more. Refresh and try again.".to_string(),
        })
}

pub(crate) fn remember_name(player: Uuid, name: &str) {
    if name.is_empty() {
        return;
    }
    let mut registry = registry();
    registry.names.insert(player, name.to_string());
    registry.by_name.insert(name.to_ascii_lowercase(), player);
}

pub(crate) fn name_of(player: Uuid) -> Option<String> {
    registry().names.get(&player).cloned()
}

pub(crate) fn known_name_for(player: Uuid) -> Option<String> {
    let registry = registry();
    registry
        .by_name
        .iter()
        .find(|(_, id)| **id == player)
        .map(|(name, _)| name.clone())
}

/// A Minecraft player's ID from Mojang, or None when nobody has that name.
pub(crate) async fn minecraft_id(name: &str) -> Result<Option<Uuid>, PlusError> {
    if let Some(id) = registry().by_name.get(&name.to_ascii_lowercase()) {
        return Ok(Some(*id));
    }
    #[derive(Deserialize)]
    struct Found {
        id: String,
        name: String,
    }
    let response = api::client()?
        .get(format!(
            "https://api.mojang.com/users/profiles/minecraft/{}",
            urlencode(name)
        ))
        .timeout(REQUEST_TIMEOUT)
        .send()
        .await?;
    if matches!(response.status(), StatusCode::NOT_FOUND | StatusCode::NO_CONTENT) {
        return Ok(None);
    }
    if !response.status().is_success() {
        return Err(PlusError::Api {
            status: response.status().as_u16(),
            body: String::new(),
        });
    }
    let found = response.json::<Found>().await?;
    let id = parse_id(&found.id);
    if let Some(id) = id {
        remember_name(id, &found.name);
    }
    Ok(id)
}

/// A Minecraft player's name from Mojang.
pub(crate) async fn minecraft_name(player: Uuid) -> Option<String> {
    #[derive(Deserialize)]
    struct Found {
        name: String,
    }
    let response = api::client()
        .ok()?
        .get(format!(
            "https://sessionserver.mojang.com/session/minecraft/profile/{}",
            player.simple()
        ))
        .timeout(REQUEST_TIMEOUT)
        .send()
        .await
        .ok()?;
    if !response.status().is_success() {
        return None;
    }
    let name = response.json::<Found>().await.ok()?.name;
    remember_name(player, &name);
    Some(name)
}

fn urlencode(text: &str) -> String {
    url::form_urlencoded::byte_serialize(text.as_bytes()).collect()
}

/// POST /api/v1/presence: shows friends the launcher is open (or `None`: offline).
pub(crate) async fn report_presence(
    account: &MinecraftAccount,
    online: bool,
) -> Result<(), PlusError> {
    let activity = if online {
        serde_json::json!({ "type": "launcher", "app": "Jace OneClient" })
    } else {
        serde_json::Value::Null
    };
    send(
        account,
        Method::POST,
        "/api/v1/presence",
        Some(&serde_json::json!({ "activity": activity })),
    )
    .await?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_roster_reads_jace_socials_shape_and_skips_what_it_cannot_use() {
        let raw: RawRoster = serde_json::from_str(
            r#"{
                "jace": {"uuid":"00000000000000000000000000000ace","name":"Jace","online":true,"unread":2},
                "friends": [
                    {"uuid":"069a79f444e94726a5befca90e38aaf5","name":"Notch","online":false,"minecraft_name":"Notch","unread":0,"activity":null},
                    {"uuid":"not-a-player","name":"broken"},
                    {"uuid":"853c80ef3c3749fdaa49938b674adae6","name":"Deleted account","deleted":true}
                ],
                "others": [],
                "incoming": [{"uuid":"61699b2ed3274a019f1e0ea8c3f06bc6","name":"Dinnerbone","minecraft_name":"Dinnerbone"}],
                "outgoing": []
            }"#,
        )
        .expect("the roster parses");
        assert_eq!(raw.friends.len(), 3);
        let roster = Roster {
            jace: raw.jace.and_then(RawProfile::into_profile),
            friends: profiles(raw.friends),
            others: profiles(raw.others),
            incoming: profiles(raw.incoming),
            outgoing: profiles(raw.outgoing),
        };
        assert_eq!(roster.jace.as_ref().map(|p| p.unread), Some(2));
        assert_eq!(roster.friends.len(), 1);
        assert_eq!(roster.friends[0].name, "Notch");
        assert_eq!(roster.incoming[0].name, "Dinnerbone");
        assert_eq!(roster.chats().count(), 2);
    }

    #[test]
    fn messages_read_supabase_timestamps() {
        let history: History = serde_json::from_str(
            r#"{"messages":[{"id":41,"sender":"069a79f444e94726a5befca90e38aaf5","recipient":"00000000000000000000000000000ace","body":"hi","created_at":"2026-12-08T22:55:23.123456+00:00","read_at":null,"edited_at":null,"reactions":[]}],"replies":{}}"#,
        )
        .expect("history parses");
        assert_eq!(history.messages[0].id, 41);
        assert_eq!(
            history.messages[0].sender_id(),
            Uuid::parse_str("069a79f444e94726a5befca90e38aaf5").unwrap()
        );
    }

    #[test]
    fn each_player_keeps_one_chat_id() {
        let a = Uuid::from_u128(0xa11ce);
        let b = Uuid::from_u128(0xb0b);
        let first = chat_id(a);
        assert_eq!(chat_id(a), first);
        assert_ne!(chat_id(b), first);
        assert_eq!(player_for(first).unwrap(), a);
        assert!(player_for(-5).is_err());
    }
}
