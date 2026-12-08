pub const WINDOW_APP_ID: &str = "jace-oneclient";
pub const WINDOW_TITLE: &str = "Jace OneClient";

/// Jace's own update signing key (minisign public key, base64). Updates stay off in a
/// build without one, so the app never updates itself to something Jace didn't sign.
pub const UPDATER_PUBKEY: &str = match option_env!("JACE_UPDATER_PUBKEY") {
    Some(key) => key,
    None => "",
};
pub const UPDATER_ENDPOINT: &str =
    "https://github.com/okjace/jace-oneclient/releases/latest/download/latest.json";
pub const RELEASES_URL: &str = "https://github.com/okjace/jace-oneclient/releases/latest";
