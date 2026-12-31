//! Skin gracza prosto od Mojangu, zapamietany na dysku, zeby byl widoczny takze bez internetu.

use base64::{engine::general_purpose::STANDARD, Engine};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::time::Duration;

use crate::{net, root_dir};

/// Zwykly Steve, gdy konto nie ma wlasnego skina.
const DEFAULT_SKIN: &str = "https://textures.minecraft.net/texture/31f477eb1a7beee631c2ca64d06f8f68fa93a3386d04452ab27f43acdf1b60cb";

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Skin {
    /// Obraz jako data:image/png;base64,...
    pub image: String,
    /// Model z cienszymi rekami (Alex).
    pub slim: bool,
}

/// Adres skina i rodzaj modelu z odpowiedzi Mojangu.
fn skin_url(profile: &Value) -> Option<(String, bool)> {
    let raw = profile["properties"].as_array()?.iter().find(|p| p["name"] == "textures")?["value"].as_str()?;
    let textures: Value = serde_json::from_slice(&STANDARD.decode(raw).ok()?).ok()?;
    let skin = &textures["textures"]["SKIN"];
    let hash = skin["url"].as_str()?.rsplit('/').next()?;
    if hash.is_empty() || !hash.chars().all(|c| c.is_ascii_hexdigit()) {
        return None;
    }
    Some((format!("https://textures.minecraft.net/texture/{hash}"), skin["metadata"]["model"] == "slim"))
}

async fn fetch(uuid: &str) -> Result<Skin, String> {
    let client = net::client()?;
    // uuid w wersji 3 to nick offline, ktorego Mojang nie zna
    let profile = if uuid.as_bytes().get(12) == Some(&b'3') {
        Value::Null
    } else {
        net::get_json(&client, &format!("https://sessionserver.mojang.com/session/minecraft/profile/{uuid}")).await?
    };
    let (url, slim) = skin_url(&profile).unwrap_or((DEFAULT_SKIN.into(), false));
    let answer = client.get(&url).send().await.and_then(|r| r.error_for_status()).map_err(|e| e.to_string())?;
    let png = answer.bytes().await.map_err(|e| e.to_string())?;
    if !png.starts_with(b"\x89PNG") || png.len() > 1 << 20 {
        return Err(tr!("The skin file is damaged", "Plik skina jest uszkodzony"));
    }
    Ok(Skin { image: format!("data:image/png;base64,{}", STANDARD.encode(&png)), slim })
}

#[tauri::command]
pub async fn player_skin(uuid: String) -> Result<Skin, String> {
    let uuid = uuid.replace('-', "").to_lowercase();
    if uuid.len() != 32 || !uuid.chars().all(|c| c.is_ascii_hexdigit()) {
        return Err(tr!("Invalid account", "Nieprawidłowe konto"));
    }
    let file = root_dir().join("cache").join("skins").join(format!("{uuid}.json"));
    let saved: Option<Skin> = std::fs::read(&file).ok().and_then(|d| serde_json::from_slice(&d).ok());
    let age = std::fs::metadata(&file).and_then(|m| m.modified()).ok().and_then(|t| t.elapsed().ok());
    // Mojang pozwala pytac o to samo konto mniej wiecej raz na minute
    if let (Some(skin), Some(age)) = (&saved, age) {
        if age < Duration::from_secs(120) {
            return Ok(skin.clone());
        }
    }
    match fetch(&uuid).await {
        Ok(skin) => {
            let _ = std::fs::create_dir_all(file.parent().unwrap_or(&file));
            let _ = std::fs::write(&file, serde_json::to_vec(&skin).unwrap_or_default());
            Ok(skin)
        }
        Err(e) => saved.ok_or(e),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn profile(textures: Value) -> Value {
        json!({"properties": [{"name": "textures", "value": STANDARD.encode(textures.to_string())}]})
    }

    #[test]
    fn reads_skin_address() {
        let p = profile(json!({"textures": {"SKIN": {"url": "http://textures.minecraft.net/texture/ab12", "metadata": {"model": "slim"}}}}));
        assert_eq!(skin_url(&p), Some(("https://textures.minecraft.net/texture/ab12".into(), true)));
        assert_eq!(skin_url(&profile(json!({"textures": {}}))), None);
        assert_eq!(skin_url(&profile(json!({"textures": {"SKIN": {"url": "http://zly.pl/a?b"}}}))), None);
    }

    #[test]
    #[ignore]
    fn live_skin() {
        let s = tauri::async_runtime::block_on(fetch("853c80ef3c3749fdaa49938b674adae6")).unwrap();
        assert!(s.image.len() > 500);
        assert!(tauri::async_runtime::block_on(async { net::client().unwrap().get(DEFAULT_SKIN).send().await.unwrap().status().is_success() }));
    }
}
