// Scraped serienstream.to-Daten für das Netflix-Mockup.
// Nutzung: node scrape.mjs  (lädt Bilder nach img/ + schreibt data.js)
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const imgDir = path.join(__dirname, 'img');
fs.mkdirSync(imgDir, { recursive: true });

const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36';

async function get(url) {
  const r = await fetch(url, { headers: { 'User-Agent': UA, 'Accept-Language': 'de-DE,de;q=0.9,en;q=0.6' } });
  if (!r.ok) throw new Error(`${r.status} ${url}`);
  return await r.text();
}

const norm = (s) => s.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '');

// ---------- 1) Homepage: tile-md Backdrops + Alt-Titel ----------
const home = await get('https://serienstream.to/');
const tiles = new Map(); // slug -> {title, file}
for (const m of home.matchAll(/<img[^>]*src="(\/media\/images\/backdrop\/tile-md\/[^"]+)"[^>]*alt="([^"]*)"/g)) {
  const url = m[1];
  const alt = m[2].replace(/\s*backdrop\s*$/i, '').trim();
  if (!alt) continue;
  const slug = norm(alt);
  const file = path.basename(url.split('?')[0]) + '.jpg';
  if (!tiles.has(slug)) tiles.set(slug, { slug, title: alt, file });
}
// Fallback falls Attribut-Reihenfolge abweicht: alle tile-md-URLs sammeln
if (tiles.size === 0) {
  console.log('WARNUNG: kein <img src=... alt=...>-Match. Struktur-Sample:');
  const i = home.indexOf('tile-md');
  console.log(home.slice(Math.max(0, i - 200), i + 300));
}

// ---------- 2) /serien: komplette Titel-Liste (Such-Index) ----------
const listPage = await get('https://serienstream.to/serien');
const searchList = [];
for (const m of listPage.matchAll(/<li class="series-item"[^>]*>\s*<a href="\/serie\/([^"]+)"[^>]*>([^<]+)<\/a>/g)) {
  searchList.push({ slug: m[1], title: m[2].trim() });
}
console.log(`Such-Index: ${searchList.length} Serien`);

// ---------- 3) Episode-Daten: Dexter (echt) ----------
async function scrapeSeries(slug) {
  const page = await get(`https://serienstream.to/serie/${slug}`);
  const eps = [];
  for (const m of page.matchAll(/href="\/serie\/[^"]+\/staffel-(\d+)\/episode-(\d+)"/g)) {
    const key = `${m[1]}-${m[2]}`;
    if (!eps.find((e) => e.key === key)) eps.push({ key, season: +m[1], num: +m[2] });
  }
  eps.sort((a, b) => a.season - b.season || a.num - b.num);
  // Episodendetails holen (Titel + Beschreibung aus <title>/meta)
  for (const e of eps.slice(0, 12)) {
    try {
      const ep = await get(`https://serienstream.to/serie/${slug}/staffel-${e.season}/episode-${e.num}`);
      const t = ep.match(/<title>([^<]+)<\/title>/);
      const d = ep.match(/<meta name="description" content="([^"]+)"/);
      let title = t ? t[1] : '';
      title = title.replace(/\s*[–|-]\s*(SerienStream|S\.to|serienstream).*$/i, '').trim();
      // Wenn der Titel nur "Folge N"-ähnliches enthält, lassen wir ihn stehen
      e.title = title || `Folge ${e.num}`;
      e.desc = d ? d[1] : '';
    } catch { /* ignore */ }
    await new Promise((r) => setTimeout(r, 150));
  }
  return eps;
}

const dexterEps = await scrapeSeries('dexter-wiedererwachen');
console.log(`Dexter: ${dexterEps.length} Episoden, Titel-Beispiel: "${dexterEps[0]?.title}"`);

// ---------- 4) Bilder runterladen ----------
let downloaded = 0;
for (const item of tiles.values()) {
  const dest = path.join(imgDir, item.file);
  if (fs.existsSync(dest) && fs.statSync(dest).size > 5000) { downloaded++; continue; }
  // URL aus der Homepage extrahieren (tile-md-Pfad inkl. Query)
  const m = home.match(new RegExp(`src="(/media/images/backdrop/tile-md/[^"]*${item.file.replace('.jpg', '')}[^"]*)"`));
  if (!m) continue;
  const url = 'https://serienstream.to' + m[1].replace(/&amp;/g, '&');
  const r = await fetch(url, { headers: { 'User-Agent': UA } });
  if (!r.ok) { console.log(`  fail ${item.file}: ${r.status}`); continue; }
  const buf = Buffer.from(await r.arrayBuffer());
  if (buf.length > 5000) { fs.writeFileSync(dest, buf); downloaded++; }
}
console.log(`Bilder: ${downloaded}/${tiles.size}`);

// ---------- 5) Daten konsolidieren + data.js schreiben ----------
const searchBySlug = new Map(searchList.map((s) => [norm(s.slug), s]));
const items = [];
for (const t of tiles.values()) {
  const match = searchBySlug.get(t.slug);
  items.push({
    slug: match ? match.slug : t.slug,
    title: match ? match.title : t.title,
    img: 'img/' + t.file,
  });
}
// Serien ohne Bild aus der Suchliste als Text-Karten ergänzen (erste 40)
const haveSlugs = new Set(items.map((i) => norm(i.slug)));
let extra = 0;
for (const s of searchList) {
  if (extra >= 40) break;
  if (haveSlugs.has(norm(s.slug))) continue;
  items.push({ slug: s.slug, title: s.title, img: null });
  extra++;
}

const data = {
  items,
  searchList: searchList.map((s) => ({ slug: s.slug, title: s.title })),
  series: {
    'dexter-wiedererwachen': {
      title: 'Dexter: Wiedererwachen',
      episodes: dexterEps,
    },
  },
};
fs.writeFileSync(path.join(__dirname, 'data.js'), 'window.DATA = ' + JSON.stringify(data, null, 1) + ';\n');
console.log(`data.js: ${(fs.statSync(path.join(__dirname, 'data.js')).size / 1024).toFixed(0)} KB, ${items.length} Karten`);