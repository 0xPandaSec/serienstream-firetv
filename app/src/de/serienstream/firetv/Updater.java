package de.serienstream.firetv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Self-Update ueber GitHub-Releases (Tag "vN") + DNS-Check (DoH-Vergleich gegen CUII).
 * Portiert aus MainActivity (bewaehrt auf dem Fire TV), hier als geteilter Helfer.
 */
public final class Updater {

    public static final String REPO = "0xPandaSec/serienstream-firetv";
    private static final String TAG = "SerienStream";

    private static volatile boolean checkRunning = false;
    private static volatile boolean downloadRunning = false;
    private static volatile boolean cancelRequested = false;
    private static volatile boolean dnsRunning = false;

    private Updater() { }

    // ------------------------------------------------------------------ Update

    /** Auto-Check (leise) oder manueller Check (mit Toast-Feedback). */
    public static void check(final Activity a, final boolean userRequested, final int currentCode) {
        if (checkRunning) {
            if (userRequested) Util.toast(a, "Update-Check läuft bereits…");
            return;
        }
        checkRunning = true;
        ExecutorService io = Executors.newSingleThreadExecutor();
        io.execute(new Runnable() {
            @Override public void run() {
                int newCode = -1;
                String apkUrl = null;
                String tag = "";
                String err = null;
                try {
                    String json = Util.httpGet("https://api.github.com/repos/" + REPO + "/releases/latest",
                            "application/vnd.github+json", "SerienStreamApp/2.0");
                    if (json == null || json.isEmpty()) {
                        err = "GitHub nicht erreichbar (oder noch kein Release)";
                    } else {
                        JSONObject o = new JSONObject(json);
                        tag = o.optString("tag_name", "");
                        JSONArray assets = o.optJSONArray("assets");
                        if (assets != null) {
                            for (int i = 0; i < assets.length(); i++) {
                                JSONObject asset = assets.optJSONObject(i);
                                if (asset == null) continue;
                                if (asset.optString("name", "").toLowerCase(Locale.ROOT).endsWith(".apk")) {
                                    apkUrl = asset.optString("browser_download_url", "");
                                    if (!apkUrl.isEmpty()) break;
                                }
                            }
                        }
                        newCode = parseVersionCode(tag);
                    }
                } catch (Throwable t) {
                    err = "Check fehlgeschlagen: " + t;
                }
                checkRunning = false;
                final int fCode = newCode;
                final String fTag = tag;
                final String fUrl = apkUrl;
                final String fErr = err;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() {
                        Log.i(TAG, "Update-Check: latest=" + fTag + " (code " + fCode + ") vs. installiert v"
                                + currentCode + (fErr != null ? (" err=" + fErr) : ""));
                        if (a.isFinishing()) return;
                        if (fCode > currentCode && fUrl != null) {
                            showUpdateOffer(a, fTag, fCode, fUrl, currentCode);
                        } else if (userRequested) {
                            Util.toast(a, fErr != null ? "Update: " + fErr
                                    : "Kein Update – installiert ist v" + currentCode);
                        }
                    }
                });
            }
        });
    }

    /** "v12" / "V12" / "12" -> 12; sonst -1. */
    public static int parseVersionCode(String tag) {
        if (tag == null) return -1;
        Matcher m = Pattern.compile("^v?(\\d+)").matcher(tag.trim());
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private static void showUpdateOffer(final Activity a, final String tag, final int code,
                                        final String apkUrl, final int currentCode) {
        String body = "Auf GitHub liegt eine neuere Version:\n\n" +
                tag + "   (installiert: v" + currentCode + ")\n\n" +
                "Die APK wird heruntergeladen und danach\n" +
                "der Installer geoeffnet (mit OK bestaetigen).";
        new AlertDialog.Builder(a)
                .setTitle("Update verfügbar")
                .setMessage(body)
                .setPositiveButton("Jetzt laden", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) { startDownload(a, apkUrl); }
                })
                .setNegativeButton("Später", null)
                .show();
    }

    private static void startDownload(final Activity a, final String apkUrl) {
        if (downloadRunning) return;
        downloadRunning = true;
        cancelRequested = false;

        final TextView progress = new TextView(a);
        progress.setPadding(Util.dp(a, 24), Util.dp(a, 16), Util.dp(a, 24), Util.dp(a, 16));
        progress.setText("Lade Update … 0 %");
        final AlertDialog[] holder = new AlertDialog[1];
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                AlertDialog d = new AlertDialog.Builder(a)
                        .setTitle("Update-Download")
                        .setView(progress)
                        .setCancelable(false)
                        .setNegativeButton("Abbrechen", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface dialog, int which) { cancelRequested = true; }
                        })
                        .show();
                holder[0] = d;
            }
        });

        ExecutorService io = Executors.newSingleThreadExecutor();
        io.execute(new Runnable() {
            @Override public void run() {
                Log.i(TAG, "Update-Download gestartet: " + apkUrl);
                String err = null;
                File out = null;
                try {
                    File dir = new File(a.getExternalFilesDir(null), "update");
                    if (!dir.exists()) dir.mkdirs();
                    out = new File(dir, "serienstream-update.apk");
                    if (out.exists() && !out.delete()) throw new java.io.IOException("Alte Update-Datei nicht löschbar");

                    HttpURLConnection c = (HttpURLConnection) new URL(apkUrl).openConnection();
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(20000);
                    c.setRequestProperty("User-Agent", "SerienStreamApp/2.0");
                    c.setInstanceFollowRedirects(true);
                    if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP " + c.getResponseCode());
                    int total = c.getContentLength();

                    InputStream in = c.getInputStream();
                    FileOutputStream fos = new FileOutputStream(out);
                    byte[] buf = new byte[16384];
                    long done = 0;
                    int lastPct = -999;
                    long lastReport = -1048576L;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelRequested) {
                            try { fos.close(); } catch (Throwable ignored) { }
                            try { in.close(); } catch (Throwable ignored) { }
                            c.disconnect();
                            throw new java.io.IOException("cancel");
                        }
                        fos.write(buf, 0, n);
                        done += n;
                        int pct = (total > 0) ? (int) (done * 100L / total) : -1;
                        boolean report = (total > 0) ? (pct - lastPct >= 2) : (done - lastReport >= 1048576L);
                        if (report) {
                            lastPct = pct;
                            lastReport = done;
                            final int fp = pct;
                            final long fd = done, ft = total;
                            new Handler(Looper.getMainLooper()).post(new Runnable() {
                                @Override public void run() {
                                    String s;
                                    if (fp >= 0 && ft > 0) {
                                        s = String.format(Locale.US, "Lade Update … %d %%\n%.1f MB von %.1f MB",
                                                fp, fd / 1048576.0, ft / 1048576.0);
                                    } else {
                                        s = String.format(Locale.US, "Lade Update …\n%.1f MB", fd / 1048576.0);
                                    }
                                    progress.setText(s);
                                }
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
                downloadRunning = false;
                final String fErr = err;
                final File fOut = out;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() {
                        try { if (holder[0] != null && holder[0].isShowing()) holder[0].dismiss(); } catch (Throwable ignored) { }
                        if (a.isFinishing()) return;
                        if (fErr == null) {
                            Log.i(TAG, "Update-Download fertig: " + (fOut != null ? fOut.length() : -1) + " Bytes");
                            Util.toast(a, "Update geladen – Installer wird geöffnet");
                            installApk(a, fOut);
                        } else {
                            Log.w(TAG, "Update-Download Fehler: " + fErr);
                            if (fOut != null && fOut.exists()) fOut.delete();
                            Util.toast(a, fErr.contains("cancel") ? "Update abgebrochen"
                                    : "Update-Download fehlgeschlagen: " + fErr);
                        }
                    }
                });
            }
        });
    }

    private static void installApk(Activity a, File f) {
        try {
            boolean canInstall = (android.os.Build.VERSION.SDK_INT < 26) || a.getPackageManager().canRequestPackageInstalls();
            Log.i(TAG, "installApk: pfad=" + f + " canInstall=" + canInstall);
            if (!canInstall) {
                Util.toast(a, "Fire TV: bitte 'Unbekannte Apps' für SerienStream erlauben");
                try {
                    Intent si = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + a.getPackageName()));
                    si.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    a.startActivity(si);
                } catch (Throwable ignored) {
                    Util.toast(a, "Fire TV: Einstellungen → Sicherheit → Unbekannte Apps");
                }
                return;
            }
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.fromFile(f), "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
            Log.i(TAG, "Installer-Intent gesendet: " + f);
        } catch (Throwable t) {
            Log.w(TAG, "Installer-Fehler: " + t);
            Util.toast(a, "Installer konnte nicht geöffnet werden: " + t);
        }
    }

    // ------------------------------------------------------------------ DNS-Check (DoH-Vergleich / CUII)

    /**
     * Vergleicht System-DNS mit Cloudflare-DoH. Keine Uebereinstimmung =>DNS-Blockade (CUII).
     */
    public static void checkDns(final Activity a, final boolean userRequested) {
        if (dnsRunning) return;
        dnsRunning = true;
        ExecutorService io = Executors.newSingleThreadExecutor();
        io.execute(new Runnable() {
            @Override public void run() {
                boolean blocked = false;
                String detail = "Check ohne Ergebnis";
                try {
                    Set<String> sys = new HashSet<>();
                    InetAddress[] addrs = InetAddress.getAllByName("serienstream.to");
                    for (InetAddress addr : addrs) sys.add(addr.getHostAddress());

                    String json = Util.httpGet("https://cloudflare-dns.com/dns-query?name=serienstream.to&type=A",
                            "application/dns-json", "SerienStreamApp/2.0");
                    Set<String> real = new HashSet<>();
                    if (json != null) {
                        JSONObject o = new JSONObject(json);
                        JSONArray ans = o.optJSONArray("Answer");
                        if (ans != null) {
                            for (int i = 0; i < ans.length(); i++) {
                                JSONObject an = ans.optJSONObject(i);
                                if (an != null && an.optInt("type") == 1) real.add(an.optString("data"));
                            }
                        }
                    }
                    if (real.isEmpty()) {
                        detail = "DoH ohne Antwort – Check übersprungen";
                    } else {
                        boolean overlap = false;
                        for (String r : real) if (sys.contains(r)) overlap = true;
                        blocked = !overlap;
                        detail = blocked ? ("DNS liefert " + sys + " statt " + real) : "DNS ok (" + real + ")";
                    }
                    Log.i(TAG, "DNS-Check: system=" + sys + " doh=" + real + " -> blocked=" + blocked);
                } catch (Throwable t) {
                    detail = "Check fehlgeschlagen: " + t;
                    Log.w(TAG, "DNS-Check Fehler: " + t);
                }
                dnsRunning = false;
                final boolean fBlocked = blocked;
                final String fDetail = detail;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() {
                        if (a.isFinishing()) return;
                        if (fBlocked) {
                            new AlertDialog.Builder(a)
                                    .setTitle("⚠ DNS-Blockade erkannt (CUII?)")
                                    .setMessage("Dein Internet-Provider liefert fuer serienstream.to\n"
                                            + " gefaelschte IPs.\n\nLoesung: DNS auf dem Router aendern\n"
                                            + "(z. B. 1.1.1.1 oder 9.9.9.9) oder Pi-hole/NextDNS.\n\n"
                                            + fDetail)
                                    .setPositiveButton("OK", null)
                                    .show();
                        } else if (userRequested) {
                            Util.toast(a, "DNS-Check: " + fDetail);
                        }
                    }
                });
            }
        });
    }
}