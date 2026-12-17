// scrape-episodes2.mjs — Serien-Seiten ONLY (1 Request/Serie): Synopsis +
// echte Episodenstruktur (Staffel 1, Nummern). Titel/Beschreibung pro Folge
// gibt die Seite NICHT her (<title> = "<Serie> S01E01"), also bleibt die
// App-Eigendynamik: "Folge N" + echte Anzahl. Inkrementelles Schreiben =
// abbruchfest/fortsetzbar. Retries gegen den flackernden CUII-DNS-Block.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const root = path.join(__dirname, '..');
const catalogPath = path.join(root, 'app', 'assets', 'catalog.json');

const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function get(url) {
  // 3 Versuche mit Backoff — der CUII-Block flackert zeitweise
  for (let attempt = 0; attempt < 3; attempt++) {
    try {
      const r = await fetch(url, { headers: { 'User-Agent': UA, 'Accept-Language': 'de-DE,de;q=0.9' } });
      if (r.ok) return await r.text();
      if (r.status === 404) return null;
      throw new Error('HTTP ' + r.status);
    } catch (e) {
      if (attempt === 2) throw e;
      await sleep(attempt === 0 ? 5000 : 15000);
    }
  }
  return null;
}

const cleanDesc = (d) => (d || '').replace(/^Schaue .{5,90}? online an\.\s*/i, '').trim();

const catalog = JSON.parse(fs.readFileSync(catalogPath, 'utf8'));
if (!catalog.series) catalog.series = {};

let done = 0, skipped = 0, failed = 0;
for (const item of catalog.items || []) {
  const slug = item.slug;
  if (catalog.series[slug] && catalog.series[slug].episodes) { skipped++; continue; }
  try {
    const page = await get(`https://serienstream.to/serie/${slug}`);
    if (!page) { console.log(`404   ${slug}`); failed++; continue; }
    const meta = page.match(/<meta name="description" content="([^"]+)"/);
    const synopsis = meta ? cleanDesc(meta[1]) : '';
    const nums = new Set();
    for (const m of page.matchAll(/href="\/serie\/[^"]+\/staffel-1\/episode-(\d+)"/g)) nums.add(+m[1]);
    const list = [...nums].sort((a, b) => a - b);
    if (!list.length) { console.log(`LEER  ${slug} (keine S1-Links)`); failed++; continue; }
    const episodes = list.map((num) => ({ season: 1, num, title: '', desc: '' }));
    catalog.series[slug] = { title: item.title, episodes };
    if (synopsis) item.desc = synopsis;
    done++;
    // Inkrementell sichern — Abbruch kostet nichts
    fs.writeFileSync(catalogPath, JSON.stringify(catalog, null, 1));
    console.log(`OK    ${slug}: ${episodes.length} S1-Folgen` + (synopsis ? ' + Synopsis' : ''));
  } catch (e) {
    console.log(`FAIL  ${slug}: ${e.message}`);
    failed++;
  }
  await sleep(150);
}

console.log(`\nFertig: ${done} gescrapt, ${skipped} uebersprungen, ${failed} fehlgeschlagen.`);