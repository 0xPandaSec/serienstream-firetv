package de.serienstream.firetv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.StrictMode;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.JsPromptResult;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * SerienStream für Fire TV / Android TV.
 *
 * - Lädt serienstream.to (oder .cx als Spiegel) in einem WebView
 * - Blockt Werbung/Popunders (Host-Blockliste + JS-Abschaltung)
 * - Erkennt die CUII-DNS-Sperre des Internetanbieters und erklärt die Lösung
 * - Fire-TV-taugliche Bedienung: D-Pad, Zurück (2x = Beenden), Menü (≡)
 */
public class MainActivity extends Activity {

    private static final String TAG = "SerienStream";
    private static final String PREFS = "serienstream_prefs";
    private static final String KEY_BASE = "base_url";
    private static final String DEFAULT_BASE = "https://serienstream.to/";
    private static final String MIRROR_BASE = "https://serienstream.cx/";

    /** Öffentliches GitHub-Repo für den Update-Check (Releases mit APK). */
    private static final String GITHUB_REPO = "0xPandaSec/serienstream-firetv";
    /** Installierte Version – muss zu android:versionCode im Manifest passen. */
    private static final int CURRENT_VERSION_CODE = 16;

    /** Eingebaute Blockliste (Domains, Subdomains werden automatisch mit erfasst). */
    private static final List<String> BUILTIN_BLOCKED = Arrays.asList(
            // SerienStream-Popunder/Ad-Netzwerke ( Stand: Dez 2026 )
            "llvpn.com",
            "ueuee.com",
            "ablelaunchshorts.com",
            "periodpennavigation.com",
            // Defensive: gängige Ad-/Tracker-/Push-Netzwerke
            "doubleclick.net",
            "2mdn.net",
            "googlesyndication.com",
            "googleadservices.com",
            "google-analytics.com",
            "googletagmanager.com",
            "adnxs.com",
            "rubiconproject.com",
            "pubmatic.com",
            "openx.net",
            "smartadserver.com",
            "amazon-adsystem.com",
            "adcash.com",
            "adsafeprotected.com",
            "popcash.net",
            "propellerpops.com",
            "exoclick.com",
            "adbmi.com",
            "hilltopads.net",
            "taboola.com",
            "outbrain.com",
            "coin-have.com",
            "crypto-loot.com",
            "webminepool.com"
    );

    /** JS, das nach jedem Seitenladen injiziert wird (Popups/Dialoge/Push abschalten). */
    private static final String AD_JS =
            "(function(){try{" +
            "window.open=function(){return null;};" +
            "window.alert=function(){};" +
            "window.confirm=function(){return true;};" +
            "window.prompt=function(){return '';};" +
            "try{if(window.Notification&&Notification.requestPermission){" +
            "Notification.requestPermission=function(cb){if(cb){cb('denied');}}}catch(e){}" +
            "}catch(e){}})();";

    /** Prüft, ob die geladene Seite die CUII-Sperrseite ist. Liefert "1" oder "0". */
    private static final String BLOCK_CHECK_JS =
            "(function(){try{" +
            "var t='';try{t=(document.body&&document.body.innerText)||'';}catch(e){}" +
            "t=t.toLowerCase().substring(0,4000);" +
            "var ti=((document.title)||'').toLowerCase();" +
            "return ((t.indexOf('urheberrechtlichen')>=0&&t.indexOf('nicht verf\u00fcgbar')>=0)" +
            "||ti.indexOf('cuii')>=0||t.indexOf('cuii.info')>=0)?'1':'0';" +
            "}catch(e){return '0';}})();";

    /**
     * Video-Bridge. Wird im Haupt-Frame (per evaluateJavascript) UND in
     * Player-Iframes (per HTML-Rewrite in shouldInterceptRequest) injiziert.
     * - sammelt alle <video>-Elemente und meldet Zustand (play/pause/ended/...)
     *   ueber postMessage-Kette bis in den Haupt-Frame, dort an Native weiter
     * - nimmt Befehle entgegen (toggle/play/pause/seek) und leitet sie an
     *   verschachtelte Iframes weiter
     */
    private static final String BRIDGE_JS =
            "(function(){" +
            "if (window.__ssBridge) return;" +
            "window.__ssBridge = true;" +
            "var nativeBridge = null;" +
            "try { nativeBridge = window.__ssAndroidBridge || null; } catch(e){}" +
            "function collect(){ return Array.prototype.slice.call(document.querySelectorAll('video')); }" +
            "function post(data){ try { if (window.parent && window.parent !== window) window.parent.postMessage(data, '*'); } catch(e){} }" +
            "function toNative(d){ try { if (nativeBridge && nativeBridge.onVideoState) nativeBridge.onVideoState(JSON.stringify(d)); } catch(e){} }" +
            "function report(d){ d.__ss = 1; post(d); toNative(d); }" +
            "function bind(v){" +
            "  if (v.__ssBound) return;" +
            "  v.__ssBound = true;" +
            "  v.addEventListener('play', function(){ report({type:'play'}); });" +
            "  v.addEventListener('playing', function(){ report({type:'playing'}); });" +
            "  v.addEventListener('pause', function(){ report({type:'pause'}); });" +
            "  v.addEventListener('ended', function(){ report({type:'ended'}); });" +
            "  v.addEventListener('loadedmetadata', function(){ report({type:'meta', d: v.duration || 0}); });" +
            "  var lastProg = 0;" +
            "  v.addEventListener('timeupdate', function(){" +
            "    var n = Date.now();" +
            "    if (n - lastProg > 2000) { lastProg = n; report({type:'progress', t: Math.floor(v.currentTime || 0), d: Math.floor(v.duration || 0)}); }" +
            "  });" +
            "}" +
            "var tries = 0;" +
            "var iv = setInterval(function(){" +
            "  tries++;" +
            "  var vids = collect();" +
            "  for (var i = 0; i < vids.length; i++) bind(vids[i]);" +
            "  if (tries > 120) clearInterval(iv);" +
            "}, 500);" +
            "function handleCmd(d){" +
            "  var vids = collect();" +
            "  for (var i = 0; i < vids.length; i++){" +
            "    var v = vids[i];" +
            "    try {" +
            "      if (d.cmd === 'toggle') { if (v.paused) { v.play(); } else { v.pause(); } }" +
            "      else if (d.cmd === 'play') { v.play(); }" +
            "      else if (d.cmd === 'pause') { v.pause(); }" +
            "      else if (d.cmd === 'seek') {" +
            "        var t = (v.currentTime || 0) + (d.delta || 0);" +
            "        if (v.duration && isFinite(v.duration)) { t = Math.max(0, Math.min(t, v.duration - 0.2)); }" +
            "        v.currentTime = t;" +
            "      }" +
            "    } catch(e){}" +
            "  }" +
            "  var fwd = {__ssCmd: 1, cmd: d.cmd, delta: d.delta};" +
            "  var frames = document.querySelectorAll('iframe');" +
            "  for (var f = 0; f < frames.length; f++) { try { frames[f].contentWindow.postMessage(fwd, '*'); } catch(e){} }" +
            "}" +
            "window.addEventListener('message', function(ev){" +
            "  var d = ev.data;" +
            "  if (!d || typeof d !== 'object') return;" +
            "  if (d.__ssCmd === 1) { handleCmd(d); }" +
            "  else if (d.__ss === 1) {" +
            "    if (window.parent && window.parent !== window) { try { window.parent.postMessage(d, '*'); } catch(e){} }" +
            "    toNative(d);" +
            "  }" +
            "});" +
            "window.__ssVideoCmd = function(json){ try { handleCmd(JSON.parse(json)); } catch(e){} };" +
            "})();";

    /** Sucht auf einer Folgen-Seite den Link zur naechsten Folge (DOM-Durchsuchung). */
    private static final String NEXT_EP_JS =
            "(function(){" +
            "try {" +
            "  var m = location.pathname.match(/staffel-(\\d+)\\/episode-(\\d+)/);" +
            "  if (!m) return '';" +
            "  var S = m[1], E = parseInt(m[2], 10);" +
            "  var t1 = '/staffel-' + S + '/episode-' + (E + 1);" +
            "  var t2 = '/staffel-' + (parseInt(S, 10) + 1) + '/episode-1';" +
            "  var links = document.querySelectorAll('a[href]');" +
            "  var i, h;" +
            "  for (i = 0; i < links.length; i++) { h = links[i].getAttribute('href') || ''; if (h.indexOf(t1) >= 0) return links[i].href; }" +
            "  for (i = 0; i < links.length; i++) { h = links[i].getAttribute('href') || ''; if (h.indexOf(t2) >= 0) return links[i].href; }" +
            "  return '';" +
            "} catch(e) { return ''; }" +
            "})();";

    private WebView webView;
    private FrameLayout root;
    private ProgressBar progress;
    private FrameLayout overlayContainer;
    private boolean overlayVisible;

    private SharedPreferences prefs;
    private final Set<String> blockedHosts = new HashSet<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<WebView> popups = new ArrayList<>();

    private String lastUrl = "";
    private long lastBackPress = 0;
    private volatile boolean dnsCheckRunning;
    private boolean dnsWarnShown;
    private boolean errorShownForLoad;

    /** JS→Native-Brücke: erhält Video-Zustände aus der injizierten Bridge-JS. */
    private final Object videoBridge = new Object() {
        @JavascriptInterface
        public void onVideoState(final String json) {
            main.post(new Runnable() {
                @Override public void run() { handleVideoState(json); }
            });
        }
    };

    private volatile String cachedUserAgent;
    private boolean uaRequested;
    private long ffPressTime;
    private boolean ffLongFired;
    private boolean endedHintShown;
    private boolean cacheClearedForBlock = false;

    private View fullscreenContainer;
    private WebChromeClient.CustomViewCallback videoCallback;

    // ------------------------------------------------------------------ Update (GitHub)

    private volatile boolean updateCheckRunning = false;
    private volatile boolean updateDownloadRunning = false;
    private volatile boolean updateCancelRequested = false;
    private TextView updateProgTv = null;

    // ------------------------------------------------------------------ UI-Aufbau

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // file://-URI für den APK-Installer erlauben (targetSdk 34 sonst FileUriExposedException)
        StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder().build());

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        loadBlockLists();

        root = new FrameLayout(this);

        webView = new WebView(this);
        // Remote-Debugging erlauben (CDP via "adb forward") – fuer Tests/Fehlersuche
        webView.setWebContentsDebuggingEnabled(true);
        webView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        configureWebView();
        // JS→Native-Brücke für Video-Zustände (muss VOR dem ersten Seitenladen registriert sein)
        webView.addJavascriptInterface(videoBridge, "__ssAndroidBridge");
        root.addView(webView);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        progress.setIndeterminate(false);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        root.addView(progress);

        overlayContainer = new FrameLayout(this);
        overlayContainer.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlayContainer.setBackgroundColor(Color.argb(240, 8, 10, 18));
        overlayContainer.setVisibility(View.GONE);
        root.addView(overlayContainer);

        setContentView(root);

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
            String url = savedInstanceState.getString("current_url");
            if (url != null && url.startsWith("http")) {
                webView.loadUrl(url);
            } else {
                webView.loadUrl(currentBase());
            }
        } else {
            String startUrl = getIntent().getStringExtra("startUrl");
            if (startUrl != null && startUrl.startsWith("http")) {
                webView.loadUrl(startUrl);
            } else {
                webView.loadUrl(currentBase());
            }
        }

        main.postDelayed(new Runnable() {
            @Override public void run() { checkDns(false); }
        }, 800);
        main.postDelayed(new Runnable() {
            @Override public void run() { checkForUpdate(false); }
        }, 6000);
    }

    private void configureWebView() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(true);
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            try {
                // Safe Browsing könnte Streaming-Domains als "gefährlich" markieren
                s.setSafeBrowsingEnabled(false);
            } catch (Throwable ignored) { }
        }

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.setWebChromeClient(chromeClient);
        webView.setWebViewClient(webClient);
    }

    // ------------------------------------------------------------------ AdBlock

    private void loadBlockLists() {
        blockedHosts.clear();
        for (String h : BUILTIN_BLOCKED) blockedHosts.add(h);
        // Optionale zusätzliche Liste: /sdcard/Android/data/de.serienstream.firetv/files/blocklist.txt
        try {
            java.io.File f = new java.io.File(getExternalFilesDir(null), "blocklist.txt");
            if (f.exists()) {
                BufferedReader r = new BufferedReader(new InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
                String line;
                while ((line = r.readLine()) != null) {
                    line = line.trim().toLowerCase(Locale.ROOT);
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    if (line.startsWith(".")) line = line.substring(1);
                    blockedHosts.add(line);
                }
                r.close();
                Log.i(TAG, "blocklist.txt geladen: " + blockedHosts.size() + " Einträge gesamt");
            }
        } catch (Throwable t) {
            Log.w(TAG, "blocklist.txt konnte nicht geladen werden: " + t);
        }
    }

    /** true = request unterdrücken (leere 200-Antwort). */
    private boolean isBlocked(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.endsWith("/tag.min.js")) return true; // Popunder-Loader dieser Netzwerke
        Uri uri = Uri.parse(url);
        String host = uri.getHost();
        if (host == null) return false;
        host = host.toLowerCase(Locale.ROOT);
        for (String e : blockedHosts) {
            if (host.equals(e) || host.endsWith("." + e)) return true;
        }
        return false;
    }

    private WebResourceResponse emptyResponse() {
        return new WebResourceResponse("text/plain", "utf-8",
                new ByteArrayInputStream(new byte[0]));
    }

    // ------------------------------------------------------------------ WebViewClient

    private final WebViewClient webClient = new WebViewClient() {

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            String url = request.getUrl().toString();
            if (isBlocked(url)) {
                Log.d(TAG, "blockiert: " + url);
                return emptyResponse();
            }
            // Player-Iframes: Video-Bridge ins HTML injizieren (Play/Pause/Seek moeglich)
            WebResourceResponse rewritten = tryRewriteIframeHtml(request);
            if (rewritten != null) return rewritten;
            return null;
        }

        @Override
        @SuppressWarnings("deprecation")
        public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
            if (isBlocked(url)) {
                Log.d(TAG, "blockiert: " + url);
                return emptyResponse();
            }
            return null;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String scheme = uri.getScheme();
            if (scheme == null) return false;
            if (!scheme.equals("http") && !scheme.equals("https") && !scheme.equals("about")
                    && !scheme.equals("data") && !scheme.equals("blob") && !scheme.equals("javascript")) {
                // intent:, magnet: o.ä. – auf dem Fire TV meist nichts passendes → verwerfen
                return true;
            }
            if (isBlocked(uri.toString())) return true; // Ad-Navigation fressen
            return false; // alles im selben WebView laden
        }

        @Override
        @SuppressWarnings("deprecation")
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            if (url == null) return false;
            if (url.startsWith("http://") || url.startsWith("https://")) {
                return isBlocked(url);
            }
            return false;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            lastUrl = url == null ? "" : url;
            errorShownForLoad = false;
            endedHintShown = false;
            progress.setVisibility(View.VISIBLE);
            if (!uaRequested && webView != null) {
                uaRequested = true;
                webView.evaluateJavascript("navigator.userAgent", new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String value) {
                        String ua = jsValueToString(value);
                        if (ua != null && ua.startsWith("Mozilla")) cachedUserAgent = ua;
                    }
                });
            }
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            progress.setVisibility(View.GONE);
            if (url == null) return;
            webView.evaluateJavascript(AD_JS, null);
            webView.evaluateJavascript(BRIDGE_JS, null);

            // Nur auf der Haupt-Domain der Seite auf die CUII-Sperrseite prüfen
            String baseHost = Uri.parse(currentBase()).getHost();
            String pageHost = Uri.parse(url).getHost();
            if (baseHost != null && baseHost.equalsIgnoreCase(pageHost)) {
                webView.evaluateJavascript(BLOCK_CHECK_JS, new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String value) {
                        Log.i(TAG, "CUII-Inhaltscheck: " + value + " (" + url + ")");
                        if ("\"1\"".equals(value)) {
                            if (!cacheClearedForBlock) {
                                // Sonderfall: ALTE CUII-Seite im WebView-Cache, obwohl das
                                // DNS inzwischen sauber ist -> einmal Cache leeren + neu laden
                                cacheClearedForBlock = true;
                                Log.w(TAG, "CUII-Seite erkannt – Cache leeren + neu laden (veraltete Sperseite?)");
                                toast("Gesperrte Seite im Cache – leeren und neu laden…");
                                webView.clearCache(true);
                                webView.loadUrl(currentBase());
                            } else {
                                showDnsOverlay();
                            }
                        }
                    }
                });
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request != null && request.isForMainFrame()) {
                showLoadError(error != null ? error.toString() : "unbekannter Fehler");
            }
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
            String baseHost = Uri.parse(currentBase()).getHost();
            String failHost = failingUrl != null ? Uri.parse(failingUrl).getHost() : null;
            if (baseHost != null && baseHost.equalsIgnoreCase(failHost)) {
                showLoadError(description + " (Code " + errorCode + ")");
            }
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
            if (request != null && request.isForMainFrame() && errorResponse != null) {
                showLoadError("HTTP " + errorResponse.getStatusCode());
            }
        }

        @Override
        public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            // Robust: error.getUrl() bevorzugen – lastUrl ist beim ersten Seitenlauf
            // noch leer, was sonst zu "Zertifikat abgelehnt: null" + abgebrochenem Load führt
            String failedUrl = null;
            try { failedUrl = (error != null) ? error.getUrl() : null; } catch (Throwable ignored) { }
            String url = (failedUrl != null && !failedUrl.isEmpty()) ? failedUrl
                    : ((lastUrl != null && !lastUrl.isEmpty()) ? lastUrl : null);
            String host = null;
            if (url != null) {
                try { host = Uri.parse(url).getHost(); } catch (Throwable ignored) { }
            }
            boolean isMain = host != null && (
                    host.equals("serienstream.to") || host.endsWith(".serienstream.to")
                 || host.equals("serienstream.cx")  || host.endsWith(".serienstream.cx"));
            if (isMain || host == null) {
                // Daten Dome / unvollständige Ketten auf dem Fire TV tolerieren.
                // host == null (URL nicht ermittelbar) ebenfalls weitermachen statt den Start zu brechen.
                handler.proceed();
                Log.w(TAG, "SSL-Fehler (proceed): url=" + url + " host=" + host
                        + " code=" + ((error != null) ? error.getPrimaryError() : -1));
            } else {
                handler.cancel();
                Log.w(TAG, "SSL-Fehler (cancel): host=" + host + " url=" + url);
                toast("Zertifikat abgelehnt: " + host);
            }
        }
    };

    // ------------------------------------------------------------------ WebChromeClient

    private final WebChromeClient chromeClient = new WebChromeClient() {

        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            progress.setProgress(newProgress);
            progress.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
        }

        @Override
        public void onPermissionRequest(PermissionRequest request) {
            request.deny(); // keine Kamera/Mikro/Notifications nötig
        }

        @Override
        public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
            result.confirm();
            return true;
        }

        @Override
        public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
            result.confirm();
            return true;
        }

        @Override
        public boolean onJsPrompt(WebView view, String url, String message, String defaultValue, JsPromptResult result) {
            result.confirm("");
            return true;
        }

        @Override
        public boolean onCreateWindow(WebView view, boolean isDialog, boolean userGesture, Message resultMsg) {
            // Popups (z.B. target=_blank oder window.open) im selben WebView öffnen
            final WebView popup = new WebView(MainActivity.this);
            popup.getSettings().setJavaScriptEnabled(true);
            popup.getSettings().setDomStorageEnabled(true);
            popup.getSettings().setSupportMultipleWindows(true);
            popup.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                    routePopupToMain(v, request.getUrl().toString());
                    return true;
                }

                @Override
                public void onPageStarted(WebView v, String url, Bitmap favicon) {
                    routePopupToMain(v, url);
                }
            });
            popups.add(popup);

            Object transportObj = resultMsg.obj;
            if (transportObj instanceof WebView.WebViewTransport) {
                WebView.WebViewTransport transport = (WebView.WebViewTransport) transportObj;
                transport.setWebView(popup);
                resultMsg.sendToTarget();
                return true;
            }
            popups.remove(popup);
            try { popup.destroy(); } catch (Throwable ignored) { }
            return false;
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (videoCallback != null) {
                callback.onCustomViewHidden(); // schon im Vollbild
                return;
            }
            videoCallback = callback;
            FrameLayout container = new FrameLayout(MainActivity.this);
            container.setBackgroundColor(Color.BLACK);
            container.addView(view, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            fullscreenContainer = container;
            ((ViewGroup) getWindow().getDecorView()).addView(container,
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        @Override
        public void onHideCustomView() {
            hideFullscreenSafely();
        }
    };

    private void routePopupToMain(WebView popup, String url) {
        if (url == null || url.isEmpty()) return;
        if (url.startsWith("about:") || url.startsWith("javascript:")
                || url.startsWith("data:") || url.startsWith("blob:")) return;
        destroyPopup(popup);
        if (isBlocked(url)) {
            Log.d(TAG, "Popup blockiert: " + url);
            return;
        }
        webView.loadUrl(url);
    }

    private void destroyPopup(WebView popup) {
        popups.remove(popup);
        try { popup.destroy(); } catch (Throwable ignored) { }
    }

    private void hideFullscreenSafely() {
        if (fullscreenContainer != null) {
            try { ((ViewGroup) getWindow().getDecorView()).removeView(fullscreenContainer); } catch (Throwable ignored) { }
            fullscreenContainer = null;
        }
        if (videoCallback != null) {
            try { videoCallback.onCustomViewHidden(); } catch (Throwable ignored) { }
            videoCallback = null;
        }
        webView.requestFocus();
    }

    // ------------------------------------------------------------------ Video-Bridge & Media-Tasten

    /** Schickt einen Befehl an die Bridge-JS (Haupt-Frame → Iframes via postMessage-Kette). */
    private void videoCmd(String cmd, int delta) {
        if (webView == null) return;
        String js = "window.__ssVideoCmd&&window.__ssVideoCmd('{\"cmd\":\"" + cmd + "\",\"delta\":" + delta + "}')";
        webView.evaluateJavascript(js, null);
    }

    private void handleVideoState(String json) {
        try {
            JSONObject o = new JSONObject(json);
            String type = o.optString("type", "");
            if ("ended".equals(type)) {
                if (!endedHintShown) {
                    endedHintShown = true;
                    toast("Folge zu Ende – ⏩ gedrückt halten für die nächste Folge (oder ≡-Menü)");
                }
            } else {
                Log.d(TAG, "video: " + type);
            }
        } catch (Throwable t) {
            Log.w(TAG, "video state: " + t);
        }
    }

    /**
     * Naechste Folge: erst DOM-Suche (Staffel-Modal der Seite), dann
     * URL-Synthese (staffel-S/episode-E+1).
     */
    private void gotoNextEpisode() {
        if (webView == null) return;
        webView.evaluateJavascript(NEXT_EP_JS, new android.webkit.ValueCallback<String>() {
            @Override public void onReceiveValue(String value) {
                String url = jsValueToString(value);
                if (url != null && url.startsWith("http")) {
                    toast("Nächste Folge");
                    errorShownForLoad = false;
                    webView.loadUrl(url);
                } else {
                    synthesizeNextEpisodeUrl();
                }
            }
        });
    }

    /** Entpackt den JSON-String, den evaluateJavascript zurueckgibt ("..." inkl. Quotes). */
    private String jsValueToString(String value) {
        if (value == null) return null;
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            try {
                return new JSONObject("{\"v\":" + value + "}").optString("v", "");
            } catch (Throwable t) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }

    private void synthesizeNextEpisodeUrl() {
        String url = webView.getUrl();
        Uri uri = url != null ? Uri.parse(url) : null;
        String path = uri != null ? uri.getPath() : null;
        Matcher m = path != null ? Pattern.compile("staffel-(\\d+)/episode-(\\d+)").matcher(path) : null;
        if (m == null || !m.find()) {
            toast("Keine Folge erkannt");
            return;
        }
        int staffel = Integer.parseInt(m.group(1));
        int ep = Integer.parseInt(m.group(2));
        String seg = "staffel-" + staffel + "/episode-" + (ep + 1);
        String next = uri.buildUpon().path(path.replace(m.group(), seg)).build().toString();
        toast("Nächste Folge (vermutet): episode-" + (ep + 1));
        errorShownForLoad = false;
        webView.loadUrl(next);
    }

    private String userAgentForFetch() {
        String ua = cachedUserAgent;
        if (ua != null && !ua.isEmpty()) return ua;
        return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";
    }

    /**
     * Injiziert die Video-Bridge in Player-Iframes: holt das HTML-Dokument des
     * Iframes, haengt die Bridge-JS an und gibt es umgeschrieben zurueck.
     * Damit funktionieren Play/Pause/Seek auch bei Cross-Origin-Playern
     * (VOE, Doodstream, ...). Bei Fehler -> null -> normales Laden.
     */
    private WebResourceResponse tryRewriteIframeHtml(WebResourceRequest request) {
        HttpURLConnection c = null;
        try {
            if (request.isForMainFrame()) return null;
            Uri uri = request.getUrl();
            String scheme = uri.getScheme();
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return null;

            // nur Iframe-/Frame-Dokumente (keine Skripte, Bilder, XHR ...)
            boolean isFrameDoc = false;
            for (Map.Entry<String, String> e : request.getRequestHeaders().entrySet()) {
                String k = e.getKey() == null ? "" : e.getKey().toLowerCase(Locale.ROOT);
                String v = e.getValue() == null ? "" : e.getValue().toLowerCase(Locale.ROOT);
                if (k.equals("sec-fetch-dest")
                        && (v.equals("iframe") || v.equals("frame") || v.equals("object") || v.equals("embed"))) {
                    isFrameDoc = true;
                }
            }
            if (!isFrameDoc) return null;

            String urlStr = uri.toString();
            c = (HttpURLConnection) new URL(urlStr).openConnection();
            // Redirects gleichen Protokolls (https→https) werden standardmäßig
            // gefolgt; bei Fehlern greift ohnehin der null-Fallback (normales Laden).
            c.setRequestProperty("User-Agent", userAgentForFetch());
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            c.setRequestProperty("Accept-Encoding", "gzip");
            String cookie = CookieManager.getInstance().getCookie(urlStr);
            if (cookie != null && !cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
            if (lastUrl != null && !lastUrl.isEmpty()) c.setRequestProperty("Referer", lastUrl);
            c.setConnectTimeout(6000);
            c.setReadTimeout(8000);

            int code = c.getResponseCode();
            if (code < 200 || code >= 400) return null;

            InputStream in = c.getInputStream();
            String enc = c.getContentEncoding();
            if (enc != null && enc.toLowerCase(Locale.ROOT).contains("gzip")) {
                in = new GZIPInputStream(in);
            }
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
            in.close();
            byte[] bytes = buf.toByteArray();

            // Player-Cookies aus der Dokument-Antwort in den Chromium-Cookie-Jar
            // spuelen, damit die Player-Folgeanfragen die Session haben
            String finalUrl = urlStr;
            try {
                if (c.getURL() != null) finalUrl = c.getURL().toString();
            } catch (Throwable ignored) { }
            List<String> setCookies = null;
            try {
                // Android: getHeaderFields() liefert Map<String, List<String>> –
                // mehrfache Set-Cookie-Header bleiben so einzeln erhalten
                for (Map.Entry<String, List<String>> e : c.getHeaderFields().entrySet()) {
                    if (e.getKey() != null && e.getKey().equalsIgnoreCase("Set-Cookie")) {
                        setCookies = e.getValue();
                        break;
                    }
                }
            } catch (Throwable ignored) { }
            if (setCookies != null) {
                for (String raw : setCookies) {
                    try {
                        if (raw == null) continue;
                        String nv = raw.split(";")[0].trim();
                        if (nv.contains("=")) {
                            CookieManager.getInstance().setCookie(finalUrl, nv + "; Path=/");
                        }
                    } catch (Throwable ignored) { }
                }
            }
            c.disconnect();
            c = null;

            if (bytes.length == 0 || bytes.length > 3000000) return null;

            String charset = "UTF-8";
            String probe = new String(bytes, 0, Math.min(bytes.length, 2048), "ISO-8859-1").toLowerCase(Locale.ROOT);
            Matcher cm = Pattern.compile("charset=[\"']?([a-z0-9_-]+)").matcher(probe);
            if (cm.find()) {
                String cs = cm.group(1);
                if (cs.equals("iso-8859-1") || cs.equals("latin1")) charset = "ISO-8859-1";
                else if (cs.equals("windows-1252")) charset = "windows-1252";
            }
            String html = new String(bytes, charset);
            String lower = html.toLowerCase(Locale.ROOT);
            int idxBody = lower.lastIndexOf("</body>");
            int idxHtmlTag = lower.lastIndexOf("</html>");
            String script = "<script>" + BRIDGE_JS + "</script>";
            String out;
            if (idxBody >= 0) out = html.substring(0, idxBody) + script + html.substring(idxBody);
            else if (idxHtmlTag >= 0) out = html.substring(0, idxHtmlTag) + script + html.substring(idxHtmlTag);
            else out = html + script;

            Log.i(TAG, "iframe umgeschrieben (video bridge): " + urlStr);
            return new WebResourceResponse("text/html", charset, 200, "OK",
                    new HashMap<String, String>(), new ByteArrayInputStream(out.getBytes(charset)));
        } catch (Throwable t) {
            Log.w(TAG, "iframe rewrite fehlgeschlagen (normales Laden): " + t);
            return null;
        } finally {
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) { }
        }
    }

    // ------------------------------------------------------------------ Overlays

    /** Fire-TV-tauglicher Fokus-Look: Fokus sichtbar machen (Alpha + leichte Skalierung). */
    private void applyTvFocusStyle(final Button b) {
        b.setFocusable(true);
        b.setFocusableInTouchMode(true);
        b.setAlpha(0.55f);
        b.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                v.setAlpha(hasFocus ? 1.0f : 0.55f);
                v.setScaleX(hasFocus ? 1.06f : 1.0f);
                v.setScaleY(hasFocus ? 1.06f : 1.0f);
            }
        });
    }

    private void showOverlay(String title, String body, final String[] buttons, final Runnable[] actions) {
        overlayContainer.removeAllViews();

        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(32), dp(28), dp(32), dp(28));
        ll.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(22);
        tvTitle.setGravity(Gravity.CENTER);
        tvTitle.setPadding(0, 0, 0, dp(14));
        ll.addView(tvTitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tvBody = new TextView(this);
        tvBody.setText(body);
        tvBody.setTextColor(Color.parseColor("#FFC9D1D9"));
        tvBody.setTextSize(15);
        tvBody.setMovementMethod(android.text.method.ScrollingMovementMethod.getInstance());
        ll.addView(tvBody, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);
        btnRow.setPadding(0, dp(20), 0, 0);
        Button firstBtn = null;
        for (int i = 0; i < buttons.length; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setText(buttons[i]);
            b.setAllCaps(false);
            b.setPadding(dp(18), 0, dp(18), 0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(6), dp(6), dp(6), dp(6));
            b.setLayoutParams(lp);
            applyTvFocusStyle(b);
            if (i == 0) firstBtn = b;
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    hideOverlay();
                    if (actions != null && idx < actions.length && actions[idx] != null) actions[idx].run();
                }
            });
            btnRow.addView(b);
        }
        ll.addView(btnRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        sc.addView(ll);
        overlayContainer.addView(sc, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlayContainer.setVisibility(View.VISIBLE);
        overlayVisible = true;
        // Fire-TV-Fokus: erster Button bekommt den Fokus, sonst lahmt die Fernbedienung
        if (firstBtn != null) {
            boolean focused = firstBtn.requestFocus();
            Log.i(TAG, "Overlay-Fokus auf '" + firstBtn.getText() + "' angefordert: " + focused);
        }
    }

    private void hideOverlay() {
        overlayContainer.setVisibility(View.GONE);
        overlayContainer.removeAllViews();
        overlayVisible = false;
        webView.requestFocus();
    }

    private void showDnsOverlay() {
        String host = Uri.parse(currentBase()).getHost();
        String body =
                "Dein Internetanbieter leitet " + host + " über die CUII-Liste\n" +
                "auf eine Sperrseite um. Die Seite selbst ist erreichbar –\n" +
                "nur das DNS wurde vergiftet.\n\n" +
                "Lösung (ca. 2 Minuten):\n" +
                "1. Fire TV: Einstellungen → Netzwerk → WLAN →\n" +
                "   deine Netzwerk-IP-Einstellungen auf \"Statisch\"\n" +
                "2. DNS 1: 1.1.1.1    DNS 2: 8.8.8.8\n" +
                "3. Fire TV neu starten, App erneut öffnen\n\n" +
                "Alternativen: DNS im Router umstellen (gilt für alle\n" +
                "Geräte) oder eine VPN-App auf dem Fire TV nutzen.\n\n" +
                "Details: onlinefilter.info → CUII-DNS-Sperre";
        showOverlay("DNS-Sperre erkannt", body,
                new String[] { "Erneut prüfen", "Trotzdem laden", "Beenden" },
                new Runnable[] {
                        new Runnable() { @Override public void run() { dnsWarnShown = false; checkDns(true); } },
                        new Runnable() { @Override public void run() { } },
                        new Runnable() { @Override public void run() { finish(); } }
                });
    }

    private void showLoadError(String detail) {
        if (errorShownForLoad) return;
        errorShownForLoad = true;
        showOverlay("Seite nicht geladen",
                "Die Seite konnte nicht geladen werden.\n\n" + detail + "\n\n" +
                "Mögliche Ursachen:\n" +
                "- DNS-Sperre des Anbieters (siehe DNS-Check im Menü)\n" +
                "- Internetverbindung / Fire TV neu starten\n" +
                "- Site temporär down (Spiegel .cx im Menü ≡)",
                new String[] { "Erneut versuchen", "Startseite", "Beenden" },
                new Runnable[] {
                        new Runnable() { @Override public void run() { errorShownForLoad = false; webView.reload(); } },
                        new Runnable() { @Override public void run() { errorShownForLoad = false; webView.loadUrl(currentBase()); } },
                        new Runnable() { @Override public void run() { finish(); } }
                });
    }

    // ------------------------------------------------------------------ DNS-Check (DoH-Vergleich)

    private void checkDns(final boolean userRequested) {
        if (dnsCheckRunning) return;
        dnsCheckRunning = true;
        final String host = Uri.parse(currentBase()).getHost();
        io.execute(new Runnable() {
            @Override public void run() {
                boolean blockedResult = false;
                String detailResult = "Check ohne Ergebnis";
                try {
                    Set<String> sys = new HashSet<>();
                    InetAddress[] addrs = InetAddress.getAllByName(host);
                    for (InetAddress a : addrs) sys.add(a.getHostAddress());

                    String json = httpGet("https://cloudflare-dns.com/dns-query?name=" + host + "&type=A",
                            "application/dns-json");
                    Set<String> real = new HashSet<>();
                    if (json != null) {
                        JSONObject o = new JSONObject(json);
                        JSONArray ans = o.optJSONArray("Answer");
                        if (ans != null) {
                            for (int i = 0; i < ans.length(); i++) {
                                JSONObject a = ans.optJSONObject(i);
                                if (a != null && a.optInt("type") == 1) real.add(a.optString("data"));
                            }
                        }
                    }
                    if (real.isEmpty()) {
                        blockedResult = false;
                        detailResult = "DoH ohne Antwort – Check übersprungen";
                    } else {
                        boolean overlap = false;
                        for (String r : real) if (sys.contains(r)) overlap = true;
                        blockedResult = !overlap;
                        detailResult = blockedResult
                                ? ("DNS liefert " + sys + " statt " + real)
                                : "DNS ok (" + real + ")";
                    }
                    Log.i(TAG, "DNS-Check: system=" + sys + " doh=" + real + " -> blocked=" + blockedResult);
                } catch (Throwable t) {
                    blockedResult = false;
                    detailResult = "Check fehlgeschlagen: " + t;
                    Log.w(TAG, "DNS-Check Fehler: " + t);
                }
                dnsCheckRunning = false;
                final boolean blocked = blockedResult;
                final String detail = detailResult;
                main.post(new Runnable() {
                    @Override public void run() {
                        if (blocked) {
                            if (!dnsWarnShown || userRequested) {
                                dnsWarnShown = true;
                                showDnsOverlay();
                            }
                        } else if (userRequested) {
                            toast("DNS-Check: " + detail);
                        }
                    }
                });
            }
        });
    }

    private String httpGet(String urlStr, String accept) {
        HttpURLConnection c = null;
        try {
            URL u = new URL(urlStr);
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(4000);
            c.setRequestProperty("Accept", accept);
            c.setRequestProperty("User-Agent", "SerienStreamApp/1.0");
            if (c.getResponseCode() != 200) return null;
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            return sb.toString();
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // ------------------------------------------------------------------ Tasten / Menü

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (videoCallback != null || fullscreenContainer != null) {
                hideFullscreenSafely();
                return true;
            }
            if (overlayVisible) {
                if (updateDownloadRunning) updateCancelRequested = true; // Zurück bricht den Update-Download ab
                hideOverlay();
                return true;
            }
            if (webView != null && webView.canGoBack()) {
                webView.goBack();
                return true;
            }
            long now = SystemClock.uptimeMillis();
            if (now - lastBackPress < 2500) {
                finish();
                return true;
            }
            lastBackPress = now;
            toast("Zurück – erneut drücken zum Beenden");
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            showOptions();
            return true;
        }
        // Medien-Tasten der Fire-TV-Fernbedienung (Netflix-style)
        switch (keyCode) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
                videoCmd("toggle", 0);
                return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                videoCmd("seek", -10);
                return true;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: {
                long now = SystemClock.uptimeMillis();
                if (event.getRepeatCount() == 0) {
                    ffPressTime = now;
                    ffLongFired = false;
                    videoCmd("seek", 10);
                } else if (now - ffPressTime > 700 && !ffLongFired) {
                    ffLongFired = true;
                    gotoNextEpisode(); // Long-Press = naechste Folge
                }
                return true;
            }
            case KeyEvent.KEYCODE_MEDIA_STOP:
                videoCmd("pause", 0);
                return true;
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                gotoNextEpisode();
                return true;
            default:
                break;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void showOptions() {
        String host = Uri.parse(currentBase()).getHost();
        final String[] items = new String[] {
                "Neu laden",
                "Startseite",
                "Nächste Folge",
                "Spiegel wechseln (aktuell: " + host + ")",
                "Cache & Cookies löschen",
                "DNS-Status prüfen",
                "Nach Updates suchen",
                "Beenden"
        };
        new AlertDialog.Builder(this)
                .setTitle("Menü")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        switch (which) {
                            case 0:
                                errorShownForLoad = false;
                                webView.reload();
                                break;
                            case 1:
                                errorShownForLoad = false;
                                webView.loadUrl(currentBase());
                                break;
                            case 2:
                                gotoNextEpisode();
                                break;
                            case 3: {
                                String cur = currentBase();
                                String next = DEFAULT_BASE.equals(cur) ? MIRROR_BASE : DEFAULT_BASE;
                                prefs.edit().putString(KEY_BASE, next).apply();
                                toast("Spiegel: " + Uri.parse(next).getHost());
                                errorShownForLoad = false;
                                webView.loadUrl(next);
                                break;
                            }
                            case 4:
                                clearEverything();
                                break;
                            case 5:
                                dnsWarnShown = false;
                                checkDns(true);
                                break;
                            case 6:
                                checkForUpdate(true);
                                break;
                            case 7:
                                finish();
                                break;
                        }
                    }
                })
                .show();
    }

    private void clearEverything() {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
        } catch (Throwable ignored) { }
        webView.clearCache(true);
        webView.clearHistory();
        errorShownForLoad = false;
        webView.loadUrl(currentBase());
        toast("Cache & Cookies gelöscht");
    }

    // ------------------------------------------------------------------ Update (GitHub-Releases)

    /**
     * Prüft die GitHub-Releases auf eine neuere Version (Tag-Format: vN mit Ganzzahl N).
     * userRequested = false => leiser Auto-Check beim Start (nur Dialog, wenn Update verfügbar).
     */
    private void checkForUpdate(final boolean userRequested) {
        if (updateCheckRunning) {
            if (userRequested) toast("Update-Check läuft bereits…");
            return;
        }
        updateCheckRunning = true;
        io.execute(new Runnable() {
            @Override public void run() {
                int newCode = -1;
                String apkUrl = null;
                String tag = null;
                String err = null;
                try {
                    String json = httpGet("https://api.github.com/repos/" + GITHUB_REPO + "/releases/latest",
                            "application/vnd.github+json");
                    if (json == null || json.isEmpty()) {
                        err = "GitHub nicht erreichbar (oder noch kein Release)";
                    } else {
                        JSONObject o = new JSONObject(json);
                        tag = o.optString("tag_name", "");
                        JSONArray assets = o.optJSONArray("assets");
                        if (assets != null) {
                            for (int i = 0; i < assets.length(); i++) {
                                JSONObject a = assets.optJSONObject(i);
                                if (a == null) continue;
                                if (a.optString("name", "").toLowerCase(Locale.ROOT).endsWith(".apk")) {
                                    apkUrl = a.optString("browser_download_url", "");
                                    if (!apkUrl.isEmpty()) break;
                                }
                            }
                        }
                        newCode = parseVersionCode(tag);
                    }
                } catch (Throwable t) {
                    err = "Check fehlgeschlagen: " + t;
                }
                updateCheckRunning = false;
                final int fCode = newCode;
                final String fTag = (tag == null) ? "" : tag;
                final String fUrl = apkUrl;
                final String fErr = err;
                main.post(new Runnable() {
                    @Override public void run() {
                        Log.i(TAG, "Update-Check: latest=" + fTag + " (code " + fCode + ") vs. installiert v"
                                + CURRENT_VERSION_CODE + (fErr != null ? (" err=" + fErr) : ""));
                        if (fCode > CURRENT_VERSION_CODE && fUrl != null) {
                            showUpdateOffer(fTag, fCode, fUrl);
                        } else if (userRequested) {
                            if (fErr != null) toast("Update: " + fErr);
                            else toast("Kein Update – installiert ist v" + CURRENT_VERSION_CODE);
                        }
                    }
                });
            }
        });
    }

    /** "v12" / "V12" / "12" -> 12; sonst -1. */
    private int parseVersionCode(String tag) {
        if (tag == null) return -1;
        Matcher m = Pattern.compile("^v?(\\d+)").matcher(tag.trim());
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private void showUpdateOffer(final String tag, final int code, final String apkUrl) {
        String body =
                "Auf GitHub liegt eine neuere Version:\n\n" +
                tag + "   (installiert: v" + CURRENT_VERSION_CODE + ")\n\n" +
                "Die APK wird heruntergeladen und danach\n" +
                "der Installer geöffnet (mit OK bestätigen).\n\n" +
                "Hinweis: Beim ersten Mal fragt der Fire TV nach\n" +
                "'Unbekannte Apps' – einmal erlauben.";
        showOverlay("Update verfügbar", body,
                new String[] { "Jetzt laden", "Später" },
                new Runnable[] {
                        new Runnable() { @Override public void run() { hideOverlay(); startUpdateDownload(apkUrl); } },
                        new Runnable() { @Override public void run() { } }
                });
    }

    private void startUpdateDownload(final String apkUrl) {
        if (updateDownloadRunning) return;
        updateDownloadRunning = true;
        updateCancelRequested = false;
        showUpdateProgressOverlay();
        io.execute(new Runnable() {
            @Override public void run() {
                Log.i(TAG, "Update-Download gestartet: " + apkUrl);
                String err = null;
                java.io.File out = null;
                try {
                    java.io.File dir = new java.io.File(getExternalFilesDir(null), "update");
                    if (!dir.exists()) dir.mkdirs();
                    out = new java.io.File(dir, "serienstream-update.apk");
                    if (out.exists() && !out.delete()) throw new java.io.IOException("Alte Update-Datei nicht löschbar");

                    HttpURLConnection c = (HttpURLConnection) new URL(apkUrl).openConnection();
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(20000);
                    c.setRequestProperty("User-Agent", "SerienStreamApp/1.0");
                    c.setInstanceFollowRedirects(true);
                    if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP " + c.getResponseCode());
                    int total = c.getContentLength();

                    java.io.InputStream in = c.getInputStream();
                    java.io.FileOutputStream fos = new java.io.FileOutputStream(out);
                    byte[] buf = new byte[16384];
                    long done = 0;
                    int lastPct = -999;
                    long lastReport = -1048576L;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (updateCancelRequested) {
                            try { fos.close(); } catch (Throwable ignored) { }
                            try { in.close(); } catch (Throwable ignored) { }
                            c.disconnect();
                            throw new java.io.IOException("cancel");
                        }
                        fos.write(buf, 0, n);
                        done += n;
                        int pct = (total > 0) ? (int) (done * 100L / total) : -1;
                        boolean report = (total > 0)
                                ? (pct - lastPct >= 2)
                                : (done - lastReport >= 1048576L);
                        if (report) {
                            lastPct = pct;
                            lastReport = done;
                            final int fp = pct;
                            final long fd = done, ft = total;
                            main.post(new Runnable() {
                                @Override public void run() { setUpdateProgress(fp, fd, ft); }
                            });
                        }
                    }
                    fos.flush();
                    fos.close();
                    in.close();
                    c.disconnect();
                    if (out.length() == 0) throw new java.io.IOException("Download ist leer");
                } catch (Throwable t) {
                    err = t.toString();
                }
                updateDownloadRunning = false;
                final String fErr = err;
                final java.io.File fOut = out;
                main.post(new Runnable() {
                    @Override public void run() {
                        hideOverlay();
                        if (fErr == null) {
                            Log.i(TAG, "Update-Download fertig: " + (fOut != null ? fOut.length() : -1) + " Bytes");
                            toast("Update geladen – Installer wird geöffnet");
                            installApk(fOut);
                        } else {
                            Log.w(TAG, "Update-Download Fehler: " + fErr);
                            if (fOut != null && fOut.exists()) fOut.delete();
                            toast((fErr != null && fErr.contains("cancel"))
                                    ? "Update abgebrochen"
                                    : "Update-Download fehlgeschlagen: " + fErr);
                        }
                    }
                });
            }
        });
    }

    private void showUpdateProgressOverlay() {
        overlayContainer.removeAllViews();
        updateProgTv = new TextView(this);
        updateProgTv.setTextColor(Color.WHITE);
        updateProgTv.setTextSize(18);
        updateProgTv.setGravity(Gravity.CENTER);
        updateProgTv.setText("Lade Update … 0 %");

        Button cancel = new Button(this);
        cancel.setText("Abbrechen");
        cancel.setAllCaps(false);
        applyTvFocusStyle(cancel);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { updateCancelRequested = true; }
        });

        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setGravity(Gravity.CENTER);
        ll.setPadding(dp(32), dp(28), dp(32), dp(28));
        ll.addView(updateProgTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.CENTER_HORIZONTAL;
        clp.setMargins(dp(6), dp(18), dp(6), dp(6));
        ll.addView(cancel, clp);

        overlayContainer.addView(ll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlayContainer.setVisibility(View.VISIBLE);
        overlayVisible = true;
        cancel.requestFocus();
    }

    private void setUpdateProgress(int pct, long doneBytes, long totalBytes) {
        if (updateProgTv == null) return;
        String s;
        if (pct >= 0 && totalBytes > 0) {
            s = String.format(Locale.US, "Lade Update … %d %%\n%.1f MB von %.1f MB",
                    pct, doneBytes / 1048576.0, totalBytes / 1048576.0);
        } else {
            s = String.format(Locale.US, "Lade Update …\n%.1f MB", doneBytes / 1048576.0);
        }
        updateProgTv.setText(s);
    }

    private void installApk(java.io.File f) {
        try {
            boolean canInstall = (android.os.Build.VERSION.SDK_INT < 26) || getPackageManager().canRequestPackageInstalls();
            Log.i(TAG, "installApk: pfad=" + f + " canInstall=" + canInstall);
            if (!canInstall) {
                toast("Fire TV: bitte 'Unbekannte Apps' für SerienStream erlauben");
                try {
                    Intent si = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + getPackageName()));
                    si.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(si);
                } catch (Throwable ignored) {
                    toast("Fire TV: Einstellungen → Sicherheit → Unbekannte Apps");
                }
                return;
            }
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.fromFile(f), "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            Log.i(TAG, "Installer-Intent gesendet: " + f);
        } catch (Throwable t) {
            Log.w(TAG, "Installer-Fehler: " + t);
            toast("Installer konnte nicht geöffnet werden: " + t);
        }
    }

    // ------------------------------------------------------------------ Zustand / Lifecycle

    private String currentBase() {
        String b = prefs.getString(KEY_BASE, DEFAULT_BASE);
        return (b == null || b.isEmpty()) ? DEFAULT_BASE : b;
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) {
            webView.saveState(outState);
            outState.putString("current_url", webView.getUrl());
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String msg) {
        main.post(new Runnable() {
            @Override public void run() {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    protected void onDestroy() {
        for (WebView p : new ArrayList<>(popups)) destroyPopup(p);
        popups.clear();
        io.shutdownNow();
        if (webView != null) webView.destroy();
        super.onDestroy();
    }
}