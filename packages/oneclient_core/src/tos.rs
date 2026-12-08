use serde::{Deserialize, Serialize};

use crate::LauncherResult;
use oneclient_common::constants;
use oneclient_net::RequestClient;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TermsDocument {
    pub version: u32,
    #[serde(default)]
    pub privacy_version: Option<u32>,
    #[serde(default)]
    pub updated_at: Option<String>,
    pub terms: String,
    #[serde(default)]
    pub privacy: Option<String>,
    #[serde(default)]
    pub terms_url: Option<String>,
    #[serde(default)]
    pub privacy_url: Option<String>,
}

impl TermsDocument {
    pub fn terms_url(&self) -> &str {
        self.terms_url
            .as_deref()
            .filter(|url| !url.trim().is_empty())
            .unwrap_or(constants::TOS_URL)
    }

    pub fn privacy_url(&self) -> &str {
        self.privacy_url
            .as_deref()
            .filter(|url| !url.trim().is_empty())
            .unwrap_or(constants::PRIVACY_URL)
    }

    pub fn privacy_version(&self) -> u32 {
        self.privacy_version.unwrap_or(self.version)
    }

    pub fn privacy_body(&self) -> Option<&str> {
        self.privacy
            .as_deref()
            .filter(|body| !body.trim().is_empty())
    }
}

/// Jace OneClient's own notice. It is built in rather than downloaded, so the app never
/// asks anyone to accept another company's terms.
const JACE_TERMS: &str = "\
Jace OneClient is free software under the GNU General Public License, version 3. \
It is a fork of OneClient by Polyfrost and its contributors. Polyfrost does not run \
or support this version.

Jace OneClient connects to these services:

- Jace Social (jace-social.vercel.app), for friends, messages and your online status. \
It signs you in with your Minecraft account; your password and Minecraft token are never sent to Jace.
- Microsoft, Xbox and Mojang, to sign in to Minecraft and download the game.
- Modrinth and CurseForge, to find and download mods.
- Polyfrost's public version and loader lists, which say which versions and mod loaders exist.

Declining turns Jace Social off in this app. You can still play.";

#[allow(clippy::unused_async)]
#[tracing::instrument(level = "debug", skip(_net))]
pub async fn fetch_terms(_net: &RequestClient) -> LauncherResult<TermsDocument> {
    Ok(TermsDocument {
        version: 1,
        privacy_version: Some(1),
        updated_at: Some("2026-12-08".to_string()),
        terms: JACE_TERMS.to_string(),
        privacy: None,
        terms_url: Some(constants::TOS_URL.to_string()),
        privacy_url: Some(constants::PRIVACY_URL.to_string()),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_minimal_document() {
        let raw = br###"{"version":2,"terms":"## Terms\n\nBe nice."}"###;
        let document: TermsDocument = serde_json::from_slice(raw).unwrap();

        assert_eq!(document.version, 2);
        assert_eq!(document.terms, "## Terms\n\nBe nice.");
        assert_eq!(document.terms_url(), constants::TOS_URL);
        assert_eq!(document.privacy_url(), constants::PRIVACY_URL);
    }

    #[test]
    fn privacy_version_falls_back_to_terms_version() {
        let raw = br#"{"version":4,"terms":"x"}"#;
        let document: TermsDocument = serde_json::from_slice(raw).unwrap();

        assert_eq!(document.privacy_version(), 4);
        assert_eq!(document.privacy_body(), None);
    }

    #[test]
    fn privacy_version_is_independent_when_published() {
        let raw = br###"{"version":4,"privacy_version":2,"terms":"x","privacy":"## Privacy"}"###;
        let document: TermsDocument = serde_json::from_slice(raw).unwrap();

        assert_eq!(document.version, 4);
        assert_eq!(document.privacy_version(), 2);
        assert_eq!(document.privacy_body(), Some("## Privacy"));
    }

    #[test]
    fn blank_privacy_body_is_treated_as_absent() {
        let raw = br#"{"version":1,"terms":"x","privacy":"   "}"#;
        let document: TermsDocument = serde_json::from_slice(raw).unwrap();

        assert_eq!(document.privacy_body(), None);
    }

    #[test]
    fn document_urls_override_constants() {
        let raw = br#"{"version":1,"terms":"x","terms_url":"https://example.com/tos","privacy_url":"  "}"#;
        let document: TermsDocument = serde_json::from_slice(raw).unwrap();

        assert_eq!(document.terms_url(), "https://example.com/tos");
        assert_eq!(document.privacy_url(), constants::PRIVACY_URL);
    }
}
