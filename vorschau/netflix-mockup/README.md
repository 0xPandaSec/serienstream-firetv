# Netflix-Stil Mockup — SerienStream

Klickbarer Prototyp des geplanten Fire-TV-Redesigns: natives Netflix-Layout
(Browse + Detail + Suche) auf **echten serienstream.to-Daten** — mit **echten Videos**!

## Starten

### Variante 1: Echte Videos (empfohlen)

```powershell
node server.mjs
```

→ Browser öffnet sich auf `http://localhost:8787`. Der Server:
- liefert das Mockup statisch aus
- **löst echte Stream-URLs** (`/resolve`): Episode-Seite → `/r?t=`-Gate → voe.sx →
  Player-Host → Headless-Edge (decodiert die obfuskierte Quelle) → HLS/m3u8
- Stream-URLs sind ~4 h gültig und werden gecacht (pro Folge ~10–25 s Erst-Resolve,
  danach sofort)
- hat einen Streaming-Proxy (`/proxy`) als CORS-Fallback

Voraussetzung: Edge oder Chrome installiert (für den Headless-Resolver).

### Variante 2: Nur Layout testen (offline)

`index.html` doppeltzuklicken → alles funktioniert außer dem Video
(Player läuft dann im Simulationsmodus, Hinweis im Hilfe-Banner).

## Steuerung (= Fire-TV-Fernbedienung-Simulation)

| Taste   | Aktion                                    |
|---------|-------------------------------------------|
| ← → ↑ ↓ | Navigieren (Reihen & Karten)              |
| Enter   | Öffnen / Abspielen                        |
| Esc     | Zurück / Schließen                        |
| S       | Suche öffnen                              |
| Leertaste | Play/Pause                              |
| → / ←   | +10s / −10s (im Player)                   |
| N       | Nächste Folge (löst die nächste Folge neu auf) |

## Was echt ist, was simuliert

- **Echt:** Katalog-Titel (11.053), Backdrops, Dexter-Staffel-1-Episoden, Such-Index,
  Reihen-Struktur (inkl. echtes serienstream-Playlist-Namen), **und im Server-Modus:
  das Video selbst** (VOE-Deutsch-HLS, 720p/536p, mit Ton)
- **Simuliert:** nur die Episode-Listen andrer Serien (echte Struktur, generische Titel),
  „Intro überspringen"-Zeitfenster, Fortsetzen-Stände (lokal in `localStorage`)

## Resolve-Kette (technisch)

```
episode-page ──> <button data-play-url="/r?t=…"> (VOE D/E, Dood, VOE EN)
   /r?t=…    ──> 302 ──> voe.sx/e/CODE
voe.sx       ──> JS-Redirect ──> <player-host>/e/CODE   (Host rotiert, z. B. allisonargueworker.com)
player-host  ──> obfuskiertes JS decodiert Quelle ──> jwplayer().getPlaylist()[0].file
              ──> master.m3u8 (signiert, ~4 h gültig, CORS: *)
```

Der Headless-Resolver (Edge/Chrome `--headless=new` + CDP) läuft einmalig im
Hintergrund und wird pro Folge einzeln angesprochen.

## Daten aktualisieren

```powershell
node scrape.mjs
```

Lädt frische Backdrops + Titel + Episodendaten nach `img/` und `data.js`.

## Nächster Schritt (nach Feedback)

Echte Fire-TV-App: natives Leanback-Browse UI + serienstream-Player-Flow
(prepare/Turnstile im WebView) bzw. derselbe Resolve-Ansatz nativ —
gleiche Signatur wie v1.6 → Self-Update.