// التحديث من إصدارات GitHub (الآلية نفسها في GT-SHARIK). لا يُثبَّت ملفّ إلّا إذا طابق SHA-256 الخاصّ به
// ملفّ SHA256SUMS.txt في الإصدار، ولا يُنزَّل شيء إلّا بـ HTTPS ومن خوادم GitHub وحدها.
//   AppImage: يستبدل الملفّ نفسه (وتُحفظ النسخة السابقة في ~/.cache/bassam-social/previous.AppImage).
//   deb / rpm: يثبّته مدير حزم النظام عبر pkexec (يطلب كلمة مرور المستخدم).

use serde_json::Value;
use sha2::{Digest, Sha256};
use std::fs;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::Duration;
use url::Url;

const API: &str = "https://api.github.com/repos/SalehGNUTUX/bassam-app/releases?per_page=10";
const HOSTS: [&str; 4] = [
    "api.github.com",
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
];

/// طريقة تثبيت النسخة التي تعمل الآن.
#[derive(Clone, Debug)]
pub enum Kind {
    AppImage(PathBuf),
    Deb,
    Rpm,
    /// تعمل من مجلّد البناء أو بطريقة لا نعرف تحديثها: نكتفي بالإشارة إلى صفحة الإصدار.
    Unknown,
}

pub fn kind() -> Kind {
    if let Some(p) = std::env::var_os("APPIMAGE") {
        return Kind::AppImage(PathBuf::from(p));
    }
    if Path::new("/var/lib/dpkg/info/bassam-social.list").exists() {
        return Kind::Deb;
    }
    let rpm = Command::new("rpm")
        .args(["-q", "bassam-social"])
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .status()
        .map(|s| s.success())
        .unwrap_or(false);
    if rpm {
        return Kind::Rpm;
    }
    Kind::Unknown
}

/// هل اسم الملفّ هو حزمة هذا النوع لمعالج هذا الجهاز؟ (مثل bassam-social_2.0.1_amd64.deb)
fn asset_matches(kind: &Kind, name: &str) -> bool {
    let x86 = std::env::consts::ARCH == "x86_64";
    let (prefix, suffix) = match kind {
        Kind::AppImage(_) | Kind::Unknown => ("bassam-social_", if x86 { "_amd64.AppImage" } else { "_aarch64.AppImage" }),
        Kind::Deb => ("bassam-social_", if x86 { "_amd64.deb" } else { "_arm64.deb" }),
        Kind::Rpm => ("bassam-social-", if x86 { ".x86_64.rpm" } else { ".aarch64.rpm" }),
    };
    name.strip_prefix(prefix)
        .and_then(|r| r.strip_suffix(suffix))
        .is_some_and(|mid| !mid.is_empty() && mid.chars().all(|c| c.is_ascii_digit() || c == '.' || c == '-'))
}

fn ver(s: &str) -> Option<[u32; 3]> {
    let s = s.trim().trim_start_matches('v');
    let mut it = s.split('.').map(|p| p.parse::<u32>().ok());
    let v = [it.next()??, it.next()??, it.next()??];
    if it.next().is_some() {
        return None;
    }
    Some(v)
}

/// إصدار أحدث متاح.
#[derive(Clone, Debug)]
pub struct Found {
    pub version: String,
    pub notes: String,
    pub size: u64,
    url: String,
    name: String,
    sums: String,
}

fn agent() -> ureq::Agent {
    ureq::AgentBuilder::new()
        .redirects(0) // نتبع التحويلات بأنفسنا كي لا نخرج عن خوادم GitHub
        .timeout_connect(Duration::from_secs(20))
        .timeout_read(Duration::from_secs(60))
        .build()
}

/// GET بـ HTTPS إلى خوادم GitHub فقط، مع اتّباع التحويلات (5 على الأكثر).
fn get(url: &str) -> Result<ureq::Response, String> {
    let agent = agent();
    let mut url = Url::parse(url).map_err(|e| e.to_string())?;
    for _ in 0..6 {
        let host = url.host_str().unwrap_or_default().to_string();
        if url.scheme() != "https" || !HOSTS.contains(&host.as_str()) {
            return Err(format!("host not allowed: {host}"));
        }
        let accept = if host == "api.github.com" { "application/vnd.github+json" } else { "application/octet-stream" };
        let resp = match agent.get(url.as_str()).set("User-Agent", "bassam-app-updater").set("Accept", accept).call() {
            Ok(r) => r,
            Err(ureq::Error::Status(_, r)) => r,
            Err(e) => return Err(e.to_string()),
        };
        match resp.status() {
            200 => return Ok(resp),
            300..=399 => {
                let loc = resp.header("location").ok_or("redirect without location")?;
                url = url.join(loc).map_err(|e| e.to_string())?;
            }
            code => return Err(format!("HTTP {code}")),
        }
    }
    Err("too many redirects".into())
}

fn text(url: &str) -> Result<String, String> {
    let mut s = String::new();
    get(url)?
        .into_reader()
        .take(4 * 1024 * 1024)
        .read_to_string(&mut s)
        .map_err(|e| e.to_string())?;
    Ok(s)
}

/// يبحث عن إصدار أحدث من current لهذا النوع والمعالج. None: المثبّت هو الأحدث.
pub fn check(current: &str, kind: &Kind) -> Result<Option<Found>, String> {
    let list: Value = serde_json::from_str(&text(API)?).map_err(|e| e.to_string())?;
    let cur = ver(current).unwrap_or([0, 0, 0]);
    let mut best: Option<([u32; 3], Found)> = None;
    for r in list.as_array().into_iter().flatten() {
        let Some(v) = r["tag_name"].as_str().and_then(ver) else { continue };
        if r["draft"].as_bool() == Some(true) || r["prerelease"].as_bool() == Some(true) {
            continue;
        }
        let assets = r["assets"].as_array().cloned().unwrap_or_default();
        let pkg = assets.iter().find(|a| a["name"].as_str().is_some_and(|n| asset_matches(kind, n)));
        let sums = assets.iter().find(|a| a["name"].as_str() == Some("SHA256SUMS.txt"));
        let (Some(pkg), Some(sums)) = (pkg, sums) else { continue };
        if best.as_ref().is_some_and(|(b, _)| v <= *b) {
            continue;
        }
        let notes: String = r["body"].as_str().unwrap_or_default().chars().take(3000).collect();
        best = Some((
            v,
            Found {
                version: format!("{}.{}.{}", v[0], v[1], v[2]),
                notes,
                size: pkg["size"].as_u64().unwrap_or(0),
                url: pkg["browser_download_url"].as_str().unwrap_or_default().to_string(),
                name: pkg["name"].as_str().unwrap_or_default().to_string(),
                sums: sums["browser_download_url"].as_str().unwrap_or_default().to_string(),
            },
        ));
    }
    Ok(best.filter(|(v, _)| *v > cur).map(|(_, f)| f))
}

fn cache_dir() -> Result<PathBuf, String> {
    let home = std::env::var_os("HOME").ok_or("no HOME")?;
    let d = PathBuf::from(home).join(".cache/bassam-social/updates");
    fs::create_dir_all(&d).map_err(|e| e.to_string())?;
    Ok(d)
}

/// ينزّل ويتحقّق ويثبّت. عند النجاح يعيد مسار البرنامج الذي يُعاد تشغيله.
pub fn install(f: &Found, kind: &Kind, progress: impl Fn(f64)) -> Result<PathBuf, String> {
    if matches!(kind, Kind::Unknown) {
        return Err("manual".into());
    }
    let sums = text(&f.sums)?;
    let want = sums
        .lines()
        .map(|l| l.split_whitespace().collect::<Vec<_>>())
        .find(|p| p.len() >= 2 && p[1].trim_start_matches('*') == f.name)
        .map(|p| p[0].to_ascii_lowercase())
        .filter(|h| h.len() == 64 && h.chars().all(|c| c.is_ascii_hexdigit()))
        .ok_or("no checksum")?;

    let dir = cache_dir()?;
    let file = dir.join(&f.name);
    let part = dir.join(format!("{}.part", f.name));
    {
        let resp = get(&f.url)?;
        let total = resp.header("content-length").and_then(|s| s.parse::<u64>().ok()).unwrap_or(f.size);
        let mut reader = resp.into_reader();
        let mut out = fs::File::create(&part).map_err(|e| e.to_string())?;
        let mut hash = Sha256::new();
        let mut buf = vec![0u8; 256 * 1024];
        let mut got = 0u64;
        let mut last = std::time::Instant::now();
        loop {
            let n = reader.read(&mut buf).map_err(|e| e.to_string())?;
            if n == 0 {
                break;
            }
            out.write_all(&buf[..n]).map_err(|e| e.to_string())?;
            hash.update(&buf[..n]);
            got += n as u64;
            if total > 0 && last.elapsed() > Duration::from_millis(250) {
                last = std::time::Instant::now();
                progress(got as f64 / total as f64);
            }
        }
        out.flush().map_err(|e| e.to_string())?;
        let sha = hash.finalize().iter().map(|b| format!("{b:02x}")).collect::<String>();
        if sha != want {
            let _ = fs::remove_file(&part);
            return Err("checksum mismatch".into());
        }
    }
    fs::rename(&part, &file).map_err(|e| e.to_string())?;
    progress(1.0);

    match kind {
        Kind::AppImage(target) => {
            use std::os::unix::fs::PermissionsExt;
            let _ = fs::copy(target, dir.join("../previous.AppImage"));
            let tmp = target.with_extension("AppImage.new");
            fs::copy(&file, &tmp).map_err(|e| e.to_string())?;
            fs::set_permissions(&tmp, fs::Permissions::from_mode(0o755)).map_err(|e| e.to_string())?;
            fs::rename(&tmp, target).map_err(|e| e.to_string())?;
            let _ = fs::remove_file(&file);
            Ok(target.clone())
        }
        Kind::Deb | Kind::Rpm => {
            let path = file.to_string_lossy().to_string();
            let args: Vec<&str> = if matches!(kind, Kind::Deb) {
                vec!["apt-get", "install", "-y", &path]
            } else if Path::new("/usr/bin/dnf").exists() {
                vec!["dnf", "install", "-y", &path]
            } else {
                vec!["zypper", "--non-interactive", "install", "--allow-unsigned-rpm", &path]
            };
            let status = Command::new("pkexec").args(&args).status().map_err(|e| e.to_string())?;
            let _ = fs::remove_file(&file);
            match status.code() {
                Some(0) => Ok(std::env::current_exe().unwrap_or_else(|_| PathBuf::from("/usr/bin/bassam-social"))),
                Some(126) | Some(127) => Err("cancelled".into()),
                _ => Err("install failed".into()),
            }
        }
        Kind::Unknown => unreachable!(),
    }
}

/// يشغّل النسخة الجديدة بعد لحظة من خروج هذه (قفل النسخة الواحدة يمنعها قبل ذلك).
pub fn restart_later(exe: &Path) {
    let mut cmd = Command::new("/bin/sh");
    cmd.arg("-c").arg("sleep 2; exec \"$0\"").arg(exe);
    for (k, _) in std::env::vars_os() {
        let k = k.to_string_lossy().to_string();
        if ["APPIMAGE", "APPDIR", "OWD", "ARGV0"].contains(&k.as_str()) {
            cmd.env_remove(&k);
        }
    }
    let _ = cmd.spawn();
}

// ── الإعدادات: ~/.config/bassam-social/updates.json ──
fn settings_path() -> Option<PathBuf> {
    let base = std::env::var_os("XDG_CONFIG_HOME")
        .map(PathBuf::from)
        .or_else(|| std::env::var_os("HOME").map(|h| PathBuf::from(h).join(".config")))?;
    Some(base.join("bassam-social/updates.json"))
}

fn settings() -> Value {
    settings_path()
        .and_then(|p| fs::read_to_string(p).ok())
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_else(|| serde_json::json!({}))
}

fn save(v: &Value) {
    if let Some(p) = settings_path() {
        if let Some(d) = p.parent() {
            let _ = fs::create_dir_all(d);
        }
        let _ = fs::write(p, v.to_string());
    }
}

pub fn auto_enabled() -> bool {
    settings()["auto"].as_bool().unwrap_or(true)
}

pub fn set_auto(on: bool) {
    let mut s = settings();
    s["auto"] = Value::Bool(on);
    save(&s);
}

pub fn skipped() -> Option<String> {
    settings()["skipped"].as_str().map(str::to_string)
}

pub fn skip(version: &str) {
    let mut s = settings();
    s["skipped"] = Value::String(version.to_string());
    save(&s);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn versions() {
        assert_eq!(ver("v2.0.1"), Some([2, 0, 1]));
        assert_eq!(ver("2.10.0"), Some([2, 10, 0]));
        assert_eq!(ver("2.0"), None);
        assert_eq!(ver("2.0.1.4"), None);
    }

    #[test]
    fn assets() {
        let x86 = std::env::consts::ARCH == "x86_64";
        if x86 {
            assert!(asset_matches(&Kind::Deb, "bassam-social_2.0.1_amd64.deb"));
            assert!(!asset_matches(&Kind::Deb, "bassam-social_2.0.1_arm64.deb"));
            assert!(asset_matches(&Kind::Rpm, "bassam-social-2.0.1-1.x86_64.rpm"));
            assert!(asset_matches(&Kind::AppImage(PathBuf::new()), "bassam-social_2.0.1_amd64.AppImage"));
            assert!(!asset_matches(&Kind::Deb, "evil_2.0.1_amd64.deb"));
            assert!(!asset_matches(&Kind::Deb, "bassam-social__amd64.deb"));
        }
    }
}
