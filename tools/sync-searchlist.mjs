// Sync: searchList in catalog.json == Live-Katalog von serienstream.to.
// Extrahiert alle <a href="/serie/SLUG">TITEL</a> aus /serien, ersetzt damit
// searchList (Items mit echten Postern bleiben Vorrang, siehe Catalog.java).
// Lauf: node tools/sync-searchlist.mjs
import fs from 'node:fs';

const r = await fetch('https://serienstream.to/serien');
if (!r.ok) throw new Error('http ' + r.status);
const t = await r.text();

const re = /<a href="\/serie\/([^"]+)"[^>]*>([\s\S]*?)<\/a>/g;
const map = new Map();
let m;
while ((m = re.exec(t)) !== null) {
    const slug = m[1].trim();
    const title = m[2]
        .replace(/<[^>]*>/g, '')
        .replace(/&amp;/g, '&')
        .replace(/&quot;/g, '"')
        .replace(/&#0?39;/g, "'")
        .replace(/&lt;/g, '<')
        .replace(/&gt;/g, '>')
        .replace(/&#(\d+);/g, (_, d) => String.fromCodePoint(Number(d)))
        .trim();
    if (slug && title) map.set(slug, title);
}
console.log('live series (eindeutige Slugs):', map.size);

const catPath = new URL('../app/assets/catalog.json', import.meta.url);
const cat = JSON.parse(fs.readFileSync(catPath, 'utf8'));
const itemSlugs = new Set((cat.items || []).map((i) => i.slug));
const old = new Map((cat.searchList || []).map((s) => [s.slug, s.title]));

const next = [];
for (const [slug, title] of map) {
    if (itemSlugs.has(slug)) continue; // echtes Item (mit Bild) gewinnt
    next.push({ slug, title });
}
next.sort((a, b) => (a.slug < b.slug ? -1 : a.slug > b.slug ? 1 : 0));

const added = next.filter((n) => !old.has(n.slug));
const removed = [...old.keys()].filter((k) => !map.has(k) && !itemSlugs.has(k));
console.log('added:', added.length, JSON.stringify(added.slice(0, 12).map((a) => a.slug)));
console.log('removed:', removed.length, JSON.stringify(removed.slice(0, 12)));
console.log('searchList neu:', next.length);

cat.searchList = next;
fs.writeFileSync(catPath, JSON.stringify(cat));
console.log('catalog.json geschrieben:', catPath.pathname);
