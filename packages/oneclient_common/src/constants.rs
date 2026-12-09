pub const DUMMY_REPLACE_NEWLINE: &str = "\n";

// Jace OneClient ships none of Polyfrost's service keys. Each one is read from the
// build environment (CI secrets or a local shell), and the feature that needs it
// stays off when it is missing (Microsoft sign-in falls back to Microsoft's own
// launcher ID instead, see oneclient_auth::msa). See docs/JACE.md.

/// Azure app (client) ID for "Sign in with Microsoft". It must be Jace's own app,
/// approved by Mojang for the Minecraft API (https://aka.ms/mce-reviewappid).
/// The JACE_MICROSOFT_CLIENT_ID environment variable at run time wins over the
/// one built in, so a build can be tested before an ID is baked in.
pub const BUILT_IN_MICROSOFT_CLIENT_ID: &str = match option_env!("JACE_MICROSOFT_CLIENT_ID") {
    Some(id) => id,
    None => "",
};
pub const MINECRAFT_SCOPES: &str = "XboxLive.SignIn XboxLive.offline_access";

/// Jace's Microsoft client ID, or None when this build has none (sign-in then uses
/// Microsoft's launcher ID).
#[must_use]
pub fn microsoft_client_id() -> Option<String> {
    std::env::var("JACE_MICROSOFT_CLIENT_ID")
        .ok()
        .map(|id| id.trim().to_string())
        .filter(|id| !id.is_empty())
        .or_else(|| {
            let id = BUILT_IN_MICROSOFT_CLIENT_ID.trim();
            (!id.is_empty()).then(|| id.to_string())
        })
}

/// CurseForge API key. Without one, CurseForge search and downloads are off and
/// Modrinth still works.
pub const CURSEFORGE_API_KEY: &str = match option_env!("JACE_CURSEFORGE_API_KEY") {
    Some(key) => key,
    None => "",
};
/// Discord application for Rich Presence. Without one, Rich Presence is off.
pub const DISCORD_CLIENT_ID: &str = match option_env!("JACE_DISCORD_CLIENT_ID") {
    Some(id) => id,
    None => "",
};

pub const MODRINTH_API_URL: &str = "https://api.modrinth.com";
pub const MODRINTH_CDN_PREFIX: &str = "https://cdn.modrinth.com/data/";
pub const CURSEFORGE_API_URL: &str = "https://api.curseforge.com/v1";
pub const CURSEFORGE_GAME_ID: u32 = 432;
// Public loader and version metadata that OneClient's authors (Polyfrost) host.
// Jace OneClient reads it and adds its own versions on top (see oneclient_core::versions).
pub const METADATA_API_URL: &str = "https://meta.polyfrost.org";
pub const MCLOGS_API_URL: &str = "https://api.mclo.gs/1";
pub const SKYCLIENT_BASE_URL: &str =
    "https://raw.githubusercontent.com/SkyblockClient/SkyblockClient-REPO/refs/heads/main/v1";
pub const META_URL_BASE: &str = "https://data-v2.polyfrost.org";
/// Jace Social's Terms of Service and Privacy Policy, and Jace's
pub const TOS_URL: &str = "https://jace-social.vercel.app/legal";
pub const PRIVACY_URL: &str = "https://jace-social.vercel.app/legal";
/// Jace Social: friends, messages and presence (it replaces Polyfrost's Poly+ backend)
/// Poly+, Polyfrost's service for friends and chat (on by default, as in OneClient)
pub const PLUS_BACKEND_URL: &str = "https://plus.polyfrost.org";
/// Polyfrost's terms and privacy policy, which cover Poly+
pub const POLYFROST_TERMS_URL: &str = "https://polyfrost.org/legal/terms";
pub const POLYFROST_PRIVACY_URL: &str = "https://polyfrost.org/legal/privacy";
/// Jace Social, which players can turn on next to Poly+
pub const JACE_SOCIAL_URL: &str = "https://jace-social.vercel.app";
pub const JACE_URL: &str = "https://jace.company";
pub const CRASH_DATA_URL: &str =
    "https://raw.githubusercontent.com/Polyfrost/CrashData/refs/heads/main/crashes.json";

/// Where the crash dialog sends people for help
pub const DISCORD_URL: &str = "https://jace-social.vercel.app";
pub const SOURCE_URL: &str = "https://github.com/okjace/jace-oneclient";
pub const UPSTREAM_URL: &str = "https://github.com/Polyfrost/OneLauncher";

/// Crash reports go nowhere unless a build sets its own Sentry project.
pub const SENTRY_DSN: Option<&str> = option_env!("JACE_SENTRY_DSN");

pub const LAUNCHER_LABEL: &str = concat!(
    "Jace OneClient v",
    env!("CARGO_PKG_VERSION"),
    cfg_select! {
        debug_assertions => " (debug)",
        _ => " (release)"
    }
);

pub const TARGET_OS: &str = cfg_select! {
    target_os = "windows" => "windows",
    target_os = "macos" => "osx",
    target_os = "linux" => "linux"
};

pub const NATIVE_ARCH: &str = cfg_select! {
    target_arch = "x86" => "32",
    target_arch = "x86_64" => "64",
    _ => "64"
};

pub const JAVA_BIN: &str = if cfg!(windows) { "javaw.exe" } else { "java" };

pub const ARCH_WIDTH: &str = if cfg!(target_pointer_width = "64") {
    "64"
} else {
    "32"
};

pub const LINE_ENDING: &str = if cfg!(windows) { "\r\n" } else { "\n" };
pub const CLASSPATH_SEPARATOR: &str = if cfg!(windows) { ";" } else { ":" };
