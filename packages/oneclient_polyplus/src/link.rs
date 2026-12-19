//! The link between the launcher and a running game: the Jace Social mod (in Poly+'s friends
//! and chats) asks here for Jace Social's friends, chats and calls. Games get
//! `-Djacelauncher.link=PORT:TOKEN`, as Jace Launcher gives its games, and every request
//! needs the `X-Jace-Token` header, so other programs on the computer can't use it. Only
//! 127.0.0.1 is listened on.
//!
//! The call routes are Jace Launcher's: GET /call, POST /call {uuid, name}, /call/answer,
//! /call/hangup, /call/mute, /voice/join {channel_id, name, server_id}, /voice/leave,
//! /voice/mute, /voice/deafen. Jace Social's lists: GET /social, GET /social/messages,
//! POST /social/send, /social/edit, /social/delete, /social/read, /social/members,
//! /social/dm, /social/call {chat} or {uuid}, and GET /social/cosmetics?players= (capes
//! people uploaded to Jace Social, for the players around you in game).

use std::sync::OnceLock;
use std::time::Duration;

use rand::Rng;
use serde_json::{Value, json};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use uuid::Uuid;

use crate::calls::{self, CallState};
use crate::models::{GroupKind, GroupMessage};
use crate::{PlusError, client, jace};

const MAX_REQUEST: usize = 256 * 1024;
const READ_TIMEOUT: Duration = Duration::from_secs(10);

static LINK: OnceLock<(u16, String)> = OnceLock::new();

/// The JVM argument that tells a game where the launcher is (None until it's listening).
#[must_use]
pub fn jvm_arg() -> Option<String> {
    LINK.get().map(|(port, token)| format!("-Djacelauncher.link={port}:{token}"))
}

/// Starts listening (from `crate::start`, on the async runtime).
pub(crate) fn start() {
    tokio::spawn(async {
        let listener = match TcpListener::bind(("127.0.0.1", 0)).await {
            Ok(listener) => listener,
            Err(err) => {
                tracing::warn!("[link] games can't reach the launcher: {err}");
                return;
            }
        };
        let Ok(address) = listener.local_addr() else { return };
        let mut bytes = [0u8; 24];
        rand::rng().fill_bytes(&mut bytes);
        let token = polyio::to_hex(&bytes);
        if LINK.set((address.port(), token.clone())).is_err() {
            return;
        }
        tracing::info!("[link] games reach the launcher on port {}", address.port());
        loop {
            let Ok((stream, peer)) = listener.accept().await else { continue };
            if !peer.ip().is_loopback() {
                continue;
            }
            let token = token.clone();
            tokio::spawn(async move {
                if let Err(err) = serve(stream, &token).await {
                    tracing::debug!("[link] {err}");
                }
            });
        }
    });
}

struct Request {
    method: String,
    path: String,
    query: Vec<(String, String)>,
    token: String,
    body: Value,
}

async fn serve(mut stream: TcpStream, token: &str) -> Result<(), String> {
    let request = tokio::time::timeout(READ_TIMEOUT, read(&mut stream))
        .await
        .map_err(|_| "the game took too long".to_string())??;
    let (code, body) = if !constant_eq(request.token.as_bytes(), token.as_bytes()) {
        (403, json!({"error": "Wrong token"}))
    } else {
        match route(&request).await {
            Ok(body) => (200, body),
            Err(Problem::NotFound) => (404, json!({"error": "Not found"})),
            Err(Problem::Bad(message)) => (400, json!({"error": message})),
        }
    };
    let body = body.to_string();
    let reason = match code {
        200 => "OK",
        400 => "Bad Request",
        403 => "Forbidden",
        _ => "Not Found",
    };
    let head = format!(
        "HTTP/1.1 {code} {reason}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        body.len()
    );
    stream.write_all(head.as_bytes()).await.map_err(|err| err.to_string())?;
    stream.write_all(body.as_bytes()).await.map_err(|err| err.to_string())?;
    let _ = stream.shutdown().await;
    Ok(())
}

fn constant_eq(a: &[u8], b: &[u8]) -> bool {
    a.len() == b.len() && a.iter().zip(b).fold(0u8, |acc, (x, y)| acc | (x ^ y)) == 0
}

async fn read(stream: &mut TcpStream) -> Result<Request, String> {
    let mut data = Vec::with_capacity(2048);
    let mut chunk = [0u8; 4096];
    let head_end = loop {
        if let Some(end) = data.windows(4).position(|w| w == b"\r\n\r\n") {
            break end;
        }
        if data.len() > MAX_REQUEST {
            return Err("request too big".into());
        }
        let read = stream.read(&mut chunk).await.map_err(|err| err.to_string())?;
        if read == 0 {
            return Err("the game closed the connection".into());
        }
        data.extend_from_slice(&chunk[..read]);
    };
    let head = String::from_utf8_lossy(&data[..head_end]).to_string();
    let mut lines = head.split("\r\n");
    let mut first = lines.next().unwrap_or_default().split(' ');
    let method = first.next().unwrap_or_default().to_string();
    let target = first.next().unwrap_or_default().to_string();
    let mut length = 0usize;
    let mut token = String::new();
    for line in lines {
        let Some((name, value)) = line.split_once(':') else { continue };
        match name.trim().to_ascii_lowercase().as_str() {
            "content-length" => length = value.trim().parse().unwrap_or(0),
            "x-jace-token" => token = value.trim().to_string(),
            _ => {}
        }
    }
    if length > MAX_REQUEST {
        return Err("request too big".into());
    }
    let mut body = data[head_end + 4..].to_vec();
    while body.len() < length {
        let read = stream.read(&mut chunk).await.map_err(|err| err.to_string())?;
        if read == 0 {
            break;
        }
        body.extend_from_slice(&chunk[..read]);
    }
    body.truncate(length);
    let body = if body.is_empty() {
        Value::Null
    } else {
        serde_json::from_slice(&body).unwrap_or(Value::Null)
    };
    let (path, query) = match target.split_once('?') {
        Some((path, query)) => (path.to_string(), parse_query(query)),
        None => (target, Vec::new()),
    };
    Ok(Request {
        method,
        path,
        query,
        token,
        body,
    })
}

fn parse_query(query: &str) -> Vec<(String, String)> {
    url::form_urlencoded::parse(query.as_bytes())
        .map(|(k, v)| (k.into_owned(), v.into_owned()))
        .collect()
}

enum Problem {
    NotFound,
    Bad(String),
}

impl From<String> for Problem {
    fn from(message: String) -> Self {
        Self::Bad(message)
    }
}

impl From<&str> for Problem {
    fn from(message: &str) -> Self {
        Self::Bad(message.to_string())
    }
}

impl From<PlusError> for Problem {
    fn from(err: PlusError) -> Self {
        Self::Bad(err.to_string())
    }
}

fn text(body: &Value, key: &str) -> String {
    match body.get(key) {
        Some(Value::String(text)) => text.clone(),
        Some(Value::Number(number)) => number.to_string(),
        _ => String::new(),
    }
}

fn number(body: &Value, key: &str) -> Option<i64> {
    match body.get(key)? {
        Value::Number(number) => number.as_i64(),
        Value::String(text) => text.parse().ok(),
        _ => None,
    }
}

fn chat_number(body: &Value) -> Result<i32, Problem> {
    number(body, "chat")
        .and_then(|id| i32::try_from(id).ok())
        .filter(|id| jace::chat_for(*id).is_ok())
        .ok_or_else(|| Problem::Bad("That chat isn't on Jace Social".into()))
}

fn player(body: &Value, key: &str) -> Result<Uuid, Problem> {
    Uuid::parse_str(text(body, key).trim()).map_err(|_| Problem::Bad("That isn't a player".into()))
}

fn ok() -> Value {
    json!({"ok": true})
}

async fn route(request: &Request) -> Result<Value, Problem> {
    let body = &request.body;
    match (request.method.as_str(), request.path.as_str()) {
        ("GET", "/call") => Ok(call_status()),
        ("POST", "/call") => {
            calls::call_now(text(body, "uuid"), text(body, "name")).await?;
            Ok(call_status())
        }
        ("POST", "/call/answer") => {
            calls::answer_now().await?;
            Ok(call_status())
        }
        ("POST", "/call/hangup") => {
            calls::hang_up_now().await?;
            Ok(call_status())
        }
        ("POST", "/call/mute" | "/voice/mute") => {
            calls::set_muted(!calls::current().muted).await?;
            Ok(call_status())
        }
        ("POST", "/voice/deafen") => {
            calls::set_deafened(!calls::current().deafened).await?;
            Ok(call_status())
        }
        ("POST", "/voice/join") => {
            calls::join_room_now(text(body, "channel_id"), text(body, "name"), text(body, "server_id")).await?;
            Ok(call_status())
        }
        ("POST", "/voice/leave") => {
            calls::leave_room_now().await?;
            Ok(call_status())
        }
        (
            "POST",
            "/call/watch" | "/call/camera" | "/call/screen" | "/voice/watch" | "/voice/camera" | "/voice/screen",
        ) => Err("Video is only on the Jace Social website for now".into()),
        ("GET", "/social") => social().await,
        ("GET", "/social/messages") => messages(request).await,
        ("GET", "/social/cosmetics") => cosmetics(request).await,
        ("POST", "/social/send") => {
            let chat = chat_number(body)?;
            let content = text(body, "content");
            if content.trim().is_empty() {
                return Err("Write something first".into());
            }
            let client = client().ok_or("Jace Social isn't running")?;
            let message = client.send_message(chat, &content, Uuid::new_v4()).await?;
            Ok(json!({"message": message_json(&message)}))
        }
        ("POST", "/social/edit") => {
            let chat = chat_number(body)?;
            let id = number(body, "id").ok_or("Which message?")?;
            let client = client().ok_or("Jace Social isn't running")?;
            let message = client.edit_message(chat, id, &text(body, "content")).await?;
            Ok(json!({"message": message_json(&message)}))
        }
        ("POST", "/social/delete") => {
            let chat = chat_number(body)?;
            let id = number(body, "id").ok_or("Which message?")?;
            client().ok_or("Jace Social isn't running")?.delete_message(chat, id).await?;
            Ok(ok())
        }
        ("POST", "/social/read") => {
            let chat = chat_number(body)?;
            let id = number(body, "id").unwrap_or(0);
            client().ok_or("Jace Social isn't running")?.mark_read(chat, id).await?;
            Ok(ok())
        }
        ("POST", "/social/members") => {
            let chat = chat_number(body)?;
            let who = player(body, "uuid")?;
            let client = client().ok_or("Jace Social isn't running")?;
            if body.get("add").and_then(Value::as_bool) == Some(false) {
                client.remove_member(chat, who).await?;
            } else {
                client.add_member(chat, who).await?;
            }
            Ok(ok())
        }
        ("POST", "/social/dm") => {
            let who = player(body, "uuid")?;
            let client = client().ok_or("Jace Social isn't running")?;
            let chat = client.jace_open_direct_message(who).await?;
            let me = client.account().await?.id;
            Ok(json!({"chat": {"id": chat.id, "members": members(me, &chat.members)}}))
        }
        ("POST", "/social/call") => {
            if body.get("chat").is_some() {
                let chat = chat_number(body)?;
                if let Some(room) = calls::room_for_chat(chat) {
                    let name = jace_chat_name(chat).await;
                    calls::join_room_now(room, name, String::new()).await?;
                } else if let Some(who) = calls::player_for_chat(chat) {
                    calls::call_now(who.simple().to_string(), jace::name_of(who).unwrap_or_default()).await?;
                }
            } else {
                let who = player(body, "uuid")?;
                calls::call_now(who.simple().to_string(), jace::name_of(who).unwrap_or_default()).await?;
            }
            Ok(call_status())
        }
        _ => Err(Problem::NotFound),
    }
}

fn call_status() -> Value {
    let status = calls::current();
    let in_room = status.room.is_some();
    let voice = status.room.as_ref().map(|room| {
        json!({
            "channel_id": room.channel_id,
            "channel_name": room.name,
            "server_id": room.server_id,
            "connecting": room.connecting,
            "muted": status.muted,
            "deafened": status.deafened,
            "camera": false,
            "sharing": false,
            "can_video": false,
            "participants": room.people.iter().map(|p| json!({
                "uuid": p.id, "name": p.name, "muted": p.muted, "deafened": p.deafened,
                "camera": false, "screen": false, "me": p.me,
            })).collect::<Vec<_>>(),
        })
    });
    json!({
        "state": status.state.as_str(),
        "peer": status.peer,
        "peer_name": status.peer_name,
        "muted": status.muted && !in_room,
        "camera": false,
        "sharing": false,
        "peer_camera": false,
        "peer_screen": false,
        "available": true,
        "connected": status.connected && status.state == CallState::InCall,
        "voice": voice,
    })
}

fn members(me: Uuid, members: &[Uuid]) -> Vec<String> {
    let mut all = vec![me.to_string()];
    all.extend(members.iter().filter(|m| **m != me).map(Uuid::to_string));
    all
}

async fn jace_chat_name(chat: i32) -> String {
    let Some(client) = client() else { return String::new() };
    client
        .jace_groups_page(None, 200)
        .await
        .ok()
        .and_then(|page| page.items.into_iter().find(|item| item.id == chat))
        .and_then(|item| item.name)
        .unwrap_or_default()
}

/// Jace Social's friends and chats, without Poly+'s (the mod adds Poly+'s itself)
async fn social() -> Result<Value, Problem> {
    let client = client().ok_or("Jace Social isn't running")?;
    if crate::jace_blocked() {
        return Err("Jace Social is off in Jace OneClient's settings".into());
    }
    let me = client.account().await?.id;
    let (friends, chats) = tokio::join!(client.jace_friends(), client.jace_groups_page(None, 200));
    let friends = friends?;
    let chats = chats?.items;
    let mut names = serde_json::Map::new();
    let mut name = |id: Uuid| {
        let name = jace::name_of(id).unwrap_or_default();
        if !name.is_empty() {
            names.insert(id.to_string(), Value::String(name.clone()));
        }
        name
    };
    let friends: Vec<Value> = friends
        .iter()
        .map(|friend| {
            json!({
                "uuid": friend.player.to_string(),
                "name": name(friend.player),
                "online": friend.online,
                "since": friend.since.to_rfc3339(),
            })
        })
        .collect();
    let chats: Vec<Value> = chats
        .iter()
        .map(|chat| {
            let direct = chat.kind == GroupKind::Dm;
            for member in &chat.members {
                name(*member);
            }
            let peer = if direct { chat.members.first().map(Uuid::to_string) } else { None };
            json!({
                "id": chat.id,
                "direct": direct,
                "name": chat.name,
                "members": members(me, &chat.members),
                "peer": peer,
                "last": chat.last_message.as_ref().map(|last| json!({
                    "content": last.content,
                    "sender": last.sender.to_string(),
                    "sent_at": last.sent_at.to_rfc3339(),
                })),
                "unread": chat.unread,
            })
        })
        .collect();
    Ok(json!({"self": me.to_string(), "friends": friends, "chats": chats, "names": names}))
}

async fn messages(request: &Request) -> Result<Value, Problem> {
    let get = |key: &str| {
        request
            .query
            .iter()
            .find(|(k, _)| k == key)
            .map(|(_, v)| v.clone())
            .unwrap_or_default()
    };
    let chat: i32 = get("chat").parse().map_err(|_| "Which chat?")?;
    if jace::chat_for(chat).is_err() {
        return Err("That chat isn't on Jace Social".into());
    }
    let before = get("before").parse::<i64>().ok();
    let client = client().ok_or("Jace Social isn't running")?;
    let mut list = client.messages(chat, before, Some(50)).await?;
    list.sort_by_key(|message| message.id);
    Ok(json!({"messages": list.iter().map(message_json).collect::<Vec<_>>()}))
}

fn message_json(message: &GroupMessage) -> Value {
    json!({
        "id": message.id,
        "sender": message.sender.to_string(),
        "content": message.content,
        "sent_at": message.sent_at.to_rfc3339(),
        "edited_at": message.edited_at.map(|at| at.to_rfc3339()),
    })
}

/// Who of these players has a Jace Social cape: {capes: {id: picture URL}}
async fn cosmetics(request: &Request) -> Result<Value, Problem> {
    let players: Vec<String> = request
        .query
        .iter()
        .find(|(k, _)| k == "players")
        .map(|(_, v)| v.as_str())
        .unwrap_or_default()
        .split(',')
        .map(|id| id.trim().replace('-', "").to_ascii_lowercase())
        .filter(|id| id.len() == 32 && id.chars().all(|c| c.is_ascii_hexdigit()))
        .take(100)
        .collect();
    if players.is_empty() || crate::jace_blocked() {
        return Ok(json!({"capes": {}}));
    }
    let client = client().ok_or("Jace Social isn't running")?;
    let account = client.account().await?;
    let path = format!("/api/v1/cosmetics?players={}", players.join(","));
    match jace::json::<Value>(&account, reqwest::Method::GET, &path, None).await {
        Ok(body) => Ok(json!({"capes": body.get("capes").cloned().unwrap_or_else(|| json!({}))})),
        // a Jace Social from before capes
        Err(err) if err.is_not_found() => Ok(json!({"capes": {}})),
        Err(err) => Err(err.into()),
    }
}
