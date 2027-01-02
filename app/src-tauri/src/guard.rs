//! Sprawdzanie modow przed uruchomieniem gry: czy plik jest znany na Modrinth lub CurseForge i czy nie ma w nim sladow kradziezy.
//! To ostrzezenie, nie mur: mod dziala z prawami gracza, a dobrze ukryty kod przejdzie przez kazde takie szukanie.

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeSet, HashMap};
use std::io::{Cursor, Read, Seek};
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::Duration;

use crate::content::{self, arr};
use crate::net::sha1_hex;

/// Slady, ktore zglaszamy takze w plikach ze znanych stron, bo zwykly mod ich nie potrzebuje.
const STRONG: [&str; 3] = ["login", "decrypt", "browser"];
const MAX_ENTRY: u64 = 64 << 20;
const MAX_TOTAL: u64 = 1 << 30;

#[derive(Serialize, Debug, Clone, PartialEq)]
pub struct Suspect {
    /// Sciezka w folderze mods.
    pub file: String,
    pub sha1: String,
    /// Nie ma go ani na Modrinth, ani na CurseForge.
    pub unknown: bool,
    pub signs: Vec<&'static str>,
}

#[derive(Serialize, Debug, Default)]
pub struct Verdict {
    pub suspects: Vec<Suspect>,
    /// Strony, z ktorymi nie udalo sie polaczyc.
    pub offline: Vec<&'static str>,
}

/// Sumy kontrolne plikow: potwierdzone przez strone z modami, przeszukane bez zastrzezen i zaakceptowane przez gracza.
#[derive(Serialize, Deserialize, Default)]
struct Known {
    #[serde(default)]
    listed: BTreeSet<String>,
    #[serde(default)]
    clean: BTreeSet<String>,
    #[serde(default)]
    trusted: BTreeSet<String>,
}

static LOCK: Mutex<()> = Mutex::new(());

fn known_file() -> PathBuf {
    crate::root_dir().join("known-mods.json")
}

fn load() -> Known {
    std::fs::read(known_file()).ok().and_then(|d| serde_json::from_slice(&d).ok()).unwrap_or_default()
}

fn update(change: impl FnOnce(&mut Known)) {
    let _guard = LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let mut known = load();
    change(&mut known);
    let _ = std::fs::create_dir_all(crate::root_dir());
    let _ = crate::profiles::write_private(&known_file(), &serde_json::to_vec(&known).unwrap_or_default());
}

/// Zapamietuje sumy podane przez Modrinth albo CurseForge przy pobieraniu.
pub fn remember(sums: impl IntoIterator<Item = String>) {
    let sums: Vec<String> = sums.into_iter().filter(|x| x.len() == 40).map(|x| x.to_lowercase()).collect();
    if !sums.is_empty() {
        update(|k| k.listed.extend(sums));
    }
}

pub fn trust(sums: Vec<String>) {
    update(|k| k.trusted.extend(sums.into_iter().filter(|x| x.len() == 40 && x.chars().all(|c| c.is_ascii_hexdigit()))));
}

/// Odcisk pliku uzywany przez CurseForge: MurmurHash2 bez bialych znakow.
fn fingerprint(data: &[u8]) -> u32 {
    const M: u32 = 0x5bd1_e995;
    let bytes: Vec<u8> = data.iter().copied().filter(|b| !matches!(b, 9 | 10 | 13 | 32)).collect();
    let mut h = 1 ^ bytes.len() as u32;
    let mut parts = bytes.chunks_exact(4);
    for p in &mut parts {
        let mut k = u32::from_le_bytes([p[0], p[1], p[2], p[3]]).wrapping_mul(M);
        k ^= k >> 24;
        h = h.wrapping_mul(M) ^ k.wrapping_mul(M);
    }
    let rest = parts.remainder();
    if !rest.is_empty() {
        for (i, b) in rest.iter().enumerate() {
            h ^= u32::from(*b) << (8 * i);
        }
        h = h.wrapping_mul(M);
    }
    h ^= h >> 13;
    h = h.wrapping_mul(M);
    h ^ h >> 15
}

fn has(data: &[u8], what: &str) -> bool {
    memchr::memmem::find(data, what.as_bytes()).is_some()
}

/// Caly napis w pliku .class (nazwa metody, tekst), a nie jego kawalek.
fn has_exact(data: &[u8], what: &str) -> bool {
    let mut entry = vec![1, (what.len() >> 8) as u8, what.len() as u8];
    entry.extend(what.as_bytes());
    memchr::memmem::find(data, &entry).is_some()
}

#[derive(Default)]
struct Found {
    signs: BTreeSet<&'static str>,
    loads_code: bool,
    uses_net: bool,
}

fn look_into_class(name: &str, c: &[u8], out: &mut Found) {
    if has(c, ".zorza") || has(c, "launcher_accounts") || has(c, "launcher_msa_credentials") {
        out.signs.insert("login");
    }
    // sama biblioteka JNA zna te funkcje; liczy sie dopiero to, kto jej uzywa
    if !name.starts_with("com/sun/jna/") && (has(c, "CryptUnprotectData") || has(c, "Crypt32")) {
        out.signs.insert("decrypt");
    }
    if has(c, "Login Data") || has(c, "Local Storage") && has(c, "leveldb") {
        out.signs.insert("browser");
    }
    if has(c, "api/webhooks") {
        out.signs.insert("webhook");
    }
    let user = has(c, "net/minecraft/client/User") || has(c, "net/minecraft/class_320");
    if user && has_exact(c, "getAccessToken") || ["method_1674", "func_148254_d", "func_111286_b", "m_92547_"].iter().any(|m| has_exact(c, m)) {
        out.signs.insert("session");
    }
    if has_exact(c, "java/lang/ProcessBuilder") || has_exact(c, "java/lang/Runtime") && has_exact(c, "exec") {
        out.signs.insert("runs");
    }
    out.loads_code |= has_exact(c, "java/net/URLClassLoader") || has_exact(c, "defineClass");
    out.uses_net |= has_exact(c, "java/net/http/HttpClient") || has_exact(c, "java/net/HttpURLConnection") || has_exact(c, "openStream");
}

fn look_into<R: Read + Seek>(reader: R, depth: u8, left: &mut u64, out: &mut Found) -> Option<()> {
    let mut zip = zip::ZipArchive::new(reader).ok()?;
    for i in 0..zip.len() {
        let mut entry = zip.by_index(i).ok()?;
        let name = entry.name().trim_end_matches('/').to_string(); // Java czyta takze klasy o nazwie z ukosnikiem na koncu
        let lower = name.to_lowercase();
        if [".exe", ".bat", ".cmd", ".ps1", ".vbs", ".scr"].iter().any(|e| lower.ends_with(e)) {
            out.signs.insert("program");
        }
        let jar = lower.ends_with(".jar");
        if !jar && !lower.ends_with(".class") {
            continue;
        }
        let mut data = Vec::new();
        let limit = MAX_ENTRY.min(*left);
        (&mut entry).take(limit + 1).read_to_end(&mut data).ok()?;
        if data.len() as u64 > limit {
            return None;
        }
        *left -= data.len() as u64;
        if !jar {
            look_into_class(&name, &data, out);
        } else if depth >= 4 {
            return None;
        } else {
            look_into(Cursor::new(data), depth + 1, left, out)?;
        }
    }
    Some(())
}

/// Podejrzane slady w pliku. „unreadable” = nie dalo sie go przejrzec do konca.
fn signs(data: &[u8]) -> Vec<&'static str> {
    let mut found = Found::default();
    let mut left = MAX_TOTAL;
    if look_into(Cursor::new(data), 0, &mut left, &mut found).is_none() {
        found.signs.insert("unreadable");
    }
    if found.loads_code && found.uses_net {
        found.signs.insert("downloads");
    }
    found.signs.into_iter().collect()
}

/// Wlaczone pliki modow, takze z podfolderow (stare wersje Forge i Quilt je wczytuja).
fn files(dir: &Path, prefix: &str, depth: u8, out: &mut Vec<String>) {
    for e in std::fs::read_dir(dir).into_iter().flatten().flatten() {
        let name = format!("{prefix}{}", e.file_name().to_string_lossy());
        let lower = name.to_lowercase();
        if e.path().is_dir() {
            if depth < 2 {
                files(&e.path(), &format!("{name}/"), depth + 1, out);
            }
        } else if lower.ends_with(".jar") || lower.ends_with(".zip") || lower.ends_with(".litemod") {
            out.push(name);
        }
    }
}

struct Item {
    file: String,
    sha1: String,
    print: u32,
    signs: Option<Vec<&'static str>>,
}

fn read_all(game_dir: &Path, known: &Known) -> Result<Vec<Item>, String> {
    let dir = game_dir.join("mods");
    let mut names = Vec::new();
    files(&dir, "", 0, &mut names);
    names.retain(|n| !content::is_ingame(game_dir, n)); // wlasny mod i tak zaraz podmienia sync_ingame
    names.sort();
    let one = |name: &String| -> Result<Item, String> {
        let data = std::fs::read(dir.join(name)).map_err(|e| format!("{name}: {e}"))?;
        let sha1 = sha1_hex(&data);
        let (trusted, clean, listed) = (known.trusted.contains(&sha1), known.clean.contains(&sha1), known.listed.contains(&sha1));
        Ok(Item {
            print: if trusted || listed { 0 } else { fingerprint(&data) },
            signs: if trusted || clean { None } else { Some(signs(&data)) },
            file: name.clone(),
            sha1,
        })
    };
    std::thread::scope(|scope| {
        let n = std::thread::available_parallelism().map_or(4, |n| n.get()).min(8);
        let parts: Vec<_> = names.chunks(names.len().div_ceil(n).max(1)).map(|part| scope.spawn(move || part.iter().map(one).collect::<Result<Vec<_>, _>>())).collect();
        let mut out = Vec::new();
        for h in parts {
            out.extend(h.join().map_err(|_| "mods".to_string())??);
        }
        Ok(out)
    })
}

async fn on_modrinth(client: &reqwest::Client, sums: &[&String]) -> Result<BTreeSet<String>, String> {
    let mut out = BTreeSet::new();
    for part in sums.chunks(500) {
        let found = crate::net::post_json(client, &format!("{}/version_files", content::MODRINTH), &json!({"hashes": part, "algorithm": "sha1"})).await?;
        out.extend(found.as_object().into_iter().flatten().map(|(k, _)| k.to_lowercase()));
    }
    Ok(out)
}

/// Odcisk CurseForge latwo podrobic, dlatego liczy sie dopiero zgodne SHA-1 z odpowiedzi.
fn confirmed(files: &[Value]) -> BTreeSet<String> {
    files.iter().filter_map(content::cf_sha1).map(|x| x.to_lowercase()).collect()
}

async fn on_curseforge(client: &reqwest::Client, prints: &[u32]) -> Result<BTreeSet<String>, String> {
    let mut out = BTreeSet::new();
    for part in prints.chunks(1000) {
        let found = content::cf_post(client, "/fingerprints", json!({"fingerprints": part})).await?;
        let files: Vec<Value> = arr(&found["data"]["exactMatches"]).iter().map(|m| m["file"].clone()).collect();
        out.extend(confirmed(&files));
    }
    Ok(out)
}

/// Droga zapasowa: pliki projektow, z ktorych launcher pobieral mody tego profilu.
async fn on_projects(client: &reqwest::Client, ids: BTreeSet<String>) -> Result<BTreeSet<String>, String> {
    let mut out = BTreeSet::new();
    for id in ids.iter().filter(|i| i.chars().all(|c| c.is_ascii_digit())) {
        out.extend(confirmed(&arr(&content::cf_get(client, &format!("/mods/{id}/files?pageSize=50")).await?["data"])));
    }
    Ok(out)
}

async fn within<T>(secs: u64, job: impl std::future::Future<Output = Result<T, String>>) -> Option<T> {
    tokio::time::timeout(Duration::from_secs(secs), job).await.ok()?.ok()
}

pub async fn check(game_dir: &Path) -> Result<Verdict, String> {
    let dir = game_dir.to_path_buf();
    let items = tauri::async_runtime::spawn_blocking(move || read_all(&dir, &load())).await.map_err(|e| e.to_string())??;
    let client = crate::net::client()?;
    let known = load();
    let mut listed = known.listed;
    let mut offline = Vec::new();

    let open = |listed: &BTreeSet<String>| items.iter().filter(|i| !known.trusted.contains(&i.sha1) && !listed.contains(&i.sha1)).collect::<Vec<_>>();
    let ask = open(&listed);
    if !ask.is_empty() {
        match within(12, on_modrinth(&client, &ask.iter().map(|i| &i.sha1).collect::<Vec<_>>())).await {
            Some(found) => listed.extend(found),
            None => offline.push("Modrinth"),
        }
    }
    let ask = open(&listed);
    if !ask.is_empty() && content::cf_route() == content::CfRoute::Off {
        offline.push("CurseForge");
    } else if !ask.is_empty() {
        let found = match within(12, on_curseforge(&client, &ask.iter().map(|i| i.print).collect::<Vec<_>>())).await {
            Some(found) => Some(found),
            None => {
                let ids = content::list_mods(game_dir).into_iter().filter(|m| m.source == "curseforge" && ask.iter().any(|i| i.file == m.file)).map(|m| m.id).collect();
                within(12, on_projects(&client, ids)).await.map(|f| listed.extend(f));
                None
            }
        };
        match found {
            Some(found) => listed.extend(found),
            None if !open(&listed).is_empty() => offline.push("CurseForge"),
            None => {}
        }
    }

    let mine: HashMap<&str, &Item> = items.iter().map(|i| (i.sha1.as_str(), i)).collect();
    update(|k| {
        k.listed.extend(mine.keys().filter(|x| listed.contains(**x)).map(|x| x.to_string()));
        k.clean.extend(items.iter().filter(|i| i.signs.as_ref().is_some_and(Vec::is_empty)).map(|i| i.sha1.clone()));
    });
    let mut suspects: Vec<Suspect> = items.iter().filter(|i| !known.trusted.contains(&i.sha1)).filter_map(|i| {
        let unknown = !listed.contains(&i.sha1);
        let signs: Vec<&str> = i.signs.iter().flatten().copied().filter(|x| unknown || STRONG.contains(x)).collect();
        (unknown || !signs.is_empty()).then(|| Suspect { file: i.file.clone(), sha1: i.sha1.clone(), unknown, signs })
    }).collect();
    suspects.sort_by_key(|x| !x.signs.iter().any(|y| STRONG.contains(y)));
    // bez internetu „nieznany” nic nie znaczy, wiec zostaja tylko pliki ze sladami
    if offline.contains(&"Modrinth") {
        suspects.retain(|x| !x.signs.is_empty());
    }
    Ok(Verdict { suspects, offline })
}

/// Wylacza pliki, dopisujac „.disabled”, tak jak przelacznik na liscie modow.
pub fn disable(game_dir: &Path, names: &[String]) -> Result<(), String> {
    for name in names {
        let path = content::safe_join(&game_dir.join("mods"), name)?;
        let mut off = path.clone().into_os_string();
        off.push(".disabled");
        std::fs::rename(&path, off).map_err(|e| format!("{name}: {e}"))?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::jar::tests::jar;

    fn class(texts: &[&str]) -> Vec<u8> {
        texts.iter().flat_map(|t| [&[1, 0, t.len() as u8][..], t.as_bytes()].concat()).collect()
    }

    #[test]
    fn curseforge_fingerprint() {
        // wartosci wzorcowe MurmurHash2 (seed 1)
        assert_eq!(fingerprint(b""), 1540447798);
        assert_eq!(fingerprint(b"a b\r\n\tc"), fingerprint(b"abc"));
        assert_ne!(fingerprint(b"abcd"), fingerprint(b"abce"));
    }

    #[test]
    fn finds_signs() {
        assert!(signs(&jar(&[("a/A.class", &class(&["getRuntime", "java/lang/Runtime", "maxMemory", "execute"]))])).is_empty());
        let thief = jar(&[("a/A.class", &class(&["AppData/.zorza/auth.json", "https://discord.com/api/webhooks/1"]))]);
        assert_eq!(signs(&thief), ["login", "webhook"]);
        assert_eq!(signs(&jar(&[("META-INF/jars/b.jar", &thief)])), ["login", "webhook"]);
        assert_eq!(signs(&jar(&[("a.class/", &class(&["net/minecraft/client/User", "getAccessToken"]))])), ["session"]);
        assert_eq!(signs(&jar(&[("a.class", &class(&["java/net/URLClassLoader"])), ("b.class", &class(&["openStream"])), ("x/run.EXE", b"")])), ["downloads", "program"]);
        assert!(signs(&jar(&[("com/sun/jna/platform/win32/Crypt32.class", &class(&["CryptUnprotectData"]))])).is_empty());
        assert_eq!(signs(b"to nie zip"), ["unreadable"]);
    }

    /// Wymaga internetu: cargo test -- --ignored. ZORZA_TEST_MODS = folder gry z modami.
    #[test]
    #[ignore]
    fn live_guard() {
        let dir = PathBuf::from(std::env::var("ZORZA_TEST_MODS").unwrap());
        let _ = std::fs::remove_file(known_file());
        for _ in 0..2 {
            let start = std::time::Instant::now();
            let v = tauri::async_runtime::block_on(check(&dir)).unwrap();
            println!("{:?} bez polaczenia: {:?}", start.elapsed(), v.offline);
            for x in v.suspects {
                println!("  {} nieznany={} {:?}", x.file, x.unknown, x.signs);
            }
        }
    }
}
