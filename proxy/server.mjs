// Pośrednik CurseForge dla Zorza Client. Klucz API zostaje na tym serwerze; launcher go nie zna.
// Przepuszcza tylko zapytania, których launcher używa. Bez zewnętrznych bibliotek (Node 22+).
import http from "node:http";
import fs from "node:fs";
import { Readable } from "node:stream";
import { pipeline } from "node:stream/promises";
import { pathToFileURL } from "node:url";

const MINECRAFT = "432";
const SEARCH_PARAMS = new Set(["classId", "gameVersion", "modLoaderType", "searchFilter", "sortField", "sortOrder", "index", "pageSize"]);
const FILES_PARAMS = new Set(["gameVersion", "modLoaderType", "index", "pageSize"]);
const MAX_BODY = 64 * 1024;

const isCdnHost = (h) => h === "forgecdn.net" || h.endsWith(".forgecdn.net");

class HttpError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

function limiter(max, windowMs) {
  const hits = new Map();
  const timer = setInterval(() => {
    const now = Date.now();
    for (const [k, v] of hits) if (v.reset <= now) hits.delete(k);
  }, windowMs);
  timer.unref();
  return (key) => {
    const now = Date.now();
    let e = hits.get(key);
    if (!e || e.reset <= now) hits.set(key, (e = { n: 0, reset: now + windowMs }));
    if (++e.n > max) throw new HttpError(429, "Too many requests, try again later");
  };
}

function pick(url, allowed) {
  const out = new URLSearchParams();
  for (const [k, v] of url.searchParams) if (allowed.has(k) && v.length <= 200) out.set(k, v);
  return out;
}

async function readIds(req, field) {
  const chunks = [];
  let size = 0;
  for await (const c of req) {
    if ((size += c.length) > MAX_BODY) throw new HttpError(413, "Request too large");
    chunks.push(c);
  }
  let ids;
  try {
    ids = JSON.parse(Buffer.concat(chunks).toString("utf8"))[field];
  } catch {
    throw new HttpError(400, "Invalid JSON");
  }
  if (!Array.isArray(ids) || !ids.length || ids.length > 5000 || !ids.every((i) => Number.isSafeInteger(i) && i > 0))
    throw new HttpError(400, `Invalid ${field}`);
  return JSON.stringify({ [field]: ids });
}

export function createProxy({ key, api = "https://api.curseforge.com", cdnUrl = (host, path) => `https://${host}${path}`,
  trustProxy = false, apiPerMinute = 120, filesPer10Min = 1500, log = console.log }) {
  if (!key) throw new Error("Brak klucza API CurseForge");
  const apiLimit = limiter(apiPerMinute, 60_000);
  const fileLimit = limiter(filesPer10Min, 600_000);

  // Czas oczekiwania dotyczy nagłówków; samo pobieranie pliku może trwać dłużej.
  async function upstream(url, init, gone) {
    const ctl = new AbortController();
    const abort = () => ctl.abort();
    gone.addEventListener("abort", abort, { once: true });
    const timer = setTimeout(abort, 30_000);
    try {
      return await fetch(url, { ...init, redirect: "manual", signal: ctl.signal, headers: { "accept-encoding": "identity", ...init.headers } });
    } catch {
      throw new HttpError(502, "CurseForge is not responding");
    } finally {
      clearTimeout(timer);
    }
  }

  async function callApi(req, url) {
    const headers = { "x-api-key": key, accept: "application/json" };
    const p = url.pathname;
    if (req.method === "GET") {
      if (p === "/v1/mods/search") {
        const q = pick(url, SEARCH_PARAMS);
        q.set("gameId", MINECRAFT);
        return [`${p}?${q}`, { headers }];
      }
      if (/^\/v1\/mods\/\d{1,12}(\/description)?$/.test(p)) return [p, { headers }];
      if (/^\/v1\/mods\/\d{1,12}\/files$/.test(p)) return [`${p}?${pick(url, FILES_PARAMS)}`, { headers }];
    } else if (req.method === "POST") {
      const field = { "/v1/mods": "modIds", "/v1/mods/files": "fileIds", "/v1/fingerprints": "fingerprints" }[p];
      if (field) return [p, { method: "POST", body: await readIds(req, field), headers: { ...headers, "content-type": "application/json" } }];
    }
    throw new HttpError(404, "Not found");
  }

  async function callCdn(req, url, gone) {
    const m = /^\/cdn\/([a-z0-9.-]+)(\/files\/.+)$/.exec(url.pathname);
    if (req.method !== "GET" || !m || !isCdnHost(m[1])) throw new HttpError(404, "Not found");
    let [, host, path] = m;
    for (let hop = 0; hop < 4; hop++) {
      const res = await upstream(cdnUrl(host, path), { headers: { "x-api-key": key } }, gone);
      if (res.status < 300 || res.status > 399 || !res.headers.get("location")) return res;
      await res.body?.cancel();
      // klucz idzie dalej tylko do serwerów plików CurseForge
      const next = new URL(res.headers.get("location"), `https://${host}${path}`);
      if (next.protocol !== "https:" || !isCdnHost(next.hostname)) throw new HttpError(502, "Unexpected redirect");
      host = next.hostname;
      path = next.pathname + next.search;
    }
    throw new HttpError(502, "Too many redirects");
  }

  return http.createServer(async (req, res) => {
    const start = Date.now();
    const gone = new AbortController();
    res.on("close", () => gone.abort());
    let path = "?";
    try {
      const url = new URL(req.url, "http://proxy");
      path = url.pathname;
      if (path === "/health") {
        res.writeHead(200, { "content-type": "application/json" }).end('{"ok":true}');
        return;
      }
      const ip = (trustProxy && req.headers["cf-connecting-ip"]) || req.socket.remoteAddress;
      let up;
      if (path.startsWith("/cdn/")) {
        fileLimit(ip);
        up = await callCdn(req, url, gone.signal);
      } else {
        apiLimit(ip);
        const [target, init] = await callApi(req, url);
        up = await upstream(api + target, init, gone.signal);
      }
      const headers = { "x-content-type-options": "nosniff" };
      for (const h of ["content-type", "content-length"]) if (up.headers.get(h)) headers[h] = up.headers.get(h);
      // odrzucony klucz to problem serwera, nie gracza
      if (up.status === 401 || up.status === 403) {
        await up.body?.cancel();
        log(`UWAGA: CurseForge odrzucił zapytanie (${up.status}). Sprawdź klucz API.`);
        throw new HttpError(502, "CurseForge rejected the server's request");
      }
      res.writeHead(up.status, headers);
      if (up.body) await pipeline(Readable.fromWeb(up.body), res);
      else res.end();
    } catch (e) {
      const status = e instanceof HttpError ? e.status : 500;
      if (res.headersSent) res.destroy();
      else res.writeHead(status, { "content-type": "application/json", connection: "close" }).end(JSON.stringify({ error: status === 500 ? "Server error" : e.message }));
      if (status === 500 && !gone.signal.aborted) log(`BŁĄD: ${e.name}: ${e.message}`);
    } finally {
      if (path !== "/health") log(`${req.method} ${path} ${res.statusCode} ${Date.now() - start}ms`);
    }
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const file = process.env.CURSEFORGE_API_KEY_FILE;
  const key = (file ? fs.readFileSync(file, "utf8") : process.env.CURSEFORGE_API_KEY || "").replace(/^\uFEFF/, "").trim();
  const port = Number(process.env.PORT || 8787);
  const server = createProxy({ key, trustProxy: process.env.TRUST_CF_HEADER === "1" });
  server.listen(port, () => console.log(`Pośrednik CurseForge działa na porcie ${port}`));
  for (const sig of ["SIGTERM", "SIGINT"]) process.on(sig, () => { server.close(() => process.exit(0)); server.closeIdleConnections(); setTimeout(() => process.exit(0), 5000).unref(); });
}
