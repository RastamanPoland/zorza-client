<script>
  import { t } from "./i18n.svelte.js";

  // value: "latest", "latest-snapshot" albo numer; versions: [{ id, kind, date }] od najnowszej; onload: ponowne wczytanie listy
  let { value = $bindable("latest"), versions = [], onload, onchange } = $props();

  const TABS = () => [
    ["release", t("Releases", "Wydania")],
    ["snapshot", t("Snapshots", "Wstępne")],
    ["old_beta", t("Beta", "Beta")],
    ["old_alpha", t("Alpha", "Alfa")],
  ];
  const KIND = () => ({ release: t("release", "wydanie"), snapshot: t("snapshot", "wstępna"), old_beta: "beta", old_alpha: t("alpha", "alfa") });

  let open = $state(false);
  let query = $state("");
  let tab = $state("release");
  let limit = $state(60);
  let loading = $state(false);

  let newest = $derived(versions.find((v) => v.kind === "release")?.id);
  let newestAny = $derived(versions[0]?.id);
  // wyszukiwanie obejmuje wszystkie rodzaje naraz
  let found = $derived.by(() => {
    const q = query.trim().toLowerCase();
    return versions.filter((v) => (q ? v.id.toLowerCase().includes(q) : v.kind === tab));
  });
  let special = $derived(
    query.trim() ? [] :
    tab === "release" ? [["latest", t("Always the newest release", "Zawsze najnowsze wydanie"), newest]] :
    tab === "snapshot" ? [["latest-snapshot", t("Always the newest preview", "Zawsze najnowsza wstępna"), newestAny]] : [],
  );

  function label(v) {
    if (v === "latest") return `${t("Newest release", "Najnowsze wydanie")}${newest ? ` (${newest})` : ""}`;
    if (v === "latest-snapshot") return `${t("Newest preview", "Najnowsza wstępna")}${newestAny ? ` (${newestAny})` : ""}`;
    return v;
  }

  async function toggle() {
    open = !open;
    if (!open) return;
    query = "";
    limit = 60;
    tab = value === "latest-snapshot" ? "snapshot" : (versions.find((v) => v.id === value)?.kind ?? "release");
    if (!versions.length && onload) {
      loading = true;
      await onload();
      loading = false;
    }
  }

  function choose(v) {
    value = v;
    open = false;
    onchange?.(v);
  }
</script>

<div class="field">
  <button type="button" class="current" class:open onclick={toggle} aria-expanded={open}>
    <span>{label(value)}</span><span class="muted">{open ? "▴" : "▾"}</span>
  </button>
  {#if open}
    <div class="box">
      <input bind:value={query} oninput={() => (limit = 60)} placeholder={t("Search, e.g. 1.20.1 or b1.7.3", "Szukaj, np. 1.20.1 albo b1.7.3")}
        onkeydown={(e) => { if (e.key === "Enter") { e.preventDefault(); e.stopPropagation(); if (found.length && query.trim()) choose(found[0].id); } else if (e.key === "Escape") { e.stopPropagation(); open = false; } }} />
      <div class="kinds">
        {#each TABS() as [id, name]}
          <button type="button" class:on={!query.trim() && tab === id} onclick={() => { tab = id; query = ""; limit = 60; }}>{name}</button>
        {/each}
      </div>
      <div class="versions">
        {#each special as [id, name, now]}
          <button type="button" class:sel={value === id} onclick={() => choose(id)}><b>{name}</b><span class="muted">{now ?? ""}</span></button>
        {/each}
        {#each found.slice(0, limit) as v (v.id)}
          <button type="button" class:sel={value === v.id} onclick={() => choose(v.id)}>
            <span>{v.id}</span><span class="muted">{query.trim() ? KIND()[v.kind] + " · " : ""}{v.date}</span>
          </button>
        {/each}
        {#if found.length > limit}
          <button type="button" class="more" onclick={() => (limit += 200)}>{t("Show more", "Pokaż więcej")} ({found.length - limit})</button>
        {:else if !found.length}
          <p class="muted">{loading ? t("Loading versions…", "Wczytuję listę wersji…") : versions.length ? t("No such version.", "Nie ma takiej wersji.") : t("Could not load the list. Check the internet connection.", "Nie udało się wczytać listy. Sprawdź internet.")}</p>
        {/if}
      </div>
      {#if !query.trim() && tab !== "release"}
        <p class="muted note">
          {tab === "snapshot"
            ? t("Test versions can have bugs and damage worlds. Use a separate profile.", "Wersje testowe mogą mieć błędy i uszkodzić świat. Używaj osobnego profilu.")
            : t("Historical versions work without mod loaders. Sounds and skins may be missing.", "Wersje historyczne działają bez loaderów modów. Może brakować dźwięków i skinów.")}
        </p>
      {/if}
    </div>
  {/if}
</div>

<style>
  .field { margin-top: 5px; color: var(--text); font-size: 14px; }
  .muted { color: var(--muted); }
  .current { width: 100%; display: flex; justify-content: space-between; background: rgba(5, 7, 14, 0.7); padding: 9px 11px; text-align: left; }
  .current.open { border-color: var(--green); }
  .box { margin-top: 6px; padding: 8px; border: 1px solid var(--line); border-radius: 12px; background: rgba(5, 7, 14, 0.55); }
  input { display: block; width: 100%; padding: 8px 10px; font: inherit; color: var(--text); background: rgba(5, 7, 14, 0.7); border: 1px solid var(--line); border-radius: 9px; outline: none; }
  input:focus { border-color: var(--green); }
  .kinds { display: grid; grid-template-columns: repeat(4, 1fr); gap: 4px; margin: 7px 0; }
  .kinds button { padding: 6px 4px; font-size: 13px; }
  .kinds .on { background: rgba(61, 220, 151, 0.14); border-color: rgba(61, 220, 151, 0.35); }
  .versions { height: min(190px, 28vh); overflow: auto; display: flex; flex-direction: column; gap: 2px; }
  .versions button { flex: none; display: flex; justify-content: space-between; gap: 10px; padding: 6px 10px; background: none; border-color: transparent; text-align: left; }
  .versions button:hover { background: rgba(255, 255, 255, 0.06); }
  .versions .sel { background: var(--select); color: var(--green); }
  .versions .more { justify-content: center; color: var(--muted); }
  .versions p { margin: 8px 10px; }
  .note { margin: 7px 4px 1px; font-size: 12px; }
</style>
