//! One Jace Record at a time, and commands to it from outside: `jace-record toggle` (or start,
//! stop, quit) tells the running one what to do. On Wayland that's how a keyboard shortcut from
//! the desktop's own settings reaches it.
//!
//! Linux and macOS: a socket in the runtime folder. Windows: a port on this computer only.

use std::io::{Read, Write};
use std::thread;
use std::time::Duration;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Command {
    Toggle,
    Start,
    Stop,
    Quit,
    /// Open the editor in the web browser.
    Edit,
}

impl Command {
    pub fn parse(s: &str) -> Option<Command> {
        match s.trim() {
            "toggle" => Some(Command::Toggle),
            "start" => Some(Command::Start),
            "stop" => Some(Command::Stop),
            "quit" => Some(Command::Quit),
            "edit" => Some(Command::Edit),
            _ => None,
        }
    }

    fn word(self) -> &'static str {
        match self {
            Command::Toggle => "toggle",
            Command::Start => "start",
            Command::Stop => "stop",
            Command::Quit => "quit",
            Command::Edit => "edit",
        }
    }
}

/// What the running one answers, so a second copy can tell it's there.
const HELLO: &[u8] = b"jace-record\n";

#[cfg(unix)]
mod imp {
    use std::os::unix::net::{UnixListener, UnixStream};
    use std::path::PathBuf;

    pub type Listener = UnixListener;
    pub type Stream = UnixStream;

    fn path() -> PathBuf {
        let dir = std::env::var_os("XDG_RUNTIME_DIR")
            .map(PathBuf::from)
            .or_else(dirs::cache_dir)
            .unwrap_or_else(std::env::temp_dir);
        let _ = std::fs::create_dir_all(&dir);
        dir.join("jace-record.sock")
    }

    pub fn connect() -> Option<Stream> {
        UnixStream::connect(path()).ok()
    }

    pub fn listen() -> Option<Listener> {
        let p = path();
        // a socket left by a Jace Record that didn't close: nobody answers it, so take its place
        if p.exists() && connect().is_none() {
            let _ = std::fs::remove_file(&p);
        }
        UnixListener::bind(&p).ok()
    }

    pub fn cleanup() {
        let _ = std::fs::remove_file(path());
    }
}

#[cfg(windows)]
mod imp {
    use std::net::{Ipv4Addr, TcpListener, TcpStream};
    use std::time::Duration;

    pub type Listener = TcpListener;
    pub type Stream = TcpStream;

    const PORT: u16 = 47_917;

    pub fn connect() -> Option<Stream> {
        TcpStream::connect_timeout(&(Ipv4Addr::LOCALHOST, PORT).into(), Duration::from_millis(500)).ok()
    }

    pub fn listen() -> Option<Listener> {
        TcpListener::bind((Ipv4Addr::LOCALHOST, PORT)).ok()
    }

    pub fn cleanup() {}
}

/// Gives the command to a Jace Record that's already running. False if none is.
pub fn send(cmd: Command) -> bool {
    let Some(mut s) = imp::connect() else { return false };
    let _ = s.set_read_timeout(Some(Duration::from_secs(2)));
    let mut hello = [0u8; HELLO.len()];
    if s.read_exact(&mut hello).is_err() || hello != HELLO {
        return false;
    }
    s.write_all(cmd.word().as_bytes()).is_ok() && s.write_all(b"\n").is_ok()
}

/// Whether another Jace Record is running.
pub fn running() -> bool {
    let Some(mut s) = imp::connect() else { return false };
    let _ = s.set_read_timeout(Some(Duration::from_secs(2)));
    let mut hello = [0u8; HELLO.len()];
    s.read_exact(&mut hello).is_ok() && hello == HELLO
}

/// Takes commands from now on, on a thread of its own. None if another one already does.
pub fn listen(on_command: impl Fn(Command) + Send + 'static) -> Option<Guard> {
    let listener = imp::listen()?;
    thread::Builder::new()
        .name("jace-record-commands".into())
        .spawn(move || {
            for stream in listener.incoming() {
                let Ok(mut s) = stream else { continue };
                let _ = s.set_read_timeout(Some(Duration::from_secs(2)));
                if s.write_all(HELLO).is_err() {
                    continue;
                }
                let mut text = String::new();
                let _ = (&mut s).take(64).read_to_string(&mut text);
                if let Some(cmd) = text.lines().next().and_then(Command::parse) {
                    on_command(cmd);
                }
            }
        })
        .ok()?;
    Some(Guard)
}

/// Removes the socket when Jace Record closes.
pub struct Guard;

impl Drop for Guard {
    fn drop(&mut self) {
        imp::cleanup();
    }
}
