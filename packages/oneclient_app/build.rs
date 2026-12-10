fn main() {
    // CI builds the Jace Menus mod first and puts it here (see .github/workflows/build.yml);
    // a local build without it just doesn't offer the menu editor
    println!("cargo::rustc-check-cfg=cfg(jace_menus_jar)");
    println!("cargo::rerun-if-changed=bundled/jace-menus.jar");
    if std::path::Path::new("bundled/jace-menus.jar").exists() {
        println!("cargo::rustc-cfg=jace_menus_jar");
    }

    #[cfg(windows)]
    {
        let mut res = winresource::WindowsResource::new();
        res.set_icon("icons/icon.ico");

        let version = env!("CARGO_PKG_VERSION");
        res.set("CompanyName", "Jace");
        res.set("ProductName", "Jace OneClient");
        res.set("FileDescription", "Jace OneClient, a fork of OneClient by Polyfrost");
        res.set("LegalCopyright", "GPL-3.0. Jace OneClient by Jace; OneClient © 2023-2026 Polyfrost and contributors");
        res.set("OriginalFilename", "oneclient_app.exe");
        res.set("InternalName", "oneclient_app");
        res.set("FileVersion", version);
        res.set("ProductVersion", version);

        res.compile()
            .expect("failed to embed Windows icon resource");
    }
}
