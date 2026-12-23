// Probe 2: Was bietet das Konto? (History / Liste / Fortsetzen-Position / API-Endpunkte)
const BASE = 'https://serienstream.to';

const jsUrls = [
    'https://serienstream.to/build/assets/app-BaltnzcE.js',
    'https://serienstream.to/build/assets/mount-BpuXyHW7.js'
];
const KW = /(\/api\/[a-z0-9\-_\/]+|history|gesehen|fortsetzen|resume|progress|watchlist|merkliste|meine|profil|logout|weiter)scha?u?en?|verlauf/gi;

for (const u of jsUrls) {
    const r = await fetch(u);
    const t = await r.text();
    console.log('---', u, 'http', r.status, 'len', t.length);
    const hits = [...new Set([...t.matchAll(KW)]
        .map((m) => m[0])
        .filter((s) => s && s.length > 2))];
    console.log('keywords:', JSON.stringify(hits.slice(0, 40)));
    // Kontext um interessante Treffer
    for (const kw of ['api/', 'history', 'fortsetzen', 'progress', 'watchlist', 'merkliste', 'verlauf']) {
        let i = -1; let shown = 0;
        while (shown < 3 && (i = t.indexOf(kw, i + 1)) >= 0) {
            console.log('ctx', kw, ':', JSON.stringify(t.slice(Math.max(0, i - 100), i + 140)));
            shown++;
        }
    }
}

// Login-Seite: versprochene Features (Text)
const rl = await fetch(BASE + '/login');
const lp = await rl.text();
const text = lp.replace(/<script[\s\S]*?<\/script>/gi, ' ').replace(/<style[\s\S]*?<\/style>/gi, ' ').replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
console.log('--- login page text:', JSON.stringify(text.slice(0, 600)));

// Gibt es ein Register / Profil / Konto-Bereich (Links nach Login)?
for (const u of ['/register', '/profil', '/konto', '/meine-liste', '/verlauf', '/history', '/api/me', '/api/user', '/api/history', '/api/watchlist']) {
    try {
        const rr = await fetch(BASE + u, { redirect: 'manual' });
        console.log('probe', u, '->', rr.status, (rr.headers.get('location') || ''));
    } catch (e) { console.log('probe', u, 'err', String(e).slice(0, 80)); }
}
