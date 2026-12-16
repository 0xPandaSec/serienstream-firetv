package de.serienstream.firetv;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONObject;

import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loest eine Episode zu einer echten HLS-URL auf.
 *
 * alter Pfad (Fast-Path, HTTP):
 *   Episode-Seite -> button data-play-url (VOE-Prioritaet)
 *   /r?t=...      -> 302 -> voe.sx -> Player-Host -> jwplayer-Playlist -> m3u8
 *
 * neuer Pfad (Turnstile, seit Ende 2026):
 *   /r?t=... liefert kein 302 mehr, sondern eine iframe-Bridge-Seite.
 *   Die Episode-Seite bettet /r?t= in ein iframe ein; das iframe postMessage't
 *   das Token zurueck; die Seite zeigt ein Modal mit Cloudflare-Turnstile.
 *   Erst POST /r?t=... mit gelöstem Turnstile + CSRF liefert den Redirect.
 *
 *   Ablauf: verstecktes WebView laedt die Episode-Seite -> Turnstile-Widget
 *   laeuft automatisch -> Token abwarten (auto-pass) bzw. per synthetischem Tap
 *   auf die Checkbox ausloesen -> POST aus Java mit Cookies -> 302 -> alte Kette.
 */
public final class Resolver {

    public interface Callback {
        void onResult(String m3u8);
        void onError(String msg);
        /** Fortschritts-Text fuer den Vorbereitungs-Screen. */
        void onPrepare(String msg);
        /** Turnstile-Phase: Prepare-Overlay ausblenden (Seite wird gezeigt). */
        void onShowSite();
    }

    private static final String TAG = "SerienStream";
    private static final int POLL_MS = 1500;
    private static final int TIMEOUT_MS = 95_000;

    /** Polt die decodierte JW-Playlist aus dem Player-Host. */
    private static final String POLL_JS =
            "(function(){try{var p=window.jwplayer&&window.jwplayer();"
            + "if(!p)return'';var pl=p.getPlaylist&&p.getPlaylist();"
            + "if(pl&&pl.length&&pl[0]&&pl[0].file&&/^https?:/.test(pl[0].file))return pl[0].file;"
            + "return'';}catch(e){return'';}})()";

    /** Seiten-Zustand: Token (t), CSRF, Turnstile-Widget vorhanden?, Fehler? */
    private static final String PAGE_INFO_JS =
            "(function(){try{"
            + "var f=document.getElementById('player-iframe');var t='';"
            + "if(f&&f.src){try{t=new URL(f.src).searchParams.get('t')||'';}catch(e){t='';}}"
            + "var csrf='';var ci=document.querySelector('#player-prepare-form input[name=\"_token\"]');"
            + "if(ci)csrf=ci.value||'';"
            + "var err='';var ee=document.getElementById('player-prepare-error');"
            + "if(ee)err=(ee.textContent||'').trim();"
            + "var tw=document.getElementById('player-prepare-turnstile');"
            + "var widget=!!(document.querySelector('#player-prepare-turnstile iframe')"
            + "||(tw&&tw.children.length>0)"
            + "||document.querySelector('iframe[src*=\"challenges.cloudflare.com\"]'));"
            + "return JSON.stringify({t:t,csrf:csrf,err:err,widget:widget,ready:document.readyState});"
            + "}catch(e){return JSON.stringify({err:'js:'+e.message});}})()";

    /** Turnstile-Token (cf-turnstile-response), leer wenn noch nicht gelöst. */
    private static final String TOKEN_JS =
            "(function(){try{var i=document.querySelector('input[name=\"cf-turnstile-response\"]');"
            + "return (i&&i.value)?i.value:'';}catch(e){return '';}})()";

    /** Position der Turnstile-Checkbox (CSS-Pixel) + Viewport-Groesse fuer den Tap.
     *  Das Challenge-iframe liegt in einer (closed) Shadow-Root und ist fuer
     *  querySelector unsichtbar — Fallback: Widget-Container-Rect, Checkbox
     *  sitzt am linken Rand des zentrierten ~305px-breiten Widgets. */
    private static final String CHECKBOX_JS =
            "(function(){try{"
            + "var f=document.querySelector('iframe[src*=\"challenges.cloudflare.com\"]');"
            + "var r;"
            + "if(f){r=f.getBoundingClientRect();}"
            + "else{var c=document.getElementById('player-prepare-turnstile');"
            + "if(!c||!c.children.length)return '';r=c.getBoundingClientRect();"
            + "r={left:r.left+(r.width-305)/2,top:r.top,width:305,height:65};}"
            + "var vv=window.visualViewport;"
            + "return JSON.stringify({x:r.left+30,y:r.top+r.height*0.5,"
            + "vw:vv?vv.width:window.innerWidth,vh:vv?vv.height:window.innerHeight,"
            + "rw:r.width,rh:r.height});"
            + "}catch(e){return '';}})()";

    /** Diagnose-Zustand der Prepare-Modal-Welt (fuer Logs). */
    private static final String DIAG_JS =
            "(function(){try{"
            + "var f=document.getElementById('player-iframe');"
            + "var modal=document.getElementById('playerPrepareModal');"
            + "var root=document.getElementById('episode-redirect-gate-root');"
            + "var tw=document.getElementById('player-prepare-turnstile');"
            + "return JSON.stringify({"
            + "iframeSrc:f?(f.src||'NONE').substring(0,70):'NO-IFRAME',"
            + "modalCls:modal?(modal.className||'').substring(0,50):'NO-MODAL',"
            + "modalShown:modal?modal.classList.contains('show'):false,"
            + "tier:root?root.getAttribute('data-redirect-gate-tier'):'NO-ROOT',"
            + "turnstile:typeof window.turnstile,"
            + "widgetDiv:tw?(tw.innerHTML?'has-content':'empty'):'NO-DIV',"
            + "widgetHtml:tw?(tw.innerHTML||'').substring(0,260).replace(/</g,'['):'',"
            + "err:(document.getElementById('player-prepare-error')||{}).textContent||''"
            + "});}catch(e){return JSON.stringify({diagErr:''+e});}})()";

    private static final Set<String> AD_HOSTS = new HashSet<>(Arrays.asList(
            "llvpn.com", "ueuee.com", "adbmi.com", "abelaunchshorts.com",
            "periodpennavigation.com", "chaliceguzzlerlandlord.com",
            "jwpltx.com", "bonusarrive.com", "ads-twitter.com"));

    private static volatile int generation = 0;

    /**
     * Standard-Adresse der Turnstile-Solver-API auf dem Raspberry Pi (LAN).
     * Ueberschreibbar ueber die Optionen-Seite (prefs "solver_url").
     * Löst die Cloudflare-Challenge in einem echten Stealth-Chromium (~15-25 s);
     * Token-IP-Bindung passt, weil TV + Pi im selben Heimnetz haengen.
     */
    public static final String SOLVER_BASE_DEFAULT = "http://192.168.178.167:5000";

    /** TEST-SCHALTER (lokal): true = Fast-Path ueberspringen, um den Pi-Solver zu pruefen. */
    private static final boolean SKIP_FAST_TEST = false;

    /**
     * Safety-Net: wenn das iframe-Bridge-Gate im WebView selbst einen 302 liefert,
     * laeuft der Player im (cross-origin) iframe — da kann kein evaluateJavascript
     * ran. Aber der JW-Player im iframe holt die signierte m3u8 per HTTP; jeder
     * Request (auch aus Subframes) passiert shouldInterceptRequest -> hier
     * mitschneiden und direkt zurueckgeben.
     */
    private static volatile String capturedM3u8 = null;

    private Resolver() { }

    /** WebView fuer den Resolver konfigurieren (Popups schlucken, Ad-Navigation blocken). */
    public static void configure(final WebView host) {
        WebSettings s = host.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setUserAgentString(Util.UA);
        try { CookieManager.getInstance().setAcceptCookie(true); } catch (Throwable ignored) { }

        host.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onCreateWindow(WebView view, boolean dialog, boolean userGesture,
                                                    Message resultMsg) {
                Log.d(TAG, "Resolver: Popup kassiert");
                return true; // Popup-Anfrage verwerfen
            }
        });
        host.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return isAdUrl(request.getUrl().toString());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return isAdUrl(url);
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                captureM3u8(request.getUrl().toString());
                return null; // normal laden lassen
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
                captureM3u8(url);
                return null;
            }
            @Override public void onPageStarted(WebView view, String url, Bitmap favicon) { }
        });
    }

    /** Signierte m3u8-Requests (auch aus Subframes) mitnehmen. */
    private static void captureM3u8(String url) {
        if (url == null || capturedM3u8 != null) return;
        try {
            String lower = url.toLowerCase();
            int q = lower.indexOf('?');
            String path = q >= 0 ? lower.substring(0, q) : lower;
            if (path.endsWith(".m3u8") && !url.contains("serienstream.to")) {
                capturedM3u8 = url;
                Log.i(TAG, "Resolver: m3u8 aus iframe mitgeschnitten");
            }
        } catch (Throwable ignored) { }
    }

    private static boolean isAdUrl(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase();
        for (String h : AD_HOSTS) if (lower.contains(h)) return true;
        return false;
    }

    // ------------------------------------------------------------- Orchestrierung

    /**
     * Komplette Resolve-Kette: erst HTTP-Fast-Path (302-Gate), dann
     * Turnstile-WebView-Flow. IO auf eigenem Thread, Callbacks auf UI-Thread.
     */
    public static void resolve(final Activity a, final String slug, final int season, final int ep,
                               final WebView host, final Callback cb) {
        final int gen = ++generation;
        capturedM3u8 = null; // Safety-Net aus altem Lauf leeren
        final Handler ui = new Handler(Looper.getMainLooper());
        ExecutorService io = Executors.newSingleThreadExecutor();
        io.execute(new Runnable() {
            @Override public void run() {
                String m3u8 = null;
                String err = null;
                String pageUrl = "https://serienstream.to/serie/" + slug
                        + "/staffel-" + season + "/episode-" + ep;
                try {
                    Log.i(TAG, "Resolver: Start " + slug + " S" + season + "E" + ep);
                    // WebView wieder reaktivieren (vorheriger Lauf hat pauseTimers gesetzt)
                    a.runOnUiThread(new Runnable() {
                        @Override public void run() {
                            try { host.resumeTimers(); } catch (Throwable ignored) { }
                            try { host.onResume(); } catch (Throwable ignored) { }
                        }
                    });

                    // --- Phase 0: Seite per HTTP holen (Kandidaten + Sitekey + CSRF + Cookies)
                    PageInfo pi = null;
                    try {
                        pi = fetchPage(slug, season, ep);
                    } catch (Throwable t) {
                        Log.w(TAG, "Resolver: fetchPage fehlgeschlagen: " + t.getMessage());
                    }
                    java.util.List<String> candidates = pi != null ? pi.candidates : new java.util.ArrayList<String>();

                    // --- Phase 1: HTTP-Fast-Path (funktioniert nur noch bei 302-Gates)
                    StringBuilder errors = new StringBuilder();
                    for (String playUrl : SKIP_FAST_TEST ? new java.util.ArrayList<String>() : candidates) {
                        if (gen != generation) { err = "cancelled"; break; }
                        try {
                            String target = followGate(playUrl);           // 2)
                            String playerUrl = extractPlayerTarget(target); // 3)
                            if (gen != generation) { err = "cancelled"; break; }
                            m3u8 = pollPlayerHost(a, host, playerUrl, gen); // 4)
                            break; // Erfolg
                        } catch (Throwable t) {
                            String msg = (t.getMessage() != null) ? t.getMessage() : String.valueOf(t);
                            Log.w(TAG, "Resolver: Fast-Path-Kandidat fehlgeschlagen: " + msg);
                            errors.append(msg).append(" | ");
                            if ("cancelled".equals(msg)) { err = "cancelled"; break; }
                        }
                    }

                    // --- Solver-Modus aus den Optionen (pi | manual | off)
                    android.content.SharedPreferences sp = a.getSharedPreferences(
                            "serienstream-native", android.content.Context.MODE_PRIVATE);
                    String solverMode = sp.getString("solver_mode", "pi");
                    String solverUrl = sp.getString("solver_url", SOLVER_BASE_DEFAULT);

                    // --- Phase 2: Pi-Solver (Turnstile in echtem Chromium auf dem RasPi)
                    if (m3u8 == null && !"cancelled".equals(err) && "pi".equals(solverMode)
                            && pi != null && !pi.candidates.isEmpty() && !pi.sitekey.isEmpty()) {
                        try {
                            cb.onPrepare("Sicherheitscheck wird auf dem Raspberry gelöst… (~20 s)");
                            String t = tFromPlayUrl(pi.candidates.get(0));
                            String target = solveWithSolver(solverUrl, pageUrl, pi.sitekey, t, pi.csrf, pi.cookies);
                            if (gen != generation) { err = "cancelled"; }
                            else {
                                String playerUrl = extractPlayerTarget(target);
                                m3u8 = pollPlayerHost(a, host, playerUrl, gen);
                            }
                        } catch (Throwable t) {
                            String msg = (t.getMessage() != null) ? t.getMessage() : String.valueOf(t);
                            Log.w(TAG, "Resolver: Pi-Solver fehlgeschlagen: " + msg);
                            errors.append("Solver: ").append(msg).append(" | ");
                            if ("cancelled".equals(msg)) { err = "cancelled"; }
                        }
                    }

                    // --- Phase 3: Turnstile-WebView-Flow (selbst lösen / letzter Ausweg)
                    if (m3u8 == null && !"cancelled".equals(err) && !"off".equals(solverMode)) {
                        cb.onPrepare("Sicherheitscheck wird vorbereitet…");
                        try {
                            m3u8 = turnstileFlow(a, host, pageUrl, gen, cb);
                        } catch (Throwable t) {
                            String msg = (t.getMessage() != null) ? t.getMessage() : String.valueOf(t);
                            Log.w(TAG, "Resolver: Turnstile-Flow fehlgeschlagen: " + msg);
                            if ("cancelled".equals(msg)) { err = "cancelled"; }
                            else err = "Turnstile: " + msg;
                        }
                    }

                    if (err == null && m3u8 == null) {
                        err = errors.length() > 0 ? errors.toString() : "Alle Resolve-Wege fehlgeschlagen";
                    }
                } catch (Throwable t) {
                    err = (t.getMessage() != null) ? t.getMessage() : String.valueOf(t);
                    Log.w(TAG, "Resolver-Fehler: " + err, t);
                }
                io.shutdown();
                final String fM3u8 = m3u8;
                final String fErr = err;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (fErr == null && fM3u8 != null) cb.onResult(fM3u8);
                        else if (fErr != null && !"cancelled".equals(fErr)) cb.onError(fErr);
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------- Turnstile-Flow

    /**
     * Laedt die Episode-Seite im (zeitweise sichtbaren) Resolver-WebView,
     * loest Turnstile (auto-pass oder synthetischer Tap + D-pad-Fallback),
     * postet /r mit Token + CSRF und haengt die alte Kette dran.
     */
    private static String turnstileFlow(final Activity a, final WebView host, final String pageUrl,
                                        final int gen, final Callback cb) throws Exception {
        // 1) WebView ZUERST fullscreen machen, dann Seite laden — die Seite muss
        //    im End-Viewport laid-out sein (Tap-Koordinaten sonst falsch).
        showWebView(a, host);
        cb.onShowSite();

        // 2) Episode-Seite im WebView laden
        a.runOnUiThread(new Runnable() {
            @Override public void run() { host.loadUrl(pageUrl); }
        });

        // 2) Warten: entweder Turnstile-Widget (Bridge-Gate) ODER die im iframe
        //   resolveden m3u8 (Gate lieferte im WebView-Fingerprint einen 302).
        JSONObject info = null;
        long start = System.currentTimeMillis();
        long lastDiag = 0;
        while (System.currentTimeMillis() - start < 30_000) {
            if (gen != generation) throw new Exception("cancelled");
            Thread.sleep(1200);
            String capInside = capturedM3u8;
            if (capInside != null) {
                Log.i(TAG, "Resolver: iframe hat selbst resolvert — m3u8 direkt nutzbar");
                quietWebView(a, host); // verstecktes WebView muss nicht weiterlaufen
                return capInside;
            }
            long now = System.currentTimeMillis();
            if (now - lastDiag > 5000) {
                lastDiag = now;
                String diag = evalJs(a, host, DIAG_JS);
                Log.i(TAG, "Resolver: DIAG " + diag);
            }
            info = parseJson(evalJs(a, host, PAGE_INFO_JS));
            if (info == null) continue;
            String pageErr = info.optString("err", "");
            if (info.optBoolean("widget")) break;
            if (!pageErr.isEmpty() && pageErr.length() > 3 && !pageErr.startsWith("js:")) {
                throw new Exception("Seite meldet: " + pageErr);
            }
        }
        String capAfter = capturedM3u8;
        if (capAfter != null) {
            quietWebView(a, host);
            return capAfter;
        }
        if (info == null || !info.optBoolean("widget")) {
            throw new Exception("Turnstile-Widget erschien nicht (ready="
                    + (info != null ? info.optString("ready", "?") : "?") + ")");
        }
        Log.i(TAG, "Resolver: Turnstile-Widget aktiv, warte auf Loesung…");
        cb.onPrepare("Sicherheitscheck läuft…");

        // 3) Auto-Pass abwarten (viele Umgebungen lösen Turnstile still aus)
        String token = pollToken(a, host, 20_000, gen);

        // 4) Fallback: synthetischer Tap auf die Checkbox (WebView ist fullscreen)
        if (token == null) {
            Log.i(TAG, "Resolver: Auto-Pass aus -> Tap");
            tapCheckbox(a, host);
            token = pollToken(a, host, 25_000, gen);
        }

        // 5) letzter Fallback: manueller Hinweis (D-pad kann die Checkbox fokussieren)
        if (token == null) {
            Log.i(TAG, "Resolver: Tap ohne Erfolg -> manueller Hinweis");
            cb.onPrepare("BITTE: Mit OK-Taste das Häkchen im Kasten bestätigen");
            Util.toast(a, "Sicherheitscheck: bitte das Häkchen mit OK bestätigen");
            token = pollToken(a, host, 90_000, gen);
        }

        try {
            if (token == null) throw new Exception("Turnstile wurde nicht gelöst");
            Log.i(TAG, "Resolver: Turnstile gelöst (" + token.length() + " Zeichen)");

            // aktuelle Credentials holen (t/csrf koennten sich geaendert haben)
            info = parseJson(evalJs(a, host, PAGE_INFO_JS));
            String t = info != null ? info.optString("t", "") : "";
            String csrf = info != null ? info.optString("csrf", "") : "";
            if (t.isEmpty()) throw new Exception("Kein Link-Token (t) auf der Seite");

            // 6) POST /r mit Token + CSRF + Cookies -> 302-Ziel
            String target = postGateWithTurnstile(t, csrf, token, pageUrl);

            // 7) alte Kette: voe/Player-Host -> JW-Playlist -> m3u8
            String playerUrl = extractPlayerTarget(target);
            if (gen != generation) throw new Exception("cancelled");
            return pollPlayerHost(a, host, playerUrl, gen);
        } finally {
            shrinkWebView(a, host);
        }
    }

    /** WebView-Ruhemodus: Timer + Media stoppen (nach erfolgreichem Resolve). */
    private static void quietWebView(final Activity a, final WebView host) {
        a.runOnUiThread(new Runnable() {
            @Override public void run() {
                try { host.pauseTimers(); } catch (Throwable ignored) { }
                try { host.onPause(); } catch (Throwable ignored) { }
            }
        });
    }

    /** Holt das Turnstile-Token; gibt null zurueck wenn die Zeit abläuft. */
    private static String pollToken(final Activity a, final WebView host, long timeoutMs, int gen)
            throws Exception {
        long start = System.currentTimeMillis();
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (gen != generation) throw new Exception("cancelled");
            Thread.sleep(1000);
            String v = evalJs(a, host, TOKEN_JS);
            if (v != null && v.length() > 20) {
                Log.i(TAG, "Resolver: Turnstile-Token nach "
                        + ((System.currentTimeMillis() - start) / 1000) + "s");
                return v;
            }
        }
        return null;
    }

    private static JSONObject parseJson(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        try { return new JSONObject(raw); } catch (Throwable t) { return null; }
    }

    /** JS auf dem UI-Thread ausführen, Wert (nullsicher) zurueck. */
    private static String evalJs(final Activity a, final WebView host, final String js) {
        final CountDownLatch latch = new CountDownLatch(1);
        final String[] result = new String[]{ null };
        a.runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    host.evaluateJavascript(js, new ValueCallback<String>() {
                        @Override public void onReceiveValue(String value) {
                            result[0] = Util.jsValueToString(value);
                            latch.countDown();
                        }
                    });
                } catch (Throwable t) {
                    latch.countDown();
                }
            }
        });
        try { latch.await(6, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        String v = result[0];
        return (v == null || v.isEmpty() || "null".equals(v) || "\"\"".equals(v)) ? null : v;
    }

    /** Resolver-WebView fullscreen ueber den Player legen ( fuer Turnstile-Klick ). */
    private static void showWebView(final Activity a, final WebView host) {
        a.runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) host.getLayoutParams();
                    lp.width = FrameLayout.LayoutParams.MATCH_PARENT;
                    lp.height = FrameLayout.LayoutParams.MATCH_PARENT;
                    lp.gravity = Gravity.TOP | Gravity.START;
                    host.setLayoutParams(lp);
                    host.bringToFront();
                    host.setFocusable(true);
                    host.setFocusableInTouchMode(true);
                    host.requestFocus();
                } catch (Throwable ignored) { }
            }
        });
        try { Thread.sleep(800); } catch (InterruptedException ignored) { }
    }

    /** Resolver-WebView wieder auf 2x2 dp schrumpfen. */
    private static void shrinkWebView(final Activity a, final WebView host) {
        a.runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) host.getLayoutParams();
                    lp.width = 2;
                    lp.height = 2;
                    lp.gravity = Gravity.BOTTOM | Gravity.START;
                    host.setLayoutParams(lp);
                } catch (Throwable ignored) { }
            }
        });
    }

    /** Synthetischer Tap auf die Turnstile-Checkbox (Cross-Origin-iframe via Koordinaten). */
    private static void tapCheckbox(final Activity a, final WebView host) {
        // Nach dem Reload (Viewport-Wechsel) darf das Widget etwas dauern.
        String raw = null;
        long t0 = System.currentTimeMillis();
        while (System.currentTimeMillis() - t0 < 25_000) {
            raw = evalJs(a, host, CHECKBOX_JS);
            if (raw != null) break;
            try { Thread.sleep(1000); } catch (InterruptedException ie) { }
        }
        final JSONObject o = parseJson(raw);
        if (o == null) { Log.w(TAG, "Resolver: Checkbox-Position unbekannt"); return; }
        Log.i(TAG, "Resolver: Checkbox-Rect css=(" + o.optDouble("x") + "," + o.optDouble("y")
                + ") size=(" + o.optDouble("rw") + "x" + o.optDouble("rh") + ")"
                + " viewport=" + o.optDouble("vw") + "x" + o.optDouble("vh"));
        final double cssX = o.optDouble("x", 0);
        final double cssY = o.optDouble("y", 0);
        final double vw = Math.max(1, o.optDouble("vw", 1));
        final double vh = Math.max(1, o.optDouble("vh", 1));
        // Retry: das Layout (fullscreen) muss uebertragen sein, sonst calcullt
        // der Tap gegen die alte 2x2-Groesse.
        final Runnable[] tapRetry = new Runnable[1];
        tapRetry[0] = new Runnable() {
            @Override public void run() {
                int w = host.getWidth(), h = host.getHeight();
                if (w <= 20 || h <= 20) {
                    Log.d(TAG, "Resolver: Tap wartet auf Layout (" + w + "x" + h + ")");
                    host.postDelayed(tapRetry[0], 300);
                    return;
                }
                float sx = (float) (cssX * w / vw);
                float sy = (float) (cssY * h / vh);
                Log.i(TAG, "Resolver: Tap auf Checkbox bei (" + sx + ", " + sy + ")");
                long down = SystemClock.uptimeMillis();
                MotionEvent e1 = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, sx, sy, 0);
                e1.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
                host.dispatchTouchEvent(e1);
                e1.recycle();
                MotionEvent e2 = MotionEvent.obtain(down, down + 120, MotionEvent.ACTION_UP, sx, sy, 0);
                e2.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
                host.dispatchTouchEvent(e2);
                e2.recycle();
            }
        };
        host.post(tapRetry[0]);
        try { Thread.sleep(400); } catch (InterruptedException ignored) { }
    }

    /**
     * POST /r?t=... mit gelöstem Turnstile + CSRF + WebView-Cookies.
     * Liefert das Redirect-Ziel (voe.sx/e/CODE oder Player-Host direkt).
     */
    private static String postGateWithTurnstile(String t, String csrf, String turnstile,
                                                String referer) throws Exception {
        return postGateWithTurnstile(t, csrf, turnstile, referer, "");
    }

    private static String postGateWithTurnstile(String t, String csrf, String turnstile,
                                                String referer, String sessionCookies) throws Exception {
        String url = "https://serienstream.to/r?t=" + enc(t);
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod("POST");
            c.setInstanceFollowRedirects(false);
            c.setDoOutput(true);
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", Util.UA);
            c.setRequestProperty("Referer", referer);
            c.setRequestProperty("Origin", "https://serienstream.to");
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            String cookies = sessionCookies != null ? sessionCookies : "";
            if (cookies.isEmpty()) {
                try {
                    String ck = CookieManager.getInstance().getCookie("https://serienstream.to/");
                    if (ck != null) cookies = ck;
                } catch (Throwable ignored) { }
            }
            if (!cookies.isEmpty()) c.setRequestProperty("Cookie", cookies);

            String body = "_token=" + enc(csrf) + "&t=" + enc(t)
                    + "&cf-turnstile-response=" + enc(turnstile);
            java.io.OutputStream os = c.getOutputStream();
            os.write(body.getBytes("UTF-8"));
            os.flush();
            os.close();

            int code = c.getResponseCode();
            String loc = c.getHeaderField("Location");
            if (loc != null && !loc.isEmpty()) {
                String abs = new URL(new URL(url), loc).toString();
                Log.i(TAG, "Resolver: Gate-POST (302) -> " + abs);
                return abs;
            }
            java.io.InputStream is = null;
            try { is = c.getInputStream(); } catch (Throwable t2) { is = c.getErrorStream(); }
            String respBody = readAll(is);
            String target = extractRedirectFromHtml(respBody);
            if (target != null) {
                String abs = new URL(new URL(url), target).toString();
                Log.i(TAG, "Resolver: Gate-POST (200/HTML) -> " + abs);
                return abs;
            }
            String snippet = respBody.length() > 200 ? respBody.substring(0, 200) : respBody;
            throw new Exception("Gate-POST ohne Ziel (HTTP " + code + "): "
                    + snippet.replaceAll("\\s+", " "));
        } finally {
            try { c.disconnect(); } catch (Throwable ignored) { }
        }
    }

    private static String enc(String s) throws UnsupportedEncodingException {
        return URLEncoder.encode(s == null ? "" : s, "UTF-8");
    }

    private static String readAll(java.io.InputStream is) {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(is, "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
        } catch (Throwable ignored) { }
        return sb.toString();
    }

    // ------------------------------------------------------------- HTTP-Teile

    /** Alles, was die Episode-Seite fuer die Resolve-Wege hergibt. */
    private static final class PageInfo {
        final java.util.List<String> candidates;
        final String sitekey;
        final String csrf;
        final String cookies; // "__ddg1_=..; __ddg9_=.." fuer den Gate-POST
        PageInfo(java.util.List<String> candidates, String sitekey, String csrf, String cookies) {
            this.candidates = candidates; this.sitekey = sitekey; this.csrf = csrf; this.cookies = cookies;
        }
    }

    /**
     * Episode-Seite per HTTP: Play-Link-Kandidaten (VOE/DE priorisiert),
     * Turnstile-Sitekey, CSRF-Token und Session-Cookies mitschneiden.
     */
    private static PageInfo fetchPage(String slug, int season, int ep) throws Exception {
        String url = "https://serienstream.to/serie/" + slug + "/staffel-" + season + "/episode-" + ep;
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        String html;
        String cookies = "";
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setRequestProperty("User-Agent", Util.UA);
            c.setRequestProperty("Accept", "text/html");
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("Episode-Seite HTTP " + code);
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            html = sb.toString();
            // Set-Cookie-Header einsammeln (name=value-Parts, fuer den spaeteren POST)
            StringBuilder ck = new StringBuilder();
            for (java.util.Map.Entry<String, java.util.List<String>> e : c.getHeaderFields().entrySet()) {
                if ("Set-Cookie".equalsIgnoreCase(e.getKey()) && e.getValue() != null) {
                    for (String sc : e.getValue()) {
                        int semi = sc.indexOf(';');
                        String nv = (semi > 0) ? sc.substring(0, semi) : sc;
                        if (nv.contains("=")) {
                            if (ck.length() > 0) ck.append("; ");
                            ck.append(nv.trim());
                        }
                    }
                }
            }
            cookies = ck.toString();
        } finally {
            try { c.disconnect(); } catch (Throwable ignored) { }
        }

        Pattern p = Pattern.compile("<\\w+\\b[^>]*data-play-url=\"([^\"]+)\"[^>]*>");
        Matcher m = p.matcher(html);
        String first = null, voeDe = null, voe = null, doodDe = null;
        while (m.find()) {
            String tag = m.group();
            String play = m.group(1).replace("&amp;", "&");
            String prov = attr(tag, "data-provider-name").toLowerCase();
            String lang = attr(tag, "data-language-label").toLowerCase();
            if (first == null) first = play;
            if (prov.contains("voe")) {
                if (lang.contains("deutsch") && voeDe == null) voeDe = play;
                if (voe == null) voe = play;
            }
            if (doodDe == null && prov.contains("dood") && lang.contains("deutsch")) doodDe = play;
        }
        java.util.List<String> out = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String cand : new String[]{ voeDe, voe, doodDe, first }) {
            if (cand != null && seen.add(cand)) out.add(cand);
        }
        if (out.isEmpty()) throw new Exception("Keine data-play-url-Links auf Episode-Seite");

        String sitekey = "";
        Matcher ms = Pattern.compile("data-turnstile-sitekey=\"([^\"]+)\"").matcher(html);
        if (ms.find()) sitekey = ms.group(1);
        String csrf = "";
        Matcher mc = Pattern.compile("name=\"_token\"\\s+value=\"([^\"]+)\"").matcher(html);
        if (mc.find()) csrf = mc.group(1);

        Log.i(TAG, "Resolver: " + out.size() + " Play-Link-Kandidaten (beste: "
                + (voeDe != null ? "VOE/DE" : voe != null ? "VOE" : doodDe != null ? "DOOD/DE" : "erster")
                + ") sitekey=" + (sitekey.isEmpty() ? "kein" : "ja") + " cookies=" + (cookies.isEmpty() ? "keine" : "ja"));
        return new PageInfo(out, sitekey, csrf, cookies);
    }

    /** t-Token (URL-dekodiert) aus einem /r?t=...-Play-Link holen. */
    private static String tFromPlayUrl(String playUrl) throws Exception {
        int i = playUrl.indexOf("t=");
        if (i < 0) throw new Exception("Play-Link ohne t-Parameter");
        String tEnc = playUrl.substring(i + 2);
        int amp = tEnc.indexOf('&');
        if (amp >= 0) tEnc = tEnc.substring(0, amp);
        return java.net.URLDecoder.decode(tEnc, "UTF-8");
    }

    /** Einfacher GET, Body als String ( fuer Solver-API ). */
    private static String httpGetBody(String urlStr) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            c.setConnectTimeout(6000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", Util.UA);
            int code = c.getResponseCode();
            java.io.InputStream is = (code >= 200 && code < 300) ? c.getInputStream() : c.getErrorStream();
            return readAll(is);
        } finally {
            try { c.disconnect(); } catch (Throwable ignored) { }
        }
    }

    /**
     * Pi-Solver-Pfad: Turnstile auf dem RasPi loessen lassen, dann Gate-POST
     * mit Token + CSRF + Session-Cookies. Liefert das Redirect-Ziel (voe/Player).
     */
    private static String solveWithSolver(String base, String pageUrl, String sitekey, String t,
                                          String csrf, String cookies) throws Exception {
        String start = httpGetBody(base + "/turnstile?url="
                + enc(pageUrl) + "&sitekey=" + enc(sitekey));
        JSONObject jo;
        try { jo = new JSONObject(start); } catch (Throwable tt) {
            throw new Exception("Solver-Antwort unlesbar: " + start.substring(0, Math.min(120, start.length())));
        }
        String taskId = jo.optString("task_id", "");
        if (taskId.isEmpty()) throw new Exception("Solver ohne task_id");
        Log.i(TAG, "Resolver: Solver-Task gestartet, warte…");

        long deadline = System.currentTimeMillis() + 100_000;
        String token = null;
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(3000);
            String res = httpGetBody(base + "/result?id=" + enc(taskId));
            JSONObject jr;
            try { jr = new JSONObject(res); } catch (Throwable tt) { continue; }
            String val = jr.optString("value", "");
            if (!val.isEmpty()) { token = val; break; }
            String status = jr.optString("status", "");
            if (!status.isEmpty() && !"processing".equals(status)) {
                throw new Exception("Solver-Status: " + status);
            }
        }
        if (token == null) throw new Exception("Solver-Timeout (100s)");
        Log.i(TAG, "Resolver: Solver-Token erhalten (" + token.length() + " Zeichen)");

        return postGateWithTurnstile(t, csrf, token, pageUrl, cookies);
    }

    private static String attr(String tag, String name) {
        Matcher m = Pattern.compile(name + "=\"([^\"]*)\"").matcher(tag);
        return m.find() ? m.group(1) : "";
    }

    /**
     * /r?t=... -> Redirect-Ziel (voe.sx/e/CODE).
     * Fast-Path: 302 + Location. Bridge-Seite (200) -> Exception (Turnstile-Flow uebernimmt).
     */
    private static String followGate(String playUrl) throws Exception {
        String url = playUrl.startsWith("http") ? playUrl : "https://serienstream.to" + playUrl;
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(6000);
            c.setReadTimeout(6000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", Util.UA);
            c.setRequestProperty("Referer", "https://serienstream.to/");
            int code = c.getResponseCode();
            String loc = c.getHeaderField("Location");
            if (loc != null && !loc.isEmpty()) {
                String abs = new URL(new URL(url), loc).toString();
                Log.i(TAG, "Resolver: Gate-FAST (302) -> " + abs);
                return abs;
            }
            // 200-Fall: Bridge-Seite? -> sofort an den Turnstile-Flow
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            String body = sb.toString();
            if (body.contains("frameBridge")) {
                throw new Exception("Turnstile noetig (Bridge-Seite)");
            }
            String target = extractRedirectFromHtml(body);
            if (target != null) {
                String abs = new URL(new URL(url), target).toString();
                Log.i(TAG, "Resolver: Gate (200/HTML) -> " + abs);
                return abs;
            }
            String snippet = body.length() > 200 ? body.substring(0, 200) : body;
            throw new Exception("Redirect-Gate ohne Ziel (HTTP " + code + "): " + snippet.replaceAll("\\s+", " "));
        } finally {
            try { c.disconnect(); } catch (Throwable ignored) { }
        }
    }

    /** Sucht ein Redirect-Ziel in HTML (meta-refresh, window.location, voe-Link). */
    private static String extractRedirectFromHtml(String body) {
        if (body == null) return null;
        Matcher mr = Pattern.compile("http-equiv\\s*=\\s*[\"']?refresh[\"']?[^>]*url\\s*=\\s*([^\"';>]+)",
                Pattern.CASE_INSENSITIVE).matcher(body);
        if (mr.find()) return mr.group(1).trim();
        Matcher mw = Pattern.compile("window\\.location(?:\\.href)?\\s*=\\s*['\"]([^'\"]+)['\"]").matcher(body);
        if (mw.find()) return mw.group(1);
        Matcher mv = Pattern.compile("https?://(?:www\\.)?voe\\.sx/e/[A-Za-z0-9]+").matcher(body);
        if (mv.find()) return mv.group();
        return null;
    }

    /** voe-Embed-Seite -> echter Player-Host (aus JS-Redirect extrahieren). */
    private static String extractPlayerTarget(String voeUrl) throws Exception {
        if (voeUrl != null && !voeUrl.contains("voe.sx")) {
            // bereits ein echter Player-Host (nicht voe) -> direkt nutzen
            Log.i(TAG, "Resolver: Ziel ist bereits Player-Host");
            return voeUrl;
        }
        String body = Util.httpGet(voeUrl, "text/html", Util.UA);
        if (body == null) return voeUrl;
        Matcher m = Pattern.compile("window\\.location\\.href\\s*=\\s*['\"]([^'\"]+)['\"]").matcher(body);
        String target = voeUrl;
        if (m.find()) target = m.group(1);
        Log.i(TAG, "Resolver: voe -> " + target);
        return target;
    }

    /** Player-Host im WebView laden + Playlist-Urheber per Poll abfragen. */
    private static String pollPlayerHost(final Activity a, final WebView host, final String playerUrl,
                                         final int gen) throws Exception {
        a.runOnUiThread(new Runnable() {
            @Override public void run() { host.loadUrl(playerUrl); }
        });
        long start = System.currentTimeMillis();
        int polls = 0;
        while (System.currentTimeMillis() - start < TIMEOUT_MS) {
            if (gen != generation) throw new Exception("cancelled");
            Thread.sleep(POLL_MS);
            polls++;
            String v = evalJs(a, host, POLL_JS);
            if (v != null && v.startsWith("http")) {
                Log.i(TAG, "Resolver: Playlist nach " + polls + " Polls / "
                        + ((System.currentTimeMillis() - start) / 1000) + "s");
                quietWebView(a, host); // JW-Seite darf nicht heimlich weiterlaufen
                shrinkWebView(a, host); // fullscreen-seite wuerst sonst dem Video weg
                return v;
            }
        }
        throw new Exception("Resolve-Timeout (95s, " + polls + " Polls)");
    }
}