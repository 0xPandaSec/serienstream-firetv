// Probe 3: Speichert serienstream (oder seine Seiten) "gesehen"-Status CLIENTSEITIG?
// (localStorage/cookie-Keys) — entscheidet ob PC->TV-Sync ueberhaupt geht.
const BASE = 'https://serienstream.to';

async function scan(label, url) {
    try {
        const r = await fetch(url);
        const t = await r.text();
        const keys = [...new Set([...t.matchAll(/(?:localStorage|sessionStorage)\s*\.?\s*(?:get|set|remove)Item\(\s*["'`]([^"'`]+)["'`]/g)].map((m) => m[1]))];
        const cookies = [...new Set([...t.matchAll(/document\.cookie\s*=\s*["'`]([^"'`]{0,60})/g)].map((m) => m[1]))];
        const watchKw = [...new Set([...t.matchAll(/(gesehen|watched|seen|fortsetz|resume|last[_-]?(?:watch|episode|position)|progress[_-]?(?:sec|point))/gi)].map((m) => m[0]))];
        console.log('---', label, url, 'http', r.status, 'len', t.length);
        console.log('  storage-keys:', JSON.stringify(keys));
        console.log('  cookie-writes:', JSON.stringify(cookies.slice(0, 8)));
        console.log('  watched-keywords:', JSON.stringify(watchKw.slice(0, 12)));
        // Kontext um watched-Keywords
        for (const kw of watchKw.slice(0, 4)) {
            const i = t.toLowerCase().indexOf(kw.toLowerCase());
            if (i >= 0) console.log('  ctx', kw, ':', JSON.stringify(t.slice(Math.max(0, i - 120), i + 160)));
        }
    } catch (e) { console.log('---', label, url, 'err', String(e).slice(0, 100)); }
}

await scan('bundle-app', 'https://serienstream.to/build/assets/app-BaltnzcE.js');
await scan('bundle-mount', 'https://serienstream.to/build/assets/mount-BpuXyHW7.js');
await scan('serie-page', BASE + '/serie/swat-exiles');
await scan('login-page', BASE + '/login');
