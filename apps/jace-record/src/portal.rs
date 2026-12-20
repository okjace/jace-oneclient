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

fn problem(e: ashpd::Error) -> String {
    format!("The screen-sharing portal said no ({e}).")
}

/// Asks the portal for the screen (once; after that the saved token answers for us).
pub async fn start(restore_token: Option<String>) -> Result<Cast, String> {
    let proxy = Screencast::new()
        .await
        .map_err(|e| format!("This desktop has no screen-sharing portal ({e}). Install xdg-desktop-portal and the one for your desktop."))?;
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
        .map_err(|_| "No screen was chosen, so nothing was recorded.".to_owned())?;
    let Some(stream) = streams.streams().first() else {
        return Err("No screen was chosen, so nothing was recorded.".to_owned());
    };
    let node = stream.pipe_wire_node_id();
    let size = stream.size();
    let restore_token = streams.restore_token().map(str::to_owned);
    let fd = proxy.open_pipe_wire_remote(&session, Default::default()).await.map_err(problem)?;
    Ok(Cast { proxy, session, node, fd, size, restore_token })
}
