# Jace Record

A small program that records your whole screen, with the computer's sound and your microphone,
without slowing your game down. It sits in the tray (or the menu bar on a Mac) and records into
`Videos/Jace Record` (`Movies/Jace Record` on a Mac), where the Jace Record mod in Minecraft lists
the recordings too.

## Using it

- **Start or stop:** left-click the tray icon, press **Ctrl+Alt+R**, or pick *Start recording*
  from the tray menu (right-click). The icon turns red while it records.
- **Settings in the menu:** Microphone, Computer sound, 60 frames a second (30 is lighter).
- **From a terminal or a key binding:** `jace-record toggle` (also `start`, `stop`, `quit`).
- **Edit:** *Edit recordings…* in the tray menu, or `jace-record edit`, opens the editor in
  your web browser. Pick a recording, split it (**S**), cut parts out (**Delete**), trim the
  start and end (**I** and **O**), set the game and microphone volume, then *Export a copy*.
  The copy is saved next to the recording as "(edited)"; the recording itself isn't changed.

## Sound

The microphone and the computer's sound are recorded at 48 kHz. The microphone is cleaned up
as it records (low rumble cut, steady background hiss reduced, quiet speech brought up), and
each is also kept on a track of its own, so the editor can change how loud each one is later.
Players play the first track, which has both mixed.

It needs **ffmpeg** on the computer:

- Linux: `sudo pacman -S ffmpeg gst-plugin-pipewire` (Arch) or `sudo apt install ffmpeg
  gstreamer1.0-pipewire` (Debian, Ubuntu). GStreamer's PipeWire plugin is only needed on Wayland.
- Windows: `winget install ffmpeg`
- macOS: `brew install ffmpeg`

## Why it doesn't slow games

It does nothing until you start recording. Then the work happens in ffmpeg at a lower priority
than your game, encoded by the graphics card when it can (VA-API, NVENC, Quick Sync, AMF,
VideoToolbox), and with x264 on two threads only when there's no hardware encoder.

## Linux

- **Wayland** (Hyprland, Sway, KDE, GNOME…): the screen comes from the desktop's screen-sharing
  portal. The first recording asks which screen; after that it remembers. Needs
  `xdg-desktop-portal` and the one for your desktop (such as `xdg-desktop-portal-hyprland`).
- **The shortcut on Wayland:** KDE and GNOME 48+ give Jace Record its Ctrl+Alt+R through their
  shortcuts portal (they may ask once). On Hyprland, Sway, niri and others, bind a key to
  `jace-record toggle` in the desktop's config, for example
  `bind = CTRL ALT, R, exec, jace-record toggle` (Hyprland) or
  `bindsym Ctrl+Alt+r exec jace-record toggle` (Sway).
- **X11:** recorded straight with ffmpeg; Ctrl+Alt+R works as is.
- **Tray:** a StatusNotifier tray (Waybar's `tray` module, KDE, GNOME with the AppIndicator
  extension).
- **Sound:** PipeWire or PulseAudio.

To install: copy `jace-record` to `~/.local/bin/` and `jace-record.desktop` to
`~/.local/share/applications/`. To start it with your desktop, add `exec-once = jace-record`
(Hyprland) or `exec jace-record` (Sway).

## Windows

The screen is recorded with Desktop Duplication. For the computer's sound, turn on **Stereo Mix**
in Sound settings (Recording devices); without it only the microphone is recorded.

## macOS

The first time, right-click *Jace Record* and pick **Open** (it isn't signed with an Apple
account). Allow **Screen Recording** (and Microphone, if you turn it on) in System Settings,
Privacy & Security. macOS doesn't share the computer's sound with recorders unless an extra sound
device such as BlackHole is set up.

## Settings file

`~/.config/jace-record/settings.conf` on Linux (the usual config folder elsewhere):
`fps`, `mic`, `computer_sound` and `hotkey` (like `ctrl+alt+r` or `shift+f9`).
