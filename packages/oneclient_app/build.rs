fn main() {
    bundle_mod("jace-menus", "jace_menus_jars.rs");
    bundle_mod("jace-record", "jace_record_jars.rs");
    bundle_mod("jace-social", "jace_social_jars.rs");
    bundle_mod("jace-social-hud", "jace_social_hud_jars.rs");
    bundle_mod("jace-server-mods", "jace_server_mods_jars.rs");
    bundle_mod("jace-discovery", "jace_discovery_jars.rs");
    bundle_plugin("jace-server-mods-plugin", "jace_server_mods_plugin.rs");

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

/// CI builds our mods first (Jace Menus, Jace Record), one jar per Minecraft version, and
/// puts them in bundled/<mod> (see .github/workflows/build.yml): <mod>-<version>+<minecraft>.jar.
/// This lists them for src/jace_menus.rs and src/jace_record.rs. A local build without them
/// just doesn't offer those switches.
fn bundle_mod(name: &str, out_file: &str) {
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("bundled").join(name);
    println!("cargo::rerun-if-changed={}", dir.display());
    let prefix = format!("{name}-");
    let mut jars: Vec<(String, std::path::PathBuf)> = std::fs::read_dir(&dir)
        .into_iter()
        .flatten()
        .flatten()
        .filter_map(|entry| {
            let file = entry.file_name().to_string_lossy().into_owned();
            let stem = file.strip_prefix(&prefix)?.strip_suffix(".jar")?;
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
    let out = std::path::Path::new(&std::env::var("OUT_DIR").unwrap()).join(out_file);
    std::fs::write(out, code).unwrap_or_else(|err| panic!("couldn't list the {name} jars: {err}"));
}

/// The Jace Server Mods server plugin (one jar for every Minecraft version), which CI puts in
/// bundled/jace-server-mods-plugin. Players can save it from a cluster's settings to give to a
/// server. A local build without it just doesn't offer the button.
fn bundle_plugin(name: &str, out_file: &str) {
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("bundled").join(name);
    println!("cargo::rerun-if-changed={}", dir.display());
    let mut jars: Vec<std::path::PathBuf> = std::fs::read_dir(&dir)
        .into_iter()
        .flatten()
        .flatten()
        .map(|entry| entry.path())
        .filter(|path| path.extension().is_some_and(|ext| ext == "jar"))
        .collect();
    jars.sort();
    let code = match jars.last() {
        Some(path) => {
            println!("cargo::rerun-if-changed={}", path.display());
            format!("const PLUGIN: Option<&[u8]> = Some(include_bytes!({:?}));\n", path.display().to_string())
        }
        None => "const PLUGIN: Option<&[u8]> = None;\n".to_string(),
    };
    let out = std::path::Path::new(&std::env::var("OUT_DIR").unwrap()).join(out_file);
    std::fs::write(out, code).unwrap_or_else(|err| panic!("couldn't list the {name} jar: {err}"));
}
