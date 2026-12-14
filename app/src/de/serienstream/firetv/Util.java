package de.serienstream.firetv;

import android.content.Context;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/** Kleine gemeinsame Helfer fuer die nativen Activities. */
public final class Util {

    public static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    private Util() { }

    public static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** Stabiler String-Hash (fuer deterministische"Picks" und Farben). */
    public static int hash(String s) {
        int h = 7;
        for (int i = 0; i < s.length(); i++) h = (h * 31 + s.charAt(i)) >>> 0;
        return h;
    }

    public static String fmtDur(long sec) {
        if (sec < 0) sec = 0;
        long m = sec / 60, s = sec % 60, h = m / 60;
        m = m % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    public static void toast(final Context c, final String msg) {
        try {
            android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            h.post(new Runnable() {
                @Override public void run() {
                    try { Toast.makeText(c, msg, Toast.LENGTH_SHORT).show(); }
                    catch (Throwable ignored) { }
                }
            });
        } catch (Throwable ignored) { }
    }

    /** JSON-String aus evaluateJavascript-Antwort entpacken ("..." -> ...). */
    public static String jsValueToString(String value) {
        if (value == null) return "";
        try {
            return new org.json.JSONObject("{\"v\":" + value + "}").optString("v", "");
        } catch (Throwable t) {
            return "";
        }
    }

    public static String httpGet(String urlStr, String accept, String ua) {
        HttpURLConnection c = null;
        try {
            URL u = new URL(urlStr);
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(8000);
            c.setRequestProperty("Accept", accept == null ? "*/*" : accept);
            c.setRequestProperty("User-Agent", ua == null ? "SerienStreamApp/2.0" : ua);
            c.setRequestProperty("Accept-Language", "de-DE,de;q=0.9");
            if (c.getResponseCode() != 200) return null;
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            return sb.toString();
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) { }
        }
    }

    /** Deterministische Titel-Picks aus dem Such-Index (wie im Mockup). */
    public static boolean passPick(String title, String salt) {
        return (hash(title + salt) % 7) <= 2;
    }
}