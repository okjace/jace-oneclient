//! The built-in editor: a page in the web browser, served by Jace Record on this computer only.
//!
//! Nothing runs until the editor is first opened. Then a small web server listens on 127.0.0.1
//! (a random port), and every address carries a random key, so other programs and web pages
//! can't use it. It lists the recordings in the Jace Record folder, plays them, and exports
//! an edited copy with ffmpeg: parts cut out, the start and end trimmed, the game and the
//! microphone made louder or quieter. The original recording is never changed.

use std::collections::HashMap;
use std::fs::{self, File};
use std::hash::{BuildHasher, Hasher};
use std::io::{BufRead, BufReader, Read, Seek, SeekFrom, Write};
use std::net::{Ipv4Addr, TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::{Mutex, OnceLock};
use std::thread;
use std::time::{Duration, UNIX_EPOCH};

use crate::capture;

const PAGE: &str = include_str!("editor.html");

struct Server {
    url: String,
}

static SERVER: OnceLock<Result<Server, String>> = OnceLock::new();

/// Starts the editor (once) and opens it in the web browser. The address, for the terminal.
pub fn open(name: Option<&str>) -> Result<String, String> {
    let server = SERVER.get_or_init(start).as_ref().map_err(Clone::clone)?;
    let mut url = server.url.clone();
    if let Some(n) = name {
        url.push_str("&name=");
        url.push_str(&encode(n));
    }
    browse(&url);
    Ok(url)
}

fn start() -> Result<Server, String> {
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).map_err(|e| format!("Can't start the editor ({e})."))?;
    let port = listener.local_addr().map_err(|e| e.to_string())?.port();
    let key = random_key();
    let url = format!("http://127.0.0.1:{port}/?t={key}");
    thread::Builder::new()
        .name("jace-record-editor".into())
        .spawn(move || {
            for stream in listener.incoming() {
                let Ok(stream) = stream else { continue };
                let key = key.clone();
                let _ = thread::Builder::new().name("jace-record-editor-request".into()).spawn(move || {
                    let _ = handle(stream, &key, port);
                });
            }
        })
        .map_err(|e| e.to_string())?;
    Ok(Server { url })
}

/// 128 random bits as hex (the standard library seeds each RandomState from the system).
fn random_key() -> String {
    let mut out = String::new();
    for i in 0..2u64 {
        let mut h = std::collections::hash_map::RandomState::new().build_hasher();
        h.write_u64(i);
        h.write_u128(std::time::SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0));
        h.write_u32(std::process::id());
        out.push_str(&format!("{:016x}", h.finish()));
    }
    out
}

fn browse(url: &str) {
    let mut cmd = if cfg!(windows) {
        let mut c = Command::new("rundll32");
        c.arg("url.dll,FileProtocolHandler");
        c
    } else if cfg!(target_os = "macos") {
        Command::new("open")
    } else {
        Command::new("xdg-open")
    };
    cmd.arg(url).stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null());
    if let Ok(mut child) = cmd.spawn() {
        thread::spawn(move || {
            let _ = child.wait();
        });
    }
}

// ---- requests

struct Request {
    method: String,
    path: String,
    query: HashMap<String, String>,
    headers: HashMap<String, String>,
}

fn read_request(stream: &mut TcpStream) -> Option<Request> {
    let mut reader = BufReader::new(stream.try_clone().ok()?);
    let mut line = String::new();
    reader.read_line(&mut line).ok()?;
    let mut parts = line.split_whitespace();
    let method = parts.next()?.to_owned();
    let target = parts.next()?.to_owned();
    let mut headers = HashMap::new();
    let mut total = 0;
    loop {
        let mut h = String::new();
        let n = reader.read_line(&mut h).ok()?;
        total += n;
        if n == 0 || total > 16_384 {
            return None;
        }
        let h = h.trim_end();
        if h.is_empty() {
            break;
        }
        if let Some((k, v)) = h.split_once(':') {
            headers.insert(k.trim().to_ascii_lowercase(), v.trim().to_owned());
        }
    }
    // a body isn't used; read it so the browser isn't cut off
    let len: usize = headers.get("content-length").and_then(|v| v.parse().ok()).unwrap_or(0);
    if len > 0 {
        let _ = (&mut reader).take(len.min(65_536) as u64).read_to_end(&mut Vec::new());
    }
    let (path, q) = target.split_once('?').unwrap_or((&target, ""));
    let query = q
        .split('&')
        .filter_map(|kv| kv.split_once('=').or(Some((kv, ""))))
        .filter(|(k, _)| !k.is_empty())
        .map(|(k, v)| (decode(k), decode(v)))
        .collect();
    Some(Request { method, path: decode(path), query, headers })
}

fn handle(mut stream: TcpStream, key: &str, port: u16) -> std::io::Result<()> {
    stream.set_read_timeout(Some(Duration::from_secs(10)))?;
    let Some(req) = read_request(&mut stream) else { return Ok(()) };
    // only this computer's browser, at this address (no other site's page can reach in)
    let host_ok = req.headers.get("host").is_some_and(|h| h == &format!("127.0.0.1:{port}"));
    let key_ok = req.query.get("t").is_some_and(|t| t == key);
    if !host_ok || !key_ok {
        return send(&mut stream, "403 Forbidden", "text/plain", b"Open the editor from Jace Record.");
    }
    let q = |k: &str| req.query.get(k).map(String::as_str).unwrap_or("");
    match (req.method.as_str(), req.path.as_str()) {
        ("GET", "/") => send(&mut stream, "200 OK", "text/html; charset=utf-8", PAGE.replace("__KEY__", key).as_bytes()),
        ("GET", "/api/list") => send(&mut stream, "200 OK", "application/json", list().as_bytes()),
        ("GET", "/api/info") => match recording(q("name")) {
            Some(p) => send(&mut stream, "200 OK", "application/json", info(&p).as_bytes()),
            None => not_found(&mut stream),
        },
        ("GET", "/media") => match recording(q("name")) {
            Some(p) => media(&mut stream, &p, req.headers.get("range").map(String::as_str)),
            None => not_found(&mut stream),
        },
        ("GET", "/api/thumb") => match recording(q("name")) {
            Some(p) => {
                let at: f64 = q("at").parse().unwrap_or(0.0);
                match thumb(&p, at.clamp(0.0, 1e7)) {
                    Some(jpg) => send(&mut stream, "200 OK", "image/jpeg", &jpg),
                    None => not_found(&mut stream),
                }
            }
            None => not_found(&mut stream),
        },
        ("POST", "/api/export") => {
            let answer = match recording(q("name")) {
                Some(p) => export(&p, &req.query),
                None => Err("That recording isn't in the Jace Record folder anymore.".into()),
            };
            let body = match answer {
                Ok(id) => format!("{{\"job\":{id}}}"),
                Err(e) => format!("{{\"error\":{}}}", json(&e)),
            };
            send(&mut stream, "200 OK", "application/json", body.as_bytes())
        }
        ("GET", "/api/job") => {
            let id: u64 = q("id").parse().unwrap_or(0);
            send(&mut stream, "200 OK", "application/json", job_json(id).as_bytes())
        }
        ("POST", "/api/folder") => {
            browse_folder();
            send(&mut stream, "200 OK", "application/json", b"{}")
        }
        _ => not_found(&mut stream),
    }
}

fn send(stream: &mut TcpStream, status: &str, kind: &str, body: &[u8]) -> std::io::Result<()> {
    let head = format!(
        "HTTP/1.1 {status}\r\nContent-Type: {kind}\r\nContent-Length: {}\r\nCache-Control: no-store\r\n\
         X-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n",
        body.len()
    );
    stream.write_all(head.as_bytes())?;
    stream.write_all(body)
}

fn not_found(stream: &mut TcpStream) -> std::io::Result<()> {
    send(stream, "404 Not Found", "text/plain", b"Not found.")
}

fn browse_folder() {
    let dir = capture::folder();
    let _ = fs::create_dir_all(&dir);
    let mut cmd = if cfg!(windows) {
        Command::new("explorer")
    } else if cfg!(target_os = "macos") {
        Command::new("open")
    } else {
        Command::new("xdg-open")
    };
    cmd.arg(dir).stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null());
    if let Ok(mut child) = cmd.spawn() {
        thread::spawn(move || {
            let _ = child.wait();
        });
    }
}

// ---- recordings

const VIDEO: [&str; 4] = ["mp4", "mkv", "webm", "mov"];

/// A recording in the Jace Record folder, by its file name (nothing outside the folder).
fn recording(name: &str) -> Option<PathBuf> {
    if name.is_empty() || name.contains(['/', '\\']) || name.starts_with('.') || name.contains("..") {
        return None;
    }
    let p = capture::folder().join(name);
    let ext = p.extension()?.to_str()?.to_ascii_lowercase();
    (VIDEO.contains(&ext.as_str()) && p.is_file()).then_some(p)
}

fn list() -> String {
    let mut items: Vec<(u64, String)> = fs::read_dir(capture::folder())
        .map(|rd| {
            rd.flatten()
                .filter_map(|e| {
                    let name = e.file_name().to_string_lossy().into_owned();
                    recording(&name)?;
                    let meta = e.metadata().ok()?;
                    let when = meta.modified().ok()?.duration_since(UNIX_EPOCH).ok()?.as_secs();
                    Some((when, format!("{{\"name\":{},\"size\":{},\"when\":{when}}}", json(&name), meta.len())))
                })
                .collect()
        })
        .unwrap_or_default();
    items.sort_by_key(|i| std::cmp::Reverse(i.0));
    format!("[{}]", items.into_iter().map(|(_, j)| j).collect::<Vec<_>>().join(","))
}

/// The sound tracks' names: one track is everything; three are everything, the computer's
/// sound and the microphone (Jace Record keeps those apart so their volumes can change).
fn info(p: &Path) -> String {
    let titles: Vec<String> = capture::find("ffprobe")
        .map(|probe| {
            let mut cmd = Command::new(probe);
            cmd.args(["-v", "error", "-select_streams", "a", "-show_entries", "stream=index:stream_tags=title,handler_name", "-of", "compact=p=0"]).arg(p);
            capture::quiet(&mut cmd);
            // one line a track: "index=1|tag:title=Everything|tag:handler_name=Everything"
            let tag = |line: &str, key: &str| {
                line.split('|').find_map(|f| f.strip_prefix(key)).map(str::trim).filter(|v| !v.is_empty()).map(str::to_owned)
            };
            cmd.stdin(Stdio::null())
                .output()
                .map(|o| {
                    String::from_utf8_lossy(&o.stdout)
                        .lines()
                        .filter(|l| l.contains("index="))
                        .map(|l| tag(l, "tag:title=").or_else(|| tag(l, "tag:handler_name=")).unwrap_or_default())
                        .collect()
                })
                .unwrap_or_default()
        })
        .unwrap_or_default();
    let separate = titles.len() >= 3
        && titles[1].eq_ignore_ascii_case("Computer sound")
        && titles[2].eq_ignore_ascii_case("Microphone");
    format!(
        "{{\"tracks\":{},\"separate\":{separate},\"titles\":[{}]}}",
        titles.len(),
        titles.iter().map(|t| json(t)).collect::<Vec<_>>().join(",")
    )
}

/// The file, or the part the browser asks for (it asks in pieces to play and to jump around).
fn media(stream: &mut TcpStream, p: &Path, range: Option<&str>) -> std::io::Result<()> {
    let mut f = File::open(p)?;
    let size = f.metadata()?.len();
    let kind = match p.extension().and_then(|e| e.to_str()).map(str::to_ascii_lowercase).as_deref() {
        Some("webm") => "video/webm",
        Some("mkv") => "video/x-matroska",
        Some("mov") => "video/quicktime",
        _ => "video/mp4",
    };
    let wanted = range.and_then(|r| r.strip_prefix("bytes=")).and_then(|r| {
        let (a, b) = r.split(',').next()?.split_once('-')?;
        let (a, b) = match (a.trim().parse::<u64>().ok(), b.trim().parse::<u64>().ok()) {
            (Some(a), Some(b)) => (a, b.min(size.saturating_sub(1))),
            (Some(a), None) => (a, size.saturating_sub(1)),
            (None, Some(n)) => (size.saturating_sub(n), size.saturating_sub(1)),
            (None, None) => return None,
        };
        Some((a, b))
    });
    let (status, start, end) = match wanted {
        Some((a, b)) if a <= b && a < size => ("206 Partial Content", a, b),
        Some(_) => {
            let head = format!("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */{size}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
            return stream.write_all(head.as_bytes());
        }
        None => ("200 OK", 0, size.saturating_sub(1)),
    };
    let len = if size == 0 { 0 } else { end - start + 1 };
    let mut head = format!(
        "HTTP/1.1 {status}\r\nContent-Type: {kind}\r\nContent-Length: {len}\r\nAccept-Ranges: bytes\r\nCache-Control: no-store\r\nConnection: close\r\n"
    );
    if status.starts_with("206") {
        head.push_str(&format!("Content-Range: bytes {start}-{end}/{size}\r\n"));
    }
    head.push_str("\r\n");
    stream.write_all(head.as_bytes())?;
    f.seek(SeekFrom::Start(start))?;
    let mut left = len;
    let mut buf = vec![0u8; 256 * 1024];
    while left > 0 {
        let chunk = left.min(buf.len() as u64) as usize;
        let n = f.read(&mut buf[..chunk])?;
        if n == 0 {
            break;
        }
        stream.write_all(&buf[..n])?;
        left -= n as u64;
    }
    Ok(())
}

/// A small picture of the video at a moment, for the timeline.
fn thumb(p: &Path, at: f64) -> Option<Vec<u8>> {
    let ffmpeg = capture::find("ffmpeg")?;
    let mut cmd = Command::new(ffmpeg);
    cmd.args(["-hide_banner", "-loglevel", "error", "-ss", &format!("{at:.3}"), "-i"])
        .arg(p)
        .args(["-frames:v", "1", "-vf", "scale=240:-2", "-q:v", "6", "-f", "image2pipe", "-c:v", "mjpeg", "pipe:1"]);
    capture::quiet(&mut cmd);
    let out = cmd.stdin(Stdio::null()).stderr(Stdio::null()).output().ok()?;
    (out.status.success() && !out.stdout.is_empty()).then_some(out.stdout)
}

// ---- exporting

#[derive(Clone, Default)]
struct Job {
    done: bool,
    progress: f64,
    out: String,
    error: String,
}

fn jobs() -> &'static Mutex<(u64, HashMap<u64, Job>)> {
    static JOBS: OnceLock<Mutex<(u64, HashMap<u64, Job>)>> = OnceLock::new();
    JOBS.get_or_init(|| Mutex::new((0, HashMap::new())))
}

fn set_job(id: u64, f: impl FnOnce(&mut Job)) {
    if let Ok(mut j) = jobs().lock() {
        if let Some(job) = j.1.get_mut(&id) {
            f(job);
        }
    }
}

fn job_json(id: u64) -> String {
    let job = jobs().lock().ok().and_then(|j| j.1.get(&id).cloned());
    match job {
        None => "{\"error\":\"No such export.\"}".into(),
        Some(j) => format!(
            "{{\"done\":{},\"progress\":{:.4},\"out\":{},\"error\":{}}}",
            j.done,
            j.progress,
            json(&j.out),
            json(&j.error)
        ),
    }
}

/// What to keep: "0.000-5.200,7.000-10.000" (seconds), in order, not overlapping.
fn parts(keep: &str) -> Result<Vec<(f64, f64)>, String> {
    let mut out: Vec<(f64, f64)> = Vec::new();
    for piece in keep.split(',').filter(|p| !p.is_empty()) {
        let (a, b) = piece.split_once('-').ok_or("Bad list of parts.")?;
        let (a, b): (f64, f64) = (a.parse().map_err(|_| "Bad start.")?, b.parse().map_err(|_| "Bad end.")?);
        if !(a.is_finite() && b.is_finite() && a >= 0.0 && b - a >= 0.05) {
            continue;
        }
        if out.last().is_some_and(|&(_, last)| a < last - 0.001) {
            return Err("The parts overlap.".into());
        }
        out.push((a, b));
    }
    if out.is_empty() {
        return Err("Nothing is left to export: every part is cut out.".into());
    }
    if out.len() > 400 {
        return Err("Too many parts.".into());
    }
    Ok(out)
}

fn decibels(v: &str, low: f64, high: f64) -> f64 {
    v.parse::<f64>().ok().filter(|d| d.is_finite()).unwrap_or(0.0).clamp(low, high)
}

/// "Name (edited).mp4", or "(edited 2)" and so on if that's taken.
fn edited_name(p: &Path) -> PathBuf {
    let dir = p.parent().map(Path::to_path_buf).unwrap_or_default();
    let stem = p.file_stem().map(|s| s.to_string_lossy().into_owned()).unwrap_or_else(|| "Recording".into());
    let stem = stem.split(" (edited").next().unwrap_or(&stem).to_owned();
    for n in 1.. {
        let name = if n == 1 { format!("{stem} (edited).mp4") } else { format!("{stem} (edited {n}).mp4") };
        let candidate = dir.join(name);
        if !candidate.exists() {
            return candidate;
        }
    }
    unreachable!()
}

/// The filter graph for an export: the kept parts joined, with the sound set as asked.
fn export_graph(keep: &[(f64, f64)], tracks: usize, separate: bool, overall: f64, game: f64, mic: f64, mute: bool) -> (String, bool) {
    let n = keep.len();
    let audio = tracks > 0 && !mute;
    let mut g = String::new();
    // the picture, split once per part
    if n == 1 {
        g.push_str("[0:v]null[vs0]");
    } else {
        g.push_str(&format!("[0:v]split={n}{}", (0..n).map(|i| format!("[vs{i}]")).collect::<String>()));
    }
    if audio {
        let volume = format!("volume={overall:.2}dB");
        if separate {
            g.push_str(&format!(
                ";[0:a:1]volume={game:.2}dB[game];[0:a:2]volume={mic:.2}dB[mic];\
                 [game][mic]amix=inputs=2:duration=longest:normalize=0,{volume},alimiter=limit=0.97:level=0[ab]"
            ));
        } else {
            g.push_str(&format!(";[0:a:0]{volume},alimiter=limit=0.97:level=0[ab]"));
        }
        if n == 1 {
            g.push_str(";[ab]anull[as0]");
        } else {
            g.push_str(&format!(";[ab]asplit={n}{}", (0..n).map(|i| format!("[as{i}]")).collect::<String>()));
        }
    }
    let mut join = String::new();
    for (i, &(a, b)) in keep.iter().enumerate() {
        g.push_str(&format!(";[vs{i}]trim=start={a:.3}:end={b:.3},setpts=PTS-STARTPTS[v{i}]"));
        join.push_str(&format!("[v{i}]"));
        if audio {
            // a short fade at each cut, so joins don't click
            let fade_out = (b - a - 0.02).max(0.0);
            g.push_str(&format!(
                ";[as{i}]atrim=start={a:.3}:end={b:.3},asetpts=PTS-STARTPTS,\
                 afade=t=in:d=0.02,afade=t=out:st={fade_out:.3}:d=0.02[a{i}]"
            ));
            join.push_str(&format!("[a{i}]"));
        }
    }
    g.push_str(&format!(";{join}concat=n={n}:v=1:a={}[v]{}", u8::from(audio), if audio { "[a]" } else { "" }));
    g.push_str(";[v]format=yuv420p[vout]");
    (g, audio)
}

fn export(p: &Path, query: &HashMap<String, String>) -> Result<u64, String> {
    let q = |k: &str| query.get(k).map(String::as_str).unwrap_or("");
    let ffmpeg = capture::find("ffmpeg").ok_or("Exporting needs ffmpeg.")?;
    let keep = parts(q("keep"))?;
    let tracks: usize = q("tracks").parse().unwrap_or(1).min(16);
    let separate = q("separate") == "true" && tracks >= 3;
    let (graph, audio) = export_graph(
        &keep,
        tracks,
        separate,
        decibels(q("gain"), -30.0, 20.0),
        decibels(q("game"), -60.0, 20.0),
        decibels(q("mic"), -60.0, 20.0),
        q("mute") == "true",
    );
    let (preset, crf) = if q("quality") == "small" { ("veryfast", "24") } else { ("medium", "18") };
    let out = edited_name(p);
    let part = out.with_file_name(format!(
        ".{}.part",
        out.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default()
    ));
    let total: f64 = keep.iter().map(|(a, b)| b - a).sum();

    let mut cmd = Command::new(ffmpeg);
    cmd.args(["-hide_banner", "-loglevel", "error", "-nostats", "-progress", "pipe:1", "-y", "-i"])
        .arg(p)
        .args(["-filter_complex", &graph, "-map", "[vout]"]);
    if audio {
        cmd.args(["-map", "[a]", "-c:a", "aac", "-b:a", "192k", "-ar", "48000"]);
    }
    cmd.args(["-c:v", "libx264", "-preset", preset, "-crf", crf, "-movflags", "+faststart", "-f", "mp4"]).arg(&part);
    capture::quiet(&mut cmd);
    cmd.stdin(Stdio::null()).stdout(Stdio::piped()).stderr(Stdio::piped());
    let mut child = cmd.spawn().map_err(|e| format!("Can't start ffmpeg ({e})."))?;

    let id = {
        let mut j = jobs().lock().map_err(|_| "busy")?;
        j.0 += 1;
        let id = j.0;
        j.1.insert(id, Job::default());
        id
    };
    let stdout = child.stdout.take();
    let stderr = child.stderr.take();
    thread::spawn(move || {
        let errors = thread::spawn(move || {
            let mut s = String::new();
            if let Some(mut e) = stderr {
                let _ = e.read_to_string(&mut s);
            }
            s
        });
        if let Some(o) = stdout {
            for line in BufReader::new(o).lines().map_while(Result::ok) {
                if let Some(us) = line.strip_prefix("out_time_us=").or_else(|| line.strip_prefix("out_time_ms=")) {
                    if let Ok(us) = us.trim().parse::<f64>() {
                        let progress = (us / 1e6 / total.max(0.01)).clamp(0.0, 0.99);
                        set_job(id, |j| j.progress = progress);
                    }
                }
            }
        }
        let ok = child.wait().map(|s| s.success()).unwrap_or(false);
        let said = errors.join().unwrap_or_default();
        if ok && fs::rename(&part, &out).is_ok() {
            let name = out.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
            set_job(id, |j| {
                j.done = true;
                j.progress = 1.0;
                j.out = name;
            });
        } else {
            let _ = fs::remove_file(&part);
            let lines: Vec<String> = said.lines().map(str::trim).filter(|l| !l.is_empty()).map(str::to_owned).collect();
            eprintln!("Jace Record: the export failed. What ffmpeg said:");
            for l in &lines {
                eprintln!("    {l}");
            }
            let why = capture::key_line(&lines);
            set_job(id, |j| {
                j.done = true;
                j.error = format!("The export didn't finish: {why}.");
            });
        }
    });
    Ok(id)
}

// ---- text

fn json(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 2);
    out.push('"');
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '<' => out.push_str("\\u003c"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out.push('"');
    out
}

fn decode(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        let hex = bytes.get(i + 1..i + 3).and_then(|h| std::str::from_utf8(h).ok()).and_then(|h| u8::from_str_radix(h, 16).ok());
        match (bytes[i], hex) {
            (b'+', _) => out.push(b' '),
            (b'%', Some(b)) => {
                out.push(b);
                i += 2;
            }
            (b, _) => out.push(b),
        }
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn encode(s: &str) -> String {
    s.bytes()
        .map(|b| match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => (b as char).to_string(),
            _ => format!("%{b:02X}"),
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn text() {
        assert_eq!(decode("Screen%202026-12-20%2011.56.30.mp4"), "Screen 2026-12-20 11.56.30.mp4");
        assert_eq!(decode("a+b%"), "a b%");
        assert_eq!(decode(&encode("Screen (edited) é.mp4")), "Screen (edited) é.mp4");
        assert_eq!(json("a\"b<"), "\"a\\\"b\\u003c\"");
    }

    #[test]
    fn kept_parts() {
        assert_eq!(parts("0-5.5,7-10").unwrap(), vec![(0.0, 5.5), (7.0, 10.0)]);
        assert!(parts("5-7,6-8").is_err());
        assert!(parts("").is_err());
    }

    #[test]
    fn names() {
        assert!(recording("../x.mp4").is_none());
        assert!(recording("a/b.mp4").is_none());
        assert!(recording(".hidden.mp4").is_none());
    }
}
