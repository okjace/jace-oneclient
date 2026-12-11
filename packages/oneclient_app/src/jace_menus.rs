//! The Jace Menus mod (mods/jace-menus): move, hide and rename Minecraft's menu buttons in
//! game. Bundled in the app and copied into a cluster's mods folder when it's turned on.

use std::io;
use std::path::Path;

#[cfg(jace_menus_jar)]
const JAR: Option<&[u8]> = Some(include_bytes!(concat!(
    env!("CARGO_MANIFEST_DIR"),
    "/bundled/jace-menus.jar"
)));
#[cfg(not(jace_menus_jar))]
const JAR: Option<&[u8]> = None;

const FILE_NAME: &str = "jace-menus.jar";

/// This build has the mod in it.
pub fn bundled() -> bool {
    JAR.is_some()
}

/// The mod is made for Minecraft 26.4 on Fabric.
pub fn supports(mc_version: &str) -> bool {
    mc_version == "26.4" || mc_version.starts_with("26.4.")
}

pub fn installed(mods_dir: &Path) -> bool {
    mods_dir.join(FILE_NAME).exists()
}

/// Swaps an installed copy for the one in this build when they differ, so a cluster gets
/// the editor's new features after the app updates. Run before each launch.
pub fn refresh(mods_dir: &Path) -> io::Result<bool> {
    let (Some(jar), path) = (JAR, mods_dir.join(FILE_NAME)) else {
        return Ok(false);
    };
    match std::fs::read(&path) {
        Ok(current) if current != jar => {
            set_installed(mods_dir, true)?;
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
pub fn set_installed(mods_dir: &Path, on: bool) -> io::Result<()> {
    let path = mods_dir.join(FILE_NAME);
    if on {
        let jar = JAR.ok_or_else(|| io::Error::other("this build doesn't include the menu editor"))?;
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
    fn only_26_4() {
        assert!(supports("26.4"));
        assert!(supports("26.4.1"));
        assert!(!supports("26.3"));
        assert!(!supports("26.40"));
        assert!(!supports("1.21.11"));
    }
}
