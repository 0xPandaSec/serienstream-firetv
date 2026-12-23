// Diagnose: warum findet "fuer" (Transliteration) die Serie mit Umlaut nicht?
// Repliziert die Java-Logik (foldBase/foldTranslit/strip/token-match) gegen
// catalog.json und zeigt Kandidaten + Codepoints (NFC vs NFD-Check).
import fs from 'node:fs';

const cat = JSON.parse(fs.readFileSync(new URL('../app/assets/catalog.json', import.meta.url), 'utf8'));
const all = [...(cat.items || []), ...(cat.searchList || [])];
const hits = all.filter((x) => {
    const t = (x.title || '').toLowerCase();
    const s = (x.slug || '').toLowerCase();
    return t.includes('rkisch') || s.includes('rkisch') || s.includes('anf') || t.includes('anf');
});
console.log('kandidaten:', JSON.stringify(hits.slice(0, 12)));
if (hits[0]) {
    console.log('codepoints title:', [...hits[0].title].map((c) => c.codePointAt(0).toString(16)).join(' '));
}

const foldB = (s) => s.toLowerCase().replace(/ä/g, 'a').replace(/ö/g, 'o').replace(/ü/g, 'u').replace(/ß/g, 'ss');
const foldT = (s) => s.toLowerCase().replace(/ä/g, 'ae').replace(/ö/g, 'oe').replace(/ü/g, 'ue').replace(/ß/g, 'ss');
const strip = (s) => s.replace(/[^a-z0-9 ]+/g, '').replace(/ +/g, ' ').trim();

for (const q of ['fuer', 'fur', 'turkisch', 'swat']) {
    const qn = strip(foldB(q));
    const qt = qn.split(' ');
    const out = [];
    for (const x of all) {
        const tn = strip(foldB(x.title || ''));
        const tnT = strip(foldT(x.title || ''));
        const tt = tn.split(' ');
        const ttT = tnT.split(' ');
        const hit = qt.every((q) =>
            tt.some((t) => t === q || t.startsWith(q)) ||
            ttT.some((t) => t === q || t.startsWith(q)) ||
            (q.length >= 4 && (tt.some((t) => q.startsWith(t)) || ttT.some((t) => q.startsWith(t))))
        );
        if (hit) out.push(x.slug);
        if (out.length >= 5) break;
    }
    console.log('query', JSON.stringify(q), '->', JSON.stringify(out));
}
