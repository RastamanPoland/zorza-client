//! Mody, modpacki, paczki zasobow i danych z Modrinth oraz CurseForge.
//! Indeksy zainstalowanych plikow sa wspolne z wersja w Pythonie.

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet, VecDeque};
use std::io::Read;
use std::path::{Component, Path, PathBuf};

use crate::game::Reporter;
use crate::jar::{self, Problem};
use crate::net::{download, download_all, get_json, post_json, Task};
use crate::{profiles, root_dir};

pub(crate) const MODRINTH: &str = "https://api.modrinth.com/v2";
const CURSEFORGE: &str = "https://api.curseforge.com/v1";

#[derive(Serialize, Deserialize, Clone, Debug, Default)]
pub struct Hit {
    pub source: String,
    pub id: String,
    pub title: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub downloads: u64,
    #[serde(default)]
    pub author: String,
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub icon: String,
    /// Wersja wybrana przez gracza (id z serwisu). Puste = najnowsza pasujaca.
    #[serde(default)]
    pub version: String,
}

/// Jedna wersja moda, paczki albo modpacka do wyboru.
#[derive(Serialize, Debug)]
pub struct ItemVersion {
    pub id: String,
    pub name: String,
    /// "release" | "beta" | "alpha"
    pub kind: &'static str,
    pub date: String,
    pub games: Vec<String>,
    /// Pasuje do wersji gry w profilu.
    pub fits: bool,
}

#[derive(Serialize)]
pub struct Details {
    pub description: String,
    pub categories: Vec<String>,
    pub updated: String,
    pub license: String,
    pub followers: Option<u64>,
    pub links: Vec<(String, String)>,
}

#[derive(Serialize, Clone)]
pub struct Blocked {
    pub name: String,
    pub file: String,
    pub folder: String,
    pub url: String,
}

#[derive(Serialize)]
pub struct ModpackInfo {
    pub name: String,
    pub game_version: String,
    pub loader: String,
    pub loader_version: String,
    pub version: String,
    pub files: usize,
    pub blocked: Vec<Blocked>,
    pub missing: usize,
}

#[derive(Serialize)]
pub struct InstalledFile {
    pub file: String,
    pub base: String,
    pub enabled: bool,
    pub title: String,
    pub source: String,
    pub id: String,
    pub version: String,
}

// ------------------------------------------------------------------ pomocnicze

/// Droga do CurseForge: przez posrednika (klucz jest na serwerze) albo wprost, z wlasnym kluczem gracza.
#[derive(Clone, Debug, PartialEq)]
pub enum CfRoute {
    Proxy(String),
    Key(String),
    Off,
}

/// Adres posrednika bez koncowego "/". HTTP tylko dla tego komputera i sieci domowej.
pub fn proxy_url(raw: &str) -> Option<String> {
    let url = reqwest::Url::parse(raw.trim()).ok()?;
    let host = url.host_str()?;
    let local = host == "localhost"
        || host.parse::<std::net::Ipv4Addr>().is_ok_and(|ip| ip.is_private() || ip.is_loopback());
    let scheme_ok = url.scheme() == "https" || url.scheme() == "http" && local;
    if !scheme_ok || !url.username().is_empty() || url.password().is_some() || url.query().is_some() || url.fragment().is_some() {
        return None;
    }
    Some(url.as_str().trim_end_matches('/').to_string())
}

fn pick_route(own_proxy: &str, own_key: &str, built_in_proxy: &str) -> CfRoute {
    if let Some(url) = proxy_url(own_proxy) {
        CfRoute::Proxy(url)
    } else if !own_key.trim().is_empty() {
        CfRoute::Key(own_key.trim().to_string())
    } else {
        proxy_url(built_in_proxy).map_or(CfRoute::Off, CfRoute::Proxy)
    }
}

/// Kolejnosc: serwer z ustawien, wlasny klucz, serwer wbudowany przy kompilacji (ZORZA_CURSEFORGE_PROXY).
pub fn cf_route() -> CfRoute {
    if cfg!(test) {
        return pick_route(&std::env::var("ZORZA_TEST_PROXY").unwrap_or_default(), "", ""); // testy nie czytaja ustawien gracza
    }
    let cfg = profiles::load_config();
    pick_route(
        cfg["curseforge_proxy"].as_str().unwrap_or_default(),
        cfg["curseforge_api_key"].as_str().unwrap_or_default(),
        option_env!("ZORZA_CURSEFORGE_PROXY").unwrap_or_default(),
    )
}

fn mr_loaders(loader: &str) -> Vec<&'static str> {
    match loader {
        "fabric" => vec!["fabric"],
        "quilt" => vec!["quilt", "fabric"], // Quilt uruchamia tez mody Fabric
        "forge" => vec!["forge"],
        "neoforge" => vec!["neoforge"],
        _ => vec![],
    }
}

fn cf_loader(loader: &str) -> Option<u32> {
    match loader {
        "fabric" | "quilt" => Some(4),
        "forge" => Some(1),
        "neoforge" => Some(6),
        _ => None,
    }
}

pub fn loader_label(loader: &str) -> &'static str {
    match loader {
        "fabric" => "Fabric",
        "quilt" => "Quilt",
        "forge" => "Forge",
        "neoforge" => "NeoForge",
        _ => "Vanilla",
    }
}

fn enc(s: &str) -> String {
    s.chars()
        .map(|c| if c.is_ascii_alphanumeric() || "-._~".contains(c) { c.to_string() } else {
            let mut buf = [0u8; 4];
            c.encode_utf8(&mut buf).bytes().map(|b| format!("%{b:02X}")).collect()
        })
        .collect()
}

fn query(params: &[(&str, String)]) -> String {
    params.iter().map(|(k, v)| format!("{k}={}", enc(v))).collect::<Vec<_>>().join("&")
}

fn s(v: &Value) -> String {
    match v {
        Value::String(x) => x.clone(),
        Value::Number(n) => n.to_string(),
        _ => String::new(),
    }
}

pub(crate) fn arr(v: &Value) -> Vec<Value> {
    v.as_array().cloned().unwrap_or_default()
}

pub(crate) async fn cf_send(client: &reqwest::Client, path: &str, body: Option<Value>) -> Result<Value, String> {
    let route = cf_route();
    let base = match &route {
        CfRoute::Proxy(url) => format!("{url}/v1"),
        CfRoute::Key(_) => CURSEFORGE.to_string(),
        CfRoute::Off => return Err(tr!("CurseForge is not set up. Enter the CurseForge server address or your own API key in Settings, or use Modrinth.", "CurseForge nie jest skonfigurowany. Wpisz w Ustawieniach adres serwera CurseForge albo własny klucz API, albo użyj Modrinth.")),
    };
    let url = format!("{base}{path}");
    let mut req = match body {
        Some(b) => client.post(url).json(&b),
        None => client.get(url),
    };
    if let CfRoute::Key(key) = &route {
        req = req.header("x-api-key", key);
    }
    let proxied = matches!(route, CfRoute::Proxy(_));
    let resp = req.header("Accept", "application/json").send().await.map_err(|e| {
        if proxied {
            tr!("The CurseForge server is not responding. Modrinth still works.", "Serwer CurseForge nie odpowiada. Modrinth działa normalnie.")
        } else {
            e.to_string()
        }
    })?;
    match resp.status().as_u16() {
        429 => Err(tr!("Too many CurseForge requests. Try again in a minute.", "Za dużo zapytań do CurseForge. Spróbuj ponownie za minutę.")),
        401 | 403 | 500..=599 if proxied => Err(tr!("The CurseForge server is temporarily unavailable. Modrinth still works.", "Serwer CurseForge jest chwilowo niedostępny. Modrinth działa normalnie.")),
        401 | 403 => Err(tr!("CurseForge rejected the API key (check it in Settings)", "CurseForge odrzucił klucz API (sprawdź go w Ustawieniach)")),
        _ => resp.error_for_status().map_err(|e| e.to_string())?.json().await.map_err(|e| e.to_string()),
    }
}

pub(crate) async fn cf_get(client: &reqwest::Client, path: &str) -> Result<Value, String> {
    cf_send(client, path, None).await
}

pub(crate) async fn cf_post(client: &reqwest::Client, path: &str, body: Value) -> Result<Value, String> {
    cf_send(client, path, Some(body)).await
}

pub(crate) fn cf_sha1(f: &Value) -> Option<String> {
    arr(&f["hashes"]).iter().find(|h| h["algo"].as_u64() == Some(1)).map(|h| s(&h["value"]))
}

/// Nazwa pliku bez katalogow, z dozwolonym rozszerzeniem.
fn safe_file_name(name: &str, exts: &[&str]) -> Result<String, String> {
    let name = name.replace('\\', "/");
    let base = name.rsplit('/').next().unwrap_or_default().to_string();
    let lower = base.to_lowercase();
    if base.is_empty() || base.starts_with('.') || base.contains([':', '\0']) || !exts.iter().any(|e| lower.ends_with(e)) {
        return Err(tr!("Unexpected file name: {base}", "Nieoczekiwana nazwa pliku: {base}"));
    }
    Ok(base)
}

/// Sciezka z paczki, ktora nie moze wyjsc poza folder profilu.
pub fn safe_join(base: &Path, rel: &str) -> Result<PathBuf, String> {
    let rel = rel.replace('\\', "/");
    let bad = || tr!("Unsafe path in pack: {rel}", "Niebezpieczna ścieżka w paczce: {rel}");
    if rel.starts_with('/') || rel.len() > 1 && rel.as_bytes()[1] == b':' {
        return Err(bad());
    }
    let mut out = base.to_path_buf();
    let mut any = false;
    for part in rel.split('/') {
        if part.is_empty() || part == "." {
            continue;
        }
        // Windows obcina kropki i spacje z konca nazwy, wiec ".. " tez prowadzi wyzej
        if part.trim_end_matches(['.', ' ']).is_empty() || part.contains([':', '\0']) {
            return Err(bad());
        }
        match Path::new(part).components().next() {
            Some(Component::Normal(_)) => out.push(part),
            _ => return Err(bad()),
        }
        any = true;
    }
    if !any {
        return Err(bad());
    }
    Ok(out)
}

fn load_index(path: &Path) -> serde_json::Map<String, Value> {
    std::fs::read_to_string(path)
        .ok()
        .and_then(|t| serde_json::from_str::<Value>(&t).ok())
        .and_then(|v| v.as_object().cloned())
        .unwrap_or_default()
}

fn save_index(path: &Path, index: &serde_json::Map<String, Value>) -> Result<(), String> {
    if let Some(dir) = path.parent() {
        std::fs::create_dir_all(dir).map_err(|e| e.to_string())?;
    }
    std::fs::write(path, serde_json::to_string_pretty(index).unwrap_or_default()).map_err(|e| e.to_string())
}

pub fn mods_index(game_dir: &Path) -> PathBuf {
    game_dir.join("zorza_mods.json")
}
pub fn resourcepack_index(game_dir: &Path) -> PathBuf {
    game_dir.join("zorza_resourcepacks.json")
}
pub fn datapack_index(world: &Path) -> PathBuf {
    world.join("zorza_datapacks.json")
}

// ------------------------------------------------------------------ wyszukiwanie

fn modrinth_hit(h: &Value, kind: &str) -> Hit {
    let id = s(&h["project_id"]);
    let slug = h["slug"].as_str().map(str::to_string).unwrap_or_else(|| id.clone());
    let page = match kind {
        "modpack" => "modpack",
        "resourcepack" => "resourcepack",
        "datapack" => "datapack",
        _ => "mod",
    };
    Hit {
        title: h["title"].as_str().map(str::to_string).unwrap_or_else(|| id.clone()),
        description: s(&h["description"]),
        downloads: h["downloads"].as_u64().unwrap_or(0),
        author: s(&h["author"]),
        url: format!("https://modrinth.com/{page}/{slug}"),
        icon: s(&h["icon_url"]),
        version: String::new(),
        source: "modrinth".into(),
        id,
    }
}

fn curseforge_hit(m: &Value) -> Hit {
    Hit {
        source: "curseforge".into(),
        id: s(&m["id"]),
        title: s(&m["name"]),
        description: s(&m["summary"]),
        downloads: m["downloadCount"].as_f64().unwrap_or(0.0) as u64,
        author: s(&m["authors"][0]["name"]),
        url: s(&m["links"]["websiteUrl"]),
        icon: s(&m["logo"]["thumbnailUrl"]),
        version: String::new(),
    }
}

fn cf_class(kind: &str) -> u32 {
    match kind {
        "modpack" => 4471,
        "resourcepack" => 12,
        "datapack" => 6945,
        _ => 6,
    }
}

pub async fn search(
    kind: &str,
    source: &str,
    text: &str,
    game_version: &str,
    loader: &str,
    sort: &str,
    offset: usize,
) -> Result<Vec<Hit>, String> {
    let client = crate::net::client()?;
    let version = if kind == "modpack" { "" } else { game_version };
    if kind == "mod" && mr_loaders(loader).is_empty() {
        return Err(tr!("This profile has no mod loader. Choose Fabric, Quilt, Forge or NeoForge in the profile editor.", "Ten profil nie ma loadera modów. Wybierz Fabric, Quilt, Forge albo NeoForge w edycji profilu."));
    }
    if source == "modrinth" {
        let mut facets: Vec<Vec<String>> = match kind {
            "mod" => vec![
                vec!["project_type:mod".into()],
                mr_loaders(loader).iter().map(|l| format!("categories:{l}")).collect(),
            ],
            "modpack" => vec![vec!["project_type:modpack".into()]],
            "resourcepack" => vec![vec!["project_type:resourcepack".into()]],
            _ => vec![vec!["categories:datapack".into()]],
        };
        if !version.is_empty() {
            facets.push(vec![format!("versions:{version}")]);
        }
        let index = if !sort.is_empty() && !(text.is_empty() && sort == "relevance") {
            sort.to_string()
        } else if text.is_empty() {
            "downloads".into()
        } else {
            "relevance".into()
        };
        let mut params = vec![
            ("limit", "30".to_string()),
            ("offset", offset.to_string()),
            ("facets", serde_json::to_string(&facets).unwrap()),
            ("index", index),
        ];
        if !text.is_empty() {
            params.push(("query", text.to_string()));
        }
        let v = get_json(&client, &format!("{MODRINTH}/search?{}", query(&params))).await?;
        return Ok(arr(&v["hits"]).iter().map(|h| modrinth_hit(h, kind)).collect());
    }
    let mut params = vec![
        ("gameId", "432".to_string()),
        ("classId", cf_class(kind).to_string()),
        ("pageSize", "30".to_string()),
        ("index", offset.to_string()),
    ];
    if kind == "mod" {
        if let Some(l) = cf_loader(loader) {
            params.push(("modLoaderType", l.to_string()));
        }
    }
    if !version.is_empty() {
        params.push(("gameVersion", version.to_string()));
    }
    if text.is_empty() {
        params.push(("sortField", "2".into()));
        params.push(("sortOrder", "desc".into()));
    } else {
        params.push(("searchFilter", text.to_string()));
    }
    let v = cf_get(&client, &format!("/mods/search?{}", query(&params))).await?;
    Ok(arr(&v["data"]).iter().map(curseforge_hit).collect())
}

pub async fn details(hit: &Hit) -> Result<Details, String> {
    let client = crate::net::client()?;
    let https = |l: Vec<(String, String)>| -> Vec<(String, String)> {
        l.into_iter().filter(|(_, u)| u.starts_with("https://")).collect()
    };
    if hit.source == "modrinth" {
        let p = get_json(&client, &format!("{MODRINTH}/project/{}", enc(&hit.id))).await?;
        let skip = ["fabric", "quilt", "forge", "neoforge", "datapack", "minecraft"];
        return Ok(Details {
            description: p["body"].as_str().map(str::to_string).unwrap_or_else(|| s(&p["description"])),
            categories: arr(&p["categories"]).iter().map(s).filter(|c| !skip.contains(&c.as_str())).collect(),
            updated: s(&p["updated"]).chars().take(10).collect(),
            license: p["license"]["name"].as_str().filter(|x| !x.is_empty()).map(str::to_string).unwrap_or_else(|| s(&p["license"]["id"])),
            followers: p["followers"].as_u64(),
            links: https(vec![
                (tr!("Project page", "Strona projektu"), hit.url.clone()),
                (tr!("Source code", "Kod źródłowy"), s(&p["source_url"])),
                (tr!("Report a bug", "Zgłoś błąd"), s(&p["issues_url"])),
                ("Wiki".to_string(), s(&p["wiki_url"])),
                ("Discord".to_string(), s(&p["discord_url"])),
            ]),
        });
    }
    let id: u64 = hit.id.parse().map_err(|_| tr!("Invalid project ID", "Nieprawidłowe ID projektu"))?;
    let data = cf_get(&client, &format!("/mods/{id}")).await?["data"].clone();
    let description = match cf_get(&client, &format!("/mods/{id}/description")).await {
        Ok(v) => s(&v["data"]),
        Err(_) => s(&data["summary"]),
    };
    let links = &data["links"];
    let site = links["websiteUrl"].as_str().filter(|x| !x.is_empty()).map(str::to_string).unwrap_or_else(|| hit.url.clone());
    Ok(Details {
        description,
        categories: arr(&data["categories"]).iter().map(|c| s(&c["name"])).filter(|c| !c.is_empty()).collect(),
        updated: s(&data["dateModified"]).chars().take(10).collect(),
        license: String::new(),
        followers: None,
        links: https(vec![
            (tr!("Project page", "Strona projektu"), site),
            (tr!("Source code", "Kod źródłowy"), s(&links["sourceUrl"])),
            (tr!("Report a bug", "Zgłoś błąd"), s(&links["issuesUrl"])),
            ("Wiki".to_string(), s(&links["wikiUrl"])),
        ]),
    })
}

// ------------------------------------------------------------------ instalacja

async fn modrinth_pick(client: &reqwest::Client, id: &str, loaders: &[&str], game_version: &str) -> Result<Option<Value>, String> {
    let mut params = vec![("loaders", serde_json::to_string(loaders).unwrap())];
    if !game_version.is_empty() {
        params.push(("game_versions", serde_json::to_string(&[game_version]).unwrap()));
    }
    let v = get_json(client, &format!("{MODRINTH}/project/{}/version?{}", enc(id), query(&params))).await?;
    Ok(newest(arr(&v), |x| x["version_type"] == "release"))
}

/// Najnowsza stabilna wersja, a gdy takiej nie ma, najnowsza testowa. Lista jest od najnowszych.
fn newest(list: Vec<Value>, stable: impl Fn(&Value) -> bool) -> Option<Value> {
    list.iter().find(|v| stable(v)).or(list.first()).cloned()
}

async fn cf_pick(client: &reqwest::Client, id: &str, game_version: &str, loader: Option<u32>) -> Result<Option<Value>, String> {
    let id: u64 = id.parse().map_err(|_| tr!("Invalid project ID", "Nieprawidłowe ID projektu"))?;
    let mut params = vec![("pageSize", "50".to_string())];
    if !game_version.is_empty() {
        params.push(("gameVersion", game_version.to_string()));
    }
    if let Some(l) = loader {
        params.push(("modLoaderType", l.to_string()));
    }
    let mut files = arr(&cf_get(client, &format!("/mods/{id}/files?{}", query(&params))).await?["data"]);
    files.sort_by(|a, b| s(&b["fileDate"]).cmp(&s(&a["fileDate"])));
    Ok(newest(files, |f| f["releaseType"].as_u64() == Some(1)))
}

fn primary_file(version: &Value, title: &str) -> Result<Value, String> {
    let files = arr(&version["files"]);
    files
        .iter()
        .find(|f| f["primary"].as_bool() == Some(true))
        .or(files.first())
        .cloned()
        .ok_or_else(|| tr!("“{title}” has no file to download", "„{title}” nie ma pliku do pobrania"))
}

/// Jeden plik do zainstalowania.
#[derive(Clone, Debug)]
struct Planned {
    source: String,
    id: String,
    title: String,
    version: String,
    url: String,
    filename: String,
    sha1: Option<String>,
    size: Option<u64>,
    /// Wymagany przez inny mod, a nie wybrany przez gracza.
    dep: bool,
    /// Mod wymaga dokladnie tej wersji.
    pinned: bool,
}

#[derive(Serialize, Clone, Debug)]
pub struct Failed {
    pub title: String,
    pub error: String,
}

#[derive(Serialize, Default, Debug)]
pub struct Report {
    pub installed: Vec<String>,
    /// Doinstalowane, bo wymagaly ich wybrane mody.
    pub dependencies: Vec<String>,
    pub failed: Vec<Failed>,
    pub problems: Vec<Problem>,
    /// Wylaczone, bo nie maja wersji dla nowej gry.
    pub disabled: Vec<String>,
}

/// Gdzie leza pliki danego rodzaju i ich indeks.
pub struct Place {
    pub dir: PathBuf,
    pub index: PathBuf,
}

impl Place {
    pub fn new(kind: &str, game_dir: &Path, world: Option<&Path>) -> Result<Place, String> {
        Ok(match (kind, world) {
            ("mod", _) => Place { dir: game_dir.join("mods"), index: mods_index(game_dir) },
            ("resourcepack", _) => Place { dir: game_dir.join("resourcepacks"), index: resourcepack_index(game_dir) },
            ("datapack", Some(w)) => Place { dir: w.join("datapacks"), index: datapack_index(w) },
            _ => return Err(tr!("Unknown type", "Nieznany typ")),
        })
    }
}

fn from_modrinth(ver: &Value, id: &str, title: &str) -> Result<Planned, String> {
    let f = primary_file(ver, title)?;
    Ok(Planned {
        source: "modrinth".into(),
        id: id.into(),
        title: title.into(),
        version: s(&ver["version_number"]),
        url: s(&f["url"]),
        filename: s(&f["filename"]),
        sha1: f["hashes"]["sha1"].as_str().map(str::to_string),
        size: f["size"].as_u64(),
        dep: false,
        pinned: false,
    })
}

fn from_curseforge(f: &Value, id: &str, title: &str) -> Result<Planned, String> {
    let url = s(&f["downloadUrl"]);
    if url.is_empty() {
        return Err(tr!("The author of “{title}” does not allow downloads through third-party launchers. Download the file from the CurseForge page and put it in the folder yourself.", "Autor „{title}” nie pozwala pobierać przez zewnętrzne launchery. Pobierz plik ze strony CurseForge i wrzuć go do folderu samodzielnie."));
    }
    Ok(Planned {
        source: "curseforge".into(),
        id: id.into(),
        title: title.into(),
        version: s(&f["displayName"]),
        url,
        filename: s(&f["fileName"]),
        sha1: cf_sha1(f),
        size: f["fileLength"].as_u64(),
        dep: false,
        pinned: false,
    })
}

/// Loadery w zapytaniach Modrinth dla danego rodzaju.
fn kind_loaders(kind: &str, loader: &str) -> Vec<&'static str> {
    match kind {
        "mod" => mr_loaders(loader),
        "modpack" => vec!["fabric", "quilt", "forge", "neoforge"],
        "datapack" => vec!["datapack"],
        _ => vec!["minecraft"],
    }
}

/// Wersje projektu od najnowszej, dla wszystkich wersji gry, ale tylko dla loadera profilu.
pub async fn item_versions(hit: &Hit, kind: &str, game_version: &str, loader: &str) -> Result<Vec<ItemVersion>, String> {
    let client = crate::net::client()?;
    let day = |v: &Value| s(v).chars().take(10).collect::<String>();
    let mut out = Vec::new();
    if hit.source == "modrinth" {
        let loaders = serde_json::to_string(&kind_loaders(kind, loader)).unwrap();
        let v = get_json(&client, &format!("{MODRINTH}/project/{}/version?{}", enc(&hit.id), query(&[("loaders", loaders)]))).await?;
        for v in arr(&v) {
            let games: Vec<String> = arr(&v["game_versions"]).iter().map(s).collect();
            out.push(ItemVersion {
                id: s(&v["id"]),
                name: s(&v["version_number"]),
                kind: match v["version_type"].as_str() { Some("release") => "release", Some("alpha") => "alpha", _ => "beta" },
                date: day(&v["date_published"]),
                fits: games.iter().any(|g| g == game_version),
                games,
            });
        }
    } else {
        let id: u64 = hit.id.parse().map_err(|_| tr!("Invalid project ID", "Nieprawidłowe ID projektu"))?;
        // najpierw pasujace do profilu, potem najnowsze pozostale: CurseForge oddaje najwyzej 50 na raz
        let mut asks = vec![vec![("pageSize", "50".to_string())]; 2];
        asks[0].push(("gameVersion", game_version.to_string()));
        let mut seen = HashSet::new();
        for mut params in asks {
            if let Some(l) = cf_loader(loader).filter(|_| kind == "mod") {
                params.push(("modLoaderType", l.to_string()));
            }
            for f in arr(&cf_get(&client, &format!("/mods/{id}/files?{}", query(&params))).await?["data"]) {
                if !seen.insert(s(&f["id"])) {
                    continue;
                }
                let games: Vec<String> = arr(&f["gameVersions"]).iter().map(s).filter(|g| g.starts_with(|c: char| c.is_ascii_digit())).collect();
                out.push(ItemVersion {
                    id: s(&f["id"]),
                    name: s(&f["displayName"]),
                    kind: match f["releaseType"].as_u64() { Some(1) => "release", Some(3) => "alpha", _ => "beta" },
                    date: day(&f["fileDate"]),
                    fits: games.iter().any(|g| g == game_version),
                    games,
                });
            }
        }
        out.sort_by(|a, b| b.date.cmp(&a.date));
    }
    Ok(out)
}

/// Wersja wskazana przez gracza; musi nalezec do tego projektu.
async fn exact_version(client: &reqwest::Client, hit: &Hit) -> Result<Value, String> {
    let (v, owner) = if hit.source == "modrinth" {
        let v = get_json(client, &format!("{MODRINTH}/version/{}", enc(&hit.version))).await?;
        let owner = s(&v["project_id"]);
        (v, owner)
    } else {
        let v = cf_get(client, &format!("/mods/{}/files/{}", enc(&hit.id), enc(&hit.version))).await?["data"].clone();
        let owner = s(&v["modId"]);
        (v, owner)
    };
    if owner != hit.id {
        return Err(tr!("This version belongs to another project", "Ta wersja należy do innego projektu"));
    }
    Ok(v)
}

/// Co stanie sie z modami po zmianie wersji gry albo loadera.
#[derive(Serialize, Default, Debug)]
pub struct Match {
    /// Maja wersje dla nowej gry.
    pub ready: Vec<String>,
    /// Nie maja jej i zostana wylaczone.
    pub missing: Vec<String>,
    /// Dodane recznie i nierozpoznane, trzeba sprawdzic samemu.
    pub unknown: Vec<String>,
    #[serde(skip)]
    pub hits: Vec<Hit>,
    #[serde(skip)]
    pub off: Vec<String>,
}

/// Niczego nie zmienia. Mody spoza launchera (np. z modpackow) rozpoznaje po sumie kontrolnej na Modrinth.
pub async fn match_mods(game_dir: &Path, game_version: &str, loader: &str) -> Result<Match, String> {
    use futures::stream::{self, StreamExt};
    let client = crate::net::client()?;
    let index = load_index(&mods_index(game_dir));
    let mut out = Match::default();
    let mut known: Vec<(InstalledFile, Hit)> = Vec::new();
    let mut other: HashMap<String, InstalledFile> = HashMap::new();
    // wylaczone przez gracza zostawiamy w spokoju, wylaczone przez poprzednia zmiane wersji probujemy przywrocic
    // nasz wlasny mod obsluguje sync_ingame
    for m in list_mods(game_dir).into_iter().filter(|m| m.source != "zorza").filter(|m| m.enabled || index.get(&m.base).is_some_and(|i| i["auto_off"] == true)) {
        if m.source == "manual" {
            let data = std::fs::read(game_dir.join("mods").join(&m.file)).map_err(|e| e.to_string())?;
            other.insert(crate::net::sha1_hex(&data), m);
        } else {
            let hit = Hit { source: m.source.clone(), id: m.id.clone(), title: m.title.clone(), ..Default::default() };
            known.push((m, hit));
        }
    }
    if !other.is_empty() {
        let hashes: Vec<&String> = other.keys().collect();
        let found = post_json(&client, &format!("{MODRINTH}/version_files"), &json!({"hashes": hashes, "algorithm": "sha1"})).await?;
        let ids: Vec<String> = found.as_object().into_iter().flatten().map(|(_, v)| s(&v["project_id"])).collect();
        let mut titles = HashMap::new();
        for part in ids.chunks(100) {
            let list = get_json(&client, &format!("{MODRINTH}/projects?{}", query(&[("ids", serde_json::to_string(part).unwrap())]))).await?;
            titles.extend(arr(&list).iter().map(|p| (s(&p["id"]), s(&p["title"]))));
        }
        for (hash, m) in other {
            let id = s(&found[hash.as_str()]["project_id"]);
            match titles.get(&id) {
                Some(title) => {
                    let hit = Hit { source: "modrinth".into(), id, title: title.clone(), ..Default::default() };
                    known.push((m, hit));
                }
                None => out.unknown.push(m.title),
            }
        }
    }
    known.sort_by_key(|(_, h)| h.title.to_lowercase());
    let loaders = mr_loaders(loader);
    let checks: Vec<_> = known.iter().map(|(_, h)| {
        let (client, loaders) = (&client, &loaders);
        async move {
            if h.source == "modrinth" {
                return modrinth_pick(client, &h.id, loaders, game_version).await.map(|v| v.is_some());
            }
            let found = cf_pick(client, &h.id, game_version, cf_loader(loader)).await?.is_some();
            Ok(found || loader == "quilt" && cf_pick(client, &h.id, game_version, Some(5)).await?.is_some())
        }
    }).collect();
    let found: Vec<Result<bool, String>> = stream::iter(checks).buffered(6).collect().await;
    for ((m, hit), ok) in known.into_iter().zip(found) {
        if ok? {
            out.ready.push(hit.title.clone());
            out.hits.push(hit);
        } else {
            out.missing.push(hit.title);
            out.off.push(m.file);
        }
    }
    out.unknown.sort();
    Ok(out)
}

/// Podmienia mody na wersje dla podanej gry, a te bez takiej wersji wylacza (nie usuwa).
pub async fn update_mods(game_dir: &Path, game_version: &str, loader: &str, progress: impl Fn(usize, usize, &str)) -> Result<Report, String> {
    sync_ingame(game_dir, game_version, loader)?;
    let plan = match_mods(game_dir, game_version, loader).await?;
    let index_path = mods_index(game_dir);
    let mut index = load_index(&index_path);
    for file in plan.off.iter().filter(|f| f.ends_with(".jar")) {
        toggle_mod(game_dir, file)?;
        let entry = index.entry(file.clone()).or_insert_with(|| json!({}));
        entry["auto_off"] = json!(true);
    }
    save_index(&index_path, &index)?;
    let total = plan.hits.len();
    let place = Place::new("mod", game_dir, None)?;
    let mut report = install_many(&plan.hits, "mod", &place, game_version, loader, |i, t| progress(i, total, t)).await?;
    report.disabled = plan.missing;
    Ok(report)
}

/// Wlaczony plik danego projektu, wedlug indeksu i zawartosci folderu.
/// Wlasny mod z menu pod prawym Shiftem (kod w folderze mod, budowany przez mod/build.mjs).
const INGAME: &[u8] = include_bytes!("../assets/zorza-mod.jar");
const INGAME_FILE: &str = "zorza-mod.jar";
const INGAME_VERSION: &str = "0.1.0";

/// Zgodne z "minecraft": "~26.4.1" w mod/res/fabric.mod.json.
pub fn ingame_fits(game_version: &str, loader: &str) -> bool {
    loader == "fabric" && game_version.strip_prefix("26.4.").and_then(|n| n.parse::<u32>().ok()).is_some_and(|n| n >= 1)
}

/// Nasz mod z menu w grze, dodany przez launcher.
pub fn is_ingame(game_dir: &Path, file: &str) -> bool {
    file == INGAME_FILE && load_index(&mods_index(game_dir)).get(INGAME_FILE).is_some_and(|i| i["source"] == "zorza")
}

pub fn ingame_installed(game_dir: &Path) -> bool {
    mod_paths(game_dir, INGAME_FILE).is_ok_and(|(_, on, off)| on.exists() || off.exists())
}

fn write_ingame(game_dir: &Path) -> Result<(), String> {
    let (_, on, off) = mod_paths(game_dir, INGAME_FILE)?;
    std::fs::create_dir_all(game_dir.join("mods")).map_err(|e| e.to_string())?;
    if std::fs::read(&on).ok().as_deref() != Some(INGAME) {
        std::fs::write(&on, INGAME).map_err(|e| e.to_string())?;
    }
    if off.exists() {
        std::fs::remove_file(&off).map_err(|e| e.to_string())?;
    }
    let path = mods_index(game_dir);
    let mut index = load_index(&path);
    index.insert(INGAME_FILE.into(), json!({"source": "zorza", "id": "zorza", "title": "Zorza", "version": INGAME_VERSION}));
    save_index(&path, &index)
}

/// Dodaje menu Zorzy do profilu, razem z Fabric API, ktorego potrzebuje.
pub async fn install_ingame(game_dir: &Path, game_version: &str, loader: &str) -> Result<(), String> {
    if !ingame_fits(game_version, loader) {
        return Err(tr!("The in-game menu needs Minecraft 26.4.1 with Fabric.", "Menu w grze wymaga Minecrafta 26.4.1 z Fabric."));
    }
    let has_api = list_mods(game_dir).iter().any(|m| m.enabled && jar::info(&game_dir.join("mods").join(&m.file), loader).is_some_and(|i| i.ids.iter().any(|id| id == "fabric-api")));
    if !has_api {
        let api = Hit { source: "modrinth".into(), id: "P7dR8mSH".into(), title: "Fabric API".into(), ..Default::default() };
        let report = install_many(&[api], "mod", &Place::new("mod", game_dir, None)?, game_version, loader, |_, _| {}).await?;
        if let Some(f) = report.failed.first() {
            return Err(f.error.clone());
        }
    }
    write_ingame(game_dir)
}

pub fn remove_ingame(game_dir: &Path) -> Result<(), String> {
    remove_mod(game_dir, INGAME_FILE)
}

/// Przed startem gry: nowy launcher podmienia stary mod, a w niepasujacej wersji gry go wylacza, bo inaczej gra by nie ruszyla.
/// Wylaczonego przez gracza nie rusza.
pub fn sync_ingame(game_dir: &Path, game_version: &str, loader: &str) -> Result<(), String> {
    let (_, on, off) = mod_paths(game_dir, INGAME_FILE)?;
    let path = mods_index(game_dir);
    let mut index = load_index(&path);
    let ours = index.get(INGAME_FILE).is_some_and(|i| i["source"] == "zorza");
    let auto_off = index.get(INGAME_FILE).is_some_and(|i| i["auto_off"] == true);
    if !ours || !on.exists() && !(off.exists() && auto_off) {
        return Ok(());
    }
    if ingame_fits(game_version, loader) {
        return write_ingame(game_dir);
    }
    if on.exists() {
        let _ = std::fs::remove_file(&off);
        std::fs::rename(&on, &off).map_err(|e| e.to_string())?;
        index[INGAME_FILE]["auto_off"] = json!(true);
        save_index(&path, &index)?;
    }
    Ok(())
}

/// Mody przyspieszajace gre: (projekt na Modrinth, nazwa, id modow, ktore robia to samo).
/// Kilka projektow w grupie to zamienniki; wygrywa pierwszy, ktory ma wersje dla profilu.
const SPEED: &[(&[(&str, &str)], &[&str])] = &[
    (&[("AANobbMI", "Sodium"), ("sk9rgfiA", "Embeddium")], &["sodium", "embeddium", "rubidium", "optifine", "optifabric"]),
    (&[("gvQqBUqZ", "Lithium")], &["lithium", "radium", "canary"]),
    (&[("uXXizFIs", "FerriteCore")], &["ferritecore"]),
    (&[("5ZwdcRci", "ImmediatelyFast")], &["immediatelyfast"]),
    (&[("NNAgCjsB", "Entity Culling")], &["entityculling"]),
    (&[(MOD_MENU, "Mod Menu")], &["modmenu"]),
];
/// Nie przyspiesza, ale pokazuje w grze liste modow. Forge i NeoForge maja taka liste same z siebie.
const MOD_MENU: &str = "mOgUt4GM";

#[derive(Serialize, Default, Debug)]
pub struct SpeedPlan {
    pub add: Vec<Hit>,
    /// Juz sa w profilu (takze wylaczone przez gracza) albo jest mod, ktory je zastepuje.
    pub have: Vec<String>,
    /// Bez wersji dla tej gry i loadera.
    pub none: Vec<String>,
}

pub async fn speed_plan(game_dir: &Path, game_version: &str, loader: &str) -> Result<SpeedPlan, String> {
    let client = crate::net::client()?;
    let loaders = mr_loaders(loader);
    let mut present: HashMap<String, String> = HashMap::new(); // id moda albo projektu -> nazwa w profilu
    for m in list_mods(game_dir) {
        let path = game_dir.join("mods").join(&m.file);
        for id in jar::info(&path, loader).map(|i| i.ids).unwrap_or_default() {
            present.insert(id, m.title.clone());
        }
        let name = m.file.to_lowercase();
        for special in ["optifine", "optifabric"].iter().filter(|x| name.contains(**x)) {
            present.insert(special.to_string(), m.title.clone()); // OptiFine nie opisuje sie jak zwykly mod
        }
        present.insert(m.id, m.title);
    }
    let set: Vec<_> = SPEED.iter().filter(|(p, _)| p[0].0 != MOD_MENU || matches!(loader, "fabric" | "quilt")).collect();
    let checks = set.iter().map(|(projects, same)| {
        let (client, loaders, present) = (&client, &loaders, &present);
        async move {
            let have = same.iter().copied().chain(projects.iter().map(|p| p.0)).find_map(|id| present.get(id));
            if let Some(title) = have {
                return Ok((None, Some(title.clone())));
            }
            for (id, title) in projects.iter() {
                if modrinth_pick(client, id, loaders, game_version).await?.is_some() {
                    return Ok((Some(Hit { source: "modrinth".into(), id: id.to_string(), title: title.to_string(), ..Default::default() }), None));
                }
            }
            Ok::<_, String>((None, None))
        }
    });
    let mut plan = SpeedPlan::default();
    for (found, (projects, _)) in futures::future::join_all(checks).await.into_iter().zip(&set) {
        match found? {
            (Some(hit), _) => plan.add.push(hit),
            (_, Some(title)) => plan.have.push(title),
            _ => plan.none.push(projects[0].1.to_string()),
        }
    }
    Ok(plan)
}

fn installed_file(place: &Place, source: &str, id: &str) -> Option<(String, Value)> {
    load_index(&place.index)
        .into_iter()
        .find(|(f, i)| s(&i["source"]) == source && s(&i["id"]) == id && place.dir.join(f).exists())
}

/// Instalacja wybranych rzeczy po kolei. Blad jednej nie przerywa reszty.
pub async fn install_many(
    hits: &[Hit],
    kind: &str,
    place: &Place,
    game_version: &str,
    loader: &str,
    progress: impl Fn(usize, &str),
) -> Result<Report, String> {
    static LOCK: futures::lock::Mutex<()> = futures::lock::Mutex::new(());
    let _one_at_a_time = LOCK.lock().await;
    if kind == "mod" && mr_loaders(loader).is_empty() {
        return Err(tr!("This profile has no mod loader. Choose Fabric, Quilt, Forge or NeoForge.", "Ten profil nie ma loadera modów. Wybierz Fabric, Quilt, Forge albo NeoForge."));
    }
    let client = crate::net::client()?;
    let mut report = Report::default();
    let mut done: HashSet<String> = HashSet::new(); // "zrodlo:id" zainstalowane w tej turze
    for (i, hit) in hits.iter().enumerate() {
        progress(i, &hit.title);
        if hit.version.is_empty() && done.contains(&format!("{}:{}", hit.source, hit.id)) {
            // juz doinstalowany jako wymagany przez poprzedni, moze w scisle okreslonej wersji
            report.dependencies.retain(|t| *t != hit.title);
            report.installed.push(hit.title.clone());
            continue;
        }
        let result = async {
            let plan = if kind == "mod" {
                plan_mod(&client, hit, place, game_version, loader, &done).await?
            } else {
                vec![plan_pack(&client, hit, kind, game_version).await?]
            };
            apply(&client, place, plan, if kind == "mod" { &[".jar"] } else { &[".zip"] }, loader, None).await
        }
        .await;
        match result {
            Ok(items) => {
                for p in items {
                    done.insert(format!("{}:{}", p.source, p.id));
                    let list = if p.dep { &mut report.dependencies } else { &mut report.installed };
                    if !list.contains(&p.title) {
                        list.push(p.title);
                    }
                }
            }
            Err(error) => report.failed.push(Failed { title: hit.title.clone(), error }),
        }
    }
    Ok(report)
}

/// Mod i wszystko, czego wymaga, a czego jeszcze nie ma w profilu. Niczego nie pobiera.
async fn plan_mod(client: &reqwest::Client, hit: &Hit, place: &Place, game_version: &str, loader: &str, done: &HashSet<String>) -> Result<Vec<Planned>, String> {
    let label = loader_label(loader);
    let loaders = mr_loaders(loader);
    let modrinth = hit.source == "modrinth";
    let mut out: Vec<Planned> = Vec::new();
    let mut seen = HashSet::new();
    // (projekt, wymagana wersja, tytul wymagajacego moda)
    let mut queue = VecDeque::from([(hit.id.clone(), None::<String>, None::<String>)]);
    while let Some((id, want, parent)) = queue.pop_front() {
        if !seen.insert(id.clone()) || parent.is_some() && done.contains(&format!("{}:{id}", hit.source)) {
            continue;
        }
        let have = installed_file(place, &hit.source, &id);
        if parent.is_some() && want.is_none() && have.is_some() {
            continue;
        }
        let no_version = |title: &str| {
            let base = tr!("“{title}” has no version for Minecraft {game_version} with {label}", "„{title}” nie ma wersji dla Minecraft {game_version} z {label}");
            match &parent {
                Some(p) => tr!("“{p}” needs another mod: {base}", "„{p}” wymaga innego moda: {base}"),
                None => base,
            }
        };
        let (mut item, deps) = if modrinth {
            let (title, library) = if parent.is_none() {
                (hit.title.clone(), false)
            } else {
                let p = get_json(client, &format!("{MODRINTH}/project/{}", enc(&id))).await?;
                (s(&p["title"]), arr(&p["categories"]).iter().any(|c| c == "library"))
            };
            // biblioteki sa zgodne wstecz, wiec bierzemy najnowsze; inne mody (np. Sodium dla Iris) dokladnie w podanej wersji
            if library && have.is_some() {
                continue;
            }
            let mut exact = None;
            if let Some(v) = want.filter(|_| !library) {
                let v = get_json(client, &format!("{MODRINTH}/version/{}", enc(&v))).await?;
                let fits = arr(&v["game_versions"]).iter().any(|g| g == game_version) && arr(&v["loaders"]).iter().any(|l| loaders.iter().any(|x| l == x));
                exact = Some(v).filter(|_| fits);
            }
            let pinned = exact.is_some();
            if !pinned && parent.is_some() && have.is_some() {
                continue;
            }
            if parent.is_none() && !hit.version.is_empty() {
                exact = Some(exact_version(client, hit).await?);
            }
            let ver = match exact {
                Some(v) => v,
                None => modrinth_pick(client, &id, &loaders, game_version).await?.ok_or_else(|| no_version(&title))?,
            };
            if pinned && have.as_ref().is_some_and(|(_, i)| s(&i["version"]) == s(&ver["version_number"])) {
                continue;
            }
            let mut deps = Vec::new();
            for dep in arr(&ver["dependencies"]).iter().filter(|d| d["dependency_type"] == "required") {
                let version = dep["version_id"].as_str().map(str::to_string);
                let mut project = s(&dep["project_id"]);
                if let (true, Some(v)) = (project.is_empty(), &version) {
                    project = s(&get_json(client, &format!("{MODRINTH}/version/{}", enc(v))).await?["project_id"]);
                }
                deps.push((project, version));
            }
            let mut item = from_modrinth(&ver, &id, &title)?;
            item.pinned = pinned;
            (item, deps)
        } else {
            let title = match &parent {
                None => hit.title.clone(),
                Some(_) => s(&cf_get(client, &format!("/mods/{id}")).await?["data"]["name"]),
            };
            let picked = if parent.is_none() && !hit.version.is_empty() {
                Some(exact_version(client, hit).await?)
            } else {
                cf_pick(client, &id, game_version, cf_loader(loader)).await?
            };
            let f = match picked {
                Some(f) => f,
                None if loader == "quilt" => cf_pick(client, &id, game_version, Some(5)).await?.ok_or_else(|| no_version(&title))?,
                None => return Err(no_version(&title)),
            };
            let deps = arr(&f["dependencies"]).iter().filter(|d| d["relationType"].as_u64() == Some(3)).map(|d| (s(&d["modId"]), None)).collect();
            (from_curseforge(&f, &id, &title)?, deps)
        };
        item.dep = parent.is_some();
        for (project, version) in deps {
            if !project.is_empty() {
                queue.push_back((project, version, Some(item.title.clone())));
            }
        }
        out.push(item);
    }
    Ok(out)
}

async fn plan_pack(client: &reqwest::Client, hit: &Hit, kind: &str, game_version: &str) -> Result<Planned, String> {
    let title = &hit.title;
    let none = || tr!("“{title}” has no version for Minecraft {game_version}", "„{title}” nie ma wersji dla Minecraft {game_version}");
    if hit.source == "modrinth" {
        let ver = if hit.version.is_empty() {
            modrinth_pick(client, &hit.id, &kind_loaders(kind, ""), game_version).await?.ok_or_else(none)?
        } else {
            exact_version(client, hit).await?
        };
        from_modrinth(&ver, &hit.id, title)
    } else {
        let f = if hit.version.is_empty() {
            cf_pick(client, &hit.id, game_version, None).await?.ok_or_else(none)?
        } else {
            exact_version(client, hit).await?
        };
        from_curseforge(&f, &hit.id, title)
    }
}

/// Pobiera wszystko do folderu tymczasowego, sprawdza i dopiero wtedy podmienia pliki.
/// Gdy cokolwiek sie nie uda, profil zostaje taki, jaki byl. `must_have`: mod o tym id musi byc w pobranych.
async fn apply(client: &reqwest::Client, place: &Place, plan: Vec<Planned>, exts: &[&str], loader: &str, must_have: Option<&str>) -> Result<Vec<Planned>, String> {
    let staging = place.index.with_extension("tmp");
    let _ = std::fs::remove_dir_all(&staging);
    let result = apply_in(client, place, plan, exts, loader, must_have, &staging).await;
    let _ = std::fs::remove_dir_all(&staging);
    result
}

async fn apply_in(
    client: &reqwest::Client,
    place: &Place,
    plan: Vec<Planned>,
    exts: &[&str],
    loader: &str,
    must_have: Option<&str>,
    staging: &Path,
) -> Result<Vec<Planned>, String> {
    let mods = exts.contains(&".jar");
    let mut files = Vec::new();
    let mut tasks = Vec::new();
    for p in &plan {
        if !p.url.starts_with("https://") {
            return Err(tr!("Rejected a download address that does not use HTTPS", "Odrzucono adres pobierania, który nie używa HTTPS"));
        }
        let name = safe_file_name(&p.filename, exts)?;
        tasks.push(Task { url: p.url.clone(), dest: staging.join(&name), sha1: p.sha1.clone(), size: p.size });
        files.push(name);
    }
    download_all(client, tasks, 6, |_, _| {}).await?;
    crate::guard::remember(plan.iter().filter_map(|p| p.sha1.clone()));
    let mut infos = Vec::new();
    for (p, name) in plan.iter().zip(&files) {
        let file = std::fs::File::open(staging.join(name)).map_err(|e| e.to_string())?;
        zip::ZipArchive::new(file).map_err(|_| tr!("The downloaded file of “{}” is damaged", "Pobrany plik „{}” jest uszkodzony", p.title))?;
        infos.push(if mods { jar::info(&staging.join(name), loader).unwrap_or_default() } else { Default::default() });
    }
    if let Some(id) = must_have {
        if !infos.iter().any(|j| j.provides.contains(id)) {
            return Err(tr!("Could not find the mod “{id}”", "Nie znaleziono moda „{id}”"));
        }
    }
    // te same mody pod inna nazwa pliku, np. pobrane z drugiego serwisu albo wrzucone recznie
    let mut present: Vec<(String, Vec<String>)> = Vec::new();
    if mods {
        for e in std::fs::read_dir(&place.dir).into_iter().flatten().flatten() {
            let file = e.file_name().to_string_lossy().to_string();
            if mod_base(&file).ends_with(".jar") {
                present.push((file, jar::info(&e.path(), loader).unwrap_or_default().ids));
            }
        }
    }
    std::fs::create_dir_all(&place.dir).map_err(|e| e.to_string())?;
    let mut index = load_index(&place.index);
    let mut done = Vec::new();
    for ((p, name), info) in plan.into_iter().zip(files).zip(infos) {
        let same_mod: Vec<&String> = present.iter().filter(|(_, ids)| ids.iter().any(|i| info.ids.contains(i))).map(|(f, _)| f).collect();
        if p.dep && !p.pinned && same_mod.iter().any(|f| f.ends_with(".jar")) {
            continue; // ten mod juz jest i dziala
        }
        let target = place.dir.join(&name);
        // najpierw nowy plik na miejsce, dopiero potem usuwanie starych
        std::fs::rename(staging.join(&name), &target)
            .map_err(|e| tr!("Cannot save {}: {e}. Is the game running?", "Nie można zapisać {}: {e}. Czy gra jest włączona?", target.display()))?;
        let mut old: Vec<String> = index.iter().filter(|(_, i)| s(&i["source"]) == p.source && s(&i["id"]) == p.id).map(|(f, _)| f.clone()).collect();
        old.extend(same_mod.into_iter().map(|f| mod_base(f).to_string()));
        old.push(name.clone());
        for f in old {
            let _ = std::fs::remove_file(place.dir.join(format!("{f}.disabled")));
            if f != name {
                let _ = std::fs::remove_file(place.dir.join(&f));
            }
            index.remove(&f);
        }
        index.insert(name, json!({"source": p.source, "id": p.id, "title": p.title, "version": p.version}));
        save_index(&place.index, &index)?;
        done.push(p);
    }
    Ok(done)
}

/// Czego brakuje i ktoremu plikowi.
#[derive(Deserialize)]
pub struct Want {
    pub file: String,
    pub what: String,
}

/// Doinstalowuje brakujace mody po ich wewnetrznym id. Pobrany mod jest przyjmowany tylko wtedy, gdy naprawde ma to id.
pub async fn install_missing(wants: &[Want], place: &Place, game_version: &str, loader: &str) -> Result<Report, String> {
    let client = crate::net::client()?;
    let mut report = Report::default();
    for Want { file, what: id } in wants {
        let provided = |on: bool| {
            std::fs::read_dir(&place.dir).into_iter().flatten().flatten().find(|e| {
                let name = e.file_name().to_string_lossy().to_string();
                name.ends_with(if on { ".jar" } else { ".jar.disabled" }) && jar::info(&e.path(), loader).is_some_and(|j| j.provides.contains(id))
            })
        };
        if provided(true).is_some() {
            continue; // przyszedl razem z poprzednim
        }
        // wylaczony mod wystarczy wlaczyc
        let disabled = provided(false);
        if let Some(e) = disabled {
            let off = e.path();
            std::fs::rename(&off, off.with_extension("")).map_err(|e| e.to_string())?;
            report.installed.push(mod_base(&e.file_name().to_string_lossy()).to_string());
            continue;
        }
        let dashed = id.replace('_', "-");
        let known = match id.as_str() {
            "fabric" => "fabric-api",
            "cloth-config2" | "cloth_config" => "cloth-config",
            "yet_another_config_lib_v3" => "yacl",
            "kotlinforforge" => "kotlin-for-forge",
            "architectury" => "architectury-api",
            _ if id.starts_with("fabric-") && id.contains("-v") => "fabric-api",
            _ => "",
        };
        let mut result = Err(tr!("Could not find the mod “{id}”", "Nie znaleziono moda „{id}”"));
        // najpewniej: jeszcze raz mod, ktory tego wymaga, razem z tym, co podaje jego autor
        let owner = load_index(&place.index).get(file).cloned().unwrap_or(Value::Null);
        if !s(&owner["source"]).is_empty() {
            let hit = Hit { source: s(&owner["source"]), id: s(&owner["id"]), title: s(&owner["title"]), description: String::new(), downloads: 0, author: String::new(), url: String::new(), icon: String::new(), version: String::new() };
            if let Ok(plan) = plan_mod(&client, &hit, place, game_version, loader, &HashSet::new()).await {
                if plan.len() > 1 {
                    result = apply(&client, place, plan, &[".jar"], loader, Some(id)).await;
                }
            }
        }
        let mut tried = HashSet::new();
        for slug in [known, id.as_str(), dashed.as_str()] {
            if result.is_ok() || slug.is_empty() || !tried.insert(slug) {
                continue;
            }
            let Ok(p) = get_json(&client, &format!("{MODRINTH}/project/{}", enc(slug))).await else { continue };
            let hit = modrinth_hit(&json!({"project_id": p["id"], "slug": p["slug"], "title": p["title"]}), "mod");
            result = match plan_mod(&client, &hit, place, game_version, loader, &HashSet::new()).await {
                Ok(plan) => apply(&client, place, plan, &[".jar"], loader, Some(id.as_str()).filter(|i| *i != "fabric")).await,
                Err(e) => Err(e),
            };
        }
        match result {
            Ok(items) => report.installed.extend(items.into_iter().map(|p| p.title)),
            Err(error) => report.failed.push(Failed { title: id.clone(), error }),
        }
    }
    Ok(report)
}

/// Sprawdza wlaczone mody w profilu: braki, powtorki, uszkodzone pliki i zly loader.
pub fn check_mods(game_dir: &Path, loader: &str, game_version: &str) -> Vec<Problem> {
    let mods: Vec<_> = list_mods(game_dir).into_iter().map(|m| (m.file, m.title, m.enabled)).collect();
    if mr_loaders(loader).is_empty() { vec![] } else { jar::check(&game_dir.join("mods"), &mods, loader, game_version) }
}

// ------------------------------------------------------------------ modpacki

fn read_zip_entry(zip: &mut zip::ZipArchive<std::fs::File>, name: &str) -> Option<String> {
    let mut text = String::new();
    zip.by_name(name).ok()?.take(64 << 20).read_to_string(&mut text).ok()?;
    Some(text)
}

/// Najwiecej, ile moga zajac wypakowane pliki modpacka (spreparowany zip potrafi rozwinac sie w terabajty).
const MAX_UNPACKED: u64 = 8 << 30;

/// Programy i skroty Windows nie sa czescia modpacka, a ktos moglby je z ciekawosci uruchomic.
fn is_program(name: &str) -> bool {
    let name = name.trim_end_matches(['.', ' ']).to_lowercase();
    ["exe", "com", "scr", "pif", "msi", "bat", "cmd", "ps1", "vbs", "vbe", "wsf", "hta", "lnk", "url", "reg"].iter().any(|e| name.rsplit_once('.').is_some_and(|(_, x)| x == *e))
}

/// Strony, z ktorych wolno pobierac pliki modpacka Modrinth (lista z opisu formatu .mrpack).
fn pack_host(url: &str) -> bool {
    reqwest::Url::parse(url).is_ok_and(|u| {
        u.scheme() == "https" && u.port().is_none() && matches!(u.host_str(), Some("cdn.modrinth.com" | "github.com" | "raw.githubusercontent.com" | "gitlab.com"))
    })
}

fn extract_overrides(zip: &mut zip::ZipArchive<std::fs::File>, prefix: &str, game_dir: &Path) -> Result<usize, String> {
    let prefix = format!("{}/", prefix.trim_matches('/'));
    let mut count = 0;
    let mut left = MAX_UNPACKED;
    for i in 0..zip.len() {
        let mut entry = zip.by_index(i).map_err(|e| e.to_string())?;
        let name = entry.name().replace('\\', "/");
        if entry.is_dir() || !name.starts_with(&prefix) || name == prefix || is_program(&name) {
            continue;
        }
        let target = safe_join(game_dir, &name[prefix.len()..])?;
        if let Some(dir) = target.parent() {
            std::fs::create_dir_all(dir).map_err(|e| e.to_string())?;
        }
        let mut out = std::fs::File::create(&target).map_err(|e| e.to_string())?;
        let size = std::io::copy(&mut (&mut entry).take(left + 1), &mut out).map_err(|e| e.to_string())?;
        left = left.checked_sub(size).ok_or_else(|| tr!("The modpack is too large after unpacking", "Modpack po rozpakowaniu jest za duży"))?;
        count += 1;
    }
    Ok(count)
}

pub async fn install_modpack_file(path: &Path, game_dir: &Path, rep: &dyn Reporter) -> Result<ModpackInfo, String> {
    let file = std::fs::File::open(path).map_err(|e| e.to_string())?;
    let mut zip = zip::ZipArchive::new(file).map_err(|_| tr!("This is not a valid modpack file", "To nie jest prawidłowy plik modpacka"))?;
    std::fs::create_dir_all(game_dir).map_err(|e| e.to_string())?;
    let client = crate::net::client()?;
    if let Some(text) = read_zip_entry(&mut zip, "modrinth.index.json") {
        let index: Value = serde_json::from_str(&text).map_err(|e| tr!("Damaged modrinth.index.json: {e}", "Uszkodzony modrinth.index.json: {e}"))?;
        let deps = &index["dependencies"];
        let mc = s(&deps["minecraft"]);
        if mc.is_empty() {
            return Err(tr!("The modpack does not specify a Minecraft version", "Modpack nie podaje wersji Minecrafta"));
        }
        let (mut loader, mut loader_version) = ("vanilla".to_string(), String::new());
        for (key, name) in [("fabric-loader", "fabric"), ("quilt-loader", "quilt"), ("forge", "forge"), ("neoforge", "neoforge")] {
            if !s(&deps[key]).is_empty() {
                loader = name.into();
                loader_version = s(&deps[key]);
                break;
            }
        }
        let mut tasks = Vec::new();
        for f in arr(&index["files"]) {
            if f["env"]["client"] == "unsupported" {
                continue;
            }
            let url = arr(&f["downloads"]).iter().map(s).find(|u| pack_host(u))
                .ok_or_else(|| tr!("No safe download address for {}", "Brak bezpiecznego adresu pobierania dla {}", s(&f["path"])))?;
            let path = s(&f["path"]);
            let sha1 = s(&f["hashes"]["sha1"]);
            if sha1.len() != 40 || is_program(&path) {
                return Err(tr!("Unsafe file in the modpack: {path}", "Niebezpieczny plik w modpacku: {path}"));
            }
            tasks.push(Task {
                url,
                dest: safe_join(game_dir, &path)?,
                sha1: Some(sha1),
                size: f["fileSize"].as_u64(),
            });
        }
        let files = tasks.len();
        rep.status(&tr!("Downloading {files} modpack files…", "Pobieram {files} plików modpacka…"));
        download_all(&client, tasks, 12, |d, t| rep.progress(d, t)).await?;
        extract_overrides(&mut zip, "overrides", game_dir)?;
        extract_overrides(&mut zip, "client-overrides", game_dir)?;
        return Ok(ModpackInfo {
            name: index["name"].as_str().filter(|x| !x.is_empty()).unwrap_or("Modpack").to_string(),
            game_version: mc,
            loader,
            loader_version,
            version: s(&index["versionId"]),
            files,
            blocked: vec![],
            missing: 0,
        });
    }
    let Some(text) = read_zip_entry(&mut zip, "manifest.json") else {
        return Err(tr!("The file contains neither modrinth.index.json nor manifest.json", "Plik nie zawiera ani modrinth.index.json, ani manifest.json"));
    };
    let m: Value = serde_json::from_str(&text).map_err(|e| tr!("Damaged manifest.json: {e}", "Uszkodzony manifest.json: {e}"))?;
    let mc = s(&m["minecraft"]["version"]);
    if mc.is_empty() {
        return Err(tr!("The modpack does not specify a Minecraft version", "Modpack nie podaje wersji Minecrafta"));
    }
    let entries = arr(&m["minecraft"]["modLoaders"]);
    let primary = entries.iter().find(|x| x["primary"].as_bool() == Some(true)).or(entries.first()).cloned().unwrap_or(Value::Null);
    let loader_id = s(&primary["id"]);
    let (mut loader, mut loader_version) = ("vanilla".to_string(), String::new());
    if !loader_id.is_empty() {
        let (name, ver) = loader_id.split_once('-').unwrap_or((loader_id.as_str(), ""));
        if mr_loaders(name).is_empty() {
            return Err(tr!("This modpack needs the {loader_id} loader, which Zorza does not support", "Ten modpack wymaga loadera {loader_id}, którego Zorza nie obsługuje"));
        }
        loader = name.to_string();
        loader_version = ver.to_string();
    }
    let file_ids: Vec<u64> = arr(&m["files"])
        .iter()
        .filter(|f| f["required"].as_bool() != Some(false))
        .filter_map(|f| f["fileID"].as_u64())
        .collect();
    let files = if file_ids.is_empty() { vec![] } else { arr(&cf_post(&client, "/mods/files", json!({"fileIds": file_ids})).await?["data"]) };
    let mut mod_ids: Vec<u64> = files.iter().filter_map(|f| f["modId"].as_u64()).collect();
    mod_ids.sort_unstable();
    mod_ids.dedup();
    let mods = if mod_ids.is_empty() { vec![] } else { arr(&cf_post(&client, "/mods", json!({"modIds": mod_ids})).await?["data"]) };
    let mut tasks = Vec::new();
    let mut blocked = Vec::new();
    for f in &files {
        let project = mods.iter().find(|x| x["id"] == f["modId"]).cloned().unwrap_or(Value::Null);
        let name = safe_file_name(&s(&f["fileName"]), &[".jar", ".zip"])?;
        let folder = match project["classId"].as_u64() {
            Some(12) => "resourcepacks",
            Some(6552) => "shaderpacks",
            _ if name.to_lowercase().ends_with(".jar") => "mods",
            _ => "resourcepacks",
        };
        let url = s(&f["downloadUrl"]);
        if !url.starts_with("https://") {
            blocked.push(Blocked {
                name: project["name"].as_str().map(str::to_string).unwrap_or_else(|| name.clone()),
                file: name,
                folder: folder.into(),
                url: s(&project["links"]["websiteUrl"]),
            });
            continue;
        }
        tasks.push(Task { url, dest: game_dir.join(folder).join(&name), sha1: cf_sha1(f), size: f["fileLength"].as_u64() });
    }
    let count = tasks.len();
    let sums: Vec<String> = tasks.iter().filter_map(|t| t.sha1.clone()).collect();
    rep.status(&tr!("Downloading {count} modpack files…", "Pobieram {count} plików modpacka…"));
    download_all(&client, tasks, 12, |d, t| rep.progress(d, t)).await?;
    crate::guard::remember(sums);
    let overrides = m["overrides"].as_str().filter(|x| !x.is_empty()).unwrap_or("overrides").to_string();
    extract_overrides(&mut zip, &overrides, game_dir)?;
    Ok(ModpackInfo {
        name: m["name"].as_str().filter(|x| !x.is_empty()).unwrap_or("Modpack").to_string(),
        game_version: mc,
        loader,
        loader_version,
        version: s(&m["version"]),
        files: count,
        blocked,
        missing: file_ids.len().saturating_sub(files.len()),
    })
}

pub async fn install_modpack(hit: &Hit, game_dir: &Path, rep: &dyn Reporter) -> Result<ModpackInfo, String> {
    let client = crate::net::client()?;
    let cache = root_dir().join("cache");
    let title = &hit.title;
    let (url, name, sha1, size) = if hit.source == "modrinth" {
        let ver = if hit.version.is_empty() {
            modrinth_pick(&client, &hit.id, &kind_loaders("modpack", ""), "").await?.ok_or_else(|| tr!("“{title}” has no version to download", "„{title}” nie ma wersji do pobrania"))?
        } else {
            exact_version(&client, hit).await?
        };
        let f = primary_file(&ver, title)?;
        (s(&f["url"]), safe_file_name(&s(&f["filename"]), &[".mrpack"])?, f["hashes"]["sha1"].as_str().map(str::to_string), f["size"].as_u64())
    } else {
        let f = if hit.version.is_empty() {
            cf_pick(&client, &hit.id, "", None).await?.ok_or_else(|| tr!("“{title}” has no version to download", "„{title}” nie ma wersji do pobrania"))?
        } else {
            exact_version(&client, hit).await?
        };
        if s(&f["downloadUrl"]).is_empty() {
            return Err(tr!("The author of “{title}” does not allow modpack downloads through third-party launchers.", "Autor „{title}” nie pozwala pobierać modpacka przez zewnętrzne launchery."));
        }
        (s(&f["downloadUrl"]), safe_file_name(&s(&f["fileName"]), &[".zip"])?, cf_sha1(&f), f["fileLength"].as_u64())
    };
    if !url.starts_with("https://") {
        return Err(tr!("Rejected a download address that does not use HTTPS", "Odrzucono adres pobierania, który nie używa HTTPS"));
    }
    rep.status(&tr!("Downloading modpack “{title}”…", "Pobieram modpack „{title}”…"));
    let path = cache.join(&name);
    download(&client, &Task { url, dest: path.clone(), sha1, size }).await?;
    install_modpack_file(&path, game_dir, rep).await
}

// ------------------------------------------------------------- zainstalowane pliki

pub fn mod_base(name: &str) -> &str {
    name.strip_suffix(".disabled").filter(|b| b.ends_with(".jar")).unwrap_or(name)
}

pub fn list_mods(game_dir: &Path) -> Vec<InstalledFile> {
    let index = load_index(&mods_index(game_dir));
    let mut out = Vec::new();
    if let Ok(rd) = std::fs::read_dir(game_dir.join("mods")) {
        for e in rd.flatten() {
            let file = e.file_name().to_string_lossy().to_string();
            if !e.path().is_file() || !(file.ends_with(".jar") || file.ends_with(".jar.disabled")) {
                continue;
            }
            let base = mod_base(&file).to_string();
            let info = index.get(&base).cloned().unwrap_or(Value::Null);
            out.push(InstalledFile {
                enabled: file.ends_with(".jar"),
                title: info["title"].as_str().map(str::to_string).unwrap_or_else(|| base.clone()),
                source: info["source"].as_str().unwrap_or("manual").to_string(),
                id: s(&info["id"]),
                version: s(&info["version"]),
                file,
                base,
            });
        }
    }
    out.sort_by_key(|m| m.title.to_lowercase());
    out
}

fn mod_paths(game_dir: &Path, file: &str) -> Result<(String, PathBuf, PathBuf), String> {
    let base = safe_file_name(mod_base(file), &[".jar"])?;
    let dir = game_dir.join("mods");
    Ok((base.clone(), dir.join(&base), dir.join(format!("{base}.disabled"))))
}

pub fn toggle_mod(game_dir: &Path, file: &str) -> Result<bool, String> {
    let (_, on, off) = mod_paths(game_dir, file)?;
    if on.exists() {
        std::fs::rename(&on, &off).map_err(|e| e.to_string())?;
        Ok(false)
    } else if off.exists() {
        std::fs::rename(&off, &on).map_err(|e| e.to_string())?;
        Ok(true)
    } else {
        Err(tr!("File not found: {}", "Nie znaleziono pliku {}", on.display()))
    }
}

pub fn remove_mod(game_dir: &Path, file: &str) -> Result<(), String> {
    let (base, on, off) = mod_paths(game_dir, file)?;
    for p in [on, off] {
        if p.exists() {
            std::fs::remove_file(&p).map_err(|e| e.to_string())?;
        }
    }
    let path = mods_index(game_dir);
    let mut index = load_index(&path);
    if index.remove(&base).is_some() {
        save_index(&path, &index)?;
    }
    Ok(())
}

pub fn list_packs(folder: &Path, index_path: &Path) -> Vec<InstalledFile> {
    let index = load_index(index_path);
    let mut out = Vec::new();
    if let Ok(rd) = std::fs::read_dir(folder) {
        for e in rd.flatten() {
            let file = e.file_name().to_string_lossy().to_string();
            let is_dir = e.path().is_dir();
            if !(is_dir || file.to_lowercase().ends_with(".zip")) {
                continue;
            }
            let info = index.get(&file).cloned().unwrap_or(Value::Null);
            out.push(InstalledFile {
                title: info["title"].as_str().map(str::to_string).unwrap_or_else(|| file.clone()),
                source: info["source"].as_str().unwrap_or("manual").to_string(),
                id: s(&info["id"]),
                version: s(&info["version"]),
                base: file.clone(),
                enabled: true,
                file,
            });
        }
    }
    out.sort_by_key(|m| m.title.to_lowercase());
    out
}

pub fn remove_pack(folder: &Path, index_path: &Path, name: &str) -> Result<(), String> {
    if name.is_empty() || name.contains('/') || name.contains('\\') || name.contains(':') || name == "." || name == ".." {
        return Err(tr!("Invalid name: {name}", "Nieprawidłowa nazwa: {name}"));
    }
    let path = folder.join(name);
    if path.is_dir() {
        std::fs::remove_dir_all(&path).map_err(|e| e.to_string())?;
    } else if path.exists() {
        std::fs::remove_file(&path).map_err(|e| e.to_string())?;
    }
    let mut index = load_index(index_path);
    if index.remove(name).is_some() {
        save_index(index_path, &index)?;
    }
    Ok(())
}

pub fn list_worlds(game_dir: &Path) -> Vec<String> {
    let mut worlds: Vec<(std::time::SystemTime, String)> = std::fs::read_dir(game_dir.join("saves"))
        .map(|rd| {
            rd.flatten()
                .filter_map(|e| {
                    let level = e.path().join("level.dat");
                    let time = std::fs::metadata(&level).and_then(|m| m.modified()).ok()?;
                    Some((time, e.file_name().to_string_lossy().to_string()))
                })
                .collect()
        })
        .unwrap_or_default();
    worlds.sort_by(|a, b| b.0.cmp(&a.0));
    worlds.into_iter().map(|(_, n)| n).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn safe_modpack_files() {
        for (url, ok) in [
            ("https://cdn.modrinth.com/data/a.jar", true), ("https://github.com/a/b.jar", true), ("http://cdn.modrinth.com/a.jar", false),
            ("https://cdn.modrinth.com.zly.pl/a.jar", false), ("https://cdn.modrinth.com@zly.pl/a.jar", false), ("https://zly.pl/a.jar", false),
        ] {
            assert_eq!(pack_host(url), ok, "{url}");
        }
        assert!(is_program("overrides/Start.EXE") && is_program("a.bat. ") && !is_program("config/exe.json") && !is_program("kubejs/a.js"));
        for bad in [".. /x", "a/.. /.. /x", "mods/...", "a:b"] {
            assert!(safe_join(Path::new("/gra"), bad).is_err(), "{bad}");
        }
        assert!(safe_file_name("a:b.jar", &[".jar"]).is_err());
    }

    #[test]
    fn safe_paths() {
        let base = Path::new("/gra");
        assert_eq!(safe_join(base, "mods/a.jar").unwrap(), PathBuf::from("/gra/mods/a.jar"));
        assert_eq!(safe_join(base, "config\\x.toml").unwrap(), PathBuf::from("/gra/config/x.toml"));
        for bad in ["../x", "/etc/passwd", "C:/x", "a/../../b", "", "a/b:c"] {
            assert!(safe_join(base, bad).is_err(), "{bad}");
        }
    }

    #[test]
    fn file_names() {
        assert_eq!(safe_file_name("x/../sodium.jar", &[".jar"]).unwrap(), "sodium.jar");
        assert!(safe_file_name(".hidden.jar", &[".jar"]).is_err());
        assert!(safe_file_name("a.exe", &[".jar"]).is_err());
        assert_eq!(mod_base("a.jar.disabled"), "a.jar");
        assert_eq!(mod_base("a.jar"), "a.jar");
    }

    fn hit(source: &str, id: &str, title: &str) -> Hit {
        serde_json::from_value(json!({"source": source, "id": id, "title": title})).unwrap()
    }

    fn temp(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("zorza-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn failed_update_keeps_old_mod() {
        let game = temp("stary");
        let place = Place::new("mod", &game, None).unwrap();
        std::fs::create_dir_all(&place.dir).unwrap();
        std::fs::write(place.dir.join("stary.jar"), "x").unwrap();
        save_index(&place.index, json!({"stary.jar": {"source": "modrinth", "id": "a"}}).as_object().unwrap()).unwrap();
        let plan = Planned {
            source: "modrinth".into(), id: "a".into(), title: "A".into(), version: "2".into(), url: "https://127.0.0.1:9/nowy.jar".into(),
            filename: "nowy.jar".into(), sha1: None, size: None, dep: false, pinned: false,
        };
        let r = tauri::async_runtime::block_on(apply(&crate::net::client().unwrap(), &place, vec![plan], &[".jar"], "fabric", None));
        assert!(r.is_err());
        assert!(place.dir.join("stary.jar").exists() && !place.index.with_extension("tmp").exists());
        assert!(installed_file(&place, "modrinth", "a").is_some());
        std::fs::remove_dir_all(&game).unwrap();
    }

    #[test]
    fn prefers_stable() {
        let v = |t: &str| json!({"version_type": t});
        let stable = |x: &Value| x["version_type"] == "release";
        assert_eq!(newest(vec![v("beta"), v("release")], stable), Some(v("release")));
        assert_eq!(newest(vec![v("beta"), v("alpha")], stable), Some(v("beta")));
        assert_eq!(newest(vec![], stable), None);
    }

    /// Zmiana wersji gry: mody dostaja nowe wersje, a te bez nich sa wylaczane i wracaja po powrocie.
    #[test]
    #[ignore]
    fn live_change_version() {
        let game = temp("zmiana");
        let place = Place::new("mod", &game, None).unwrap();
        let run = |hits: &[Hit], mc: &str| tauri::async_runtime::block_on(install_many(hits, "mod", &place, mc, "fabric", |_, _| {})).unwrap();
        let mut list = tauri::async_runtime::block_on(item_versions(&hit("modrinth", "AANobbMI", "Sodium"), "mod", "1.20.1", "fabric")).unwrap();
        assert!(list.iter().any(|v| !v.fits));
        list.retain(|v| v.fits);
        println!("Sodium 1.20.1: {:?}", list.iter().map(|v| &v.name).collect::<Vec<_>>());
        // najstarsza pasujaca wersja, wybrana recznie
        let mut old = hit("modrinth", "AANobbMI", "Sodium");
        old.version = list.last().unwrap().id.clone();
        // Starlight nie ma wersji dla 1.21.1, Mod Menu ma
        let r = run(&[old, hit("modrinth", "H8CaAYZC", "Starlight"), hit("modrinth", "mOgUt4GM", "Mod Menu")], "1.20.1");
        assert!(r.failed.is_empty(), "{r:?}");
        assert_eq!(list_mods(&game).iter().find(|m| m.title == "Sodium").unwrap().version, list.last().unwrap().name);
        // mod wrzucony bez launchera tez jest rozpoznany
        let mut index = load_index(&place.index);
        index.retain(|_, i| i["title"] != "Mod Menu");
        save_index(&place.index, &index).unwrap();
        let change = |mc: &str| tauri::async_runtime::block_on(update_mods(&game, mc, "fabric", |_, _, _| {})).unwrap();
        let r = change("1.21.1");
        println!("{r:?}");
        assert_eq!(r.disabled, vec!["Starlight"]);
        assert!(r.failed.is_empty() && r.installed.iter().any(|t| t == "Mod Menu"));
        assert_eq!(check_mods(&game, "fabric", "1.21.1"), vec![]);
        let r = change("1.20.1");
        println!("{r:?}");
        assert!(r.disabled.is_empty() && list_mods(&game).iter().all(|m| m.enabled));
        assert_eq!(check_mods(&game, "fabric", "1.20.1"), vec![]);
        std::fs::remove_dir_all(&game).unwrap();
    }

    #[test]
    fn ingame_menu() {
        for (v, l, ok) in [("26.4.1", "fabric", true), ("26.4.2", "fabric", true), ("26.4", "fabric", false), ("26.5", "fabric", false), ("26.4.1", "neoforge", false), ("1.20.1", "fabric", false)] {
            assert_eq!(ingame_fits(v, l), ok, "{v} {l}");
        }
        // numer i wymagana wersja gry w pliku moda zgadzaja sie z launcherem
        let mut zip = zip::ZipArchive::new(std::io::Cursor::new(INGAME)).unwrap();
        let mut text = String::new();
        std::io::Read::read_to_string(&mut zip.by_name("fabric.mod.json").unwrap(), &mut text).unwrap();
        let info: Value = serde_json::from_str(&text).unwrap();
        assert_eq!((s(&info["version"]), s(&info["depends"]["minecraft"])), (INGAME_VERSION.to_string(), "~26.4.1".to_string()));

        let game = temp("menu");
        let state = || list_mods(&game).iter().map(|m| (m.title.clone(), m.enabled)).collect::<Vec<_>>();
        sync_ingame(&game, "26.4.1", "fabric").unwrap();
        assert!(!ingame_installed(&game)); // kto nie chcial, ten nie dostaje
        write_ingame(&game).unwrap();
        std::fs::write(game.join("mods").join(INGAME_FILE), b"stary").unwrap();
        sync_ingame(&game, "26.4.1", "fabric").unwrap();
        assert_eq!(std::fs::read(game.join("mods").join(INGAME_FILE)).unwrap(), INGAME);
        sync_ingame(&game, "26.5", "fabric").unwrap();
        assert_eq!(state(), [("Zorza".to_string(), false)]);
        sync_ingame(&game, "26.4.2", "fabric").unwrap();
        assert_eq!(state(), [("Zorza".to_string(), true)]);
        toggle_mod(&game, INGAME_FILE).unwrap(); // wylaczone recznie zostaje wylaczone
        sync_ingame(&game, "26.4.1", "fabric").unwrap();
        assert_eq!(state(), [("Zorza".to_string(), false)]);
        remove_ingame(&game).unwrap();
        assert!(state().is_empty() && !ingame_installed(&game));
        std::fs::remove_dir_all(&game).unwrap();
    }

    #[test]
    #[ignore]
    fn live_speed() {
        let run = |mc: &str, loader: &str, before: &[&str]| {
            let game = temp(&format!("szybkosc-{mc}-{loader}"));
            let place = Place::new("mod", &game, None).unwrap();
            std::fs::create_dir_all(&place.dir).unwrap();
            for f in before {
                std::fs::write(place.dir.join(f), b"x").unwrap();
            }
            let plan = || tauri::async_runtime::block_on(speed_plan(&game, mc, loader)).unwrap();
            let first = plan();
            let r = tauri::async_runtime::block_on(install_many(&first.add, "mod", &place, mc, loader, |_, _| {})).unwrap();
            let names: Vec<_> = first.add.iter().map(|h| h.title.clone()).collect();
            println!("{mc} {loader}: {names:?}, sa {:?}, brak {:?}, dodatkowo {:?}", first.have, first.none, r.dependencies);
            assert!(r.failed.is_empty(), "{r:?}");
            if before.is_empty() {
                assert_eq!(check_mods(&game, loader, mc), vec![]);
            }
            let again = plan();
            assert!(again.add.is_empty() && again.have.len() == first.add.len() + first.have.len(), "{again:?}");
            std::fs::remove_dir_all(&game).unwrap();
            names
        };
        assert_eq!(run("26.4.1", "fabric", &[]).len(), 6);
        assert!(run("1.20.1", "forge", &[]).contains(&"Embeddium".to_string()));
        let neo = run("1.21.1", "neoforge", &[]);
        assert!(neo.contains(&"Sodium".to_string()) && !neo.contains(&"Mod Menu".to_string()));
        let quilt = run("1.20.1", "quilt", &[]);
        assert!(quilt.contains(&"Sodium".to_string()) && quilt.contains(&"Mod Menu".to_string()));
        assert!(!run("1.20.1", "forge", &["OptiFine_1.20.1_HD_U_I6.jar"]).contains(&"Embeddium".to_string()));
        assert_eq!(run("1.8.9", "forge", &[]), ["Entity Culling"]);
    }

    #[test]
    #[ignore]
    fn live_curseforge_versions() {
        let h = hit("curseforge", "394468", "Sodium");
        let v = tauri::async_runtime::block_on(item_versions(&h, "mod", "1.20.1", "fabric")).unwrap();
        println!("{:?}", v.iter().filter(|v| v.fits).map(|v| (&v.name, v.kind)).collect::<Vec<_>>());
        assert!(v.iter().any(|v| v.fits) && v.iter().any(|v| !v.fits));
        let mut other = hit("curseforge", "308702", "Mod Menu");
        other.version = v[0].id.clone();
        assert!(tauri::async_runtime::block_on(exact_version(&crate::net::client().unwrap(), &other)).is_err());
    }

    /// Prawdziwe mody z internetu: cargo test -- --ignored
    #[test]
    #[ignore]
    fn live_fabric() {
        let game = temp("fabric");
        let place = Place::new("mod", &game, None).unwrap();
        let go = |hits: &[Hit]| tauri::async_runtime::block_on(install_many(hits, "mod", &place, "1.21.1", "fabric", |_, _| {})).unwrap();
        let files = || list_mods(&game).into_iter().map(|m| m.title).collect::<Vec<_>>();
        // Sodium wybrane osobno, a Iris wymaga jego konkretnej wersji
        let r = go(&[hit("modrinth", "AANobbMI", "Sodium"), hit("modrinth", "YL57xq9U", "Iris Shaders"), hit("modrinth", "mOgUt4GM", "Mod Menu"), hit("modrinth", "nieistnieje123", "Zly")]);
        println!("{r:?}\n{:?}", files());
        assert_eq!(r.failed.len(), 1);
        assert_eq!(check_mods(&game, "fabric", "1.21.1"), vec![]);
        // ponowna instalacja niczego nie dubluje
        let before = files();
        go(&[hit("modrinth", "mOgUt4GM", "Mod Menu")]);
        assert_eq!(files(), before);
        // ten sam mod z CurseForge zastepuje wersje z Modrinth
        if std::env::var("ZORZA_TEST_PROXY").is_ok() {
            let r = go(&[hit("curseforge", "308702", "Mod Menu")]);
            println!("CF {r:?}");
            assert!(r.failed.is_empty());
            assert_eq!(files().len(), before.len());
            assert_eq!(check_mods(&game, "fabric", "1.21.1"), vec![]);
        }
        // zbyt nowe Sodium psuje Iris, a brak Sodium jest wykryty i naprawiony we wlasciwej wersji
        let sodium = list_mods(&game).into_iter().find(|m| m.title == "Sodium").unwrap();
        remove_mod(&game, &sodium.file).unwrap();
        let found = check_mods(&game, "fabric", "1.21.1");
        println!("{found:?}");
        assert!(found.iter().any(|p| p.kind == "missing" && p.what == "sodium"));
        let wants: Vec<Want> = found.into_iter().map(|p| Want { file: p.file, what: p.what }).collect();
        let r = tauri::async_runtime::block_on(install_missing(&wants, &place, "1.21.1", "fabric")).unwrap();
        println!("{r:?}\n{:?}", files());
        assert_eq!(check_mods(&game, "fabric", "1.21.1"), vec![]);
        println!("po zmianie wersji gry: {:?}", check_mods(&game, "fabric", "1.20.1"));
        assert!(check_mods(&game, "fabric", "1.20.1").iter().all(|p| p.kind == "version"));
        std::fs::remove_dir_all(&game).unwrap();
    }

    #[test]
    #[ignore]
    fn live_neoforge_and_packs() {
        let game = temp("neoforge");
        let run = |kind: &str, hits: &[Hit]| {
            let world = game.join("saves/w");
            let place = Place::new(kind, &game, Some(&world)).unwrap();
            let r = tauri::async_runtime::block_on(install_many(hits, kind, &place, "1.21.1", "neoforge", |_, _| {})).unwrap();
            println!("{kind} {r:?}");
            assert!(r.failed.is_empty(), "{r:?}");
            place
        };
        // Create i Farmer's Delight; Supplementaries wymaga Moonlight
        run("mod", &[hit("modrinth", "LNytGWDc", "Create"), hit("modrinth", "fFEIiSDQ", "Supplementaries")]);
        println!("{:?}", check_mods(&game, "neoforge", "1.21.1"));
        assert_eq!(check_mods(&game, "neoforge", "1.21.1"), vec![]);
        let p = run("resourcepack", &[hit("modrinth", "50dA9Sha", "Fresh Animations")]);
        assert_eq!(list_packs(&p.dir, &p.index).len(), 1);
        std::fs::remove_dir_all(&game).unwrap();
    }

    #[test]
    fn loaders() {
        assert_eq!(mr_loaders("quilt"), vec!["quilt", "fabric"]);
        assert_eq!(cf_loader("neoforge"), Some(6));
    }

    #[test]
    fn curseforge_route() {
        let p = |u: &str| CfRoute::Proxy(u.to_string());
        assert_eq!(pick_route("https://cf.example.com/", "klucz", ""), p("https://cf.example.com"));
        assert_eq!(pick_route("", "klucz", "https://cf.example.com"), CfRoute::Key("klucz".into()));
        assert_eq!(pick_route("", "", "https://cf.example.com"), p("https://cf.example.com"));
        assert_eq!(pick_route("", " ", ""), CfRoute::Off);
        assert_eq!(proxy_url("http://192.168.1.10:8787").as_deref(), Some("http://192.168.1.10:8787"));
        for bad in ["http://cf.example.com", "http://8.8.8.8", "cf.example.com", "ftp://x.pl", "https://a:b@x.pl", "https://x.pl/?a=1"] {
            assert_eq!(proxy_url(bad), None, "{bad}");
        }
        assert!(mr_loaders("vanilla").is_empty());
        assert_eq!(query(&[("q", "a b/ł".into())]), "q=a%20b%2F%C5%82");
    }
}
