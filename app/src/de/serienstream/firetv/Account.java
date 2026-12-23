package de.serienstream.firetv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.CookieManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Konto-Anbindung an serienstream.to (v16):
 *  - Login per HTTP (GET /login -> _token -> POST /login), Cookies persistent
 *    (SharedPreferences + WebView-CookieManager, damit Resolver-/Site-Seiten
 *    eingeloggt laufen)
 *  - Gesehene Episoden: Serien-Seite mit Session parsen (Seen-Status +
 *    series_id/episode_id aus den .episode-eye-Buttons) und per
 *    POST /api/episodes/watched zuruecksetzen (Sync TV -> PC)
 *  - Wunschliste: GET /api/collections/my
 */
public class Account {

    private static final String TAG = "SerienStream";
    private static final String BASE = "https://serienstream.to";
    private static volatile Account instance;

    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String cookie = "";
    private String csrf = "";
    private String email = "";
    private boolean loggedIn = false;

    /** slug -> ("staffel-episode" -> EpInfo), Cache fuer IDs/Seen-Status. */
    private final Map<String, Map<String, EpInfo>> seriesCache = new ConcurrentHashMap<>();
    private List<Catalog.Item> wishlist = null;   // null = noch nicht geladen

    public static final class EpInfo {
        public final int season;
        public final int ep;
        public final int seriesId;
        public final int episodeId;
        public boolean seen;
        public EpInfo(int season, int ep, int seriesId, int episodeId, boolean seen) {
            this.season = season;
            this.ep = ep;
            this.seriesId = seriesId;
            this.episodeId = episodeId;
            this.seen = seen;
        }
        public String key() { return season + "-" + ep; }
    }

    public interface Callback { void onResult(boolean ok, String msg); }
    public interface WishlistCallback { void onResult(List<Catalog.Item> items); }

    public static Account get(Context c) {
        Account local = instance;
        if (local != null) return local;
        synchronized (Account.class) {
            if (instance == null) {
                instance = new Account(c.getApplicationContext()
                        .getSharedPreferences("account", Context.MODE_PRIVATE));
            }
            return instance;
        }
    }

    private Account(SharedPreferences p) {
        prefs = p;
        cookie = p.getString("cookie", "");
        csrf = p.getString("csrf", "");
        email = p.getString("email", "");
        loggedIn = p.getBoolean("loggedIn", false);
        installCookies();
    }

    public boolean isLoggedIn() { return loggedIn && !cookie.isEmpty(); }
    public String email() { return email; }
    public List<Catalog.Item> wishlistCached() { return wishlist; }

    // ------------------------------------------------------------- HTTP-Grundlagen

    private static final class Resp {
        int code;
        String body = "";
        String location = "";
    }

    private Resp http(String url, String method, String body, String contentType,
                      Map<String, String> extraHeaders) {
        Resp r = new Resp();
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setRequestMethod(method);
            con.setInstanceFollowRedirects(false);
            con.setConnectTimeout(10000);
            con.setReadTimeout(20000);
            con.setRequestProperty("User-Agent", Util.UA);
            con.setRequestProperty("Accept", "text/html,application/json;q=0.9,*/*;q=0.8");
            con.setRequestProperty("X-Requested-With", "XMLHttpRequest");
            if (!cookie.isEmpty()) con.setRequestProperty("Cookie", cookie);
            if (extraHeaders != null) {
                for (Map.Entry<String, String> e : extraHeaders.entrySet())
                    con.setRequestProperty(e.getKey(), e.getValue());
            }
            if (body != null) {
                con.setDoOutput(true);
                if (contentType != null) con.setRequestProperty("Content-Type", contentType);
                OutputStream os = con.getOutputStream();
                os.write(body.getBytes("UTF-8"));
                os.close();
            }
            r.code = con.getResponseCode();
            String loc = con.getHeaderField("Location");
            r.location = loc == null ? "" : loc;
            Map<String, List<String>> hf = con.getHeaderFields();
            if (hf != null) {
                for (Map.Entry<String, List<String>> e : hf.entrySet()) {
                    if ("Set-Cookie".equalsIgnoreCase(e.getKey()) && e.getValue() != null) {
                        mergeSetCookies(e.getValue().toArray(new String[0]));
                    }
                }
            }
            InputStream in = r.code >= 400 ? con.getErrorStream() : con.getInputStream();
            if (in != null) {
                BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
                br.close();
                r.body = sb.toString();
            }
        } catch (Throwable t) {
            Log.w(TAG, "Account-HTTP-Fehler " + url + ": " + t);
        } finally {
            if (con != null) con.disconnect();
        }
        return r;
    }

    private void mergeSetCookies(String[] setCookies) {
        if (setCookies == null) return;
        Map<String, String> map = cookieMap();
        for (String sc : setCookies) {
            if (sc == null) continue;
            int semi = sc.indexOf(';');
            String nv = (semi >= 0 ? sc.substring(0, semi) : sc).trim();
            int eq = nv.indexOf('=');
            if (eq <= 0) continue;
            map.put(nv.substring(0, eq), nv.substring(eq + 1));
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        cookie = sb.toString();
    }

    private Map<String, String> cookieMap() {
        Map<String, String> map = new LinkedHashMap<>();
        for (String part : cookie.split(";")) {
            String p = part.trim();
            int eq = p.indexOf('=');
            if (eq > 0) map.put(p.substring(0, eq), p.substring(eq + 1));
        }
        return map;
    }

    private void persist() {
        prefs.edit().putString("cookie", cookie).putString("csrf", csrf)
                .putString("email", email).putBoolean("loggedIn", loggedIn).apply();
        installCookies();
    }

    private void installCookies() {
        try {
            CookieManager cm = CookieManager.getInstance();
            if (cookie.isEmpty()) { cm.removeAllCookies(null); cm.flush(); return; }
            for (String part : cookie.split(";")) {
                String p = part.trim();
                if (p.isEmpty()) continue;
                cm.setCookie(BASE + "/", p);
            }
            cm.flush();
        } catch (Throwable ignored) { }
    }

    private static String urlEncode(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (Throwable t) { return s == null ? "" : s; }
    }

    // ------------------------------------------------------------- Login / Logout

    public void login(final String mail, final String pass, final Callback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                Resp g = http(BASE + "/login", "GET", null, null, null);
                Matcher m = Pattern.compile("name=\"_token\"[^>]*value=\"([^\"]+)\"")
                        .matcher(g.body);
                String token = m.find() ? m.group(1) : "";
                if (token.isEmpty()) {
                    Matcher cm = Pattern.compile("name=\"csrf-token\" content=\"([^\"]+)\"")
                            .matcher(g.body);
                    if (cm.find()) token = cm.group(1);
                }
                String form = "email=" + urlEncode(mail) + "&password=" + urlEncode(pass)
                        + "&_token=" + urlEncode(token);
                Resp p = http(BASE + "/login", "POST", form,
                        "application/x-www-form-urlencoded", null);
                boolean ok = (p.code == 302 || p.code == 303)
                        && !p.location.contains("login") && !cookie.isEmpty();
                if (ok) {
                    Resp h = http(BASE + "/", "GET", null, null, null);
                    Matcher cm = Pattern.compile("name=\"csrf-token\" content=\"([^\"]+)\"")
                            .matcher(h.body);
                    if (cm.find()) csrf = cm.group(1);
                    email = mail;
                    loggedIn = true;
                    persist();
                    Log.i(TAG, "Account: Login OK fuer " + mail
                            + " (cookies=" + cookieMap().keySet() + ")");
                } else {
                    Log.w(TAG, "Account: Login fehlgeschlagen code=" + p.code
                            + " loc=" + p.location + " len=" + p.body.length());
                }
                final boolean okF = ok;
                final int codeF = p.code;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (cb != null) cb.onResult(okF, okF
                                ? "Angemeldet als " + mail
                                : "Login fehlgeschlagen (Code " + codeF + ")");
                    }
                });
            }
        }).start();
    }

    public void logout() {
        loggedIn = false;
        cookie = "";
        csrf = "";
        email = "";
        seriesCache.clear();
        wishlist = null;
        persist();
        Log.i(TAG, "Account: abgemeldet");
    }

    // ------------------------------------------------------------- Serien-Seite parsen

    public void fetchSeriesAsync(final String slug, final Callback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                Map<String, EpInfo> map = parseSeries(slug);
                if (map != null) seriesCache.put(slug, map);
                final int size = map == null ? -1 : map.size();
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (cb != null) cb.onResult(size > 0,
                                size > 0 ? size + " Episoden mit Konto-Status" : "keine Konto-Daten");
                    }
                });
            }
        }).start();
    }

    public Map<String, EpInfo> cachedEpisodes(String slug) { return seriesCache.get(slug); }

    /**
     * Serien-Seite mit Session holen und die .episode-eye-Buttons auswerten:
     * data-series-id / data-season-no / data-episode-no / data-episode-id +
     * Seen-Status aus Klasse/Attributen. Leer = nicht eingeloggt oder
     * Markup-Drift (dann wird ein Chunk geloggt, zum Tunen).
     */
    private Map<String, EpInfo> parseSeries(String slug) {
        Resp r = http(BASE + "/serie/" + slug, "GET", null, null, null);
        if (r.code != 200 || r.body.length() < 500) {
            Log.w(TAG, "parseSeries: code=" + r.code + " len=" + r.body.length());
            return null;
        }
        Matcher cm = Pattern.compile("name=\"csrf-token\" content=\"([^\"]+)\"").matcher(r.body);
        if (cm.find()) csrf = cm.group(1);
        Map<String, EpInfo> map = new LinkedHashMap<>();
        Matcher bm = Pattern.compile("<[^>]*episode-eye[^>]*>").matcher(r.body);
        int withEye = 0;
        while (bm.find()) {
            String tag = bm.group();
            int sid = intAttr(tag, "data-series-id");
            int sno = intAttr(tag, "data-season-no");
            int eno = intAttr(tag, "data-episode-no");
            int eid = intAttr(tag, "data-episode-id");
            if (sid <= 0 || eno <= 0 || eid <= 0) continue;
            withEye++;
            map.put(sno + "-" + eno, new EpInfo(sno, eno, sid, eid, isSeenTag(tag)));
        }
        if (withEye == 0) {
            int i = r.body.indexOf("/staffel-1/episode-1");
            if (i >= 0) {
                Log.i(TAG, "parseSeries: kein .episode-eye — Chunk zum Tunen: "
                        + r.body.substring(Math.max(0, i - 300),
                        Math.min(r.body.length(), i + 500)));
            }
            return map;
        }
        int seen = 0;
        for (EpInfo e : map.values()) if (e.seen) seen++;
        Log.i(TAG, "parseSeries: " + slug + " -> " + map.size() + " eye-Buttons, davon gesehen=" + seen);
        return map;
    }

    /** Seen-Erkennung: mehrere plausible Markup-Varianten (Drift-sicher). */
    private static boolean isSeenTag(String tag) {
        String t = tag.toLowerCase();
        return t.contains("seen") || t.contains("success") || t.contains("active")
                || t.contains("eye-slash") || t.contains("data-seen=\"1\"")
                || t.contains("data-seen=\"true\"") || t.contains("aria-pressed=\"true\"")
                || t.contains("gesehen");
    }

    private static int intAttr(String tag, String name) {
        Matcher m = Pattern.compile(name + "=\"(\\d+)\"").matcher(tag);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    // ------------------------------------------------------------- Seen zuruecksetzen

    /** Episode als gesehen markieren (Sync TV -> PC); IDs aus Cache oder neu parsen. */
    public void markSeen(final String slug, final int season, final int epNum) {
        new Thread(new Runnable() {
            @Override public void run() {
                Map<String, EpInfo> map = seriesCache.get(slug);
                if (map == null || !map.containsKey(season + "-" + epNum)) {
                    map = parseSeries(slug);
                    if (map != null) seriesCache.put(slug, map);
                }
                if (map == null) return;
                final EpInfo info = map.get(season + "-" + epNum);
                if (info == null || info.seriesId <= 0 || info.episodeId <= 0 || info.seen) return;
                String body = "{\"series_id\":" + info.seriesId
                        + ",\"season_no\":" + info.season
                        + ",\"episode_no\":" + info.ep
                        + ",\"episode_id\":" + info.episodeId
                        + ",\"action\":\"seen\"}";
                Map<String, String> hdr = new HashMap<>();
                if (!csrf.isEmpty()) hdr.put("X-CSRF-TOKEN", csrf);
                Resp r = http(BASE + "/api/episodes/watched", "POST", body,
                        "application/json", hdr);
                Log.i(TAG, "markSeen " + slug + " S" + info.season + "E" + info.ep
                        + " -> code " + r.code + " body="
                        + r.body.substring(0, Math.min(140, r.body.length())));
                if (r.code >= 200 && r.code < 300) info.seen = true;
            }
        }).start();
    }

    // ------------------------------------------------------------- Wunschliste

    public void fetchWishlistAsync(final WishlistCallback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                Map<String, String> hdr = new HashMap<>();
                hdr.put("Accept", "application/json");
                if (!csrf.isEmpty()) hdr.put("X-CSRF-TOKEN", csrf);
                Resp r = http(BASE + "/api/collections/my", "GET", null, null, hdr);
                List<Catalog.Item> items = new ArrayList<>();
                if (r.code == 200) {
                    try {
                        JSONArray arr = new JSONArray(r.body);
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject o = arr.optJSONObject(i);
                            if (o == null) continue;
                            String slug = collectSlug(o);
                            if (slug.isEmpty()) continue;
                            String title = o.optString("title", "");
                            items.add(new Catalog.Item(slug, title.isEmpty() ? slug : title, null));
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "wishlist-parse: " + t);
                    }
                } else {
                    Log.w(TAG, "wishlist code=" + r.code);
                }
                wishlist = items;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (cb != null) cb.onResult(items);
                    }
                });
            }
        }).start();
    }

    private static String collectSlug(JSONObject o) {
        String[] keys = { "slug", "series_slug", "seriesSlug" };
        for (String k : keys) {
            String s = o.optString(k, "");
            if (!s.isEmpty()) return s;
        }
        JSONObject s = o.optJSONObject("series");
        if (s != null) {
            String x = s.optString("slug", "");
            if (!x.isEmpty()) return x;
        }
        return "";
    }
}
