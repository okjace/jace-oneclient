//! Jace Social's live events: calls ringing and voice rooms changing. They come over
//! Supabase Realtime (a Phoenix websocket) on the player's private inbox channel, the same
//! way Jace Launcher and the Jace Social website hear them.

use std::time::Duration;

use futures_util::{SinkExt, TryStreamExt};
use reqwest_websocket::{Message, Upgrade};
use serde_json::{Value, json};

use crate::session::{account_changed, build_socket_client, current_account};
use crate::{PlusClient, jace, jace_blocked};

const HEARTBEAT: Duration = Duration::from_secs(25);
const RETRY: Duration = Duration::from_secs(10);

/// What arrived, for the call manager
#[derive(Debug, Clone)]
pub(crate) enum LiveEvent {
    /// {id, kind, call_id, from, name}
    Call(Value),
    /// {channel_id}: who's in a room changed
    Voice(Value),
    /// {id, from, kind, channel_id}
    VoiceSignal(Value),
}

pub(crate) async fn run(client: std::sync::Arc<PlusClient>) {
    let socket = match build_socket_client() {
        Ok(socket) => socket,
        Err(err) => {
            tracing::warn!("[calls] no websocket client, calls won't ring: {err}");
            return;
        }
    };
    loop {
        if !jace_blocked()
            && let Ok(Some(account)) = current_account(&client.auth).await
            && account.is_microsoft()
        {
            match listen(&client, &socket, &account).await {
                Ok(()) => continue,
                Err(err) => tracing::debug!("[calls] live events stopped: {err}"),
            }
        }
        tokio::time::sleep(RETRY).await;
    }
}

async fn listen(
    client: &PlusClient,
    socket: &reqwest::Client,
    account: &oneclient_auth::MinecraftAccount,
) -> Result<(), String> {
    let live = jace::live(account).await.map_err(|err| err.to_string())?;
    super::set_me(&live.me);
    let host = live
        .realtime
        .url
        .trim_end_matches('/')
        .replacen("https://", "wss://", 1)
        .replacen("http://", "ws://", 1);
    let url = format!(
        "{host}/realtime/v1/websocket?apikey={}&vsn=1.0.0",
        jace::urlencode(&live.realtime.key)
    );
    let topic = format!("realtime:{}", live.inbox);
    let mut websocket = socket
        .get(url)
        .upgrade()
        .send()
        .await
        .map_err(|err| err.to_string())?
        .into_websocket()
        .await
        .map_err(|err| err.to_string())?;
    let mut reference: u64 = 1;
    let join = json!({
        "topic": topic,
        "event": "phx_join",
        "payload": {"config": {"broadcast": {"ack": false, "self": false},
                               "presence": {"key": ""}, "private": false}},
        "ref": reference.to_string(),
        "join_ref": "1",
    });
    websocket
        .send(Message::Text(join.to_string()))
        .await
        .map_err(|err| err.to_string())?;
    tracing::info!("[calls] listening for Jace Social calls");

    let mut beat = tokio::time::interval(HEARTBEAT);
    beat.tick().await;
    loop {
        tokio::select! {
            _ = beat.tick() => {
                if jace_blocked() || account_changed(&client.auth, account.id).await {
                    // dropping the socket closes it
                    return Ok(());
                }
                reference += 1;
                let heartbeat = json!({"topic": "phoenix", "event": "heartbeat", "payload": {},
                                       "ref": reference.to_string()});
                websocket.send(Message::Text(heartbeat.to_string())).await.map_err(|err| err.to_string())?;
            }
            message = websocket.try_next() => {
                match message.map_err(|err| err.to_string())? {
                    Some(Message::Text(text)) => handle(&text),
                    Some(Message::Close { .. }) | None => return Err("closed".into()),
                    Some(_) => {}
                }
            }
        }
    }
}

fn handle(text: &str) {
    let Ok(message) = serde_json::from_str::<Value>(text) else {
        return;
    };
    if message.get("event").and_then(Value::as_str) != Some("broadcast") {
        return;
    }
    let Some(inner) = message.get("payload") else {
        return;
    };
    let payload = inner.get("payload").cloned().unwrap_or(Value::Null);
    let event = match inner.get("event").and_then(Value::as_str) {
        Some("call") => LiveEvent::Call(payload),
        Some("voice") => LiveEvent::Voice(payload),
        Some("voice_signal") => LiveEvent::VoiceSignal(payload),
        _ => return,
    };
    super::on_live(event);
}
