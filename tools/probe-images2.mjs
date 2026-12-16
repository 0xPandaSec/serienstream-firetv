// Probe 2: Homepage-Sektionen + Search-Ergebnisstruktur -> Woher "beliebte" Serien mit Postern?
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36';
async function get(url) {
  const r = await fetch(url, { headers: { 'User-Agent': UA, 'Accept-Language': 'de-DE,de;q=0.9' } });
  return await r.text();
}

// --- Homepage: Sektions-Header + Bild-Klassen
const home = await get('https://serienstream.to/');
console.log('--- Homepage <h2>/<h3>-Header:');
for (const m of home.matchAll(/<h[23][^>]*>([\s\S]{0,120}?)<\/h[23]>/g)) {
  const t = m[1].replace(/<[^>]+>/g, '').replace(/\s+/g, ' ').trim();
  if (t) console.log('   ', t);
}
console.log('--- Bild-URL-Muster auf der Homepage (eindeutig):');
const pats = [...new Set((home.match(/\/media\/images\/[a-z0-9-]+\//g) || []))];
pats.forEach((p) => console.log('   ', p, '(x' + (home.split(p).length - 1) + ')'));
console.log('--- tile-md <img> Gesamt:', (home.match(/backdrop\/tile-md\//g) || []).length);
console.log('--- Sample eines tile-md-Blocks:');
const ti = home.indexOf('tile-md');
if (ti >= 0) console.log(home.slice(Math.max(0, ti - 500), ti + 300).replace(/\s+/g, ' '));

// --- Search-Seite: Ergebnissstruktur
const s = await get('https://serienstream.to/search?q=dexter');
console.log('\n--- Search-Seite: /serie/-Links:', (s.match(/href="\/serie\/[^"]+"/g) || []).length);
console.log('--- Search-Seite: backdrop-URLs:', (s.match(/\/media\/images\/backdrop\/[^"'\s)]+/g) || []).length);
const si = s.indexOf('/serie/');
console.log('--- Sample um ersten /serie/-Link:');
console.log(s.slice(Math.max(0, si - 600), si + 400).replace(/\s+/g, ' '));