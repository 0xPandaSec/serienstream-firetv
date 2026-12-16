// patch-misses.mjs — nachtraeglich: "tiger"-Fehlgriff entfernen + 7 verpasste
// Serien mit den echten Slugs aus dem Such-Index holen.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const root = path.join(__dirname, '..');
const catalogPath = path.join(root, 'app', 'assets', 'catalog.json');
const imgDir = path.join(root, 'app', 'assets', 'img');

const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36';
async function getBuf(url) {
  const r = await fetch(url, { headers: { 'User-Agent': UA, 'Accept-Language': 'de-DE,de;q=0.9' } });
  if (!r.ok) throw new Error(`${r.status} ${url}`);
  return Buffer.from(await r.arrayBuffer());
}

const catalog = JSON.parse(fs.readFileSync(catalogPath, 'utf8'));
const searchSlugs = new Set((catalog.searchList || []).map((s) => s.slug));

// 1) "tiger" (Tiger King-Fehlgriff) entfernen
const before = catalog.items.length;
catalog.items = catalog.items.filter((i) => i.slug !== 'tiger');
if (catalog.items.length < before) {
  try { fs.unlinkSync(path.join(imgDir, 'tiger.jpg')); } catch {}
  console.log('tiger entfernt (' + (before - catalog.items.length) + ')');
}

// 2) Misses mit echten Slugs nachholen
const FIX = [
  { slug: 'american-horror-story-die-dunkle-seite-in-dir', title: 'American Horror Story', g: ['horror'] },
  { slug: 'schitts-creek', title: 'Schitt’s Creek', g: ['comedy'] },
  { slug: 'the-lincoln-lawyer', title: 'The Lincoln Lawyer', g: ['crime'] },
  { slug: 'tom-clancys-jack-ryan', title: 'Tom Clancy’s Jack Ryan', g: ['action', 'thriller'] },
  { slug: 'unser-planet-our-planet', title: 'Unser Planet', g: ['doc'] },
];
// Money Heist / Business Proposal: Slug-Rateversuche
for (const s of catalog.searchList || []) {
  const t = s.slug;
  if (t.includes('heist') || (t.includes('money') && !t.includes('honey'))) FIX.push({ slug: t, title: s.title, g: ['action', 'thriller'] });
  if (t.includes('business-proposal')) FIX.push({ slug: t, title: s.title, g: ['comedy'] });
}

const have = new Set(catalog.items.map((i) => i.slug));
let added = 0;
for (const f of FIX) {
  if (!searchSlugs.has(f.slug)) { console.log('SLUG FEHLT: ' + f.slug); continue; }
  if (have.has(f.slug)) { console.log('schon da: ' + f.slug); continue; }
  const dest = path.join(imgDir, `${f.slug}.jpg`);
  try {
    if (!fs.existsSync(dest) || fs.statSync(dest).size < 4000) {
      const page = (await getBuf(`https://serienstream.to/serie/${f.slug}`)).toString('utf8');
      const og = page.match(/<meta[^>]+property="og:image"[^>]+content="([^"]+)"/);
      if (!og) { console.log('KEIN og:image: ' + f.slug); continue; }
      const file = path.basename(og[1].split('?')[0]);
      let buf = null;
      for (const u of [
        `https://serienstream.to/media/images/backdrop/2x-tile/${file}?format=jpg`,
        `https://serienstream.to/media/images/backdrop/tile-md/${file}?format=jpg`,
        `https://serienstream.to/media/images/backdrop/desktop/${file}?format=jpg`,
        `https://serienstream.to/media/images/backdrop/orig/${file}`,
      ]) {
        try { const b = await getBuf(u); if (b.length > 4000) { buf = b; break; } } catch {}
      }
      if (!buf) { console.log('KEIN BILD: ' + f.slug); continue; }
      fs.writeFileSync(dest, buf);
      console.log(`OK  ${f.slug} (${f.title}) ${Math.round(buf.length / 1024)} KB`);
    } else console.log(`CACHED ${f.slug}`);
    catalog.items.push({ slug: f.slug, title: f.title, img: `img/${f.slug}.jpg`, genres: f.g });
    added++;
  } catch (e) { console.log(`FAIL ${f.slug}: ${e.message}`); }
}

fs.writeFileSync(catalogPath, JSON.stringify(catalog, null, 1));
const withImg = catalog.items.filter((i) => i.img).length;
const withGenre = catalog.items.filter((i) => i.genres && i.genres.length).length;
console.log(`\nFertig: +${added}, items=${catalog.items.length} (Bild: ${withImg}, Genre: ${withGenre})`);