//! Jace Social calls inside the launcher: one-to-one calls with a friend, and voice rooms
//! (a group chat's call or a server's voice channel). They work with Jace Launcher and the
//! Jace Social website: the same signals through Jace Social, the same Opus sound over
//! WebRTC. You're in one call or one room at a time. Video isn't here: "Open in Jace Social"
//! moves a call to the website for that.
//!
//! The launcher's call screen reads `status()`; the game asks through the link server
//! (`crate::link`), which calls the same functions.

mod audio;
mod engine;
mod live;

use std::collections::HashSet;
use std::sync::atomic::Ordering;
use std::sync::{Arc, LazyLock, Mutex as StdMutex, OnceLock, PoisonError};
use std::time::{Duration, Instant};

use rand::Rng;
use reqwest::Method;
use serde_json::{Value, json};
use tokio::sync::{Mutex, mpsc, watch};
use uuid::Uuid;
use webrtc::peer_connection::RTCIceServer;

use crate::jace;
use engine::{Engine, PeerEvent};
use live::LiveEvent;

/// The one-to-one call's connection
const CALL_KEY: &str = "call";
/// Calls ring this long before "No answer"
const RING_TIME: Duration = Duration::from_secs(45);
/// Voice rooms forget people who haven't said they're still there for a minute
const ROOM_HEARTBEAT: Duration = Duration::from_secs(20);
/// Someone moving a call between their own devices (Jace Launcher, the website)
const MOVE_TAG: &str = "a=x-jace-move";

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum CallState {
    #[default]
    Idle,
    /// We rang them; waiting for an answer
    Calling,
    /// They're ringing us
    Ringing,
    InCall,
}

impl CallState {
    /// As Jace Launcher's link server says it
    #[must_use]
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Idle => "idle",
            Self::Calling => "calling",
            Self::Ringing => "ringing",
            Self::InCall => "in-call",
        }
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct RoomPerson {
    pub id: String,
    pub name: String,
    pub muted: bool,
    pub deafened: bool,
    pub me: bool,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Room {
    pub channel_id: String,
    pub name: String,
    pub server_id: String,
    pub connecting: bool,
    pub people: Vec<RoomPerson>,
}

/// What the call screen shows
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct CallStatus {
    pub state: CallState,
    /// Their Jace Social ID (no dashes) and name
    pub peer: String,
    pub peer_name: String,
    /// The call's sound is flowing
    pub connected: bool,
    pub since: Option<Instant>,
    pub muted: bool,
    pub deafened: bool,
    pub room: Option<Room>,
    /// The last thing to tell the player ("No answer", "They hung up"...), with a number
    /// that changes each time
    pub notice: Option<(u64, String)>,
}

impl CallStatus {
    #[must_use]
    pub fn busy(&self) -> bool {
        self.state != CallState::Idle || self.room.is_some()
    }
}

#[derive(Default)]
struct Inner {
    call_id: String,
    offer_sdp: String,
    engine: Option<Arc<Engine>>,
    ice: Vec<RTCIceServer>,
    /// Peers in the room we've sent an offer to and wait on
    offering: HashSet<String>,
    ring: Option<tokio::task::JoinHandle<()>>,
    beat: Option<tokio::task::JoinHandle<()>>,
}

struct Calls {
    inner: Mutex<Inner>,
    status: watch::Sender<CallStatus>,
    peer_events: mpsc::UnboundedSender<PeerEvent>,
    runtime: tokio::runtime::Handle,
}

static CALLS: OnceLock<Arc<Calls>> = OnceLock::new();
static ME: LazyLock<StdMutex<String>> = LazyLock::new(|| StdMutex::new(String::new()));
static NOTICES: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);

fn set_me(me: &str) {
    *ME.lock().unwrap_or_else(PoisonError::into_inner) = normal(me);
}

fn me() -> String {
    ME.lock().unwrap_or_else(PoisonError::into_inner).clone()
}

/// Jace Social writes IDs both with and without dashes
fn normal(id: &str) -> String {
    id.chars().filter(|c| *c != '-').collect::<String>().to_lowercase()
}

/// Starts listening for calls (from `crate::start`, on the async runtime).
pub(crate) fn start(client: Arc<crate::PlusClient>) {
    let (tx, mut rx) = mpsc::unbounded_channel();
    let calls = Arc::new(Calls {
        inner: Mutex::new(Inner::default()),
        status: watch::Sender::new(CallStatus::default()),
        peer_events: tx,
        runtime: tokio::runtime::Handle::current(),
    });
    if CALLS.set(calls).is_err() {
        return;
    }
    tokio::spawn(async move {
        while let Some(event) = rx.recv().await {
            on_peer_event(event).await;
        }
    });
    tokio::spawn(live::run(client));
}

fn calls() -> Option<Arc<Calls>> {
    CALLS.get().map(Arc::clone)
}

/// The call screen watches this.
#[must_use]
pub fn status() -> watch::Receiver<CallStatus> {
    match calls() {
        Some(calls) => calls.status.subscribe(),
        None => watch::Sender::new(CallStatus::default()).subscribe(),
    }
}

#[must_use]
pub fn current() -> CallStatus {
    calls().map(|calls| calls.status.borrow().clone()).unwrap_or_default()
}

fn update(change: impl FnOnce(&mut CallStatus)) {
    if let Some(calls) = calls() {
        calls.status.send_modify(change);
    }
}

fn notice(text: impl Into<String>) {
    let text = text.into();
    if text.is_empty() {
        return;
    }
    tracing::info!("[calls] {text}");
    let number = NOTICES.fetch_add(1, Ordering::Relaxed) + 1;
    update(|status| status.notice = Some((number, text)));
}

/// Runs `work` on the launcher's async runtime (the call screen's buttons are sync)
fn spawn<F>(work: F)
where
    F: Future<Output = Result<(), String>> + Send + 'static,
{
    let Some(calls) = calls() else { return };
    calls.runtime.spawn(async move {
        if let Err(err) = work.await {
            notice(err);
        }
    });
}

// ---- Jace Social ----

async fn api(method: Method, path: &str, body: Option<Value>) -> Result<Value, String> {
    let client = crate::client().ok_or("Jace Social isn't running")?;
    let account = client.account().await.map_err(|err| err.to_string())?;
    jace::json::<Value>(&account, method, path, body.as_ref())
        .await
        .map_err(|err| match err {
            crate::PlusError::Api { body, .. } => serde_json::from_str::<Value>(&body)
                .ok()
                .and_then(|body| body.get("error").and_then(Value::as_str).map(str::to_string))
                .unwrap_or_else(|| "Jace Social couldn't do that".to_string()),
            other => other.to_string(),
        })
}

async fn ice_servers() -> Vec<RTCIceServer> {
    let raw = api(Method::GET, "/api/v1/calls/ice", None).await.unwrap_or(Value::Null);
    engine::ice_servers(raw.get("ice_servers").unwrap_or(&Value::Null))
}

async fn call_signal(to: &str, call_id: &str, kind: &str, sdp: Option<&str>) -> Result<(), String> {
    let mut body = json!({"to": to, "call_id": call_id, "kind": kind});
    if let Some(sdp) = sdp {
        body["sdp"] = Value::String(sdp.to_string());
    }
    api(Method::POST, "/api/v1/calls", Some(body)).await.map(|_| ())
}

async fn read_call_signal(id: &Value) -> Result<Value, String> {
    let id = signal_id(id).ok_or("no call signal")?;
    let body = api(Method::GET, &format!("/api/v1/calls?id={id}"), None).await?;
    body.get("signal").cloned().ok_or_else(|| "no call signal".to_string())
}

async fn voice_room(channel: &str, action: Option<&str>, state: Value) -> Result<Value, String> {
    let path = format!("/api/v1/channels/{}/voice", jace::urlencode(channel));
    match action {
        None => api(Method::GET, &path, None).await,
        Some(action) => {
            let mut body = state;
            if !body.is_object() {
                body = json!({});
            }
            body["action"] = Value::String(action.to_string());
            api(Method::POST, &path, Some(body)).await
        }
    }
}

async fn voice_signal(channel: &str, to: &str, kind: &str, sdp: &str) -> Result<(), String> {
    let body = json!({"channel_id": channel, "to": to, "kind": kind, "sdp": sdp});
    api(Method::POST, "/api/v1/voice/signal", Some(body)).await.map(|_| ())
}

async fn read_voice_signal(id: &Value) -> Result<Value, String> {
    let id = signal_id(id).ok_or("no voice signal")?;
    let body = api(Method::GET, &format!("/api/v1/voice/signal?id={id}"), None).await?;
    body.get("signal").cloned().ok_or_else(|| "no voice signal".to_string())
}

fn signal_id(id: &Value) -> Option<String> {
    match id {
        Value::Number(number) => Some(number.to_string()),
        Value::String(text) if text.chars().all(|c| c.is_ascii_alphanumeric() || c == '-') => {
            Some(text.clone())
        }
        _ => None,
    }
}

fn text(value: &Value, key: &str) -> String {
    value.get(key).and_then(Value::as_str).unwrap_or_default().to_string()
}

fn new_call_id() -> String {
    let mut bytes = [0u8; 12];
    rand::rng().fill_bytes(&mut bytes);
    polyio::to_hex(&bytes)
}

fn engine(inner: &mut Inner, calls: &Calls) -> Arc<Engine> {
    if let Some(engine) = &inner.engine {
        return Arc::clone(engine);
    }
    let engine = Engine::new(calls.peer_events.clone());
    let status = calls.status.borrow();
    engine.shared.muted.store(status.muted, Ordering::Relaxed);
    engine.shared.deafened.store(status.deafened, Ordering::Relaxed);
    drop(status);
    inner.engine = Some(Arc::clone(&engine));
    engine
}

/// Hangs up on everyone and stops the microphone and speakers
async fn reset(inner: &mut Inner) {
    if let Some(ring) = inner.ring.take() {
        ring.abort();
    }
    if let Some(beat) = inner.beat.take() {
        beat.abort();
    }
    inner.offering.clear();
    inner.call_id.clear();
    inner.offer_sdp.clear();
    if let Some(engine) = inner.engine.take() {
        engine.close().await;
    }
}

// ---- One-to-one calls ----

/// Rings a friend from a friends list, no party or chat needed. Calls run on Jace Social, so
/// this is for Jace Social friends; anyone else gets told how to reach them instead.
pub fn call_friend(player: Uuid, name: String) {
    spawn(call_friend_now(player, name));
}

async fn call_friend_now(player: Uuid, name: String) -> Result<(), String> {
    if crate::jace_blocked() {
        return Err("To call from Jace OneClient, turn on Settings > Launcher > Use Jace Social".to_string());
    }
    let Some(client) = crate::client() else {
        return Err("Jace Social isn't signed in yet".to_string());
    };
    if !client.is_jace_friend(player).await {
        let who = if name.trim().is_empty() { "That player" } else { name.trim() };
        return Err(format!(
            "{who} isn't your Jace Social friend yet. Add them on Jace Social to call from here, or call them in game from Poly+'s Social tab"
        ));
    }
    call_now(player.simple().to_string(), name).await
}

/// How a Call button reached a friend.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CallRoute {
    /// A Jace Social call, ringing now (the call bar shows it)
    Ringing,
    /// A Poly+ friend: invited to your Poly+ party, whose voice runs in game
    PartyInvite,
}

/// A Call button for any friend: a Jace Social friend rings on Jace Social; a Poly+ friend is
/// invited to your Poly+ party (made if you have none), since Poly+'s voice only runs in game.
pub async fn call_or_invite(player: Uuid, name: String) -> Result<CallRoute, String> {
    let client = crate::client().ok_or_else(|| "Not signed in yet".to_string())?;
    if !crate::jace_blocked() && client.is_jace_friend(player).await {
        call_now(player.simple().to_string(), name).await?;
        return Ok(CallRoute::Ringing);
    }
    let poly = |err: crate::PlusError| crate::party::error_message(&err).unwrap_or_else(|| err.to_string());
    let account = client.account().await.map_err(poly)?;
    if crate::party::current(&account).await.map_err(poly)?.is_none() {
        crate::party::create(&account).await.map_err(poly)?;
    }
    crate::party::invite(&account, player).await.map_err(poly)?;
    Ok(CallRoute::PartyInvite)
}

/// Rings a friend (their Jace Social or Minecraft ID).
pub fn call(player: Uuid, name: String) {
    spawn(call_now(player.simple().to_string(), name));
}

pub(crate) async fn call_now(peer: String, name: String) -> Result<(), String> {
    let calls = calls().ok_or("Calls aren't ready yet")?;
    let peer = normal(&peer);
    if peer.len() != 32 {
        return Err("That isn't a Jace Social player".into());
    }
    let mut inner = calls.inner.lock().await;
    let status = calls.status.borrow().clone();
    if status.state != CallState::Idle {
        return Err("You're already in a call".into());
    }
    if status.room.is_some() {
        return Err("Leave the voice channel first".into());
    }
    let name = if name.trim().is_empty() {
        Uuid::parse_str(&peer)
            .ok()
            .and_then(jace::name_of)
            .unwrap_or_else(|| "Your friend".into())
    } else {
        name
    };
    let call_id = new_call_id();
    inner.call_id.clone_from(&call_id);
    update(|status| {
        status.state = CallState::Calling;
        status.peer.clone_from(&peer);
        status.peer_name.clone_from(&name);
        status.connected = false;
        status.since = None;
    });
    let engine = engine(&mut inner, &calls);
    drop(inner);

    let result = async {
        let ice = ice_servers().await;
        let sdp = engine.make_offer(CALL_KEY, &ice).await?;
        call_signal(&peer, &call_id, "offer", Some(&sdp)).await
    }
    .await;
    let mut inner = calls.inner.lock().await;
    if inner.call_id != call_id {
        return Ok(());
    }
    if let Err(err) = result {
        end(&mut inner, "").await;
        return Err(format!("Couldn't call {name}: {err}"));
    }
    inner.ring = Some(ring_timeout(call_id));
    Ok(())
}

fn ring_timeout(call_id: String) -> tokio::task::JoinHandle<()> {
    tokio::spawn(async move {
        tokio::time::sleep(RING_TIME).await;
        let Some(calls) = calls() else { return };
        let mut inner = calls.inner.lock().await;
        let state = calls.status.borrow().state;
        if inner.call_id == call_id && matches!(state, CallState::Calling | CallState::Ringing) {
            inner.ring = None;
            hang_up_locked(&mut inner, "No answer").await;
        }
    })
}

pub fn answer() {
    spawn(answer_now());
}

pub(crate) async fn answer_now() -> Result<(), String> {
    let calls = calls().ok_or("Calls aren't ready yet")?;
    let mut inner = calls.inner.lock().await;
    let status = calls.status.borrow().clone();
    if status.state != CallState::Ringing {
        return Ok(());
    }
    if let Some(ring) = inner.ring.take() {
        ring.abort();
    }
    let (peer, call_id, offer) = (status.peer, inner.call_id.clone(), inner.offer_sdp.clone());
    update(|status| status.state = CallState::InCall);
    let engine = engine(&mut inner, &calls);
    engine.start_audio();
    drop(inner);
    let result = async {
        let ice = ice_servers().await;
        let sdp = engine.make_answer(CALL_KEY, &offer, &ice, true).await?;
        call_signal(&peer, &call_id, "answer", Some(&sdp)).await
    }
    .await;
    if let Err(err) = result {
        let mut inner = calls.inner.lock().await;
        if inner.call_id == call_id {
            end(&mut inner, &format!("Couldn't answer: {err}")).await;
        }
    }
    Ok(())
}

/// Hangs up, declines a call ringing us, or stops ringing them.
pub fn hang_up() {
    spawn(hang_up_now());
}

pub(crate) async fn hang_up_now() -> Result<(), String> {
    let calls = calls().ok_or("Calls aren't ready yet")?;
    let mut inner = calls.inner.lock().await;
    hang_up_locked(&mut inner, "").await;
    Ok(())
}

async fn hang_up_locked(inner: &mut Inner, reason: &str) {
    let Some(calls) = calls() else { return };
    let status = calls.status.borrow().clone();
    if status.state == CallState::Idle {
        return;
    }
    let (peer, call_id) = (status.peer, inner.call_id.clone());
    tokio::spawn(async move {
        let _ = call_signal(&peer, &call_id, "hangup", None).await;
    });
    end(inner, reason).await;
}

async fn end(inner: &mut Inner, reason: &str) {
    reset(inner).await;
    update(|status| {
        status.state = CallState::Idle;
        status.peer.clear();
        status.peer_name.clear();
        status.connected = false;
        status.since = None;
        if status.room.is_none() {
            status.muted = false;
            status.deafened = false;
        }
    });
    notice(reason);
}

async fn on_call_event(event: Value) {
    let Some(calls) = calls() else { return };
    let kind = text(&event, "kind");
    let call_id = text(&event, "call_id");
    let id = event.get("id").cloned().unwrap_or(Value::Null);

    if kind == "offer" {
        let Ok(signal) = read_call_signal(&id).await else { return };
        let sender = normal(&text(&signal, "sender"));
        let sdp = text(&signal, "sdp");
        let mut inner = calls.inner.lock().await;
        let status = calls.status.borrow().clone();
        // they moved the call we're in to another of their devices: answer it there
        if status.state == CallState::InCall && call_id == inner.call_id && sender == status.peer {
            let engine = engine(&mut inner, &calls);
            drop(inner);
            let ice = ice_servers().await;
            match engine.make_answer(CALL_KEY, &sdp, &ice, true).await {
                Ok(answer) => {
                    let _ = call_signal(&sender, &call_id, "answer", Some(&answer)).await;
                }
                Err(err) => {
                    let mut inner = calls.inner.lock().await;
                    end(&mut inner, &format!("Lost the call: {err}")).await;
                }
            }
            return;
        }
        if sdp.contains(MOVE_TAG) {
            return;
        }
        if status.busy() {
            tokio::spawn(async move {
                let _ = call_signal(&sender, &call_id, "hangup", None).await;
            });
            return;
        }
        let name = [text(&signal, "name"), text(&event, "name")]
            .into_iter()
            .find(|name| !name.trim().is_empty())
            .or_else(|| Uuid::parse_str(&sender).ok().and_then(jace::name_of))
            .unwrap_or_else(|| "A friend".into());
        inner.call_id.clone_from(&call_id);
        inner.offer_sdp = sdp;
        inner.ring = Some(ring_timeout(call_id));
        update(|status| {
            status.state = CallState::Ringing;
            status.peer = sender;
            status.peer_name = name;
            status.connected = false;
            status.since = None;
        });
        return;
    }

    let mut inner = calls.inner.lock().await;
    if call_id.is_empty() || call_id != inner.call_id {
        return;
    }
    let status = calls.status.borrow().clone();
    match (kind.as_str(), status.state) {
        ("answer", CallState::Calling) => {
            if let Some(ring) = inner.ring.take() {
                ring.abort();
            }
            update(|status| status.state = CallState::InCall);
            let engine = engine(&mut inner, &calls);
            engine.start_audio();
            drop(inner);
            let result = async {
                let signal = read_call_signal(&id).await?;
                engine.set_answer(CALL_KEY, &text(&signal, "sdp")).await
            }
            .await;
            if let Err(err) = result {
                let mut inner = calls.inner.lock().await;
                if inner.call_id == call_id {
                    end(&mut inner, &format!("Couldn't connect the call: {err}")).await;
                }
            }
        }
        // one of our other devices took the call over
        ("answer", CallState::InCall) => end(&mut inner, "Moved the call to Jace Social").await,
        // they turned their camera on or off: answer on the same connection (no video here)
        ("renegotiate", CallState::InCall) => {
            let engine = engine(&mut inner, &calls);
            drop(inner);
            let Ok(signal) = read_call_signal(&id).await else { return };
            let ice = ice_servers().await;
            if let Ok(answer) = engine.make_answer(CALL_KEY, &text(&signal, "sdp"), &ice, false).await {
                let _ = call_signal(&status.peer, &call_id, "reanswer", Some(&answer)).await;
            }
        }
        ("reanswer", CallState::InCall) => {
            let engine = engine(&mut inner, &calls);
            drop(inner);
            if let Ok(signal) = read_call_signal(&id).await {
                let _ = engine.set_answer(CALL_KEY, &text(&signal, "sdp")).await;
            }
        }
        ("hangup", state) => {
            let reason = match state {
                CallState::InCall => format!("{} hung up", status.peer_name),
                CallState::Calling => format!("{} didn't pick up", status.peer_name),
                _ => String::new(),
            };
            end(&mut inner, &reason).await;
        }
        _ => {}
    }
}

// ---- Mute and deafen (calls and rooms) ----

pub fn toggle_mute() {
    spawn(async {
        let muted = !current().muted;
        set_muted(muted).await
    });
}

pub(crate) async fn set_muted(muted: bool) -> Result<(), String> {
    let calls = calls().ok_or("Calls aren't ready yet")?;
    let inner = calls.inner.lock().await;
    if let Some(engine) = &inner.engine {
        engine.shared.muted.store(muted, Ordering::Relaxed);
    }
    let room = calls.status.borrow().room.clone();
    drop(inner);
    update(|status| status.muted = muted);
    if let Some(room) = room {
        voice_room(&room.channel_id, Some("state"), json!({"muted": muted})).await?;
    }
    Ok(())
}

pub fn toggle_deafen() {
    spawn(async {
        let deafened = !current().deafened;
        set_deafened(deafened).await
    });
}

pub(crate) async fn set_deafened(deafened: bool) -> Result<(), String> {
    let calls = calls().ok_or("Calls aren't ready yet")?;
    let inner = calls.inner.lock().await;
    if let Some(engine) = &inner.engine {
        engine.shared.deafened.store(deafened, Ordering::Relaxed);
    }
    let room = calls.status.borrow().room.clone();
    drop(inner);
    update(|status| status.deafened = deafened);
    if let Some(room) = room {
        voice_room(&room.channel_id, Some("state"), json!({"deafened": deafened})).await?;
    }
    Ok(())
}

// ---- Voice rooms ----

/// Joins a group chat's call or a server's voice channel.
pub fn join_room(channel_id: String, name: String, server_id: String) {
    spawn(join_room_now(channel_id, name, server_id));
}

fn valid_id(id: &str, min: usize) -> bool {
    (min..=64).contains(&id.len()) && id.chars().all(|c| c.is_ascii_alphanumeric() || c == '-')
}

pub(crate) async fn join_room_now(channel_id: String, name: String, server_id: String) -> Result<(), String> {
    if !valid_id(&channel_id, 8) || !valid_id(&server_id, 0) {
        return Err("That isn't a voice channel".into());
    }
    let calls = calls().ok_or("Calls aren't ready yet")?;
    let mut inner = calls.inner.lock().await;
    let status = calls.status.borrow().clone();
    if status.state != CallState::Idle {
        return Err("Hang up your call first".into());
    }
    if status.room.as_ref().is_some_and(|room| room.channel_id == channel_id) {
        return Ok(());
    }
    if let Some(room) = status.room {
        leave_locked(&mut inner, &room.channel_id).await;
    }
    update(|status| {
        status.room = Some(Room {
            channel_id: channel_id.clone(),
            name: if name.trim().is_empty() { "Voice".into() } else { name.clone() },
            server_id: server_id.clone(),
            connecting: true,
            people: Vec::new(),
        });
        status.muted = false;
        status.deafened = false;
    });
    drop(inner);

    let ice = ice_servers().await;
    let joined = voice_room(&channel_id, Some("join"), json!({})).await;
    let mut inner = calls.inner.lock().await;
    if current().room.as_ref().map(|room| room.channel_id.as_str()) != Some(channel_id.as_str()) {
        return Ok(());
    }
    let room = match joined {
        Ok(room) => room,
        Err(err) => {
            reset(&mut inner).await;
            update(|status| status.room = None);
            return Err(format!("Couldn't join the voice channel: {err}"));
        }
    };
    inner.ice = match room.get("ice_servers") {
        Some(servers) if servers.is_array() => engine::ice_servers(servers),
        _ => ice,
    };
    let can_speak = room.get("can_speak").and_then(Value::as_bool) != Some(false);
    let people = people(&room);
    let engine = engine(&mut inner, &calls);
    engine.shared.muted.store(!can_speak, Ordering::Relaxed);
    engine.start_audio();
    update(|status| {
        status.muted = !can_speak;
        status.connected = true;
        status.since = Some(Instant::now());
        if let Some(room) = &mut status.room {
            room.connecting = false;
            room.people.clone_from(&people);
        }
    });
    let channel = channel_id.clone();
    inner.beat = Some(tokio::spawn(async move {
        let mut beat = tokio::time::interval(ROOM_HEARTBEAT);
        beat.tick().await;
        loop {
            beat.tick().await;
            let _ = voice_room(&channel, Some("state"), json!({})).await;
        }
    }));
    // the one who joins connects to everyone already there
    let others: Vec<String> = people.iter().filter(|p| !p.me).map(|p| p.id.clone()).collect();
    drop(inner);
    for other in others {
        tokio::spawn(offer_to(channel_id.clone(), other));
    }
    Ok(())
}

fn people(room: &Value) -> Vec<RoomPerson> {
    let me = me();
    room.get("participants")
        .and_then(Value::as_array)
        .into_iter()
        .flatten()
        .map(|person| {
            let id = normal(&text(person, "uuid"));
            let name = person
                .get("person")
                .and_then(|p| p.get("name"))
                .and_then(Value::as_str)
                .filter(|name| !name.trim().is_empty())
                .map(str::to_string)
                .or_else(|| Uuid::parse_str(&id).ok().and_then(jace::name_of))
                .unwrap_or_else(|| "Someone".into());
            RoomPerson {
                me: !me.is_empty() && id == me,
                id,
                name,
                muted: person.get("muted").and_then(Value::as_bool).unwrap_or(false),
                deafened: person.get("deafened").and_then(Value::as_bool).unwrap_or(false),
            }
        })
        .collect()
}

async fn offer_to(channel: String, who: String) {
    let Some(calls) = calls() else { return };
    let mut inner = calls.inner.lock().await;
    if current().room.as_ref().map(|room| room.channel_id.as_str()) != Some(channel.as_str()) {
        return;
    }
    if !inner.offering.insert(who.clone()) {
        return;
    }
    let engine = engine(&mut inner, &calls);
    let ice = inner.ice.clone();
    drop(inner);
    let result = async {
        let sdp = engine.make_offer(&who, &ice).await?;
        voice_signal(&channel, &who, "offer", &sdp).await
    }
    .await;
    if let Err(err) = result {
        tracing::debug!("[calls] couldn't connect to {who}: {err}");
        calls.inner.lock().await.offering.remove(&who);
    }
}

pub fn leave_room() {
    spawn(leave_room_now());
}

pub(crate) async fn leave_room_now() -> Result<(), String> {
    let calls = calls().ok_or("Calls aren't ready yet")?;
    let mut inner = calls.inner.lock().await;
    let Some(room) = current().room else { return Ok(()) };
    leave_locked(&mut inner, &room.channel_id).await;
    Ok(())
}

async fn leave_locked(inner: &mut Inner, channel: &str) {
    reset(inner).await;
    update(|status| {
        status.room = None;
        status.connected = false;
        status.since = None;
        status.muted = false;
        status.deafened = false;
    });
    let channel = channel.to_string();
    tokio::spawn(async move {
        let _ = voice_room(&channel, Some("leave"), json!({})).await;
    });
}

/// Who's in the room changed
async fn on_voice_event(event: Value) {
    let Some(calls) = calls() else { return };
    let Some(room) = current().room else { return };
    if text(&event, "channel_id") != room.channel_id || room.connecting {
        return;
    }
    let Ok(state) = voice_room(&room.channel_id, None, Value::Null).await else { return };
    let mut inner = calls.inner.lock().await;
    if current().room.as_ref().map(|r| r.channel_id.as_str()) != Some(room.channel_id.as_str()) {
        return;
    }
    let people = people(&state);
    if !me().is_empty() && !people.iter().any(|person| person.me) {
        // kicked, or timed out
        reset(&mut inner).await;
        update(|status| {
            status.room = None;
            status.connected = false;
        });
        notice("You left the voice channel");
        return;
    }
    let here: HashSet<&str> = people.iter().map(|p| p.id.as_str()).collect();
    if let Some(engine) = inner.engine.clone() {
        for key in engine.peer_keys().await {
            if !here.contains(key.as_str()) {
                engine.drop_peer(&key).await;
                inner.offering.remove(&key);
            }
        }
    }
    update(|status| {
        if let Some(room) = &mut status.room {
            room.people = people;
        }
    });
}

/// An offer or answer from someone in the room
async fn on_voice_signal(event: Value) {
    let Some(calls) = calls() else { return };
    let Some(room) = current().room else { return };
    if text(&event, "channel_id") != room.channel_id {
        return;
    }
    let who = normal(&text(&event, "from"));
    let id = event.get("id").cloned().unwrap_or(Value::Null);
    let Ok(signal) = read_voice_signal(&id).await else { return };
    let mut inner = calls.inner.lock().await;
    let engine = engine(&mut inner, &calls);
    let ice = inner.ice.clone();
    let sdp = text(&signal, "sdp");
    if text(&signal, "kind") == "offer" {
        // our offer is out: they answer it (the one who joined offers, so this is rare)
        if inner.offering.contains(&who) {
            return;
        }
        drop(inner);
        let fresh = !engine.has_peer(&who).await;
        match engine.make_answer(&who, &sdp, &ice, fresh).await {
            Ok(answer) => {
                let _ = voice_signal(&room.channel_id, &who, "answer", &answer).await;
            }
            Err(err) => tracing::debug!("[calls] couldn't answer {who}: {err}"),
        }
    } else {
        inner.offering.remove(&who);
        drop(inner);
        if let Err(err) = engine.set_answer(&who, &sdp).await {
            tracing::debug!("[calls] {who}'s answer: {err}");
        }
    }
}

async fn on_peer_event(event: PeerEvent) {
    let Some(calls) = calls() else { return };
    match event {
        PeerEvent::Connected(key) if key == CALL_KEY => update(|status| {
            if status.state == CallState::InCall && !status.connected {
                status.connected = true;
                status.since = Some(Instant::now());
            }
        }),
        PeerEvent::Connected(_) => {}
        PeerEvent::Failed(key) if key == CALL_KEY => {
            let mut inner = calls.inner.lock().await;
            if current().state != CallState::Idle {
                hang_up_locked(&mut inner, "Couldn't connect the call").await;
            }
        }
        PeerEvent::Failed(key) => {
            let Some(room) = current().room else { return };
            let mut inner = calls.inner.lock().await;
            inner.offering.remove(&key);
            if let Some(engine) = inner.engine.clone() {
                engine.drop_peer(&key).await;
            }
            drop(inner);
            // try once more
            tokio::spawn(offer_to(room.channel_id, key));
        }
    }
}

fn on_live(event: LiveEvent) {
    let Some(calls) = calls() else { return };
    calls.runtime.spawn(async move {
        match event {
            LiveEvent::Call(event) => on_call_event(event).await,
            LiveEvent::Voice(event) => on_voice_event(event).await,
            LiveEvent::VoiceSignal(event) => on_voice_signal(event).await,
        }
    });
}

/// The group chat's voice room ID for a Jace Social chat in the app's list (None for a
/// friend: they get a one-to-one call).
#[must_use]
pub fn room_for_chat(group_id: i32) -> Option<String> {
    match jace::chat_for(group_id).ok()? {
        jace::Chat::Group(group) => Some(group.to_string()),
        jace::Chat::Player(_) => None,
    }
}

/// Who a Jace Social direct chat in the app's list is with.
#[must_use]
pub fn player_for_chat(group_id: i32) -> Option<Uuid> {
    match jace::chat_for(group_id).ok()? {
        jace::Chat::Player(player) => Some(player),
        jace::Chat::Group(_) => None,
    }
}

/// The chat screen's Call button: rings a friend, or joins a group chat's voice room.
/// False for a chat that isn't on Jace Social (or the Jace bot).
pub fn start_for_chat(group_id: i32, title: &str) -> bool {
    if let Some(room) = room_for_chat(group_id) {
        join_room(room, title.to_string(), String::new());
        true
    } else if let Some(player) = player_for_chat(group_id) {
        let name = jace::name_of(player).unwrap_or_else(|| title.to_string());
        call(player, name);
        true
    } else {
        false
    }
}
