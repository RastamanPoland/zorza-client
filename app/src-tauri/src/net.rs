//! Pobieranie plikow: sprawdzanie SHA-1, ponowne proby, rownolegle zadania.

use futures::stream::{self, StreamExt};
use serde_json::Value;
use sha1::{Digest, Sha1};
use std::collections::HashSet;
use std::path::{Path, PathBuf};
use std::time::Duration;

use crate::content::CfRoute;

#[derive(Clone, Debug)]
pub struct Task {
    pub url: String,
    pub dest: PathBuf,
    pub sha1: Option<String>,
    pub size: Option<u64>,
}

pub fn client() -> Result<reqwest::Client, String> {
    reqwest::Client::builder()
        .user_agent(crate::user_agent())
        .connect_timeout(Duration::from_secs(20))
        .timeout(Duration::from_secs(600))
        .redirect(reqwest::redirect::Policy::custom(|a| {
            // przekierowanie nie moze zejsc z szyfrowanego polaczenia na zwykle
            if a.previous().len() > 10 || !safe_redirect(a.previous().last(), a.url()) { a.stop() } else { a.follow() }
        }))
        .build()
        .map_err(|e| e.to_string())
}

fn safe_redirect(from: Option<&reqwest::Url>, to: &reqwest::Url) -> bool {
    to.scheme() == "https" || from.is_some_and(|f| f.scheme() != "https")
}

pub async fn get_json(client: &reqwest::Client, url: &str) -> Result<Value, String> {
    read_json(client.get(url), url).await
}

/// Jak get_json, ale bez internetu oddaje ostatnia zapamietana odpowiedz, zeby pobrana juz gre dalo sie uruchomic.
pub async fn cached_json(client: &reqwest::Client, url: &str) -> Result<Value, String> {
    let file = crate::root_dir().join("cache").join("meta").join(format!("{}.json", sha1_hex(url.as_bytes())));
    match get_json(client, url).await {
        Ok(v) => {
            let tmp = part_path(&file);
            let _ = std::fs::create_dir_all(file.parent().unwrap_or(&file));
            if std::fs::write(&tmp, v.to_string()).is_ok() {
                let _ = std::fs::rename(&tmp, &file);
            }
            Ok(v)
        }
        Err(e) => std::fs::read(&file).ok().and_then(|d| serde_json::from_slice(&d).ok()).ok_or(e),
    }
}

pub async fn post_json(client: &reqwest::Client, url: &str, body: &Value) -> Result<Value, String> {
    read_json(client.post(url).json(body), url).await
}

async fn read_json(req: reqwest::RequestBuilder, url: &str) -> Result<Value, String> {
    req.send()
        .await
        .map_err(|e| tr!("Connection error ({url}): {e}", "Błąd połączenia ({url}): {e}"))?
        .error_for_status()
        .map_err(|e| e.to_string())?
        .json::<Value>()
        .await
        .map_err(|e| tr!("Invalid response from {url}: {e}", "Nieprawidłowa odpowiedź z {url}: {e}"))
}

#[cfg(test)]
mod tests {
    #[test]
    fn cdn_hosts() {
        assert!(super::is_curseforge_cdn("https://edge.forgecdn.net/files/1/2/a.jar"));
        assert!(!super::is_curseforge_cdn("https://evilforgecdn.net/a"));
        assert!(!super::is_curseforge_cdn("https://cdn.modrinth.com/a"));
        assert_eq!(
            super::via_proxy("https://cf.example.com", "https://edge.forgecdn.net/files/1/2/a.jar"),
            "https://cf.example.com/cdn/edge.forgecdn.net/files/1/2/a.jar"
        );
    }

    #[test]
    fn redirects_stay_encrypted() {
        let u = |s: &str| reqwest::Url::parse(s).unwrap();
        assert!(super::safe_redirect(Some(&u("https://a.pl")), &u("https://b.pl")));
        assert!(!super::safe_redirect(Some(&u("https://a.pl")), &u("http://a.pl")));
        assert!(super::safe_redirect(Some(&u("http://192.168.0.2")), &u("http://192.168.0.2/x")));
    }

    fn task(url: &str, body: &[u8]) -> super::Task {
        super::Task { url: url.into(), dest: "x".into(), sha1: Some(super::sha1_hex(body)), size: None }
    }

    /// Serwer na jedno zapytanie; zwraca swoj adres i pierwsza linie zapytania.
    fn one_shot(status: &'static str, body: &'static str) -> (String, std::thread::JoinHandle<String>) {
        use std::io::{Read, Write};
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let base = format!("http://{}", server.local_addr().unwrap());
        let seen = std::thread::spawn(move || {
            let (mut c, _) = server.accept().unwrap();
            let mut buf = [0u8; 4096];
            let n = c.read(&mut buf).unwrap();
            write!(c, "HTTP/1.1 {status}\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{body}", body.len()).unwrap();
            String::from_utf8_lossy(&buf[..n]).lines().next().unwrap_or_default().to_string()
        });
        (base, seen)
    }

    #[test]
    fn direct_first_then_proxy() {
        let client = super::client().unwrap();
        let run = |t: &super::Task, base: &str| {
            tauri::async_runtime::block_on(super::fetch_via(&client, t, super::CfRoute::Proxy(base.into())))
        };
        // CurseForge odmawia -> posrednik
        let (cdn, _) = one_shot("403 Forbidden", "");
        let (proxy, seen) = one_shot("200 OK", "mod");
        assert_eq!(run(&task(&format!("{cdn}/files/a.jar"), b"mod"), &proxy).unwrap(), b"mod");
        assert!(seen.join().unwrap().starts_with("GET /cdn/"));
        // CurseForge odpowiada -> posrednik (tu nieczynny) nie jest potrzebny
        let (cdn, _) = one_shot("200 OK", "mod");
        assert_eq!(run(&task(&format!("{cdn}/files/a.jar"), b"mod"), "http://127.0.0.1:9").unwrap(), b"mod");
    }

    /// Wymaga internetu: cargo test -- --ignored
    #[test]
    #[ignore]
    fn curseforge_live() {
        let mut t = task("https://edge.forgecdn.net/files/4712/868/jei-1.20.1-forge-15.2.0.27.jar", b"");
        t.sha1 = None;
        let route = super::CfRoute::Proxy("http://127.0.0.1:9".into());
        let got = tauri::async_runtime::block_on(super::fetch_via(&super::client().unwrap(), &t, route)).unwrap();
        assert_eq!(got.len(), 1112891);
    }
}

pub fn sha1_hex(data: &[u8]) -> String {
    let mut hasher = Sha1::new();
    hasher.update(data);
    hasher.finalize().iter().map(|b| format!("{b:02x}")).collect()
}

fn is_done(t: &Task) -> bool {
    match std::fs::metadata(&t.dest) {
        Ok(m) => m.is_file() && t.size.map_or(true, |s| m.len() == s),
        Err(_) => false,
    }
}

fn part_path(p: &Path) -> PathBuf {
    let mut s = p.as_os_str().to_owned();
    s.push(".part");
    PathBuf::from(s)
}

fn is_curseforge_cdn(url: &str) -> bool {
    let host = url.strip_prefix("https://").unwrap_or_default().split(['/', ':']).next().unwrap_or_default();
    host == "forgecdn.net" || host.ends_with(".forgecdn.net")
}

/// https://edge.forgecdn.net/files/… -> {posrednik}/cdn/edge.forgecdn.net/files/…
fn via_proxy(base: &str, url: &str) -> String {
    format!("{base}/cdn/{}", url.trim_start_matches("https://"))
}

async fn fetch(client: &reqwest::Client, t: &Task) -> Result<Vec<u8>, String> {
    let route = if is_curseforge_cdn(&t.url) { crate::content::cf_route() } else { CfRoute::Off };
    fetch_via(client, t, route).await
}

/// Pliki ida prosto z CurseForge, zeby nie obciazac posrednika; on pobiera je dopiero, gdy to sie nie uda.
async fn fetch_via(client: &reqwest::Client, t: &Task, route: CfRoute) -> Result<Vec<u8>, String> {
    let mut req = client.get(&t.url);
    if let CfRoute::Key(key) = &route {
        req = req.header("x-api-key", key);
    }
    match (read_checked(req, t).await, route) {
        (Err(_), CfRoute::Proxy(base)) => read_checked(client.get(via_proxy(&base, &t.url)), t).await,
        (result, _) => result,
    }
}

async fn read_checked(req: reqwest::RequestBuilder, t: &Task) -> Result<Vec<u8>, String> {
    let bytes = req
        .send()
        .await
        .map_err(|e| e.to_string())?
        .error_for_status()
        .map_err(|e| e.to_string())?
        .bytes()
        .await
        .map_err(|e| e.to_string())?;
    if let Some(want) = &t.sha1 {
        if !want.is_empty() && sha1_hex(&bytes) != want.to_lowercase() {
            return Err(tr!("checksum mismatch", "zła suma kontrolna"));
        }
    }
    Ok(bytes.to_vec())
}

pub async fn download(client: &reqwest::Client, t: &Task) -> Result<(), String> {
    if is_done(t) {
        return Ok(());
    }
    if let Some(dir) = t.dest.parent() {
        std::fs::create_dir_all(dir).map_err(|e| tr!("Cannot create {}: {e}", "Nie można utworzyć {}: {e}", dir.display()))?;
    }
    let mut last = String::new();
    for attempt in 0..3u64 {
        match fetch(client, t).await {
            Ok(bytes) => {
                let tmp = part_path(&t.dest);
                std::fs::write(&tmp, &bytes).map_err(|e| tr!("Cannot save {}: {e}", "Nie można zapisać {}: {e}", tmp.display()))?;
                std::fs::rename(&tmp, &t.dest).map_err(|e| tr!("Cannot save {}: {e}", "Nie można zapisać {}: {e}", t.dest.display()))?;
                return Ok(());
            }
            Err(e) => {
                last = e;
                tokio::time::sleep(Duration::from_secs(1 + attempt)).await;
            }
        }
    }
    Err(tr!("Could not download {}: {last}", "Nie udało się pobrać {}: {last}", t.url))
}

/// Pobiera brakujace pliki rownolegle. progress(gotowe, wszystkie).
pub async fn download_all<F: Fn(usize, usize)>(
    client: &reqwest::Client,
    tasks: Vec<Task>,
    workers: usize,
    progress: F,
) -> Result<(), String> {
    let mut seen = HashSet::new();
    let todo: Vec<Task> = tasks.into_iter().filter(|t| !is_done(t) && seen.insert(t.dest.clone())).collect();
    let total = todo.len();
    if total == 0 {
        return Ok(());
    }
    let mut results = stream::iter(todo.into_iter().map(|t| {
        let c = client.clone();
        async move { download(&c, &t).await }
    }))
    .buffer_unordered(workers);
    let mut done = 0;
    while let Some(r) = results.next().await {
        r?;
        done += 1;
        progress(done, total);
    }
    Ok(())
}
