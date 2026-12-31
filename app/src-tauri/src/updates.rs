//! Aktualizacje launchera z wydan na GitHubie.
//! Podpis pobranego pliku sprawdza tauri-plugin-updater kluczem publicznym z tauri.conf.json.

use serde::{Deserialize, Serialize};
use std::sync::Mutex;
use std::time::Duration;
use tauri::{AppHandle, Emitter, Runtime, State};
use tauri_plugin_updater::{Update, UpdaterExt};

use crate::{root_dir, GameState};

#[derive(Default)]
pub struct UpdateState(Mutex<Option<Update>>);

#[derive(Serialize)]
pub struct UpdateInfo {
    version: String,
    notes: String,
}

#[tauri::command]
pub async fn check_update(app: AppHandle, state: State<'_, UpdateState>) -> Result<Option<UpdateInfo>, String> {
    let failed = |e: tauri_plugin_updater::Error| match e {
        // takze wtedy, gdy na GitHubie nie ma jeszcze zadnego wydania
        tauri_plugin_updater::Error::ReleaseNotFound => tr!("No published launcher version was found on GitHub.", "Nie znaleziono na GitHubie żadnej wydanej wersji launchera."),
        e => tr!("Could not check for updates: {e}", "Nie udało się sprawdzić aktualizacji: {e}"),
    };
    let updater = app.updater_builder().timeout(Duration::from_secs(20)).build().map_err(failed)?;
    let found = updater.check().await.map_err(failed)?;
    let info = found.as_ref().map(|u| UpdateInfo { version: u.version.clone(), notes: u.body.clone().unwrap_or_default() });
    *state.0.lock().unwrap() = found;
    Ok(info)
}

/// Pobiera, sprawdza podpis i instaluje. Na Windowsie launcher zamyka sam instalator, gdzie indziej restart robimy sami.
#[tauri::command]
pub async fn install_update(app: AppHandle, state: State<'_, UpdateState>, game_state: State<'_, GameState>) -> Result<(), String> {
    let update = state.0.lock().unwrap().clone().ok_or_else(|| tr!("Check for updates first", "Najpierw sprawdź aktualizacje"))?;
    {
        let mut busy = game_state.busy.lock().unwrap();
        if busy.is_some() {
            return Err(tr!("Close the game before updating.", "Zamknij grę przed aktualizacją."));
        }
        *busy = Some(String::new()); // do konca aktualizacji nie da sie uruchomic gry
    }
    let result = run_install(&app, &update).await;
    *game_state.busy.lock().unwrap() = None;
    result?;
    app.restart()
}

async fn run_install(app: &AppHandle, update: &Update) -> Result<(), String> {
    let bytes = download(app, update).await?;
    if cfg!(debug_assertions) {
        return Err(tr!("Update downloaded and verified; the development version does not install it.", "Aktualizacja pobrana i sprawdzona; wersja programistyczna jej nie instaluje."));
    }
    // na Windowsie program zaraz zniknie bez zadnego okna, wiec najpierw okno launchera mowi, co sie dzieje
    let _ = app.emit("update-installing", &update.version);
    note_start(&update.version);
    tokio::time::sleep(Duration::from_secs(4)).await;
    update.install(bytes).inspect_err(|_| note_clear()).map_err(|e| tr!("Could not install the update: {e}", "Nie udało się zainstalować aktualizacji: {e}"))
}

fn note_file() -> std::path::PathBuf {
    root_dir().join("update.json")
}

/// Zapamietuje, ze trwa instalacja, zeby po ponownym otwarciu powiedziec, czy sie udala.
fn note_start(version: &str) {
    let _ = std::fs::write(note_file(), serde_json::json!({ "version": version }).to_string());
}

fn note_clear() {
    let _ = std::fs::remove_file(note_file());
}

#[derive(Serialize, Deserialize, Debug, PartialEq)]
pub struct UpdateResult {
    version: String,
    #[serde(default)]
    ok: bool,
}

/// Wynik ostatniej aktualizacji; podawany tylko raz.
#[tauri::command]
pub fn update_result() -> Option<UpdateResult> {
    finished(env!("CARGO_PKG_VERSION"))
}

fn finished(current: &str) -> Option<UpdateResult> {
    let saved = std::fs::read(note_file()).ok()?;
    note_clear();
    let r: UpdateResult = serde_json::from_slice(&saved).ok()?;
    let ok = r.version.trim_start_matches('v') == current;
    Some(UpdateResult { ok, ..r })
}

/// Pobiera plik i sprawdza jego podpis. Okno dostaje procent w zdarzeniu "update-progress".
async fn download<R: Runtime>(app: &AppHandle<R>, update: &Update) -> Result<Vec<u8>, String> {
    let (mut done, mut shown) = (0u64, 0u64);
    update
        .download(
            |chunk, total| {
                done += chunk as u64;
                let percent = total.filter(|t| *t > 0).map_or(0, |t| done * 100 / t);
                if percent != shown {
                    shown = percent;
                    let _ = app.emit("update-progress", percent);
                }
            },
            || {},
        )
        .await
        .map_err(|e| tr!("Could not download the update: {e}", "Nie udało się pobrać aktualizacji: {e}"))
}

// na Windowsie program testowy bez manifestu nie wystartuje z oknem Tauri, wiec ten test biegnie na Linuksie (GitHub)
#[cfg(all(test, not(windows)))]
mod tests {
    use super::*;
    use std::io::{Read, Write};

    // jednorazowa para kluczy tylko do testow; SIG to podpis tekstu "nowa wersja"
    const PUBKEY: &str = "dW50cnVzdGVkIGNvbW1lbnQ6IG1pbmlzaWduIHB1YmxpYyBrZXk6IDAyNjJFRDlFOEZBM0M5M0UKUldRK3lhT1BudTFpQWtiS0x2T2pEYnZNbDNPNk9WdFdFSURxRnoxN29vcVZ1Vkw4Z0d6bmFxLzcK";
    const SIG: &str = "dW50cnVzdGVkIGNvbW1lbnQ6IHNpZ25hdHVyZSBmcm9tIHRhdXJpIHNlY3JldCBrZXkKUlVRK3lhT1BudTFpQW1wQU9VYWJIeXA1U2RUcHFIdVhkTWRwOTRtekgxTldPZUFoVHZyOTlnblNjYkRwckFUbWZXL0ZaOFd5ZXlwNWpieUpBOEhPQXJSUCtXa3pEa3FvMHdVPQp0cnVzdGVkIGNvbW1lbnQ6IHRpbWVzdGFtcDoxNzk4NzI3MzY3CWZpbGU6YS5iaW4KdFpxbGpsTFJ4T3M5RG1jVFpXUVY2VzZyOUVEM21jUXozYlJsY0s5MHE2N2YxL3NXTzFIbUI2cVJLaTAvQ2hGSTc1S2U3ZDJ1N2s2Rnp1dEx3VGVzQXc9PQo=";

    /// Udawany GitHub: latest.json i plik z podana trescia.
    fn server(version: &'static str, file: &'static str) -> String {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let base = format!("http://{}", listener.local_addr().unwrap());
        let url = base.clone();
        std::thread::spawn(move || {
            for mut c in listener.incoming().flatten() {
                let mut buf = [0u8; 4096];
                let n = c.read(&mut buf).unwrap_or(0);
                let body = if buf[..n].starts_with(b"GET /latest.json") {
                    let one = serde_json::json!({ "url": format!("{url}/plik"), "signature": SIG });
                    let keys = ["windows-x86_64", "linux-x86_64", "darwin-x86_64", "darwin-aarch64"];
                    let platforms: serde_json::Map<_, _> = keys.iter().map(|k| (k.to_string(), one.clone())).collect();
                    serde_json::json!({ "version": version, "notes": "opis", "platforms": platforms }).to_string()
                } else {
                    file.to_string()
                };
                let _ = write!(c, "HTTP/1.1 200 OK\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{body}", body.len());
            }
        });
        base
    }

    /// None = brak nowszej wersji, inaczej wynik pobrania.
    fn try_update(version: &'static str, file: &'static str) -> Option<Result<Vec<u8>, String>> {
        let mut ctx = tauri::test::mock_context(tauri::test::noop_assets());
        ctx.package_info_mut().version = "0.11.0".parse().unwrap();
        ctx.config_mut().plugins.0.insert(
            "updater".into(),
            serde_json::json!({ "pubkey": PUBKEY, "endpoints": [format!("{}/latest.json", server(version, file))], "dangerousInsecureTransportProtocol": true }),
        );
        let app = tauri::test::mock_builder().plugin(tauri_plugin_updater::Builder::new().build()).build(ctx).unwrap();
        tauri::async_runtime::block_on(async {
            let update = app.updater().unwrap().check().await.unwrap()?;
            Some(download(app.handle(), &update).await)
        })
    }

    #[test]
    fn only_newer_and_correctly_signed() {
        assert_eq!(try_update("0.12.0", "nowa wersja"), Some(Ok(b"nowa wersja".to_vec())));
        assert!(try_update("0.12.0", "podmieniony").unwrap().is_err());
        assert_eq!(try_update("0.11.0", "nowa wersja"), None);
        assert_eq!(try_update("0.10.0", "nowa wersja"), None);
    }
}

#[cfg(test)]
mod note_tests {
    use super::*;

    #[test]
    fn tells_the_result_once() {
        let _ = std::fs::create_dir_all(root_dir());
        note_clear();
        assert_eq!(finished("0.12.0"), None);
        note_start("0.12.0");
        assert_eq!(finished("0.12.0"), Some(UpdateResult { version: "0.12.0".into(), ok: true }));
        assert_eq!(finished("0.12.0"), None);
        note_start("0.12.0");
        assert!(!finished("0.11.2").unwrap().ok);
    }
}
