//! Bundles Jace OneClient keeps for versions Polyfrost no longer has bundles for. Polyfrost
//! moved 26.4 on to 26.4.1 and took the 26.4 bundles down; Jace keeps 26.4 as its own version
//! (see oneclient_core's jace-versions.json), so it keeps the last 26.4 bundles Polyfrost
//! shipped, in the repository's `bundles/` folder. They only list Modrinth downloads.

use std::collections::HashMap;

use crate::bundles::manifest::{BundleManifest, RemoteBundleEntry};

const BASE: &str = "https://raw.githubusercontent.com/okjace/jace-oneclient/main/bundles";

/// (Minecraft version, loader, bundle file, its SHA-1)
const KEPT: &[(&str, &str, &str, &str)] = &[
    ("26.4", "fabric", "hud-26.4-fabric.mrpack", "5c580cf1a09199136ba86fffb368c3c92ff6d531"),
    ("26.4", "fabric", "performance-26.4-fabric.mrpack", "8cb2f461bc25bf2a9282f79ca46bc2fad8e7aa6a"),
    ("26.4", "fabric", "qol-26.4-fabric.mrpack", "afdf24cff653f4abf2cbb86643d970b333703521"),
    ("26.4", "fabric", "utility-26.4-fabric.mrpack", "86af29c92152bb26f1c59d8d62936191f44459c8"),
];

/// The kept bundles this catalog uses (those Polyfrost's list doesn't have).
pub(crate) fn kept_paths(manifest: &BundleManifest) -> Vec<String> {
    manifest
        .remote_paths()
        .into_iter()
        .map(|entry| entry.remote_path)
        .filter(|path| path.starts_with(BASE))
        .collect()
}

/// A kept bundle isn't in the catalog, or is hidden: never synced, or an older Jace
/// OneClient (one without this file) synced and hid it. Then the catalog is rebuilt even if
/// Polyfrost's list hasn't changed.
pub(crate) async fn kept_missing(db: &sqlx::SqlitePool, manifest: &BundleManifest) -> bool {
    for path in kept_paths(manifest) {
        match oneclient_db::dao::bundle::get_by_remote_path(db, &path).await {
            Ok(Some(row)) if row.hidden == 0 => {}
            _ => return true,
        }
    }
    false
}

/// Adds the kept bundles for any version and loader the downloaded list has none for.
pub(crate) fn add_kept(manifest: &mut BundleManifest) {
    let mut added: HashMap<(&str, &str), Vec<RemoteBundleEntry>> = HashMap::new();
    for (version, loader, file, sha1) in KEPT {
        let listed = manifest
            .versions
            .get(*version)
            .and_then(|loaders| loaders.get(*loader))
            .is_some_and(|entries| !entries.is_empty());
        if !listed {
            added.entry((version, loader)).or_default().push(RemoteBundleEntry {
                path: format!("{BASE}/{version}/{file}"),
                sha1: (*sha1).to_string(),
            });
        }
    }
    for ((version, loader), entries) in added {
        manifest
            .versions
            .entry(version.to_string())
            .or_default()
            .insert(loader.to_string(), entries);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fills_in_only_what_is_missing() {
        let mut manifest = BundleManifest::default();
        add_kept(&mut manifest);
        let entries = &manifest.versions["26.4"]["fabric"];
        assert_eq!(entries.len(), 4);
        assert!(entries[0].path.starts_with("https://raw.githubusercontent.com/okjace/"));

        let mut listed = BundleManifest::default();
        listed.versions.entry("26.4".into()).or_default().insert(
            "fabric".into(),
            vec![RemoteBundleEntry { path: "/x.mrpack".into(), sha1: "0".into() }],
        );
        add_kept(&mut listed);
        assert_eq!(listed.versions["26.4"]["fabric"].len(), 1);
    }
}
