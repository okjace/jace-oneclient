//! The Jace Record mod (mods/jace-record): records the game to a video (F8 on and off, F7 for
//! the Recordings screen, with a button to edit one in Jace Design). Bundled in the app, one
//! jar per Minecraft version, and the right one is copied into a cluster's mods folder when it's
//! turned on. It runs on Fabric and needs Fabric API, plus ffmpeg on the computer.

use std::io;
use std::path::Path;

// JARS: (the Minecraft version a jar was built for, the jar), listed by build.rs
include!(concat!(env!("OUT_DIR"), "/jace_record_jars.rs"));

const FILE_NAME: &str = "jace-record.jar";

/// The versions the mod is made for (mods/jace-record/versions).
const MADE_FOR: [&str; 2] = ["26.3", "26.4"];

/// This build has the mod in it (for some version).
pub fn bundled() -> bool {
    !JARS.is_empty()
}

/// A 26.x jar covers its whole line (the 26.4 jar runs on 26.4 and 26.4.x), as its
/// minecraft_range in mods/jace-record says.
fn fits(built_for: &str, mc_version: &str) -> bool {
    mc_version == built_for || mc_version.starts_with(&format!("{built_for}."))
}

fn jar_for(mc_version: &str) -> Option<&'static [u8]> {
    JARS.iter()
        .find(|(built_for, _)| fits(built_for, mc_version))
        .map(|(_, jar)| *jar)
}

/// There is a jar for this Minecraft version (or, in a local build without the jars, the
/// mod is made for it, so the switch can say the build lacks it).
pub fn supports(mc_version: &str) -> bool {
    jar_for(mc_version).is_some() || MADE_FOR.iter().any(|built_for| fits(built_for, mc_version))
}

pub fn installed(mods_dir: &Path) -> bool {
    mods_dir.join(FILE_NAME).exists()
}

/// Swaps an installed copy for the one in this build when they differ. Run before each launch.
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

/// Adds or removes the mod. Recordings stay in the cluster's recordings folder.
pub fn set_installed(mods_dir: &Path, mc_version: &str, on: bool) -> io::Result<()> {
    let path = mods_dir.join(FILE_NAME);
    if on {
        let jar = jar_for(mc_version).ok_or_else(|| {
            io::Error::other(format!("this build doesn't include the game recorder for Minecraft {mc_version}"))
        })?;
        std::fs::create_dir_all(mods_dir)?;
        let temp = mods_dir.join(".jace-record.jar.tmp");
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
        assert!(supports("26.3"));
        assert!(supports("26.4.1"));
        assert!(!supports("26.2"));
        assert!(!supports("1.21.11"));
    }
}
