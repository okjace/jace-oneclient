//! One runtime for everything that talks to the desktop's portals (Linux).
//!
//! ashpd shares one D-Bus connection across the whole program, and that connection's reader runs
//! on the runtime that first opened it. A runtime per task meant the shortcut's runtime, ending
//! when the desktop had no shortcut portal, took the connection with it, and the screen request
//! after it waited forever. This one lives as long as the program, with a worker of its own.

use std::sync::OnceLock;

use tokio::runtime::{Builder, Runtime};

pub fn runtime() -> &'static Runtime {
    static RT: OnceLock<Runtime> = OnceLock::new();
    RT.get_or_init(|| {
        Builder::new_multi_thread()
            .worker_threads(1)
            .thread_name("jace-record-dbus")
            .enable_all()
            .build()
            .expect("start the D-Bus runtime")
    })
}
