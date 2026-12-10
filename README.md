# Jace OneClient

Jace OneClient is an open source Minecraft launcher. It is a fork of
[OneClient](https://github.com/Polyfrost/OneLauncher) by **Polyfrost and its contributors**,
changed to work with Jace:

- **Poly+ and Jace Social** for friends and chat: Poly+ as in OneClient, and Jace Social's friends, chats and group chats in the same list when you turn it on.
- **Minecraft 26.4** with Fabric, on top of the versions OneClient already offers.
- The Wardrobe for skins, capes and Poly+ cosmetics, as in OneClient (cosmetics are bought from
  Polyfrost). None of Polyfrost's service keys or branding; parties, cloud sync and cluster
  sharing stay hidden.
- Lighter on memory and CPU (see [docs/JACE.md](docs/JACE.md#speed-and-memory)).

The Jace Games Launcher can link your Minecraft account and open Jace OneClient, which stays a
separate program.

> Polyfrost does not make, run or support Jace OneClient. Please report problems with it
> [here](https://github.com/okjace/jace-oneclient/issues), not to Polyfrost.

## License and credit

Jace OneClient is free software under the **GNU General Public License, version 3 only**, the
same license as OneClient. See [LICENSE](LICENSE). OneClient is © 2023-2026 Polyfrost and
contributors; the changes for Jace are © 2026 Jace. [ATTRIBUTION.md](ATTRIBUTION.md) lists the
libraries and code OneClient builds on.

Polyfrost's logos, names and artwork are Polyfrost's and are not used as this app's branding.
The app's icons and pictures are Jace's own.

## Building

You need [Rust](https://rustup.rs) 1.97 or newer. On Linux you also need the usual graphics
and font libraries (on Debian or Ubuntu: `libfontconfig-dev libfreetype-dev libgl1-mesa-dev
libxkbcommon-dev libwayland-dev libdbus-1-dev`).

```sh
# Run it
cargo run -p oneclient_app --bin jace-oneclient

# A release build (target/release/jace-oneclient)
cargo build --release -p oneclient_app --bin jace-oneclient
```

Installers are made with [cargo-packager](https://github.com/crabnebula-dev/cargo-packager):

```sh
cargo install cargo-packager --locked
cargo packager --release -p oneclient_app --formats deb,appimage   # Linux
cargo packager --release -p oneclient_app --formats app,dmg        # macOS
cargo packager --release -p oneclient_app --formats nsis           # Windows
```

GitHub Actions builds all of them on every push ([.github/workflows/build.yml](.github/workflows/build.yml)).

### Settings a build can take

Each one is read when the app is built (`JACE_MICROSOFT_CLIENT_ID` also when it runs). A build
without one leaves that feature off (sign-in falls back as described).

| Variable | What it turns on |
| --- | --- |
| `JACE_MICROSOFT_CLIENT_ID` | Signing in with Jace's own Azure app, approved by Mojang. Without it, sign-in uses Microsoft's own Minecraft Launcher ID with a code at microsoft.com/link, which works today but isn't guaranteed. See [docs/JACE.md](docs/JACE.md#microsoft-sign-in). |
| `JACE_CURSEFORGE_API_KEY` | CurseForge search and downloads (Modrinth always works). |
| `JACE_DISCORD_CLIENT_ID` | Discord Rich Presence. |
| `JACE_UPDATER_PUBKEY` | Automatic updates from this repository's releases, signed with Jace's key. |
| `JACE_SENTRY_DSN` | Crash reports to a Sentry project of Jace's. |
| `JACE_SOCIAL_URL` | Point the app's Jace Social (Settings, Use Jace Social) at a local or test server (at run time). |

More about how it works, what changed from OneClient and why: [docs/JACE.md](docs/JACE.md).
