//! The Jace Server Discovery mod (mods/jace-discovery): a Server Discovery button on Poly+'s
//! server list, with popular servers and servers players added (from Jace Social). It belongs
//! to Poly+'s server list, so like the Jace Social mod it's copied into any cluster whose mods
//! folder has Poly+, before launch, and taken away where Poly+ went. Fabric 26.3 and 26.4.

use std::io;
use std::path::Path;

// JARS: (Minecraft version, jar), listed by build.rs
include!(concat!(env!("OUT_DIR"), "/jace_discovery_jars.rs"));

const FILE_NAME: &str = "jace-discovery.jar";

/// A 26.x jar covers its whole line (the 26.4 jar runs on 26.4 and 26.4.x).
fn jar_for(mc_version: &str) -> Option<&'static [u8]> {
    JARS.iter()
        .find(|(built_for, _)| {
            mc_version == *built_for || mc_version.starts_with(&format!("{built_for}."))
        })
        .map(|(_, jar)| *jar)
}

fn has_polyplus(mods_dir: &Path) -> bool {
    std::fs::read_dir(mods_dir).is_ok_and(|entries| {
        entries.flatten().any(|entry| {
            let name = entry.file_name().to_string_lossy().to_ascii_lowercase();
            name.starts_with("polyplus") && name.ends_with(".jar")
        })
    })
}

/// Adds (or updates) the mod where Poly+ is; takes it away where Poly+ went.
pub fn refresh(mods_dir: &Path, mc_version: &str) -> io::Result<bool> {
    let path = mods_dir.join(FILE_NAME);
    let Some(jar) = jar_for(mc_version).filter(|_| has_polyplus(mods_dir)) else {
        if path.exists() && !has_polyplus(mods_dir) {
            std::fs::remove_file(&path)?;
        }
        return Ok(false);
    };
    if std::fs::read(&path).is_ok_and(|current| current == jar) {
        return Ok(false);
    }
    // a new file put in place, never written through an old one (it may be a link)
    let temp = mods_dir.join(".jace-discovery.jar.tmp");
    std::fs::write(&temp, jar)?;
    std::fs::rename(&temp, &path)?;
    Ok(true)
}
