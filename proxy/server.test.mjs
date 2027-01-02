import test from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import { createProxy } from "./server.mjs";

const KEY = "$2a$10$tajny-klucz-testowy";
const big = Buffer.alloc(3_000_000, 7);
const listen = (s) => new Promise((r) => s.listen(0, "127.0.0.1", () => r(`http://127.0.0.1:${s.address().port}`)));

async function setup(t, opts = {}) {
  const seen = [];
  const logs = [];
  const fake = http.createServer(async (req, res) => {
    let body = "";
    for await (const c of req) body += c;
    seen.push({ method: req.method, url: req.url, key: req.headers["x-api-key"], body });
    if (req.url.includes("/files/redir/")) return res.writeHead(302, { location: "https://mediafilez.forgecdn.net/files/1/2/a.jar" }).end();
    if (req.url.includes("/files/zly/")) return res.writeHead(302, { location: "https://evil.example/files/a.jar" }).end();
    if (req.url.includes("/files/")  && req.url.endsWith(".jar")) return res.writeHead(200, { "content-length": big.length }).end(big);
    if (req.url === "/v1/mods/403") return res.writeHead(403).end("odmowa");
    res.writeHead(200, { "content-type": "application/json", "x-odbicie": req.headers["x-api-key"] }).end('{"data":[]}');
  });
  const up = await listen(fake);
  const proxy = createProxy({ key: KEY, api: up, cdnUrl: (h, p) => `${up}/${h}${p}`, log: (l) => logs.push(l), ...opts });
  const base = await listen(proxy);
  t.after(() => { for (const s of [proxy, fake]) { s.closeAllConnections(); s.close(); } });
  return { base, seen, logs };
}

test("wyszukiwanie: dokleja klucz, wymusza Minecraft, usuwa obce parametry", async (t) => {
  const { base, seen, logs } = await setup(t);
  const r = await fetch(`${base}/v1/mods/search?gameId=1&classId=6&searchFilter=jei%20x&obcy=1`);
  assert.equal(r.status, 200);
  const q = new URL(seen[0].url, "http://x").searchParams;
  assert.deepEqual([q.get("gameId"), q.get("classId"), q.get("searchFilter"), q.get("obcy")], ["432", "6", "jei x", null]);
  assert.equal(seen[0].key, KEY);
  assert.ok(!JSON.stringify([...r.headers]).includes(KEY) && !logs.join().includes(KEY));
});

test("listy ID przechodzą, śmieci nie", async (t) => {
  const { base, seen } = await setup(t);
  const post = (p, b) => fetch(base + p, { method: "POST", body: b });
  assert.equal((await post("/v1/mods/files", '{"fileIds":[1,2],"x":1}')).status, 200);
  assert.equal(seen[0].body, '{"fileIds":[1,2]}');
  assert.equal((await post("/v1/mods", '{"modIds":["a"]}')).status, 400);
  assert.equal((await post("/v1/fingerprints", '{"fingerprints":[3608199863]}')).status, 200);
  assert.equal((await post("/v1/mods", "nie json")).status, 400);
  assert.equal((await post("/v1/mods", "x".repeat(70_000))).status, 413);
  assert.equal(seen.length, 2);
});

test("inne adresy i metody są blokowane", async (t) => {
  const { base, seen } = await setup(t);
  for (const p of ["/", "/v1/games", "/v1/mods/1/files/2", "/v1/mods/abc", "/cdn/evil.example/files/a.jar", "/cdn/evilforgecdn.net/files/a.jar", "/cdn/edge.forgecdn.net/inne/a.jar"])
    assert.equal((await fetch(base + p)).status, 404, p);
  assert.equal((await fetch(`${base}/v1/mods/1`, { method: "DELETE" })).status, 404);
  assert.equal(seen.length, 0);
});

test("pobieranie pliku, także po przekierowaniu w obrębie CurseForge", async (t) => {
  const { base, seen } = await setup(t);
  for (const p of ["/cdn/edge.forgecdn.net/files/1/2/a%20b.jar", "/cdn/edge.forgecdn.net/files/redir/a.jar"]) {
    const r = await fetch(base + p);
    assert.equal(r.status, 200);
    assert.ok(Buffer.from(await r.arrayBuffer()).equals(big));
  }
  assert.equal(seen[0].url, "/edge.forgecdn.net/files/1/2/a%20b.jar");
  assert.ok(seen.every((s) => s.key === KEY));
});

test("przekierowanie na obcy serwer nie dostaje klucza", async (t) => {
  const { base, seen } = await setup(t);
  assert.equal((await fetch(`${base}/cdn/edge.forgecdn.net/files/zly/a.jar`)).status, 502);
  assert.equal(seen.length, 1);
});

test("odrzucony klucz to błąd serwera", async (t) => {
  const { base, logs } = await setup(t);
  assert.equal((await fetch(`${base}/v1/mods/403`)).status, 502);
  assert.ok(logs.some((l) => l.includes("Sprawdź klucz")));
});

test("limit zapytań liczony osobno dla każdego gracza", async (t) => {
  const { base } = await setup(t, { apiPerMinute: 2, trustProxy: true });
  const get = (ip) => fetch(`${base}/v1/mods/1`, { headers: { "cf-connecting-ip": ip } }).then((r) => r.status);
  assert.deepEqual([await get("1.1.1.1"), await get("1.1.1.1"), await get("1.1.1.1"), await get("2.2.2.2")], [200, 200, 429, 200]);
});
