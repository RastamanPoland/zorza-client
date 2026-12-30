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
        .build()
        .map_err(|e| e.to_string())
}

pub async fn get_json(client: &reqwest::Client, url: &str) -> Result<Value, String> {
    client
        .get(url)
        .send()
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
    // CurseForge wymaga klucza takze przy pobieraniu plikow: dokleja go posrednik albo my (wlasny klucz)
    let route = if is_curseforge_cdn(&t.url) { crate::content::cf_route() } else { CfRoute::Off };
    let req = match route {
        CfRoute::Proxy(base) => client.get(via_proxy(&base, &t.url)),
        CfRoute::Key(key) => client.get(&t.url).header("x-api-key", key),
        CfRoute::Off => client.get(&t.url),
    };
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
