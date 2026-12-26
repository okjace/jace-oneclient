# Jace OneClient for Minecraft Bedrock Edition

An overlay for **Minecraft Bedrock Edition 1.26.71.1 on Windows (64-bit)**, in the Jace
OneClient style: a mod menu, an FPS counter, keystrokes with clicks per second, a clock, a
session timer, toggle sprint and a HUD editor to move and resize them.

Everything it adds is drawn on your screen only. It does not change how the game plays: no
cheats, nothing that helps in fights or movement, and nothing that servers can see.

> **Not tested in the real game yet.** It is built and checked automatically on Windows
> against a stand-in program that draws with DirectX 11 and DirectX 12 like the game does,
> but nobody has run it inside Minecraft Bedrock yet. Treat this as a first test build.

## What's in the download

| File | What it is |
| --- | --- |
| `JaceOneClientBedrock.dll` | The overlay. It loads into the game. |
| `JaceInjector.exe` | Puts the overlay into the running game. |
| `README.md`, `CREDITS.md`, `LICENSE.txt`, `Outfit-OFL.txt` | This guide, credits and licences. |

## Install and run

1. Download the `JaceOneClient-Bedrock` zip and unzip it into a folder of its own, for
   example `Documents\JaceOneClient`. Keep `JaceInjector.exe` and `JaceOneClientBedrock.dll`
   together in that folder.
2. Right-click the zip *before* unzipping, choose **Properties**, and tick **Unblock** if you
   see it. (Windows marks downloaded files; unblocking stops warnings.)
3. Start Minecraft Bedrock and wait until you reach the title screen.
4. Double-click `JaceInjector.exe`. If the game isn't running it starts it and waits.
   Windows SmartScreen may warn because the program isn't signed: choose **More info**, then
   **Run anyway**. Some antivirus programs dislike injectors in general; if yours removes it,
   you'll need to allow it.
5. In the game, press **Right Shift** to open the menu.

You need to run the injector each time you start the game.

## Using it

- **Right Shift** opens and closes the menu. **Esc** also closes it. You can change the key
  in **Settings**.
- It's easiest to open the menu from the pause screen (press Esc in the game first), where
  the game lets go of the mouse.
- **Mods**: switch each HUD module on or off and pick its options.
- **Toggle sprint** (switch it on in **Mods**): walk forward and you sprint, without holding
  Ctrl. Press **Left Ctrl** in the game to turn it on or off; the HUD shows "Toggled" or "Off".
  It works by tapping the game's sprint key for you when you start walking (and every so
  often, to start sprinting again after you stop), exactly as if you pressed it yourself. If
  you changed Minecraft's sprint or forward key, set the same keys in its options. It only acts
  while the mouse pointer is hidden (playing, not in menus or chat); if it never kicks in,
  try switching off "Only while playing".
- **HUD**: click **Edit HUD layout**, then drag modules around and scroll over one to make it
  bigger or smaller. Click **Done** (or press Right Shift) when you're happy.
- **Settings**: accent colour, HUD background, menu and HUD size, menu key.
- **About**: versions, where the settings file is, and **Unload**, which takes the overlay
  out of the game without restarting it.

Settings are saved to `JaceOneClient.json` next to the DLL (or in
`%LOCALAPPDATA%\JaceOneClient` if that folder can't be written to).

## If something goes wrong

- *"Minecraft Bedrock isn't running"*: the injector looks for `Minecraft.Windows.exe`. Start
  the game first, then run the injector again.
- *"Couldn't open the game"*: right-click `JaceInjector.exe` and choose **Run as
  administrator**.
- Nothing shows up in the game: open the menu with Right Shift. If there is still nothing,
  the graphics hook didn't take; please report your Windows version and graphics card.
- The game crashes: delete `JaceOneClient.json` and try again, and report it.

## Not included yet

These need to read or change the game's own memory. That depends on exact addresses inside
1.26.71.1, which have to be found and checked against the real game files before they can be
added safely, so they are left for later:

- Zoom
- Real coordinates, direction and biome
- Armour and held-item status
- Server address / ping display
- Changing the field of view, brightness ("fullbright") or the game's own HUD

## Building it yourself

GitHub Actions builds it (`.github/workflows/bedrock.yml`). On Windows with Visual Studio 2022
and CMake:

```
cmake -S bedrock -B build -A x64
cmake --build build --config Release
```

## How it works (for the curious)

The DLL makes a small throwaway DirectX 11 and DirectX 12 device of its own to find where
Windows keeps the code for showing a frame (`IDXGISwapChain::Present`), and hooks it with
MinHook. Each frame, just before the game's picture is shown, it draws the overlay with Dear
ImGui. On DirectX 12 it draws through Microsoft's D3D11On12 layer. None of this depends on
the game's version; only the features in "Not included yet" would.
