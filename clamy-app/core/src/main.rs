// Clamy core — Minecraft install + launch engine.
// Speaks JSON lines on stdout so the Electron UI can show real progress.
use serde_json::{json, Map, Value};
use sha1::{Digest as Sha1Digest, Sha1};
use std::fs;
use std::io::{BufRead, BufReader, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Mutex;
use std::time::Duration;

const MANIFEST: &str = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
const RESOURCES: &str = "https://resources.download.minecraft.net";

// ---------------------------------------------------------------- output
fn emit(v: Value) {
    println!("{}", v);
    let _ = std::io::stdout().flush();
}
fn log(msg: impl AsRef<str>) {
    emit(json!({"type":"log","line":msg.as_ref()}));
}
fn progress(phase: &str, done: usize, total: usize) {
    emit(json!({"type":"progress","phase":phase,"done":done,"total":total}));
}
fn done(extra: Value) {
    let mut v = json!({"type":"done","ok":true});
    if let (Some(o), Some(e)) = (v.as_object_mut(), extra.as_object()) {
        for (k, val) in e {
            o.insert(k.clone(), val.clone());
        }
    }
    emit(v);
}
fn fail(msg: impl AsRef<str>) -> ! {
    emit(json!({"type":"error","message":msg.as_ref()}));
    std::process::exit(1);
}

// ---------------------------------------------------------------- http
fn agent() -> ureq::Agent {
    ureq::AgentBuilder::new()
        .user_agent("Clamy/2.1.0 (Minecraft launcher; +https://wulby.github.io/clamy/)")
        .timeout_connect(Duration::from_secs(30))
        .timeout_read(Duration::from_secs(120))
        .timeout_write(Duration::from_secs(60))
        .build()
}

fn get_bytes(url: &str) -> Result<Vec<u8>, String> {
    let mut last = String::new();
    for attempt in 0..4 {
        match agent().get(url).call() {
            Ok(resp) => {
                let mut buf = Vec::new();
                match resp.into_reader().read_to_end(&mut buf) {
                    Ok(_) => return Ok(buf),
                    Err(e) => last = format!("{url}: read failed: {e}"),
                }
            }
            Err(e) => last = format!("{url}: {e}"),
        }
        std::thread::sleep(Duration::from_millis(500 * (attempt + 1) as u64));
    }
    Err(last)
}

fn sha1_hex(bytes: &[u8]) -> String {
    let mut h = Sha1::new();
    h.update(bytes);
    h.finalize().iter().map(|b| format!("{b:02x}")).collect()
}

fn file_sha1(path: &Path) -> Option<String> {
    let mut f = fs::File::open(path).ok()?;
    let mut h = Sha1::new();
    let mut buf = [0u8; 64 * 1024];
    loop {
        let n = f.read(&mut buf).ok()?;
        if n == 0 {
            break;
        }
        h.update(&buf[..n]);
    }
    Some(h.finalize().iter().map(|b| format!("{b:02x}")).collect())
}

fn download(url: &str, dest: &Path, want_sha: Option<&str>) -> Result<(), String> {
    if dest.is_file() {
        if want_sha.is_none() {
            return Ok(());
        }
        if file_sha1(dest).as_deref() == want_sha {
            return Ok(());
        }
    }
    if let Some(p) = dest.parent() {
        fs::create_dir_all(p).map_err(|e| format!("mkdir {}: {e}", p.display()))?;
    }
    let bytes = get_bytes(url)?;
    if let Some(want) = want_sha {
        let got = sha1_hex(&bytes);
        if got != want {
            return Err(format!("checksum mismatch for {} (got {got}, want {want})", dest.display()));
        }
    }
    let tmp = dest.with_extension("clamy-part");
    fs::write(&tmp, &bytes).map_err(|e| format!("write {}: {e}", tmp.display()))?;
    fs::rename(&tmp, dest).map_err(|e| format!("rename {}: {e}", dest.display()))?;
    Ok(())
}

/// Download many files with a small worker pool and live progress.
fn download_all(items: Vec<(String, PathBuf, Option<String>)>, phase: &str) -> Vec<String> {
    let total = items.len();
    if total == 0 {
        progress(phase, 0, 0);
        return Vec::new();
    }
    let queue = Mutex::new(items.into_iter());
    let done_count = AtomicUsize::new(0);
    let errors: Mutex<Vec<String>> = Mutex::new(Vec::new());
    let workers = 12.min(total.max(1));
    std::thread::scope(|s| {
        for _ in 0..workers {
            s.spawn(|| {
                let a = agent();
                loop {
                    let next = { queue.lock().unwrap().next() };
                    let Some((url, dest, sha)) = next else { break };
                    let mut ok = false;
                    for attempt in 0..3 {
                        match download_with(&a, &url, &dest, sha.as_deref()) {
                            Ok(()) => {
                                ok = true;
                                break;
                            }
                            Err(e) => {
                                if attempt == 2 {
                                    errors.lock().unwrap().push(e);
                                } else {
                                    std::thread::sleep(Duration::from_millis(400 * (attempt + 1) as u64));
                                }
                            }
                        }
                    }
                    let _ = ok;
                    let d = done_count.fetch_add(1, Ordering::SeqCst) + 1;
                    if d % 20 == 0 || d == total {
                        progress(phase, d, total);
                    }
                }
            });
        }
    });
    progress(phase, total, total);
    errors.into_inner().unwrap()
}

fn download_with(a: &ureq::Agent, url: &str, dest: &Path, want_sha: Option<&str>) -> Result<(), String> {
    if dest.is_file() {
        if want_sha.is_none() {
            return Ok(());
        }
        if file_sha1(dest).as_deref() == want_sha {
            return Ok(());
        }
    }
    if let Some(p) = dest.parent() {
        fs::create_dir_all(p).map_err(|e| format!("mkdir {}: {e}", p.display()))?;
    }
    let resp = a.get(url).call().map_err(|e| format!("{url}: {e}"))?;
    let mut buf = Vec::new();
    resp.into_reader()
        .read_to_end(&mut buf)
        .map_err(|e| format!("{url}: {e}"))?;
    if let Some(want) = want_sha {
        if sha1_hex(&buf) != want {
            return Err(format!("checksum mismatch for {}", dest.display()));
        }
    }
    let tmp = dest.with_extension("clamy-part");
    fs::write(&tmp, &buf).map_err(|e| format!("write {}: {e}", tmp.display()))?;
    fs::rename(&tmp, dest).map_err(|e| format!("rename {}: {e}", dest.display()))?;
    Ok(())
}

// ---------------------------------------------------------------- platform
fn os_name() -> &'static str {
    if cfg!(target_os = "macos") {
        "osx"
    } else if cfg!(target_os = "windows") {
        "windows"
    } else {
        "linux"
    }
}
fn is_64bit() -> bool {
    cfg!(target_pointer_width = "64")
}
fn arch_rule() -> &'static str {
    if cfg!(target_arch = "aarch64") {
        "arm64"
    } else if cfg!(target_arch = "x86") {
        "x86"
    } else {
        "x86_64"
    }
}
fn classpath_sep() -> &'static str {
    if cfg!(target_os = "windows") {
        ";"
    } else {
        ":"
    }
}
fn java_exe_name() -> &'static str {
    if cfg!(target_os = "windows") {
        "java.exe"
    } else {
        "java"
    }
}

// ---------------------------------------------------------------- rules
fn rule_matches(rule: &Value) -> bool {
    if let Some(os) = rule.get("os") {
        if let Some(name) = os.get("name").and_then(|v| v.as_str()) {
            if name != os_name() {
                return false;
            }
        }
        if let Some(arch) = os.get("arch").and_then(|v| v.as_str()) {
            let ours = arch_rule();
            let ok = match arch {
                "x86" => !is_64bit(),
                "x86_64" => ours == "x86_64",
                "arm64" => ours == "arm64",
                other => other == ours,
            };
            if !ok {
                return false;
            }
        }
    }
    if let Some(features) = rule.get("features").and_then(|v| v.as_object()) {
        for (k, want) in features {
            let want = want.as_bool().unwrap_or(false);
            // Clamy always provides a custom resolution, nothing else.
            let have = k == "has_custom_resolution";
            if want != have {
                return false;
            }
        }
    }
    true
}

fn rules_allow(rules: Option<&Value>) -> bool {
    let Some(Value::Array(list)) = rules else { return true };
    if list.is_empty() {
        return true;
    }
    let mut allowed = false;
    for r in list {
        if rule_matches(r) {
            allowed = r.get("action").and_then(|v| v.as_str()) == Some("allow");
        }
    }
    allowed
}

// ---------------------------------------------------------------- versions
fn versions_dir(game: &Path) -> PathBuf {
    game.join("versions")
}

fn raw_version_json(game: &Path, id: &str) -> Result<Value, String> {
    let path = versions_dir(game).join(id).join(format!("{id}.json"));
    if path.is_file() {
        let bytes = fs::read(&path).map_err(|e| format!("read {}: {e}", path.display()))?;
        return serde_json::from_slice(&bytes).map_err(|e| format!("parse {}: {e}", path.display()));
    }
    // Not installed locally: look it up in Mojang's manifest and save it.
    let manifest = serde_json::from_slice::<Value>(&get_bytes(MANIFEST)?)
        .map_err(|e| format!("manifest parse: {e}"))?;
    let entry = manifest["versions"]
        .as_array()
        .and_then(|list| list.iter().find(|v| v["id"].as_str() == Some(id)))
        .ok_or_else(|| format!("Unknown Minecraft version \"{id}\""))?;
    let url = entry["url"].as_str().ok_or("version has no url")?;
    let bytes = get_bytes(url)?;
    let parsed: Value = serde_json::from_slice(&bytes).map_err(|e| format!("version parse: {e}"))?;
    if let Some(p) = path.parent() {
        fs::create_dir_all(p).ok();
    }
    fs::write(&path, &bytes).ok();
    Ok(parsed)
}

fn merge_versions(parent: Value, child: Value) -> Value {
    let mut out = parent;
    let Some(child_obj) = child.as_object() else { return out };
    let out_obj = out.as_object_mut().unwrap();
    for (k, v) in child_obj {
        match k.as_str() {
            "libraries" => {
                let mut libs = v.as_array().cloned().unwrap_or_default();
                if let Some(pl) = out_obj.get("libraries").and_then(|x| x.as_array()) {
                    libs.extend(pl.iter().cloned());
                }
                out_obj.insert("libraries".into(), Value::Array(libs));
            }
            "arguments" => {
                let parent_args = out_obj.get("arguments").cloned().unwrap_or(json!({}));
                let mut merged = Map::new();
                for key in ["game", "jvm"] {
                    let mut arr = parent_args
                        .get(key)
                        .and_then(|x| x.as_array())
                        .cloned()
                        .unwrap_or_default();
                    arr.extend(
                        v.get(key)
                            .and_then(|x| x.as_array())
                            .cloned()
                            .unwrap_or_default(),
                    );
                    merged.insert(key.into(), Value::Array(arr));
                }
                out_obj.insert("arguments".into(), Value::Object(merged));
            }
            _ => {
                out_obj.insert(k.clone(), v.clone());
            }
        }
    }
    // The merged version no longer inherits from anything; leaving "inheritsFrom" in
    // place made the resolver merge the parent again and again (duplicating libraries).
    out_obj.remove("inheritsFrom");
    out
}

fn resolve_version(game: &Path, id: &str) -> Result<Value, String> {
    let mut v = raw_version_json(game, id)?;
    let mut base = id.to_string();
    let mut hops = 0;
    while let Some(parent) = v.get("inheritsFrom").and_then(|x| x.as_str()).map(String::from) {
        let p = raw_version_json(game, &parent)?;
        v = merge_versions(p, v);
        base = parent;
        hops += 1;
        if hops > 6 {
            break;
        }
    }
    if let Some(obj) = v.as_object_mut() {
        obj.insert("_clamyBaseId".into(), Value::String(base));
    }
    Ok(v)
}

/// The id of the version whose client jar this version uses (the root of the
/// inheritance chain, e.g. "1.21.1" for a Fabric profile that inherits from it).
fn base_id(v: &Value) -> Option<String> {
    v.get("_clamyBaseId").and_then(|x| x.as_str()).map(String::from)
}

// ---------------------------------------------------------------- libraries
#[derive(Clone)]
struct LibItem {
    url: Option<String>,
    path: PathBuf,
    sha1: Option<String>,
    native: bool,
    classifier: Option<String>,
    name: String,
}

fn gav_path(name: &str) -> Option<String> {
    let p: Vec<&str> = name.split(':').collect();
    if p.len() < 3 {
        return None;
    }
    let mut file = format!("{}-{}.jar", p[1], p[2]);
    if p.len() >= 4 {
        file = format!("{}-{}-{}.jar", p[1], p[2], p[3]);
    }
    Some(format!("{}/{}/{}/{}", p[0].replace('.', "/"), p[1], p[2], file))
}

fn lib_items(game: &Path, version: &Value) -> Vec<LibItem> {
    let mut out = Vec::new();
    let libs = version["libraries"].as_array().cloned().unwrap_or_default();
    for lib in libs {
        if !rules_allow(lib.get("rules")) {
            continue;
        }
        let name = lib["name"].as_str().unwrap_or("").to_string();
        if name.is_empty() {
            continue;
        }
        let downloads = lib.get("downloads").cloned().unwrap_or(json!({}));
        let artifact = downloads.get("artifact").cloned().unwrap_or(Value::Null);
        let artifact_ok = artifact.is_object()
            && artifact
                .get("url")
                .and_then(|u| u.as_str())
                .map(|u| !u.is_empty())
                .unwrap_or(false);
        if artifact_ok {
            let rel = artifact["path"].as_str().map(String::from).or_else(|| gav_path(&name));
            if let Some(rel) = rel {
                out.push(LibItem {
                    url: artifact["url"].as_str().map(String::from),
                    path: game.join("libraries").join(&rel),
                    sha1: artifact["sha1"].as_str().map(String::from),
                    native: false,
                    classifier: None,
                    name: name.clone(),
                });
            }
        } else if let Some(rel) = gav_path(&name) {
            // Some fabric/maven libraries have no downloads block: they carry their own
            // maven repository in "url" (e.g. ASM comes from maven.fabricmc.net).
            let base: &str = lib["url"].as_str().unwrap_or(if name.starts_with("net.fabricmc") {
                "https://maven.fabricmc.net/"
            } else if name.starts_with("org.quiltmc") {
                "https://maven.quiltmc.org/repository/release/"
            } else {
                "https://libraries.minecraft.net/"
            });
            let joined = if base.ends_with('/') { format!("{base}{rel}") } else { format!("{base}/{rel}") };
            out.push(LibItem {
                url: Some(joined),
                path: game.join("libraries").join(&rel),
                sha1: None,
                native: false,
                classifier: None,
                name: name.clone(),
            });
        }
        // Native classifiers (LWJGL 2 style and LWJGL 3.4 style)
        if let Some(natives) = lib.get("natives").and_then(|n| n.as_object()) {
            if let Some(key) = natives.get(os_name()).and_then(|v| v.as_str()) {
                let cls = key.replace(
                    "${arch}",
                    if is_64bit() { "64" } else { "32" },
                );
                if let Some(c) = downloads
                    .get("classifiers")
                    .and_then(|c| c.get(&cls))
                    .and_then(|c| c.as_object())
                {
                    if let Some(rel) = c.get("path").and_then(|v| v.as_str()) {
                        out.push(LibItem {
                            url: c.get("url").and_then(|v| v.as_str()).map(String::from),
                            path: game.join("libraries").join(rel),
                            sha1: c.get("sha1").and_then(|v| v.as_str()).map(String::from),
                            native: true,
                            classifier: Some(cls),
                            name: name.clone(),
                        });
                    }
                }
            }
        }
    }
    out
}

fn extract_natives(jar: &Path, dest: &Path, excludes: &[String]) {
    let Ok(file) = fs::File::open(jar) else { return };
    let Ok(mut zip) = zip::ZipArchive::new(file) else { return };
    let _ = fs::create_dir_all(dest);
    for i in 0..zip.len() {
        let Ok(mut entry) = zip.by_index(i) else { continue };
        let Some(name) = entry.enclosed_name() else { continue };
        let s = name.to_string_lossy().to_string();
        if entry.is_dir() || s.starts_with("META-INF/") || s.ends_with(".git") || s.ends_with(".sha1") {
            continue;
        }
        if excludes.iter().any(|e| !e.is_empty() && s.starts_with(e.trim_end_matches('/'))) {
            continue;
        }
        let out = dest.join(name.file_name().unwrap_or(name.as_os_str()));
        if let Ok(mut f) = fs::File::create(&out) {
            let _ = std::io::copy(&mut entry, &mut f);
        }
    }
}

// ---------------------------------------------------------------- install
struct InstallReport {
    libraries: usize,
    assets: usize,
    missing_assets: usize,
}

fn install_version(game: &Path, id: &str) -> Result<InstallReport, String> {
    let version = resolve_version(game, id)?;
    let effective = base_id(&version).unwrap_or_else(|| id.to_string());
    log(format!("Installing Minecraft {id}"));
    fs::create_dir_all(versions_dir(game).join(id)).map_err(|e| e.to_string())?;

    // 1. client jar
    let client = &version["downloads"]["client"];
    let jar_path = versions_dir(game).join(&effective).join(format!("{effective}.jar"));
    if let Some(url) = client["url"].as_str() {
        progress("Game files", 0, 1);
        download(url, &jar_path, client["sha1"].as_str())
            .map_err(|e| format!("client jar: {e}"))?;
        progress("Game files", 1, 1);
    } else if !jar_path.is_file() {
        // Inherited version without a downloads block: fetch base version.
        return Err(format!("Minecraft {id} has no client download"));
    }

    // 2. libraries
    let items = lib_items(game, &version);
    let mut jobs = Vec::new();
    for it in &items {
        if let Some(url) = &it.url {
            jobs.push((url.clone(), it.path.clone(), it.sha1.clone()));
        }
    }
    let lib_count = jobs.len();
    log(format!("Libraries: {lib_count} files"));
    let errs = download_all(jobs, "Libraries");
    if !errs.is_empty() {
        for e in errs.iter().take(5) {
            log(format!("Library problem: {e}"));
        }
        // Transient CDN/DNS failures are common. Keep whatever downloaded and
        // let the next launch retry the rest instead of failing the whole install.
        log(format!("{} libraries still missing — will retry on next Play", errs.len()));
    }

    // 3. natives
    let natives_dir = versions_dir(game).join(id).join("natives");
    let excludes: Vec<String> = version["libraries"]
        .as_array()
        .map(|a| {
            a.iter()
                .filter_map(|l| l.get("extract").and_then(|e| e.get("exclude")))
                .flat_map(|e| e.as_array().cloned().unwrap_or_default())
                .filter_map(|v| v.as_str().map(String::from))
                .collect()
        })
        .unwrap_or_default();
    for it in items.iter().filter(|i| i.native) {
        extract_natives(&it.path, &natives_dir, &excludes);
    }

    // 4. assets
    let mut asset_total = 0;
    let mut missing = 0;
    if let Some(ai) = version.get("assetIndex").filter(|v| v.is_object()) {
        let index_id = ai["id"].as_str().unwrap_or("legacy");
        let index_path = game.join("assets/indexes").join(format!("{index_id}.json"));
        if let Some(url) = ai["url"].as_str() {
            download(url, &index_path, ai["sha1"].as_str())
                .map_err(|e| format!("asset index: {e}"))?;
        }
        if let Ok(bytes) = fs::read(&index_path) {
            if let Ok(index) = serde_json::from_slice::<Value>(&bytes) {
                let objects = index["objects"].as_object().cloned().unwrap_or_default();
                let mut jobs = Vec::new();
                for (_name, obj) in objects {
                    let Some(hash) = obj["hash"].as_str() else { continue };
                    if hash.len() < 2 {
                        continue;
                    }
                    let dest = game
                        .join("assets/objects")
                        .join(&hash[..2])
                        .join(hash);
                    if dest.is_file() {
                        continue;
                    }
                    jobs.push((
                        format!("{RESOURCES}/{}/{}", &hash[..2], hash),
                        dest,
                        Some(hash.to_string()),
                    ));
                }
                missing = jobs.len();
                asset_total = index["objects"].as_object().map(|o| o.len()).unwrap_or(0);
                if !jobs.is_empty() {
                    log(format!("Downloading {missing} missing assets (of {asset_total})"));
                    let errs = download_all(jobs, "Assets");
                    for e in errs.iter().take(3) {
                        log(format!("Asset problem: {e}"));
                    }
                    if !errs.is_empty() {
                        log(format!("{} assets failed (will retry next time)", errs.len()));
                    }
                } else {
                    progress("Assets", asset_total, asset_total);
                }
            }
        }
    }

    // 5. logging config (optional)
    if let Some(file) = version
        .get("logging")
        .and_then(|l| l.get("client"))
        .and_then(|c| c.get("file"))
    {
        if let Some(url) = file["url"].as_str() {
            let name = url.rsplit('/').next().unwrap_or("client.xml");
            let dest = game.join("assets/log_configs").join(name);
            let _ = download(url, &dest, file["sha1"].as_str());
        }
    }

    Ok(InstallReport {
        libraries: lib_count,
        assets: asset_total,
        missing_assets: missing,
    })
}

// ---------------------------------------------------------------- java
fn java_version_of(exe: &Path) -> Option<String> {
    let out = Command::new(exe).arg("-version").output().ok()?;
    let mut text = String::from_utf8_lossy(&out.stderr).to_string();
    text.push_str(&String::from_utf8_lossy(&out.stdout));
    let start = text.find('"')?;
    let rest = &text[start + 1..];
    let end = rest.find('"')?;
    Some(rest[..end].to_string())
}

fn major_of(version: &str) -> i32 {
    let first = version.split(['.', '-', '+']).next().unwrap_or("");
    first.parse::<i32>().unwrap_or(-1)
}

fn exe_in_home(home: &Path) -> PathBuf {
    home.join("bin").join(java_exe_name())
}

fn java_candidates() -> Vec<PathBuf> {
    let mut out = Vec::new();
    if let Ok(p) = std::env::var("CLAMY_JAVA") {
        if !p.is_empty() {
            out.push(PathBuf::from(p));
        }
    }
    if let Ok(home) = std::env::var("JAVA_HOME") {
        if !home.is_empty() {
            out.push(exe_in_home(Path::new(&home)));
        }
    }
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            out.push(exe_in_home(&dir.join("runtime")));
            out.push(dir.join("runtime/Contents/Home/bin").join(java_exe_name()));
        }
    }
    if let Some(home) = dirs_data_dir() {
        if let Ok(list) = fs::read_dir(home.join("runtimes")) {
            for e in list.flatten() {
                let base = e.path();
                out.push(exe_in_home(&base));
                out.push(base.join("Contents/Home/bin").join(java_exe_name()));
                if let Ok(inner) = fs::read_dir(&base) {
                    for i in inner.flatten() {
                        out.push(exe_in_home(&i.path()));
                        out.push(i.path().join("Contents/Home/bin").join(java_exe_name()));
                    }
                }
            }
        }
    }
    if cfg!(target_os = "macos") {
        for root in ["/Library/Java/JavaVirtualMachines", "/System/Volumes/Data/Library/Java/JavaVirtualMachines"] {
            if let Ok(list) = fs::read_dir(root) {
                for e in list.flatten() {
                    out.push(e.path().join("Contents/Home/bin/java"));
                }
            }
        }
        if let Ok(list) = fs::read_dir("/opt/homebrew/opt") {
            for e in list.flatten() {
                let n = e.file_name().to_string_lossy().to_string();
                if n.starts_with("openjdk") {
                    out.push(e.path().join("bin/java"));
                    out.push(e.path().join("libexec/openjdk.jdk/Contents/Home/bin/java"));
                }
            }
        }
        if let Ok(list) = fs::read_dir("/usr/local/opt") {
            for e in list.flatten() {
                let n = e.file_name().to_string_lossy().to_string();
                if n.starts_with("openjdk") {
                    out.push(e.path().join("bin/java"));
                    out.push(e.path().join("libexec/openjdk.jdk/Contents/Home/bin/java"));
                }
            }
        }
    } else if cfg!(target_os = "linux") {
        if let Ok(list) = fs::read_dir("/usr/lib/jvm") {
            for e in list.flatten() {
                out.push(exe_in_home(&e.path()));
            }
        }
        out.push(PathBuf::from("/usr/bin/java"));
    } else {
        for base in [
            std::env::var("ProgramFiles").unwrap_or_else(|_| "C:\\Program Files".into()),
            std::env::var("ProgramFiles(x86)").unwrap_or_else(|_| "C:\\Program Files (x86)".into()),
            std::env::var("LOCALAPPDATA")
                .map(|p| format!("{p}\\Programs"))
                .unwrap_or_default(),
        ] {
            for vendor in ["Java", "Eclipse Adoptium", "Microsoft", "Zulu", "BellSoft"] {
                let dir = Path::new(&base).join(vendor);
                if let Ok(list) = fs::read_dir(&dir) {
                    for e in list.flatten() {
                        out.push(exe_in_home(&e.path()));
                    }
                }
            }
        }
        out.push(PathBuf::from("java.exe"));
    }
    out
}

fn dirs_data_dir() -> Option<PathBuf> {
    std::env::var_os("HOME")
        .map(PathBuf::from)
        .map(|h| h.join(".clamy"))
        .or_else(|| std::env::var_os("USERPROFILE").map(|h| PathBuf::from(h).join(".clamy")))
}

fn find_java(required: i32) -> Option<(PathBuf, String)> {
    let mut best: Option<(PathBuf, String, i32)> = None;
    let mut seen = std::collections::HashSet::new();
    for exe in java_candidates() {
        let key = exe.to_string_lossy().to_string();
        if !seen.insert(key) || !exe.is_file() {
            continue;
        }
        let Some(v) = java_version_of(&exe) else { continue };
        let major = major_of(&v);
        if major <= 0 {
            continue;
        }
        if major < required {
            continue;
        }
        let better = match &best {
            None => true,
            Some((_, _, m)) => major < *m,
        };
        if better {
            best = Some((exe, v, major));
        }
    }
    best.map(|(p, v, _)| (p, v))
}

fn temurin_url(required: i32) -> String {
    let os = if cfg!(target_os = "macos") {
        "mac"
    } else if cfg!(target_os = "windows") {
        "windows"
    } else {
        "linux"
    };
    let arch = if cfg!(target_arch = "aarch64") {
        "aarch64"
    } else {
        "x64"
    };
    format!("https://api.adoptium.net/v3/binary/latest/{required}/ga/{os}/{arch}/jre/hotspot/normal/eclipse")
}

fn extract_archive(bytes: &[u8], dest: &Path, name: &str) -> Result<(), String> {
    fs::create_dir_all(dest).map_err(|e| e.to_string())?;
    if name.ends_with(".zip") {
        let mut zip = zip::ZipArchive::new(std::io::Cursor::new(bytes)).map_err(|e| e.to_string())?;
        for i in 0..zip.len() {
            let mut entry = zip.by_index(i).map_err(|e| e.to_string())?;
            let Some(path) = entry.enclosed_name() else { continue };
            let out = dest.join(path);
            if entry.is_dir() {
                let _ = fs::create_dir_all(&out);
            } else {
                if let Some(p) = out.parent() {
                    let _ = fs::create_dir_all(p);
                }
                let mut f = fs::File::create(&out).map_err(|e| e.to_string())?;
                std::io::copy(&mut entry, &mut f).map_err(|e| e.to_string())?;
                #[cfg(unix)]
                {
                    use std::os::unix::fs::PermissionsExt;
                    if let Some(mode) = entry.unix_mode() {
                        let _ = fs::set_permissions(&out, fs::Permissions::from_mode(mode));
                    }
                }
            }
        }
    } else {
        let gz = flate2::read::GzDecoder::new(std::io::Cursor::new(bytes));
        let mut ar = tar::Archive::new(gz);
        ar.unpack(dest).map_err(|e| e.to_string())?;
    }
    Ok(())
}

fn ensure_java(required: i32) -> Result<(PathBuf, String), String> {
    if let Some(found) = find_java(required) {
        return Ok(found);
    }
    let data = dirs_data_dir().ok_or("no home directory")?;
    let runtimes = data.join("runtimes");
    let url = temurin_url(required);
    log(format!("No Java {required} found — downloading a private Java runtime (Temurin JRE {required})…"));
    progress("Java runtime", 0, 1);
    let bytes = get_bytes(&url)?;
    progress("Java runtime", 1, 1);
    let name = url.rsplit('/').next().unwrap_or("runtime");
    // Adoptium serves a redirect to a named archive; use a stable folder name.
    let dir = runtimes.join(format!("temurin-{required}"));
    extract_archive(&bytes, &dir, "runtime.tar.gz")?;
    let candidates = [
        dir.join("bin").join(java_exe_name()),
        dir.join("Contents/Home/bin").join(java_exe_name()),
    ];
    for c in candidates {
        if c.is_file() {
            let v = java_version_of(&c).unwrap_or_default();
            return Ok((c, v));
        }
    }
    // One level deeper (archives usually contain a single root folder)
    if let Ok(list) = fs::read_dir(&dir) {
        for e in list.flatten() {
            for c in [
                e.path().join("bin").join(java_exe_name()),
                e.path().join("Contents/Home/bin").join(java_exe_name()),
            ] {
                if c.is_file() {
                    let v = java_version_of(&c).unwrap_or_default();
                    return Ok((c, v));
                }
            }
        }
    }
    let _ = name;
    Err(format!("Could not set up a Java {required} runtime"))
}

fn required_java(version: &Value, id: &str) -> i32 {
    if let Some(m) = version["javaVersion"]["majorVersion"].as_i64() {
        return m as i32;
    }
    let clean: String = id.chars().filter(|c| c.is_ascii_digit() || *c == '.').collect();
    let parts: Vec<i32> = clean.split('.').filter_map(|p| p.parse().ok()).collect();
    if parts.first().copied().unwrap_or(0) >= 20 {
        return 21;
    }
    let minor = parts.get(1).copied().unwrap_or(0);
    let patch = parts.get(2).copied().unwrap_or(0);
    if minor > 20 || (minor == 20 && patch >= 5) {
        21
    } else if minor >= 18 {
        17
    } else if minor >= 17 {
        16
    } else {
        8
    }
}

// ---------------------------------------------------------------- launch
fn offline_uuid(name: &str) -> String {
    use md5::{Digest, Md5};
    let mut h = Md5::new();
    h.update(format!("OfflinePlayer:{name}").as_bytes());
    let mut b = h.finalize();
    b[6] = (b[6] & 0x0f) | 0x30;
    b[8] = (b[8] & 0x3f) | 0x80;
    let hex: String = b.iter().map(|x| format!("{x:02x}")).collect();
    format!("{}-{}-{}-{}-{}", &hex[0..8], &hex[8..12], &hex[12..16], &hex[16..20], &hex[20..32])
}

fn arg_values(entry: &Value) -> Vec<String> {
    if let Some(s) = entry.as_str() {
        return vec![s.to_string()];
    }
    if let Some(arr) = entry.get("value") {
        if let Some(s) = arr.as_str() {
            return vec![s.to_string()];
        }
        if let Some(list) = arr.as_array() {
            return list.iter().filter_map(|v| v.as_str().map(String::from)).collect();
        }
    }
    Vec::new()
}

fn split_args(s: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut cur = String::new();
    let mut quote = false;
    for c in s.chars() {
        match c {
            '"' => quote = !quote,
            ' ' if !quote => {
                if !cur.is_empty() {
                    out.push(std::mem::take(&mut cur));
                }
            }
            _ => cur.push(c),
        }
    }
    if !cur.is_empty() {
        out.push(cur);
    }
    out
}

struct LaunchPlan {
    java: PathBuf,
    java_version: String,
    args: Vec<String>,
    game_dir: PathBuf,
}

fn plan_launch(
    game: &Path,
    id: &str,
    name: &str,
    ram_mb: u32,
    width: u32,
    height: u32,
) -> Result<LaunchPlan, String> {
    let version = resolve_version(game, id)?;
    let effective = base_id(&version).unwrap_or_else(|| id.to_string());
    let need = required_java(&version, &effective);
    let (java, java_version) = ensure_java(need)?;
    log(format!("Using Java {java_version} ({})", java.display()));

    let natives = versions_dir(game).join(id).join("natives");
    fs::create_dir_all(&natives).ok();

    let items = lib_items(game, &version);
    let mut cp: Vec<PathBuf> = items.iter().map(|i| i.path.clone()).collect();
    let jar = versions_dir(game).join(&effective).join(format!("{effective}.jar"));
    cp.push(jar);
    let classpath = cp
        .iter()
        .map(|p| p.to_string_lossy().to_string())
        .collect::<Vec<_>>()
        .join(classpath_sep());

    let assets_root = game.join("assets");
    let asset_index = version["assetIndex"]["id"]
        .as_str()
        .or_else(|| version["assets"].as_str())
        .unwrap_or("legacy")
        .to_string();
    let log_config = version["logging"]["client"]["file"]["id"]
        .as_str()
        .map(|id| assets_root.join("log_configs").join(id))
        .filter(|p| p.is_file());

    let mut subs: std::collections::HashMap<&str, String> = std::collections::HashMap::new();
    subs.insert("auth_player_name", name.to_string());
    subs.insert("version_name", id.to_string());
    subs.insert("game_directory", game.to_string_lossy().to_string());
    subs.insert("assets_root", assets_root.to_string_lossy().to_string());
    subs.insert("assets_index_name", asset_index.clone());
    subs.insert("asset_index_name", asset_index);
    subs.insert("auth_uuid", offline_uuid(name));
    subs.insert("auth_access_token", "0".into());
    subs.insert("clientid", "clamy".into());
    subs.insert("auth_xuid", "0".into());
    subs.insert("user_type", "legacy".into());
    subs.insert("version_type", version["type"].as_str().unwrap_or("release").to_string());
    subs.insert("natives_directory", natives.to_string_lossy().to_string());
    subs.insert("launcher_name", "Clamy".into());
    subs.insert("launcher_version", "2.1.0".into());
    subs.insert("classpath", classpath);
    subs.insert("resolution_width", width.to_string());
    subs.insert("resolution_height", height.to_string());
    subs.insert("user_properties", "{}".into());
    subs.insert("quickPlayPath", String::new());
    if let Some(p) = &log_config {
        subs.insert("path", p.to_string_lossy().to_string());
    }

    let substitute = |raw: &str| -> String {
        let mut s = raw.to_string();
        for (k, v) in &subs {
            s = s.replace(&format!("${{{k}}}"), v);
        }
        s
    };

    let mut jvm: Vec<String> = vec![
        format!("-Xmx{ram_mb}M"),
        "-Xms512M".into(),
        format!("-Djava.library.path={}", natives.to_string_lossy()),
        format!("-Djna.tmpdir={}", natives.to_string_lossy()),
        format!("-Dorg.lwjgl.system.SharedLibraryExtractPath={}", natives.to_string_lossy()),
        format!("-Dio.netty.native.workdir={}", natives.to_string_lossy()),
        "-Dminecraft.launcher.brand=Clamy".into(),
        "-Dminecraft.launcher.version=2.1.0".into(),
        "-Dclamy.launcher=true".into(),
    ];
    if cfg!(target_os = "macos") {
        jvm.push("-XstartOnFirstThread".into());
        jvm.push("-Dapple.awt.application.appearance=system".into());
    }
    if let Some(p) = &log_config {
        jvm.push(format!("-Dlog4j.configurationFile={}", p.to_string_lossy()));
    }

    let mut game_args: Vec<String> = Vec::new();
    if let Some(args) = version["arguments"].as_object() {
        for entry in args.get("jvm").and_then(|v| v.as_array()).cloned().unwrap_or_default() {
            if !rules_allow(entry.get("rules")) {
                continue;
            }
            for v in arg_values(&entry) {
                let s = substitute(&v);
                if !s.is_empty() {
                    jvm.push(s);
                }
            }
        }
        for entry in args.get("game").and_then(|v| v.as_array()).cloned().unwrap_or_default() {
            if !rules_allow(entry.get("rules")) {
                continue;
            }
            for v in arg_values(&entry) {
                let s = substitute(&v);
                if !s.is_empty() {
                    game_args.push(s);
                }
            }
        }
    } else if let Some(legacy) = version["minecraftArguments"].as_str() {
        for v in split_args(legacy) {
            let s = substitute(&v);
            if !s.is_empty() {
                game_args.push(s);
            }
        }
    }
    // Never let duplicate quick-play flags through.
    let mut seen_quick = std::collections::HashSet::new();
    game_args.retain(|a| {
        if a.starts_with("--quickPlay") || a == "--demo" {
            seen_quick.insert(a.clone())
        } else {
            true
        }
    });

    let mut args = jvm;
    args.push(version["mainClass"].as_str().unwrap_or("net.minecraft.client.main.Main").to_string());
    args.extend(game_args);

    Ok(LaunchPlan {
        java,
        java_version,
        args,
        game_dir: game.to_path_buf(),
    })
}


fn stop_pid(pid: u32) {
    if cfg!(target_os = "windows") {
        let _ = Command::new("taskkill")
            .args(["/PID", &pid.to_string(), "/T", "/F"])
            .output();
    } else {
        let _ = Command::new("kill").arg(pid.to_string()).output();
    }
}

fn cmd_launch(game: &Path, id: &str, name: &str, ram: u32, w: u32, h: u32) -> Result<(), String> {
    let plan = plan_launch(game, id, name, ram, w, h)?;
    emit(json!({"type":"java","path":plan.java.to_string_lossy(),"version":plan.java_version}));
    log("Starting Minecraft…");
    let mut child = Command::new(&plan.java)
        .args(&plan.args)
        .current_dir(&plan.game_dir)
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .map_err(|e| format!("could not start Java: {e}"))?;
    let out = child.stdout.take().unwrap();
    let err = child.stderr.take().unwrap();
    let pump = |r: Box<dyn Read + Send>| {
        std::thread::spawn(move || {
            let reader = BufReader::new(r);
            for line in reader.lines().map_while(Result::ok) {
                emit(json!({"type":"log","line":line}));
            }
        })
    };
    let a = pump(Box::new(out));
    let b = pump(Box::new(err));
    let pid = child.id();
    emit(json!({"type":"game-started","pid":pid}));
    // The UI can ask us to stop the game by writing "stop" on stdin.
    std::thread::spawn(move || {
        let mut line = String::new();
        let stdin = std::io::stdin();
        loop {
            line.clear();
            match stdin.read_line(&mut line) {
                Ok(0) | Err(_) => break,
                Ok(_) => {
                    if line.trim() == "stop" {
                        stop_pid(pid);
                        break;
                    }
                }
            }
        }
    });
    let status = child.wait().map_err(|e| e.to_string())?;
    let _ = a.join();
    let _ = b.join();
    emit(json!({"type":"game-exit","code":status.code().unwrap_or(-1)}));
    Ok(())
}

// ---------------------------------------------------------------- status
fn status(game: &Path, id: &str) -> Value {
    let vpath = versions_dir(game).join(id).join(format!("{id}.json"));
    let installed = vpath.is_file();
    let mut assets_missing = 0usize;
    let mut assets_total = 0usize;
    let mut libs_missing = 0usize;
    if installed {
        if let Ok(version) = resolve_version(game, id) {
            let effective = base_id(&version).unwrap_or_else(|| id.to_string());
            if !versions_dir(game)
                .join(&effective)
                .join(format!("{effective}.jar"))
                .is_file()
            {
                libs_missing += 1;
            }
            libs_missing += lib_items(game, &version)
                .iter()
                .filter(|i| i.url.is_some() && !i.path.is_file())
                .count();
            if let Some(index_id) = version["assetIndex"]["id"].as_str() {
                if let Ok(bytes) = fs::read(game.join("assets/indexes").join(format!("{index_id}.json"))) {
                    if let Ok(index) = serde_json::from_slice::<Value>(&bytes) {
                        if let Some(objects) = index["objects"].as_object() {
                            assets_total = objects.len();
                            for obj in objects.values() {
                                if let Some(hash) = obj["hash"].as_str() {
                                    if hash.len() >= 2
                                        && !game.join("assets/objects").join(&hash[..2]).join(hash).is_file()
                                    {
                                        assets_missing += 1;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    json!({
        "version": id,
        "installed": installed && libs_missing == 0 && assets_missing == 0,
        "hasJson": installed,
        "librariesMissing": libs_missing,
        "assetsMissing": assets_missing,
        "assetsTotal": assets_total,
    })
}

// ---------------------------------------------------------------- fabric
fn install_fabric(game: &Path, mc: &str) -> Result<String, String> {
    log(format!("Looking up Fabric loader for Minecraft {mc}"));
    let list: Value = serde_json::from_slice(
        &get_bytes(&format!("https://meta.fabricmc.net/v2/versions/loader/{mc}"))?,
    )
    .map_err(|e| e.to_string())?;
    let loader = list
        .as_array()
        .and_then(|a| a.first())
        .and_then(|v| v["loader"]["version"].as_str())
        .ok_or("no Fabric loader available for this version")?;
    let profile: Value = serde_json::from_slice(&get_bytes(&format!(
        "https://meta.fabricmc.net/v2/versions/loader/{mc}/{loader}/profile/json"
    ))?)
    .map_err(|e| e.to_string())?;
    let id = profile["id"]
        .as_str()
        .ok_or("fabric profile has no id")?
        .to_string();
    let dir = versions_dir(game).join(&id);
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    fs::write(dir.join(format!("{id}.json")), serde_json::to_vec_pretty(&profile).unwrap())
        .map_err(|e| e.to_string())?;
    log(format!("Fabric {loader} installed as {id}"));
    install_version(game, &id)?;
    Ok(id)
}


// ---------------------------------------------------------------- oneclient
fn install_oneclient(game: &Path, want_mc: &str) -> Result<String, String> {
    log("Looking up the OneClient modpack on Modrinth…");
    let list: Value = serde_json::from_slice(&get_bytes(
        "https://api.modrinth.com/v2/project/QhX1nx34/version",
    )?)
    .map_err(|e| format!("modrinth: {e}"))?;
    let versions = list.as_array().cloned().unwrap_or_default();
    if versions.is_empty() {
        return Err("OneClient has no published versions".into());
    }
    let supports = |v: &Value, mc: &str| {
        v["game_versions"]
            .as_array()
            .map(|a| a.iter().any(|g| g.as_str() == Some(mc)))
            .unwrap_or(false)
    };
    let chosen = versions
        .iter()
        .find(|v| !want_mc.is_empty() && supports(v, want_mc) && v["loaders"].as_array().map(|l| l.iter().any(|x| x.as_str() == Some("fabric"))).unwrap_or(false))
        .or_else(|| versions.iter().find(|v| v["loaders"].as_array().map(|l| l.iter().any(|x| x.as_str() == Some("fabric"))).unwrap_or(false)))
        .unwrap_or(&versions[0])
        .clone();

    let mc = chosen["game_versions"]
        .as_array()
        .and_then(|a| a.first())
        .and_then(|v| v.as_str())
        .unwrap_or(if want_mc.is_empty() { "1.21.1" } else { want_mc })
        .to_string();
    log(format!("OneClient {} for Minecraft {mc}", chosen["version_number"].as_str().unwrap_or("")));

    let file = chosen["files"]
        .as_array()
        .and_then(|f| f.iter().find(|x| x["primary"].as_bool().unwrap_or(false)).or_else(|| f.first()))
        .cloned()
        .ok_or("modpack has no file")?;
    let url = file["url"].as_str().ok_or("modpack file has no url")?;

    progress("OneClient download", 0, 1);
    let bytes = get_bytes(url)?;
    progress("OneClient download", 1, 1);

    let mut zip = zip::ZipArchive::new(std::io::Cursor::new(&bytes))
        .map_err(|e| format!("modpack is not a valid .mrpack: {e}"))?;
    let mut index = String::new();
    {
        let mut entry = zip
            .by_name("modrinth.index.json")
            .map_err(|_| "modpack is missing modrinth.index.json")?;
        entry.read_to_string(&mut index).map_err(|e| e.to_string())?;
    }
    let index: Value = serde_json::from_str(&index).map_err(|e| e.to_string())?;

    // 1. Fabric for the pack's Minecraft version
    let fabric_id = install_fabric(game, &mc)?;

    // 2. mod files
    let mut jobs: Vec<(String, PathBuf, Option<String>)> = Vec::new();
    for f in index["files"].as_array().cloned().unwrap_or_default() {
        if f["env"]["client"].as_str() == Some("unsupported") {
            continue;
        }
        let rel = match f["path"].as_str() {
            Some(p) => p,
            None => continue,
        };
        let url = match f["downloads"].as_array().and_then(|d| d.first()).and_then(|u| u.as_str()) {
            Some(u) => u.to_string(),
            None => continue,
        };
        let sha = f["hashes"]["sha1"].as_str().map(String::from);
        jobs.push((url, game.join(rel), sha));
    }
    let total = jobs.len();
    log(format!("OneClient files: {total}"));
    let errs = download_all(jobs, "OneClient files");
    if !errs.is_empty() {
        for e in errs.iter().take(3) {
            log(format!("OneClient file problem: {e}"));
        }
        return Err(format!("{} OneClient files failed to download", errs.len()));
    }

    // 3. overrides (configs, resource packs, …)
    let mut overrides = 0usize;
    for i in 0..zip.len() {
        let Ok(mut entry) = zip.by_index(i) else { continue };
        let Some(path) = entry.enclosed_name() else { continue };
        let rel = path.to_string_lossy().to_string();
        let stripped = rel
            .strip_prefix("overrides/")
            .or_else(|| rel.strip_prefix("client-overrides/"));
        let Some(rel) = stripped else { continue };
        if rel.is_empty() {
            continue;
        }
        let dest = game.join(rel);
        if rel.ends_with('/') {
            let _ = fs::create_dir_all(&dest);
            continue;
        }
        if let Some(parent) = dest.parent() {
            let _ = fs::create_dir_all(parent);
        }
        if let Ok(mut out) = fs::File::create(&dest) {
            let _ = std::io::copy(&mut entry, &mut out);
            overrides += 1;
        }
    }
    log(format!("OneClient ready ({overrides} config files)"));
    Ok(fabric_id)
}


// ---------------------------------------------------------------- skin pack
const SKIN_PACK: &str = "clamy-skin";
const SKIN_PLAYER_NAMES: &[&str] = &["alex", "ari", "efe", "kai", "makena", "noor", "steve", "sunny", "zuri"];

/// Follow inheritsFrom to the version whose client jar is used (e.g. "1.21.1"
/// for a Fabric profile).
fn base_version_id(game: &Path, id: &str) -> Result<String, String> {
    let mut cur = id.to_string();
    for _ in 0..6 {
        let path = versions_dir(game).join(&cur).join(format!("{cur}.json"));
        let bytes = fs::read(&path).map_err(|e| format!("read {}: {e}", path.display()))?;
        let v: Value = serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        match v.get("inheritsFrom").and_then(|x| x.as_str()) {
            Some(parent) => cur = parent.to_string(),
            None => return Ok(cur),
        }
    }
    Ok(cur)
}

/// (major, minor) resource pack format declared by the version's client jar.
/// Versions up to 1.21.8 only have "resource" (major), newer ones use
/// "resource_major"/"resource_minor".
fn pack_format_of(game: &Path, id: &str) -> Result<(u32, Option<u32>), String> {
    let base = base_version_id(game, id)?;
    let jar = versions_dir(game).join(&base).join(format!("{base}.jar"));
    let Ok(file) = fs::File::open(&jar) else {
        // The version may be installed but not downloaded yet. Use a sensible
        // format inferred from the version id so the skin pack still applies.
        return Ok(fallback_pack_format(id));
    };
    let Ok(mut zip) = zip::ZipArchive::new(file) else {
        return Ok(fallback_pack_format(id));
    };
    let Ok(mut entry) = zip.by_name("version.json") else {
        // Very old game jars have no version.json; 3 is an old, harmless format.
        return Ok((3, None));
    };
    let mut text = String::new();
    entry.read_to_string(&mut text).map_err(|e| e.to_string())?;
    let v: Value = serde_json::from_str(&text).map_err(|e| e.to_string())?;
    let pv = &v["pack_version"];
    if let Some(major) = pv["resource_major"].as_u64() {
        return Ok((major as u32, Some(pv["resource_minor"].as_u64().unwrap_or(0) as u32)));
    }
    if let Some(res) = pv["resource"].as_u64() {
        return Ok((res as u32, None));
    }
    Ok((3, None))
}

fn pack_entry() -> String {
    format!("file/{SKIN_PACK}")
}

/// Add or remove "file/clamy-skin" in options.txt's resourcePacks list while
/// leaving every other option (and every other resource pack) untouched.
fn set_pack_enabled(game: &Path, enable: bool) -> Result<(), String> {
    let options_path = game.join("options.txt");
    let entry = pack_entry();
    let raw = fs::read_to_string(&options_path).unwrap_or_default();
    let mut lines: Vec<String> = raw.lines().map(String::from).collect();
    if raw.is_empty() && !enable {
        return Ok(());
    }
    if !raw.is_empty() && !raw.ends_with('\n') {
        // normalise below; we always write with trailing newlines
    }
    let mut found = false;
    let mut incompatible_found = false;
    for line in lines.iter_mut() {
        if let Some(rest) = line.strip_prefix("resourcePacks:") {
            found = true;
            let mut list: Vec<String> = serde_json::from_str::<Vec<Value>>(rest)
                .map(|a| a.into_iter().filter_map(|v| v.as_str().map(String::from)).collect())
                .unwrap_or_default();
            if enable {
                if !list.iter().any(|x| x == &entry) {
                    list.push(entry.clone());
                }
            } else {
                list.retain(|x| x != &entry);
            }
            *line = format!("resourcePacks:{}", serde_json::to_string(&list).unwrap());
        } else if let Some(rest) = line.strip_prefix("incompatibleResourcePacks:") {
            incompatible_found = true;
            let mut list: Vec<String> = serde_json::from_str::<Vec<Value>>(rest)
                .map(|a| a.into_iter().filter_map(|v| v.as_str().map(String::from)).collect())
                .unwrap_or_default();
            list.retain(|x| x != &entry);
            *line = format!("incompatibleResourcePacks:{}", serde_json::to_string(&list).unwrap());
        }
    }
    if enable {
        if !found {
            lines.push(format!("resourcePacks:{}", serde_json::to_string(&vec![entry]).unwrap()));
        }
        if !incompatible_found {
            lines.push("incompatibleResourcePacks:[]".into());
        }
    } else if !found {
        return Ok(());
    }
    let mut out = lines.join("\n");
    out.push('\n');
    fs::write(&options_path, out).map_err(|e| format!("write options.txt: {e}"))
}

// --- skin texture helpers -------------------------------------------------

/// Decode any PNG skin into 64x64 RGBA (alpha included).
fn decode_skin(bytes: &[u8]) -> Result<Vec<u8>, String> {
    let mut dec = png::Decoder::new(std::io::Cursor::new(bytes));
    dec.set_transformations(png::Transformations::EXPAND | png::Transformations::STRIP_16);
    let mut reader = dec
        .read_info()
        .map_err(|_| "That file is not a readable PNG image.".to_string())?;
    let mut buf = vec![0u8; reader.output_buffer_size()];
    let info = reader
        .next_frame(&mut buf)
        .map_err(|_| "That PNG image could not be decoded.".to_string())?;
    let (w, h) = (info.width as usize, info.height as usize);
    if w != 64 || h != 64 {
        return Err(format!(
            "Minecraft skins must be 64 × 64 pixels — this image is {w} × {h}."
        ));
    }
    let px = &buf[..info.buffer_size()];
    let mut out = vec![0u8; 64 * 64 * 4];
    match info.color_type {
        png::ColorType::Rgba => out.copy_from_slice(&px[..64 * 64 * 4]),
        png::ColorType::Rgb => {
            for i in 0..64 * 64 {
                out[i * 4..i * 4 + 3].copy_from_slice(&px[i * 3..i * 3 + 3]);
                out[i * 4 + 3] = 255;
            }
        }
        png::ColorType::GrayscaleAlpha => {
            for i in 0..64 * 64 {
                let g = px[i * 2];
                out[i * 4] = g;
                out[i * 4 + 1] = g;
                out[i * 4 + 2] = g;
                out[i * 4 + 3] = px[i * 2 + 1];
            }
        }
        png::ColorType::Grayscale => {
            for i in 0..64 * 64 {
                let g = px[i];
                out[i * 4] = g;
                out[i * 4 + 1] = g;
                out[i * 4 + 2] = g;
                out[i * 4 + 3] = 255;
            }
        }
        _ => return Err("Unsupported PNG colour type for a skin.".into()),
    }
    Ok(out)
}

fn encode_skin_rgba(rgba: &[u8]) -> Result<Vec<u8>, String> {
    let mut out = Vec::new();
    {
        let mut enc = png::Encoder::new(&mut out, 64, 64);
        enc.set_color(png::ColorType::Rgba);
        enc.set_depth(png::BitDepth::Eight);
        let mut writer = enc.write_header().map_err(|e| format!("encode skin: {e}"))?;
        writer
            .write_image_data(rgba)
            .map_err(|e| format!("encode skin: {e}"))?;
        writer.finish().map_err(|e| format!("encode skin: {e}"))?;
    }
    Ok(out)
}

/// Slim ("Alex") skins leave the last two columns of every arm face
/// transparent in the 64x64 texture; classic skins paint all 64 columns.
fn is_slim_texture(rgba: &[u8]) -> bool {
    const ZONES: [(usize, usize, usize, usize); 3] = [
        (54, 55, 16, 31), // right arm, unused columns
        (46, 47, 52, 63), // left arm
        (62, 63, 52, 63), // left arm overlay
    ];
    let mut clear = 0usize;
    let mut total = 0usize;
    for (x0, x1, y0, y1) in ZONES {
        for y in y0..=y1 {
            for x in x0..=x1 {
                total += 1;
                if rgba[(y * 64 + x) * 4 + 3] < 16 {
                    clear += 1;
                }
            }
        }
    }
    total > 0 && (clear as f32 / total as f32) > 0.75
}

/// Arm UV rectangles: (classic / wide layout, slim layout). All other body
/// parts use the same UVs in both models.
const ARM_UV_PAIRS: [([usize; 4], [usize; 4]); 24] = [
    // right arm, base
    ([44, 16, 4, 4], [44, 16, 3, 4]), ([48, 16, 4, 4], [47, 16, 3, 4]),
    ([40, 20, 4, 12], [40, 20, 4, 12]), ([44, 20, 4, 12], [44, 20, 3, 12]),
    ([48, 20, 4, 12], [47, 20, 4, 12]), ([52, 20, 4, 12], [51, 20, 3, 12]),
    // right arm, overlay
    ([44, 32, 4, 4], [44, 32, 3, 4]), ([48, 32, 4, 4], [47, 32, 3, 4]),
    ([40, 36, 4, 12], [40, 36, 4, 12]), ([44, 36, 4, 12], [44, 36, 3, 12]),
    ([48, 36, 4, 12], [47, 36, 4, 12]), ([52, 36, 4, 12], [51, 36, 3, 12]),
    // left arm, base
    ([36, 48, 4, 4], [36, 48, 3, 4]), ([40, 48, 4, 4], [39, 48, 3, 4]),
    ([32, 52, 4, 12], [32, 52, 4, 12]), ([36, 52, 4, 12], [36, 52, 3, 12]),
    ([40, 52, 4, 12], [39, 52, 4, 12]), ([44, 52, 4, 12], [43, 52, 3, 12]),
    // left arm, overlay
    ([52, 48, 4, 4], [52, 48, 3, 4]), ([56, 48, 4, 4], [55, 48, 3, 4]),
    ([48, 52, 4, 12], [48, 52, 4, 12]), ([52, 52, 4, 12], [52, 52, 3, 12]),
    ([56, 52, 4, 12], [55, 52, 4, 12]), ([60, 52, 4, 12], [59, 52, 3, 12]),
];

/// Rewrite a skin's arm textures for the other model: slim -> classic when
/// `src_slim`, classic -> slim otherwise. Body, legs and head are identical.
fn convert_arm_layout(src: &[u8], src_slim: bool) -> Vec<u8> {
    let mut dst = vec![0u8; 64 * 64 * 4];
    for y in 0..64usize {
        for x in 0..64usize {
            let non_arm = y < 16 || (y < 48 && x < 40) || (y >= 48 && x < 32);
            if non_arm {
                let i = (y * 64 + x) * 4;
                dst[i..i + 4].copy_from_slice(&src[i..i + 4]);
            }
        }
    }
    for (classic, slim) in ARM_UV_PAIRS {
        let (s, d) = if src_slim { (slim, classic) } else { (classic, slim) };
        for ty in 0..d[3] {
            for tx in 0..d[2] {
                let sx = s[0] + (tx * s[2]) / d[2];
                let sy = s[1] + (ty * s[3]) / d[3];
                let di = ((d[1] + ty) * 64 + d[0] + tx) * 4;
                let si = (sy * 64 + sx) * 4;
                dst[di..di + 4].copy_from_slice(&src[si..si + 4]);
            }
        }
    }
    dst
}

/// Index Minecraft's default-skin table picks for an offline account
/// (`DefaultPlayerSkin.get(uuid)`, uuid = MD5("OfflinePlayer:<name>")).
fn default_skin_index(name: &str, count: i32) -> usize {
    use md5::{Digest, Md5};
    let mut h = Md5::new();
    h.update(format!("OfflinePlayer:{name}").as_bytes());
    let mut b = h.finalize();
    b[6] = (b[6] & 0x0f) | 0x30;
    b[8] = (b[8] & 0x3f) | 0x80;
    let msb = u64::from_be_bytes(b[0..8].try_into().unwrap());
    let lsb = u64::from_be_bytes(b[8..16].try_into().unwrap());
    let hilo = msb ^ lsb;
    let hash = ((hilo >> 32) as u32 ^ hilo as u32) as i32;
    hash.rem_euclid(count) as usize
}

/// Latest known resource pack format as of 26.x. Used only when the game jar
/// is not downloaded yet, so applying a skin still works before first play.
fn fallback_pack_format(id: &str) -> (u32, Option<u32>) {
    let nums: Vec<u32> = id
        .split(|c: char| !c.is_ascii_digit())
        .filter_map(|s| s.parse().ok())
        .collect();
    let major = *nums.first().unwrap_or(&1);
    let minor = *nums.get(1).unwrap_or(&0);
    if major >= 26 {
        // 1.21.9+ uses min_format/max_format with [major, minor] arrays.
        (major + 78, Some(minor))
    } else if major == 1 && minor >= 21 {
        (34 + minor.saturating_sub(1).min(10), None)
    } else if major == 1 && minor >= 19 {
        (3 + (minor - 19) * 3, None)
    } else {
        (3, None)
    }
}

/// Slim skins live under `entity/player/{wide,slim}` from 1.19.3 onward.
/// Before that, `entity/steve.png` / `entity/alex.png` are used.
fn era_from_id(id: &str) -> Option<bool> {
    let nums: Vec<u32> = id
        .split(|c: char| !c.is_ascii_digit())
        .filter_map(|s| s.parse().ok())
        .collect();
    let major = *nums.first().unwrap_or(&0);
    let minor = *nums.get(1).unwrap_or(&0);
    if major >= 2 || (major == 1 && minor >= 19) {
        Some(!(major == 1 && minor < 19 && nums.get(2).copied().unwrap_or(0) < 3))
    } else {
        None
    }
}

fn jar_is_modern(jar: &Path, id: &str) -> bool {
    if let Ok(file) = fs::File::open(jar) {
        if let Ok(mut zip) = zip::ZipArchive::new(file) {
            return zip
                .by_name("assets/minecraft/textures/entity/player/wide/ari.png")
                .is_ok();
        }
    }
    // Jar not downloaded yet — infer the skin era from the version number.
    era_from_id(id).unwrap_or(true)
}

/// Generate a tiny resource pack that overrides Minecraft's default player
/// skins with the user's skin, and enable it for the selected version.
/// This is how offline accounts (which have no Mojang skin) get a custom skin.
///
/// Minecraft renders an offline player with one of its built-in default skins,
/// chosen from the offline UUID; that entry also fixes the player model (wide
/// or slim arms). We predict which one the game will use for `name` and adapt
/// the texture to that model's UV layout so the skin always looks right.
fn cmd_skin(game: &Path, version: &str, skin: Option<&Path>, name: &str) -> Result<Value, String> {
    let packs_dir = game.join("resourcepacks");
    let pack_dir = packs_dir.join(SKIN_PACK);

    let Some(skin_path) = skin else {
        let _ = fs::remove_dir_all(&pack_dir);
        set_pack_enabled(game, false)?;
        return Ok(json!({"applied": false, "reason": "removed"}));
    };

    if version.is_empty() {
        return Err("no Minecraft version selected yet".into());
    }
    let (major, minor) = pack_format_of(game, version)?;
    let raw = fs::read(skin_path).map_err(|e| format!("read skin: {e}"))?;
    let decoded = decode_skin(&raw)?;
    let source_slim = is_slim_texture(&decoded);

    let base = base_version_id(game, version)?;
    let jar_path = versions_dir(game).join(&base).join(format!("{base}.jar"));
    let jar_ready = jar_path.is_file();
    let modern = jar_is_modern(&jar_path, version);

    // Which default skin (and therefore model) will the game pick for `name`?
    let (target_slim, index) = if name.is_empty() {
        (source_slim, 0usize)
    } else if modern {
        let i = default_skin_index(name, 18);
        (i < 9, i)
    } else {
        let i = default_skin_index(name, 2);
        (i == 1, i)
    };

    let _ = fs::remove_dir_all(&pack_dir);
    let entity_dir = pack_dir.join("assets/minecraft/textures/entity");
    let write_png = |path: &Path, data: &[u8]| -> Result<(), String> {
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        fs::write(path, data).map_err(|e| e.to_string())
    };

    if modern {
        // 1.19.3+: skins live under entity/player/wide and entity/player/slim.
        let target_tex = if source_slim == target_slim {
            decoded
        } else {
            convert_arm_layout(&decoded, source_slim)
        };
        let encoded = encode_skin_rgba(&target_tex)?;
        for model in ["wide", "slim"] {
            for player in SKIN_PLAYER_NAMES {
                write_png(
                    &entity_dir.join("player").join(model).join(format!("{player}.png")),
                    &encoded,
                )?;
            }
        }
    } else {
        // Before 1.19.3: entity/steve.png (classic) and entity/alex.png (slim).
        if source_slim {
            let classic = encode_skin_rgba(&convert_arm_layout(&decoded, true))?;
            let slim = encode_skin_rgba(&decoded)?;
            write_png(&entity_dir.join("steve.png"), &classic)?;
            write_png(&entity_dir.join("alex.png"), &slim)?;
        } else {
            let classic = encode_skin_rgba(&decoded)?;
            let slim = encode_skin_rgba(&convert_arm_layout(&decoded, false))?;
            write_png(&entity_dir.join("steve.png"), &classic)?;
            write_png(&entity_dir.join("alex.png"), &slim)?;
        }
    }

    let meta = match minor {
        // 1.21.9+ replaced pack_format/supported_formats with min_format/max_format.
        Some(minor) => json!({"pack": {
            "min_format": [major, minor],
            "max_format": [major, minor],
            "description": "Clamy player skin"
        }}),
        None => json!({"pack": {
            "pack_format": major,
            "description": "Clamy player skin"
        }}),
    };
    fs::write(
        pack_dir.join("pack.mcmeta"),
        serde_json::to_string_pretty(&meta).unwrap(),
    )
    .map_err(|e| e.to_string())?;
    set_pack_enabled(game, true)?;
    let model = if target_slim { "slim" } else { "classic" };
    let source_model = if source_slim { "slim" } else { "classic" };
    Ok(json!({
        "applied": true,
        "format": major,
        "minor": minor,
        "model": model,
        "sourceModel": source_model,
        "converted": source_slim != target_slim,
        "defaultIndex": index,
        "pending": !jar_ready,
        "era": if modern { "modern" } else { "legacy" }
    }))
}

// ---------------------------------------------------------------- main
fn arg_of(args: &[String], flag: &str) -> Option<String> {
    args.iter()
        .position(|a| a == flag)
        .and_then(|i| args.get(i + 1))
        .cloned()
}

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let cmd = args.first().cloned().unwrap_or_else(|| "help".into());
    let game = PathBuf::from(
        arg_of(&args, "--dir").unwrap_or_else(|| {
            dirs_data_dir()
                .map(|d| d.join("minecraft").to_string_lossy().to_string())
                .unwrap_or_else(|| ".".into())
        }),
    );

    let result: Result<(), String> = (|| {
        match cmd.as_str() {
            "versions" => {
                // Use the live Mojang manifest, cache it, and fall back to the cached copy
                // when the network is slow or unavailable.
                let cache = game.join("version_manifest_v2.json");
                let mut manifest: Option<Value> = match get_bytes(MANIFEST) {
                    Ok(bytes) => match serde_json::from_slice::<Value>(&bytes) {
                        Ok(v) => {
                            let _ = fs::create_dir_all(&game);
                            let _ = fs::write(&cache, &bytes);
                            Some(v)
                        }
                        Err(_) => None,
                    },
                    Err(_) => None,
                };
                if manifest.is_none() {
                    if let Ok(bytes) = fs::read(&cache) {
                        manifest = serde_json::from_slice::<Value>(&bytes).ok();
                        if manifest.is_some() {
                            log("Offline — showing cached versions plus installed ones");
                        }
                    }
                }
                let manifest = manifest.unwrap_or_else(|| json!({"versions": [], "latest": {}}));
                let list = manifest["versions"].as_array().cloned().unwrap_or_default();
                let installed: Vec<String> = fs::read_dir(versions_dir(&game))
                    .map(|rd| {
                        rd.flatten()
                            .filter(|e| e.path().join(format!("{}.json", e.file_name().to_string_lossy())).is_file())
                            .map(|e| e.file_name().to_string_lossy().to_string())
                            .collect()
                    })
                    .unwrap_or_default();
                let out: Vec<Value> = list
                    .iter()
                    .map(|v| {
                        let id = v["id"].as_str().unwrap_or("");
                        json!({
                            "id": id,
                            "type": v["type"].as_str().unwrap_or("release"),
                            "installed": installed.iter().any(|i| i == id),
                        })
                    })
                    .collect();
                let extras: Vec<Value> = installed
                    .iter()
                    .filter(|i| !out.iter().any(|o| o["id"].as_str() == Some(i.as_str())))
                    .map(|i| json!({"id": i, "type": "custom", "installed": true}))
                    .collect();
                emit(json!({"type":"versions","versions":out,"custom":extras,"latest":manifest["latest"]}));
                done(json!({}));
            }
            "status" => {
                let id = arg_of(&args, "--version").unwrap_or_default();
                emit(json!({"type":"status","status":status(&game, &id)}));
                done(json!({}));
            }
            "install" => {
                let id = arg_of(&args, "--version").ok_or("--version is required")?;
                let report = install_version(&game, &id)?;
                done(json!({"libraries":report.libraries,"assets":report.assets,"missingAssets":report.missing_assets}));
            }
            "launch" => {
                let id = arg_of(&args, "--version").ok_or("--version is required")?;
                let name = arg_of(&args, "--name").unwrap_or_else(|| "Player".into());
                let ram: u32 = arg_of(&args, "--ram").and_then(|v| v.parse().ok()).unwrap_or(4096);
                let w: u32 = arg_of(&args, "--width").and_then(|v| v.parse().ok()).unwrap_or(854);
                let h: u32 = arg_of(&args, "--height").and_then(|v| v.parse().ok()).unwrap_or(480);
                cmd_launch(&game, &id, &name, ram, w, h)?;
                done(json!({}));
            }
            "java" => {
                let need: i32 = arg_of(&args, "--required").and_then(|v| v.parse().ok()).unwrap_or(21);
                match find_java(need) {
                    Some((p, v)) => emit(json!({"type":"java","path":p.to_string_lossy(),"version":v,"downloaded":false})),
                    None => {
                        let (p, v) = ensure_java(need)?;
                        emit(json!({"type":"java","path":p.to_string_lossy(),"version":v,"downloaded":true}));
                    }
                }
                done(json!({}));
            }
            "oneclient" => {
                let want = arg_of(&args, "--version").unwrap_or_default();
                let id = install_oneclient(&game, &want)?;
                done(json!({"id":id}));
            }
            "fabric" => {
                let mc = arg_of(&args, "--version").ok_or("--version is required")?;
                let id = install_fabric(&game, &mc)?;
                done(json!({"id":id}));
            }
            "skin" => {
                let version = arg_of(&args, "--version").unwrap_or_default();
                let skin = arg_of(&args, "--skin").filter(|s| !s.is_empty()).map(PathBuf::from);
                let name = arg_of(&args, "--name").unwrap_or_default();
                let report = cmd_skin(&game, &version, skin.as_deref(), &name)?;
                done(report);
            }
            _ => {
                log("clamy-core commands: versions | status | install | launch | java | fabric | oneclient | skin");
            }
        }
        Ok(())
    })();

    if let Err(e) = result {
        fail(e);
    }
}
