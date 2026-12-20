//! The start/stop keyboard shortcut (Ctrl+Alt+R unless settings.conf says otherwise).
//!
//! - Windows, macOS and Linux on X11: a global shortcut through global-hotkey.
//! - Linux on Wayland: the desktop's global-shortcuts portal (KDE, GNOME 48+, Hyprland), which
//!   may ask once. Where the desktop has no such portal (Sway, for one), bind a key to
//!   `jace-record toggle` in the desktop's own settings instead.

use std::sync::Arc;

pub type OnPress = Arc<dyn Fn() + Send + Sync>;
/// How setting up the shortcut went, in plain words (may come a little later, from the portal).
pub type OnNote = Arc<dyn Fn(String) + Send + Sync>;

/// Keeps the shortcut working while it's alive.
pub struct Hotkey {
    #[allow(dead_code)]
    keep: Option<Box<dyn std::any::Any>>,
}

/// "ctrl+alt+r" for people → "control+alt+KeyR" for global-hotkey.
fn for_global_hotkey(text: &str) -> String {
    text.split('+')
        .map(|part| {
            let p = part.trim();
            if p.len() == 1 && p.chars().all(|c| c.is_ascii_alphabetic()) {
                format!("Key{}", p.to_ascii_uppercase())
            } else if p.len() == 1 && p.chars().all(|c| c.is_ascii_digit()) {
                format!("Digit{p}")
            } else {
                p.to_owned()
            }
        })
        .collect::<Vec<_>>()
        .join("+")
}

/// "ctrl+alt+r" → "CTRL+ALT+r", the portal's way of writing it.
#[cfg(target_os = "linux")]
fn for_portal(text: &str) -> String {
    text.split('+')
        .map(|part| {
            let p = part.trim();
            match p.to_ascii_lowercase().as_str() {
                "ctrl" | "control" => "CTRL".to_owned(),
                "alt" | "option" => "ALT".to_owned(),
                "shift" => "SHIFT".to_owned(),
                "super" | "logo" | "meta" | "cmd" | "command" => "LOGO".to_owned(),
                _ => p.to_ascii_lowercase(),
            }
        })
        .collect::<Vec<_>>()
        .join("+")
}

fn global(text: &str, on_press: OnPress, on_note: OnNote) -> Hotkey {
    use global_hotkey::hotkey::HotKey;
    use global_hotkey::{GlobalHotKeyEvent, GlobalHotKeyManager, HotKeyState};

    let Ok(key) = for_global_hotkey(text).parse::<HotKey>() else {
        on_note(format!("The shortcut \"{text}\" in settings.conf isn't one I know."));
        return Hotkey { keep: None };
    };
    let manager = match GlobalHotKeyManager::new() {
        Ok(m) => m,
        Err(e) => {
            on_note(format!("No keyboard shortcut ({e})."));
            return Hotkey { keep: None };
        }
    };
    if let Err(e) = manager.register(key) {
        on_note(format!("{} is taken by another program ({e}).", pretty(text)));
        return Hotkey { keep: None };
    }
    let id = key.id();
    GlobalHotKeyEvent::set_event_handler(Some(move |e: GlobalHotKeyEvent| {
        if e.id == id && e.state == HotKeyState::Pressed {
            on_press();
        }
    }));
    on_note(format!("Shortcut: {}", pretty(text)));
    Hotkey { keep: Some(Box::new((manager, key))) }
}

/// "ctrl+alt+r" → "Ctrl+Alt+R"
pub fn pretty(text: &str) -> String {
    text.split('+')
        .map(|p| {
            let p = p.trim();
            let mut c = p.chars();
            match c.next() {
                Some(f) => f.to_uppercase().chain(c).collect(),
                None => String::new(),
            }
        })
        .collect::<Vec<_>>()
        .join("+")
}

#[cfg(target_os = "linux")]
pub fn register(text: &str, on_press: OnPress, on_note: OnNote) -> Hotkey {
    if std::env::var_os("WAYLAND_DISPLAY").is_none() {
        return global(text, on_press, on_note);
    }
    // The portal may ask first, so it works on its own thread and reports when it can.
    let trigger = for_portal(text);
    let fallback = "Your desktop has no shortcut portal: bind a key to `jace-record toggle` in its settings.";
    let spawned = std::thread::Builder::new().name("jace-record-shortcut".into()).spawn({
        let on_note = on_note.clone();
        move || {
            let Ok(rt) = tokio::runtime::Builder::new_current_thread().enable_all().build() else {
                on_note(fallback.into());
                return;
            };
            rt.block_on(async move {
                use ashpd::desktop::global_shortcuts::{GlobalShortcuts, NewShortcut};
                use futures_util::StreamExt;
                let setup = async {
                    let portal = GlobalShortcuts::new().await.ok()?;
                    let session = portal.create_session(Default::default()).await.ok()?;
                    let shortcut =
                        NewShortcut::new("toggle", "Start or stop recording").preferred_trigger(trigger.as_str());
                    let bound = portal
                        .bind_shortcuts(&session, &[shortcut], None, Default::default())
                        .await
                        .ok()?
                        .response()
                        .ok()?;
                    let keys = bound
                        .shortcuts()
                        .iter()
                        .find(|s| s.id() == "toggle")
                        .map(|s| s.trigger_description().to_owned())
                        .filter(|d| !d.is_empty());
                    let pressed = portal.receive_activated().await.ok()?;
                    Some((portal, session, keys, pressed))
                };
                let Some((_portal, _session, keys, mut pressed)) = setup.await else {
                    on_note(fallback.into());
                    return;
                };
                on_note(match keys {
                    Some(k) => format!("Shortcut: {k}"),
                    // Hyprland and others take the request but leave the key to their config
                    None => "Shortcut: set one in your desktop's settings, or bind a key to `jace-record toggle`".into(),
                });
                while let Some(a) = pressed.next().await {
                    if a.shortcut_id() == "toggle" {
                        on_press();
                    }
                }
            });
        }
    });
    if spawned.is_err() {
        on_note(fallback.into());
    }
    Hotkey { keep: None }
}

#[cfg(not(target_os = "linux"))]
pub fn register(text: &str, on_press: OnPress, on_note: OnNote) -> Hotkey {
    global(text, on_press, on_note)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names() {
        assert_eq!(for_global_hotkey("ctrl+alt+r"), "ctrl+alt+KeyR");
        assert_eq!(for_global_hotkey("shift+F9"), "shift+F9");
        assert_eq!(pretty("ctrl+alt+r"), "Ctrl+Alt+R");
        assert!(for_global_hotkey("ctrl+alt+r").parse::<global_hotkey::hotkey::HotKey>().is_ok());
        #[cfg(target_os = "linux")]
        assert_eq!(for_portal("ctrl+alt+r"), "CTRL+ALT+r");
    }
}
