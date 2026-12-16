//! The Jace Menus mod (mods/jace-menus): move, hide and rename Minecraft's menu buttons in
//! game. Bundled in the app, one jar per Minecraft version, and the right one is copied into a
//! cluster's mods folder when it's turned on.

use std::io;
use std::path::Path;

// JARS: (the Minecraft version a jar was built for, the jar), listed by build.rs
include!(concat!(env!("OUT_DIR"), "/jace_menus_jars.rs"));

const FILE_NAME: &str = "jace-menus.jar";

/// This build has the mod in it (for some version).
pub fn bundled() -> bool {
    !JARS.is_empty()
}

/// The Minecraft versions one jar runs on: 26.x jars cover their whole line (the 26.1.2 jar
/// runs on 26.1 to 26.1.x), older ones only the version they were built for. The same rule
/// is in mods/jace-menus (minecraft_range).
fn fits(built_for: &str, mc_version: &str) -> bool {
    if built_for.starts_with("26.") {
        let line = built_for.splitn(3, '.').take(2).collect::<Vec<_>>().join(".");
        mc_version == line || mc_version.starts_with(&format!("{line}."))
    } else {
        mc_version == built_for
    }
}

/// The jar for this Minecraft version, if this build has one.
fn jar_for(mc_version: &str) -> Option<&'static [u8]> {
    JARS.iter()
        .find(|(built_for, _)| fits(built_for, mc_version))
        .map(|(_, jar)| *jar)
}

/// There is a jar for this Minecraft version. Before CI adds the jars (a local build) the
/// versions the mod is made for still count, so the switch says the build lacks it.
pub fn supports(mc_version: &str) -> bool {
    const MADE_FOR: [&str; 8] = ["1.8.9", "1.21.1", "1.21.10", "1.21.11", "26.1.2", "26.2", "26.3", "26.4"];
    jar_for(mc_version).is_some() || MADE_FOR.iter().any(|built_for| fits(built_for, mc_version))
}

/// 1.8.9 runs on Ornithe, where the mod needs no Fabric API.
pub fn needs_fabric_api(mc_version: &str) -> bool {
    mc_version != "1.8.9"
}

pub fn installed(mods_dir: &Path) -> bool {
    mods_dir.join(FILE_NAME).exists()
}

/// Swaps an installed copy for the one in this build when they differ, so a cluster gets
/// the editor's new features after the app updates. Run before each launch.
pub fn refresh(mods_dir: &Path, mc_version: &str) -> io::Result<bool> {
    let (Some(jar), path) = (jar_for(mc_version), mods_dir.join(FILE_NAME)) else {
        return Ok(false);
    };
    match std::fs::read(&path) {
        Ok(current) if current != jar => {
            set_installed(mods_dir, mc_version, true)?;
            Ok(true)
        }
        _ => Ok(false),
    }
}

/// Fabric API is in the mods folder (the mod needs it).
pub fn has_fabric_api(mods_dir: &Path) -> bool {
    std::fs::read_dir(mods_dir).is_ok_and(|entries| {
        entries.flatten().any(|entry| {
            let name = entry.file_name().to_string_lossy().to_ascii_lowercase();
            name.starts_with("fabric-api") && name.ends_with(".jar")
        })
    })
}

/// Adds or removes the mod. The changes people made in game stay in config/jace-menus.json.
pub fn set_installed(mods_dir: &Path, mc_version: &str, on: bool) -> io::Result<()> {
    let path = mods_dir.join(FILE_NAME);
    if on {
        let jar = jar_for(mc_version).ok_or_else(|| {
            io::Error::other(format!("this build doesn't include the menu editor for Minecraft {mc_version}"))
        })?;
        std::fs::create_dir_all(mods_dir)?;
        let temp = mods_dir.join(".jace-menus.jar.tmp");
        std::fs::write(&temp, jar)?;
        std::fs::rename(&temp, &path)
    } else {
        match std::fs::remove_file(&path) {
            Err(err) if err.kind() != io::ErrorKind::NotFound => Err(err),
            _ => Ok(()),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn versions() {
        assert!(fits("26.4", "26.4"));
        assert!(fits("26.4", "26.4.1"));
        assert!(!fits("26.4", "26.40"));
        assert!(!fits("26.4", "26.3"));
        assert!(fits("26.1.2", "26.1"));
        assert!(fits("26.1.2", "26.1.2"));
        assert!(!fits("26.1.2", "26.10"));
        assert!(fits("1.21.1", "1.21.1"));
        assert!(!fits("1.21.1", "1.21.10"));
        assert!(!fits("1.21.10", "1.21.1"));
        for v in ["1.8.9", "1.21.1", "1.21.10", "1.21.11", "26.1.2", "26.2", "26.3", "26.4", "26.4.1"] {
            assert!(supports(v), "{v}");
        }
        assert!(!supports("1.20.1"));
        assert!(!supports("1.21.5"));
        assert!(!needs_fabric_api("1.8.9"));
    }
}
