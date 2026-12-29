//! Logowanie kontem Microsoft: kod urzadzenia -> Xbox Live -> XSTS -> Minecraft Services.
//! Kilka kont: auth.json trzyma liste kont z refresh tokenami i aktywne konto.
//! Pole "refresh_token" aktywnego konta zostaje na gorze pliku dla wersji w Pythonie.

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tauri::{AppHandle, Emitter};

use crate::{root_dir, user_agent};

/// ID aplikacji "Zorza Client" z Azure (nie jest sekretem). Wartosc w config.json ma pierwszenstwo.
pub const MSA_CLIENT_ID: &str = "cfe6949e-3ec1-4fc4-9310-fe7a808956cc";
const MSA: &str = "https://login.microsoftonline.com/consumers/oauth2/v2.0";
const SCOPE: &str = "XboxLive.signin offline_access";

#[derive(Clone)]
pub struct Account {
    pub name: String,
    pub uuid: String,
    pub token: String,
}

#[derive(Serialize, Clone)]
pub struct PublicAccount {
    pub name: String,
    pub uuid: String,
}

impl From<&Account> for PublicAccount {
    fn from(a: &Account) -> Self {
        PublicAccount { name: a.name.clone(), uuid: a.uuid.clone() }
    }
}

#[derive(Default)]
pub struct AuthState {
    pub account: Mutex<Option<Account>>,
    pub cancel: Mutex<Option<Arc<AtomicBool>>>,
}

#[derive(Serialize, Clone)]
struct CodeEvent {
    code: String,
    uri: String,
}

fn auth_file() -> std::path::PathBuf {
    root_dir().join("auth.json")
}

#[derive(Serialize, Deserialize, Clone, Default)]
struct SavedAccount {
    #[serde(default)]
    uuid: String,
    #[serde(default)]
    name: String,
    #[serde(default)]
    refresh_token: String,
}

#[derive(Default)]
struct Store {
    accounts: Vec<SavedAccount>,
    active: String,
}

#[derive(Serialize)]
pub struct AccountEntry {
    pub uuid: String,
    pub name: String,
    pub active: bool,
}

/// Co zalogowac: aktywne konto, nowe konto albo konkretne zapisane konto.
pub enum Target {
    Active,
    New,
    Uuid(String),
}

fn load_store() -> Store {
    let Some(v) = std::fs::read_to_string(auth_file()).ok().and_then(|t| serde_json::from_str::<Value>(&t).ok()) else {
        return Store::default();
    };
    let mut accounts: Vec<SavedAccount> = serde_json::from_value(v["accounts"].clone()).unwrap_or_default();
    accounts.retain(|a| !a.refresh_token.is_empty());
    let mut active = v["active"].as_str().unwrap_or_default().to_string();
    if accounts.is_empty() {
        // stary format (wersja 0.8 i Python): jeden refresh token bez nazwy konta
        if let Some(t) = v["refresh_token"].as_str().filter(|t| !t.is_empty()) {
            accounts.push(SavedAccount { refresh_token: t.to_string(), ..Default::default() });
            active.clear();
        }
    }
    Store { accounts, active }
}

fn save_store(store: &Store) {
    let path = auth_file();
    if store.accounts.is_empty() {
        let _ = std::fs::remove_file(&path);
        return;
    }
    if let Some(dir) = path.parent() {
        let _ = std::fs::create_dir_all(dir);
    }
    let active_token = store
        .accounts
        .iter()
        .find(|a| a.uuid == store.active)
        .or(store.accounts.first())
        .map(|a| a.refresh_token.clone())
        .unwrap_or_default();
    let data = json!({"accounts": store.accounts, "active": store.active, "refresh_token": active_token});
    let _ = std::fs::write(&path, serde_json::to_string_pretty(&data).unwrap_or_default());
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = std::fs::set_permissions(&path, std::fs::Permissions::from_mode(0o600));
    }
}

pub fn has_saved_login() -> bool {
    !load_store().accounts.is_empty()
}

/// Zapisane konta z nazwa (konto ze starego formatu pojawi sie po pierwszym zalogowaniu).
pub fn list_accounts() -> Vec<AccountEntry> {
    let store = load_store();
    store
        .accounts
        .iter()
        .filter(|a| !a.uuid.is_empty())
        .map(|a| AccountEntry { uuid: a.uuid.clone(), name: a.name.clone(), active: a.uuid == store.active })
        .collect()
}

/// Usuwa zapisane konto. Zwraca uuid nowego aktywnego konta (puste, gdy nie ma kont).
pub fn remove_account(uuid: &str) -> String {
    let mut store = load_store();
    store.accounts.retain(|a| a.uuid != uuid);
    if store.active == uuid || !store.accounts.iter().any(|a| a.uuid == store.active) {
        store.active = store.accounts.iter().find(|a| !a.uuid.is_empty()).map(|a| a.uuid.clone()).unwrap_or_default();
    }
    save_store(&store);
    store.active
}

/// Zapamietuje konto po udanym logowaniu i ustawia je jako aktywne.
fn remember(account: &Account, refresh_token: &str, used_token: Option<&str>) {
    let mut store = load_store();
    // konto ze starego formatu (bez uuid), z ktorego wlasnie sie zalogowano, zastepujemy pelnym wpisem
    store.accounts.retain(|a| !(a.uuid.is_empty() && Some(a.refresh_token.as_str()) == used_token));
    match store.accounts.iter_mut().find(|a| a.uuid == account.uuid) {
        Some(a) => {
            a.name = account.name.clone();
            a.refresh_token = refresh_token.to_string();
        }
        None => store.accounts.push(SavedAccount {
            uuid: account.uuid.clone(),
            name: account.name.clone(),
            refresh_token: refresh_token.to_string(),
        }),
    }
    store.active = account.uuid.clone();
    save_store(&store);
}

fn client_id() -> String {
    std::fs::read_to_string(root_dir().join("config.json"))
        .ok()
        .and_then(|s| serde_json::from_str::<Value>(&s).ok())
        .and_then(|v| v["msa_client_id"].as_str().map(str::to_string))
        .filter(|s| !s.trim().is_empty())
        .unwrap_or_else(|| MSA_CLIENT_ID.to_string())
}

fn refresh_token_for(target: &Target) -> Result<Option<String>, String> {
    let store = load_store();
    Ok(match target {
        Target::New => None,
        Target::Active => store
            .accounts
            .iter()
            .find(|a| a.uuid == store.active)
            .or(store.accounts.first())
            .map(|a| a.refresh_token.clone()),
        Target::Uuid(uuid) => Some(
            store
                .accounts
                .iter()
                .find(|a| &a.uuid == uuid)
                .map(|a| a.refresh_token.clone())
                .ok_or_else(|| tr!("This account is not saved", "To konto nie jest zapisane"))?,
        ),
    })
}

fn net_error(e: reqwest::Error) -> String {
    tr!("Connection error: {e}", "Błąd połączenia: {e}")
}

/// POST, ktory zwraca (status, json) takze dla bledow HTTP.
async fn post_form(client: &reqwest::Client, url: &str, form: &[(&str, &str)]) -> Result<(u16, Value), String> {
    let resp = client.post(url).form(form).send().await.map_err(net_error)?;
    let status = resp.status().as_u16();
    Ok((status, resp.json::<Value>().await.unwrap_or(Value::Null)))
}

async fn post_json(client: &reqwest::Client, url: &str, body: &Value) -> Result<(u16, Value), String> {
    let resp = client
        .post(url)
        .header("Accept", "application/json")
        .json(body)
        .send()
        .await
        .map_err(net_error)?;
    let status = resp.status().as_u16();
    Ok((status, resp.json::<Value>().await.unwrap_or(Value::Null)))
}

fn describe(v: &Value) -> String {
    v["error_description"]
        .as_str()
        .or_else(|| v["error"].as_str())
        .map(str::to_string)
        .unwrap_or_else(|| tr!("unknown error", "nieznany błąd"))
}

/// Czeka `secs` sekund, sprawdzajac co chwile, czy logowanie anulowano.
async fn wait(secs: u64, cancel: &AtomicBool) -> Result<(), String> {
    let end = Instant::now() + Duration::from_secs(secs);
    while Instant::now() < end {
        if cancel.load(Ordering::Relaxed) {
            return Err(tr!("Sign-in cancelled", "Logowanie anulowane"));
        }
        tokio::time::sleep(Duration::from_millis(250)).await;
    }
    Ok(())
}

async fn msa_token(
    app: &AppHandle,
    client: &reqwest::Client,
    cid: &str,
    cancel: &AtomicBool,
    refresh: Option<&str>,
) -> Result<Value, String> {
    if let Some(refresh) = refresh {
        let (status, tok) = post_form(
            client,
            &format!("{MSA}/token"),
            &[("client_id", cid), ("grant_type", "refresh_token"), ("refresh_token", refresh), ("scope", SCOPE)],
        )
        .await?;
        if status == 200 {
            return Ok(tok);
        }
    }
    let (status, dev) =
        post_form(client, &format!("{MSA}/devicecode"), &[("client_id", cid), ("scope", SCOPE)]).await?;
    if status != 200 {
        return Err(tr!("Microsoft rejected the app: {}", "Microsoft odrzucił aplikację: {}", describe(&dev)));
    }
    let device_code = dev["device_code"].as_str().ok_or_else(|| tr!("No device code in the response", "Brak kodu urządzenia w odpowiedzi"))?.to_string();
    let code = dev["user_code"].as_str().unwrap_or_default().to_string();
    let uri = dev["verification_uri"].as_str().unwrap_or("https://www.microsoft.com/link").to_string();
    let _ = app.emit("login-code", CodeEvent { code, uri: uri.clone() });
    if uri.starts_with("https://") {
        let _ = tauri_plugin_opener::open_url(uri, None::<&str>);
    }
    let deadline = Instant::now() + Duration::from_secs(dev["expires_in"].as_u64().unwrap_or(900));
    let mut interval = dev["interval"].as_u64().unwrap_or(5);
    while Instant::now() < deadline {
        wait(interval, cancel).await?;
        let (status, tok) = post_form(
            client,
            &format!("{MSA}/token"),
            &[
                ("client_id", cid),
                ("device_code", &device_code),
                ("grant_type", "urn:ietf:params:oauth:grant-type:device_code"),
            ],
        )
        .await?;
        if status == 200 {
            return Ok(tok);
        }
        match tok["error"].as_str() {
            Some("authorization_pending") => {}
            Some("slow_down") => interval += 5,
            _ => return Err(tr!("Sign-in failed: {}", "Logowanie przerwane: {}", describe(&tok))),
        }
    }
    Err(tr!("The sign-in code expired, try again", "Kod logowania wygasł, spróbuj ponownie"))
}

pub async fn login(app: &AppHandle, cancel: &AtomicBool, target: Target) -> Result<Account, String> {
    let client = reqwest::Client::builder()
        .user_agent(user_agent())
        .timeout(Duration::from_secs(30))
        .build()
        .map_err(|e| e.to_string())?;
    let cid = client_id();
    let used = refresh_token_for(&target)?;
    let tok = msa_token(app, &client, &cid, cancel, used.as_deref()).await?;
    let refresh = tok["refresh_token"].as_str().map(str::to_string).or_else(|| used.clone()).unwrap_or_default();
    let access = tok["access_token"].as_str().ok_or_else(|| tr!("Microsoft returned no token", "Microsoft nie zwrócił tokenu"))?;

    let (status, xbl) = post_json(
        &client,
        "https://user.auth.xboxlive.com/user/authenticate",
        &json!({
            "Properties": {"AuthMethod": "RPS", "SiteName": "user.auth.xboxlive.com", "RpsTicket": format!("d={access}")},
            "RelyingParty": "http://auth.xboxlive.com", "TokenType": "JWT"
        }),
    )
    .await?;
    if status != 200 {
        return Err(tr!("Xbox Live rejected the sign-in ({status})", "Xbox Live odrzucił logowanie ({status})"));
    }
    let uhs = xbl["DisplayClaims"]["xui"][0]["uhs"].as_str().ok_or_else(|| tr!("No Xbox Live data", "Brak danych Xbox Live"))?.to_string();
    let xbl_token = xbl["Token"].as_str().ok_or_else(|| tr!("No Xbox Live token", "Brak tokenu Xbox Live"))?.to_string();

    let (status, xsts) = post_json(
        &client,
        "https://xsts.auth.xboxlive.com/xsts/authorize",
        &json!({
            "Properties": {"SandboxId": "RETAIL", "UserTokens": [xbl_token]},
            "RelyingParty": "rp://api.minecraftservices.com/", "TokenType": "JWT"
        }),
    )
    .await?;
    if status != 200 {
        let reason = match xsts["XErr"].as_u64() {
            Some(2148916233) => tr!("this Microsoft account has no Xbox profile", "to konto Microsoft nie ma profilu Xbox"),
            Some(2148916235) => tr!("Xbox Live is not available in this country", "Xbox Live jest niedostępny w tym kraju"),
            Some(2148916238) => tr!("child account: it must be added to a Microsoft family", "konto dziecka: musi być dodane do rodziny Microsoft"),
            Some(code) => tr!("error {code}", "błąd {code}"),
            None => tr!("error {status}", "błąd {status}"),
        };
        return Err(format!("XSTS: {reason}"));
    }
    let xsts_token = xsts["Token"].as_str().ok_or_else(|| tr!("No XSTS token", "Brak tokenu XSTS"))?;

    let (status, mc) = post_json(
        &client,
        "https://api.minecraftservices.com/authentication/login_with_xbox",
        &json!({ "identityToken": format!("XBL3.0 x={uhs};{xsts_token}") }),
    )
    .await?;
    if status != 200 {
        let hint = if status == 403 { tr!(" The app is not yet approved by Mojang for the Minecraft API.", " Aplikacja nie ma jeszcze zgody Mojangu na API Minecrafta.") } else { String::new() };
        return Err(tr!("Minecraft Services rejected the sign-in ({status}).{hint}", "Minecraft Services odrzucił logowanie ({status}).{hint}"));
    }
    let mc_token = mc["access_token"].as_str().ok_or_else(|| tr!("No Minecraft token", "Brak tokenu Minecrafta"))?.to_string();

    let resp = client
        .get("https://api.minecraftservices.com/minecraft/profile")
        .bearer_auth(&mc_token)
        .send()
        .await
        .map_err(net_error)?;
    if resp.status().as_u16() == 404 {
        return Err(tr!("This account does not own Minecraft: Java Edition", "To konto nie ma kupionego Minecraft: Java Edition"));
    }
    let profile: Value = resp.error_for_status().map_err(|e| e.to_string())?.json().await.map_err(net_error)?;
    let account = Account {
        name: profile["name"].as_str().unwrap_or("?").to_string(),
        uuid: profile["id"].as_str().unwrap_or_default().to_string(),
        token: mc_token,
    };
    if !refresh.is_empty() && !account.uuid.is_empty() {
        remember(&account, &refresh, used.as_deref());
    }
    Ok(account)
}
