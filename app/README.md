# Zorza Client (Tauri)

Nowa wersja launchera: logika w Ruście, okno w Svelte. W budowie; działająca wersja w Pythonie jest w `../zorza_launcher.py`.
Obie wersje używają tego samego folderu danych (`%APPDATA%\.zorza` na Windowsie).

## Gotowe pliki

Każde wysłanie zmian w `app/` buduje launcher na GitHubie: zakładka **Actions → Zorza Client (Tauri)** → ostatnie uruchomienie → **Artifacts**.

## Wydanie nowej wersji z aktualizacją

Launcher przy starcie sprawdza najnowsze wydanie na GitHubie i proponuje aktualizację. Instaluje tylko pliki podpisane kluczem właściciela.

Raz, przed pierwszym wydaniem:

1. Utwórz klucz podpisu (w folderze `app`): `npx tauri signer generate -w <plik poza repozytorium>`.
2. Zawartość pliku `.pub` wpisz jako `plugins.updater.pubkey` w `src-tauri/tauri.conf.json`.
3. Na GitHubie dodaj sekrety `TAURI_SIGNING_PRIVATE_KEY` (zawartość pliku z kluczem) i `TAURI_SIGNING_PRIVATE_KEY_PASSWORD`.
4. Zrób kopię klucza i hasła. Bez nich zainstalowane launchery nie przyjmą już żadnej aktualizacji.

Przy każdej wersji:

1. Podnieś numer w `src-tauri/tauri.conf.json`, `src-tauri/Cargo.toml` i `package.json`, a na początku `src/changelog.json` dopisz zmiany po angielsku i polsku. Zobaczą je gracze w launcherze i na stronie wydania.
2. **Actions → Wydanie launchera → Run workflow**. Gdy zbudują się Windows, Linux i macOS, wydanie opublikuje się samo i gracze dostaną aktualizację, więc launcher przetestuj wcześniej.
3. Jeśli któryś system się nie zbuduje, zostaje niewidoczny szkic. Uruchom nieudane części ponownie (**Re-run failed jobs**).

Automatycznie aktualizują się: instalator Windows (`.exe`), AppImage i macOS. Przy pakiecie `.deb` może być potrzebne ręczne pobranie.

## Kompilacja u siebie (Windows)

1. Visual Studio Build Tools z „Desktop development with C++”.
2. Rust: https://rustup.rs
3. Node.js 20+.

```
cd app
npm install
npm run tauri dev     # okno z podglądem zmian na żywo
npm run tauri build   # instalator w src-tauri/target/release/bundle
```
