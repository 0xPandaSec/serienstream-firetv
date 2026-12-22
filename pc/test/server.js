// Minimaler Static-Server fuer die Testumgebung (keine Abhaengigkeiten).
// Start:  node pc/test/server.js
// Dann:   http://127.0.0.1:8765/test/test-popups.html
//
// Serviert das pc/-Verzeichnis (Testseite + Userscript-Datei), damit die
// Testseite das ECHTE serienstream-ohne-popups.user.js per <script src>
// laedt -- dieselbe Datei, die auch in Tampermonkey laeuft.
const http = require('http');
const fs = require('fs');
const path = require('path');

const ROOT = path.join(__dirname, '..'); // pc/
const PORT = 8765;
const HOST = '127.0.0.1';

const TYPES = {
    '.html': 'text/html; charset=utf-8',
    '.js': 'text/javascript; charset=utf-8',
    '.css': 'text/css; charset=utf-8',
    '.json': 'application/json; charset=utf-8',
    '.png': 'image/png',
    '.svg': 'image/svg+xml',
    '.txt': 'text/plain; charset=utf-8'
};

http.createServer((req, res) => {
    let p = decodeURIComponent((req.url || '/').split('?')[0]);
    if (p === '/') p = '/test/test-popups.html';

    const file = path.join(ROOT, path.normalize(p));
    // Pfad-Traversal abfangen (nur pc/ erlaubt)
    if (!file.startsWith(ROOT)) {
        res.writeHead(403, { 'Content-Type': 'text/plain' });
        return res.end('403 forbidden');
    }

    fs.readFile(file, (err, data) => {
        if (err) {
            res.writeHead(404, { 'Content-Type': 'text/plain' });
            return res.end('404 not found: ' + p);
        }
        res.writeHead(200, {
            'Content-Type': TYPES[path.extname(file).toLowerCase()] || 'application/octet-stream',
            'Cache-Control': 'no-store',
            // CORS: erlaubt Testseiten (z.B. serienstream.to) das Skript per fetch
            // zu holen und zu injizieren (Testumgebung, absichtlich locker).
            'Access-Control-Allow-Origin': '*'
        });
        res.end(data);
    });
}).listen(PORT, HOST, () => {
    console.log('Testumgebung laeuft:');
    console.log('  http://' + HOST + ':' + PORT + '/test/test-popups.html');
    console.log('  (stopp mit Strg+C)');
});
