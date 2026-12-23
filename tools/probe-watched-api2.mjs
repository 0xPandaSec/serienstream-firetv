// Probe 5: exakte Body-Felder + ID-Herkunft + Bulk-Mark-Body
const BASE = 'https://serienstream.to';
const r = await fetch(BASE + '/serie/swat-exiles');
const t = await r.text();

function ctx(kw, before, after, max) {
    let i = -1; let n = 0;
    while (n < (max || 1) && (i = t.indexOf(kw, i + 1)) >= 0) {
        console.log('CTX[' + kw + ']:', t.slice(Math.max(0, i - (before || 150)), i + (after || 400)));
        console.log('-----------------------------------------');
        n++;
    }
    if (n === 0) console.log('CTX[' + kw + ']: (nicht gefunden)');
}

ctx('episodeId', 700, 700, 1);      // voller Body der /api/episodes/watched-Anfrage
ctx('dataset', 300, 400, 2);       // woher kommen seriesId/episodeId?
ctx('season-mark', 200, 600, 1);    // Bulk-Element + data-mark-url Wert
ctx('csrf-token', 100, 200, 2);    // Meta-Token vorhanden (auch ausgeloggt)?
ctx('data-series-id', 150, 250, 2);
ctx('data-episode-id', 150, 250, 2);
ctx('X-CSRF-TOKEN', 200, 300, 2);
