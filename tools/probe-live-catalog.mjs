// Drift-Check: Live-Katalog von serienstream.to vs. catalog.json (searchList).
// Lauf: node tools/probe-live-catalog.mjs
// Schritt 1 (dieses Skript): Link-Muster der Detailseiten discovern +
//          Sample-Präsenz (wie viele searchList-Slugps noch live gelistet sind).
const CAT = new URL('../app/assets/catalog.json', import.meta.url);
const catalog = JSON.parse(await (await import('node:fs/promises')).readFile(CAT, 'utf8'));
const known = catalog.searchList.map((s) => s.slug);
const knownSet = new Set(known);

const r = await fetch('https://serienstream.to/serien');
const t = await r.text();
console.log('http', r.status, 'len', t.length);

// 1) Link-Segmente discovern (welcher Pfad-Abschnitt ist der Detail-Seite?)
const hrefs = [...t.matchAll(/href="([^"]+)"/g)].map((m) => m[1]);
const seg = new Map();
for (const h of hrefs) {
    const p = h.replace(/^https?:\/\/[^/]+/, '');
    const parts = p.split('/').filter(Boolean);
    if (parts.length < 2) continue;
    seg.set(parts[0], (seg.get(parts[0]) || 0) + 1);
}
const top = [...seg.entries()].sort((a, b) => b[1] - a[1]).slice(0, 10);
console.log('top href segments:', JSON.stringify(top));

// 2) Kontext um einen bekannten Slug (zeigt die echte Link-Form)
const i = t.indexOf('swat-exiles');
console.log('context swat-exiles:', JSON.stringify(t.slice(Math.max(0, i - 220), i + 160)));

// 3) Sample-Präsenz: wie viele searchList-Slugps kommen auf der Seite vor?
const sample = known.filter((_, idx) => idx % 40 === 0).slice(0, 200);
let present = 0;
const missing = [];
for (const s of sample) {
    if (t.includes(s)) present++;
    else missing.push(s);
}
console.log('sample', sample.length, 'present', present, 'missing', missing.length);
console.log('missing sample:', JSON.stringify(missing.slice(0, 20)));
