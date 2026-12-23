// Probe 4: API-Details fuer die Account-Sync (v16)
// A) Serien-Seite: markUrl-Form, /api/episodes/watched-Body, Episode-Markup, Seen-Zeichen
// B) Globale Endpunkte: Status-Codes + JSON-Form (auch ausgeloggt)
const BASE = 'https://serienstream.to';

const r = await fetch(BASE + '/serie/swat-exiles');
const t = await r.text();
console.log('serie page http', r.status, 'len', t.length);

function ctx(kw, before, after, max) {
    let i = -1; let n = 0;
    while (n < (max || 2) && (i = t.indexOf(kw, i + 1)) >= 0) {
        console.log('CTX[' + kw + ']:', JSON.stringify(t.slice(Math.max(0, i - (before || 200)), i + (after || 300))));
        n++;
    }
    if (n === 0) console.log('CTX[' + kw + ']: (nicht gefunden)');
}
ctx('markUrl', 250, 350, 2);
ctx('/api/episodes/watched', 350, 500, 2);
ctx('data-action', 200, 250, 3);
ctx('staffel', 150, 250, 2);

// Episode-Markup: erste Episoden-Links samt Attribute
const eps = [...t.matchAll(/<a[^>]*href="(\/serie\/swat-exiles[^"]*)"[^>]*>/g)].map((m) => m[0]);
console.log('episode-anchor sample:', JSON.stringify(eps.slice(0, 4)));
const epTexts = [...t.matchAll(/href="(\/serie\/swat-exiles\/[^"]+)"[^>]*>([^<]{0,60})</g)].map((m) => m[1] + ' => ' + m[2].trim());
console.log('episode links:', JSON.stringify(epTexts.slice(0, 8)));

// B) Endpunkte pruefen (ausgeloggt: Status + Body-Snippet)
for (const u of ['/api/collections/my', '/api/episodes/watched', '/api/episodes/my', '/api/me', '/api/user', '/api/collections/for-series/123']) {
    try {
        const rr = await fetch(BASE + u, { redirect: 'manual', headers: { Accept: 'application/json' } });
        const body = (await rr.text()).slice(0, 220);
        console.log('GET', u, '->', rr.status, JSON.stringify(body));
    } catch (e) { console.log('GET', u, 'err', String(e).slice(0, 80)); }
}
