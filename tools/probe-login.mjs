// Probe: Account-/Login-Funktionen von serienstream.to
// Frage 1: Gibt es Login-/Konto-/Liste-/Verlauf-Links?
// Frage 2: Was bietet die Login-Seite (Formularfelder, Action, API-Endpunkte)?
const BASE = 'https://serienstream.to';

const r = await fetch(BASE + '/', { redirect: 'follow' });
const home = await r.text();
console.log('home http', r.status, 'len', home.length);

const AUTH_RE = /(login|anmeld|konto|mein|liste|verlauf|history|fortsetz|profil|register|benefiz)/i;
const hrefs = [...home.matchAll(/href="([^"]+)"/g)].map((m) => m[1]);
const auth = [...new Set(hrefs.filter((h) => AUTH_RE.test(h)))];
console.log('auth-hrefs:', JSON.stringify(auth.slice(0, 20)));

// Hinweise auf Client-Seitige Historie / API
for (const kw of ['localStorage', 'sessionStorage', 'api/', '/ajax', 'weiterschau', 'fortsetzen', 'meine-liste', 'merkzettel']) {
    const i = home.toLowerCase().indexOf(kw.toLowerCase());
    if (i >= 0) console.log('hint', kw, ':', JSON.stringify(home.slice(Math.max(0, i - 120), i + 160)));
}

// Login-Seite angucken
const loginUrl = auth.find((h) => /login|anmeld/i.test(h));
if (loginUrl) {
    const u = loginUrl.startsWith('http') ? loginUrl : BASE + loginUrl;
    const rl = await fetch(u, { redirect: 'follow' });
    const lp = await rl.text();
    console.log('--- login page', u, 'http', rl.status, 'len', lp.length);
    const inputs = [...lp.matchAll(/<(input|select|textarea)[^>]*>/gi)].map((m) => m[0])
        .filter((s) => /name=|type=/.test(s));
    console.log('form-fields:', JSON.stringify(inputs.slice(0, 15)));
    const forms = [...lp.matchAll(/<form[^>]*>/gi)].map((m) => m[0]);
    console.log('forms:', JSON.stringify(forms.slice(0, 5)));
    const scripts = [...lp.matchAll(/src="([^"]+\.js[^"]*)"/g)].map((m) => m[1]);
    console.log('scripts:', JSON.stringify(scripts.slice(0, 10)));
    const apiHints = [...lp.matchAll(/(\/api\/[a-z0-9\-_/]+|\/ajax\/[a-z0-9\-_/]+)/gi)].map((m) => m[1]);
    console.log('api-hints:', JSON.stringify([...new Set(apiHints)].slice(0, 10)));
} else {
    console.log('kein login-href gefunden');
}
