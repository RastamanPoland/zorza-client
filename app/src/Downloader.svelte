<script>
  import { invoke } from "@tauri-apps/api/core";
  import { listen } from "@tauri-apps/api/event";
  import { onMount } from "svelte";
  import { plainText, formatCount } from "./lib/text.js";
  import { t } from "./lib/i18n.svelte.js";

  // pid: profil docelowy; profile: jego dane; onModpack(hit): instalacja modpacka jako nowego profilu
  let { pid, profile, initialKind = "mod", onclose, onchanged, onModpack } = $props();

  const KINDS = () => [
    ["mod", t("Mods", "Mody")],
    ["modpack", t("Modpacks", "Modpacki")],
    ["resourcepack", t("Resource packs", "Paczki zasobów")],
    ["datapack", t("Data packs", "Paczki danych")],
  ];
  const SORTS = () => [
    ["downloads", t("Popularity", "Popularność")],
    ["relevance", t("Relevance", "Trafność")],
    ["updated", t("Recently updated", "Ostatnio zaktualizowane")],
    ["newest", t("Newest", "Najnowsze")],
  ];
  const LOADER_NAME = { fabric: "Fabric", quilt: "Quilt", forge: "Forge", neoforge: "NeoForge", vanilla: "Vanilla" };

  let kind = $state(initialKind);
  let source = $state("modrinth");
  let query = $state("");
  let sort = $state("downloads");
  let results = $state([]);
  let version = $state("");
  let end = $state(false);
  let loading = $state(false);
  let info = $state({ text: "", error: false });
  let view = $state("search"); // "search" | "installed"
  let items = $state([]); // zainstalowane pliki bieżącego rodzaju
  let installed = $derived(new Set(items.filter((i) => i.source !== "manual").map((i) => i.source + ":" + i.id)));
  let picked = $state({ mod: {}, resourcepack: {}, datapack: {} }); // zaznaczone do instalacji: klucz -> wynik
  let pickedList = $derived(Object.values(picked[kind] ?? {}));
  let marked = $state({}); // zaznaczone do usunięcia: plik -> true
  let markedList = $derived(items.filter((i) => marked[i.file]).map((i) => i.file));
  let confirming = $state(false);
  // pliki pozycji otwartej w opisie, jeśli jest zainstalowana
  let currentFiles = $derived(current ? items.filter((i) => i.source === current.source && String(i.id) === String(current.id)).map((i) => i.file) : []);
  let report = $state(null); // wynik instalacji, usuwania albo sprawdzania
  let current = $state(null); // zaznaczony wynik
  let versionList = $state({ key: "", list: null, error: "" }); // wersje pozycji otwartej w opisie
  let chosen = $state({}); // klucz -> id wybranej wersji; brak = najnowsza pasująca
  let otherGames = $state(false);
  let currentItem = $derived(current ? items.find((i) => i.source === current.source && String(i.id) === String(current.id)) : null);
  let shownVersions = $derived((versionList.list ?? []).filter((v) => kind === "modpack" || otherGames || v.fits || v.id === chosen[versionList.key]));
  let details = $state(null);
  let detailsError = $state("");
  let message = $state({ text: "", error: false });
  let installing = $state(false);
  let worlds = $state([]);
  let world = $state("");
  let cfKey = $state(true);
  let req = 0;
  let detailReq = 0;
  const detailsCache = new Map();

  const keyOf = (r) => r.source + ":" + r.id;
  const where = () => (kind === "datapack" ? world : null);

  async function refreshInstalled() {
    const [k, w] = [kind, world];
    let list = [];
    if (k !== "modpack" && (k !== "datapack" || w)) list = await invoke("installed_items", { pid, kind: k, world: where() }).catch(() => []);
    if (k === kind && w === world) items = list;
  }

  async function load(more = false) {
    if (source === "curseforge" && !cfKey) {
      results = [];
      info = { text: t("CurseForge is not set up. Enter the CurseForge server address or your own API key in Settings, or use Modrinth.", "CurseForge nie jest skonfigurowany. Wpisz w Ustawieniach adres serwera CurseForge albo własny klucz API, albo użyj Modrinth."), error: true };
      return;
    }
    if (kind === "mod" && profile.loader === "vanilla") {
      results = [];
      info = { text: t("This profile has no mod loader. Choose Fabric, Quilt, Forge or NeoForge in the profile editor.", "Ten profil nie ma loadera modów. Wybierz Fabric, Quilt, Forge albo NeoForge w edycji profilu."), error: true };
      return;
    }
    if (more && (end || loading)) return;
    const my = ++req;
    loading = true;
    info = {
      text: more ? t("Loading more…", "Wczytuję kolejne…") : query.trim() ? t("Searching…", "Szukam…") : t("Loading the most popular…", "Wczytuję najpopularniejsze…"),
      error: false,
    };
    try {
      const [v, hits] = await invoke("search_content", {
        kind, source, query, pid, sort: source === "modrinth" ? sort : "", offset: more ? results.length : 0,
      });
      if (my !== req) return;
      version = v;
      if (more) {
        const seen = new Set(results.map((r) => r.source + ":" + r.id));
        results = [...results, ...hits.filter((h) => !seen.has(h.source + ":" + h.id))];
      } else {
        results = hits;
        current = null;
      }
      end = hits.length < 30;
      const where = source === "modrinth" ? "Modrinth" : "CurseForge";
      const forVersion = kind === "modpack" ? "" : ` ${t("for Minecraft", "dla Minecraft")} ${v}${kind === "mod" ? " · " + LOADER_NAME[profile.loader] : ""}`;
      info = {
        text: results.length
          ? `${where}: ${results.length} ${t("results", "wyników")}${forVersion}`
          : `${where}: ${t("no results", "brak wyników")}${forVersion}`,
        error: false,
      };
    } catch (e) {
      if (my === req) info = { text: String(e), error: true };
    } finally {
      if (my === req) loading = false;
    }
  }

  async function show(r) {
    confirming = false;
    current = r;
    message = { text: "", error: false };
    detailsError = "";
    report = null;
    const key = keyOf(r);
    const my = ++detailReq;
    loadItemVersions(r);
    if (detailsCache.has(key)) return (details = detailsCache.get(key));
    details = null;
    try {
      const d = await invoke("project_details", { hit: r });
      detailsCache.set(key, d);
      if (my === detailReq) details = d;
    } catch (e) {
      if (my === detailReq) detailsError = String(e);
    }
  }

  const versionsCache = new Map();
  async function loadItemVersions(r) {
    const key = keyOf(r);
    const k = kind;
    versionList = { key, list: versionsCache.get(key) ?? null, error: "" };
    if (versionList.list) return;
    try {
      const list = await invoke("item_versions", { pid, kind: k, hit: $state.snapshot(r) });
      versionsCache.set(key, list);
      if (versionList.key === key) versionList.list = list;
    } catch (e) {
      if (versionList.key === key) versionList = { key, list: [], error: String(e) };
    }
  }

  const withVersion = (hits) => $state.snapshot(hits).map((h) => ({ ...h, version: chosen[keyOf(h)] ?? "" }));
  const KIND_NAME = () => ({ beta: " · beta", alpha: t(" · alpha", " · alfa"), release: "" });

  function versionText(v) {
    const games = v.games.length > 3 ? `${v.games[0]} … ${v.games.at(-1)}` : v.games.join(", ");
    return `${v.name}${KIND_NAME()[v.kind]}${kind === "modpack" || !v.fits ? ` · MC ${games || "?"}` : ""} · ${v.date}${currentItem?.version === v.name ? " ✓" : ""}`;
  }

  function pick(r) {
    const key = keyOf(r);
    if (picked[kind][key]) delete picked[kind][key];
    else picked[kind][key] = $state.snapshot(r);
  }

  function installModpack(r) {
    message = {
      text: t(`Installing modpack “${r.title}”… Progress is shown at the bottom of the main window.`, `Instaluję modpack „${r.title}”… Postęp widać na dole głównego okna.`),
      error: false,
    };
    onModpack(withVersion([r])[0]);
  }

  // Wspólna obsługa instalacji, usuwania i sprawdzania: blokada przycisków, błąd, odświeżenie listy.
  async function run(text, action) {
    if (installing) return;
    installing = true;
    report = null;
    message = { text, error: false };
    try {
      const result = await action();
      message = { text: "", error: false };
      if (result) report = result;
    } catch (e) {
      message = { text: String(e), error: true };
    } finally {
      installing = false;
      await refreshInstalled();
      onchanged?.();
    }
  }

  function install(hits) {
    if (!hits.length) return;
    if (kind === "modpack") return installModpack(hits[0]);
    if (kind === "datapack" && !world) return (message = { text: t("Choose a world.", "Wybierz świat."), error: true });
    const k = kind;
    return run(`${t("Installing", "Instaluję")}: ${hits[0].title}…`, async () => {
      const res = await invoke("install_many", { pid, kind: k, hits: withVersion(hits), world: where() });
      const failed = new Set(res.failed.map((f) => f.title));
      for (const h of hits) if (!failed.has(h.title)) delete picked[k][keyOf(h)]; // nieudane zostają zaznaczone
      return { ...res, removed: [] };
    });
  }

  function remove(files) {
    if (!files.length) return;
    confirming = false;
    const names = items.filter((i) => files.includes(i.file)).map((i) => i.title);
    return run(t("Removing…", "Usuwam…"), async () => {
      const problems = await invoke("remove_many", { pid, kind, files, world: where() });
      marked = {};
      return { installed: [], dependencies: [], failed: [], removed: names, problems };
    });
  }

  function check() {
    return run(t("Checking mods…", "Sprawdzam mody…"), async () => {
      const problems = await invoke("check_mods", { pid });
      return { installed: [], dependencies: [], failed: [], removed: [], problems, checked: true };
    });
  }

  function fixMissing() {
    const wants = report.problems.filter(fixable).map(({ file, what }) => ({ file, what }));
    return run(t("Installing the missing mods…", "Doinstalowuję brakujące mody…"), async () => ({ ...(await invoke("install_missing", { pid, wants })), removed: [] }));
  }

  function toggle(m) {
    return run("", async () => { await invoke("toggle_mod", { pid, file: m.file }); });
  }

  const fixable = (p) => p.kind === "missing" || p.kind === "disabled";

  function problemText(p) {
    const text = {
      missing: t(`needs “${p.what}”, which is not installed`, `wymaga „${p.what}”, którego nie ma`),
      disabled: t(`needs “${p.what}”, which is disabled`, `wymaga „${p.what}”, który jest wyłączony`),
      duplicate: t(`is the same mod as “${p.what}”; remove one of them`, `to ten sam mod co „${p.what}”; usuń jeden z nich`),
      broken: t("the file is damaged; install it again", "plik jest uszkodzony; zainstaluj go ponownie"),
      loader: t(`is made for another loader (${p.what})`, `jest dla innego loadera (${p.what})`),
      version: t(`needs another version: ${p.what}`, `wymaga innej wersji: ${p.what}`),
    };
    return text[p.kind] ?? p.what;
  }

  function setKind(k) {
    kind = k;
    current = null;
    items = [];
    resetSide();
    if (k === "modpack") view = "search";
    refreshInstalled();
    load();
  }

  function resetSide() {
    marked = {};
    confirming = false;
    if (!installing) {
      report = null;
      message = { text: "", error: false };
    }
  }

  function setView(v) {
    view = v;
    current = null;
    resetSide();
    refreshInstalled();
  }

  function setSource(src) {
    view = "search";
    source = src;
    current = null;
    load();
  }

  onMount(() => {
    const progress = listen("install-progress", (e) => {
      const [done, total, title] = e.payload;
      if (installing) message = { text: `${t("Installing", "Instaluję")} ${done + 1}/${total}: ${title}…`, error: false };
    });
    (async () => {
      cfKey = await invoke("has_curseforge").catch(() => false);
      worlds = await invoke("list_worlds", { pid }).catch(() => []);
      world = worlds[0] || "";
      refreshInstalled();
      load();
    })();
    return () => progress.then((stop) => stop());
  });
</script>

{#snippet worldPicker()}
  {#if worlds.length}
    <label>{t("World", "Świat")}
      <select bind:value={world} onchange={() => { resetSide(); refreshInstalled(); }} disabled={installing}>{#each worlds as w}<option value={w}>{w}</option>{/each}</select>
    </label>
  {:else}
    <p class="muted small">{t("This profile has no world yet. Start the game and create one.", "Ten profil nie ma jeszcze świata. Uruchom grę i utwórz świat.")}</p>
  {/if}
{/snippet}

{#snippet reportBox()}
  <div class="report">
    {#each [[t("Installed", "Zainstalowano"), report.installed], [t("Also added, because they are required", "Dodano też, bo są wymagane"), report.dependencies], [t("Removed", "Usunięto"), report.removed]] as [label, names]}
      {#if names.length}<p class="good">{label}: {names.join(", ")}</p>{/if}
    {/each}
    {#each report.failed as f}<p class="bad"><b>{f.title}</b>: {f.error}</p>{/each}
    {#if report.problems.length}
      <p class="warn">{t("The game may not start because of these mods:", "Przez te mody gra może się nie uruchomić:")}</p>
      {#each report.problems as p}<p class="bad"><b>{p.title}</b> {problemText(p)}</p>{/each}
      {#if report.problems.some(fixable)}
        <button class="primary" onclick={fixMissing} disabled={installing}>{t("Install what is missing", "Doinstaluj brakujące")}</button>
      {/if}
    {:else if kind === "mod" && (report.checked || report.installed.length || report.dependencies.length)}
      <p class="good">✓ {t("Checked: nothing is missing", "Sprawdzono: niczego nie brakuje")}</p>
    {/if}
  </div>
{/snippet}

<div class="overlay">
  <div class="panel">
    <div class="tabs">
      {#each KINDS() as [k, label]}
        <button class:on={kind === k} onclick={() => setKind(k)}>{label}</button>
      {/each}
      <div class="spacer"></div>
      {#if kind !== "modpack"}
        <button class:on={view === "installed"} onclick={() => setView("installed")}>{t("Installed", "Zainstalowane")} ({items.length})</button>
      {/if}
      <button class:on={view === "search" && source === "modrinth"} onclick={() => setSource("modrinth")}>Modrinth</button>
      <button class:on={view === "search" && source === "curseforge"} onclick={() => setSource("curseforge")}>CurseForge</button>
    </div>
    {#if view === "search"}
    <div class="search">
      <input bind:value={query} placeholder={t("Search…", "Szukaj…")} onkeydown={(e) => e.key === "Enter" && load()} />
      <select bind:value={sort} onchange={() => load()} disabled={source !== "modrinth"}>
        {#each SORTS() as [id, label]}<option value={id}>{label}</option>{/each}
      </select>
      <button class="primary" onclick={() => load()}>{t("Search", "Szukaj")}</button>
    </div>
    {/if}

    {#if view === "installed"}
    <div class="content">
      <div class="results">
        {#each items as m (m.file)}
          <div class="result" class:sel={marked[m.file]} class:off={!m.enabled}>
            <input type="checkbox" checked={!!marked[m.file]} disabled={installing} onchange={() => { marked[m.file] = !marked[m.file]; confirming = false; }} aria-label={m.title} />
            <div class="rtext grow">
              <div class="rtitle clip">{m.title}{#if !m.enabled}<span class="muted">{" · "}{t("disabled", "wyłączony")}</span>{/if}</div>
              <div class="muted clip">{m.source === "manual" ? t("added by hand", "dodany ręcznie") : m.source === "zorza" ? "Zorza Client" : m.source === "modrinth" ? "Modrinth" : "CurseForge"} · {m.version || m.base}</div>
            </div>
            {#if kind === "mod"}<button class="small-btn" onclick={() => toggle(m)} disabled={installing}>{m.enabled ? t("Disable", "Wyłącz") : t("Enable", "Włącz")}</button>{/if}
          </div>
        {:else}
          <p class="muted">{t("Nothing is installed here yet.", "Nic tu jeszcze nie zainstalowano.")}</p>
        {/each}
      </div>
      <aside class="details">
        {#if kind === "datapack"}{@render worldPicker()}{/if}
        <p class="muted">{t("Tick what you want to remove.", "Zaznacz, co chcesz usunąć.")}</p>
        {#if items.length}
          <button onclick={() => { marked = markedList.length === items.length ? {} : Object.fromEntries(items.map((i) => [i.file, true])); confirming = false; }} disabled={installing}>
            {markedList.length === items.length ? t("Untick all", "Odznacz wszystkie") : t("Tick all", "Zaznacz wszystkie")}
          </button>
        {/if}
        {#if confirming}
          <p class="msg err">{t(`Permanently remove ${markedList.length} selected?`, `Usunąć na stałe zaznaczone (${markedList.length})?`)}</p>
          <div class="two">
            <button onclick={() => (confirming = false)}>{t("Cancel", "Anuluj")}</button>
            <button class="danger" onclick={() => remove(markedList)}>{t("Yes, remove", "Tak, usuń")}</button>
          </div>
        {:else}
          <button class="danger" onclick={() => (confirming = true)} disabled={installing || !markedList.length}>{t("Remove selected", "Usuń zaznaczone")} ({markedList.length})</button>
        {/if}
        {#if kind === "mod"}
          <button onclick={check} disabled={installing || !items.length}>{t("Check mods", "Sprawdź mody")}</button>
        {/if}
        {#if message.text}<p class="msg" class:err={message.error}>{message.text}</p>{/if}
        {#if report}{@render reportBox()}{/if}
      </aside>
    </div>
    {:else}
    <div class="content">
      <div class="results" onscroll={(e) => {
        const el = e.currentTarget;
        if (el.scrollTop + el.clientHeight > el.scrollHeight - 80) load(true);
      }}>
        {#each results as r (r.source + r.id)}
          <div class="result" class:sel={current === r || (kind !== "modpack" && picked[kind][keyOf(r)])}>
          {#if kind !== "modpack"}
            <input type="checkbox" checked={!!picked[kind][keyOf(r)]} disabled={installing} onchange={() => pick(r)} title={t("Select to install several at once", "Zaznacz, żeby zainstalować kilka naraz")} aria-label={r.title} />
          {/if}
          <button class="open" onclick={() => show(r)} ondblclick={() => install([r])}>
            {#if r.icon}<img src={r.icon} alt="" loading="lazy" />{:else}<div class="noicon">{r.title[0]}</div>{/if}
            <div class="rtext">
              <div class="rtitle">
                {#if installed.has(r.source + ":" + r.id)}<span class="ok">✓</span>{/if}
                {r.title}
                <span class="muted">· {formatCount(r.downloads)} {t("downloads", "pobrań")}</span>
              </div>
              <div class="muted clip">{r.description}</div>
            </div>
          </button>
          </div>
        {/each}
        {#if !end && results.length}
          <button class="more" onclick={() => load(true)} disabled={loading}>{t("Show more", "Pokaż więcej")}</button>
        {/if}
      </div>

      <aside class="details">
        {#if report}
          {@render reportBox()}
          <button onclick={() => (report = null)}>{t("OK", "OK")}</button>
        {:else if current}
          <div class="head">
            {#if current.icon}<img src={current.icon} alt="" />{/if}
            <div>
              <div class="dtitle">{current.title}</div>
              {#if current.author}<div class="muted">{t("by", "autor:")} {current.author}</div>{/if}
            </div>
          </div>
          <div class="muted meta">
            {formatCount(current.downloads)} {t("downloads", "pobrań")}
            {#if details?.followers} · {formatCount(details.followers)} {t("followers", "obserwujących")}{/if}
            {#if details?.updated} · {t("updated", "aktualizacja")}: {details.updated}{/if}
            {#if details?.license} · {t("license", "licencja")}: {details.license}{/if}
            {#if details?.categories?.length}<br />{t("Categories", "Kategorie")}: {details.categories.slice(0, 8).join(", ")}{/if}
          </div>
          <div class="links">
            {#each details?.links ?? (current.url ? [[t("Project page", "Strona projektu"), current.url]] : []) as [label, url]}
              <button onclick={() => invoke("open_url", { url })}>{label}</button>
            {/each}
          </div>
          {#if kind === "datapack"}{@render worldPicker()}{/if}
          <label class="ver">{t("Version", "Wersja")}{currentItem?.version ? ` (${t("installed", "zainstalowana")}: ${currentItem.version})` : ""}
            <select value={chosen[keyOf(current)] ?? ""} disabled={installing || !versionList.list?.length}
              onchange={(e) => { const k = keyOf(current); if (e.currentTarget.value) chosen[k] = e.currentTarget.value; else delete chosen[k]; }}>
              <option value="">{versionList.list ? t("Newest matching (recommended)", "Najnowsza pasująca (zalecana)") : t("Loading versions…", "Wczytuję wersje…")}</option>
              {#each shownVersions as v (v.id)}<option value={v.id}>{versionText(v)}</option>{/each}
            </select>
          </label>
          {#if kind !== "modpack" && versionList.list?.some((v) => !v.fits)}
            <label class="other"><input type="checkbox" bind:checked={otherGames} /> {t("Also show versions for other Minecraft versions", "Pokaż też wersje dla innych wersji Minecrafta")}</label>
          {/if}
          {#if chosen[keyOf(current)] && kind !== "modpack" && versionList.list?.find((v) => v.id === chosen[keyOf(current)])?.fits === false}
            <p class="msg err">{t(`Not made for Minecraft ${version}. It may not work.`, `Nie jest dla Minecraft ${version}. Może nie działać.`)}</p>
          {/if}
          {#if versionList.error}<p class="msg err">{versionList.error}</p>{/if}
          <div class="desc">
            {#if details}{plainText(details.description) || t("No description.", "Brak opisu.")}
            {:else if detailsError}{current.description || t("Could not load the description.", "Nie udało się wczytać opisu.")}
            {:else}{current.description}<br /><br /><span class="muted">{t("Loading the full description…", "Wczytuję pełny opis…")}</span>{/if}
          </div>
          {#if message.text}<p class="msg" class:err={message.error}>{message.text}</p>{/if}
          <div class="actions">
          <button class="primary install" onclick={() => install([current])} disabled={installing || (kind === "datapack" && !worlds.length)}>
            {#if installing}{t("Please wait…", "Chwileczkę…")}
            {:else if kind === "modpack"}{t("Install as a new profile", "Zainstaluj jako nowy profil")}
            {:else if kind === "datapack"}{t("Add to world", "Dodaj do świata")}
            {:else if installed.has(current.source + ":" + current.id)}{chosen[keyOf(current)] ? t("Install this version", "Zainstaluj tę wersję") : t("Reinstall / update", "Zainstaluj ponownie")}
            {:else}{t("Install", "Zainstaluj")}{/if}
          </button>
          {#if currentFiles.length && !confirming}
            <button class="danger" onclick={() => (confirming = true)} disabled={installing}>{t("Uninstall", "Odinstaluj")}</button>
          {/if}
          </div>
          {#if currentFiles.length && confirming}
              <p class="msg err">{t(`Permanently remove “${current.title}”?`, `Usunąć na stałe „${current.title}”?`)}</p>
              <div class="two">
                <button onclick={() => (confirming = false)}>{t("Cancel", "Anuluj")}</button>
                <button class="danger" onclick={() => remove(currentFiles)} disabled={installing}>{t("Yes, remove", "Tak, usuń")}</button>
              </div>
          {/if}
        {:else}
          <p class="muted">{t("Pick an item from the list to see its description.", "Wybierz pozycję z listy, żeby zobaczyć opis.")}</p>
          {#if kind !== "modpack"}<p class="muted">{t("Tick several items to install them at once.", "Zaznacz kilka pozycji, żeby zainstalować je naraz.")}</p>{/if}
          {#if kind === "datapack"}{@render worldPicker()}{/if}
          {#if message.text}<p class="msg" class:err={message.error}>{message.text}</p>{/if}
        {/if}
      </aside>
    </div>
    {/if}

    <div class="bottom">
      <span class="info" class:err={view === "search" && info.error}>{view === "search" ? info.text : ""}</span>
      <span class="muted">
        {#if kind === "modpack"}{t("The modpack will be installed as a new profile", "Modpack zostanie zainstalowany jako nowy profil")}
        {:else if kind === "datapack"}{t("The data pack goes into the chosen world", "Paczka danych trafi do wybranego świata")}
        {:else}{t(`Installing into profile “${profile.name}”`, `Instalacja do profilu „${profile.name}”`)}{/if}
      </span>
      {#if view === "search" && pickedList.length}
        <button onclick={() => (picked[kind] = {})} disabled={installing}>{t("Clear", "Wyczyść")}</button>
        <button class="primary" title={pickedList.map((h) => h.title).join(", ")} onclick={() => install(pickedList)} disabled={installing || (kind === "datapack" && !world)}>
          {t("Install selected", "Zainstaluj zaznaczone")} ({pickedList.length})
        </button>
      {/if}
      <button onclick={onclose}>{t("Close", "Zamknij")}</button>
    </div>
  </div>
</div>

<style>
  .overlay { position: fixed; inset: 0; background: rgba(3, 4, 10, 0.66); backdrop-filter: blur(6px); display: grid; place-items: center; z-index: 15; }
  .panel {
    width: min(1180px, 96vw); height: min(760px, 94vh); background: rgba(12, 15, 28, 0.97); border: 1px solid var(--line);
    border-radius: 18px; display: flex; flex-direction: column; overflow: hidden; box-shadow: 0 16px 48px rgba(0, 0, 0, 0.6);
  }
  .tabs, .search, .bottom { display: flex; gap: 6px; padding: 8px 16px; align-items: center; }
  .tabs { padding-top: 16px; }
  .bottom { padding-bottom: 14px; border-top: 1px solid var(--line); }
  .tabs .on { background: rgba(61, 220, 151, 0.14); border-color: rgba(61, 220, 151, 0.35); }
  .spacer { flex: 1; }
  .search input { flex: 1; }
  .search select { width: 220px; }
  input, select {
    padding: 7px 9px; font: inherit; color: var(--text); background: rgba(5, 7, 14, 0.7); border: 1px solid var(--line);
    border-radius: 10px; outline: none; user-select: text;
  }
  input:focus { border-color: var(--green); }
  .content { flex: 1; display: flex; min-height: 0; }
  .results { flex: 1; overflow: auto; padding: 10px 16px; display: flex; flex-direction: column; gap: 6px; }
  .result { display: flex; gap: 10px; align-items: center; text-align: left; background: rgba(5, 7, 14, 0.6); padding: 9px; border-radius: 12px; }
  .result input[type="checkbox"] { width: 17px; height: 17px; margin: 0 2px; flex: none; padding: 0; accent-color: var(--green); }
  .open { flex: 1; min-width: 0; display: flex; gap: 10px; align-items: center; text-align: left; background: none; border: 0; padding: 0; }
  .grow { flex: 1; }
  .off .rtitle { opacity: 0.6; }
  .small-btn { padding: 5px 9px; font-size: 12px; flex: none; }
  .two { display: grid; grid-template-columns: 1fr 1fr; gap: 6px; }
  .report { overflow: auto; min-height: 0; font-size: 13px; line-height: 1.45; user-select: text; display: flex; flex-direction: column; gap: 6px; }
  .report p { margin: 0; overflow-wrap: anywhere; }
  .report button { flex: none; margin-top: 4px; }
  .good { color: var(--green); }
  .bad { color: var(--red); }
  .warn { font-weight: 600; }
  .ver, .other { display: block; color: var(--muted); font-size: 12px; flex: none; }
  .ver select { display: block; width: 100%; margin-top: 4px; }
  .other { display: flex; flex-direction: row; align-items: center; gap: 7px; }
  .other input { margin: 0; accent-color: var(--green); }
  .result:hover { background: var(--glass-hi); }
  .result.sel { background: var(--select); border-color: rgba(61, 220, 151, 0.35); }
  .result img, .noicon { width: 40px; height: 40px; border-radius: 8px; flex: none; object-fit: cover; }
  .noicon { display: grid; place-items: center; background: var(--panel2); font-weight: 700; }
  .rtext { min-width: 0; }
  .rtitle { font-weight: 600; }
  .ok { color: var(--green); margin-right: 4px; }
  .clip { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .more { margin: 8px auto; }
  .details { width: 400px; flex: none; border-left: 1px solid var(--line); padding: 16px; display: flex; flex-direction: column; gap: 8px; min-height: 0; overflow: auto; }
  .details > * { flex-shrink: 0; }
  .actions { display: flex; gap: 6px; position: sticky; bottom: -16px; margin-bottom: -16px; padding: 8px 0 16px; background: #0c0f1c; }
  .actions .install { flex: 1; }
  .head { display: flex; gap: 12px; align-items: center; }
  .head img { width: 64px; height: 64px; border-radius: 12px; object-fit: cover; }
  .dtitle { font-size: 17px; font-weight: 700; }
  .meta { font-size: 12px; line-height: 1.5; }
  .links { display: grid; grid-template-columns: 1fr 1fr; gap: 4px; }
  .links button { padding: 6px 8px; font-size: 13px; }
  .desc { flex: 1 1 0; min-height: 90px; overflow: auto; white-space: pre-wrap; font-size: 13px; line-height: 1.5; user-select: text; padding-right: 4px; }
  .install { padding: 10px; }
  label { color: var(--muted); font-size: 13px; display: flex; flex-direction: column; gap: 4px; }
  .msg { margin: 0; font-size: 13px; color: var(--green); }
  .msg.err, .info.err { color: var(--red); }
  .info { flex: 1; font-size: 12px; color: var(--muted); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .muted { color: var(--muted); font-size: 12px; }
  .small { font-size: 12px; }
</style>
