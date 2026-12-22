# SerienStream für Fire TV / Android TV

**Repo:** <https://github.com/0xPandaSec/serienstream-firetv> ·
**Updates:** die App prüft GitHub-Releases selbst (≡-Menü → „Nach Updates suchen")

Eigene App, die **serienstream.to** als „richtige" App auf dem Fire TV Stick öffnet –
**ohne Popups, ohne Popunder-Werbung, ohne AdSkripte** – inklusive Erkennung der
DNS-Sperre deines Internetanbieters (CUII).

![Banner](app/res/drawable/tv_banner.png)

## Was die App macht

- **WebView-App** (57 KB, keine Fremdbibliotheken) lädt `serienstream.to`
  (Spiegel `serienstream.cx` per Menü wählbar)
- **Werbefilter:**
  - Blockt die Popunder-Netzwerke der Seite (`llvpn.com`, `ueuee.com` inkl. `tag.min.js`)
    + gängige Ad-/Tracker-/Miner-Netzwerke (doubleclick, adbmi, popcash, exoclick, …)
  - Schaltet per JS `window.open` (Popups), Alerts/Confirms/Prompts und
    Notification-Bitten ab
  - `target=_blank`-Links öffnen im selben WebView (keine Fensterflut auf dem TV)
  - Eigene Blockliste erweiterbar (`blocklist.txt`, siehe unten)
- **DNS-Sperre-Erkennung:** vergleicht beim Start die System-DNS-Auflösung mit
  Cloudflare DNS-over-HTTPS. Leitet dein Anbieter `serienstream.to` auf die
  CUII-Sperrseite um, erscheint eine Erklärung mit Lösungsweg.
  Zusätzlich wird die geladene Seite auf Sperr-Merkmale geprüft.
- **Fire-TV-Bedienung:**
  - D-Pad navigiert, OK wählt
  - `Zurück` = eine Seite zurück, 2x beim Start = App beenden
  - `≡` (Menü-Taste) = Neu laden, Startseite, **Nächste Folge**,
    Spiegel wechseln, Cache/Cookies löschen, DNS-Check,
    **Nach Updates suchen**, Beenden
  - Vollbild-Video (Custom-View-Handler), Back beendet erst das Vollbild
  - Erscheint in der Apps-Reihe (Leanback-Launcher) + TV-Banner
- **Medien-Tasten der Fernbedienung (wie bei Netflix):**
  - `▶/⏸` = Play/Pause umschalten
  - `⏪ / ⏩` = 10 Sekunden zurück/vor (jeder Druck ein Sprung)
  - `⏩ gedrückt halten` = **Nächste Folge** – springt direkt auf
    `episode-E+1` (bzw. Staffel-Wechsel), ohne zurücknavigieren zu müssen.
    Alternativ: ≡-Menü → „Nächste Folge", oder `Media Next`-Taste, falls
    deine Fernbedienung so eine sendet
  - Klappt auch **innerhalb der Player** (VOE, Doodstream, …): Die App
    injiziert eine Video-Bridge in die Player-Iframes (HTML-Rewrite +
    postMessage-Kette), damit die Medien-Tasten mit dem HTML5-Video
    zusammenspielen. Am Ende einer Folge erscheint ein Hinweis-Tost.
- **Player:** Videos laufen im WebView (HTML5). Player-Hosts (VOE, Doodstream …)
  werden bewusst NICHT blockiert. Der „Player vorbereiten"-Schloss-Turnstile
  ggf. mit D-Pad + OK anklicken.
- **Update-Funktion (GitHub):** prüft beim Start leise + per ≡-Menü die
  GitHub-Releases, lädt eine neuere APK mit Fortschrittsanzeige und öffnet
  den System-Installer. Details: Abschnitt „Update-Funktion" unten.

## WICHTIG: DNS-Sperre (CUII)

`serienstream.to` und `serienstream.cx` stehen auf der CUII-Sperrliste
(Clearingstelle Urheberrecht im Internet). **Telekom & andere deutsche Anbieter
blocken die Domains per DNS** – die Seite kommt dann gar nicht erst zum Laden.
Die App erkennt das und sagt es. So behebst du es (eine der Optionen):

1. **DNS auf dem Fire TV umstellen** (empfohlen, dauert 2 Minuten):
   - Fire TV: `Einstellungen → Netzwerk → WLAN →` deine Netzwerk-IP-Einstellungen
     auf **„Statisch"** (Menübezeichnung je nach Fire-OS-Version leicht unterschiedlich;
     teils auch unter „Erweitert" beim Verbinden)
   - DNS 1: `1.1.1.1`  DNS 2: `8.8.8.8`
   - Fire TV neu starten, App öffnen
2. **DNS im Router umstellen** (gilt für alle Geräte im Netz)
3. **VPN-App** auf dem Fire TV (z. B. ProtonVPN/NordVPN – gibt es im Fire-TV-Store)
4. Anleitung der Seite selbst: onlinefilter.info → „CUII-DNS-Sperre"

Ohne eine dieser Optionen zeigt die App die CUII-Sperrseite – aber sie sagt dir
klar, was los ist, statt dass du raten musst.

## Installation

### Variante A: Per ADB von deinem PC (schnellsten)

1. Fire TV: `Einstellungen → Gerät (My Fire TV) → Entwickleroptionen →
   ADB-Debugging = EIN`
   (Entwickleroptionen fehlen? → `Einstellungen → Gerät → Über →`
   „Build"/Gerätename ~7x anwählen, bis „Du bist jetzt Entwickler" kommt)
2. Fire-TV-IP ablesen (`Einstellungen → Netzwerk →` aktuelles Netzwerk)
3. Auf dem PC in diesem Ordner:
   ```powershell
   powershell -ExecutionPolicy Bypass -File install-apk.ps1
   ```
   (Das Skript nutzt `adb` aus `%LOCALAPPDATA%\Android\Sdk\platform-tools`.)
   Beim ersten Mal fragt die App auf dem TV nach „ADB debugging erlauben" → OK.

### Variante B: Per „Downloader"-App (ohne PC-Zugriff auf ADB)

1. Fire TV: Appstore → **„Downloader"** installieren
2. Auf dem PC in diesem Ordner einen Server starten:
   ```powershell
   cd build
   python -m http.server 8000
   ```
3. Downloader auf dem Fire TV öffnen und eingeben:
   `http://<PC-IP>:8000/SerienStream-firetv.apk`  (z. B. `http://192.168.1.20:8000/...`)
4. Download bestätigen → APK wird installiert (ggf. „Unbekannte Apps" erlauben)

Die App erscheint danach in der **Apps-Reihe** auf dem Fire-TV-Homescreen.

## 🔄 Update-Funktion

Die App hält sich selbst aktuell – Quelle sind die **GitHub-Releases** des Repos:

- **Auto-Check:** 6 s nach dem Start (leise). Gibt es ein Release mit höherer
  Version, fragt die App: „Update verfügbar – Jetzt laden?"
- **Manuell:** ≡-Menü → „Nach Updates suchen"
- **Download:** mit Fortschrittsanzeige (% + MB) in den App-Storage
  (`Android/data/de.serienstream.firetv/files/update/`). `Zurück` oder
  „Abbrechen" bricht ab, unvollständige Dateien werden verworfen.
- **Installation:** danach öffnet sich der System-Installer → mit OK bestätigen.

**Einmalig am Fire TV erlauben:** `Einstellungen → Sicherheit & Beschränkungen →
Apps von unbekannten Apps → SerienStream = EIN`. Verweigert das System den
Installationsversuch, leitet die App dich direkt zu den Einstellungen.

**Versionsschema:** Release-Tags sind Ganzzahlen (`v1`, `v2`, …). Verglichen wird
mit `CURRENT_VERSION_CODE` in `MainActivity.java` — das muss zum
`android:versionCode` im `AndroidManifest.xml` passen.

## Eigenen Werbefilter erweitern

Datei `blocklist.txt` auf den Fire TV legen (per ADB):

```powershell
adb push blocklist.txt.example /sdcard/Android/data/de.serienstream.firetv/files/blocklist.txt
```

Format: eine Domain pro Zeile (`#` = Kommentar). Subdomains werden automatisch
mit blockiert. **Nicht** die Player-Domains blockieren (voe.sx, voe.st,
dood.stream, dood.so, serienstream.to selbst …), sonst läuft kein Video.

## PC-Browser: Popups an serienstream.to blockieren

Die Seite öffnet beim Play-Klick neue Tabs (Popunder-Netzwerke). Dieselbe Logik
wie in der App gibt es als Userskript für den PC: `pc/serienstream-ohne-popups.user.js`

1. **Tampermonkey** (oder Violentmonkey) installieren – Chrome: Web Store,
   Edge: Edge Add-ons, Firefox: addons.mozilla.org
2. Tampermonkey → neues Skript → Inhalt der Datei einfügen → speichern
3. serienstream.to neu laden

Das Skript kassiert `window.open` (keine Ad-Tabs), verschluckt `target=_blank`-Ad-Links
und lehnt den Push-Benachrichtigungs-Prompt ab. Strg/⌘-Klick bleibt erlaubt
(= bewusst neuer Tab).

Ergänzend netzwerkweit: die drei Popunder-Domains `llvpn.com`, `ueuee.com`,
`adbmi.com` in die Pi-hole-Blockliste eintragen (Vorschlag in `pihole-blocklist.txt`).

### Pi-hole-Status (Dez 2026, verifiziert)

Die volle Liste (`pihole-blocklist.txt`, 27 Domains) läuft als Wildcard-Deny im
Pi-hole (Docker auf `192.168.178.167`, Web-UI `:8080`): eingetragen per
`pihole --wild <domains>` + `pihole reloaddns` — Subdomains werden mit erfasst.
Upstream dort ist Cloudflare (`1.1.1.1`), CUII läuft über den Pi-hole nicht mit.
**Nicht** blockieren (sonst stirbt das Video): `serienstream.to`, `voe.*`,
`dood.*`, `allisonargueworker.com`. Deckung greift erst, wenn die Geräte den
Pi-hole als DNS nutzen (Router-DHCP oder pro Gerät); Browser-DoH ausschalten.

## Testumgebung

Drei Bausteine, die alles abnehmen (alle lauffähig von diesem Repo):

1. **Pi-hole:** `powershell -File tools/pihole-test.ps1` — fragt den Pi-hole an:
   alle 27 Domains + Subdomain-Stichproben müssen blockiert sein
   (0.0.0.0/NXDOMAIN), Serie + Player-Domains müssen auflösen.
   Stand: 35 PASS / 0 FAIL.
2. **Fire-TV-App:** `powershell -File tools/tv-smoke-test.ps1` — adb: Verbindung,
   versionCode, Launcher-Start, Crash-Check (logcat), UI-Dump, TV-DNS-Ausgabe.
3. **Userscript:** `node pc/test/server.js` →
   `http://127.0.0.1:8765/test/test-popups.html` — 7 automatische Tests der
   Logik gegen die echte Datei (window.open-Verankerung, Kill, Dialoge, Push,
   Re-Assertion, Observer, _blank-Prevent) + manuelle Checks (Konsole `[SS]`,
   Klick-Verhalten, echte Seite mit Tampermonkey).

## Neu bauen (nach Änderungen am Code)

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1
```

Ablauf (ohne Gradle, direkt über die Android-SDK-Tools):
Icons/Banner → `aapt2 compile/link` → `javac` → **R8/D8 9.6.1** (dex) →
`classes.dex` ins APK → `zipalign` → `apksigner` (signiert mit `debug.keystore`).

Voraussetzungen: JDK im PATH + Android-SDK (`platforms;android-34`,
`build-tools;34.0.0`) unter `%LOCALAPPDATA%\Android\Sdk` (oder `ANDROID_HOME`).

> Hinweis: Das mitgelieferte `d8` aus build-tools 34.0.0 (R8 8.2.2-dev) crascht
> unter JDK 21 mit einem internen NPE – `build.ps1` umgeht das automatisch mit
> R8 9.6.1 von Google Maven (einmaliger Download, dann gecacht unter
> `%LOCALAPPDATA%\android-tools\r8\`).

> **`debug.keystore` sichern!** Alle Updates der App müssen mit demselben
> Keystore signiert sein, sonst kannst du sie nicht über die alte App
> installieren (`install -r`). Der Keystore liegt im Projektordner.

## Neue Version veröffentlichen (GitHub)

1. Version hochzählen – **zwei Stellen anpassen**:
   - `app/AndroidManifest.xml`: `android:versionCode="2"` (und ggf. `versionName`)
   - `app/src/de/serienstream/firetv/MainActivity.java`: `CURRENT_VERSION_CODE = 2`
2. Bauen + testen: `powershell -ExecutionPolicy Bypass -File build.ps1`
3. Committen + pushen:
   ```powershell
   git add -A
   git commit -m "v2"
   git push
   ```
4. Release mit APK-Asset anlegen (Tag muss `vN` sein):
   ```powershell
   gh release create v2 build\SerienStream-firetv.apk --title "v2" --notes "Was neu ist"
   ```
5. Fertig – alle Installationen finden das Update beim nächsten Start
   (oder manuell über das ≡-Menü).

> Das Repo ist **öffentlich**, damit der Update-Check der App ohne Token
> funktioniert (GitHub-API, 60 Requests/h – mehr als genug). Der eingecheckte
> `debug.keystore` ist ein normaler Debug-Schlüssel – für diese Side-load-App
> unproblematisch und nötig, damit Updates die Signatur behalten.

## Technischer Hintergrund

| | |
|---|---|
| package | `de.serienstream.firetv` |
| minSdk / targetSdk | 21 / 34 |
| Sprache | Java (nur Android-SDK-Klassen, keine Deps) |
| Berechtigungen | INTERNET, ACCESS_NETWORK_STATE, REQUEST_INSTALL_PACKAGES |
| Orientation | sensorLandscape (TV) |
| Ad-Block | `shouldInterceptRequest` (Host-Blockliste) + JS-Injection + Popup-Routing |
| DNS-Check | System-Resolver vs. Cloudflare DoH (`dns-query`) |
| Update | GitHub-API `releases/latest` → APK-Download → Installer-Intent |
| Signatur | eigener Debug-Keystore (v1+v2) |

## Troubleshooting

- **„DNS-Sperre erkannt"-Overlay** → siehe oben (DNS umstellen)
- **Schwarzer Bildschirm / nichts lädt** → Menü ≡ → „Cache & Cookies löschen",
  dann „Neu laden"; notfalls Fire TV neu starten
- **Player zeigt Turnstile-Häkchen** → mit D-Pad aufs Hächen, OK drücken
- **Video startet nicht** → liegt oft am Player-Host (voe/dood) selbst;
  Menü ≡ → andere Folge/Spiegel probieren
- **Play/Pause/Seek tut nichts** → nur wenn die Video-Bridge nicht
  injiziert werden konnte (Player blockt den HTML-Rewrite, z. B. Anti-Bot).
  Das Video läuft normal weiter; ≡-Menü → „Nächste Folge" funktioniert trotzdem.
- **„Nächste Folge" geht nicht** → die Erkennung braucht eine URL im Format
  `…/staffel-X/episode-Y`. Am Staffel-Ende wird episode-1 der nächsten
  Staffel versucht; gibt es die nicht, kommt eine Fehlerseite (Zurück reicht).
- **App nicht in der Apps-Reihe** → Fire TV: Einstellungen → Apps →
  „SerienStream" → starten (einmal manuell), liegt dann in der Reihe
- **Side-load verweigert** → Entwickleroptionen → „Apps von unbekannten Apps"
  bzw. beim Installieren den Fire TV-Stick erlauben