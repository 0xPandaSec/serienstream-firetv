// cleanup-catalog.mjs — Money/Heist-Zufallstreffer entfernen + Unser-planet-Bild pruefen
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const root = path.join(__dirname, '..');
const catalogPath = path.join(root, 'app', 'assets', 'catalog.json');
const imgDir = path.join(root, 'app', 'assets', 'img');
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36';

const catalog = JSON.parse(fs.readFileSync(catalogPath, 'utf8'));

const REMOVE = [
  'c-the-money-of-soul-and-possibility-control', 'dirty-money', 'dirty-sexy-money',
  'follow-the-money', 'money-maker', 'of-money-and-blood', 'the-great-heist',
  'the-real-bling-ring-hollywood-heist', 'working-money-die-geldhilfegruppe',
];
const before = catalog.items.length;
catalog.items = catalog.items.filter((i) => {
  if (REMOVE.includes(i.slug)) {
    try { fs.unlinkSync(path.join(imgDir, i.slug + '.jpg')); } catch {}
    return false;
  }
  return true;
});
console.log(`entfernt: ${before - catalog.items.length}`);

// Unser-planet: nur 7 KB — orig-Variante nachladen, wenn die vorhanden und groesser
const slug = 'unser-planet-our-planet';
const item = catalog.items.find((i) => i.slug === slug);
if (item) {
  const f = path.join(imgDir, slug + '.jpg');
  const cur = fs.statSync(f).size;
  try {
    const page = (await (await fetch(`https://serienstream.to/serie/${slug}`, { headers: { 'User-Agent': UA } })).arrayBuffer());
    const html = Buffer.from(page).toString('utf8');
    const og = html.match(/<meta[^>]+property="og:image"[^>]+content="([^"]+)"/);
    if (og) {
      const file = path.basename(og[1].split('?')[0]);
      const r = await fetch(`https://serienstream.to/media/images/backdrop/orig/${file}`, { headers: { 'User-Agent': UA } });
      const buf = Buffer.from(await r.arrayBuffer());
      console.log(`unser-planet: aktuell ${cur} B, orig ${buf.length} B (${r.status})`);
      if (buf.length > cur + 2000 && buf.length > 4000) {
        fs.writeFileSync(f, buf);
        console.log('  -> durch orig ersetzt');
      }
    }
  } catch (e) { console.log('unser-planet check: ' + e.message); }
}

fs.writeFileSync(catalogPath, JSON.stringify(catalog, null, 1));
const withImg = catalog.items.filter((i) => i.img).length;
const withGenre = catalog.items.filter((i) => i.genres && i.genres.length).length;
console.log(`items=${catalog.items.length} (Bild: ${withImg}, Genre: ${withGenre})`);