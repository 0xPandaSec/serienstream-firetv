// Probe: Woher bekommt serienstream.to Poster-Bilder fuer Serien?
// 1) /serien-Liste: Enthaelt jeder series-item-Eintrag ein <img>?
// 2) Serien-Seite: og:image / Poster-Img?
// 3) Such-Autocomplete-Endpoint?
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36';

async function get(url) {
  const r = await fetch(url, { headers: { 'User-Agent': UA, 'Accept-Language': 'de-DE,de;q=0.9' } });
  console.log(`GET ${url} -> ${r.status} (${(await r.clone().text()).length} bytes)`);
  return await r.text();
}

// --- 1) /serien Struktur
const list = await get('https://serienstream.to/serien');
const i = list.indexOf('series-item');
console.log('\n--- /serien Sample um "series-item":');
console.log(list.slice(Math.max(0, i - 400), i + 700));

// --- 2) Serienseite: og:image + alle /media/images-URLs
const page = await get('https://serienstream.to/serie/game-of-thrones');
const og = page.match(/<meta[^>]+property="og:image"[^>]+content="([^"]+)"/);
console.log('\n--- og:image:', og ? og[1] : '(keins)');
const media = [...new Set(page.match(/\/media\/images\/[^"'\s)]+/g) || [])].slice(0, 12);
console.log('--- /media/images-URLs auf der Seite:');
media.forEach((m) => console.log('   ', m));

// --- 3) Autocomplete/Suche-Endpoint Rateversuche
for (const u of [
  'https://serienstream.to/ajax/search?q=dexter',
  'https://serienstream.to/search?q=dexter',
  'https://serienstream.to/suche?q=dexter',
]) {
  try {
    const r = await fetch(u, { headers: { 'User-Agent': UA, 'X-Requested-With': 'XMLHttpRequest' } });
    const t = await r.text();
    console.log(`\n--- ${u} -> ${r.status}, ${t.length} bytes, Sample:`);
    console.log(t.slice(0, 400));
  } catch (e) { console.log(`${u} -> FEHLER ${e.message}`); }
}