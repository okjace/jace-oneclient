//! Settings, kept as `key=value` lines in the config folder (jace-record/settings.conf).

use std::fs;
use std::path::PathBuf;

#[derive(Clone, Debug)]
pub struct Settings {
    /// Frames a second: 30 (lighter) or 60.
    pub fps: u32,
    /// Record the microphone too.
    pub mic: bool,
    /// Record what the computer plays (games, music, calls).
    pub computer_sound: bool,
    /// The start/stop shortcut, like ctrl+alt+r.
    pub hotkey: String,
    /// Lets the screen-sharing portal skip asking again (Linux, Wayland).
    pub restore_token: Option<String>,
}

impl Default for Settings {
    fn default() -> Self {
        Settings { fps: 30, mic: true, computer_sound: true, hotkey: "ctrl+alt+r".into(), restore_token: None }
    }
}

pub fn path() -> Option<PathBuf> {
    dirs::config_dir().map(|d| d.join("jace-record").join("settings.conf"))
}

impl Settings {
    pub fn load() -> Settings {
        let mut s = Settings::default();
        let Some(text) = path().and_then(|p| fs::read_to_string(p).ok()) else { return s };
        // Files from before version 2 had the microphone off by default: turn it on once.
        let old = !text.lines().any(|l| l.trim() == "version=2");
        for line in text.lines() {
            let Some((key, value)) = line.split_once('=') else { continue };
            let value = value.trim();
            match key.trim() {
                "fps" => s.fps = if value == "60" { 60 } else { 30 },
                "mic" => s.mic = old || value == "true",
                "computer_sound" => s.computer_sound = value != "false",
                "hotkey" if !value.is_empty() => s.hotkey = value.to_owned(),
                "restore_token" if !value.is_empty() => s.restore_token = Some(value.to_owned()),
                _ => {}
            }
        }
        s
    }

    pub fn save(&self) {
        let Some(p) = path() else { return };
        if let Some(dir) = p.parent() {
            let _ = fs::create_dir_all(dir);
        }
        let text = format!(
            "version=2\nfps={}\nmic={}\ncomputer_sound={}\nhotkey={}\nrestore_token={}\n",
            self.fps,
            self.mic,
            self.computer_sound,
            self.hotkey,
            self.restore_token.as_deref().unwrap_or("")
        );
        let tmp = p.with_extension("conf.tmp");
        if fs::write(&tmp, text).is_ok() {
            let _ = fs::rename(&tmp, &p);
        }
    }
}
