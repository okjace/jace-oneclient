//! Jace Record: records the whole screen, with the computer's sound and the microphone, from a
//! tray icon or a keyboard shortcut, into Videos/Jace Record (where the Jace Record mod lists it
//! too). It stays out of the way of games: it sleeps until asked, and the recording itself runs
//! in ffmpeg at low priority with the graphics card's encoder.
//!
//! `jace-record` starts it in the tray. `jace-record toggle` (or start, stop, quit) tells a
//! running one what to do, or starts one that records straight away.

#![cfg_attr(windows, windows_subsystem = "windows")]

mod capture;
mod control;
#[cfg(target_os = "linux")]
mod dbus;
mod editor;
mod hotkey;
#[cfg(target_os = "linux")]
mod portal;
mod settings;

use std::path::Path;
use std::process::{Command as Process, Stdio};
use std::sync::Arc;

use tray_icon::menu::{CheckMenuItem, Menu, MenuEvent, MenuId, MenuItem, PredefinedMenuItem};
use tray_icon::{Icon, MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent};

use crate::control::Command;
use crate::settings::Settings;

/// Everything the app reacts to, in the order it happens.
pub enum Msg {
    Menu(MenuId),
    TrayClick,
    Shortcut,
    ShortcutNote(String),
    Control(Command),
    Capture(capture::Event),
}

type Bus = Arc<dyn Fn(Msg) + Send + Sync>;

#[derive(Clone, Copy, PartialEq, Eq)]
enum State {
    Idle,
    /// Asked to start; waiting for the screen (the portal may be asking which one).
    Starting,
    Recording,
    /// Asked to stop; finishing the video.
    Saving,
}

struct Items {
    record: MenuItem,
    status: MenuItem,
    mic: CheckMenuItem,
    sound: CheckMenuItem,
    fps60: CheckMenuItem,
    edit: MenuItem,
    folder: MenuItem,
    shortcut: MenuItem,
    quit: MenuItem,
}

struct App {
    bus: Bus,
    settings: Settings,
    state: State,
    recording: Option<capture::Handle>,
    quitting: bool,
    tray: Option<TrayIcon>,
    items: Option<Items>,
    shortcut_note: String,
    _hotkey: Option<hotkey::Hotkey>,
}

impl App {
    fn new(bus: Bus, settings: Settings) -> App {
        App {
            bus,
            settings,
            state: State::Idle,
            recording: None,
            quitting: false,
            tray: None,
            items: None,
            shortcut_note: String::new(),
            _hotkey: None,
        }
    }

    /// The tray icon, its menu and the shortcut (on the main thread, once the loop is running).
    fn setup(&mut self) {
        let s = &self.settings;
        let items = Items {
            record: MenuItem::new("Start recording", true, None),
            status: MenuItem::new("Ready", false, None),
            mic: CheckMenuItem::new("Microphone", true, s.mic, None),
            sound: CheckMenuItem::new("Computer sound", true, s.computer_sound, None),
            fps60: CheckMenuItem::new("60 frames a second", true, s.fps == 60, None),
            edit: MenuItem::new("Edit recordings…", true, None),
            folder: MenuItem::new("Open recordings folder", true, None),
            shortcut: MenuItem::new(format!("Shortcut: {}", hotkey::pretty(&s.hotkey)), false, None),
            quit: MenuItem::new("Quit Jace Record", true, None),
        };
        let menu = Menu::new();
        let sep = || PredefinedMenuItem::separator();
        let _ = menu.append_items(&[
            &items.record,
            &items.status,
            &sep(),
            &items.mic,
            &items.sound,
            &items.fps60,
            &sep(),
            &items.edit,
            &items.folder,
            &items.shortcut,
            &sep(),
            &items.quit,
        ]);

        let bus = self.bus.clone();
        MenuEvent::set_event_handler(Some(Arc::new(move |e: MenuEvent| bus(Msg::Menu(e.id)))));
        let bus = self.bus.clone();
        TrayIconEvent::set_event_handler(Some(move |e: TrayIconEvent| {
            if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = e {
                bus(Msg::TrayClick);
            }
        }));

        let builder = TrayIconBuilder::new()
            .with_id("jace-record")
            .with_title("Jace Record")
            .with_tooltip("Jace Record")
            .with_icon(icon(false))
            .with_menu(Box::new(menu));
        // a left click starts or stops recording; the menu is on the right button (macOS: the menu)
        #[cfg(not(target_os = "macos"))]
        let builder = builder.with_menu_on_left_click(false);
        match builder.build() {
            Ok(t) => self.tray = Some(t),
            Err(e) => eprintln!(
                "Jace Record: no tray icon ({e}). The shortcut and `jace-record toggle` still work."
            ),
        }
        self.items = Some(items);

        let bus = self.bus.clone();
        let press: hotkey::OnPress = Arc::new(move || bus(Msg::Shortcut));
        let bus = self.bus.clone();
        let note: hotkey::OnNote = Arc::new(move |n| bus(Msg::ShortcutNote(n)));
        self._hotkey = Some(hotkey::register(&self.settings.hotkey, press, note));
    }

    /// Handles one thing. False when it's time to close.
    fn handle(&mut self, msg: Msg) -> bool {
        match msg {
            Msg::TrayClick | Msg::Shortcut => self.toggle(),
            Msg::ShortcutNote(n) => {
                eprintln!("Jace Record: {n}");
                if let Some(i) = &self.items {
                    i.shortcut.set_text(&n);
                }
                self.shortcut_note = n;
            }
            Msg::Control(c) => match c {
                Command::Toggle => self.toggle(),
                Command::Start => self.start(),
                Command::Stop => self.stop(),
                Command::Quit => return self.quit(),
                Command::Edit => open_editor(None),
            },
            Msg::Menu(id) => {
                let Some(i) = &self.items else { return true };
                if id == *i.record.id() {
                    self.toggle();
                } else if id == *i.mic.id() {
                    self.settings.mic = !self.settings.mic;
                    self.changed();
                } else if id == *i.sound.id() {
                    self.settings.computer_sound = !self.settings.computer_sound;
                    self.changed();
                } else if id == *i.fps60.id() {
                    self.settings.fps = if self.settings.fps == 60 { 30 } else { 60 };
                    self.changed();
                } else if id == *i.edit.id() {
                    open_editor(None);
                } else if id == *i.folder.id() {
                    let dir = capture::folder();
                    let _ = std::fs::create_dir_all(&dir);
                    open(&dir);
                } else if id == *i.quit.id() {
                    return self.quit();
                }
            }
            Msg::Capture(e) => match e {
                capture::Event::Started => {
                    self.state = State::Recording;
                    let since = chrono::Local::now().format("%-I:%M %p").to_string();
                    self.show(&format!("Recording since {since}"));
                }
                capture::Event::Token(t) => {
                    self.settings.restore_token = Some(t);
                    self.settings.save();
                }
                capture::Event::Note(why) => {
                    eprintln!("Jace Record: {why}");
                    notify("Jace Record", &why);
                }
                capture::Event::Saved(path) => {
                    self.finished();
                    let name = path.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
                    self.show(&format!("Saved {name}"));
                    notify("Recording saved", &format!("{name}, in Videos/Jace Record. To trim it, choose Edit recordings in the tray menu."));
                    if self.quitting {
                        return false;
                    }
                }
                capture::Event::Failed(why) => {
                    self.finished();
                    self.show("Ready");
                    notify("Nothing was recorded", &why);
                    eprintln!("Jace Record: {why}");
                    if self.quitting {
                        return false;
                    }
                }
            },
        }
        true
    }

    fn toggle(&mut self) {
        match self.state {
            State::Idle => self.start(),
            State::Starting | State::Recording => self.stop(),
            State::Saving => {}
        }
    }

    fn start(&mut self) {
        if self.state != State::Idle {
            return;
        }
        self.state = State::Starting;
        self.show("Starting…");
        let bus = self.bus.clone();
        let events: capture::Events = Arc::new(move |e| bus(Msg::Capture(e)));
        self.recording = Some(capture::start(self.settings.clone(), events));
    }

    fn stop(&mut self) {
        if !matches!(self.state, State::Starting | State::Recording) {
            return;
        }
        self.state = State::Saving;
        self.show("Saving…");
        if let Some(r) = &self.recording {
            r.stop();
        }
    }

    fn quit(&mut self) -> bool {
        if !self.quitting && self.state != State::Idle {
            // saving normally takes a second or two; never let a stuck recording keep it open
            std::thread::spawn(|| {
                std::thread::sleep(std::time::Duration::from_secs(20));
                eprintln!("Jace Record: the recording didn't finish in time; closing anyway.");
                control_cleanup();
                std::process::exit(1);
            });
        }
        self.quitting = true;
        match self.state {
            State::Idle => false,
            // finish the video first; Saved or Failed closes the app
            State::Starting | State::Recording => {
                self.stop();
                true
            }
            State::Saving => true,
        }
    }

    fn finished(&mut self) {
        self.state = State::Idle;
        self.recording = None;
    }

    fn changed(&mut self) {
        self.settings.save();
        if let Some(i) = &self.items {
            i.mic.set_checked(self.settings.mic);
            i.sound.set_checked(self.settings.computer_sound);
            i.fps60.set_checked(self.settings.fps == 60);
        }
    }

    /// Puts the state on the tray: the icon, the menu's first lines and the tooltip.
    fn show(&mut self, status: &str) {
        let busy = self.state != State::Idle;
        if let Some(i) = &self.items {
            i.record.set_text(if busy { "Stop recording" } else { "Start recording" });
            i.record.set_enabled(self.state != State::Saving);
            i.status.set_text(status);
            // settings apply to the next recording; keep them still during this one
            for c in [&i.mic, &i.sound, &i.fps60] {
                c.set_enabled(!busy);
            }
        }
        if let Some(t) = self.tray.as_mut() {
            let _ = t.set_icon(Some(icon(self.state == State::Recording)));
            let _ = t.set_tooltip(Some(format!("Jace Record: {status}")));
        }
    }
}

/// The tray picture, drawn here: a red dot when ready, a white stop square on red while recording.
fn icon(recording: bool) -> Icon {
    const N: u32 = 32;
    let mut rgba = Vec::with_capacity((N * N * 4) as usize);
    let c = (N as f32 - 1.0) / 2.0;
    for y in 0..N {
        for x in 0..N {
            let (dx, dy) = (x as f32 - c, y as f32 - c);
            let d = (dx * dx + dy * dy).sqrt();
            // soft edges: how much of this pixel is inside a circle of radius r
            let cover = |r: f32| (r + 0.5 - d).clamp(0.0, 1.0);
            let px = if recording {
                let a = cover(15.0);
                let square = dx.abs() <= 5.5 && dy.abs() <= 5.5;
                if square { [255, 255, 255, (a * 255.0) as u8] } else { [226, 38, 38, (a * 255.0) as u8] }
            } else {
                let ring = cover(15.0) - cover(12.5);
                let dot = cover(8.0);
                if dot > 0.0 {
                    [226, 38, 38, (dot * 255.0) as u8]
                } else {
                    [235, 235, 235, (ring * 255.0) as u8]
                }
            };
            rgba.extend_from_slice(&px);
        }
    }
    Icon::from_rgba(rgba, N, N).expect("a 32×32 picture")
}

/// A desktop notification, where there's an easy way to show one.
#[cfg(target_os = "linux")]
fn notify(title: &str, body: &str) {
    let Some(exe) = capture::find("notify-send") else { return };
    spawn_and_forget(Process::new(exe).args(["-a", "Jace Record", "-i", "media-record", title, body]));
}

#[cfg(target_os = "macos")]
fn notify(title: &str, body: &str) {
    let quote = |s: &str| s.replace('\\', "\\\\").replace('"', "\\\"");
    spawn_and_forget(Process::new("osascript").arg("-e").arg(format!(
        "display notification \"{}\" with title \"Jace Record\" subtitle \"{}\"",
        quote(body),
        quote(title)
    )));
}

/// Windows: the tray's tooltip and menu say it; there's no notification command to call.
#[cfg(windows)]
fn notify(_title: &str, _body: &str) {}

/// Opens the editor in the web browser.
fn open_editor(name: Option<&str>) {
    match editor::open(name) {
        Ok(url) => eprintln!("Jace Record: the editor is open in your web browser ({url})"),
        Err(e) => {
            eprintln!("Jace Record: {e}");
            notify("Jace Record", &e);
        }
    }
}

/// Opens a folder in the file manager.
fn open(dir: &Path) {
    let mut cmd = if cfg!(windows) {
        Process::new("explorer")
    } else if cfg!(target_os = "macos") {
        Process::new("open")
    } else {
        Process::new("xdg-open")
    };
    cmd.arg(dir);
    spawn_and_forget(&mut cmd);
}

fn spawn_and_forget(cmd: &mut Process) {
    cmd.stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null());
    if let Ok(mut child) = cmd.spawn() {
        // waited for elsewhere so it doesn't linger
        std::thread::spawn(move || {
            let _ = child.wait();
        });
    }
}

const HELP: &str = "Jace Record: record your whole screen, lightly.

Usage:
  jace-record           Start in the tray (left click or the shortcut starts and stops recording)
  jace-record toggle    Start or stop recording (bind this to a key on Wayland desktops)
  jace-record start     Start recording
  jace-record stop      Stop recording and save
  jace-record quit      Close Jace Record (a recording is saved first)
  jace-record edit      Open the editor (trim, cut out parts, change game and mic volume)
  jace-record folder    Show where recordings are saved

Recordings go to Videos/Jace Record. Settings: fps, mic, computer_sound and hotkey, in";

fn main() {
    let arg = std::env::args().nth(1);
    let mut first = None;
    match arg.as_deref() {
        None => {}
        Some("-h" | "--help" | "help") => {
            let conf = settings::path().map(|p| p.display().to_string()).unwrap_or_default();
            println!("{HELP} {conf}");
            return;
        }
        Some("-V" | "--version") => {
            println!("jace-record {}", env!("CARGO_PKG_VERSION"));
            return;
        }
        Some("folder") => {
            println!("{}", capture::folder().display());
            return;
        }
        Some(word) => {
            let Some(cmd) = Command::parse(word) else {
                eprintln!("jace-record: I don't know \"{word}\". Try jace-record --help.");
                std::process::exit(2);
            };
            if control::send(cmd) {
                return;
            }
            if cmd == Command::Edit {
                // nobody running: serve the editor from here until Ctrl+C
                match editor::open(None) {
                    Ok(url) => {
                        println!("The editor is open in your web browser: {url}");
                        println!("Keep this running while you edit. Ctrl+C closes it.");
                        loop {
                            std::thread::park();
                        }
                    }
                    Err(e) => {
                        eprintln!("Jace Record: {e}");
                        std::process::exit(1);
                    }
                }
            }
            if matches!(cmd, Command::Stop | Command::Quit) {
                eprintln!("Jace Record isn't running.");
                std::process::exit(1);
            }
            // nobody running: start, and record straight away
            first = Some(Command::Start);
        }
    }
    if first.is_none() && control::running() {
        eprintln!("Jace Record is already running (in the tray). `jace-record toggle` starts or stops recording.");
        return;
    }
    run(Settings::load(), first);
}

/// Linux: no window, so no window loop; the tray (ksni) and shortcut have threads of their own.
#[cfg(target_os = "linux")]
fn run(settings: Settings, first: Option<Command>) {
    let (tx, rx) = std::sync::mpsc::channel::<Msg>();
    let bus: Bus = Arc::new(move |m| {
        let _ = tx.send(m);
    });
    let commands = bus.clone();
    let _guard = control::listen(move |c| commands(Msg::Control(c)));
    // Ctrl+C in a terminal: save first, like Quit
    stop_on_signals(bus.clone());
    let mut app = App::new(bus.clone(), settings);
    app.setup();
    if let Some(c) = first {
        bus(Msg::Control(c));
    }
    while let Ok(msg) = rx.recv() {
        if !app.handle(msg) {
            break;
        }
    }
}

/// SIGINT and SIGTERM ask to quit (so a recording is saved) instead of ending at once.
#[cfg(unix)]
fn stop_on_signals(bus: Bus) {
    use std::sync::atomic::{AtomicBool, Ordering};
    static ASKED: AtomicBool = AtomicBool::new(false);
    extern "C" fn on_signal(_: libc::c_int) {
        ASKED.store(true, Ordering::SeqCst);
    }
    // SAFETY: the handler only stores to an atomic.
    unsafe {
        libc::signal(libc::SIGINT, on_signal as *const () as libc::sighandler_t);
        libc::signal(libc::SIGTERM, on_signal as *const () as libc::sighandler_t);
    }
    std::thread::spawn(move || {
        let mut asked_before = false;
        loop {
            std::thread::sleep(std::time::Duration::from_millis(200));
            if ASKED.swap(false, Ordering::SeqCst) {
                if asked_before {
                    // asked twice: close now
                    control_cleanup();
                    std::process::exit(130);
                }
                asked_before = true;
                bus(Msg::Control(Command::Quit));
            }
        }
    });
}

/// Windows and macOS: the tray and the shortcut need a window loop on the main thread.
#[cfg(not(target_os = "linux"))]
fn run(settings: Settings, first: Option<Command>) {
    use std::sync::Mutex;
    use tao::event::{Event, StartCause};
    use tao::event_loop::{ControlFlow, EventLoopBuilder};

    #[allow(unused_mut)]
    let mut event_loop = EventLoopBuilder::<Msg>::with_user_event().build();
    #[cfg(target_os = "macos")]
    {
        // no Dock icon: it lives in the menu bar
        use tao::platform::macos::{ActivationPolicy, EventLoopExtMacOS};
        event_loop.set_activation_policy(ActivationPolicy::Accessory);
    }
    let proxy = Mutex::new(event_loop.create_proxy());
    let bus: Bus = Arc::new(move |m| {
        if let Ok(p) = proxy.lock() {
            let _ = p.send_event(m);
        }
    });
    let commands = bus.clone();
    let guard = control::listen(move |c| commands(Msg::Control(c)));
    #[cfg(unix)]
    stop_on_signals(bus.clone());
    let mut app = App::new(bus.clone(), settings);
    event_loop.run(move |event, _, flow| {
        *flow = ControlFlow::Wait;
        match event {
            Event::NewEvents(StartCause::Init) => {
                app.setup();
                if let Some(c) = first {
                    bus(Msg::Control(c));
                }
            }
            Event::UserEvent(msg) => {
                if !app.handle(msg) {
                    app.tray = None;
                    let _ = &guard;
                    control_cleanup();
                    *flow = ControlFlow::Exit;
                }
            }
            _ => {}
        }
    });
}

/// Removes the command socket on the way out (tao's loop and process::exit skip destructors).
fn control_cleanup() {
    drop(control::Guard);
}
