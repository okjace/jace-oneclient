//! The connections of a call (WebRTC, through webrtc-rs): one per person, each sending our
//! microphone and playing theirs. Like Jace Launcher and the Jace Social website, each side
//! sends its whole description once it has found all its addresses (no trickle), and sound
//! goes straight between players or through Jace Social's TURN relay.

use std::collections::HashMap;
use std::sync::Arc;
use std::time::{Duration, Instant};

use bytes::Bytes;
use rand::Rng;
use rtc::media::Sample;
use rtc::media_stream::MediaStreamTrack;
use rtc::peer_connection::configuration::media_engine::MIME_TYPE_OPUS;
use rtc::rtp_transceiver::rtp_sender::{
    RTCRtpCodec, RTCRtpCodecParameters, RTCRtpCodingParameters, RTCRtpEncodingParameters,
    RtpCodecKind,
};
use tokio::sync::{Mutex, mpsc, watch};
use webrtc::media_stream::Track;
use webrtc::media_stream::track_local::TrackLocal;
use webrtc::media_stream::track_local::static_sample::TrackLocalStaticSample;
use webrtc::media_stream::track_remote::{TrackRemote, TrackRemoteEvent};
use webrtc::peer_connection::{
    MediaEngine, PeerConnection, PeerConnectionBuilder, PeerConnectionEventHandler,
    RTCConfigurationBuilder, RTCIceGatheringState, RTCIceServer, RTCPeerConnectionState,
    RTCSessionDescription, Registry, register_default_interceptors,
};
use webrtc::rtp_transceiver::RtpSender;

use super::audio::{self, Audio, Shared};

/// How long to wait for our addresses before sending the description anyway
const GATHER_TIMEOUT: Duration = Duration::from_secs(8);
/// Opus payload type we offer (Chrome and Firefox use the same)
const OPUS_PAYLOAD: u8 = 111;

/// A connection changed (the key says whose)
#[derive(Debug, Clone)]
pub(crate) enum PeerEvent {
    Connected(String),
    Failed(String),
}

struct Peer {
    pc: Arc<dyn PeerConnection>,
    track: Arc<TrackLocalStaticSample>,
    sender: Arc<dyn RtpSender>,
    ssrc: u32,
    payload_type: Option<u8>,
    gathered: watch::Receiver<bool>,
}

/// The call's connections and its sound
pub(crate) struct Engine {
    peers: Mutex<HashMap<String, Peer>>,
    pub shared: Arc<Shared>,
    events: mpsc::UnboundedSender<PeerEvent>,
    audio: std::sync::Mutex<Option<Audio>>,
    mic: std::sync::Mutex<Option<mpsc::UnboundedSender<Vec<f32>>>>,
}

fn random_u32() -> u32 {
    let mut bytes = [0u8; 4];
    rand::rng().fill_bytes(&mut bytes);
    u32::from_le_bytes(bytes)
}

fn opus() -> RTCRtpCodec {
    RTCRtpCodec {
        mime_type: MIME_TYPE_OPUS.to_owned(),
        clock_rate: audio::RATE,
        channels: 2,
        sdp_fmtp_line: "minptime=10;useinbandfec=1".to_owned(),
        rtcp_feedback: vec![],
    }
}

/// Lines only Jace's apps understand (which stream is the camera, call moves...)
fn without_jace_lines(sdp: &str) -> String {
    let mut out = String::with_capacity(sdp.len());
    for line in sdp.split_inclusive('\n') {
        if !line.starts_with("a=x-jace-") {
            out.push_str(line);
        }
    }
    out
}

struct Handler {
    key: String,
    gathered: watch::Sender<bool>,
    events: mpsc::UnboundedSender<PeerEvent>,
    shared: Arc<Shared>,
}

#[async_trait::async_trait]
impl PeerConnectionEventHandler for Handler {
    async fn on_ice_gathering_state_change(&self, state: RTCIceGatheringState) {
        match state {
            RTCIceGatheringState::Complete => {
                self.gathered.send_replace(true);
            }
            RTCIceGatheringState::Gathering => {
                self.gathered.send_replace(false);
            }
            _ => {}
        }
    }

    async fn on_connection_state_change(&self, state: RTCPeerConnectionState) {
        tracing::debug!("[calls] {}: {state:?}", self.key);
        match state {
            RTCPeerConnectionState::Connected => {
                let _ = self.events.send(PeerEvent::Connected(self.key.clone()));
            }
            RTCPeerConnectionState::Failed => {
                let _ = self.events.send(PeerEvent::Failed(self.key.clone()));
            }
            _ => {}
        }
    }

    async fn on_track(&self, track: Arc<dyn TrackRemote>) {
        if track.kind().await != RtpCodecKind::Audio {
            return;
        }
        let key = self.key.clone();
        let shared = Arc::clone(&self.shared);
        tokio::spawn(async move {
            let mut decoder = match opus::Decoder::new(audio::RATE, opus::Channels::Mono) {
                Ok(decoder) => decoder,
                Err(err) => {
                    tracing::warn!("[calls] no Opus decoder: {err}");
                    return;
                }
            };
            let mut pcm = vec![0i16; 5760];
            let mut samples: Vec<f32> = Vec::with_capacity(5760);
            while let Some(event) = track.poll().await {
                let TrackRemoteEvent::OnRtpPacket(packet) = event else {
                    continue;
                };
                if packet.payload.is_empty() {
                    continue;
                }
                let Ok(count) = decoder.decode(&packet.payload, &mut pcm, false) else {
                    continue;
                };
                samples.clear();
                samples.extend(pcm[..count].iter().map(|s| f32::from(*s) / 32768.0));
                shared.play(&key, &samples);
            }
            shared.forget(&key);
        });
    }
}

impl Engine {
    pub fn new(events: mpsc::UnboundedSender<PeerEvent>) -> Arc<Self> {
        Arc::new(Self {
            peers: Mutex::new(HashMap::new()),
            shared: Shared::new(),
            events,
            audio: std::sync::Mutex::new(None),
            mic: std::sync::Mutex::new(None),
        })
    }

    /// Microphone and speakers on, and our voice going out to everyone connected.
    pub fn start_audio(self: &Arc<Self>) {
        let mut audio = self.audio.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        if audio.is_some() {
            return;
        }
        let (tx, mut rx) = mpsc::unbounded_channel::<Vec<f32>>();
        *self.mic.lock().unwrap_or_else(std::sync::PoisonError::into_inner) = Some(tx.clone());
        *audio = Some(Audio::start(Arc::clone(&self.shared), tx));
        let engine = Arc::downgrade(self);
        tokio::spawn(async move {
            let mut encoder =
                match opus::Encoder::new(audio::RATE, opus::Channels::Mono, opus::Application::Voip) {
                    Ok(encoder) => encoder,
                    Err(err) => {
                        tracing::warn!("[calls] no Opus encoder: {err}");
                        return;
                    }
                };
            let mut packet = vec![0u8; 4000];
            while let Some(frame) = rx.recv().await {
                let Some(engine) = engine.upgrade() else { break };
                let Ok(size) = encoder.encode_float(&frame, &mut packet) else {
                    continue;
                };
                engine.send(Bytes::copy_from_slice(&packet[..size])).await;
            }
        });
    }

    /// One Opus frame to everyone connected
    async fn send(&self, data: Bytes) {
        let mut targets = Vec::new();
        {
            let mut peers = self.peers.lock().await;
            for peer in peers.values_mut() {
                if peer.payload_type.is_none() {
                    peer.payload_type = negotiated_payload_type(&peer.sender).await;
                }
                if let Some(payload_type) = peer.payload_type {
                    targets.push((Arc::clone(&peer.track), peer.ssrc, payload_type));
                }
            }
        }
        for (track, ssrc, payload_type) in targets {
            let sample = Sample {
                data: data.clone(),
                duration: Duration::from_millis(20),
                ..Sample::new(Instant::now())
            };
            let _ = track
                .sample_writer(ssrc, payload_type)
                .write_sample(&sample)
                .await;
        }
    }

    /// A new connection to `key` (replacing any there was)
    async fn connect(&self, key: &str, ice: &[RTCIceServer]) -> Result<(), String> {
        self.drop_peer(key).await;
        let mut media = MediaEngine::default();
        media
            .register_codec(
                RTCRtpCodecParameters {
                    rtp_codec: opus(),
                    payload_type: OPUS_PAYLOAD,
                    ..Default::default()
                },
                RtpCodecKind::Audio,
            )
            .map_err(|err| err.to_string())?;
        let registry = register_default_interceptors(Registry::new(), &mut media)
            .map_err(|err| err.to_string())?;
        let (gathered_tx, gathered_rx) = watch::channel(false);
        let handler = Arc::new(Handler {
            key: key.to_string(),
            gathered: gathered_tx,
            events: self.events.clone(),
            shared: Arc::clone(&self.shared),
        });
        let config = RTCConfigurationBuilder::new()
            .with_ice_servers(ice.to_vec())
            .build();
        let pc = PeerConnectionBuilder::<&str>::new()
            .with_configuration(config)
            .with_media_engine(media)
            .with_interceptor_registry(registry)
            .with_handler(handler)
            .with_udp_addrs(vec!["0.0.0.0:0"])
            .build()
            .await
            .map_err(|err| err.to_string())?;
        let pc: Arc<dyn PeerConnection> = Arc::new(pc);

        let ssrc = random_u32();
        let track = Arc::new(
            TrackLocalStaticSample::new(
                Instant::now(),
                MediaStreamTrack::new(
                    format!("jace-{ssrc}"),
                    format!("jace-audio-{ssrc}"),
                    "voice".to_owned(),
                    RtpCodecKind::Audio,
                    vec![RTCRtpEncodingParameters {
                        rtp_coding_parameters: RTCRtpCodingParameters {
                            ssrc: Some(ssrc),
                            ..Default::default()
                        },
                        codec: opus(),
                        ..Default::default()
                    }],
                ),
            )
            .map_err(|err| err.to_string())?,
        );
        let local: Arc<dyn TrackLocal> = Arc::clone(&track) as Arc<dyn TrackLocal>;
        let sender = pc.add_track(local).await.map_err(|err| err.to_string())?;
        self.peers.lock().await.insert(
            key.to_string(),
            Peer {
                pc,
                track,
                sender,
                ssrc,
                payload_type: None,
                gathered: gathered_rx,
            },
        );
        Ok(())
    }

    async fn local_sdp(&self, key: &str) -> Result<String, String> {
        let (pc, mut gathered) = {
            let peers = self.peers.lock().await;
            let peer = peers.get(key).ok_or("the call ended")?;
            (Arc::clone(&peer.pc), peer.gathered.clone())
        };
        let _ = tokio::time::timeout(GATHER_TIMEOUT, gathered.wait_for(|done| *done)).await;
        pc.local_description()
            .await
            .map(|desc| desc.sdp)
            .ok_or_else(|| "no connection details".to_string())
    }

    async fn pc(&self, key: &str) -> Option<Arc<dyn PeerConnection>> {
        self.peers.lock().await.get(key).map(|peer| Arc::clone(&peer.pc))
    }

    /// Our offer to `key`, on a new connection
    pub async fn make_offer(&self, key: &str, ice: &[RTCIceServer]) -> Result<String, String> {
        self.connect(key, ice).await?;
        let pc = self.pc(key).await.ok_or("the call ended")?;
        let offer = pc.create_offer(None).await.map_err(|err| err.to_string())?;
        pc.set_local_description(offer).await.map_err(|err| err.to_string())?;
        self.local_sdp(key).await
    }

    /// Our answer to their offer: on a new connection (`fresh`, or none yet), or on the one
    /// there is (they changed something mid-call)
    pub async fn make_answer(
        &self,
        key: &str,
        offer: &str,
        ice: &[RTCIceServer],
        fresh: bool,
    ) -> Result<String, String> {
        if fresh || self.pc(key).await.is_none() {
            self.connect(key, ice).await?;
        }
        let pc = self.pc(key).await.ok_or("the call ended")?;
        let offer = RTCSessionDescription::offer(without_jace_lines(offer)).map_err(|err| err.to_string())?;
        pc.set_remote_description(offer).await.map_err(|err| err.to_string())?;
        let answer = pc.create_answer(None).await.map_err(|err| err.to_string())?;
        pc.set_local_description(answer).await.map_err(|err| err.to_string())?;
        self.local_sdp(key).await
    }

    /// Their answer to our offer
    pub async fn set_answer(&self, key: &str, answer: &str) -> Result<(), String> {
        let pc = self.pc(key).await.ok_or("the call ended")?;
        let answer = RTCSessionDescription::answer(without_jace_lines(answer)).map_err(|err| err.to_string())?;
        pc.set_remote_description(answer).await.map_err(|err| err.to_string())
    }

    pub async fn has_peer(&self, key: &str) -> bool {
        self.peers.lock().await.contains_key(key)
    }

    pub async fn peer_keys(&self) -> Vec<String> {
        self.peers.lock().await.keys().cloned().collect()
    }

    pub async fn drop_peer(&self, key: &str) {
        let peer = self.peers.lock().await.remove(key);
        if let Some(peer) = peer {
            let _ = peer.pc.close().await;
        }
        self.shared.forget(key);
    }

    /// Everything off: connections, microphone, speakers
    pub async fn close(&self) {
        let peers: Vec<Peer> = self.peers.lock().await.drain().map(|(_, peer)| peer).collect();
        for peer in peers {
            let _ = peer.pc.close().await;
        }
        self.mic.lock().unwrap_or_else(std::sync::PoisonError::into_inner).take();
        let audio = self.audio.lock().unwrap_or_else(std::sync::PoisonError::into_inner).take();
        // stopping the sound thread waits for it: not on the async runtime's threads
        if let Some(audio) = audio {
            let _ = tokio::task::spawn_blocking(move || drop(audio)).await;
        }
        self.shared.clear();
    }
}

/// The payload type the two sides agreed on for Opus (written on every packet we send)
async fn negotiated_payload_type(sender: &Arc<dyn RtpSender>) -> Option<u8> {
    sender
        .get_parameters()
        .await
        .ok()?
        .rtp_parameters
        .codecs
        .first()
        .map(|codec| codec.payload_type)
}

/// Jace Social's ICE servers ({urls, username?, credential?}) as webrtc-rs takes them.
/// Only STUN and TURN over UDP: anything else is left out rather than failing the call.
pub(crate) fn ice_servers(raw: &serde_json::Value) -> Vec<RTCIceServer> {
    let mut servers = Vec::new();
    for server in raw.as_array().into_iter().flatten() {
        let urls: Vec<String> = match server.get("urls") {
            Some(serde_json::Value::String(url)) => vec![url.clone()],
            Some(serde_json::Value::Array(urls)) => urls
                .iter()
                .filter_map(|url| url.as_str().map(str::to_string))
                .collect(),
            _ => Vec::new(),
        };
        let urls: Vec<String> = urls
            .into_iter()
            .filter(|url| {
                (url.starts_with("stun:") || url.starts_with("turn:")) && !url.contains("transport=tcp")
            })
            .collect();
        if urls.is_empty() {
            continue;
        }
        let text = |key: &str| {
            server
                .get(key)
                .and_then(serde_json::Value::as_str)
                .unwrap_or_default()
                .to_string()
        };
        servers.push(RTCIceServer {
            urls,
            username: text("username"),
            credential: text("credential"),
        });
    }
    if servers.is_empty() {
        servers.push(RTCIceServer {
            urls: vec!["stun:stun.l.google.com:19302".to_owned()],
            ..Default::default()
        });
    }
    servers
}
