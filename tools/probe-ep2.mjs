// probe-ep2.mjs — was steht auf einer Episode-Seite wirklich drin?
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36';
const p = await (await fetch('https://serienstream.to/serie/breaking-bad/staffel-1/episode-1', { headers: { 'User-Agent': UA } })).text();
const t = p.match(/<title>([^<]+)<\/title>/);
const og = p.match(/property="og:title" content="([^"]+)"/);
const h1 = p.match(/<h1[^>]*>([\s\S]{0,150}?)<\/h1>/);
const d = p.match(/<meta name="description" content="([^"]+)"/);
console.log('title:    ', t ? t[1] : '-');
console.log('og:title: ', og ? og[1] : '-');
console.log('h1:       ', h1 ? h1[1].replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim() : '-');
console.log('meta-desc:', d ? d[1].slice(0, 300) : '-');
// Episode-2 fuer den Vergleich (unterschiedlicher Inhalt?)
const p2 = await (await fetch('https://serienstream.to/serie/breaking-bad/staffel-1/episode-2', { headers: { 'User-Agent': UA } })).text();
const d2 = p2.match(/<meta name="description" content="([^"]+)"/);
const t2 = p2.match(/<title>([^<]+)<\/title>/);
console.log('E2 title: ', t2 ? t2[1] : '-');
console.log('E2 desc:  ', d2 ? d2[1].slice(0, 200) : '-');