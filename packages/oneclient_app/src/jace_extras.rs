//! Four small Jace mods, each in mods/<name> and each with its own switch in a cluster's
//! settings: Jace Keystrokes (keys and clicks per second on screen), Jace Zoom (hold C),
//! Jace Social HUD (friends online and message pop-ups) and Jace Screenshots (copy, share or
//! open a screenshot in Jace Design). Bundled in the app, one jar per Minecraft version, and
//! the right one is copied into a cluster's mods folder when it's turned on. Fabric only; they
//! need Fabric API.

use std::io;
use std::path::Path;

// Each JARS: (the Minecraft version a jar was built for, the jar), listed by build.rs
mod keystrokes {
    include!(concat!(env!("OUT_DIR"), "/jace_keystrokes_jars.rs"));
    // the generated list is private to this module
    pub(super) const BUILT: &[(&str, &[u8])] = JARS;
}
mod zoom {
    include!(concat!(env!("OUT_DIR"), "/jace_zoom_jars.rs"));
    // the generated list is private to this module
    pub(super) const BUILT: &[(&str, &[u8])] = JARS;
}
mod social_hud {
    include!(concat!(env!("OUT_DIR"), "/jace_social_hud_jars.rs"));
    // the generated list is private to this module
    pub(super) const BUILT: &[(&str, &[u8])] = JARS;
}
mod screenshots {
    include!(concat!(env!("OUT_DIR"), "/jace_screenshots_jars.rs"));
    // the generated list is private to this module
    pub(super) const BUILT: &[(&str, &[u8])] = JARS;
}

/// The versions the mods are made for (mods/<name>/versions).
const MADE_FOR: [&str; 2] = ["26.3", "26.4"];

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum JaceMod {
    Keystrokes,
    Zoom,
    SocialHud,
    Screenshots,
}

impl JaceMod {
    pub const ALL: [Self; 4] = [Self::Keystrokes, Self::Zoom, Self::SocialHud, Self::Screenshots];

    fn jars(self) -> &'static [(&'static str, &'static [u8])] {
        match self {
            Self::Keystrokes => keystrokes::BUILT,
            Self::Zoom => zoom::BUILT,
            Self::SocialHud => social_hud::BUILT,
            Self::Screenshots => screenshots::BUILT,
        }
    }

    /// The name in the mods folder.
    pub fn file_name(self) -> &'static str {
        match self {
            Self::Keystrokes => "jace-keystrokes.jar",
            Self::Zoom => "jace-zoom.jar",
            Self::SocialHud => "jace-social-hud.jar",
            Self::Screenshots => "jace-screenshots.jar",
        }
    }

    /// For log lines.
    pub fn name(self) -> &'static str {
        match self {
            Self::Keystrokes => "keystrokes",
            Self::Zoom => "zoom",
            Self::SocialHud => "Jace Social HUD",
            Self::Screenshots => "screenshot",
        }
    }

    /// This build has the mod in it (for some version).
    pub fn bundled(self) -> bool {
        !self.jars().is_empty()
    }

    fn jar_for(self, mc_version: &str) -> Option<&'static [u8]> {
        self.jars()
            .iter()
            .find(|(built_for, _)| fits(built_for, mc_version))
            .map(|(_, jar)| *jar)
    }

    /// There is a jar for this Minecraft version (or, in a local build without the jars, the
    /// mod is made for it, so the switch can say the build lacks it).
    pub fn supports(self, mc_version: &str) -> bool {
        self.jar_for(mc_version).is_some() || MADE_FOR.iter().any(|built_for| fits(built_for, mc_version))
    }

    pub fn installed(self, mods_dir: &Path) -> bool {
        mods_dir.join(self.file_name()).exists()
    }

    /// Swaps an installed copy for the one in this build when they differ. Run before each launch.
    pub fn refresh(self, mods_dir: &Path, mc_version: &str) -> io::Result<bool> {
        let (Some(jar), path) = (self.jar_for(mc_version), mods_dir.join(self.file_name())) else {
            return Ok(false);
        };
        match std::fs::read(&path) {
            Ok(current) if current != jar => {
                self.set_installed(mods_dir, mc_version, true)?;
                Ok(true)
            }
            _ => Ok(false),
        }
    }

    /// Adds or removes the mod. Its settings stay in the cluster's config folder.
    pub fn set_installed(self, mods_dir: &Path, mc_version: &str, on: bool) -> io::Result<()> {
        let path = mods_dir.join(self.file_name());
        if on {
            let jar = self.jar_for(mc_version).ok_or_else(|| {
                io::Error::other(format!(
                    "this build doesn't include the {} mod for Minecraft {mc_version}",
                    self.name()
                ))
            })?;
            std::fs::create_dir_all(mods_dir)?;
            let temp = mods_dir.join(format!(".{}.tmp", self.file_name()));
            std::fs::write(&temp, jar)?;
            std::fs::rename(&temp, &path)
        } else {
            match std::fs::remove_file(&path) {
                Err(err) if err.kind() != io::ErrorKind::NotFound => Err(err),
                _ => Ok(()),
            }
        }
    }

    // The words in lang/en_us.json (t() takes only fixed keys)
    pub fn title_key(self) -> &'static str {
        match self {
            Self::Keystrokes => "oneclient.cluster.settings.keystrokes.title",
            Self::Zoom => "oneclient.cluster.settings.zoom.title",
            Self::SocialHud => "oneclient.cluster.settings.social_hud.title",
            Self::Screenshots => "oneclient.cluster.settings.screenshots.title",
        }
    }

    pub fn description_key(self) -> &'static str {
        match self {
            Self::Keystrokes => "oneclient.cluster.settings.keystrokes.description",
            Self::Zoom => "oneclient.cluster.settings.zoom.description",
            Self::SocialHud => "oneclient.cluster.settings.social_hud.description",
            Self::Screenshots => "oneclient.cluster.settings.screenshots.description",
        }
    }

    pub fn not_bundled_key(self) -> &'static str {
        match self {
            Self::Keystrokes => "oneclient.cluster.settings.keystrokes.not_bundled",
            Self::Zoom => "oneclient.cluster.settings.zoom.not_bundled",
            Self::SocialHud => "oneclient.cluster.settings.social_hud.not_bundled",
            Self::Screenshots => "oneclient.cluster.settings.screenshots.not_bundled",
        }
    }
}

/// Before a launch: every one of these mods that's in the mods folder becomes this build's copy.
pub fn refresh_all(mods_dir: &Path, mc_version: &str) {
    for kind in JaceMod::ALL {
        match kind.refresh(mods_dir, mc_version) {
            Ok(true) => tracing::info!("updated the {} mod", kind.name()),
            Ok(false) => {}
            Err(err) => tracing::warn!("couldn't update the {} mod: {err}", kind.name()),
        }
    }
}

/// A 26.x jar covers its whole line (the 26.4 jar runs on 26.4 and 26.4.x), as its
/// minecraft_range in mods/<name> says.
fn fits(built_for: &str, mc_version: &str) -> bool {
    mc_version == built_for || mc_version.starts_with(&format!("{built_for}."))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn versions() {
        assert!(fits("26.4", "26.4"));
        assert!(fits("26.4", "26.4.1"));
        assert!(!fits("26.4", "26.40"));
        assert!(!fits("26.3", "26.4"));
        for kind in JaceMod::ALL {
            assert!(kind.supports("26.3"));
            assert!(kind.supports("26.4.1"));
            assert!(!kind.supports("26.2"));
            assert!(!kind.supports("1.21.11"));
        }
    }
}
