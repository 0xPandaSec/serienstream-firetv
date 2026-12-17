// scrape-episodes.mjs — echte Episodendaten (Staffel 1) + Synopsis fuer alle
// Katalog-Serien. Pro Serie: Serienseite (Synopsis + Episodennummern S1),
// dann pro Episode (max 20): Episode-Seite -> Titel + Beschreibung.
// Schreibt catalog.json (series[slug].episodes + items[].desc). Backup vorher.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const root = path.join(__dirname, '..');
const catalogPath = path.join(root, 'app', 'assets', 'catalog.json');

const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36';
const CAP = 20;

async function get(url, tries) {
  for (let i = 0; i <= (tries || 1); i++) {
    try {
      const r = await fetch(url, { headers: { 'User-Agent': UA, 'Accept-Language': 'de-DE,de;q=0.9' } });
      if (r.ok) return await r.text();
      if (r.status === 404) return null;
      throw new Error('HTTP ' + r.status);
    } catch (e) {
      if (i === (tries || 1)) throw e;
      await new Promise((r2) => setTimeout(r2, 3000));
    }
  }
  return null;
}

const cleanTitle = (t) => (t || '').replace(/\s*[–|-]\s*(SerienStream|S\.to|serienstream)\b.*$/i, '').trim();
const cleanDesc = (d) => (d || '').replace(/^Schaue .{5,90}? online an\.\s*/i, '').trim();

const catalog = JSON.parse(fs.readFileSync(catalogPath, 'utf8'));
fs.copyFileSync(catalogPath, catalogPath + '.bak2');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

let done = 0, skipped = 0, failed = 0;
for (const item of catalog.items || []) {
  const slug = item.slug;
  if (catalog.series && catalog.series[slug] && catalog.series[slug].episodes) { skipped++; continue; }
  try {
    const page = await get(`https://serienstream.to/serie/${slug}`, 2);
    if (!page) { console.log(`404   ${slug}`); failed++; continue; }
    const meta = page.match(/<meta name="description" content="([^"]+)"/);
    const synopsis = meta ? cleanDesc(meta[1]) : '';
    // Staffel-1-Episodennummern aus den Episode-Links
    const nums = new Set();
    for (const m of page.matchAll(/href="\/serie\/[^"]+\/staffel-1\/episode-(\d+)"/g)) nums.add(+m[1]);
    const list = [...nums].sort((a, b) => a - b).slice(0, CAP);
    const episodes = [];
    for (const num of list) {
      try {
        const ep = await get(`https://serienstream.to/serie/${slug}/staffel-1/episode-${num}`, 1);
        if (ep) {
          const t = ep.match(/<title>([^<]+)<\/title>/);
          const d = ep.match(/<meta name="description" content="([^"]+)"/);
          episodes.push({ season: 1, num, title: cleanTitle(t ? t[1] : '') || `Folge ${num}`, desc: cleanDesc(d ? d[1] : '') });
        } else {
          episodes.push({ season: 1, num, title: `Folge ${num}`, desc: '' });
        }
      } catch { episodes.push({ season: 1, num, title: `Folge ${num}`, desc: '' }); }
      await sleep(180);
    }
    if (!catalog.series) catalog.series = {};
    catalog.series[slug] = { title: item.title, episodes };
    if (synopsis) item.desc = synopsis;
    done++;
    const first = episodes[0];
    console.log(`OK    ${slug}: ${episodes.length} Episoden, S1E1='${first ? first.title : '?'}'`);
  } catch (e) {
    console.log(`FAIL  ${slug}: ${e.message}`);
    failed++;
  }
  await sleep(200);
}

fs.writeFileSync(catalogPath, JSON.stringify(catalog, null, 1));
console.log(`\nFertig: ${done} Serien gescrapt, ${skipped} uebersprungen (echte Daten), ${failed} fehlgeschlagen.`);