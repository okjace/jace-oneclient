//! Small Jace mods, each in mods/<name> and each with its own switch in a cluster's
//! settings: Jace Social HUD (friends online and message pop-ups) and Jace Server Mods (lets a
//! server with the Jace Server Mods plugin offer mods, which the player chooses to install). Only what OneClient doesn't
//! already have (it has zoom, keystrokes and screenshot tools of its own). Bundled in the app, one jar per Minecraft version, and
//! the right one is copied into a cluster's mods folder when it's turned on. Fabric only; they
//! need Fabric API.

use std::io;
use std::path::Path;

// Each JARS: (the Minecraft version a jar was built for, the jar), listed by build.rs
mod social_hud {
    include!(concat!(env!("OUT_DIR"), "/jace_social_hud_jars.rs"));
    // the generated list is private to this module
    pub(super) const BUILT: &[(&str, &[u8])] = JARS;
}

mod server_mods {
    include!(concat!(env!("OUT_DIR"), "/jace_server_mods_jars.rs"));
    pub(super) const BUILT: &[(&str, &[u8])] = JARS;
}

mod server_plugin {
    include!(concat!(env!("OUT_DIR"), "/jace_server_mods_plugin.rs"));
    pub(super) const JAR: Option<&[u8]> = PLUGIN;
}

/// The name the server plugin is saved under.
pub const SERVER_PLUGIN_FILE: &str = "JaceServerMods.jar";

/// This build has the Jace Server Mods server plugin in it, to save for a server.
pub fn server_plugin_bundled() -> bool {
    server_plugin::JAR.is_some()
}

/// Writes the server plugin to `path` (a .jar the player picked).
pub fn save_server_plugin(path: &Path) -> io::Result<()> {
    let jar = server_plugin::JAR.ok_or_else(|| io::Error::other("this build doesn't include the server plugin"))?;
    if let Some(dir) = path.parent() {
        std::fs::create_dir_all(dir)?;
    }
    std::fs::write(path, jar)
}

/// The versions the mods are made for (mods/<name>/versions).
const MADE_FOR: [&str; 2] = ["26.3", "26.4"];

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum JaceMod {
    SocialHud,
    ServerMods,
}

impl JaceMod {
    pub const ALL: [Self; 2] = [Self::SocialHud, Self::ServerMods];

    fn jars(self) -> &'static [(&'static str, &'static [u8])] {
        match self {
            Self::SocialHud => social_hud::BUILT,
            Self::ServerMods => server_mods::BUILT,
        }
    }

    /// The name in the mods folder.
    pub fn file_name(self) -> &'static str {
        match self {
            Self::SocialHud => "jace-social-hud.jar",
            Self::ServerMods => "jace-server-mods.jar",
        }
    }

    /// For log lines.
    pub fn name(self) -> &'static str {
        match self {
            Self::SocialHud => "Jace Social HUD",
            Self::ServerMods => "Jace Server Mods",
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
            Self::SocialHud => "oneclient.cluster.settings.social_hud.title",
            Self::ServerMods => "oneclient.cluster.settings.server_mods.title",
        }
    }

    pub fn description_key(self) -> &'static str {
        match self {
            Self::SocialHud => "oneclient.cluster.settings.social_hud.description",
            Self::ServerMods => "oneclient.cluster.settings.server_mods.description",
        }
    }

    pub fn not_bundled_key(self) -> &'static str {
        match self {
            Self::SocialHud => "oneclient.cluster.settings.social_hud.not_bundled",
            Self::ServerMods => "oneclient.cluster.settings.server_mods.not_bundled",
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
