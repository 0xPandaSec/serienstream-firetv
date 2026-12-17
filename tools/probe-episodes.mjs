// probe-episodes.mjs — was zeigt die Serienseite fuer Episoden? (Titel inline? Staffeln? Descriptions?)
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36';
async function get(url) {
  const r = await fetch(url, { headers: { 'User-Agent': UA, 'Accept-Language': 'de-DE,de;q=0.9' } });
  if (!r.ok) throw new Error(`${r.status} ${url}`);
  return await r.text();
}

const page = await get('https://serienstream.to/serie/breaking-bad');
console.log('Laenge:', page.length);

// Meta-Description (Serien-Synopsis)?
const meta = page.match(/<meta name="description" content="([^"]+)"/);
console.log('Meta-Description:', meta ? meta[1].slice(0, 200) : '(keine)');

// Staffel-Ausswahl auf der Seite?
const seasons = [...new Set(page.match(/staffel-(\d+)/g) || [])];
console.log('Staffeln:', seasons.join(', '));

// Episoden-Links: Linktext (Titel inline?) + Struktur
const links = [...page.matchAll(/href="\/serie\/[^"]+\/staffel-(\d+)\/episode-(\d+)"[^>]*>([\s\S]{0,200}?)<\/a>/g)];
console.log('Episoden-Links:', links.length);
console.log('--- Sample der ersten 6 Links (Staffel/Folge/Linktext):');
for (const m of links.slice(0, 6)) {
  const txt = m[3].replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
  console.log(`   S${m[1]} E${m[2]}: '${txt.slice(0, 90)}'`);
}

// Gibt es auf der Seite Episoden-Titel/Descriptions inline (z.B. in Karten)?
const cardSample = page.indexOf('episode-1');
console.log('--- Sample um ersten episode-1-Link:');
console.log(page.slice(Math.max(0, cardSample - 700), cardSample + 300).replace(/\s+/g, ' '));