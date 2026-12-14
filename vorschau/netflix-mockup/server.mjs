#!/usr/bin/env node
/**
 * SerienStream Mockup-Server
 * =========================
 * 1) Statische Auslieferung des Mockups (http://localhost:8787)
 * 2) GET /resolve?slug=&season=&ep=  →  echte HLS-URL von serienstream.to
 *    Kette: Episode-Seite → data-play-url (VOE) → /r?t= → voe.sx → allison-Player
 *           → Headless-Edge decodiert die Quelle → jwplayer().getPlaylist() → m3u8
 *    (URLs sind ~4h gültig → Cache)
 * 3) GET /proxy?url=...  →  Streaming-Fallback (CORS/Hotlink-Umgehung), m3u8-Rewriting
 * 4) GET /health
 *
 * Start:  node server.mjs [--no-open] [--port 8787]
 */
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { spawn, execSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import os from 'node:os';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const PORT = (() => { const i = process.argv.indexOf('--port'); return i > 0 ? +process.argv[i + 1] : 8787; })();
const AUTO_OPEN = !process.argv.includes('--no-open');

const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const log = (...a) => console.log(`[${new Date().toISOString().slice(11, 19)}]`, ...a);

/* ================= Resolver-Kette (serienstream → m3u8) ================= */

const cache = new Map();          // "slug|season|ep" → { file, expiresAt, title }
const negCache = new Map();       // kurze Negativ-Caches gegen Klick-Salven

async function fetchText(url, headers = {}) {
  const r = await fetch(url, { headers: { 'User-Agent': UA, 'Accept-Language': 'de-DE,de;q=0.9', ...headers } });
  return { status: r.status, text: await r.text(), headers: r.headers, url: r.url };
}

/** Alle Watch-Links einer Episode-Seite parsen (Button-Elemente mit data-play-url) */
function parsePlayLinks(html) {
  const links = [];
  const re = /<\w+\b[^>]*data-play-url="([^"]+)"[^>]*>/g;
  for (const m of html.matchAll(re)) {
    const tag = m[0];
    const prov = (tag.match(/data-provider-name="([^"]*)"/) || [])[1] || '';
    const lang = (tag.match(/data-language-label="([^"]*)"/) || [])[1] || '';
    links.push({ url: m[1].replace(/&amp;/g, '&'), prov, lang });
  }
  return links;
}

/** Episode-Seite → bevorzugte Play-URL (VOE Deutsch > VOE > Dood Deutsch > erster Link) */
async function getEpisodePlayUrl(slug, season, ep) {
  const page = await fetchText(`https://serienstream.to/serie/${slug}/staffel-${season}/episode-${ep}`);
  if (page.status !== 200) throw new Error(`Episode-Seite: HTTP ${page.status}`);
  const links = parsePlayLinks(page.text);
  if (!links.length) throw new Error('Keine data-play-url-Links auf der Episode-Seite');
  const pick =
    links.find((l) => /voe/i.test(l.prov) && /deutsch/i.test(l.lang)) ||
    links.find((l) => /voe/i.test(l.prov)) ||
    links.find((l) => /dood/i.test(l.prov) && /deutsch/i.test(l.lang)) ||
    links[0];
  log(`  Links: ${links.map((l) => `${l.prov}/${l.lang}`).join(', ')} → gewählt: ${pick.prov}/${pick.lang}`);
  return pick;
}

/** /r?t= → 302-Location (voe.sx/e/CODE o. ä.) */
async function followRedirectGate(playUrl) {
  const url = playUrl.startsWith('http') ? playUrl : 'https://serienstream.to' + playUrl;
  const r = await fetch(url, {
    headers: { 'User-Agent': UA, 'Referer': 'https://serienstream.to/' },
    redirect: 'manual',
  });
  const loc = r.headers.get('location');
  if (!loc) throw new Error(`Redirect-Gate ohne Location (Status ${r.status})`);
  return new URL(loc, url).href;
}

/** voe-Embed-Seite → echter Player-Host (JS-Redirect extrahieren) */
async function extractPlayerTarget(voeUrl) {
  const page = await fetchText(voeUrl, { 'Referer': 'https://serienstream.to/' });
  const m = page.text.match(/window\.location\.href\s*=\s*['"]([^'"]+)['"]/);
  const target = m ? m[1] : voeUrl;
  log(`  voe.sx → Player-Target: ${target}`);
  return target;
}

/* ================= Headless-Browser (Edge/Chrome) ================= */

let BR = null; // { proc, port, ws, cdp, profileDir }

function findBrowserExe() {
  const candidates = [
    process.env.PUBLIC ? null : 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
    'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe',
    'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
    'C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe',
    `${process.env.LOCALAPPDATA}\\Microsoft\\Edge\\Application\\msedge.exe`,
  ].filter(Boolean);
  for (const c of candidates) if (fs.existsSync(c)) return c;
  throw new Error('Kein Edge/Chrome gefunden — Resolve braucht einen Browser');
}

async function devtoolsUp(port) {
  try {
    const r = await fetch(`http://127.0.0.1:${port}/json/version`, { signal: AbortSignal.timeout(1500) });
    return r.ok;
  } catch { return false; }
}

async function findFreePort() {
  const net = await import('node:net');
  return new Promise((res, rej) => {
    const s = net.createServer();
    s.once('error', rej);
    s.listen(0, '127.0.0.1', () => { const port = s.address().port; s.close(() => res(port)); });
  });
}

async function ensureBrowser() {
  if (BR && BR.proc && BR.proc.exitCode === null && await devtoolsUp(BR.port)) return BR;
  // alten Prozess aufräumen
  if (BR && BR.proc) { try { BR.proc.kill(); } catch {} await sleep(400); }
  const exe = findBrowserExe();
  // Einzigartiges Profil pro Server-Start (kein Konflikt mit Zombie-Instanzen)
  const profileDir = path.join(os.tmpdir(), 'ss-mockup-resolver-' + process.pid);
  try { fs.rmSync(profileDir, { recursive: true, force: true }); } catch {}
  fs.mkdirSync(profileDir, { recursive: true });
  const port = await findFreePort();
  const args = [
    '--headless=new', `--remote-debugging-port=${port}`, `--user-data-dir=${profileDir}`,
    '--no-first-run', '--no-default-browser-check', '--disable-gpu', '--disable-extensions',
    '--mute-audio', '--window-size=1280,720', 'about:blank',
  ];
  log(`  Starte Headless-Browser: ${path.basename(exe)} (Port ${port})`);
  const proc = spawn(exe, args, { detached: false, stdio: 'ignore' });
  BR = { proc, port, profileDir };
  for (let i = 0; i < 40; i++) { if (await devtoolsUp(port)) break; await sleep(500); if (proc.exitCode !== null) throw new Error('Browser-start fehlgeschlagen'); }
  if (!await devtoolsUp(port)) { try { proc.kill(); } catch {} throw new Error('DevTools nicht erreichbar nach 20s'); }
  // Page-Target holen
  const list = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
  let target = list.find((t) => t.type === 'page');
  if (!target) {
    const nr = await fetch(`http://127.0.0.1:${port}/json/new?about:blank`, { method: 'PUT' });
    target = await nr.json();
  }
  // WebSocket-Verbindung
  const ws = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error('WS-Fehler')); });
  let msgId = 0;
  const pending = new Map();
  ws.onmessage = (ev) => {
    let m; try { m = JSON.parse(typeof ev.data === 'string' ? ev.data : ev.data.toString()); } catch { return; }
    if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
  };
  const cdp = {
    send(method, params = {}) {
      return new Promise((res, rej) => {
        const id = ++msgId;
        pending.set(id, (m) => (m.error ? rej(new Error(method + ': ' + m.error.message)) : res(m.result)));
        const t = setTimeout(() => { if (pending.has(id)) { pending.delete(id); rej(new Error(method + ' Timeout')); } }, 30000);
        const orig = pending.get(id);
        pending.set(id, (m) => { clearTimeout(t); orig(m); });
        ws.send(JSON.stringify({ id, method, params }));
      });
    },
  };
  BR.ws = ws; BR.cdp = cdp; BR.targetId = target.id;
  log('  Browser bereit ✓');
  return BR;
}

const POLL_EXPR = `(function(){try{
  var p = window.jwplayer && window.jwplayer();
  if (!p) return 'WAIT';
  var pl = p.getPlaylist && p.getPlaylist();
  if (pl && pl.length && pl[0] && pl[0].file && /^https?:/.test(pl[0].file)) return pl[0].file;
  return 'WAIT';
} catch(e) { return 'ERR:' + (e && e.message || e); }})()`;

/** Player-URL im Headless-Browser öffnen → decodierte m3u8 abwarten */
async function resolveInBrowser(playerUrl, timeoutMs = 75000) {
  const b = await ensureBrowser();
  log(`  Navigiere: ${playerUrl.slice(0, 90)}`);
  await b.cdp.send('Page.navigate', { url: playerUrl });
  const start = Date.now();
  let lastErr = '';
  while (Date.now() - start < timeoutMs) {
    await sleep(1500);
    try {
      const r = await b.cdp.send('Runtime.evaluate', { expression: POLL_EXPR, returnByValue: true });
      const v = r && r.result && r.result.value;
      if (v && /^https?:/.test(v)) { log(`  ✓ m3u8 nach ${((Date.now() - start) / 1000).toFixed(1)}s`); return v; }
      if (v && typeof v === 'string' && v.startsWith('ERR')) { lastErr = v; log(`  evaluate-Fehler: ${v} (warte weiter…)`); }
    } catch (e) {
      lastErr = e.message;
      log(`  Poll-Fehler: ${e.message} — Browser evtl. neu`);
      try { if (BR && BR.proc) BR.proc.kill(); } catch {}
      BR = null; // beim nächsten Mal neu aufbauen
      try { const b2 = await ensureBrowser(); await b2.cdp.send('Page.navigate', { url: playerUrl }); } catch {}
    }
  }
  throw new Error(`Resolve-Timeout nach ${timeoutMs / 1000}s (${lastErr || 'kein Playlist-Fund'})`);
}

/** Komplette Kette: Episode → m3u8 (mit Cache) */
async function resolveEpisode(slug, season, ep) {
  const key = `${slug}|${season}|${ep}`;
  const hit = cache.get(key);
  if (hit && Date.now() < hit.expiresAt) { log(`  Cache-Treffer (${key})`); return hit; }
  const neg = negCache.get(key);
  if (neg && Date.now() < neg.until) throw new Error(neg.msg);

  try {
    const link = await getEpisodePlayUrl(slug, season, ep);
    const gate = await followRedirectGate(link.url);
    log(`  Redirect-Gate → ${gate}`);
    const target = await extractPlayerTarget(gate);
    const file = await resolveInBrowser(target);
    // Ablauf aus URLParametern (s=Start, e=TTL in s)
    let expiresAt = Date.now() + 3.5 * 3600 * 1000;
    try {
      const u = new URL(file);
      const s = +u.searchParams.get('s'), e = +u.searchParams.get('e');
      if (s && e) expiresAt = (s + e - 600) * 1000;
    } catch {}
    const entry = { file, expiresAt, provider: link.prov, lang: link.lang };
    cache.set(key, entry);
    return entry;
  } catch (e) {
    negCache.set(key, { until: Date.now() + 60000, msg: e.message });
    throw e;
  }
}

// Serialize: nur ein Resolve gleichzeitig (ein Browser-Target)
let chain = Promise.resolve();
function queuedResolve(...args) {
  const p = chain.then(() => resolveEpisode(...args), () => resolveEpisode(...args));
  chain = p.catch(() => {});
  return p;
}

/* ================= Streaming-Proxy (Fallback) ================= */

async function proxyStream(req, res, targetUrl) {
  let u;
  try { u = new URL(targetUrl); } catch { res.writeHead(400).end('bad url'); return; }
  const headers = { 'User-Agent': UA, 'Referer': 'https://allisonargueworker.com/', 'Origin': 'https://allisonargueworker.com' };
  if (req.headers.range) headers.range = req.headers.range;
  let up;
  try { up = await fetch(u.href, { headers, redirect: 'follow' }); }
  catch (e) { res.writeHead(502).end('proxy fetch: ' + e.message); return; }
  const ct = up.headers.get('content-type') || '';
  if (ct.includes('mpegurl') || u.pathname.endsWith('.m3u8')) {
    const body = await up.text();
    const base = u.href;
    const rewritten = body.split(/\r?\n/).map((line) => {
      const t = line.trim();
      if (!t || t.startsWith('#')) {
        // URI="..." in MEDIA-Zeilen mitrewriten
        return line.replace(/URI="([^"]+)"/g, (_, uri) => `URI="${'/proxy?url=' + encodeURIComponent(new URL(uri, base).href)}"`);
      }
      return '/proxy?url=' + encodeURIComponent(new URL(t, base).href);
    }).join('\n');
    res.writeHead(200, { 'Content-Type': 'application/vnd.apple.mpegurl', 'Access-Control-Allow-Origin': '*', 'Cache-Control': 'no-store' });
    res.end(rewritten);
    return;
  }
  res.writeHead(up.status, {
    'Content-Type': ct || 'application/octet-stream',
    'Access-Control-Allow-Origin': '*',
    'Cache-Control': 'no-store',
    ...(up.headers.get('content-length') ? { 'Content-Length': up.headers.get('content-length') } : {}),
    ...(up.headers.get('content-range') ? { 'Content-Range': up.headers.get('content-range') } : {}),
  });
  if (up.body) {
    const reader = up.body.getReader();
    const pump = async () => {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        if (!res.write(Buffer.from(value))) await new Promise((r) => res.once('drain', r));
      }
      res.end();
    };
    pump().catch(() => res.end());
  } else res.end();
}

/* ================= Statischer Server ================= */

const MIME = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8', '.json': 'application/json', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg',
  '.png': 'image/png', '.svg': 'image/svg+xml', '.webp': 'image/webp', '.ico': 'image/x-icon', '.md': 'text/plain; charset=utf-8',
};

const server = http.createServer(async (req, res) => {
  const u = new URL(req.url, `http://localhost:${PORT}`);
  const p = u.pathname;

  // CORS für API
  if (p === '/resolve' || p === '/proxy' || p === '/health') res.setHeader('Access-Control-Allow-Origin', '*');

  try {
    if (p === '/health') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      return res.end(JSON.stringify({ ok: true, cache: cache.size }));
    }

    if (p === '/resolve') {
      const slug = (u.searchParams.get('slug') || '').replace(/[^a-z0-9\-]/gi, '');
      const season = Math.max(1, +(u.searchParams.get('season') || 1));
      const ep = Math.max(1, +(u.searchParams.get('ep') || 1));
      if (!slug) { res.writeHead(400, { 'Content-Type': 'application/json' }); return res.end(JSON.stringify({ ok: false, error: 'slug fehlt' })); }
      log(`Resolve: ${slug} S${season}E${ep}`);
      try {
        const r = await queuedResolve(slug, season, ep);
        res.writeHead(200, { 'Content-Type': 'application/json' });
        return res.end(JSON.stringify({ ok: true, ...r, cachedUntil: new Date(r.expiresAt).toISOString() }));
      } catch (e) {
        log(`Resolve-Fehler: ${e.message}`);
        res.writeHead(502, { 'Content-Type': 'application/json' });
        return res.end(JSON.stringify({ ok: false, error: e.message }));
      }
    }

    if (p === '/proxy') {
      const target = u.searchParams.get('url');
      if (!target) { res.writeHead(400).end('url fehlt'); return; }
      return proxyStream(req, res, target);
    }

    // Statisch
    let file = p === '/' ? '/index.html' : decodeURIComponent(p);
    const abs = path.join(__dirname, file);
    if (!abs.startsWith(__dirname)) { res.writeHead(403).end('forbidden'); return; }
    if (!fs.existsSync(abs) || !fs.statSync(abs).isFile()) {
      // SPA-Fallback: index.html
      const idx = path.join(__dirname, 'index.html');
      res.writeHead(200, { 'Content-Type': MIME['.html'], 'Cache-Control': 'no-store' });
      return res.end(fs.readFileSync(idx));
    }
    const ext = path.extname(abs).toLowerCase();
    res.writeHead(200, { 'Content-Type': MIME[ext] || 'application/octet-stream', 'Cache-Control': ext === '.html' ? 'no-store' : 'public, max-age=60' });
    fs.createReadStream(abs).pipe(res);
  } catch (e) {
    log('Server-Fehler:', e.message);
    try { res.writeHead(500).end('server error'); } catch {}
  }
});

/* ================= Start & Cleanup ================= */

server.listen(PORT, () => {
  log(`SerienStream-Mockup-Server: http://localhost:${PORT}`);
  log(`Resolver: /resolve?slug=dexter-wiedererwachen&season=1&ep=1`);
  if (AUTO_OPEN) {
    try { spawn('cmd.exe', ['/c', 'start', '', `http://localhost:${PORT}`], { detached: true, stdio: 'ignore' }).unref(); } catch {}
  }
});

function killBrowser() {
  if (!BR || !BR.proc) return;
  try {
    if (process.platform === 'win32') execSync(`taskkill /pid ${BR.proc.pid} /T /F`, { stdio: 'ignore', timeout: 8000 });
    else BR.proc.kill('SIGKILL');
  } catch { try { BR.proc.kill(); } catch {} }
  try { fs.rmSync(BR.profileDir, { recursive: true, force: true, maxRetries: 3 }); } catch {}
}

function shutdown() {
  log('Shutting down…');
  killBrowser();
  try { server.close(); } catch {}
  process.exit(0);
}
process.on('SIGINT', shutdown);
process.on('SIGTERM', shutdown);
process.on('exit', () => { killBrowser(); });