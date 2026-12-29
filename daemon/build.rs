fn main() {
    println!("cargo:rerun-if-changed=../assets/icon.ico");
    if std::env::var("CARGO_CFG_WINDOWS").is_ok() {
        let icon_path = std::path::Path::new("../assets/icon.ico");
        if icon_path.exists() {
            let mut res = winresource::WindowsResource::new();
            res.set_icon(icon_path.to_str().unwrap_or("../assets/icon.ico"));
            res.set("ProductName", "agyd");
            res.set("FileDescription", "agyd Remote PC Daemon & WebUI");
            if let Err(e) = res.compile() {
                println!("cargo:warning=failed to embed Windows icon resource: {e}");
            }
        }
    }
}
