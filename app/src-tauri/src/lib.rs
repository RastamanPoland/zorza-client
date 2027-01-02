#[macro_use]
mod i18n;
mod auth;
mod content;
mod game;
mod guard;
mod jar;
mod net;
mod profiles;
mod skin;
mod updates;

use serde::Serialize;
use serde_json::{Map, Value};
use std::io::{BufRead, BufReader};
use std::path::PathBuf;
use std::process::{Child, Stdio};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
#[cfg(windows)]
use tauri::Manager;
use tauri::{AppHandle, Emitter, State};

use auth::{AuthState, PublicAccount};

const VERSION: &str = env!("CARGO_PKG_VERSION");
const MANIFEST_URL: &str = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";

pub(crate) fn user_agent() -> String {
    format!("RastamanPoland/zorza-client/{VERSION} (github.com/RastamanPoland/zorza-client)")
}

/// Ten sam folder co w wersji w Pythonie, zeby profile, mody i logowanie byly wspolne.
pub fn root_dir() -> PathBuf {
    if cfg!(any(test, debug_assertions)) {
        if let Some(dir) = std::env::var_os("ZORZA_DATA_DIR") {
            return PathBuf::from(dir);
        }
    }
    if cfg!(test) {
        // testy nigdy nie dotykaja danych gracza
        return std::env::temp_dir().join("zorza-test");
    }
    let home = dirs::home_dir().unwrap_or_else(|| PathBuf::from("."));
    if cfg!(target_os = "windows") {
        dirs::config_dir().unwrap_or(home).join(".zorza") // %APPDATA%\.zorza
    } else if cfg!(target_os = "macos") {
        home.join("Library").join("Application Support").join("zorza")
    } else {
        home.join(".zorza")
    }
}

#[derive(Serialize)]
struct AppInfo {
    version: String,
    os: String,
    data_dir: String,
}

#[tauri::command]
fn app_info() -> AppInfo {
    AppInfo {
        version: VERSION.to_string(),
        os: std::env::consts::OS.to_string(),
        data_dir: root_dir().display().to_string(),
    }
}

/// Najnowsze wydanie Minecrafta z manifestu Mojangu (test sieci i parsowania JSON).
#[tauri::command]
async fn latest_minecraft() -> Result<String, String> {
    let client = reqwest::Client::builder()
        .user_agent(user_agent())
        .build()
        .map_err(|e| e.to_string())?;
    let manifest: serde_json::Value = client
        .get(MANIFEST_URL)
        .send()
        .await
        .map_err(|e| tr!("Cannot reach Mojang servers: {e}", "Brak połączenia z serwerami Mojangu: {e}"))?
        .error_for_status()
        .map_err(|e| e.to_string())?
        .json()
        .await
        .map_err(|e| e.to_string())?;
    manifest["latest"]["release"]
        .as_str()
        .map(str::to_string)
        .ok_or_else(|| tr!("Unexpected response from Mojang", "Nieoczekiwana odpowiedź Mojangu"))
}

/// Logowanie. Gdy potrzebny jest kod, okno dostaje zdarzenie "login-code".
#[tauri::command]
async fn login(app: AppHandle, state: State<'_, AuthState>) -> Result<PublicAccount, String> {
    run_login(app, &state, auth::Target::Active).await
}

/// Dodaje kolejne konto: zawsze pokazuje kod logowania.
#[tauri::command]
async fn add_account(app: AppHandle, state: State<'_, AuthState>) -> Result<PublicAccount, String> {
    run_login(app, &state, auth::Target::New).await
}

/// Przelacza na zapisane konto (bez kodu, chyba ze jego sesja wygasla).
#[tauri::command]
async fn switch_account(app: AppHandle, uuid: String, state: State<'_, AuthState>) -> Result<PublicAccount, String> {
    run_login(app, &state, auth::Target::Uuid(uuid)).await
}

#[tauri::command]
fn list_accounts() -> Vec<auth::AccountEntry> {
    auth::list_accounts()
}

/// Usuwa zapisane konto. Gdy bylo aktywne, launcher zostaje wylogowany.
#[tauri::command]
fn remove_account(uuid: String, state: State<'_, AuthState>) {
    auth::remove_account(&uuid);
    let mut current = state.account.lock().unwrap();
    if current.as_ref().is_some_and(|a| a.uuid == uuid || (a.offline && auth::check_offline_allowed().is_err())) {
        *current = None;
    }
}

#[tauri::command]
fn offline_info() -> auth::OfflineInfo {
    auth::offline_info()
}

/// Granie offline z wlasnym nickiem, bez laczenia sie z Microsoftem.
#[tauri::command]
fn play_offline(name: String, state: State<'_, AuthState>) -> Result<PublicAccount, String> {
    let account = auth::offline_account(&name)?;
    if let Some(c) = state.cancel.lock().unwrap().take() {
        c.store(true, Ordering::Relaxed);
    }
    let public = PublicAccount::from(&account);
    *state.account.lock().unwrap() = Some(account);
    Ok(public)
}

async fn run_login(app: AppHandle, state: &AuthState, target: auth::Target) -> Result<PublicAccount, String> {
    let cancel = Arc::new(AtomicBool::new(false));
    if let Some(old) = state.cancel.lock().unwrap().replace(cancel.clone()) {
        old.store(true, Ordering::Relaxed); // tylko jedno logowanie naraz
    }
    let result = auth::login(&app, &cancel, target).await;
    {
        let mut current = state.cancel.lock().unwrap();
        if current.as_ref().is_some_and(|c| Arc::ptr_eq(c, &cancel)) {
            *current = None;
        }
    }
    let account = result?;
    if cancel.load(Ordering::Relaxed) {
        return Err(tr!("Sign-in cancelled", "Logowanie anulowane")); // w miedzyczasie wybrano cos innego
    }
    auth::stop_offline();
    let public = PublicAccount::from(&account);
    *state.account.lock().unwrap() = Some(account);
    Ok(public)
}

#[tauri::command]
fn cancel_login(state: State<'_, AuthState>) {
    if let Some(c) = state.cancel.lock().unwrap().take() {
        c.store(true, Ordering::Relaxed);
    }
}

/// Wylogowuje biezace konto i usuwa je z listy zapisanych.
#[tauri::command]
fn logout(state: State<'_, AuthState>) {
    let mut current = state.account.lock().unwrap();
    match current.take() {
        Some(a) if a.offline => auth::stop_offline(),
        Some(a) => {
            auth::remove_account(&a.uuid);
        }
        None => {}
    }
}

#[tauri::command]
fn has_saved_login() -> bool {
    auth::has_saved_login()
}

/// Otwiera strone w domyslnej przegladarce (tylko https).
#[tauri::command]
fn open_url(url: String) -> Result<(), String> {
    if !url.starts_with("https://") {
        return Err(tr!("Only https addresses can be opened", "Można otwierać tylko adresy https"));
    }
    tauri_plugin_opener::open_url(url, None::<&str>).map_err(|e| e.to_string())
}

// ------------------------------------------------------------- profile i ustawienia

#[tauri::command]
fn get_profiles() -> Value {
    profiles::load_profiles()
}

#[tauri::command]
fn save_profiles(data: Value) -> Result<(), String> {
    profiles::save_profiles(&data)
}

#[tauri::command]
fn get_config() -> Value {
    let mut cfg = profiles::load_config();
    if let Some(obj) = cfg.as_object_mut() {
        obj.remove("msa_client_id"); // oknu niepotrzebne
    }
    cfg
}

#[tauri::command]
fn save_config(update: Map<String, Value>) -> Result<(), String> {
    let cfg = profiles::save_config(&update)?;
    i18n::set_language(cfg["language"].as_str().unwrap_or("en"));
    Ok(())
}

#[tauri::command]
async fn list_versions() -> Result<Vec<game::GameVersion>, String> {
    game::game_versions(&net::client()?).await
}

#[tauri::command]
async fn copy_profile(src: String, dst: String) -> Result<(), String> {
    if !(src == "default" || profiles::safe_pid(&src)) || !profiles::safe_pid(&dst) || dst == "default" {
        return Err(tr!("Invalid profile ID", "Nieprawidłowy identyfikator profilu"));
    }
    let (from, to) = (profiles::profile_dir(&src), profiles::profile_dir(&dst));
    tauri::async_runtime::spawn_blocking(move || profiles::copy_dir(&from, &to))
        .await
        .map_err(|e| e.to_string())?
}

/// Otwiera folder: "" = folder launchera, inaczej folder profilu (opcjonalnie podfolder mods itp.).
#[tauri::command]
fn open_folder(pid: String, sub: Option<String>) -> Result<(), String> {
    let mut path = if pid.is_empty() {
        root_dir()
    } else if pid == "default" || profiles::safe_pid(&pid) {
        profiles::profile_dir(&pid)
    } else {
        return Err(tr!("Invalid profile", "Nieprawidłowy profil"));
    };
    if let Some(sub) = sub {
        if !matches!(sub.as_str(), "mods" | "resourcepacks" | "saves" | "shaderpacks" | "config") {
            return Err(tr!("Unknown folder", "Nieznany folder"));
        }
        path = path.join(sub);
    }
    std::fs::create_dir_all(&path).map_err(|e| e.to_string())?;
    tauri_plugin_opener::open_path(path, None::<&str>).map_err(|e| e.to_string())
}

// ----------------------------------------------------------------- mody i paczki

fn checked_dir(pid: &str) -> Result<PathBuf, String> {
    if pid == "default" || profiles::safe_pid(pid) {
        Ok(profiles::profile_dir(pid))
    } else {
        Err(tr!("Invalid profile", "Nieprawidłowy profil"))
    }
}

fn profile_of(pid: &str) -> Result<Value, String> {
    profiles::load_profiles()["profiles"].get(pid).cloned().ok_or_else(|| tr!("No such profile", "Nie ma takiego profilu"))
}

/// "latest" i "latest-snapshot" -> numer wersji.
async fn concrete_version(v: &str) -> Result<String, String> {
    game::concrete_version(&net::client()?, v).await
}

fn world_dir(pid: &str, world: &str) -> Result<PathBuf, String> {
    if world.is_empty() || world.contains('/') || world.contains('\\') || world.contains(':') || world == "." || world == ".." {
        return Err(tr!("Invalid world name", "Nieprawidłowa nazwa świata"));
    }
    let dir = checked_dir(pid)?.join("saves").join(world);
    if !dir.join("level.dat").exists() {
        return Err(tr!("No such world", "Nie ma takiego świata"));
    }
    Ok(dir)
}

#[tauri::command]
async fn search_content(
    kind: String,
    source: String,
    query: String,
    pid: String,
    sort: String,
    offset: usize,
) -> Result<(String, Vec<content::Hit>), String> {
    let p = profile_of(&pid)?;
    let version = concrete_version(p["game_version"].as_str().unwrap_or("latest")).await?;
    let loader = p["loader"].as_str().unwrap_or("fabric").to_string();
    let hits = content::search(&kind, &source, query.trim(), &version, &loader, &sort, offset).await?;
    Ok((version, hits))
}

#[tauri::command]
async fn project_details(hit: content::Hit) -> Result<content::Details, String> {
    content::details(&hit).await
}

/// Miejsce na pliki danego rodzaju w profilu (dla paczek danych: w wybranym swiecie).
fn place(pid: &str, kind: &str, world: Option<&str>) -> Result<content::Place, String> {
    let world = if kind == "datapack" { Some(world_dir(pid, world.unwrap_or_default())?) } else { None };
    content::Place::new(kind, &checked_dir(pid)?, world.as_deref())
}

fn not_running(game_state: &GameState, pid: &str) -> Result<(), String> {
    if game_state.busy.lock().unwrap().as_deref() == Some(pid) {
        return Err(tr!("Close the game before changing its files.", "Zamknij grę, zanim zmienisz jej pliki."));
    }
    Ok(())
}

fn loader_of(p: &Value) -> String {
    p["loader"].as_str().unwrap_or("fabric").to_string()
}

async fn problems(pid: &str) -> Result<Vec<jar::Problem>, String> {
    let p = profile_of(pid)?;
    let (dir, loader) = (checked_dir(pid)?, loader_of(&p));
    // bez internetu "latest" pozostaje nieznane i zgodnosci z wersja gry nie sprawdzamy
    let version = concrete_version(p["game_version"].as_str().unwrap_or("latest")).await.unwrap_or_default();
    tauri::async_runtime::spawn_blocking(move || content::check_mods(&dir, &loader, &version)).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn install_many(
    app: AppHandle,
    pid: String,
    kind: String,
    hits: Vec<content::Hit>,
    world: Option<String>,
    game_state: State<'_, GameState>,
) -> Result<content::Report, String> {
    not_running(&game_state, &pid)?;
    let place = place(&pid, &kind, world.as_deref())?;
    let p = profile_of(&pid)?;
    let version = concrete_version(p["game_version"].as_str().unwrap_or("latest")).await?;
    let total = hits.len();
    let mut report = content::install_many(&hits, &kind, &place, &version, &loader_of(&p), |done, title| {
        let _ = app.emit("install-progress", (done, total, title));
    })
    .await?;
    if kind == "mod" {
        report.problems = problems(&pid).await?;
    }
    Ok(report)
}

#[tauri::command]
async fn item_versions(pid: String, kind: String, hit: content::Hit) -> Result<Vec<content::ItemVersion>, String> {
    let p = profile_of(&pid)?;
    let version = concrete_version(p["game_version"].as_str().unwrap_or("latest")).await?;
    content::item_versions(&hit, &kind, &version, &loader_of(&p)).await
}

/// Ktore mody przyspieszajace da sie dodac do profilu. Loader podaje okno, bo czysty Minecraft dostanie kopie z Fabric.
#[tauri::command]
async fn speed_plan(pid: String, loader: String) -> Result<content::SpeedPlan, String> {
    let p = profile_of(&pid)?;
    let version = concrete_version(p["game_version"].as_str().unwrap_or("latest")).await?;
    content::speed_plan(&checked_dir(&pid)?, &version, &loader).await
}

/// Menu Zorzy w grze: czy pasuje do profilu i czy juz w nim jest.
#[tauri::command]
async fn ingame_state(pid: String, loader: String) -> Result<Value, String> {
    let p = profile_of(&pid)?;
    let version = concrete_version(p["game_version"].as_str().unwrap_or("latest")).await?;
    Ok(serde_json::json!({"fits": content::ingame_fits(&version, &loader), "installed": content::ingame_installed(&checked_dir(&pid)?), "version": version}))
}

#[tauri::command]
async fn ingame_set(pid: String, on: bool, game_state: State<'_, GameState>) -> Result<(), String> {
    not_running(&game_state, &pid)?;
    let dir = checked_dir(&pid)?;
    if !on {
        return content::remove_ingame(&dir);
    }
    let p = profile_of(&pid)?;
    let version = concrete_version(p["game_version"].as_str().unwrap_or("latest")).await?;
    content::install_ingame(&dir, &version, &loader_of(&p)).await
}

/// Podglad: ktore mody profilu maja wersje dla innej wersji gry albo loadera.
#[tauri::command]
async fn match_mods(pid: String, game_version: String, loader: String) -> Result<content::Match, String> {
    let version = concrete_version(&game_version).await?;
    content::match_mods(&checked_dir(&pid)?, &version, &loader).await
}

/// Dopasowuje mody do wersji gry zapisanej w profilu.
#[tauri::command]
async fn update_mods(app: AppHandle, pid: String, game_state: State<'_, GameState>) -> Result<content::Report, String> {
    not_running(&game_state, &pid)?;
    let p = profile_of(&pid)?;
    let version = concrete_version(p["game_version"].as_str().unwrap_or("latest")).await?;
    let mut report = content::update_mods(&checked_dir(&pid)?, &version, &loader_of(&p), |done, total, title| {
        let _ = app.emit("install-progress", (done, total, title));
    })
    .await?;
    report.problems = problems(&pid).await?;
    Ok(report)
}

/// Doinstalowuje mody, ktorych brak wykrylo sprawdzanie.
#[tauri::command]
async fn install_missing(pid: String, wants: Vec<content::Want>, game_state: State<'_, GameState>) -> Result<content::Report, String> {
    not_running(&game_state, &pid)?;
    let p = profile_of(&pid)?;
    let version = concrete_version(p["game_version"].as_str().unwrap_or("latest")).await?;
    let mut report = content::install_missing(&wants, &place(&pid, "mod", None)?, &version, &loader_of(&p)).await?;
    report.problems = problems(&pid).await?;
    Ok(report)
}

#[tauri::command]
async fn check_mods(pid: String) -> Result<Vec<jar::Problem>, String> {
    problems(&pid).await
}

#[tauri::command]
fn installed_items(pid: String, kind: String, world: Option<String>) -> Result<Vec<content::InstalledFile>, String> {
    if kind == "mod" {
        return Ok(content::list_mods(&checked_dir(&pid)?));
    }
    let p = place(&pid, &kind, world.as_deref())?;
    Ok(content::list_packs(&p.dir, &p.index))
}

/// Usuwa wybrane pliki i zwraca problemy, ktore po tym zostaly (np. mod, ktory potrzebowal usunietego).
#[tauri::command]
async fn remove_many(
    pid: String,
    kind: String,
    files: Vec<String>,
    world: Option<String>,
    game_state: State<'_, GameState>,
) -> Result<Vec<jar::Problem>, String> {
    not_running(&game_state, &pid)?;
    let p = place(&pid, &kind, world.as_deref())?;
    for file in &files {
        if kind == "mod" {
            content::remove_mod(&checked_dir(&pid)?, file)?;
        } else {
            content::remove_pack(&p.dir, &p.index, file)?;
        }
    }
    if kind == "mod" { problems(&pid).await } else { Ok(vec![]) }
}

/// Instaluje modpack do nowego folderu profilu `pid`. Profil dopisuje okno po sukcesie.
#[tauri::command]
async fn install_modpack(app: AppHandle, pid: String, hit: content::Hit) -> Result<content::ModpackInfo, String> {
    if !profiles::safe_pid(&pid) || pid == "default" {
        return Err(tr!("Invalid profile ID", "Nieprawidłowy identyfikator profilu"));
    }
    let dir = profiles::profile_dir(&pid);
    if dir.exists() {
        return Err(tr!("Folder {} already exists", "Folder {} już istnieje", dir.display()));
    }
    let reporter = AppReporter { app };
    let result = content::install_modpack(&hit, &dir, &reporter).await;
    if result.is_err() {
        let _ = std::fs::remove_dir_all(&dir); // folder utworzony wylacznie przez te instalacje
    }
    result
}

/// Nieznane i podejrzane mody, o ktorych okno ostrzega przed uruchomieniem gry.
#[tauri::command]
async fn guard_mods(pid: String) -> Result<guard::Verdict, String> {
    let dir = checked_dir(&pid)?;
    if loader_of(&profile_of(&pid)?) == "vanilla" {
        return Ok(guard::Verdict::default()); // czysta gra nie wczytuje modow
    }
    guard::check(&dir).await
}

/// Gracz uznal te pliki za bezpieczne; po zmianie pliku ostrzezenie wroci.
#[tauri::command]
fn guard_trust(sums: Vec<String>) {
    guard::trust(sums);
}

#[tauri::command]
fn guard_disable(pid: String, files: Vec<String>, game_state: State<'_, GameState>) -> Result<(), String> {
    not_running(&game_state, &pid)?;
    guard::disable(&checked_dir(&pid)?, &files)
}

#[tauri::command]
fn installed_mods(pid: String) -> Result<Vec<content::InstalledFile>, String> {
    Ok(content::list_mods(&checked_dir(&pid)?))
}

#[tauri::command]
fn toggle_mod(pid: String, file: String, game_state: State<'_, GameState>) -> Result<bool, String> {
    not_running(&game_state, &pid)?;
    content::toggle_mod(&checked_dir(&pid)?, &file)
}

#[tauri::command]
fn remove_mod(pid: String, file: String, game_state: State<'_, GameState>) -> Result<(), String> {
    not_running(&game_state, &pid)?;
    content::remove_mod(&checked_dir(&pid)?, &file)
}

#[tauri::command]
fn installed_packs(pid: String) -> Result<Vec<content::InstalledFile>, String> {
    let dir = checked_dir(&pid)?;
    Ok(content::list_packs(&dir.join("resourcepacks"), &content::resourcepack_index(&dir)))
}

#[tauri::command]
fn remove_resourcepack(pid: String, file: String, game_state: State<'_, GameState>) -> Result<(), String> {
    not_running(&game_state, &pid)?;
    let dir = checked_dir(&pid)?;
    content::remove_pack(&dir.join("resourcepacks"), &content::resourcepack_index(&dir), &file)
}

#[tauri::command]
fn list_worlds(pid: String) -> Result<Vec<String>, String> {
    Ok(content::list_worlds(&checked_dir(&pid)?))
}

#[tauri::command]
async fn loader_versions(loader: String, game_version: String) -> Result<Vec<game::LoaderVersion>, String> {
    game::loader_versions(&net::client()?, &loader, &game_version).await
}

#[tauri::command]
fn has_curseforge() -> bool {
    content::cf_route() != content::CfRoute::Off
}

// -------------------------------------------------------------------------- gra

#[derive(Default)]
struct GameState {
    child: Arc<Mutex<Option<Child>>>,
    busy: Arc<Mutex<Option<String>>>, // id profilu, ktory sie uruchamia albo dziala
}

struct AppReporter {
    app: AppHandle,
}

impl game::Reporter for AppReporter {
    fn status(&self, text: &str) {
        let _ = self.app.emit("status", text);
    }
    fn progress(&self, done: usize, total: usize) {
        if done == total || done % 20 == 0 {
            let _ = self.app.emit("progress", (done, total));
        }
    }
}

fn launch_cfg(profile: &Value, cfg: &Value) -> game::LaunchCfg {
    let text = |v: &Value| v.as_str().unwrap_or_default().to_string();
    game::LaunchCfg {
        game_version: profile["game_version"].as_str().unwrap_or("latest").to_string(),
        loader: profile["loader"].as_str().unwrap_or("fabric").to_string(),
        loader_version: text(&profile["loader_version"]),
        memory_mb: profile["memory_mb"].as_u64().or_else(|| cfg["memory_mb"].as_u64()).unwrap_or(4096),
        jvm_args: text(&profile["jvm_args"]),
        java_path: text(&cfg["java_path"]),
    }
}

/// Stare wersje gry wypisuja token sesji; log bywa wklejany na forach, wiec token z niego znika.
fn hide_token(line: String, token: &str) -> String {
    if token.len() < 16 { line } else { line.replace(token, "***") }
}

fn spawn_reader<R: std::io::Read + Send + 'static>(app: AppHandle, stream: R, token: String) {
    std::thread::spawn(move || {
        for line in BufReader::new(stream).lines().map_while(Result::ok) {
            let _ = app.emit("game-log", hide_token(line, &token));
        }
    });
}

#[tauri::command]
async fn launch(
    app: AppHandle,
    pid: String,
    auth: State<'_, AuthState>,
    game_state: State<'_, GameState>,
) -> Result<(), String> {
    let account = auth.account.lock().unwrap().clone().ok_or_else(|| tr!("Sign in first", "Najpierw się zaloguj"))?;
    if account.offline {
        auth::check_offline_allowed()?;
    }
    {
        let mut busy = game_state.busy.lock().unwrap();
        if busy.is_some() {
            return Err(tr!("The game is already running or starting", "Gra już działa albo właśnie się uruchamia"));
        }
        *busy = Some(pid.clone());
    }
    let busy = game_state.busy.clone();
    let child_slot = game_state.child.clone();
    let result = start_game(&app, &pid, &account, child_slot.clone(), busy.clone()).await;
    if result.is_err() {
        *busy.lock().unwrap() = None;
    }
    result
}

async fn start_game(
    app: &AppHandle,
    pid: &str,
    account: &auth::Account,
    child_slot: Arc<Mutex<Option<Child>>>,
    busy: Arc<Mutex<Option<String>>>,
) -> Result<(), String> {
    let data = profiles::load_profiles();
    let profile = data["profiles"].get(pid).cloned().ok_or_else(|| tr!("No such profile", "Nie ma takiego profilu"))?;
    let cfg = launch_cfg(&profile, &profiles::load_config());
    let game_dir = profiles::profile_dir(pid);
    let reporter = AppReporter { app: app.clone() };
    let start = game::prepare(&cfg, account, &game_dir, &reporter).await?;
    let _ = app.emit("status", tr!("Starting the game as {}…", "Uruchamiam grę jako {}…", account.name));
    let mut command = start.command(&game_dir);
    command.stdout(Stdio::piped()).stderr(Stdio::piped()).stdin(Stdio::null());
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        command.creation_flags(0x0800_0000); // bez okna konsoli
    }
    let mut child = command.spawn().map_err(|e| tr!("Could not start Java ({}): {e}", "Nie udało się uruchomić Javy ({}): {e}", start.cmd[0]))?;
    if let Some(out) = child.stdout.take() {
        spawn_reader(app.clone(), out, account.token.clone());
    }
    if let Some(err) = child.stderr.take() {
        spawn_reader(app.clone(), err, account.token.clone());
    }
    *child_slot.lock().unwrap() = Some(child);
    let _ = app.emit("game-started", pid);
    let app = app.clone();
    std::thread::spawn(move || {
        let code = loop {
            std::thread::sleep(Duration::from_millis(500));
            let mut slot = child_slot.lock().unwrap();
            match slot.as_mut().map(|c| c.try_wait()) {
                Some(Ok(Some(status))) => {
                    *slot = None;
                    break status.code();
                }
                Some(Ok(None)) => {}
                _ => {
                    *slot = None;
                    break None;
                }
            }
        };
        *busy.lock().unwrap() = None;
        let _ = app.emit("game-exit", code);
    });
    Ok(())
}

#[tauri::command]
fn stop_game(game_state: State<'_, GameState>) -> Result<(), String> {
    match game_state.child.lock().unwrap().as_mut() {
        Some(child) => child.kill().map_err(|e| tr!("Could not stop the game: {e}", "Nie udało się zatrzymać gry: {e}")),
        None => Err(tr!("The game is not running", "Gra nie działa")),
    }
}

/// Pasek okna w kolorze launchera (Windows 11; starszy Windows zostaje przy zwyklym ciemnym pasku).
#[cfg(windows)]
fn dark_title_bar(window: &tauri::WebviewWindow) {
    use windows_sys::Win32::Graphics::Dwm::{DwmSetWindowAttribute, DWMWA_BORDER_COLOR, DWMWA_CAPTION_COLOR, DWMWA_TEXT_COLOR};
    let Ok(hwnd) = window.hwnd() else { return };
    // kolory w kolejnosci 0x00BBGGRR
    for (what, color) in [(DWMWA_CAPTION_COLOR, 0x001A_0E0A_u32), (DWMWA_TEXT_COLOR, 0x00C7_A39A), (DWMWA_BORDER_COLOR, 0x0042_2A20)] {
        unsafe { DwmSetWindowAttribute(hwnd.0 as _, what as u32, std::ptr::from_ref(&color).cast(), 4) };
    }
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    i18n::set_language(profiles::load_config()["language"].as_str().unwrap_or("en"));
    auth::secure_store();
    tauri::Builder::default()
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_updater::Builder::new().build())
        .setup(|app| {
            #[cfg(windows)]
            if let Some(window) = app.get_webview_window("main") {
                dark_title_bar(&window);
            }
            #[cfg(not(windows))]
            let _ = app;
            Ok(())
        })
        .manage(AuthState::default())
        .manage(GameState::default())
        .manage(updates::UpdateState::default())
        .invoke_handler(tauri::generate_handler![
            app_info,
            latest_minecraft,
            login,
            cancel_login,
            logout,
            has_saved_login,
            add_account,
            switch_account,
            list_accounts,
            remove_account,
            offline_info,
            play_offline,
            open_url,
            get_profiles,
            save_profiles,
            get_config,
            save_config,
            list_versions,
            copy_profile,
            open_folder,
            launch,
            stop_game,
            search_content,
            project_details,
            install_many,
            install_missing,
            item_versions,
            match_mods,
            update_mods,
            speed_plan,
            ingame_state,
            ingame_set,
            check_mods,
            installed_items,
            remove_many,
            install_modpack,
            installed_mods,
            guard_mods,
            guard_trust,
            guard_disable,
            toggle_mod,
            remove_mod,
            installed_packs,
            remove_resourcepack,
            list_worlds,
            loader_versions,
            has_curseforge,
            skin::player_skin,
            updates::check_update,
            updates::install_update,
            updates::update_result
        ])
        .run(tauri::generate_context!())
        .expect("failed to start Zorza Client");
}
