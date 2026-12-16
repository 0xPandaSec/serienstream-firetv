// scrape-posters.mjs — holt echte Poster fuer beruehmte Serien und erweitert
// app/assets/catalog.json (items + genres). Nutzt og:image der Serienseite
// und laedt die 2x-tile-Variante (Fallback: tile-md, desktop, orig).
// Nutzung: node tools/scrape-posters.mjs
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const root = path.join(__dirname, '..');
const catalogPath = path.join(root, 'app', 'assets', 'catalog.json');
const imgDir = path.join(root, 'app', 'assets', 'img');
fs.mkdirSync(imgDir, { recursive: true });

const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36';

async function getBuf(url, asText) {
  const r = await fetch(url, { headers: { 'User-Agent': UA, 'Accept-Language': 'de-DE,de;q=0.9,en;q=0.6' } });
  if (!r.ok) throw new Error(`${r.status} ${url}`);
  const buf = Buffer.from(await r.arrayBuffer());
  if (asText) return buf.toString('utf8');
  return buf;
}

const norm = (s) => s.toLowerCase().replaceAll(/[^a-z0-9]+/g, '-').replaceAll(/(^-|-$)/g, '');

// ---------------------------------------------------------------- Katalog laden
const catalog = JSON.parse(fs.readFileSync(catalogPath, 'utf8'));
const searchList = catalog.searchList || [];
const bySlug = new Map();
for (const s of searchList) bySlug.set(norm(s.slug), s);
const existing = new Map(); // slug -> item
for (const it of (catalog.items || [])) existing.set(norm(it.slug), it);

// ---------------------------------------------------------------- Kuratierte Liste
// genres steuern die Themen-Reihen in der App:
//   crime|thriller|mystery -> "Thriller & Krimi"
//   scifi|fantasy|horror   -> "Sci-Fi, Fantasy & Horror"
//   action|adventure       -> "Action & Abenteuer"
//   doc|reality            -> "Doku & Reality"
const CURATED = [
  { t: 'Breaking Bad', g: ['crime', 'thriller'] },
  { t: 'Better Call Saul', g: ['crime', 'thriller'] },
  { t: 'Ozark', g: ['crime', 'thriller'] },
  { t: 'Mindhunter', g: ['crime', 'thriller'] },
  { t: 'Peaky Blinders', g: ['crime'] },
  { t: 'The Blacklist', g: ['crime', 'thriller'] },
  { t: 'Lucifer', g: ['crime'] },
  { t: 'Fargo', g: ['crime', 'thriller'] },
  { t: 'True Detective', g: ['crime', 'thriller', 'mystery'] },
  { t: 'Mare of Easttown', g: ['crime', 'mystery'] },
  { t: 'You', g: ['thriller'] },
  { t: 'Money Heist', g: ['action', 'thriller'] },
  { t: 'Narcos', g: ['crime'] },
  { t: 'Snowfall', g: ['crime'] },
  { t: 'Lincoln Lawyer', g: ['crime'] },
  { t: 'Slow Horses', g: ['thriller'] },
  { t: 'The Night Manager', g: ['thriller'] },
  { t: 'Bodyguard', g: ['thriller'] },
  { t: 'Reacher', g: ['action', 'thriller'] },
  { t: 'Tom Clancy\'s Jack Ryan', g: ['action', 'thriller'] },
  { t: 'Tatort', g: ['crime'] },
  { t: 'The Night Of', g: ['crime'] },
  { t: 'Mr. Mercedes', g: ['thriller'] },
  { t: 'Chernobyl', g: ['drama', 'thriller'] },
  { t: 'Stranger Things', g: ['scifi', 'fantasy', 'horror'] },
  { t: 'Dark', g: ['scifi', 'mystery'] },
  { t: '1899', g: ['scifi', 'mystery'] },
  { t: 'From', g: ['horror', 'mystery'] },
  { t: 'Fallout', g: ['scifi', 'action', 'adventure'] },
  { t: 'Severance', g: ['scifi', 'mystery'] },
  { t: 'Westworld', g: ['scifi'] },
  { t: 'Black Mirror', g: ['scifi', 'thriller'] },
  { t: 'The Witcher', g: ['fantasy', 'action', 'adventure'] },
  { t: 'House of the Dragon', g: ['fantasy'] },
  { t: 'The Last of Us', g: ['horror', 'drama'] },
  { t: 'Alice in Borderland', g: ['scifi', 'thriller'] },
  { t: 'Silo', g: ['scifi', 'mystery'] },
  { t: 'The Expanse', g: ['scifi'] },
  { t: 'Foundation', g: ['scifi'] },
  { t: 'Squid Game', g: ['thriller'] },
  { t: 'Attack on Titan', g: ['action', 'adventure', 'fantasy'] },
  { t: 'Wednesday', g: ['mystery', 'comedy'] },
  { t: 'American Horror Story', g: ['horror'] },
  { t: 'The Mandalorian', g: ['scifi', 'action', 'adventure'] },
  { t: 'Loki', g: ['scifi', 'fantasy', 'action'] },
  { t: 'WandaVision', g: ['scifi', 'action', 'comedy'] },
  { t: 'Vikings', g: ['action', 'adventure', 'drama'] },
  { t: 'The 100', g: ['scifi', 'action'] },
  { t: '24', g: ['action', 'thriller'] },
  { t: 'Vigil', g: ['thriller'] },
  { t: 'Succession', g: ['drama'] },
  { t: 'The Bear', g: ['drama', 'comedy'] },
  { t: 'The Crown', g: ['drama'] },
  { t: 'Tiger King', g: ['doc'] },
  { t: 'Wild Wild Country', g: ['doc'] },
  { t: 'Making a Murderer', g: ['doc', 'crime'] },
  { t: 'Our Planet', g: ['doc'] },
  { t: "What We Do in the Shadows", g: ['comedy', 'fantasy'] },
  { t: 'The Good Place', g: ['comedy', 'fantasy'] },
  { t: "Schitt's Creek", g: ['comedy'] },
  { t: 'Abbott Elementary', g: ['comedy'] },
  { t: 'Crash Landing on You', g: ['drama', 'comedy'] },
  { t: 'Business Proposal', g: ['comedy'] },
  { t: 'Queen of Tears', g: ['drama'] },
];

// Genres fuer die bereits vorhandenen 27 Tiles (Homepage-Kurzlist)
const EXISTING_GENRES = {
  'dexter-wiedererwachen': ['crime', 'thriller'],
  'game-of-thrones': ['fantasy'],
  'the-walking-dead': ['horror'],
  'one-piece': ['action', 'adventure'],
  'percy-jackson-die-serie': ['fantasy', 'adventure'],
  'tulsa-king': ['crime', 'drama'],
  'mobland': ['crime', 'thriller'],
  'the-rookie': ['crime', 'action'],
  'scrubs-2026': ['comedy'],
  's-w-a-t-exiles': ['action', 'crime'],
  'trinity': ['thriller'],
  'das-institut': ['scifi', 'mystery'],
  'nocturne': ['drama'],
  'the-institute': ['scifi', 'mystery'],
};

// ---------------------------------------------------------------- Aufloesung
function resolve(title) {
  const nq = norm(title);
  if (bySlug.has(nq)) return bySlug.get(nq);
  // Loser Matching: Title beginnt mit Query oder umgekehrt (nur bei >=2 Woertern)
  const words = nq.split('-').filter(Boolean);
  if (words.length >= 2) {
    for (const s of searchList) {
      const ns = norm(s.title);
      if (ns.startsWith(nq + '-') || nq.startsWith(ns + '-')) return s;
    }
  }
  return null;
}

// ---------------------------------------------------------------- Bild holen
async function fetchPoster(slug) {
  const page = await getBuf(`https://serienstream.to/serie/${slug}`, true);
  const og = page.match(/<meta[^>]+property="og:image"[^>]+content="([^"]+)"/);
  if (!og) return null;
  const file = path.basename(og[1].split('?')[0]);
  if (!file) return null;
  const candidates = [
    `https://serienstream.to/media/images/backdrop/2x-tile/${file}?format=jpg`,
    `https://serienstream.to/media/images/backdrop/tile-md/${file}?format=jpg`,
    `https://serienstream.to/media/images/backdrop/desktop/${file}?format=jpg`,
    `https://serienstream.to/media/images/backdrop/orig/${file}`,
  ];
  for (const url of candidates) {
    try {
      const buf = await getBuf(url);
      if (buf.length > 4000) return buf;
    } catch { /* naechsten Versuch */ }
  }
  return null;
}

// ---------------------------------------------------------------- Lauf
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const items = (catalog.items || []).slice();
const itemIndex = new Map();
items.forEach((it, i) => itemIndex.set(norm(it.slug), i));
let added = 0, skipped = 0, failed = 0;
const misses = [];

for (const c of CURATED) {
  const hit = resolve(c.t);
  if (!hit) { misses.push(c.t); failed++; console.log(`MISS  ${c.t}`); continue; }
  const slug = hit.slug;
  const nSlug = norm(slug);
  // Genre an bestehendes Item anhaengen?
  if (itemIndex.has(nSlug)) {
    const it = items[itemIndex.get(nSlug)];
    const g = new Set([...(it.genres || []), ...c.g]);
    it.genres = [...g];
    console.log(`GENRE ${slug} (${hit.title}) -> ${it.genres.join(',')}`);
    continue;
  }
  const dest = path.join(imgDir, `${slug}.jpg`);
  if (fs.existsSync(dest) && fs.statSync(dest).size > 4000) {
    items.push({ slug, title: hit.title, img: `img/${slug}.jpg`, genres: c.g });
    itemIndex.set(nSlug, items.length - 1);
    added++;
    console.log(`CACHED ${slug} (${hit.title})`);
    continue;
  }
  try {
    const buf = await fetchPoster(slug);
    if (!buf || buf.length < 4000) { console.log(`NOIMG ${slug} (${hit.title})`); failed++; continue; }
    fs.writeFileSync(dest, buf);
    items.push({ slug, title: hit.title, img: `img/${slug}.jpg`, genres: c.g });
    itemIndex.set(nSlug, items.length - 1);
    added++;
    console.log(`OK    ${slug} (${hit.title}) ${Math.round(buf.length / 1024)} KB`);
  } catch (e) {
    console.log(`FAIL  ${slug}: ${e.message}`);
    failed++;
  }
  await sleep(200);
}

// Genres an bestehende Items anhaengen
for (const [slug, g] of Object.entries(EXISTING_GENRES)) {
  const n = norm(slug);
  if (itemIndex.has(n)) {
    const it = items[itemIndex.get(n)];
    it.genres = [...new Set([...(it.genres || []), ...g])];
  }
}

// ---------------------------------------------------------------- Schreiben
fs.copyFileSync(catalogPath, catalogPath + '.bak');
catalog.items = items;
fs.writeFileSync(catalogPath, JSON.stringify(catalog, null, 1));

const withImg = items.filter((i) => i.img).length;
const withGenre = items.filter((i) => i.genres && i.genres.length).length;
console.log(`\nFertig: +${added} neu, ${failed} nicht gefunden, items=${items.length} (mit Bild: ${withImg}, mit Genre: ${withGenre})`);
if (misses.length) console.log('Nicht gefunden: ' + misses.join(', '));