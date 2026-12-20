//! Wayland: the screen comes from the desktop's screen-sharing portal, as a PipeWire stream.

use std::os::fd::OwnedFd;

use ashpd::desktop::screencast::{CursorMode, Screencast, SelectSourcesOptions, SourceType};
use ashpd::desktop::{PersistMode, Session};

pub struct Cast {
    pub proxy: Screencast,
    pub session: Session<Screencast>,
    pub node: u32,
    pub fd: OwnedFd,
    pub size: Option<(i32, i32)>,
    /// Lets the next recording skip the "which screen?" question.
    pub restore_token: Option<String>,
}

const NO_PORTAL: &str = "The screen-sharing portal isn't answering. On Hyprland it's \
    xdg-desktop-portal-hyprland: install it, then check `systemctl --user status \
    xdg-desktop-portal-hyprland`";

fn problem(e: ashpd::Error) -> String {
    format!("The screen-sharing portal said no ({e}).")
}

/// Asks the portal for the screen (once; after that the saved token answers for us).
pub async fn start(restore_token: Option<String>) -> Result<Cast, String> {
    // Asks the portal something small first: a desktop without a working screen-sharing portal
    // fails this within seconds, where the real request would wait forever.
    let check = async {
        let proxy = Screencast::new().await.map_err(|e| format!("{NO_PORTAL} ({e})"))?;
        let kinds = proxy.available_source_types().await.map_err(|e| format!("{NO_PORTAL} ({e})"))?;
        Ok::<_, String>((proxy, kinds))
    };
    let (proxy, kinds) = tokio::time::timeout(std::time::Duration::from_secs(10), check)
        .await
        .map_err(|_| format!("{NO_PORTAL}."))??;
    if !kinds.contains(SourceType::MONITOR) {
        return Err("This desktop's screen-sharing portal can't share a whole screen.".to_owned());
    }
    let session = proxy.create_session(Default::default()).await.map_err(problem)?;
    let mut options = SelectSourcesOptions::default()
        .set_cursor_mode(CursorMode::EMBEDDED)
        .set_sources(SourceType::MONITOR)
        .set_multiple(false)
        .set_persist_mode(PersistMode::ExplicitlyRevoked);
    if let Some(token) = restore_token.as_deref() {
        options = options.set_restore_token(token);
    }
    proxy.select_sources(&session, options).await.map_err(problem)?;
    let streams = proxy
        .start(&session, None, Default::default())
        .await
        .map_err(problem)?
        .response()
        .map_err(|e| match e {
            ashpd::Error::Response(ashpd::desktop::ResponseError::Cancelled) => {
                "No screen was chosen, so nothing was recorded.".to_owned()
            }
            _ => "The screen-sharing portal couldn't share the screen, so nothing was recorded. \
                  Its log may say why: journalctl --user -b -u xdg-desktop-portal-hyprland"
                .to_owned(),
        })?;
    let Some(stream) = streams.streams().first() else {
        return Err("No screen was chosen, so nothing was recorded.".to_owned());
    };
    let node = stream.pipe_wire_node_id();
    let size = stream.size();
    let restore_token = streams.restore_token().map(str::to_owned);
    let fd = proxy.open_pipe_wire_remote(&session, Default::default()).await.map_err(problem)?;
    Ok(Cast { proxy, session, node, fd, size, restore_token })
}
