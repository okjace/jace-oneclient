fn main() {
    bundle_jace_menus();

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

/// CI builds the Jace Menus mod first, one jar per Minecraft version, and puts them in
/// bundled/jace-menus (see .github/workflows/build.yml): jace-menus-<mod>+<minecraft>.jar.
/// This lists them for src/jace_menus.rs. A local build without them just doesn't offer the
/// menu editor.
fn bundle_jace_menus() {
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("bundled/jace-menus");
    println!("cargo::rerun-if-changed={}", dir.display());
    let mut jars: Vec<(String, std::path::PathBuf)> = std::fs::read_dir(&dir)
        .into_iter()
        .flatten()
        .flatten()
        .filter_map(|entry| {
            let name = entry.file_name().to_string_lossy().into_owned();
            let stem = name.strip_prefix("jace-menus-")?.strip_suffix(".jar")?;
            let (_, minecraft) = stem.split_once('+')?;
            Some((minecraft.to_string(), entry.path()))
        })
        .collect();
    jars.sort();
    let mut code = String::from("const JARS: &[(&str, &[u8])] = &[\n");
    for (minecraft, path) in &jars {
        println!("cargo::rerun-if-changed={}", path.display());
        code.push_str(&format!("    ({minecraft:?}, include_bytes!({:?})),\n", path.display().to_string()));
    }
    code.push_str("];\n");
    let out = std::path::Path::new(&std::env::var("OUT_DIR").unwrap()).join("jace_menus_jars.rs");
    std::fs::write(out, code).expect("couldn't list the Jace Menus jars");
}
