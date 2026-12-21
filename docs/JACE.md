# Jace OneClient: how it works and what changed

Jace OneClient is a fork of OneClient ([Polyfrost/OneLauncher](https://github.com/Polyfrost/OneLauncher),
GPL-3.0-only), taken from upstream commit `77933b3a` (OneClient 2.14.1, December 2026).

## How OneClient is built

OneClient is no longer the Tauri and React app it once was. Polyfrost rewrote it in plain Rust:
the window is drawn by [Freya](https://freyaui.dev) (a Rust UI toolkit that draws with Skia), with
no web view. It is one Cargo workspace (`packages/*`, about 230,000 lines of Rust):

| Crate | What it does |
| --- | --- |
| `oneclient_app` | The program and all its screens (Freya). Binary: `jace-oneclient`. |
| `oneclient_core` | Clusters (instances), launching the game, settings, the version list, crash help |
| `oneclient_auth` | Microsoft, Xbox and Minecraft sign-in; offline accounts |
| `oneclient_mc` | Minecraft and mod-loader metadata, downloads, JVM arguments |
| `oneclient_java` | Finding and installing Java |
| `oneclient_content` | Mods: Modrinth, CurseForge, mod bundles |
| `oneclient_polyplus` | Was Poly+ (see below). Now Jace Social for friends and messages. |
| `oneclient_db` | SQLite (sqlx, prepared queries in `.sqlx/`) |
| `oneclient_net`, `polyio`, `oneclient_events`, … | HTTP, files, the event bus |

Build: `cargo build --release -p oneclient_app --bin jace-oneclient` (Rust 1.97 or newer). Skia
comes prebuilt, so no C++ toolchain is needed on the common systems. Installers come from
`cargo packager` (NSIS, app and DMG, deb and AppImage); its settings are in
`packages/oneclient_app/Cargo.toml`.

The release profile uses fat LTO and one codegen unit. That is slow to build and needs a lot of
memory, so CI and local test builds override it with thin LTO and 16 codegen units, which keeps
almost all of the speed:

```sh
CARGO_PROFILE_RELEASE_LTO=thin CARGO_PROFILE_RELEASE_CODEGEN_UNITS=16 \
  cargo build --release -p oneclient_app --bin jace-oneclient
```

## Microsoft sign-in

`packages/oneclient_auth/src/msa.rs`. OneClient signs in to Microsoft's consumer OAuth endpoint
(`login.microsoftonline.com/consumers/oauth2/v2.0`) as a public client with the scope
`XboxLive.SignIn XboxLive.offline_access`. It runs two flows at once and uses whichever finishes
first:

1. **Browser**: authorization code with PKCE, redirected to a loopback address
   (`http://127.0.0.1:<random port>`).
2. **Device code**: a code to type at microsoft.com/link.

The Microsoft token is then exchanged with Xbox Live (user token, then an XSTS token for
`rp://api.minecraftservices.com/`), and that with Minecraft services (`login_with_xbox`), which
gives the Minecraft token and profile. Refresh tokens are kept in `auth.json` in the app's
folder, readable only by the user.

**Whose app ID**: upstream ships Polyfrost's Azure app ID (`9419b7ee-…`). A fork must not sign
people in as Polyfrost, so Jace OneClient doesn't use it. Instead:

- With `JACE_MICROSOFT_CLIENT_ID` (set when it's built, as a GitHub Actions variable, or when it
  runs), it signs in with Jace's own Azure app, as above.
- Without one, it uses **Microsoft's own Minecraft Launcher app ID** (`00000000402b5328`) on the
  older `login.live.com` endpoints, the same fallback Jace Launcher uses. That ID's redirect can't
  come back to this app, so only the code sign-in works: "Sign in with browser" opens
  microsoft.com/link with the code already filled in. The Xbox ticket is sent without the `d=`
  prefix that Azure tokens need. Microsoft hasn't approved this ID for other launchers, so it
  could stop working at any time. Jace's own approved app ID is the lasting fix.

Accounts signed in one way refresh the same way only while the build keeps that setting. If a
build switches from the fallback to Jace's app ID, those accounts are asked to sign in again once.

### What Jace needs to register

1. In the [Azure portal](https://portal.azure.com) (Microsoft Entra ID, App registrations), make a
   new registration, for example "Jace OneClient":
   - Supported account types: **Personal Microsoft accounts only**.
   - Platform: **Mobile and desktop applications**, redirect URI `http://127.0.0.1` (the app
     listens on `http://127.0.0.1:<random port>`; Microsoft ignores the port for loopback
     addresses). If the portal won't take that form, add it in the app's Manifest under
     `replyUrlsWithType` with type `InstalledClient`. The device code flow works without it.
   - Under Authentication, turn on **Allow public client flows** (for the device code).
   - No client secret. The app is a public client.
2. Ask Mojang to allow the app to use the Minecraft API, with the form at
   <https://aka.ms/mce-reviewappid>. Until Mojang approves it, Xbox sign-in works but Minecraft's
   `login_with_xbox` refuses the app ("Invalid app registration"). Approval is per app ID and can
   take a while.
3. Put the app (client) ID in the GitHub variable `JACE_MICROSOFT_CLIENT_ID`. It is not a secret.
   To try a local build before that: `JACE_MICROSOFT_CLIENT_ID=<id> ./jace-oneclient`.

One app ID can serve both Jace OneClient and Jace Launcher. Jace Launcher (`jace/accounts.py`) also
uses an Azure ID from its settings when it has one, and otherwise Microsoft's launcher ID.

## Minecraft versions

OneClient doesn't keep its version list in the code. It downloads
`https://data-v2.polyfrost.org/oneclient/versions/metadata.json` (clusters by major version, each
with entries for a minor version, patch and loader), caches it, and shows those versions. Mod
loaders and game files come from Polyfrost's metadata mirror (`meta.polyfrost.org`, a copy of
Mojang's, Fabric's, NeoForge's and others' lists), falling back to Mojang directly for vanilla.
Version numbers from 26 on are written `26.x` (`oneclient_common::version::format_mc_version`).

Polyfrost's list ends at 26.3, so Jace OneClient keeps its own list too:
`packages/oneclient_core/assets/jace-versions.json`, merged into the downloaded one
(`VersionsManifest::with_jace_versions`). The downloaded list wins for anything both have.

**Minecraft 26.4** (checked against Mojang's version manifest on 2026-12-08, its release day):
release, main class `net.minecraft.client.main.Main`, **Java 25** (`java-runtime-epsilon`), the
same Java as 26.1 to 26.3, which OneClient already installs. Fabric Loader 0.20.1 supports it, and
Polyfrost's mirror already lists 26.4 for vanilla and Fabric. NeoForge had only `26.4.0.0-beta`,
which the mirror doesn't list yet, so 26.4 is offered with Fabric.

On 2026-12-17 Polyfrost moved 26.4 on to **26.4.1**: its list gained a rule moving 26.4 clusters
to 26.4.1, and its 26.4 bundles (HUD, Performance, QoL, Utility) were taken down. Jace OneClient
keeps **26.4 and 26.4.1 as separate versions**: rules that move a version listed in
`oneclient_core/assets/jace-versions.json` on to a later patch are dropped, and 26.4 keeps the
last 26.4 bundles Polyfrost shipped, kept in `bundles/26.4/` and added to the bundle list by
`oneclient_content/src/bundles/jace.rs` (they only list Modrinth downloads). 26.4 uses
26.4.1's name and picture.

To add a version later, add an entry to `jace-versions.json`.

## What "Poly+" was, and Jace Social

Nothing public explains Poly+ (also written PolyPlus). In the source it is Polyfrost's online
service and in-game mod, at `https://plus.polyfrost.org`:

- **Sign-in** the way Minecraft servers check players: the launcher gets a server ID, tells
  Mojang's session server it joined it, and Poly+ asks Mojang `hasJoined`. Poly+ then hands out
  its own token, which the launcher also passes to the Poly+ mod in the game.
- **Social**: friends, friend requests, blocking, direct and group chats, "special chat",
  presence and status, over REST (`/v1/groups`, `/social/...`) and a websocket (`/websocket`).
- **Parties and world invites**: game sessions shared through Epic Online Services, joined from
  the launcher.
- **Cosmetics** (paid): capes, wings, hats and other items, outfits, skins, particle colors, a
  store with checkout, gift codes and transactions (the Wardrobe page).
- **Cloud sync and cluster sharing**: clusters kept on Poly+ (`instances`).
- **Playtime** tracking, through the mod.

In Jace OneClient, friends and chat use **Poly+ and, if the player turns it on, Jace Social**:

- **Poly+ is on by default**, as in OneClient: friends, friend requests, blocking, direct
  and group chats, status, and the websocket that keeps them live (`poly_rest.rs`,
  `session.rs`, Polyfrost's code as it was). The Poly+ token is handed to the PolyPlus mod in
  the game, as before. The first-start terms say Polyfrost's terms and privacy policy cover it.
- **Jace Social is opt-in**: Settings, Launcher, **Use Jace Social**
  (`https://jace-social.vercel.app`, `jace.rs`, `jace_rest.rs`, `jace_session.rs`). It signs
  in the same Mojang way (`POST /api/v1/auth/start`, Mojang `session/minecraft/join`,
  `POST /api/v1/auth/finish`), so there is nothing extra to sign in to, and the Minecraft token
  never goes to Jace. It reads `/api/v1/friends` and `/api/v1/groups` every 20 seconds and
  reports presence every 2 minutes.
- **One list** (`rest.rs`): friends on both appear once; Jace Social's direct messages say
  "(Jace Social)"; its chats are numbered from 1,900,000,000 so they never clash with Poly+'s,
  and anything about a chat goes to the service it belongs to. New chats and groups go to
  Poly+, or to Jace Social when everyone in them is a Jace Social friend only. Friend requests
  go to both. Blocking is Poly+'s.
- **Calls run in the launcher** (`oneclient_polyplus/src/calls/`): the Call button in a Jace
  Social chat rings the friend, or joins a group chat's voice room, right in the app, and a bar
  at the bottom right of every screen shows it (answer or decline, mute, deafen, hang up, who's
  in the room). It's the same call as Jace Launcher's and the website's, so they can call each
  other: the signals go through Jace Social (`/api/v1/calls`, `/api/v1/channels/<id>/voice`,
  `/api/v1/voice/signal`), each side sends its whole description once it has its addresses,
  and the sound is Opus over WebRTC (webrtc-rs; microphone and speakers through cpal), straight
  between players or through Jace Social's TURN relay. Calls ring for 45 seconds; someone
  already busy answers with a hang-up. Incoming calls arrive over Jace Social's live events
  (Supabase Realtime, the player's inbox channel, `calls/live.rs`), which sign-in now keeps.
  Video isn't in the app: a friend's camera still works on the website. **Open Jace Social on
  the web** sits in the chat list. **Calling a friend needs no party or chat**: every friend in
  the Friends tab and every one-to-one chat's header has a Call button (`view/chat/call.rs`,
  greyed out while they're offline). A Jace Social friend rings on Jace Social; a Poly+ friend
  gets an invite to your Poly+ party (made if you have none, `calls::call_or_invite`), and a
  popup explains that Poly+ voice runs in game, with a button to start your game.
- **The link to the game** (`oneclient_polyplus/src/link.rs`): the app listens on 127.0.0.1
  (a random port) and starts games with `-Djacelauncher.link=PORT:TOKEN`, as Jace Launcher
  does; every request needs the `X-Jace-Token` header. The routes are Jace Launcher's call
  routes (`/call`, `/call/answer`, `/call/hangup`, `/call/mute`, `/voice/join`, `/voice/leave`,
  `/voice/mute`, `/voice/deafen`) plus Jace Social's lists for the mod below (`/social`,
  `/social/messages`, `/social/send`, `/social/edit`, `/social/delete`, `/social/read`,
  `/social/members`, `/social/dm`, `/social/call`, `/social/cosmetics`).
- **Jace Social in Poly+** (`mods/jace-social`, our own mod, one jar for 26.3 and 26.4: it uses
  no Minecraft code). CI builds it and the app bundles it, and before each launch the app copies
  it into any cluster whose mods folder has Poly+ (and takes it away where Poly+ went). It
  changes Poly+ 2.6.8 to 2.7.1 with ASM from a mixin plugin (`JaceSocialMixinPlugin`), and
  everything is guarded: anything it can't find is left as Poly+ made it.
  - **Voice without a party**: Poly+'s **Join voice** (and its key) makes a party for the call
    when you aren't in one, and the party goes away when you leave voice alone.
  - **Jace Social friends and chats** show in Poly+'s in-game friends list and chat, merged
    the same way as in the app (Jace Social chats keep their numbers from 1,900,000,000),
    through the link. Inviting a Jace Social-only friend to a party calls them instead.
  - **Call on every friend**: each friend's row in Poly+'s Social screens (the in-game Social
    tab, its overview and the lobby) has a phone button next to Message, the same kind of icon
    button (`assets/jace_social/phone.svg`, Feather's phone, MIT), and each friend's menu starts
    with **Call**. No party needed: a Jace Social friend rings on
    Jace Social (the launcher runs the call), anyone else gets a Poly+ voice call in a party made
    just for it, which they join from the invite (and which goes away when the call ends).
  - **Chat commands** in any chat: `/call` (a Jace Social call through the launcher, or a
    Poly+ party call in a Poly+ chat), `/hangup`, `/mute`. A friend calling shows as a Poly+
    notice with Answer and Decline; a call you're on shows one with Mute and Hang up.
  - **Your own cape**: upload a cape picture on Jace Social (website: Settings, My profile,
    **Add a Minecraft cape**; a PNG cape texture, 64x32 up to 2048x1024 HD, or up to 16 frames
    stacked for an animated one). Everyone with Jace Social and Poly+ sees it on you: the mod
    asks the launcher which players around you have one (`/social/cosmetics`, Jace Social's
    `GET /api/v1/cosmetics`), and when Poly+ picks someone's cape (`CapeResolver.decide`) it
    gets theirs, drawn by Poly+ like its own capes (elytra too). A Jace Social cape wins over
    Poly+'s and Mojang's. Hats aren't there yet: Poly+'s hats are 3D models from its own
    catalog, so they need a model format and a renderer of ours.
- Jace Social's `/api/v1/integrations/games/*` routes are server-to-server (a shared app key),
  so the app uses the player API.
- **Wardrobe**: Polyfrost's, as it was: Minecraft skins and capes (Mojang), plus Poly+
  cosmetics. Buying cosmetics opens Polyfrost's own checkout, so anything bought is paid to
  Polyfrost; nothing paid is unlocked here.
- **Menu editor** (`mods/jace-menus`, our own mod, for every version OneClient offers:
  1.8.9 on Ornithe, and 1.21.1, 1.21.10, 1.21.11 and 26.1 to 26.4 on Fabric): in game, an
  **Edit menu** button on the title screen and pause menu opens an editor to move, hide and
  rename any menu button (saved in `config/jace-menus.json`). CI builds one jar per version
  first and the app bundles them all; a cluster's Settings, Jace mods, **Menu editor** switch
  copies the one for its version into the cluster's mods folder (and adds Fabric API if it's
  missing; 1.8.9 needs none). The source is shared: `mods/jace-menus/src` with
  `//#if MC >= …` lines for what differs between versions, `versions/<version>` for each
  version's settings, and `legacy/` for 1.8.9, which is too different to share it.
  **Ctrl+E** on any menu edits it too, and Jace Menus' page in the Right Shift menu (OneConfig)
  has all its settings plus **Edit the title screen** and **Edit the pause menu**.
  In the OneClient lobby and the Poly+ menu, which Poly+ draws itself, the editor shows or hides
  each part instead (Mods buttons, Friends and chat, Cosmetics, Realms, and so on), using
  Poly+'s own settings while the game runs. OneClient's own **Main Menu (OneClient)** page is hidden from the
  Right Shift menu (and its search); all of its options (which main menu, each part to hide,
  menu frame rate, background and panorama) are on Jace Menus' page under **Main Menu**, read
  from and written to the same Poly+ settings. The lobby has no Edit button any more; its top row
  gets Jace Record's **Record** button instead, when Jace Record is installed
  (`company.jace.record.api.RecordApi`, reached by name).
  It also draws every button and slider in OneClient's navy look (in a world too), plays the
  lobby's music in every menu outside a world, and, on 26.x, draws the hotbar in that look and
  can move it (Hotbar sliders on its page; the hearts, food and experience bar move with it).
- **Game recorder** (`mods/jace-record`, our own mod, 26.3 and 26.4 on Fabric, built and
  bundled like the menu editor; a cluster's Settings, Jace mods, **Game recorder** switch):
  F8 starts and stops recording, a red dot shows while it records, and videos go to the
  cluster's `recordings` folder as MP4s, encoded by the computer's own ffmpeg (nothing bundled;
  errors in `logs/jace-record-ffmpeg.log`). F7 opens Recordings, where **Edit in Jace Design**
  hands a video to Jace Design. Both keys can be changed in Controls.
- **Small mods** (each `mods/<name>`, built like the menu editor, 26.3 and 26.4 on Fabric,
  bundled by `packages/oneclient_app/src/jace_extras.rs`; each has its own switch under a
  cluster's Settings, Jace mods, and its own page in the Right Shift menu (OneConfig)). Only
  what OneClient doesn't have already: its own mods cover zoom (Zoomify), keystrokes and
  screenshots (ScreenCapper), so ours were removed.
  - **Jace Social on screen** (`jace-social-hud`): three small panels in OneClient's navy look,
    each showing only when there's something in it: **Jace Social** (always there while Jace
    Social is on, so you can see it's connected, with your friends online; `GET /social`
    every 10 seconds), **Party** (your Poly+ party, read from Poly+'s PartyRepository)
    and **Call** (who you're calling or talking to, who's muted, how long; `GET /call` every 2
    seconds). With OneConfig they're in its HUD editor (OneConfig 1.12's `OneConfigHudWrapper`,
    the way it takes in Armor HUD and SkyHanni): moved, resized and switched off there, with a
    sample while the editor is open; the places are kept in `config/jace-social-hud.json`.
    Without OneConfig they sit in fixed places (left side, call at the top). A message makes
    OneConfig's own notification (else Minecraft's toast) with a soft ping. Chat-box commands
    (Fabric client commands, so they work on any server): `/call <friend>` (suggests friends'
    names), `/answer`, `/decline`, `/mute`, `/deafen`, `/hangup`; the Jace Social mod's `Api`
    does them. Jace Social goes
    through the same launcher link as the Jace Social mod, and nothing shows unless Jace Social
    answers (signed in and on), so a game started some other way shows no panels. To hide them:
    **Show Jace Social HUD** at the top of its Right Shift page, the "Show or hide Jace Social
    HUD" key (none to start with; set it in Controls; a notification says which), or each
    panel's switch, hide or delete in the HUD editor.
  - **Mods from servers** (`jace-server-mods`): lets a server with the Jace Server Mods plugin
    offer mods for the game. When you join, a screen in OneClient's look shows each mod's name,
    version, size, where it comes from and what the server says it does, under a red warning:
    "Only install mods from people you know and trust. A mod can do anything on your computer."
    Each has **Install** and **Don't install**; nothing is downloaded or installed until you
    press Install. Downloads are checked against the server's SHA-256 (and must be Fabric mods,
    64 MB at most), then go in through Hotwire's API when Hotwire is installed (its own
    first-time question is shown first if you haven't answered it), otherwise into the mods
    folder for the next start. When Hotwire says a restart is needed, it asks "Restart the game
    to finish installing <name>" with **Restart now** (closes the game and, on Linux and macOS,
    starts it again with the same command) and **Later**. The server's resource pack is asked
    about on the same screen instead of Minecraft's question (only when Minecraft would have
    asked: the server's "Server Resource Packs" is Prompt), with the server owner's words about
    it. Choices are kept per server in `config/jace-server-mods.json` (a mod by its exact jar,
    so a changed jar is asked about again); `/servermods` shows the list again and
    `/servermods forget` clears this server's choices. Downloads are kept in
    `config/jace-server-mods/downloads`. Server owners: see "Offering mods from your server".
- **Still off**: parties and world invites, cloud sync and cluster sharing; their screens stay
  hidden.
- "Custom Poly+ Endpoint" in Settings points Poly+ elsewhere; `JACE_SOCIAL_URL` does the same
  for Jace Social.

## Offering mods from your server

Players who use Jace OneClient (with **Mods from servers** on in the cluster's settings) can be
offered mods by your server. Nothing is installed without the player choosing it, and they see
everything you write about each mod, so write plainly what it does and why your server wants it.

1. Get the plugin: the `jace-server-mods-plugin` artifact of the "Jace Menus mod" workflow run
   (Actions tab), built from `mods/jace-server-mods/server-plugin` (or build it yourself:
   `cd mods/jace-server-mods && ./gradlew -p server-plugin build`). It works on Paper and
   Spigot (Bukkit's API only, Java 21 or newer).
2. Put the jar in your server's `plugins` folder and start the server once. It makes
   `plugins/JaceServerMods/config.yml` and an empty `plugins/JaceServerMods/mods/` folder.
3. List your mods in `config.yml`, under the Minecraft version they're for. The version is the
   player's game version, so with ViaVersion each player gets the list for their own version:
   `"26.4"` matches 26.4 and 26.4.x, and `"*"` matches every version.

   ```yaml
   server-name: "Jace's SMP"
   mods:
     "26.4":
       - id: cool-items
         name: "Cool Items"
         description: "Shows the server's custom items with their real models. Without it they look like paper."
         version: "1.2.0"
         file: cool-items-1.2.0+26.4.jar     # in plugins/JaceServerMods/mods/; the server sends it
     "26.3":
       - id: cool-items
         name: "Cool Items"
         description: "Shows the server's custom items with their real models."
         url: https://cdn.modrinth.com/data/XXXX/versions/YYYY/cool-items-1.2.0+26.3.jar
         sha256: 9f2c...   # the jar's SHA-256; left out, the plugin works it out once and logs it
   resource-pack:
     url: https://example.com/packs/server-pack.zip
     sha1: 3f786850e387550fdab836ed7e6dc881de23001b
     description: "Textures for the custom items and the spawn music."
   ```

   With `file`, the server sends the jar itself (in 30 KB pieces, `pieces-per-tick` sets the
   speed) and works out its SHA-256. With `url` (https only), the player's game downloads it.
   Either way the game refuses a jar whose SHA-256 doesn't match, that isn't a Fabric mod, or
   that's over 64 MB.
4. Run `/jaceservermods reload` (permission `jaceservermods.admin`, ops by default), and
   `/jaceservermods list` to check what each version gets (Jace Real Menus is added to that
   list when the plugin was built with it). The console logs each player's answers (installed,
   declined, failed).

For the resource pack, put its link and SHA-1 in `resource-pack.url` and `resource-pack.sha1`
and take it out of `server.properties`. The plugin then sends it right after the mod list, so
players with the mod are asked about the mods and the pack on one screen, with your
`description`. Players without the mod get it a few seconds after joining, with Minecraft's own
question. A pack left in `server.properties` still works, but Minecraft asks about it while the
player is joining, before the mods can be offered, so they're asked twice (the plugin logs this
at startup). If another plugin sends the pack, set `sent-by-a-plugin: true` and `required`. A
required pack still disconnects a player who says no, as in Minecraft.

### Real menus

The chest windows plugins use as menus (a store, a map picker) can open as real menus for
players who want them. **Jace Real Menus** (`mods/jace-real-menus`) comes inside the plugin, one
jar per Minecraft version, and the plugin offers it like any other mod (`real-menus.offer`, on by
default), so only players with Mods from servers are asked, and only the ones who install it see
real menus. Everyone else, Bedrock players included, keeps the chest windows.

A real menu shows each choice as a card with its item, its name and what its description says;
Back, Close and page arrows sit along the bottom, and **Show as chest** switches back. A row of
choices along the top (or down the left) with more under it is the menu's categories, shown as
tabs; the open one is the one that glints or says it's selected. A button with a hidden tooltip
shows by its name, and one button drawn over several slots shows once. A click is
the same click on the same slot, so the plugin behind the menu works as it did. Picture glyphs and
pack fonts in titles and names (the tricks that make a chest look like a custom menu) are left
out, since the real menu draws its own look.

A window counts as a menu when a plugin made it: real chests, barrels, hoppers, ender chests and
minecarts never do. A menu stays one when its plugin reopens it under a new title (to change the
background picture, say); for any window it wasn't told about, the game asks the plugin. With
`real-menus.log` on (the default), the console gets a `[menus]` line for each menu a player with
real menus opens and each slot they click, and the game log gets what each real menu held. If a plugin window is really storage (a backpack, a vault), add a word from its title to
`real-menus.keep-as-chests` so it stays a chest. `/jaceservermods preview [player]` opens a sample
menu with Games, Store and Maps tabs, to see the difference.

How it talks: plugin channel `jace:mods`; the messages are described in
`mods/jace-server-mods/src/main/java/company/jace/servermods/Net.java`. Real menus use
`jace:real_menus_3` (`mods/jace-real-menus/.../RealMenus.java`, package `company.jace.servermenus`).
1.0 used `jace:menus` and the mod id `jace_real_menus`; 1.1.0 used `jace:real_menus` and
`jace_real_menus_2`, and its package was `company.jace.menus`, the same as Jace Menus', which
crashed the game next to it. Each version has its own id, channel and package, so 1.1.1
(`jace_real_menus_3`) can be added through Hotwire next to either, and it sets their jars aside
when the game closes. Jace Menus' navy inventory leaves a window alone when its title has
resource-pack characters (U+E000 to U+F8FF), so a server's pack-drawn layout looks as designed. Players without the mods never hear
about any of it.

## Other things a fork must not ship

| Upstream had | Jace OneClient |
| --- | --- |
| Polyfrost's Azure, CurseForge, Discord and Sentry keys | None. Each comes from the build environment. Without them, CurseForge, Discord and Sentry are off, and sign-in uses Microsoft's launcher ID. |
| Self-update from Polyfrost's GitHub releases, checked with Polyfrost's key | Updates from `okjace/jace-oneclient` releases, only with `JACE_UPDATER_PUBKEY`. Off otherwise. |
| Polyfrost's terms, downloaded, to accept | A short built-in notice (`oneclient_core/src/tos.rs`) pointing to Jace Social's legal page |
| Data in `…/Polyfrost/OneClient`, `oneclient://` links, `org.polyfrost.*` IDs | `…/Jace/OneClient`, `jace-oneclient://`, `company.jace.*`. It never shares data with an installed OneClient. |
| Polyfrost's icons, logo and background (all rights reserved) | Jace's icon, a Jace wordmark and a new background |
| AUR, COPR, Flathub, Crowdin and SignPath publishing | Removed. One workflow builds every system (`.github/workflows/build.yml`). |

Still Polyfrost's, and public: the version list, loader mirror, mod bundles and version art
(`data-v2.polyfrost.org`, `meta.polyfrost.org`), translations (`translations.r2.polyfrost.org`,
which can still say "OneClient" or "Poly+" in languages other than English), and the crash
pattern list on GitHub. If Polyfrost ever objects, or Jace wants its own, these are the
`METADATA_API_URL` and `META_URL_BASE` constants in `oneclient_common/src/constants.rs`.

## Speed and memory

SPEED_SECTION

## The Jace Games Launcher

The Jace Games Launcher (MIT) doesn't include any OneClient code. It treats Jace OneClient as a
separate program:

- It finds the installed program (`jace-oneclient`, `Jace OneClient.app`, the AppImage, or the
  `JACE_ONECLIENT` environment variable) and lists it under "Found on this computer".
- **Link Minecraft account** starts `jace-oneclient --sign-in`, which opens the Accounts page (or
  brings an open Jace OneClient forward on it). Signing in happens in Jace OneClient.
- Jace OneClient writes `linked-account.json` in its folder (`<data dir>/Jace/OneClient`) whenever
  accounts change: the player's name and ID only, never a token. The launcher reads it to show
  "Linked Minecraft account: …".

## Updates

Jace OneClient updates itself from this repository's releases. On startup it reads
`latest.json` from the newest release and installs a newer version only if its file is
signed with Jace's update key.

- The public half of the key is the `JACE_UPDATER_PUBKEY` Actions variable, built into
  every copy. The private half and its password are the `JACE_UPDATER_PRIVATE_KEY` and
  `JACE_UPDATER_PRIVATE_KEY_PASSWORD` secrets. A backup is kept off GitHub by the owner.
  Without the private key no update can ever be signed, and copies in use can't be moved
  to a new key, so keep the backup safe.
- To release, set the version in `Cargo.toml` (for example 2.14.2), then push the tag
  `v2.14.2`. The build signs the Windows installer, the macOS `.app.tar.gz` files and the
  AppImage, and publishes them with `latest.json`. A tag that doesn't match `Cargo.toml`
  fails, because the app would never see it as newer.
- Only copies built with the key can update. Copies built earlier have to be replaced by hand once.
