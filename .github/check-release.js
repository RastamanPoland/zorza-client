// Sprawdza przed publikacją, czy aktualizację dostaną gracze na każdym systemie.
// Użycie: node check-release.js latest.json 0.11.2
const [file, version] = process.argv.slice(2);
const latest = JSON.parse(require("fs").readFileSync(file, "utf8"));
const missing = ["windows-x86_64", "linux-x86_64", "darwin-aarch64"].filter((k) => {
  const p = latest.platforms?.[k];
  return !p?.url || !p?.signature;
});
if (latest.version?.replace(/^v/, "") !== version || missing.length) {
  console.log(`::error::Wydanie niekompletne: wersja ${latest.version}, brakuje: ${missing.join(", ") || "nic"}`);
  process.exit(1);
}
console.log("Wydanie kompletne", version);
