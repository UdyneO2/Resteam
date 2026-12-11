use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;

/// Ubah isi address bar menjadi URL web atau pencarian.
pub fn resolve(input: &str) -> String {
    let s = input.trim();
    if s.is_empty() {
        return "about:blank".into();
    }
    let lower = s.to_ascii_lowercase();
    if lower.starts_with("https://") || lower.starts_with("http://") {
        return s.into();
    }
    let host = s.split(['/', '?', '#']).next().unwrap_or("");
    let looks_like_host = !s.contains(char::is_whitespace)
        && !host.contains('@')
        && (host.contains('.') && !host.starts_with('.') && !host.ends_with('.')
            || host == "localhost"
            || host.starts_with("localhost:"));
    if looks_like_host {
        return format!("https://{s}");
    }
    let query: String = s
        .bytes()
        .map(|b| match b {
            b'a'..=b'z' | b'A'..=b'Z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                (b as char).to_string()
            }
            _ => format!("%{b:02X}"),
        })
        .collect();
    format!("https://duckduckgo.com/?q={query}")
}

#[no_mangle]
pub extern "system" fn Java_dev_browser_Core_resolve<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    input: JString<'a>,
) -> jstring {
    let text: String = env.get_string(&input).map(Into::into).unwrap_or_default();
    env.new_string(resolve(&text))
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

/// Simpan entri terbaru di baris teratas tanpa duplikat. `None` berarti hapus.
pub fn update(path: &str, url: &str, title: Option<&str>, limit: usize) -> std::io::Result<()> {
    let old = match std::fs::read_to_string(path) {
        Ok(s) => s,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => String::new(),
        Err(e) => return Err(e),
    };
    let new = title.map(|t| format!("{url}\t{}", t.replace(['\t', '\n', '\r'], " ")));
    let lines: Vec<&str> = new
        .as_deref()
        .into_iter()
        .chain(old.lines().filter(|l| l.split('\t').next() != Some(url)))
        .take(limit)
        .collect();
    let tmp = format!("{path}.tmp");
    std::fs::write(&tmp, lines.join("\n"))?;
    std::fs::rename(tmp, path)
}

fn text(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(Into::into).unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_dev_browser_Core_record<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    path: JString<'a>,
    url: JString<'a>,
    title: JString<'a>,
) {
    let (p, u, t) = (text(&mut env, &path), text(&mut env, &url), text(&mut env, &title));
    let _ = update(&p, &u, Some(&t), 500);
}

#[no_mangle]
pub extern "system" fn Java_dev_browser_Core_remove<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    path: JString<'a>,
    url: JString<'a>,
) {
    let (p, u) = (text(&mut env, &path), text(&mut env, &url));
    let _ = update(&p, &u, None, 500);
}

/// Kenali file atau playlist video dari ekstensi path URL.
pub fn is_video(url: &str) -> bool {
    let path = url.split(['?', '#']).next().unwrap_or("").to_ascii_lowercase();
    [".mp4", ".webm", ".m4v", ".mov", ".m3u8", ".mpd", ".mp3", ".m4a", ".aac", ".ogg"]
        .iter()
        .any(|ext| path.ends_with(ext))
}

#[no_mangle]
pub extern "system" fn Java_dev_browser_Core_isVideo<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    url: JString<'a>,
) -> jni::sys::jboolean {
    is_video(&text(&mut env, &url)) as jni::sys::jboolean
}

fn host_of(url: &str) -> String {
    let rest = url.trim().split_once("://").map_or(url.trim(), |p| p.1);
    let auth = rest.split(['/', '?', '#']).next().unwrap_or("");
    let host = auth.rsplit('@').next().unwrap_or("");
    host.split(':').next().unwrap_or("").to_ascii_lowercase()
}

fn within(host: &str, domain: &str) -> bool {
    host == domain || host.strip_suffix(domain).is_some_and(|h| h.ends_with('.'))
}

const ADS: &[&str] = &["doubleclick.net", "googlesyndication.com", "googleadservices.com",
    "adnxs.com", "taboola.com", "outbrain.com", "popads.net", "amazon-adsystem.com"];
const TRACKERS: &[&str] = &["google-analytics.com", "googletagmanager.com",
    "scorecardresearch.com", "hotjar.com"];

pub fn is_blocked(url: &str, page: &str, allow: &str, trackers: bool) -> bool {
    if allow.lines().map(host_of).any(|d| !d.is_empty() && within(page, &d)) {
        return false;
    }
    let host = host_of(url);
    ADS.iter().any(|d| within(&host, d)) || trackers && TRACKERS.iter().any(|d| within(&host, d))
}

#[no_mangle]
pub extern "system" fn Java_dev_browser_Core_isBlocked<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    url: JString<'a>,
    page: JString<'a>,
    allow: JString<'a>,
    trackers: jni::sys::jboolean,
) -> jni::sys::jboolean {
    let (u, p, a) = (text(&mut env, &url), text(&mut env, &page), text(&mut env, &allow));
    is_blocked(&u, &p, &a, trackers != 0) as jni::sys::jboolean
}

#[cfg(test)]
mod tests {
    use super::resolve;

    #[test]
    fn adblock() {
        use super::is_blocked;
        assert!(is_blocked("https://ad.doubleclick.net/x", "a.id", "", false));
        assert!(!is_blocked("https://notdoubleclick.net/x", "a.id", "", true));
        assert!(!is_blocked("https://ad.doubleclick.net/x", "www.a.id", "a.id", true));
    }

    #[test]
    fn url_dan_pencarian() {
        assert_eq!(resolve("rust-lang.org"), "https://rust-lang.org");
        assert_eq!(resolve("a b"), "https://duckduckgo.com/?q=a%20b");
        assert!(resolve("javascript:alert(1)").starts_with("https://duckduckgo.com"));
    }
}
