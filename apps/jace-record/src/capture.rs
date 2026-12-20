//! Recording the whole screen with the ffmpeg already on the computer.
//!
//! Kept light for games: ffmpeg (and on Wayland, GStreamer's PipeWire reader) run at low
//! priority, the graphics card's H.264 encoder is used when there is one (VA-API, NVENC,
//! Quick Sync, AMF, VideoToolbox; plain x264 on two threads otherwise), and 30 frames a second
//! is the default.
//!
//! - Linux, Wayland: the screen-sharing portal gives a PipeWire stream; `gst-launch-1.0` reads
//!   it as raw NV12 frames into ffmpeg. Computer sound and the microphone come from PulseAudio
//!   (or PipeWire's Pulse server).
//! - Linux, X11: ffmpeg's x11grab.
//! - Windows: ffmpeg's ddagrab (Desktop Duplication), or gdigrab when that's missing; the
//!   microphone and "Stereo Mix" (if turned on) through DirectShow.
//! - macOS: ffmpeg's avfoundation, with the microphone.

use std::fs::{self, File, OpenOptions};
use std::io::{Read, Seek, SeekFrom};
#[cfg(windows)]
use std::io::Write;
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::mpsc::{self, Receiver, Sender, TryRecvError};
use std::sync::{Arc, OnceLock};
use std::thread;
use std::time::{Duration, Instant};

use crate::settings::Settings;

pub enum Event {
    /// Recording has begun.
    Started,
    /// The portal gave a new token for next time.
    Token(String),
    /// Worth knowing, in plain words: some sound is left out, or something ended the recording
    /// early (what was recorded is still saved).
    Note(String),
    /// Saved here. The last event of a recording.
    Saved(PathBuf),
    /// Nothing was saved: why, in plain words. The last event of a recording.
    Failed(String),
}

pub type Events = Arc<dyn Fn(Event) + Send + Sync>;

/// A recording in progress.
pub struct Handle {
    stop: Sender<()>,
}

impl Handle {
    pub fn stop(&self) {
        let _ = self.stop.send(());
    }
}

/// Starts recording on its own thread; events say how it goes.
pub fn start(settings: Settings, events: Events) -> Handle {
    let (tx, rx) = mpsc::channel();
    thread::Builder::new()
        .name("jace-record".into())
        .spawn(move || match record(&settings, &rx, &events) {
            Ok(path) => events(Event::Saved(path)),
            Err(e) => events(Event::Failed(e)),
        })
        .expect("start the recording thread");
    Handle { stop: tx }
}

/// Videos/Jace Record (Movies on a Mac): the Jace Record mod lists these too, so this finds the
/// folder the same way it does (Recorder.screenFolder).
pub fn folder() -> PathBuf {
    let home = dirs::home_dir().unwrap_or_else(|| PathBuf::from("."));
    let videos = if cfg!(target_os = "macos") {
        home.join("Movies")
    } else if cfg!(windows) {
        home.join("Videos")
    } else {
        // the desktop's own Videos folder (user-dirs.dirs), unless that's just the home folder
        dirs::video_dir().filter(|v| v != &home).unwrap_or_else(|| home.join("Videos"))
    };
    videos.join("Jace Record")
}

fn log_path() -> PathBuf {
    let dir = dirs::cache_dir().unwrap_or_else(std::env::temp_dir).join("jace-record");
    let _ = fs::create_dir_all(&dir);
    dir.join("last-recording.log")
}

// ---- finding ffmpeg and the best encoder

fn exe(name: &str) -> String {
    if cfg!(windows) { format!("{name}.exe") } else { name.to_owned() }
}

/// A program on the PATH, or in the usual places a desktop app's PATH misses.
pub fn find(name: &str) -> Option<PathBuf> {
    let file = exe(name);
    let mut dirs_to_look: Vec<PathBuf> = std::env::var_os("PATH")
        .map(|p| std::env::split_paths(&p).collect())
        .unwrap_or_default();
    if let Ok(me) = std::env::current_exe() {
        if let Some(d) = me.parent() {
            dirs_to_look.push(d.to_path_buf());
        }
    }
    for d in ["/usr/bin", "/usr/local/bin", "/opt/homebrew/bin", "/opt/local/bin"] {
        dirs_to_look.push(PathBuf::from(d));
    }
    if cfg!(windows) {
        if let Some(local) = std::env::var_os("LOCALAPPDATA") {
            dirs_to_look.push(PathBuf::from(local).join("Microsoft").join("WinGet").join("Links"));
        }
        dirs_to_look.push(PathBuf::from(r"C:\ffmpeg\bin"));
        dirs_to_look.push(PathBuf::from(r"C:\Program Files\ffmpeg\bin"));
    }
    dirs_to_look.into_iter().map(|d| d.join(&file)).find(|p| p.is_file())
}

/// Child programs run at low priority and, on Windows, without a console window.
pub fn quiet(cmd: &mut Command) {
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        const BELOW_NORMAL_PRIORITY_CLASS: u32 = 0x0000_4000;
        cmd.creation_flags(CREATE_NO_WINDOW | BELOW_NORMAL_PRIORITY_CLASS);
    }
    #[cfg(unix)]
    {
        use std::os::unix::process::CommandExt;
        // SAFETY: setpriority is async-signal-safe.
        unsafe {
            cmd.pre_exec(|| {
                libc::setpriority(libc::PRIO_PROCESS, 0, 10);
                Ok(())
            });
        }
    }
}

/// Output text of a short command (both streams), or "" if it can't run.
fn output_of(cmd: &mut Command) -> String {
    quiet(cmd);
    match cmd.stdin(Stdio::null()).output() {
        Ok(o) => {
            let mut s = String::from_utf8_lossy(&o.stdout).into_owned();
            s.push_str(&String::from_utf8_lossy(&o.stderr));
            s
        }
        Err(_) => String::new(),
    }
}

/// Runs a short check; one that hangs (a stuck driver or sound server) counts as failed after 10 s.
fn succeeds(cmd: &mut Command) -> bool {
    quiet(cmd);
    let Ok(mut child) = cmd.stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null()).spawn() else {
        return false;
    };
    if !wait(&mut child, Duration::from_secs(10)) {
        let _ = child.kill();
        let _ = child.wait();
        return false;
    }
    child.try_wait().ok().flatten().map(|s| s.success()).unwrap_or(false)
}

/// Each step of starting a recording, in the log and in the terminal, so a stuck one shows.
fn step(log: &Path, text: &str) {
    eprintln!("Jace Record: {text}");
    if let Ok(mut f) = OpenOptions::new().create(true).append(true).open(log) {
        use std::io::Write as _;
        let _ = writeln!(f, "[jace-record] {text}");
    }
}

#[derive(Clone, Debug)]
struct Encoder {
    /// Before the inputs (such as the VA-API device).
    before: Vec<String>,
    /// The last video filter step: the pixel format (and upload) this encoder wants.
    filter: String,
    /// The encoder and its quality.
    args: Vec<String>,
}

fn strings(a: &[&str]) -> Vec<String> {
    a.iter().map(|s| s.to_string()).collect()
}

fn candidates() -> Vec<Encoder> {
    let mut list = Vec::new();
    if cfg!(target_os = "linux") {
        for dev in ["/dev/dri/renderD128", "/dev/dri/renderD129"] {
            if Path::new(dev).exists() {
                list.push(Encoder {
                    before: strings(&["-vaapi_device", dev]),
                    filter: "format=nv12,hwupload".into(),
                    args: strings(&["-c:v", "h264_vaapi", "-rc_mode", "CQP", "-qp", "19", "-profile:v", "high"]),
                });
                // older drivers without those settings
                list.push(Encoder {
                    before: strings(&["-vaapi_device", dev]),
                    filter: "format=nv12,hwupload".into(),
                    args: strings(&["-c:v", "h264_vaapi", "-qp", "19"]),
                });
            }
        }
    }
    if !cfg!(target_os = "macos") {
        list.push(Encoder {
            before: vec![],
            filter: "format=nv12".into(),
            args: strings(&["-c:v", "h264_nvenc", "-preset", "p4", "-tune", "hq", "-rc", "vbr", "-cq", "19", "-b:v", "0", "-profile:v", "high"]),
        });
    }
    if cfg!(windows) {
        list.push(Encoder {
            before: vec![],
            filter: "format=nv12".into(),
            args: strings(&["-c:v", "h264_qsv", "-preset", "faster", "-global_quality", "20"]),
        });
        list.push(Encoder {
            before: vec![],
            filter: "format=nv12".into(),
            args: strings(&["-c:v", "h264_amf", "-quality", "balanced", "-rc", "cqp", "-qp_i", "19", "-qp_p", "21"]),
        });
    }
    if cfg!(target_os = "macos") {
        list.push(Encoder {
            before: vec![],
            filter: "format=nv12".into(),
            args: strings(&["-c:v", "h264_videotoolbox", "-b:v", "20M", "-realtime", "1"]),
        });
    }
    list.push(Encoder {
        before: vec![],
        filter: "format=yuv420p".into(),
        args: strings(&["-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-threads", "2"]),
    });
    list
}

/// Whether this ffmpeg takes `-thread_queue_size` on an input (FFmpeg 9 and later only take it
/// on outputs, and refuse to start if it's given on an input).
fn input_queues(ffmpeg: &Path) -> bool {
    static TAKES: OnceLock<bool> = OnceLock::new();
    *TAKES.get_or_init(|| {
        let mut cmd = Command::new(ffmpeg);
        cmd.args(["-hide_banner", "-loglevel", "error", "-thread_queue_size", "64"])
            .args(["-f", "lavfi", "-i", "color=c=black:s=32x32:r=5:d=0.2", "-f", "null", "-"]);
        succeeds(&mut cmd)
    })
}

/// The first encoder that works here (tried once, on a tiny clip).
fn encoder(ffmpeg: &Path) -> Encoder {
    static PICKED: OnceLock<Encoder> = OnceLock::new();
    PICKED
        .get_or_init(|| {
            let all = candidates();
            for e in &all {
                let mut cmd = Command::new(ffmpeg);
                cmd.args(["-hide_banner", "-loglevel", "error"])
                    .args(&e.before)
                    .args(["-f", "lavfi", "-i", "color=c=black:s=320x240:r=30:d=0.3", "-vf", &e.filter])
                    .args(&e.args)
                    .args(["-f", "null", "-"]);
                if succeeds(&mut cmd) {
                    return e.clone();
                }
            }
            all.last().cloned().expect("x264 is always listed")
        })
        .clone()
}

// ---- sound

const COMPUTER: &str = "the computer's sound";
const MIC: &str = "the microphone";

/// The inputs for computer sound and the microphone: what each is, and its ffmpeg arguments
/// (several, best first, where more than one device could be it).
fn sound_inputs(ffmpeg: &Path, settings: &Settings) -> Vec<(&'static str, Vec<Vec<String>>)> {
    let mut inputs = Vec::new();
    #[cfg(target_os = "linux")]
    {
        let _ = ffmpeg;
        let pulse = |name: &str| strings(&["-f", "pulse", "-i", name]);
        let pactl = find("pactl");
        let ask = |args: &[&str]| -> String { pactl.as_ref().map(|p| output_of(Command::new(p).args(args))).unwrap_or_default() };
        let one = |what: &str| -> Option<String> {
            let name = ask(&[what]).lines().next()?.trim().to_owned();
            (!name.is_empty() && !name.contains(' ') && !name.starts_with('@')).then_some(name)
        };
        // every source's name: microphones, and the "monitor" of each output
        let sources: Vec<String> = ask(&["list", "short", "sources"])
            .lines()
            .filter_map(|l| l.split('\t').nth(1).map(str::trim).map(str::to_owned))
            .filter(|n| !n.is_empty() && !n.contains(' '))
            .collect();
        if settings.computer_sound {
            let mut names = Vec::new();
            if let Some(sink) = one("get-default-sink") {
                names.push(format!("{sink}.monitor"));
            }
            names.extend(sources.iter().filter(|n| n.ends_with(".monitor")).cloned());
            names.push("default.monitor".into());
            names.dedup();
            names.truncate(3);
            inputs.push((COMPUTER, names.iter().map(|n| pulse(n)).collect()));
        }
        if settings.mic {
            let mut names = Vec::new();
            if let Some(src) = one("get-default-source").filter(|s| !s.ends_with(".monitor")) {
                names.push(src);
            }
            // a real microphone before anything else (a laptop's built-in one, a headset, a USB mic)
            let mut mics: Vec<&String> = sources.iter().filter(|n| !n.ends_with(".monitor")).collect();
            mics.sort_by_key(|n| !(n.starts_with("alsa_input") || n.starts_with("bluez_input")));
            names.extend(mics.into_iter().cloned());
            names.push("default".into());
            let mut seen = Vec::new();
            names.retain(|n| if seen.contains(n) { false } else { seen.push(n.clone()); true });
            names.truncate(3);
            inputs.push((MIC, names.iter().map(|n| pulse(n)).collect()));
        }
    }
    #[cfg(windows)]
    {
        // DirectShow names its devices: "Name" (audio)
        let list = output_of(Command::new(ffmpeg).args(["-hide_banner", "-list_devices", "true", "-f", "dshow", "-i", "dummy"]));
        let audio: Vec<String> = list
            .lines()
            .filter(|l| l.contains("(audio)"))
            .filter_map(|l| {
                let a = l.find('"')?;
                let b = l[a + 1..].find('"')?;
                Some(l[a + 1..a + 1 + b].to_owned())
            })
            .collect();
        let is_loopback = |n: &str| {
            let n = n.to_lowercase();
            n.contains("stereo mix") || n.contains("what u hear") || n.contains("cable output") || n.contains("loopback")
        };
        let dshow = |n: &String| vec!["-f".into(), "dshow".into(), "-i".into(), format!("audio={n}")];
        if settings.computer_sound {
            inputs.push((COMPUTER, audio.iter().filter(|n| is_loopback(n)).map(dshow).collect()));
        }
        if settings.mic {
            inputs.push((MIC, audio.iter().filter(|n| !is_loopback(n)).map(dshow).collect()));
        }
    }
    #[cfg(target_os = "macos")]
    {
        let _ = ffmpeg;
        if settings.mic {
            inputs.push((MIC, vec![strings(&["-f", "avfoundation", "-i", ":0"])]));
        }
    }
    inputs
}

/// A sound input: what it is (computer sound or microphone) and its ffmpeg arguments.
type Sound = (&'static str, Vec<String>);

/// The sound part of the filter graph, and the output arguments for it.
///
/// Every input is made 48 kHz stereo. The microphone is cleaned up: low rumble cut, steady
/// background hiss reduced, and quiet speech brought up evenly. With both inputs, the video
/// gets three tracks: everything mixed (the one players play), then the computer's sound and
/// the microphone on their own, so the editor can change how loud each is afterwards.
fn sound_graph(kinds: &[&str]) -> (String, Vec<String>) {
    const LIMIT: &str = "alimiter=limit=0.97:level=0";
    let chain = |what: &str| {
        let mut c = "aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo".to_owned();
        if what == MIC {
            c.push_str(",highpass=f=80,afftdn=nf=-30:tn=1,acompressor=threshold=0.1:ratio=3:attack=10:release=150:makeup=2");
        }
        c
    };
    let title = |what: &str| if what == MIC { "Microphone" } else { "Computer sound" };
    // MP4 keeps a track's name as its handler name; other players read the title
    let name = |out: &mut Vec<String>, i: usize, n: &str| {
        for tag in ["title", "handler_name"] {
            out.push(format!("-metadata:s:a:{i}"));
            out.push(format!("{tag}={n}"));
        }
    };
    let mut graph = String::new();
    let mut out = Vec::new();
    match kinds {
        [] => return (graph, out),
        [one] => {
            graph = format!(";[1:a]{},{LIMIT}[a]", chain(one));
            out.extend(strings(&["-map", "[a]"]));
            name(&mut out, 0, title(one));
        }
        many => {
            let n = many.len();
            let mut mix = String::new();
            for (i, what) in many.iter().enumerate() {
                graph.push_str(&format!(";[{}:a]{},asplit=2[m{i}][t{i}]", i + 1, chain(what)));
                mix.push_str(&format!("[m{i}]"));
            }
            graph.push_str(&format!(";{mix}amix=inputs={n}:duration=longest:normalize=0,{LIMIT}[a]"));
            out.extend(strings(&["-map", "[a]", "-disposition:a:0", "default"]));
            name(&mut out, 0, "Everything");
            for (i, what) in many.iter().enumerate() {
                out.push("-map".into());
                out.push(format!("[t{i}]"));
                name(&mut out, i + 1, title(what));
                out.push(format!("-disposition:a:{}", i + 1));
                out.push("0".into());
            }
        }
    }
    out.extend(strings(&["-c:a", "aac", "-b:a", "192k", "-ar", "48000"]));
    (graph, out)
}

/// Keeps the sound inputs that open (a fraction of a second each), so a missing sound server or
/// microphone still records the picture. The note names what was asked for but left out.
fn working_sound(ffmpeg: &Path, settings: &Settings, log: &Path) -> (Vec<Sound>, Option<String>) {
    let mut ok = Vec::new();
    let mut opened = Vec::new();
    for (what, choices) in sound_inputs(ffmpeg, settings) {
        for args in choices {
            let mut probe = Command::new(ffmpeg);
            probe.args(["-hide_banner", "-loglevel", "error"]).args(&args).args(["-t", "0.1", "-f", "null", "-"]);
            let device = args.last().cloned().unwrap_or_default();
            if succeeds(&mut probe) {
                step(log, &format!("{what}: {device}"));
                ok.push((what, args));
                opened.push(what);
                break;
            }
            step(log, &format!("{what}: {device} didn't open"));
        }
    }
    if !settings.mic {
        step(log, "the microphone is off (turn on Microphone in the tray menu, or mic=true in settings)");
    }
    let mut absent = Vec::new();
    if settings.computer_sound && !opened.contains(&COMPUTER) {
        absent.push(COMPUTER);
    }
    if settings.mic && !opened.contains(&MIC) {
        absent.push(MIC);
    }
    let note = (!absent.is_empty()).then(|| {
        let hint = if !absent.contains(&COMPUTER) {
            if cfg!(target_os = "macos") {
                " Allow the microphone for Jace Record in System Settings, Privacy & Security."
            } else {
                " Is a microphone plugged in and turned on?"
            }
        } else if cfg!(target_os = "macos") {
            " macOS only shares it through an extra sound device such as BlackHole."
        } else if cfg!(windows) {
            " To record it on Windows, turn on Stereo Mix in the sound settings."
        } else {
            " Is PipeWire or PulseAudio running?"
        };
        format!("Recording without {}.{hint}", absent.join(" or "))
    });
    if let Some(n) = &note {
        step(log, n);
    }
    (ok, note)
}

// ---- recording

struct Running {
    ffmpeg: Child,
    /// Wayland: GStreamer reading the screen into ffmpeg.
    reader: Option<Child>,
}

fn log_file(log: &Path) -> Result<File, String> {
    OpenOptions::new()
        .create(true)
        .append(true)
        .open(log)
        .map_err(|e| format!("Can't write the log ({e})."))
}

fn wait(child: &mut Child, up_to: Duration) -> bool {
    let end = Instant::now() + up_to;
    while Instant::now() < end {
        if let Ok(Some(_)) = child.try_wait() {
            return true;
        }
        thread::sleep(Duration::from_millis(100));
    }
    false
}

/// Even sizes for H.264; 1920×1080 if the portal didn't say.
#[cfg(target_os = "linux")]
fn screen_size(cast: Option<&crate::portal::Cast>) -> (i32, i32) {
    cast.and_then(|c| c.size).map(|(w, h)| (w.max(2) & !1, h.max(2) & !1)).unwrap_or((1920, 1080))
}

/// GStreamer reading the portal's PipeWire stream as raw NV12 frames on its stdout.
#[cfg(target_os = "linux")]
fn screen_reader(gst: &Path, screen: &crate::portal::Cast, w: i32, h: i32, fps: &str, log: &Path) -> Result<Child, String> {
    let caps = format!("video/x-raw,format=NV12,width={w},height={h},framerate={fps}/1");
    let mut g = Command::new(gst);
    g.args(["-q", "pipewiresrc", "fd=3"])
        .arg(format!("path={}", screen.node))
        .args(["do-timestamp=true", "keepalive-time=1000", "!", "videoconvert", "!", "videoscale", "!", "videorate", "!"])
        .arg(caps)
        .args(["!", "fdsink", "fd=1", "sync=false"]);
    let raw = std::os::fd::AsRawFd::as_raw_fd(&screen.fd);
    {
        use std::os::unix::process::CommandExt;
        // SAFETY: only async-signal-safe calls between fork and exec.
        unsafe {
            g.pre_exec(move || {
                if raw == 3 {
                    let flags = libc::fcntl(3, libc::F_GETFD);
                    libc::fcntl(3, libc::F_SETFD, flags & !libc::FD_CLOEXEC);
                } else if libc::dup2(raw, 3) < 0 {
                    return Err(std::io::Error::last_os_error());
                }
                libc::setpriority(libc::PRIO_PROCESS, 0, 10);
                Ok(())
            });
        }
    }
    g.stdin(Stdio::null()).stdout(Stdio::piped()).stderr(Stdio::from(log_file(log)?));
    step(log, "starting GStreamer (pipewiresrc)");
    g.spawn().map_err(|e| format!("Can't start GStreamer ({e})."))
}

/// A command as it would be typed, for the log.
fn shown(cmd: &Command) -> String {
    std::iter::once(cmd.get_program())
        .chain(cmd.get_args())
        .map(|a| {
            let a = a.to_string_lossy();
            if a.is_empty() || a.contains(' ') { format!("'{a}'") } else { a.into_owned() }
        })
        .collect::<Vec<_>>()
        .join(" ")
}

/// What ffmpeg and GStreamer wrote to the log after `from` (its last lines).
fn output_since(log: &Path, from: u64) -> Vec<String> {
    let Ok(mut f) = File::open(log) else { return Vec::new() };
    let len = f.metadata().map(|m| m.len()).unwrap_or(0);
    let _ = f.seek(SeekFrom::Start(from.max(len.saturating_sub(16_000))));
    let mut bytes = Vec::new();
    let _ = f.read_to_end(&mut bytes);
    let text = String::from_utf8_lossy(&bytes);
    let lines: Vec<String> = text
        .lines()
        .map(str::trim)
        .filter(|l| !l.is_empty() && !l.starts_with("[jace-record]") && !l.starts_with("Press [q]"))
        .map(str::to_owned)
        .collect();
    lines[lines.len().saturating_sub(15)..].to_vec()
}

/// The line that says most about why it failed: the first error, which names the input.
pub fn key_line(lines: &[String]) -> String {
    let generic = |l: &str| l.starts_with("Error opening input file") || l.starts_with("Error opening output file");
    lines
        .iter()
        .find(|l| (l.contains("rror") || l.contains("ERROR") || l.contains("ailed")) && !generic(l))
        .or_else(|| lines.iter().find(|l| l.contains("rror")))
        .or(lines.last())
        .map(|l| l.trim_end_matches('.').to_owned())
        .unwrap_or_else(|| "it gave no reason".to_owned())
}

/// Ends ffmpeg the gentle way, so the video is finished properly.
fn finish(run: &mut Running) {
    #[cfg(unix)]
    {
        // SAFETY: sending a signal to our own child.
        unsafe {
            libc::kill(run.ffmpeg.id() as libc::pid_t, libc::SIGINT);
        }
    }
    #[cfg(windows)]
    {
        if let Some(stdin) = run.ffmpeg.stdin.as_mut() {
            let _ = stdin.write_all(b"q");
            let _ = stdin.flush();
        }
    }
    if !wait(&mut run.ffmpeg, Duration::from_secs(15)) {
        let _ = run.ffmpeg.kill();
        let _ = run.ffmpeg.wait();
    }
    if let Some(reader) = run.reader.as_mut() {
        let _ = reader.kill();
        let _ = reader.wait();
    }
}

/// Records until told to stop (or until something ends it), then saves.
fn record(settings: &Settings, stop: &Receiver<()>, events: &Events) -> Result<PathBuf, String> {
    let ffmpeg = find("ffmpeg").ok_or("Jace Record needs ffmpeg. Install it (it's free), then try again.")?;
    let dir = folder();
    fs::create_dir_all(&dir).map_err(|e| format!("Can't make the folder {} ({e}).", dir.display()))?;
    let name = format!("Screen {}", chrono::Local::now().format("%Y-%m-%d %H.%M.%S"));
    let out = dir.join(format!("{name}.mp4"));
    let part = dir.join(format!(".{name}.part"));
    let log = log_path();
    let _ = fs::write(&log, "");
    step(&log, &format!("ffmpeg: {}", ffmpeg.display()));
    let enc = encoder(&ffmpeg);
    step(&log, &format!("encoder: {}", enc.args.get(1).map(String::as_str).unwrap_or("?")));
    let (sound, sound_note) = working_sound(&ffmpeg, settings, &log);
    step(&log, &format!("sound inputs: {}", sound.len()));
    let fps = settings.fps.to_string();

    #[cfg(target_os = "linux")]
    let wayland = std::env::var_os("WAYLAND_DISPLAY").is_some();
    #[cfg(not(target_os = "linux"))]
    let wayland = false;

    // Wayland: the portal's screen, kept open while recording
    #[cfg(target_os = "linux")]
    let mut cast: Option<crate::portal::Cast> = None;
    #[cfg(target_os = "linux")]
    let mut gst: Option<PathBuf> = None;

    // the picture's input arguments (on Wayland: raw frames from GStreamer on stdin)
    let video_input: Vec<String> = if wayland {
        #[cfg(target_os = "linux")]
        {
            gst = Some(find("gst-launch-1.0").ok_or(
                "Recording the screen on Wayland needs GStreamer with PipeWire (gst-launch-1.0 and gst-plugin-pipewire).",
            )?);
            let rt = crate::dbus::runtime();
            step(&log, "asking the screen-sharing portal for the screen");
            // The portal waits for a choice (or for nothing, if the desktop's portal isn't
            // running), so Stop and a time limit both end the wait.
            let screen = rt.block_on(async {
                let stopped = async {
                    loop {
                        match stop.try_recv() {
                            Ok(()) | Err(TryRecvError::Disconnected) => break,
                            Err(TryRecvError::Empty) => tokio::time::sleep(Duration::from_millis(100)).await,
                        }
                    }
                };
                tokio::select! {
                    cast = crate::portal::start(settings.restore_token.clone()) => cast,
                    _ = stopped => Err("Stopped before the screen-sharing portal gave the screen.".to_owned()),
                    _ = tokio::time::sleep(Duration::from_secs(90)) => Err(
                        "The screen-sharing portal didn't answer. On Hyprland, check that \
                         xdg-desktop-portal-hyprland is installed and running \
                         (systemctl --user status xdg-desktop-portal-hyprland)."
                            .to_owned(),
                    ),
                }
            })?;
            step(&log, &format!("portal gave PipeWire node {} ({:?})", screen.node, screen.size));
            if let Some(t) = &screen.restore_token {
                events(Event::Token(t.clone()));
            }
            cast = Some(screen);
        }
        #[cfg(target_os = "linux")]
        let (w, h) = screen_size(cast.as_ref());
        #[cfg(not(target_os = "linux"))]
        let (w, h) = (1920, 1080);
        vec![
            "-f".into(),
            "rawvideo".into(),
            "-pixel_format".into(),
            "nv12".into(),
            "-video_size".into(),
            format!("{w}x{h}"),
            "-framerate".into(),
            fps.clone(),
            "-i".into(),
            "pipe:0".into(),
        ]
    } else if cfg!(target_os = "linux") {
        let display = std::env::var("DISPLAY").map_err(|_| "No screen to record: neither Wayland nor X11 is running.")?;
        strings(&["-f", "x11grab", "-framerate", &fps, "-draw_mouse", "1", "-i", &display])
    } else if cfg!(windows) {
        // Desktop Duplication when this ffmpeg has it (lighter), else GDI
        let mut probe = Command::new(&ffmpeg);
        probe.args(["-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "ddagrab=framerate=5", "-frames:v", "1", "-f", "null", "-"]);
        if succeeds(&mut probe) {
            vec!["-f".into(), "lavfi".into(), "-i".into(), format!("ddagrab=framerate={fps},hwdownload,format=bgra")]
        } else {
            strings(&["-f", "gdigrab", "-framerate", &fps, "-draw_mouse", "1", "-i", "desktop"])
        }
    } else {
        // macOS: the first screen in avfoundation's list
        let list = output_of(Command::new(&ffmpeg).args(["-hide_banner", "-f", "avfoundation", "-list_devices", "true", "-i", ""]));
        let screen = list
            .lines()
            .find(|l| l.contains("Capture screen 0"))
            .and_then(|l| {
                let a = l.rfind('[')?;
                let b = l[a..].find(']')?;
                l[a + 1..a + b].parse::<u32>().ok()
            })
            .ok_or("macOS didn't offer the screen. Allow Screen Recording for Jace Record in System Settings, Privacy & Security.")?;
        strings(&["-f", "avfoundation", "-capture_cursor", "1", "-framerate", &fps, "-i", &format!("{screen}:none")])
    };

    // What to try, best first. One that fails in its first seconds (an encoder or a sound
    // input that won't open) moves on to the next, so a recording still saves.
    // Bigger input queues (fewer dropped frames when busy), where this ffmpeg takes them.
    let queue = input_queues(&ffmpeg);
    let plain = candidates().pop().expect("x264 is always listed");
    // (encoder, sound inputs, input queues)
    let mut tries: Vec<(Encoder, Vec<Sound>, bool)> = vec![(enc.clone(), sound.clone(), queue)];
    if !sound.is_empty() {
        tries.push((enc.clone(), Vec::new(), queue));
    }
    if enc.args != plain.args {
        tries.push((plain.clone(), sound.clone(), queue));
        if !sound.is_empty() {
            tries.push((plain.clone(), Vec::new(), queue));
        }
    }
    if queue {
        // the plainest command there is: x264, the picture only, no extra options
        tries.push((plain.clone(), Vec::new(), false));
    }

    let mut started: Option<(Running, usize)> = None;
    let mut first_error = String::new();
    for (i, (enc, sound, queue)) in tries.iter().enumerate() {
        if i > 0 {
            step(
                &log,
                &format!(
                    "trying again with {}{}{}",
                    enc.args.get(1).map(String::as_str).unwrap_or("?"),
                    if sound.is_empty() { " and no sound" } else { "" },
                    if *queue { "" } else { " and no extra options" }
                ),
            );
        }
        let from = fs::metadata(&log).map(|m| m.len()).unwrap_or(0);

        #[cfg_attr(not(target_os = "linux"), allow(unused_mut))]
        let mut reader: Option<Child> = None;
        let mut cmd = Command::new(&ffmpeg);
        cmd.args(["-hide_banner", "-loglevel", "warning", "-y"]);
        cmd.args(&enc.before);
        if *queue {
            cmd.args(["-thread_queue_size", "512"]);
        }
        cmd.args(&video_input);
        #[cfg(target_os = "linux")]
        if let (Some(screen), Some(gst)) = (cast.as_mut(), gst.as_ref()) {
            if i > 0 {
                // a fresh connection to PipeWire for the new reader (same screen, no question)
                match crate::dbus::runtime().block_on(screen.proxy.open_pipe_wire_remote(&screen.session, Default::default())) {
                    Ok(fd) => screen.fd = fd,
                    Err(e) => return Err(format!("The screen-sharing portal stopped sharing the screen ({e}).")),
                }
            }
            let (w, h) = screen_size(Some(screen));
            let mut child = screen_reader(gst, screen, w, h, &fps, &log)?;
            let frames = child.stdout.take().ok_or("GStreamer gave no picture.")?;
            cmd.stdin(Stdio::from(frames));
            reader = Some(child);
        }
        for (_, input) in sound {
            // room for a few seconds of sound, so a busy moment doesn't drop any
            if *queue {
                cmd.args(["-thread_queue_size", "1024"]);
            }
            cmd.args(input);
        }
        let kinds: Vec<&str> = sound.iter().map(|(what, _)| *what).collect();
        let (audio_graph, audio_out) = sound_graph(&kinds);
        let graph = format!("[0:v]{}[v]{audio_graph}", enc.filter);
        cmd.args(["-filter_complex", &graph, "-map", "[v]"]);
        cmd.args(&audio_out);
        cmd.args(&enc.args);
        // a picture to jump to every 2 seconds, so the editor seeks quickly
        cmd.args(["-g", &(settings.fps * 2).to_string()]);
        if wayland {
            cmd.arg("-shortest");
        }
        cmd.args(["-f", "mp4"]).arg(&part);
        quiet(&mut cmd);
        if !wayland {
            cmd.stdin(if cfg!(windows) { Stdio::piped() } else { Stdio::null() });
        }
        cmd.stdout(Stdio::null()).stderr(Stdio::from(log_file(&log)?));
        step(&log, &format!("starting ffmpeg: {}", shown(&cmd)));
        let mut child = match cmd.spawn() {
            Ok(c) => c,
            Err(e) => {
                if let Some(mut r) = reader {
                    let _ = r.kill();
                    let _ = r.wait();
                }
                return Err(format!("Can't start ffmpeg ({e})."));
            }
        };

        // ffmpeg that can't open its inputs or encoder stops within a few seconds
        let end = Instant::now() + Duration::from_secs(4);
        let mut failed = false;
        while Instant::now() < end {
            if let Ok(Some(status)) = child.try_wait() {
                failed = !status.success();
                break;
            }
            thread::sleep(Duration::from_millis(100));
        }
        if !failed {
            started = Some((Running { ffmpeg: child, reader }, i));
            break;
        }
        if let Some(mut r) = reader {
            let _ = r.kill();
            let _ = r.wait();
        }
        let _ = fs::remove_file(&part);
        let lines = output_since(&log, from);
        eprintln!("Jace Record: ffmpeg stopped. What it said:");
        for l in &lines {
            eprintln!("    {l}");
        }
        if first_error.is_empty() {
            first_error = key_line(&lines);
        }
    }

    #[cfg_attr(not(target_os = "linux"), allow(unused_variables))]
    let Some((mut run, used)) = started else {
        #[cfg(target_os = "linux")]
        if let Some(screen) = cast.take() {
            let _ = crate::dbus::runtime().block_on(screen.session.close());
        }
        return Err(format!(
            "ffmpeg couldn't start recording: {first_error}. Everything it said is in {}",
            log.display()
        ));
    };
    events(Event::Started);
    let sound_note = if !sound.is_empty() && tries[used].1.is_empty() {
        Some(format!("Recording without sound, because ffmpeg couldn't open it ({first_error})."))
    } else {
        sound_note
    };
    if let Some(n) = sound_note {
        events(Event::Note(n));
    }

    // until stopped, or until ffmpeg or the screen stream ends
    let mut problem: Option<String> = None;
    loop {
        match stop.try_recv() {
            Ok(()) | Err(TryRecvError::Disconnected) => break,
            Err(TryRecvError::Empty) => {}
        }
        if let Ok(Some(status)) = run.ffmpeg.try_wait() {
            if !status.success() {
                let lines = output_since(&log, 0);
                eprintln!("Jace Record: ffmpeg stopped. What it said:");
                for l in &lines {
                    eprintln!("    {l}");
                }
                problem = Some(format!("ffmpeg stopped: {}.", key_line(&lines)));
            }
            break;
        }
        if let Some(r) = run.reader.as_mut() {
            if let Ok(Some(_)) = r.try_wait() {
                // the screen stream ended (sharing was stopped): save what there is
                break;
            }
        }
        thread::sleep(Duration::from_millis(200));
    }
    finish(&mut run);

    #[cfg(target_os = "linux")]
    if let Some(screen) = cast.take() {
        let _ = crate::dbus::runtime().block_on(screen.session.close());
        drop(screen.proxy);
    }

    let size = fs::metadata(&part).map(|m| m.len()).unwrap_or(0);
    if size < 1024 {
        let _ = fs::remove_file(&part);
        return Err(problem.unwrap_or_else(|| {
            let lines = output_since(&log, 0);
            for l in &lines {
                eprintln!("    {l}");
            }
            if lines.is_empty() { "Nothing was recorded.".into() } else { format!("Nothing was recorded: {}.", key_line(&lines)) }
        }));
    }
    fs::rename(&part, &out).map_err(|e| format!("Recorded, but couldn't name it ({e}): {}", part.display()))?;
    if let Some(p) = problem {
        // saved what there was, but say why it ended
        events(Event::Note(format!("{p} The part before that was saved.")));
    }
    Ok(out)
}
