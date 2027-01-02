<script>
  import changelog from "./changelog.json";
  import { invoke } from "@tauri-apps/api/core";
  import { listen } from "@tauri-apps/api/event";
  import { onMount, untrack } from "svelte";
  import Downloader from "./Downloader.svelte";
  import Icon from "./lib/Icon.svelte";
  import Head from "./lib/Head.svelte";
  import Player from "./lib/Player.svelte";
  import VersionPicker from "./lib/VersionPicker.svelte";
  import { pluralMods } from "./lib/text.js";
  import { i18n, t } from "./lib/i18n.svelte.js";

  const LOADER_IDS = ["vanilla", "fabric", "quilt", "forge", "neoforge"];
  const LOADER_NAME = { vanilla: "Vanilla", fabric: "Fabric", quilt: "Quilt", forge: "Forge", neoforge: "NeoForge" };
  const loaderLabel = (id) => (id === "vanilla" ? t("Vanilla (no mods)", "Vanilla (bez modów)") : LOADER_NAME[id]);
  const PALETTE = ["#3ddc97", "#2bc4c9", "#8b5cf6", "#d16ba5", "#f2a65a", "#5b8def"];

  let info = $state(null);
  let status = $state({ text: "…", error: false });
  let progress = $state(0);
  let versions = $state([]); // { id, kind, date }
  let data = $state({ selected: "default", profiles: {} });
  let config = $state({ memory_mb: 4096, java_path: "", curseforge_api_key: "", curseforge_proxy: "", language: "en", check_updates: true });

  // gra
  let busyPid = $state(null); // profil, który się uruchamia
  let runningPid = $state(null); // profil, w którym działa gra
  let log = $state([]);
  let view = $state("home"); // "home" | "profiles" | "console" | "updates"

  // logowanie
  let account = $state(null);
  let accounts = $state([]); // zapisane konta: { uuid, name, active }
  let skins = $state({}); // uuid -> { image, slim, legacy }
  let addingAccount = $state(false);
  let loggingIn = $state(false);
  let loginCode = $state(null);
  let offline = $state({ name: "", active: false, allowed: false });
  let nick = $state(null); // okno z nickiem offline: { name, error }
  let menu = $state(null); // "account" | "folders" | null
  let playAfterLogin = $state(null);

  // dialogi
  let dialog = $state(null); // { kind: "add" | "edit" | "settings", form, error, tab }
  let downloader = $state(null); // { pid, kind }
  let modpackBusy = $state(false);
  let modCount = $state(0);
  let loaderVersions = $state({ key: "", list: [], loading: false, error: "" });
  let allLoaders = $state(false); // także wersje loadera, które nie pasują do wybranej gry
  let editMods = $state([]);
  let editPacks = $state([]);
  let editMsg = $state({ text: "", error: false });

  // aktualizacje launchera; phase: "" | "checking" | "none" | "downloading" | "error"
  const RELEASES = "https://github.com/RastamanPoland/zorza-client/releases/latest";
  let update = $state(null); // { version, notes }
  let updateCard = $state(false);
  let updated = $state(null); // wynik aktualizacji po ponownym otwarciu: { version, ok }
  let seenVersion = $state(localStorage.getItem("seen-version")); // ostatnia wersja, której zmiany gracz widział

  function openUpdates() {
    view = "updates";
    updateCard = false;
    updated = null;
    seenVersion = info?.version ?? seenVersion;
    if (seenVersion) localStorage.setItem("seen-version", seenVersion);
  }
  let updating = $state({ phase: "", percent: 0, error: "" });

  let selected = $derived(data.profiles[data.selected]);
  let entries = $derived(Object.entries(data.profiles));
  let busy = $derived(busyPid !== null || runningPid !== null);

  function setStatus(text, error = false) {
    status = { text, error };
    addLog((error ? t("ERROR: ", "BŁĄD: ") : "") + text);
  }

  function addLog(line) {
    log.push(line);
    if (log.length > 4000) log.splice(0, log.length - 4000);
  }

  function color(pid) {
    let sum = 0;
    for (const ch of pid) sum += ch.charCodeAt(0);
    return PALETTE[sum % PALETTE.length];
  }

  function versionLabel(p) {
    const v = p.game_version === "latest" ? t("latest", "najnowsza") : p.game_version === "latest-snapshot" ? t("latest preview", "najnowsza wstępna") : p.game_version;
    return p.loader && p.loader !== "vanilla" ? `${v} · ${LOADER_NAME[p.loader]}` : v;
  }

  function newId(name) {
    const base =
      name
        .toLowerCase()
        .normalize("NFD")
        .replace(/[̀-ͯ]/g, "")
        .replace(/ł/g, "l")
        .replace(/[^a-z0-9]+/g, "-")
        .replace(/^-+|-+$/g, "")
        .slice(0, 40) || "profil";
    let id = base;
    for (let n = 2; id === "default" || data.profiles[id]; n++) id = `${base}-${n}`;
    return id;
  }

  async function loadVersions() {
    versions = await invoke("list_versions").catch(() => versions);
  }

  async function loadSkin(uuid) {
    if (!uuid || skins[uuid]) return;
    try {
      const s = await invoke("player_skin", { uuid });
      const img = new Image();
      img.src = s.image;
      await img.decode();
      skins[uuid] = { ...s, legacy: img.naturalHeight < img.naturalWidth };
    } catch (e) {
      addLog(`${t("Could not load the skin", "Nie udało się wczytać skina")}: ${e}`);
    }
  }

  $effect(() => {
    for (const uuid of [account?.uuid, ...accounts.map((a) => a.uuid)]) untrack(() => loadSkin(uuid));
  });

  async function refreshModCount() {
    const p = data.profiles[data.selected];
    if (!p || p.loader === "vanilla") return (modCount = 0);
    modCount = (await invoke("installed_mods", { pid: data.selected }).catch(() => [])).length;
  }

  // lista wersji loadera dla formularza (dodawanie i edycja)
  $effect(() => {
    const f = dialog?.form;
    if (!f || !("loader_version" in f) || f.loader === "vanilla") return;
    const version = f.game_version || "latest";
    const key = f.loader + "@" + version;
    if (loaderVersions.key === key) return;
    loaderVersions = { key, list: [], loading: true, error: "" };
    invoke("loader_versions", { loader: f.loader, gameVersion: version })
      .then((list) => {
        if (loaderVersions.key === key) loaderVersions = { key, list, loading: false, error: "" };
      })
      .catch((e) => {
        if (loaderVersions.key === key) loaderVersions = { key, list: [], loading: false, error: String(e) };
      });
  });

  async function refreshEditLists() {
    if (dialog?.kind !== "edit") return;
    const pid = dialog.pid;
    editMods = await invoke("installed_mods", { pid }).catch(() => []);
    editPacks = await invoke("installed_packs", { pid }).catch(() => []);
    if (pid === data.selected) refreshModCount();
  }

  async function toggleMod(m) {
    try {
      const on = await invoke("toggle_mod", { pid: dialog.pid, file: m.file });
      editMsg = { text: `${on ? t("Enabled", "Włączono") : t("Disabled", "Wyłączono")}: ${m.title}`, error: false };
    } catch (e) {
      editMsg = { text: String(e), error: true };
    }
    refreshEditLists();
  }

  // Własne okienko zamiast systemowego: „await ask({...})” zwraca true po potwierdzeniu.
  let asking = $state.raw(null);
  function ask(q) {
    asking?.done(false);
    return new Promise((resolve) => {
      asking = { ...q, done: (yes) => { asking = null; resolve(yes); } };
    });
  }
  const openModal = (el) => el.showModal();

  async function removeMod(m) {
    if (!(await ask({ title: t("Remove this mod?", "Usunąć ten mod?"), text: m.title, yes: t("Remove", "Usuń"), danger: true }))) return;
    try {
      await invoke("remove_mod", { pid: dialog.pid, file: m.file });
      editMsg = { text: `${t("Removed", "Usunięto")}: ${m.title}`, error: false };
    } catch (e) {
      editMsg = { text: String(e), error: true };
    }
    refreshEditLists();
  }

  async function removePack(m) {
    if (!(await ask({ title: t("Remove this resource pack?", "Usunąć tę paczkę zasobów?"), text: m.title, yes: t("Remove", "Usuń"), danger: true }))) return;
    try {
      await invoke("remove_resourcepack", { pid: dialog.pid, file: m.file });
      editMsg = { text: `${t("Removed", "Usunięto")}: ${m.title}`, error: false };
    } catch (e) {
      editMsg = { text: String(e), error: true };
    }
    refreshEditLists();
  }

  function openDownloader(kind = "mod", pid = data.selected) {
    dialog = null;
    downloader = { pid, kind };
  }

  async function startModpack(hit) {
    if (modpackBusy) return setStatus(t("Another modpack is being installed.", "Inny modpack właśnie się instaluje."), true);
    const pid = newId(hit.title);
    modpackBusy = true;
    progress = 0;
    setStatus(t(`Installing modpack “${hit.title}”…`, `Instaluję modpack „${hit.title}”…`));
    try {
      const info = await invoke("install_modpack", { pid, hit });
      const name = (info.name || hit.title).slice(0, 40);
      const p = { name, game_version: info.game_version, loader: info.loader };
      if (info.loader_version) p.loader_version = info.loader_version;
      p.pack = { source: hit.source, id: String(hit.id), version: info.version || "" };
      data.profiles[pid] = p;
      data.selected = pid;
      await saveProfiles();
      const msg = t(
        `Installed modpack “${name}” as a new profile (${info.files} files)`,
        `Zainstalowano modpack „${name}” jako nowy profil (${info.files} plików)`,
      );
      setStatus(msg);
      const notes = [];
      if (info.missing) notes.push(t(`${info.missing} files of this modpack are no longer on CurseForge.`, `${info.missing} plików z tego modpacka nie ma już na CurseForge.`));
      if (info.blocked.length) {
        info.blocked.forEach((b) => addLog(`${t("Download manually", "Do pobrania ręcznie")}: ${b.name} (${b.file}) → ${b.folder} ${b.url}`));
        notes.push(
          t(
            "The authors of these files do not allow downloads through launchers. Download them from CurseForge and put them in the given profile folder (links are in the Console):\n",
            "Autorzy tych plików nie pozwalają pobierać ich przez launchery. Pobierz je ze strony CurseForge i wrzuć do podanego folderu profilu (linki są w Konsoli):\n",
          ) +
            info.blocked.slice(0, 15).map((b) => `• ${b.name} (${b.file}) → ${b.folder}`).join("\n"),
        );
      }
      if (notes.length) ask({ title: msg, text: notes.join("\n\n") });
    } catch (e) {
      setStatus(String(e), true);
    } finally {
      modpackBusy = false;
      progress = 0;
    }
  }

  async function saveProfiles() {
    try {
      await invoke("save_profiles", { data: $state.snapshot(data) });
    } catch (e) {
      setStatus(String(e), true);
    }
  }

  function select(pid) {
    if (data.selected !== pid) {
      data.selected = pid;
      saveProfiles();
      refreshModCount();
    }
  }

  // ------------------------------------------------------------- logowanie
  async function refreshAccounts() {
    accounts = await invoke("list_accounts").catch(() => []);
    offline = await invoke("offline_info").catch(() => offline);
  }

  function askNick() {
    menu = null;
    nick = { name: offline.name, error: "" };
  }

  async function playOffline(name) {
    try {
      account = await invoke("play_offline", { name });
      nick = null;
      setStatus(t(`Playing offline as ${account.name}`, `Grasz offline jako ${account.name}`));
    } catch (e) {
      if (nick) nick.error = String(e);
      else setStatus(String(e), true);
    }
    refreshAccounts();
  }

  // command: "login" (aktywne konto), "add_account" (nowe) albo "switch_account" (z uuid)
  async function login(command = "login", args = {}) {
    if (loggingIn) return;
    menu = null;
    loggingIn = true;
    addingAccount = command === "add_account";
    setStatus(t("Signing in…", "Logowanie…"));
    try {
      account = await invoke(command, args);
      setStatus(t(`Signed in as ${account.name}`, `Zalogowano jako ${account.name}`));
      if (playAfterLogin) {
        const pid = playAfterLogin;
        playAfterLogin = null;
        play(pid);
      }
    } catch (e) {
      playAfterLogin = null;
      setStatus(String(e), true);
    } finally {
      loggingIn = false;
      addingAccount = false;
      loginCode = null;
      refreshAccounts();
    }
  }

  function switchAccount(a) {
    if (a.uuid === account?.uuid) return (menu = null);
    login("switch_account", { uuid: a.uuid });
  }

  async function removeAccount(a) {
    if (!(await ask({
      title: t(`Remove the account ${a.name}?`, `Usunąć konto ${a.name}?`),
      text: t("It only disappears from the launcher. You can sign in again at any time.", "Zniknie tylko z launchera. Możesz zalogować się ponownie w każdej chwili."),
      yes: t("Remove", "Usuń"),
      danger: true,
    }))) return;
    await invoke("remove_account", { uuid: a.uuid });
    await refreshAccounts();
    if (account?.uuid === a.uuid || (account?.offline && !offline.allowed)) account = null;
    setStatus(t(`Removed account ${a.name}`, `Usunięto konto ${a.name}`));
    const next = accounts.find((x) => x.active);
    if (!account && next) login("switch_account", { uuid: next.uuid });
  }

  async function cancelLogin() {
    loginCode = null;
    await invoke("cancel_login");
  }

  async function logout() {
    menu = null;
    await invoke("logout");
    account = null;
    await refreshAccounts();
    setStatus(t("Signed out", "Wylogowano"));
  }

  function copyCode() {
    navigator.clipboard?.writeText(loginCode.code).catch(() => {});
  }

  // ------------------------------------------------------------------- gra
  const SIGNS = {
    login: () => t("looks for the launcher's saved sign-in", "szuka zapisanego logowania launchera"),
    decrypt: () => t("uses the Windows function that decrypts passwords", "używa funkcji Windows do odszyfrowywania haseł"),
    browser: () => t("looks for passwords saved in browsers or Discord", "szuka haseł zapisanych w przeglądarce lub na Discordzie"),
    webhook: () => t("can send messages to a Discord channel", "potrafi wysyłać wiadomości na kanał Discorda"),
    session: () => t("reads the token of your game session", "odczytuje token Twojej sesji gry"),
    runs: () => t("can start other programs", "potrafi uruchamiać inne programy"),
    downloads: () => t("can download and run more code", "potrafi pobrać i uruchomić dodatkowy kod"),
    program: () => t("has a Windows program inside", "ma w środku program dla Windows"),
    unreadable: () => t("could not be looked through", "nie dało się go przejrzeć"),
  };

  /** Ostrzega o nieznanych i podejrzanych modach. false = gracz zrezygnował z uruchomienia. */
  async function checkMods(pid) {
    setStatus(t("Checking mods…", "Sprawdzam mody…"));
    let found;
    try {
      found = await invoke("guard_mods", { pid });
    } catch (e) {
      return ask({ title: t("Could not check the mods", "Nie udało się sprawdzić modów"), text: String(e), yes: t("Play anyway", "Graj mimo to"), danger: true, icon: "alert" });
    }
    const list = found?.suspects ?? [];
    if (!list.length) return true;
    const serious = list.some((x) => x.signs.some((s) => ["login", "decrypt", "browser"].includes(s)));
    const answer = await ask({
      title: serious ? t("A mod may steal your account", "Któryś mod może ukraść Twoje konto") : t("Mods from an unknown source", "Mody z nieznanego źródła"),
      text: (serious
        ? t("Do not start the game with these files unless you are sure what they are.", "Nie uruchamiaj gry z tymi plikami, jeśli nie masz pewności, czym są.")
        : found.offline.length ? t("The launcher could not confirm where these files come from.", "Nie udało się potwierdzić, skąd pochodzą te pliki.")
        : t("These files are not on Modrinth or CurseForge. Play with them only if you trust the place they came from.", "Tych plików nie ma na Modrinth ani CurseForge. Graj z nimi tylko wtedy, gdy ufasz miejscu, z którego pochodzą."))
        + (found.offline.length ? " " + t(`Could not connect to: ${found.offline.join(", ")}, so a good mod may be listed here too.`, `Brak połączenia z: ${found.offline.join(", ")}, więc na liście może być też dobry mod.`) : ""),
      list: list.map((x) => ({
        name: x.file,
        bad: x.signs.some((s) => ["login", "decrypt", "browser"].includes(s)),
        notes: [...(x.unknown ? [found.offline.length ? t("source not confirmed", "źródło niepotwierdzone") : t("not on Modrinth or CurseForge", "nie ma go na Modrinth ani CurseForge")] : []), ...x.signs.map((s) => SIGNS[s]?.() ?? s)],
      })),
      other: t("Play without them", "Graj bez nich"),
      yes: t("I trust them, play", "Ufam im, graj"),
      danger: true,
      icon: "alert",
    });
    if (answer === "other") await invoke("guard_disable", { pid, files: list.map((x) => x.file) });
    else if (answer) await invoke("guard_trust", { sums: list.map((x) => x.sha1) });
    return !!answer;
  }

  async function play(pid = data.selected) {
    if (busy) return setStatus(t("The game is already running or starting.", "Gra już działa albo właśnie się uruchamia."), true);
    if (!account) {
      playAfterLogin = pid;
      return login();
    }
    busyPid = pid;
    progress = 0;
    try {
      if (!(await checkMods(pid))) {
        busyPid = null;
        return setStatus(t("The game was not started", "Gra nie została uruchomiona"));
      }
      await invoke("launch", { pid });
    } catch (e) {
      busyPid = null;
      progress = 0;
      setStatus(String(e), true);
    }
  }

  async function stop() {
    try {
      await invoke("stop_game");
      setStatus(t("Stopping the game…", "Zatrzymuję grę…"));
    } catch (e) {
      setStatus(String(e), true);
    }
  }

  // ---------------------------------------------------------------- profile
  function openAdd() {
    dialog = {
      kind: "add",
      error: "",
      form: { name: `${t("Profile", "Profil")} ${entries.length + 1}`, game_version: "latest", loader: "fabric", loader_version: "" },
    };
  }

  function openEdit(pid = data.selected, tab = "version") {
    const p = data.profiles[pid];
    editMsg = { text: "", error: false };
    dialog = {
      kind: "edit",
      pid,
      tab,
      error: "",
      form: {
        name: p.name,
        game_version: p.game_version,
        loader: p.loader || "fabric",
        loader_version: p.loader_version || "",
        memory_mb: p.memory_mb ? String(p.memory_mb) : "",
        jvm_args: p.jvm_args || "",
      },
    };
    refreshEditLists();
  }

  function openSettings() {
    dialog = {
      kind: "settings",
      error: "",
      form: {
        memory_mb: String(config.memory_mb ?? 4096),
        java_path: config.java_path || "",
        curseforge_api_key: config.curseforge_api_key || "",
        curseforge_proxy: config.curseforge_proxy || "",
        language: i18n.lang,
        check_updates: config.check_updates !== false,
      },
    };
  }

  function submitAdd() {
    const f = dialog.form;
    const name = f.name.trim().slice(0, 40);
    const version = f.game_version || "latest";
    if (!name) return (dialog.error = t("Enter a profile name.", "Podaj nazwę profilu."));
    const pid = newId(name);
    data.profiles[pid] = { name, game_version: version, loader: f.loader };
    if (f.loader !== "vanilla" && f.loader_version) data.profiles[pid].loader_version = f.loader_version;
    data.selected = pid;
    dialog = null;
    saveProfiles();
    setStatus(t(`Created profile “${name}”`, `Utworzono profil „${name}”`));
  }

  function submitEdit() {
    const f = dialog.form;
    const pid = dialog.pid;
    const name = f.name.trim().slice(0, 40);
    const version = f.game_version || "latest";
    if (busyPid === pid || runningPid === pid) return (dialog.error = t("Close the game before changing the profile.", "Zamknij grę przed zmianą profilu."));
    if (!name) return (dialog.error = t("The profile name cannot be empty.", "Nazwa profilu nie może być pusta."));
    const pin = f.loader_version.trim();
    if (pin && !/^[0-9A-Za-z.+_-]{1,60}$/.test(pin))
      return (dialog.error = t("The loader version may only contain letters, digits and . + _ -", "Wersja loadera może zawierać tylko litery, cyfry i znaki . + _ -"));
    let ram = null;
    if (f.memory_mb.trim()) {
      ram = Number(f.memory_mb.trim());
      if (!Number.isInteger(ram) || ram < 1024 || ram > 65536)
        return (dialog.error = t("RAM must be a number from 1024 to 65536, or empty.", "Pamięć RAM musi być liczbą 1024–65536 albo pusta."));
    }
    const p = { ...$state.snapshot(data.profiles[pid]), name, game_version: version, loader: f.loader };
    if (pin && f.loader !== "vanilla") p.loader_version = pin;
    else delete p.loader_version;
    if (ram) p.memory_mb = ram;
    else delete p.memory_mb;
    if (f.jvm_args.trim()) p.jvm_args = f.jvm_args.trim().slice(0, 500);
    else delete p.jvm_args;
    const old = data.profiles[pid];
    if (old.game_version !== version || (old.loader || "fabric") !== f.loader) return askChange(pid, p);
    data.profiles[pid] = p;
    dialog = null;
    saveProfiles();
    refreshModCount();
    setStatus(t(`Saved profile “${name}”`, `Zapisano profil „${name}”`));
  }

  // Zmiana wersji gry albo loadera: najpierw pokazujemy, co stanie się z modami i światami.
  async function askChange(pid, p) {
    const old = $state.snapshot(data.profiles[pid]);
    const order = (v) => (v === "latest" ? versions.findIndex((x) => x.kind === "release") : v === "latest-snapshot" ? 0 : versions.findIndex((x) => x.id === v));
    dialog = { kind: "change", pid, p, old, match: null, mods: 0, worlds: 0, backup: true, busy: "", report: null, error: "", older: order(p.game_version) > order(old.game_version) };
    const d = dialog;
    try {
      const mods = await invoke("installed_mods", { pid });
      d.mods = mods.filter((m) => m.enabled).length;
      d.worlds = (await invoke("list_worlds", { pid }).catch(() => [])).length;
      if (!mods.length && !d.worlds) return applyChange(false, false); // pusty profil, nie ma o co pytać
      d.match = mods.length && p.loader !== "vanilla" ? await invoke("match_mods", { pid, gameVersion: p.game_version, loader: p.loader }) : { ready: [], missing: [], unknown: [] };
    } catch (e) {
      d.error = String(e);
      d.match = { ready: [], missing: [], unknown: [] };
    }
  }

  async function applyChange(withMods, backup = dialog.backup) {
    const d = dialog;
    if (d?.busy) return;
    const { pid, p, old } = $state.snapshot(d);
    d.error = "";
    try {
      if (backup) {
        d.busy = t("Copying the profile…", "Kopiuję profil…");
        // kopia zostaje przy konkretnym numerze, żeby „najnowsza” nie zmieniła jej sama
        const number = { latest: versions.find((v) => v.kind === "release")?.id, "latest-snapshot": versions[0]?.id }[old.game_version] ?? old.game_version;
        const name = `${old.name.slice(0, 38 - number.length)} (${number})`;
        const dst = newId(name);
        await invoke("copy_profile", { src: pid, dst });
        data.profiles[dst] = { ...old, name, game_version: number };
        d.backup = false; // przy ponownej próbie nie rób drugiej kopii
      }
      data.profiles[pid] = p;
      d.busy = t("Saving…", "Zapisuję…");
      await invoke("save_profiles", { data: $state.snapshot(data) });
      if (withMods) {
        d.busy = t("Changing mods…", "Zmieniam mody…");
        d.report = await invoke("update_mods", { pid });
      }
      setStatus(t(`Saved profile “${p.name}”`, `Zapisano profil „${p.name}”`));
      if (!withMods) dialog = null;
    } catch (e) {
      d.error = String(e);
    } finally {
      d.busy = "";
      refreshModCount();
    }
  }

  // ------------------------------------------------- mody przyspieszające grę
  const SPEED_INFO = {
    Sodium: () => t("draws the world much faster", "dużo szybciej rysuje świat"),
    Embeddium: () => t("draws the world much faster", "dużo szybciej rysuje świat"),
    Lithium: () => t("speeds up the world and mobs", "przyspiesza działanie świata i mobów"),
    FerriteCore: () => t("uses less memory", "zmniejsza zużycie pamięci"),
    ImmediatelyFast: () => t("draws menus, text and mobs faster", "szybciej rysuje menu, napisy i moby"),
    "Entity Culling": () => t("skips what you cannot see", "nie rysuje tego, czego nie widać"),
    "Mod Menu": () => t("adds a list of mods to the game menu", "dodaje w menu gry listę modów"),
  };

  async function openSpeed(pid = data.selected) {
    const p = data.profiles[pid];
    const vanilla = p.loader === "vanilla";
    dialog = { kind: "speed", pid, vanilla, loader: vanilla ? "fabric" : p.loader || "fabric", plan: null, busy: "", report: null, error: "" };
    const d = dialog;
    try {
      d.plan = await invoke("speed_plan", { pid, loader: d.loader });
    } catch (e) {
      d.error = String(e);
    }
  }

  // Czysty profil zostaje bez zmian, mody trafiają do kopii z Fabric.
  async function fabricCopy(d) {
    if (!d.vanilla) return;
    d.busy = t("Copying the profile…", "Kopiuję profil…");
    const p = $state.snapshot(data.profiles[d.pid]);
    const name = `${p.name.slice(0, 31)} (Fabric)`;
    const dst = newId(name);
    await invoke("copy_profile", { src: d.pid, dst });
    delete p.loader_version;
    data.profiles[dst] = { ...p, name, loader: "fabric" };
    data.selected = dst;
    await invoke("save_profiles", { data: $state.snapshot(data) });
    d.pid = dst;
    d.vanilla = false; // przy ponownej próbie nie rób drugiej kopii
    d.copied = name;
  }

  // ------------------------------------------------- menu Zorzy w grze
  async function openIngame(pid = data.selected) {
    const p = data.profiles[pid];
    const vanilla = p.loader === "vanilla";
    dialog = { kind: "ingame", pid, vanilla, state: null, busy: "", done: "", error: "" };
    const d = dialog;
    try {
      d.state = await invoke("ingame_state", { pid, loader: vanilla ? "fabric" : p.loader || "fabric" });
    } catch (e) {
      d.error = String(e);
    }
  }

  async function setIngame(on) {
    const d = dialog;
    if (d.busy) return;
    if (busyPid === d.pid || runningPid === d.pid) return (d.error = t("Close the game first.", "Najpierw zamknij grę."));
    d.error = "";
    try {
      if (on) await fabricCopy(d);
      d.busy = on ? t("Installing…", "Instaluję…") : t("Removing…", "Usuwam…");
      await invoke("ingame_set", { pid: d.pid, on });
      d.done = on ? "on" : "off";
    } catch (e) {
      d.error = String(e);
    } finally {
      d.busy = "";
      refreshModCount();
    }
  }

  async function applySpeed() {
    const d = dialog;
    if (d.busy) return;
    if (busyPid === d.pid || runningPid === d.pid) return (d.error = t("Close the game first.", "Najpierw zamknij grę."));
    d.error = "";
    try {
      await fabricCopy(d);
      d.busy = t("Installing…", "Instaluję…");
      d.report = await invoke("install_many", { pid: d.pid, kind: "mod", hits: $state.snapshot(d.plan.add), world: null });
    } catch (e) {
      d.error = String(e);
    } finally {
      d.busy = "";
      refreshModCount();
    }
  }

  async function submitSettings() {
    const f = dialog.form;
    const ram = Number(f.memory_mb.trim());
    if (!Number.isInteger(ram) || ram < 1024 || ram > 65536)
      return (dialog.error = t("RAM must be a number from 1024 to 65536.", "Pamięć RAM musi być liczbą 1024–65536."));
    const update = {
      memory_mb: ram,
      java_path: f.java_path.trim(),
      curseforge_api_key: f.curseforge_api_key.trim(),
      curseforge_proxy: f.curseforge_proxy.trim(),
      language: f.language,
      check_updates: f.check_updates,
    };
    try {
      await invoke("save_config", { update });
      config = { ...config, ...update };
      i18n.lang = update.language;
      dialog = null;
      setStatus(t("Settings saved", "Zapisano ustawienia"));
    } catch (e) {
      dialog.error = String(e);
    }
  }

  async function copyProfile() {
    const pid = data.selected;
    if (busyPid === pid || runningPid === pid) return setStatus(t("Close the game before copying the profile.", "Zamknij grę przed kopiowaniem profilu."), true);
    const p = $state.snapshot(data.profiles[pid]);
    const name = `${p.name} (${t("copy", "kopia")})`.slice(0, 40);
    const dst = newId(name);
    setStatus(t(`Copying profile “${p.name}”…`, `Kopiuję profil „${p.name}”…`));
    try {
      await invoke("copy_profile", { src: pid, dst });
      data.profiles[dst] = { ...p, name };
      data.selected = dst;
      await saveProfiles();
      setStatus(t(`Copied the profile as “${name}”`, `Skopiowano profil jako „${name}”`));
    } catch (e) {
      setStatus(String(e), true);
    }
  }

  async function deleteProfile() {
    const pid = data.selected;
    if (pid === "default") return setStatus(t("The default profile cannot be removed.", "Profilu domyślnego nie można usunąć."), true);
    if (busyPid === pid || runningPid === pid) return setStatus(t("Close the game before removing the profile.", "Zamknij grę przed usunięciem profilu."), true);
    const name = data.profiles[pid].name;
    if (!(await ask({
      title: t(`Remove profile “${name}”?`, `Usunąć profil „${name}”?`),
      text: t("It only disappears from the list. Its files (worlds, mods) stay on disk.", "Zniknie tylko z listy. Jego pliki (światy, mody) zostaną na dysku."),
      yes: t("Remove", "Usuń"),
      danger: true,
    }))) return;
    delete data.profiles[pid];
    data.selected = data.profiles.default ? "default" : Object.keys(data.profiles)[0];
    saveProfiles();
    setStatus(t(`Removed profile “${name}” from the list. Its files stayed on disk.`, `Usunięto profil „${name}” z listy. Jego pliki zostały na dysku.`));
  }

  async function openFolder(pid, sub = null) {
    menu = null;
    try {
      await invoke("open_folder", { pid, sub });
    } catch (e) {
      setStatus(String(e), true);
    }
  }

  function onKey(e) {
    if (asking) return; // okienko samo obsługuje Escape i Enter
    if (e.key === "Escape") {
      if (dialog?.busy) return;
      if (nick) nick = null;
      else if (dialog) dialog = null;
      else if (menu) menu = null;
    } else if (e.key === "Enter" && dialog && !["change", "speed", "ingame"].includes(dialog.kind) && !(dialog.kind === "edit" && dialog.tab !== "version" && dialog.tab !== "settings")) {
      e.preventDefault();
      ({ add: submitAdd, edit: submitEdit, settings: submitSettings })[dialog.kind]();
    }
  }

  async function checkUpdate(quiet = false) {
    if (["checking", "downloading", "installing"].includes(updating.phase)) return;
    updating = { phase: "checking", percent: 0, error: "" };
    try {
      update = await invoke("check_update");
      updating.phase = update ? "" : "none";
      updateCard = !!update && view !== "updates";
      if (update && !quiet) dialog = null;
    } catch (e) {
      updating = { phase: quiet ? "" : "error", percent: 0, error: String(e) };
      if (quiet) addLog(String(e)); // np. brak internetu przy starcie
    }
  }

  async function installUpdate() {
    updating = { phase: "downloading", percent: 0, error: "" };
    try {
      await invoke("install_update"); // po sukcesie launcher sam się zamyka i uruchamia ponownie
    } catch (e) {
      updating = { phase: "error", percent: 0, error: String(e) };
    }
  }

  onMount(() => {
    const unlisteners = [
      listen("login-code", (e) => {
        loginCode = e.payload;
        copyCode();
      }),
      listen("status", (e) => setStatus(e.payload)),
      listen("progress", (e) => {
        const [done, total] = e.payload;
        progress = total ? done / total : 0;
      }),
      listen("update-installing", () => (updating.phase = "installing")),
      listen("update-progress", (e) => (updating.percent = e.payload)),
      listen("install-progress", (e) => {
        const [done, total, title] = e.payload;
        if (["change", "speed"].includes(dialog?.kind) && dialog.busy) dialog.busy = `${done + 1}/${total}: ${title}`;
      }),
      listen("game-log", (e) => addLog(e.payload)),
      listen("game-started", (e) => {
        runningPid = e.payload;
        busyPid = null;
        progress = 1;
        setStatus(t(`Game started (${data.profiles[e.payload]?.name ?? e.payload})`, `Gra uruchomiona (${data.profiles[e.payload]?.name ?? e.payload})`));
      }),
      listen("game-exit", (e) => {
        runningPid = null;
        busyPid = null;
        progress = 0;
        setStatus(t(`Game closed (code ${e.payload ?? "?"})`, `Gra zakończona (kod ${e.payload ?? "?"})`), e.payload !== 0 && e.payload !== null);
      }),
    ];
    (async () => {
      try {
        info = await invoke("app_info");
        config = await invoke("get_config");
        i18n.lang = config.language === "pl" ? "pl" : "en";
        data = await invoke("get_profiles");
        addLog(`${t("Launcher folder", "Folder launchera")}: ${info.data_dir}`);
        setStatus(t("Ready", "Gotowe"));
        refreshModCount();
        loadVersions();
        updated = await invoke("update_result").catch(() => null);
        if (config.check_updates !== false) checkUpdate(true);
        await refreshAccounts();
        if (offline.active && offline.allowed) playOffline(offline.name);
        else if (await invoke("has_saved_login")) login(); // ciche odświeżenie zapisanej sesji
      } catch (e) {
        setStatus(String(e), true);
      }
    })();
    return () => unlisteners.forEach((u) => u.then((fn) => fn()));
  });
</script>

{#if asking}
  {@const q = asking}
  <dialog class="ask" aria-labelledby="ask-title" use:openModal oncancel={(e) => { e.preventDefault(); q.done(false); }}>
    <div class="ask-head">
      <span class="ask-icon" class:bad={q.danger}><Icon name={q.icon ?? (q.danger ? "trash" : "box")} size={20} /></span>
      <h2 id="ask-title">{q.title}</h2>
    </div>
    <p>{q.text}</p>
    {#if q.list}
      <ul class="ask-list">
        {#each q.list as x}<li class:bad={x.bad}><b>{x.name}</b>{#each x.notes as n}<span>{n}</span>{/each}</li>{/each}
      </ul>
    {/if}
    <div class="row end">
      {#if q.yes}
        <button onclick={() => q.done(false)}>{t("Cancel", "Anuluj")}</button>
        <button class="ask-yes" onclick={() => q.done(true)}>{q.yes}</button>
        {#if q.other}<button class="primary" onclick={() => q.done("other")}>{q.other}</button>{/if}
      {:else}
        <button class="primary" onclick={() => q.done(true)}>{t("Got it", "Rozumiem")}</button>
      {/if}
    </div>
  </dialog>
{/if}

<svelte:window onkeydown={onKey} onclick={() => (menu = null)} />

<div class="app">
  <div class="sky" aria-hidden="true">
    <div class="stars"></div>
    <div class="ribbon r1"></div>
    <div class="ribbon r2"></div>
    <div class="ribbon r3"></div>
    <div class="vignette"></div>
  </div>

  <nav class="rail">
    <div class="brand" title="Zorza Client">Z</div>
    {#each [["home", "home", t("Home", "Start")], ["profiles", "grid", t("Profiles", "Profile")], ["console", "terminal", t("Console", "Konsola")]] as [id, icon, label]}
      <button class="nav" class:on={view === id} onclick={() => (view = id)} title={label}>
        <Icon name={icon} size={22} /><span>{label}</span>
      </button>
    {/each}
    <button class="nav" onclick={() => openDownloader()} title={t("Mods", "Mody")}>
      <Icon name="box" size={22} /><span>{t("Mods", "Mody")}</span>
    </button>
    <button class="nav" onclick={() => openDownloader("modpack")} title={t("Modpacks", "Modpacki")}>
      <Icon name="stack" size={22} /><span>{t("Modpacks", "Modpacki")}</span>
    </button>
    <div class="spacer"></div>
    <div class="menu-wrap">
      <button class="nav" onclick={(e) => { e.stopPropagation(); menu = menu === "folders" ? null : "folders"; }} title={t("Folders", "Foldery")}>
        <Icon name="folder" size={22} /><span>{t("Folders", "Foldery")}</span>
      </button>
      {#if menu === "folders"}
        <div class="menu side-menu">
          <button class="menu-item" onclick={() => openFolder("")}>{t("Launcher folder", "Folder launchera")}</button>
          <button class="menu-item" onclick={() => openFolder(data.selected)}>{t("Profile folder", "Folder profilu")}</button>
          <button class="menu-item" onclick={() => openFolder(data.selected, "mods")}>{t("Mods folder", "Folder mods")}</button>
        </div>
      {/if}
    </div>
    <button class="nav" class:on={view === "updates"} class:has-update={update} onclick={openUpdates} title={t("Updates", "Aktualizacje")}>
      <Icon name={update ? "download" : "news"} size={22} /><span>{t("Updates", "Aktualizacje")}</span>
      {#if update || (info && seenVersion !== info.version)}<i class="new-dot"></i>{/if}
    </button>
    <button class="nav" onclick={openSettings} title={t("Settings", "Ustawienia")}>
      <Icon name="settings" size={22} /><span>{t("Settings", "Ustawienia")}</span>
    </button>
  </nav>

  <div class="main">
    <header class="top">
      <div class="crumb">
        {view === "home" ? t("Home", "Start") : view === "profiles" ? t("Profiles", "Profile") : view === "updates" ? t("Updates", "Aktualizacje") : t("Console", "Konsola")}
      </div>
      <div class="spacer"></div>
      <div class="menu-wrap">
        <button
          class="account"
          onclick={(e) => {
            e.stopPropagation();
            menu = menu === "account" ? null : "account";
          }}
          disabled={loggingIn && !loginCode}
        >
          {#if account}
            <span class="avatar empty">
              {account.name[0]}
              {#if skins[account.uuid]}<Head skin={skins[account.uuid]} />{/if}
            </span>
          {:else}
            <span class="avatar empty"><Icon name="user" size={16} /></span>
          {/if}
          <span class="acc-name">
            {#if loggingIn}{t("Signing in…", "Logowanie…")}{:else if account}{account.name}{:else}{t("Sign in", "Zaloguj się")}{/if}
          </span>
          {#if account?.offline}<span class="tag-offline">offline</span>{/if}
          <Icon name="chevron" size={16} />
        </button>
        {#if menu === "account"}
          <div class="menu" onclick={(e) => e.stopPropagation()} role="presentation">
            {#if accounts.length}<div class="menu-item muted">{t("Accounts", "Konta")}</div>{/if}
            {#each accounts as a (a.uuid)}
              <div class="account-row">
                <button class="menu-item" class:current={a.uuid === account?.uuid} onclick={() => switchAccount(a)}>
                  <span class="avatar empty mini">
                    {a.name[0]}
                    {#if skins[a.uuid]}<Head skin={skins[a.uuid]} />{/if}
                  </span>
                  {a.name}
                </button>
                <button class="remove" title={t("Remove account", "Usuń konto")} onclick={() => removeAccount(a)}>✕</button>
              </div>
            {/each}
            {#if accounts.length}<div class="sep"></div>{/if}
            <button class="menu-item" onclick={() => login("add_account")}>＋ {accounts.length ? t("Add account", "Dodaj konto") : t("Sign in with Microsoft", "Zaloguj się kontem Microsoft")}</button>
            <button class="menu-item" class:current={account?.offline} onclick={askNick}>
              {account?.offline ? t("Change offline name", "Zmień nick offline") : t("Play offline with a name", "Graj offline z nickiem")}
            </button>
            {#if account}
              <button class="menu-item" onclick={logout}>{account.offline ? t("Stop playing offline", "Zakończ granie offline") : t("Sign out", "Wyloguj")} ({account.name})</button>
            {/if}
          </div>
        {/if}
      </div>
    </header>

    {#if view === "home"}
      <section class="home">
        {#if account && skins[account.uuid]}
          <div class="me">{#key account.uuid}<Player skin={skins[account.uuid]} paused={runningPid !== null} />{/key}</div>
        {/if}
        <div class="hero">
          <div class="eyebrow">MINECRAFT · JAVA EDITION</div>
          <h1 class="title">ZORZA</h1>
          <p class="tag">{t("Your Minecraft under the northern lights.", "Twój Minecraft pod zorzą polarną.")}</p>

          {#if selected}
            <div class="launch-area">
              <button class="launch" onclick={() => (runningPid === data.selected ? stop() : play())}
                disabled={busyPid !== null || (runningPid !== null && runningPid !== data.selected)}>
                <span class="launch-fill" style:width="{busyPid ? Math.round(progress * 100) : 0}%"></span>
                <span class="launch-label">
                  {#if busyPid}{t("LAUNCHING", "URUCHAMIANIE")} {Math.round(progress * 100)}%
                  {:else if runningPid === data.selected}<Icon name="stop" size={18} /> {t("STOP", "ZATRZYMAJ")}
                  {:else}<Icon name="play" size={20} /> {t("PLAY", "GRAJ")}{/if}
                </span>
              </button>
              <div class="menu-wrap">
                <button class="picker" onclick={(e) => { e.stopPropagation(); menu = menu === "picker" ? null : "picker"; }}>
                  <span class="dot" style:background={color(data.selected)}>{(selected.name[0] || "?").toUpperCase()}</span>
                  <span class="picker-text">
                    <b>{selected.name}</b>
                    <small>Minecraft {versionLabel(selected)}</small>
                  </span>
                  <Icon name="chevron" size={16} />
                </button>
                {#if menu === "picker"}
                  <div class="menu picker-menu">
                    {#each entries as [pid, p] (pid)}
                      <button class="menu-item" class:current={pid === data.selected} onclick={() => { select(pid); menu = null; }}>
                        <span class="dot small" style:background={color(pid)}>{(p.name[0] || "?").toUpperCase()}</span>
                        {p.name} <span class="muted">· {versionLabel(p)}</span>
                      </button>
                    {/each}
                    <div class="sep"></div>
                    <button class="menu-item" onclick={() => { menu = null; openAdd(); }}>＋ {t("Add profile", "Dodaj profil")}</button>
                  </div>
                {/if}
              </div>
            </div>
          {/if}
          <p class="hero-status" class:err={status.error}>{status.text}</p>
          {#if progress > 0 && !busy}
            <div class="bar hero-bar"><div class="fill" style:width="{Math.round(progress * 100)}%"></div></div>
          {/if}
        </div>

        <div class="quick">
          <button class="card" onclick={() => openDownloader()}>
            <Icon name="box" size={26} />
            <b>{t("Mods", "Mody")}</b>
            <small>{selected?.loader === "vanilla" ? t("no mod loader", "brak loadera") : pluralMods(modCount)}</small>
          </button>
          <button class="card" onclick={() => openDownloader("modpack")}>
            <Icon name="stack" size={26} />
            <b>{t("Modpacks", "Modpacki")}</b>
            <small>Modrinth · CurseForge</small>
          </button>
          <button class="card" onclick={() => openEdit()}>
            <Icon name="edit" size={26} />
            <b>{t("Edit profile", "Edytuj profil")}</b>
            <small>{t("version, loader, RAM", "wersja, loader, RAM")}</small>
          </button>
          <button class="card" onclick={() => openFolder(data.selected)}>
            <Icon name="folder" size={26} />
            <b>{t("Game folder", "Folder gry")}</b>
            <small>{t("worlds, screenshots", "światy, zrzuty ekranu")}</small>
          </button>
        </div>
      </section>
    {:else if view === "updates"}
      <section class="updates">
        {#if update}
          <article class="release fresh">
            <h2>{t("New version", "Nowa wersja")} {update.version}</h2>
            {#if update.notes}<p class="notes">{update.notes}</p>{/if}
            {@render updateActions(false)}
          </article>
        {:else}
          <div class="update-line">
            <button onclick={() => checkUpdate()} disabled={updating.phase === "checking"}>{t("Check for updates", "Sprawdź aktualizacje")}</button>
            <span class="muted small" class:error={updating.phase === "error"}>
              {#if updating.phase === "checking"}{t("Checking…", "Sprawdzam…")}
              {:else if updating.phase === "error"}{updating.error}
              {:else if updating.phase === "none"}{t("You have the latest version", "Masz najnowszą wersję")} ({info?.version})
              {:else}{t("Your version", "Twoja wersja")}: {info?.version}{/if}
            </span>
          </div>
        {/if}
        {#each changelog as c (c.version)}
          <article class="release">
            <h2>{c.version} <small>{c.date}</small>{#if c.version === info?.version}<span class="yours">{t("your version", "Twoja wersja")}</span>{/if}</h2>
            <ul>{#each c[i18n.lang] ?? c.en as line}<li>{line}</li>{/each}</ul>
          </article>
        {/each}
      </section>
    {:else if view === "profiles"}
      <section class="profiles">
        <div class="grid">
          {#each entries as [pid, p] (pid)}
            <button
              class="pcard"
              class:selected={pid === data.selected}
              onclick={() => select(pid)}
              ondblclick={() => play(pid)}
              oncontextmenu={(e) => { e.preventDefault(); select(pid); openEdit(pid); }}
            >
              <div class="pbanner" style:--c={color(pid)}>
                <span class="picon" style:background={color(pid)}>{(p.name[0] || "?").toUpperCase()}</span>
              </div>
              <div class="pname">{p.name}</div>
              <div class="psub" class:live={pid === busyPid || pid === runningPid}>
                {#if pid === runningPid}▶ {t("playing", "w grze")}{:else if pid === busyPid}{t("starting…", "uruchamianie…")}{:else}{versionLabel(p)}{/if}
              </div>
            </button>
          {/each}
          <button class="pcard add" onclick={openAdd}>
            <Icon name="plus" size={30} />
            <div class="pname">{t("Add profile", "Dodaj profil")}</div>
          </button>
        </div>

        {#if selected}
          <aside class="side">
            <div class="big-icon" style:background={color(data.selected)}>{(selected.name[0] || "?").toUpperCase()}</div>
            <div class="side-name">{selected.name}</div>
            <div class="muted">Minecraft {versionLabel(selected)}</div>
            <div class="muted">{selected.loader === "vanilla" ? t("no mods", "bez modów") : pluralMods(modCount)}</div>
            <button class="primary wide" onclick={() => play()} disabled={busy}>
              {#if busyPid}{t("Starting…", "Uruchamianie…")}{:else if runningPid}{t("Playing", "W grze")}{:else}{t("Play", "Graj")}{/if}
            </button>
            <button class="danger full center" onclick={stop} disabled={runningPid !== data.selected}>{t("Stop", "Zatrzymaj")}</button>
            <div class="gap"></div>
            <button class="full" onclick={() => openEdit()}><Icon name="edit" size={16} /> {t("Edit profile…", "Edytuj profil…")}</button>
            <button class="full" onclick={() => openDownloader()}><Icon name="box" size={16} /> {t("Get mods and packs…", "Pobierz mody i paczki…")}</button>
            <button class="full" onclick={() => openSpeed()}><Icon name="bolt" size={16} /> {t("Speed up the game…", "Przyspiesz grę…")}</button>
            <button class="full" onclick={() => openIngame()}><Icon name="shift" size={16} /> {t("In-game menu…", "Menu w grze…")}</button>
            <button class="full" onclick={() => openFolder(data.selected)}><Icon name="folder" size={16} /> {t("Profile folder", "Folder profilu")}</button>
            <button class="full" onclick={copyProfile}><Icon name="copy" size={16} /> {t("Copy profile", "Kopiuj profil")}</button>
            <button
              class="danger full"
              onclick={deleteProfile}
              disabled={data.selected === "default" || busyPid === data.selected || runningPid === data.selected}
            ><Icon name="trash" size={16} /> {t("Remove profile", "Usuń profil")}</button>
          </aside>
        {/if}
      </section>
    {:else}
      <section class="console">
        <div class="console-bar">
          <button onclick={() => navigator.clipboard?.writeText(log.join("\n"))}>{t("Copy all", "Kopiuj wszystko")}</button>
          <button onclick={() => (log = [])}>{t("Clear", "Wyczyść")}</button>
        </div>
        <pre>{log.slice(-800).join("\n")}</pre>
      </section>
    {/if}

    {#if view !== "home"}
      <footer class="status">
        <span class="status-text" class:err={status.error}>{status.text}</span>
        <div class="bar"><div class="fill" style:width="{Math.round(progress * 100)}%"></div></div>
      </footer>
    {/if}
  </div>
</div>

{#if nick}
  <div class="overlay">
    <form class="dialog" onsubmit={(e) => { e.preventDefault(); if (offline.allowed) playOffline(nick.name); }}>
      <h2>{t("Play offline", "Graj offline")}</h2>
      {#if offline.allowed}
        <!-- svelte-ignore a11y_autofocus -->
        <label>{t("Name in the game", "Nick w grze")}<input bind:value={nick.name} maxlength="16" autofocus spellcheck="false" autocomplete="off" /></label>
        <p class="muted small">
          {t(
            "Works in your own worlds and on servers without account checking. Other servers need a Microsoft account. A new name means a new character: in existing worlds the inventory may be empty.",
            "Działa w Twoich światach i na serwerach bez sprawdzania kont. Pozostałe serwery wymagają konta Microsoft. Nowy nick to nowa postać: w istniejących światach ekwipunek może być pusty.",
          )}
        </p>
      {:else}
        <p>
          {t(
            "Sign in once with an account that owns Minecraft. After that you can play offline under any name, also without internet.",
            "Zaloguj się raz kontem, które ma kupionego Minecrafta. Potem możesz grać offline z dowolnym nickiem, także bez internetu.",
          )}
        </p>
      {/if}
      {#if nick.error}<p class="nick-err">{nick.error}</p>{/if}
      <div class="row">
        {#if offline.allowed}
          <button class="primary" type="submit" disabled={!nick.name.trim()}>{t("Use this name", "Użyj tego nicku")}</button>
        {:else}
          <button class="primary" type="button" onclick={() => { nick = null; login("add_account"); }}>{t("Sign in", "Zaloguj się")}</button>
        {/if}
        <button type="button" onclick={() => (nick = null)}>{t("Cancel", "Anuluj")}</button>
      </div>
    </form>
  </div>
{/if}

{#if loginCode}
  <div class="overlay">
    <div class="dialog center">
      <h2>{t("Sign in with Microsoft", "Zaloguj się kontem Microsoft")}</h2>
      <p class="muted">{t("Go to", "Wejdź na")} {loginCode.uri} {t("and enter the code:", "i wpisz kod:")}</p>
      <div class="code">{loginCode.code}</div>
      <p class="muted small">{t("The code is already on your clipboard. This window closes by itself after you sign in.", "Kod jest już w schowku. Okno zamknie się samo po zalogowaniu.")}</p>
      {#if addingAccount}
        <p class="muted small">
          {t(
            "Adding another account: on the Microsoft page sign in with that account. If the page signs you in automatically, choose “Use another account”.",
            "Dodajesz kolejne konto: na stronie Microsoftu zaloguj się tym kontem. Jeśli strona zaloguje Cię automatycznie, wybierz „Użyj innego konta”.",
          )}
        </p>
      {/if}
      <div class="row">
        <button class="primary" onclick={() => invoke("open_url", { url: loginCode.uri })}>{t("Open page", "Otwórz stronę")}</button>
        <button onclick={copyCode}>{t("Copy code", "Kopiuj kod")}</button>
        <button onclick={cancelLogin}>{t("Cancel", "Anuluj")}</button>
      </div>
    </div>
  </div>
{/if}

{#if updating.phase === "installing"}
  <div class="installing" role="alert">
    <div class="brand">Z</div>
    <h2>{t("Installing version", "Instaluję wersję")} {update?.version}</h2>
    <p>{t("The launcher will now close and open again by itself.", "Launcher zaraz się zamknie i sam otworzy ponownie.")}</p>
    <p class="muted">{t("This is normal and usually takes under a minute. Please don't open it yourself.", "To normalne i trwa zwykle poniżej minuty. Nie otwieraj go w tym czasie samodzielnie.")}</p>
    <div class="bar"><div class="fill moving"></div></div>
  </div>
{/if}

{#if updated && view !== "updates"}
  <div class="update-card" role="status">
    {#if updated.ok}
      <strong>✓ {t("Launcher updated to", "Launcher zaktualizowany do")} {updated.version}</strong>
      <div class="row end">
        <button onclick={openUpdates}>{t("What's new", "Co nowego")}</button>
        <button class="primary" onclick={() => (updated = null)}>OK</button>
      </div>
    {:else}
      <strong>{t("The update was not installed", "Aktualizacja się nie zainstalowała")}</strong>
      <p class="muted small">
        {t(
          `You still have version ${info?.version}. Your profiles and worlds are safe. Try again or download ${updated.version} from the website.`,
          `Nadal masz wersję ${info?.version}. Twoje profile i światy są bezpieczne. Spróbuj ponownie albo pobierz ${updated.version} ze strony.`,
        )}
      </p>
      <div class="row end">
        <button onclick={() => (updated = null)}>{t("Close", "Zamknij")}</button>
        <button class="primary" onclick={() => invoke("open_url", { url: RELEASES })}>{t("Download page", "Strona pobierania")}</button>
      </div>
    {/if}
  </div>
{:else if update && updateCard && view !== "updates"}
  <div class="update-card" role="status">
    <strong>{t("New launcher version", "Nowa wersja launchera")}: {update.version}</strong>
    {@render updateActions(true)}
  </div>
{/if}

{#if downloader}
  <Downloader
    pid={downloader.pid}
    profile={data.profiles[downloader.pid]}
    initialKind={downloader.kind}
    onclose={() => { downloader = null; refreshModCount(); }}
    onchanged={refreshModCount}
    onModpack={startModpack}
  />
{/if}

{#snippet updateActions(card)}
  {#if updating.phase === "downloading"}
    <div class="bar"><div class="fill" style:width="{updating.percent}%"></div></div>
    <p class="muted small">{t("Downloading…", "Pobieram…")} {updating.percent}% · {t("the launcher will close and open again by itself", "launcher sam się zamknie i otworzy ponownie")}</p>
  {:else}
    {#if updating.phase === "error"}<p class="error small">{updating.error}</p>{/if}
    {#if busy || modpackBusy}<p class="muted small">{t("Close the game or wait for the installation to finish.", "Zamknij grę albo poczekaj na koniec instalacji.")}</p>{/if}
    <div class="row end">
      {#if card}
        <button onclick={() => (updateCard = false)}>{t("Later", "Później")}</button>
        <button onclick={openUpdates}>{t("What's new", "Co nowego")}</button>
      {/if}
      {#if updating.phase === "error"}<button onclick={() => invoke("open_url", { url: RELEASES })}>{t("Download page", "Strona pobierania")}</button>{/if}
      <button class="primary" onclick={installUpdate} disabled={busy || modpackBusy}>{t("Update", "Aktualizuj")}</button>
    </div>
  {/if}
{/snippet}

{#snippet loaderPicker()}
  {@const f = dialog.form}
  {@const shown = loaderVersions.list.filter((l) => allLoaders || l.fits)}
  <label>{t("Loader version", "Wersja loadera")}
    <select bind:value={f.loader_version} disabled={f.loader === "vanilla"}>
      <option value="">{f.loader === "vanilla" ? "—" : t("Latest (recommended)", "Najnowsza (zalecana)")}</option>
      {#if f.loader_version && !shown.some((l) => l.version === f.loader_version)}
        <option value={f.loader_version}>{f.loader_version}</option>
      {/if}
      {#each shown as l (l.version)}
        <option value={l.version}>{l.version}{l.stable ? "" : t(" (beta)", " (testowa)")}</option>
      {/each}
    </select>
  </label>
  {#if f.loader !== "vanilla"}
    <p class="muted small">
      {#if loaderVersions.loading}{t("Loading versions…", "Wczytuję listę wersji…")}
      {:else if loaderVersions.error}{loaderVersions.error}
      {:else if !loaderVersions.list.length}{t("This loader has no versions for this game version.", "Brak wersji tego loadera dla tej wersji gry.")}
      {:else}{t("Versions for this Minecraft", "Wersje dla tego Minecrafta")}: {loaderVersions.list.filter((l) => l.fits).length}{/if}
    </p>
    {#if loaderVersions.list.some((l) => !l.fits)}
      <label class="check"><input type="checkbox" bind:checked={allLoaders} /> {t("Show all, including old and test ones", "Pokaż wszystkie, także stare i testowe")} ({loaderVersions.list.length})</label>
    {/if}
  {/if}
{/snippet}

{#if dialog}
  <div class="overlay">
    <div class="dialog">
      {#if dialog.kind === "add"}
        <h2>{t("New profile", "Nowy profil")}</h2>
        <label>{t("Name", "Nazwa")} <input bind:value={dialog.form.name} maxlength="40" /></label>
        <div class="lab">{t("Game version", "Wersja gry")} <VersionPicker bind:value={dialog.form.game_version} {versions} onload={loadVersions} onchange={() => (dialog.form.loader_version = "")} /></div>
        <label>{t("Mod loader", "Loader modów")}
          <select bind:value={dialog.form.loader} onchange={() => (dialog.form.loader_version = "")}>
            {#each LOADER_IDS as id}<option value={id}>{loaderLabel(id)}</option>{/each}
          </select>
        </label>
        {@render loaderPicker()}
      {:else if dialog.kind === "edit"}
        <h2>{t("Profile", "Profil")} – {data.profiles[dialog.pid]?.name}</h2>
        <div class="tabs">
          {#each [["version", t("Version", "Wersja")], ["mods", t("Mods", "Mody")], ["packs", t("Resource packs", "Paczki zasobów")], ["settings", t("Settings", "Ustawienia")]] as [tab, label]}
            <button class:on={dialog.tab === tab} onclick={() => { dialog.tab = tab; editMsg = { text: "", error: false }; refreshEditLists(); }}>{label}</button>
          {/each}
        </div>
        {#if dialog.tab === "version"}
          <label>{t("Name", "Nazwa")} <input bind:value={dialog.form.name} maxlength="40" /></label>
          <div class="lab">{t("Game version", "Wersja gry")} <VersionPicker bind:value={dialog.form.game_version} {versions} onload={loadVersions} onchange={() => (dialog.form.loader_version = "")} /></div>
          <label>{t("Mod loader", "Loader modów")}
            <select bind:value={dialog.form.loader} onchange={() => (dialog.form.loader_version = "")}>
              {#each LOADER_IDS as id}<option value={id}>{loaderLabel(id)}</option>{/each}
            </select>
          </label>
          {@render loaderPicker()}
          {#if dialog.form.loader === "forge" || dialog.form.loader === "neoforge"}
            <p class="muted small">{t("Forge and NeoForge install on the first launch (a few minutes).", "Forge i NeoForge instalują się przy pierwszym uruchomieniu (kilka minut).")}</p>
          {/if}
        {:else if dialog.tab === "settings"}
          <label>{t(`RAM in MB (empty = ${config.memory_mb} from Settings)`, `Pamięć RAM w MB (puste = ${config.memory_mb} z ustawień)`)}
            <input bind:value={dialog.form.memory_mb} inputmode="numeric" />
          </label>
          <label>{t("Extra JVM arguments", "Dodatkowe argumenty JVM")} <input bind:value={dialog.form.jvm_args} /></label>
        {:else if dialog.tab === "mods"}
          <div class="list-bar">
            <button class="primary" onclick={() => openDownloader("mod", dialog.pid)}>{t("Get mods…", "Pobierz mody…")}</button>
            <button onclick={() => openSpeed(dialog.pid)}>{t("Speed up the game…", "Przyspiesz grę…")}</button>
            <button onclick={() => openFolder(dialog.pid, "mods")}>{t("Mods folder", "Folder mods")}</button>
          </div>
          {#if data.profiles[dialog.pid]?.loader === "vanilla"}
            <p class="error">{t("This profile has no mod loader, so mods will not load.", "Ten profil nie ma loadera modów, więc mody nie zostaną wczytane.")}</p>
          {/if}
          <div class="list">
            {#each editMods as m (m.file)}
              <div class="item">
                <input type="checkbox" checked={m.enabled} onchange={() => toggleMod(m)} title={t("Enable / disable", "Włącz / wyłącz")} />
                <span class="item-title" class:off={!m.enabled}>{m.title}</span>
                <span class="muted">{m.source === "manual" ? t("manual", "ręcznie") : m.source}</span>
                <button class="danger small-btn" onclick={() => removeMod(m)}>{t("Remove", "Usuń")}</button>
              </div>
            {:else}
              <p class="muted">{t("No mods.", "Brak modów.")}</p>
            {/each}
          </div>
        {:else}
          <div class="list-bar">
            <button class="primary" onclick={() => openDownloader("resourcepack", dialog.pid)}>{t("Get resource packs…", "Pobierz paczki zasobów…")}</button>
            <button onclick={() => openFolder(dialog.pid, "resourcepacks")}>{t("Folder", "Folder")}</button>
          </div>
          <div class="list">
            {#each editPacks as m (m.file)}
              <div class="item">
                <span class="item-title">{m.title}</span>
                <span class="muted">{m.source === "manual" ? t("manual", "ręcznie") : m.source}</span>
                <button class="danger small-btn" onclick={() => removePack(m)}>{t("Remove", "Usuń")}</button>
              </div>
            {:else}
              <p class="muted">{t("No resource packs. Enable them in game: Options → Resource Packs.", "Brak paczek zasobów. Włączysz je w grze: Opcje → Paczki zasobów.")}</p>
            {/each}
          </div>
        {/if}
        {#if editMsg.text}<p class="small" class:error={editMsg.error} class:okmsg={!editMsg.error}>{editMsg.text}</p>{/if}
      {:else if dialog.kind === "change"}
        <h2>{t("Version change", "Zmiana wersji")}</h2>
        <p>{versionLabel(dialog.old)} <span class="muted">→</span> <b>{versionLabel(dialog.p)}</b></p>
        {#if dialog.report}
          {@const rep = dialog.report}
          <div class="change">
            {#if rep.installed.length}<p class="okmsg">{t("Changed", "Zmieniono")}: {rep.installed.join(", ")}</p>{/if}
            {#if rep.dependencies.length}<p class="okmsg">{t("Also added, because they are required", "Dodano też, bo są wymagane")}: {rep.dependencies.join(", ")}</p>{/if}
            {#if rep.disabled.length}<p>{t("Disabled, no version yet", "Wyłączono, brak wersji")}: {rep.disabled.join(", ")}</p>{/if}
            {#each rep.failed as f}<p class="error"><b>{f.title}</b>: {f.error}</p>{/each}
            {#if rep.problems.length}<p class="error">{t("Some mods may still cause trouble. Open Mods → Installed → Check mods.", "Niektóre mody mogą nadal sprawiać kłopoty. Otwórz Mody → Zainstalowane → Sprawdź mody.")} ({[...new Set(rep.problems.map((x) => x.title))].join(", ")})</p>{/if}
          </div>
        {:else if !dialog.match}
          <p class="muted">{t("Checking which mods have a matching version…", "Sprawdzam, które mody mają pasującą wersję…")}</p>
        {:else}
          <div class="change">
            {#if dialog.match.ready.length}<p class="okmsg">{t("Will get a matching version", "Dostaną pasującą wersję")} ({dialog.match.ready.length}): {dialog.match.ready.join(", ")}</p>{/if}
            {#if dialog.match.missing.length}<p>{t("Have none and will be disabled", "Nie mają jej i zostaną wyłączone")} ({dialog.match.missing.length}): {dialog.match.missing.join(", ")}</p>{/if}
            {#if dialog.match.unknown.length}<p class="muted">{t("Unknown files, check them yourself", "Nieznane pliki, sprawdź je samodzielnie")}: {dialog.match.unknown.join(", ")}</p>{/if}
            {#if dialog.mods && dialog.p.loader === "vanilla"}<p>{t("Without a mod loader the mods will not load. Their files stay.", "Bez loadera mody się nie wczytają. Ich pliki zostaną.")}</p>{/if}
            {#if dialog.worlds}
              <p class:error={dialog.older}>{dialog.older
                ? t("This is an older version. Worlds opened in a newer one may be damaged or not open at all.", "To starsza wersja. Światy otwierane w nowszej mogą się uszkodzić albo nie otworzyć.")
                : t("After opening a world in the new version you cannot safely go back.", "Po otwarciu świata w nowej wersji nie da się bezpiecznie wrócić do starej.")}</p>
            {/if}
          </div>
          <label class="check"><input type="checkbox" bind:checked={dialog.backup} disabled={!!dialog.busy} /> {t("Copy the profile first (worlds and mods)", "Najpierw zrób kopię profilu (światy i mody)")}</label>
        {/if}
        {#if dialog.busy}<p class="muted">{dialog.busy}</p>{/if}
      {:else if dialog.kind === "ingame"}
        <h2>{t("In-game menu", "Menu w grze")}</h2>
        <p>{data.profiles[dialog.pid]?.name} <span class="muted">· {versionLabel(data.profiles[dialog.pid])}</span></p>
        <div class="change">
          {#if dialog.done === "on"}
            {#if dialog.copied}<p>{t("Created the profile", "Utworzono profil")} „{dialog.copied}”. {t("The original one is unchanged.", "Oryginalny pozostał bez zmian.")}</p>{/if}
            <p class="okmsg">✓ {t("Ready. Start the game, enter a world and press Right Shift.", "Gotowe. Uruchom grę, wejdź do świata i wciśnij prawy Shift.")}</p>
          {:else if dialog.done === "off"}
            <p class="okmsg">✓ {t("Removed from this profile.", "Usunięto z tego profilu.")}</p>
          {:else}
            <p>{t("Press Right Shift in the game to open the Zorza menu. Every add-on can be turned on, moved and restyled.", "Prawy Shift otwiera w grze menu Zorzy. Każdy dodatek można włączyć, przesunąć i zmienić jego wygląd.")}</p>
            <p class="muted">{t("FPS, ping, coordinates, keys, armor, server logo, waypoints, freelook, zoom, hitboxes, your own crosshair and more: 41 add-ons in total. It also gives the game a new main menu, which you can turn off under Look.", "FPS, ping, współrzędne, klawisze, zbroja, logo serwera, waypointy, freelook, przybliżenie, hitboxy, własny celownik i inne: razem 41 dodatków. Dodaje też nowe menu główne gry, które wyłączysz w zakładce Wygląd.")}</p>
            {#if dialog.state?.installed}<p class="okmsg">✓ {t("This profile already has it.", "Ten profil już je ma.")}</p>{/if}
            {#if dialog.state && !dialog.state.fits}<p class="error">{t("For now it works on Minecraft 26.4.1 with Fabric, so it does not fit this profile.", "Na razie działa na Minecrafcie 26.4.1 z Fabric, więc do tego profilu nie pasuje.")}</p>
            {:else if dialog.state && dialog.vanilla}<p>{t("Mods need Fabric, so the launcher will make a copy of this profile with its worlds. The original stays unchanged.", "Mody wymagają Fabric, więc launcher zrobi kopię tego profilu razem ze światami. Oryginał pozostanie bez zmian.")}</p>{/if}
          {/if}
        </div>
        {#if dialog.busy}<p class="muted">{dialog.busy}</p>{/if}
      {:else if dialog.kind === "speed"}
        <h2>{t("Speed up the game", "Przyspiesz grę")}</h2>
        <p>{data.profiles[dialog.pid]?.name} <span class="muted">· {versionLabel(data.profiles[dialog.pid])}</span></p>
        {#if dialog.report}
          {@const rep = dialog.report}
          <div class="change">
            {#if dialog.copied}<p>{t("Created the profile", "Utworzono profil")} „{dialog.copied}”. {t("The original one is unchanged.", "Oryginalny pozostał bez zmian.")}</p>{/if}
            {#if rep.installed.length}<p class="okmsg">✓ {t("Installed", "Zainstalowano")}: {rep.installed.join(", ")}</p>{/if}
            {#if rep.dependencies.length}<p class="okmsg">{t("Also added, because they are required", "Dodano też, bo są wymagane")}: {rep.dependencies.join(", ")}</p>{/if}
            {#each rep.failed as f}<p class="error"><b>{f.title}</b>: {f.error}</p>{/each}
            {#if rep.problems.length}<p class="error">{t("Some mods may still cause trouble. Open Mods → Installed → Check mods.", "Niektóre mody mogą nadal sprawiać kłopoty. Otwórz Mody → Zainstalowane → Sprawdź mody.")} ({[...new Set(rep.problems.map((x) => x.title))].join(", ")})</p>{/if}
          </div>
        {:else if dialog.plan}
          <div class="change">
            {#if dialog.plan.add.length}
              <ul class="speed">
                {#each dialog.plan.add as m (m.id)}<li><b>{m.title}</b> <span class="muted">{SPEED_INFO[m.title]?.()}</span></li>{/each}
              </ul>
              <p class="muted">{t("They do not change the rules of the game. You can disable or remove them like any other mod.", "Nie zmieniają zasad gry. Możesz je wyłączyć albo usunąć jak każdy inny mod.")}</p>
            {:else if dialog.plan.have.length}
              <p class="okmsg">✓ {t("This profile already has everything that fits it.", "Ten profil ma już wszystko, co do niego pasuje.")}</p>
            {:else}
              <p>{t("There are no such mods for this Minecraft version and mod loader.", "Nie ma takich modów dla tej wersji Minecrafta i loadera.")}</p>
            {/if}
            {#if dialog.plan.have.length}<p class="muted">{t("Already in the profile", "Już w profilu")}: {[...new Set(dialog.plan.have)].join(", ")}</p>{/if}
            {#if dialog.plan.none.length && (dialog.plan.add.length || dialog.plan.have.length)}<p class="muted">{t("No version for this profile", "Brak wersji dla tego profilu")}: {dialog.plan.none.join(", ")}</p>{/if}
            {#if dialog.vanilla && dialog.plan.add.length}<p>{t("Mods need Fabric, so the launcher will make a copy of this profile with its worlds. The original stays unchanged.", "Mody wymagają Fabric, więc launcher zrobi kopię tego profilu razem ze światami. Oryginał pozostanie bez zmian.")}</p>{/if}
          </div>
        {:else if !dialog.error}
          <p class="muted">{t("Checking which mods fit this profile…", "Sprawdzam, które mody pasują do profilu…")}</p>
        {/if}
        {#if dialog.busy}<p class="muted">{dialog.busy}</p>{/if}
      {:else}
        <h2>{t("Launcher settings", "Ustawienia launchera")}</h2>
        <label>{t("Language", "Język")}
          <select bind:value={dialog.form.language}>
            <option value="en">English</option>
            <option value="pl">Polski</option>
          </select>
        </label>
        <label>{t("Game RAM (MB)", "Pamięć RAM dla gry (MB)")} <input bind:value={dialog.form.memory_mb} inputmode="numeric" /></label>
        <label>{t("Java path (empty = download from Mojang)", "Ścieżka do Javy (puste = pobierz od Mojangu)")} <input bind:value={dialog.form.java_path} /></label>
        <label>{t("CurseForge server (empty = built-in)", "Serwer CurseForge (puste = wbudowany)")} <input bind:value={dialog.form.curseforge_proxy} placeholder="https://" /></label>
        <label>{t("Your own CurseForge API key (used only without a server above)", "Własny klucz API CurseForge (używany tylko bez serwera powyżej)")} <input type="password" bind:value={dialog.form.curseforge_api_key} /></label>
        <label class="check"><input type="checkbox" bind:checked={dialog.form.check_updates} /> {t("Check for launcher updates at startup", "Sprawdzaj aktualizacje launchera przy starcie")}</label>
        <div class="update-line">
          <button onclick={() => checkUpdate()} disabled={updating.phase === "checking" || updating.phase === "downloading"}>{t("Check now", "Sprawdź teraz")}</button>
          <span class="muted small" class:error={updating.phase === "error"}>
            {#if updating.phase === "checking"}{t("Checking…", "Sprawdzam…")}
            {:else if updating.phase === "error"}{updating.error}
            {:else if updating.phase === "none"}{t("You have the latest version", "Masz najnowszą wersję")} ({info?.version})
            {:else}{t("Your version", "Twoja wersja")}: {info?.version}{/if}
          </span>
        </div>
      {/if}
      {#if dialog.error}<p class="error">{dialog.error}</p>{/if}
      <div class="row end">
        {#if dialog.kind === "edit" && (dialog.tab === "mods" || dialog.tab === "packs")}
          <button onclick={() => (dialog = null)}>{t("Close", "Zamknij")}</button>
        {:else if dialog.kind === "ingame"}
          <button onclick={() => (dialog = null)} disabled={!!dialog.busy}>{t("Close", "Zamknij")}</button>
          {#if !dialog.done && dialog.state?.installed}
            <button class="danger" onclick={() => setIngame(false)} disabled={!!dialog.busy}>{t("Remove", "Usuń")}</button>
          {:else if !dialog.done && dialog.state?.fits}
            <button class="primary" onclick={() => setIngame(true)} disabled={!!dialog.busy}>{dialog.vanilla ? t("Copy and add", "Zrób kopię i dodaj") : t("Add to profile", "Dodaj do profilu")}</button>
          {/if}
        {:else if dialog.kind === "speed"}
          {#if dialog.plan?.add.length && !dialog.report}
            <button onclick={() => (dialog = null)} disabled={!!dialog.busy}>{t("Cancel", "Anuluj")}</button>
            <button class="primary" onclick={applySpeed} disabled={!!dialog.busy}>{dialog.vanilla ? t("Copy and install", "Zrób kopię i zainstaluj") : t("Install", "Zainstaluj")}</button>
          {:else}
            <button class="primary" onclick={() => (dialog = null)}>{t("Close", "Zamknij")}</button>
          {/if}
        {:else if dialog.kind === "change"}
          {#if dialog.report}
            <button class="primary" onclick={() => (dialog = null)}>{t("Done", "Gotowe")}</button>
          {:else}
            {@const canMatch = dialog.match && dialog.match.ready.length + dialog.match.missing.length > 0}
            <button onclick={() => (dialog = null)} disabled={!!dialog.busy}>{t("Cancel", "Anuluj")}</button>
            <button class:primary={!canMatch} onclick={() => applyChange(false)} disabled={!!dialog.busy || !dialog.match}>{canMatch ? t("Change version only", "Zmień tylko wersję") : t("Change version", "Zmień wersję")}</button>
            {#if canMatch}<button class="primary" onclick={() => applyChange(true)} disabled={!!dialog.busy}>{t("Change with mods", "Zmień razem z modami")}</button>{/if}
          {/if}
        {:else}
          <button onclick={() => (dialog = null)}>{t("Cancel", "Anuluj")}</button>
          <button class="primary" onclick={() => ({ add: submitAdd, edit: submitEdit, settings: submitSettings })[dialog.kind]()}>
            {dialog.kind === "add" ? t("Create", "Utwórz") : t("Save", "Zapisz")}
          </button>
        {/if}
      </div>
    </div>
  </div>
{/if}

<style>
  /* ---------- tło: zorza polarna ---------- */
  .app { position: relative; display: flex; height: 100%; overflow: hidden; }
  .sky { position: absolute; inset: 0; z-index: 0; pointer-events: none;
    background: radial-gradient(120% 80% at 70% -10%, #13234a 0%, #0a0f24 45%, var(--bg) 80%); }
  /* góra okna przechodzi płynnie w pasek tytułu (ten sam kolor co w lib.rs) */
  .sky::after { content: ""; position: absolute; inset: 0 0 auto; height: 90px; background: linear-gradient(#0a0e1a, transparent); }
  .stars { position: absolute; inset: 0; opacity: 0.55;
    background-image:
      radial-gradient(1px 1px at 12% 18%, #fff 50%, transparent 51%), radial-gradient(1px 1px at 28% 8%, #cfe 50%, transparent 51%),
      radial-gradient(1.5px 1.5px at 44% 26%, #fff 50%, transparent 51%), radial-gradient(1px 1px at 61% 12%, #def 50%, transparent 51%),
      radial-gradient(1px 1px at 77% 30%, #fff 50%, transparent 51%), radial-gradient(1.5px 1.5px at 88% 9%, #fff 50%, transparent 51%),
      radial-gradient(1px 1px at 35% 40%, #bdf 50%, transparent 51%), radial-gradient(1px 1px at 93% 44%, #fff 50%, transparent 51%),
      radial-gradient(1px 1px at 6% 47%, #fff 50%, transparent 51%), radial-gradient(1px 1px at 53% 5%, #fff 50%, transparent 51%);
    animation: twinkle 6s ease-in-out infinite alternate; }
  @keyframes twinkle { from { opacity: 0.35; } to { opacity: 0.7; } }
  .ribbon { position: absolute; left: -20%; width: 140%; border-radius: 50%; filter: blur(max(46px, 6vh)); mix-blend-mode: screen;
    animation: sway 18s ease-in-out infinite alternate; }
  .r1 { top: 8%; height: max(160px, 24vh); opacity: 0.55; background: linear-gradient(90deg, transparent 5%, #3ddc97 30%, #2bc4c9 55%, transparent 85%); }
  .r2 { top: 20%; height: max(120px, 18vh); opacity: 0.35; animation-duration: 24s; animation-direction: alternate-reverse;
    background: linear-gradient(90deg, transparent 15%, #2bc4c9 40%, #3ddc97 60%, transparent 90%); }
  .r3 { top: 2%; height: max(140px, 21vh); opacity: 0.32; animation-duration: 30s;
    background: linear-gradient(90deg, transparent 0%, #8b5cf6 35%, transparent 60%, #8b5cf6 85%, transparent 100%); }
  @keyframes sway {
    from { transform: translateX(-6%) skewY(-4deg) scaleY(0.9); }
    to { transform: translateX(6%) skewY(4deg) scaleY(1.15); }
  }
  .vignette { position: absolute; inset: 0; background: linear-gradient(180deg, transparent 35%, rgba(6, 7, 13, 0.85) 85%); }

  /* ---------- pasek boczny ---------- */
  .rail { position: relative; z-index: 2; width: 84px; flex: none; display: flex; flex-direction: column; align-items: center;
    gap: 4px; padding: 14px 8px; background: rgba(8, 10, 20, 0.72); backdrop-filter: blur(18px); border-right: 1px solid var(--line); }
  .brand { width: 46px; height: 46px; margin-bottom: 12px; border-radius: 14px; display: grid; place-items: center;
    font-weight: 900; font-size: 24px; color: #04140e; background: var(--accent); box-shadow: 0 6px 24px rgba(61, 220, 151, 0.35); }
  .nav { width: 68px; display: flex; flex-direction: column; align-items: center; gap: 4px; padding: 9px 0 7px;
    background: none; border: 1px solid transparent; color: var(--muted); border-radius: 12px; font-size: 11px; }
  .nav:hover { color: var(--text); background: rgba(255, 255, 255, 0.05); border-color: transparent; }
  .nav.on { color: var(--text); background: rgba(61, 220, 151, 0.12); border-color: rgba(61, 220, 151, 0.28); }
  .nav.on :global(svg) { color: var(--green); }
  .spacer { flex: 1; }

  /* ---------- część główna ---------- */
  .main { position: relative; z-index: 1; flex: 1; display: flex; flex-direction: column; min-width: 0; }
  .top { display: flex; align-items: center; padding: 14px 22px; gap: 10px; }
  .crumb { font-size: 13px; letter-spacing: 2px; text-transform: uppercase; color: var(--muted); font-weight: 600; }
  .account { display: flex; align-items: center; gap: 10px; padding: 6px 12px 6px 6px; border-radius: 999px;
    background: var(--glass); backdrop-filter: blur(14px); }
  .avatar { position: relative; width: 30px; height: 30px; flex: none; border-radius: 8px; overflow: hidden; font-weight: 700; }
  .avatar.empty { display: grid; place-items: center; background: var(--panel2); color: var(--muted); }
  .avatar.mini { display: inline-grid; width: 20px; height: 20px; border-radius: 5px; vertical-align: -5px; margin-right: 6px; font-size: 11px; }
  .acc-name { font-weight: 600; }
  .nick-err { color: var(--red); }
  .tag-offline { font-size: 11px; color: var(--muted); border: 1px solid var(--line); border-radius: 6px; padding: 1px 6px; }

  .menu-wrap { position: relative; }
  .menu { position: absolute; right: 0; top: calc(100% + 6px); min-width: 230px; z-index: 30; padding: 6px;
    background: rgba(14, 17, 32, 0.96); backdrop-filter: blur(18px); border: 1px solid var(--line); border-radius: 12px;
    box-shadow: 0 16px 40px rgba(0, 0, 0, 0.55); }
  .side-menu { left: calc(100% + 10px); right: auto; top: auto; bottom: 0; }
  .menu-item { display: block; width: 100%; text-align: left; padding: 8px 10px; background: none; border: 0; border-radius: 8px; }
  .menu-item:hover { background: rgba(255, 255, 255, 0.06); }
  .menu-item.current { color: var(--green); font-weight: 600; }
  .account-row { display: flex; align-items: center; }
  .account-row .menu-item { flex: 1; }
  .remove { background: none; border: 0; color: var(--muted); padding: 6px 9px; }
  .remove:hover { color: var(--red); background: rgba(255, 122, 144, 0.1); }
  .sep { height: 1px; background: var(--line); margin: 5px 2px; }

  /* ---------- ekran startowy ---------- */
  .home { flex: 1; display: flex; flex-direction: column; justify-content: space-between; padding: 0 44px 34px; min-height: 0; overflow: auto; }
  .hero { margin-top: 6vh; }
  .home { position: relative; }
  .me { position: absolute; right: 6%; top: 2vh; --size: 1; }
  @media (min-width: 1080px) and (min-height: 700px) { .me { right: 9%; --size: 1.45; } }
  @media (min-width: 1700px) and (min-height: 900px) { .me { right: 12%; top: 8vh; --size: 2.1; } }
  .eyebrow { font-size: 12px; letter-spacing: 4px; color: #9fe8cf; font-weight: 600; }
  .title { margin: 6px 0 0; font-size: clamp(56px, 9vw, 104px); font-weight: 900; letter-spacing: 6px; line-height: 1;
    background: linear-gradient(180deg, #ffffff 30%, #bdf6e2 100%); -webkit-background-clip: text; background-clip: text; color: transparent;
    filter: drop-shadow(0 6px 30px rgba(61, 220, 151, 0.35)); }
  .tag { margin: 12px 0 30px; color: #b5bddf; font-size: 15px; }
  .launch-area { display: flex; align-items: stretch; gap: 12px; flex-wrap: wrap; }
  .launch { position: relative; overflow: hidden; min-width: 260px; height: 64px; padding: 0 34px; border: 0; border-radius: 16px;
    background: var(--accent); color: #04140e; font-size: 20px; font-weight: 900; letter-spacing: 3px;
    box-shadow: 0 12px 40px rgba(43, 196, 201, 0.35), inset 0 1px 0 rgba(255, 255, 255, 0.4); }
  .launch:hover:not(:disabled) { filter: brightness(1.08); box-shadow: 0 14px 48px rgba(61, 220, 151, 0.5); background: var(--accent); }
  .launch:disabled { opacity: 0.85; color: #04140e; }
  .launch-fill { position: absolute; left: 0; top: 0; bottom: 0; background: rgba(255, 255, 255, 0.35); transition: width 0.3s; }
  .launch-label { position: relative; display: inline-flex; align-items: center; gap: 10px; }
  .picker { height: 64px; display: flex; align-items: center; gap: 12px; padding: 0 16px 0 12px; border-radius: 16px;
    background: var(--glass); backdrop-filter: blur(16px); min-width: 250px; text-align: left; }
  .picker-text { display: flex; flex-direction: column; flex: 1; min-width: 0; }
  .picker-text b, .picker-text small { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .picker-text small { color: var(--muted); }
  .picker-menu { left: 0; right: auto; width: 320px; max-height: 38vh; overflow: auto; }
  .picker-menu .menu-item { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .dot { width: 38px; height: 38px; flex: none; border-radius: 11px; display: grid; place-items: center; font-weight: 900; color: var(--bg); }
  .dot.small { width: 22px; height: 22px; border-radius: 6px; font-size: 12px; display: inline-grid; vertical-align: -6px; margin-right: 8px; }
  .hero-status { margin: 16px 0 0; color: var(--muted); font-size: 13px; min-height: 18px; user-select: text; }
  .hero-status.err { color: var(--red); }
  .hero-bar { width: 260px; margin-top: 10px; }

  .quick { display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); gap: 14px; margin-top: 30px; }
  .card { display: flex; flex-direction: column; align-items: flex-start; gap: 6px; padding: 18px; border-radius: 16px; text-align: left;
    background: var(--glass); backdrop-filter: blur(16px); }
  .card :global(svg) { color: var(--green); margin-bottom: 4px; }
  .card:hover { transform: translateY(-2px); background: var(--glass-hi); }
  .card small { color: var(--muted); }

  /* duże monitory: większy ekran startowy, wyśrodkowany w pionie */
  @media (min-width: 1700px) and (min-height: 900px) {
    .home { padding: 0 7vw 6vh; }
    .hero { margin: auto 0; }
    .eyebrow { font-size: 17px; letter-spacing: 6px; }
    .title { font-size: min(10vw, 20vh); }
    .tag { font-size: 21px; margin: 18px 0 40px; }
    .launch { height: 84px; min-width: 360px; font-size: 26px; border-radius: 20px; }
    .picker { height: 84px; min-width: 340px; font-size: 17px; padding: 0 22px 0 18px; border-radius: 20px; }
    .picker .dot { width: 50px; height: 50px; font-size: 20px; }
    .hero-status { font-size: 16px; }
    .card { padding: 26px; font-size: 17px; }
  }

  /* ---------- profile ---------- */
  .profiles { flex: 1; display: flex; min-height: 0; }
  .grid { flex: 1; padding: 6px 22px 22px; display: grid; grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
    grid-auto-rows: 158px; align-content: start; gap: 14px; overflow: auto; }
  .pcard { padding: 0 0 14px; border-radius: 16px; overflow: hidden; text-align: center; background: var(--glass); backdrop-filter: blur(16px); }
  .pcard:hover { transform: translateY(-2px); }
  .pcard.selected { border-color: rgba(61, 220, 151, 0.6); box-shadow: 0 0 0 1px rgba(61, 220, 151, 0.4), 0 10px 30px rgba(61, 220, 151, 0.15); }
  .pbanner { height: 70px; position: relative; background: linear-gradient(135deg, var(--c), transparent 120%); opacity: 0.9; }
  .picon { position: absolute; left: 50%; bottom: -26px; transform: translateX(-50%); width: 56px; height: 56px; border-radius: 15px;
    display: grid; place-items: center; font-size: 26px; font-weight: 900; color: var(--bg); border: 3px solid #0d1020; }
  .pname { margin-top: 34px; padding: 0 10px; font-weight: 700; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .psub { color: var(--muted); font-size: 12px; margin-top: 3px; padding: 0 8px; }
  .psub.live { color: var(--green); }
  .pcard.add { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 0; min-height: 150px;
    color: var(--muted); border-style: dashed; background: rgba(16, 20, 38, 0.3); }
  .pcard.add .pname { margin-top: 8px; }
  .side { width: 270px; flex: none; margin: 6px 22px 22px 0; padding: 0 18px 18px; border-radius: 18px; overflow: auto;
    display: flex; flex-direction: column; align-items: center; gap: 7px; background: var(--glass); backdrop-filter: blur(16px);
    border: 1px solid var(--line); }
  .big-icon { width: 80px; height: 80px; flex: none; margin-top: 22px; border-radius: 22px; display: grid; place-items: center;
    font-size: 38px; font-weight: 900; color: var(--bg); box-shadow: 0 10px 30px rgba(0, 0, 0, 0.35); }
  .side-name { font-size: 18px; font-weight: 800; margin-top: 6px; text-align: center; }
  .side .full { display: flex; align-items: center; gap: 8px; flex: none; }
  .side .center { justify-content: center; }
  .wide { width: 100%; flex: none; margin-top: 12px; padding: 12px; font-size: 15px; letter-spacing: 1px; }
  .full { width: 100%; }
  .gap { height: 6px; }
  .muted { color: var(--muted); font-size: 12px; }

  /* ---------- konsola i pasek stanu ---------- */
  .console { flex: 1; display: flex; flex-direction: column; margin: 6px 22px 0; min-height: 0; border-radius: 16px; overflow: hidden;
    background: rgba(5, 7, 14, 0.85); border: 1px solid var(--line); }
  .console-bar { display: flex; gap: 6px; padding: 10px; border-bottom: 1px solid var(--line); }
  .console pre { flex: 1; margin: 0; padding: 10px 14px; overflow: auto; color: #aab2d5; user-select: text;
    font: 12px/1.5 "Cascadia Mono", Consolas, monospace; }
  .status { display: flex; align-items: center; gap: 12px; padding: 10px 22px 14px; color: var(--muted); font-size: 12px; }
  .status-text { flex: 1; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; user-select: text; }
  .status-text.err { color: var(--red); }
  .bar { width: 220px; height: 6px; background: rgba(255, 255, 255, 0.08); border-radius: 3px; overflow: hidden; }
  .fill { height: 100%; background: var(--accent); transition: width 0.2s; }

  /* ---------- okna dialogowe ---------- */
  .ask { width: 430px; max-width: calc(100vw - 40px); padding: 22px 24px; border-radius: 18px; color: inherit;
    background: #10121f; border: 1px solid rgba(255, 255, 255, 0.1); box-shadow: 0 30px 80px rgba(0, 0, 0, 0.6); }
  .ask::backdrop { background: rgba(3, 4, 10, 0.66); backdrop-filter: blur(6px); }
  .ask-head { display: flex; align-items: center; gap: 12px; }
  .ask-head h2 { margin: 0; font-size: 17px; font-weight: 800; overflow-wrap: anywhere; }
  .ask-icon { flex: none; display: grid; place-items: center; width: 40px; height: 40px; border-radius: 12px; color: var(--green); background: rgba(61, 220, 151, 0.14); }
  .ask-icon.bad { color: var(--red); background: rgba(255, 92, 122, 0.14); }
  .ask p { margin: 14px 0 20px; max-height: 45vh; overflow: auto; line-height: 1.5; white-space: pre-wrap; overflow-wrap: anywhere; color: #b9bdd3; user-select: text; }
  .ask-list { list-style: none; margin: 0 0 20px; padding: 0; max-height: 38vh; overflow: auto; display: grid; gap: 8px; }
  .ask-list li { padding: 10px 12px; border-radius: 10px; background: rgba(255, 255, 255, 0.05); border-left: 3px solid #facc15; overflow-wrap: anywhere; }
  .ask-list li.bad { border-left-color: var(--red); }
  .ask-list span { display: block; margin-top: 3px; font-size: 13px; color: #b9bdd3; }
  .ask-yes { background: #d93a5b; border-color: #d93a5b; color: #fff; font-weight: 700; }
  .ask-yes:hover { background: #e84c6c; }
  .overlay { position: fixed; inset: 0; background: rgba(3, 4, 10, 0.66); backdrop-filter: blur(6px); display: grid; place-items: center; z-index: 40; }
  .dialog { width: 560px; max-height: 90vh; overflow: auto; padding: 24px 26px; border-radius: 18px;
    background: rgba(12, 15, 28, 0.97); border: 1px solid var(--line); box-shadow: 0 24px 70px rgba(0, 0, 0, 0.65); }
  .dialog.center { text-align: center; width: 460px; }
  .dialog h2 { margin: 0 0 14px; font-size: 20px; font-weight: 800; }
  label, .lab { display: block; color: var(--muted); font-size: 13px; margin: 12px 0 0; }
  input, select { display: block; width: 100%; margin-top: 5px; padding: 9px 11px; font: inherit; color: var(--text);
    background: rgba(5, 7, 14, 0.7); border: 1px solid var(--line); border-radius: 10px; outline: none; user-select: text; }
  input:focus, select:focus { border-color: var(--green); box-shadow: 0 0 0 3px rgba(61, 220, 151, 0.15); }
  input:disabled { color: var(--muted); }
  .error { color: var(--red); font-size: 13px; margin: 12px 0 0; }
  .code { font-family: "Cascadia Mono", Consolas, monospace; font-size: 40px; font-weight: 800; letter-spacing: 4px; margin: 16px 0;
    user-select: text; background: var(--accent); -webkit-background-clip: text; background-clip: text; color: transparent; }
  .small { font-size: 12px; }
  .nav.has-update { color: var(--green); }
  .update-card { position: fixed; right: 22px; bottom: 22px; z-index: 30; width: 340px; padding: 16px; border-radius: 14px;
    background: #111a35; border: 1px solid rgba(255, 255, 255, 0.14); box-shadow: 0 14px 40px rgba(0, 0, 0, 0.5); }
  .nav { position: relative; }
  .installing { position: fixed; inset: 0; z-index: 100; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8px;
    text-align: center; padding: 30px; background: rgba(6, 8, 16, 0.94); backdrop-filter: blur(14px); }
  .installing h2 { margin: 14px 0 0; font-size: 24px; font-weight: 800; }
  .installing p { margin: 0; max-width: 460px; line-height: 1.5; }
  .installing .bar { width: 280px; margin-top: 18px; overflow: hidden; }
  .fill.moving { width: 35%; animation: moving 1.3s ease-in-out infinite alternate; }
  @keyframes moving { from { transform: translateX(-20%); } to { transform: translateX(205%); } }
  .new-dot { position: absolute; top: 7px; right: 15px; width: 8px; height: 8px; border-radius: 50%; background: var(--green); }
  .updates { flex: 1; min-height: 0; overflow: auto; padding: 4px 44px 34px; display: flex; flex-direction: column; gap: 12px; }
  .updates > * { flex-shrink: 0; width: 100%; max-width: 760px; }
  .updates .update-line { margin: 0 0 4px; }
  .release { padding: 16px 20px; border-radius: 14px; background: var(--glass); border: 1px solid var(--line); }
  .release.fresh { border-color: rgba(61, 220, 151, 0.45); }
  .release h2 { margin: 0; font-size: 18px; font-weight: 800; display: flex; align-items: baseline; gap: 10px; }
  .release h2 small { color: var(--muted); font-size: 12px; font-weight: 500; }
  .release .yours { font-size: 11px; font-weight: 600; color: var(--green); border: 1px solid rgba(61, 220, 151, 0.35); border-radius: 6px; padding: 1px 7px; }
  .release ul { margin: 10px 0 0; padding-left: 18px; line-height: 1.6; font-size: 14px; }
  .release li::marker { color: var(--green); }
  .release .notes { margin: 10px 0 0; font-size: 14px; line-height: 1.6; white-space: pre-wrap; overflow-wrap: anywhere; user-select: text; }
  .release .bar { width: 100%; margin-top: 12px; }
  .update-card .bar { width: 100%; margin-top: 12px; }
  .update-card .row { margin-top: 12px; }
  .check { display: flex; align-items: center; gap: 8px; }
  .check input { width: auto; margin: 0; accent-color: var(--green); }
  .update-line { display: flex; align-items: center; gap: 12px; margin-top: 10px; }
  .update-line button { flex: none; white-space: nowrap; }
  .update-line .error { margin: 0; }
  .row { display: flex; gap: 8px; justify-content: center; margin-top: 20px; }
  .row.end { justify-content: flex-end; }
  .dialog .tabs { display: flex; gap: 4px; margin-bottom: 8px; }
  .dialog .tabs .on { background: rgba(61, 220, 151, 0.14); border-color: rgba(61, 220, 151, 0.35); }
  .list-bar { display: flex; gap: 6px; margin: 12px 0; }
  .list { max-height: 340px; overflow: auto; display: flex; flex-direction: column; gap: 4px; }
  .item { display: flex; align-items: center; gap: 10px; padding: 8px 10px; border-radius: 10px; background: rgba(5, 7, 14, 0.6);
    border: 1px solid var(--line); }
  .item input[type="checkbox"] { width: auto; margin: 0; accent-color: var(--green); }
  .item-title { flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .item-title.off { color: var(--muted); text-decoration: line-through; }
  .small-btn { padding: 4px 10px; font-size: 12px; }
  .okmsg { color: var(--green); }
  .speed { margin: 8px 0; padding-left: 18px; line-height: 1.8; font-size: 14px; }
  .speed li::marker { color: var(--green); }
  .change { max-height: 42vh; overflow: auto; line-height: 1.45; font-size: 13px; }
  .change p { margin: 8px 0; overflow-wrap: anywhere; }
</style>
