package de.serienstream.firetv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Katalog aus app/assets/catalog.json (Snapshot von serienstream.to via scrape.mjs).
 * Laedt Backdrops als Bitmaps aus den Assets und synthetisiert Episodenlisten
 * fuer Serien ohne echte Daten.
 */
public final class Catalog {

    public static final class Item {
        public final String slug;
        public final String title;
        public final String img;   // Asset-Pfad "img/xxx.jpg" oder null
        public final String desc;  // Serien-Synopsis (Meta-Description, gescrapt) oder null
        public final String[] genres; // z. B. {"crime","thriller"} — steuert Themen-Reihen
        public Item(String slug, String title, String img) {
            this(slug, title, img, null, null);
        }
        public Item(String slug, String title, String img, String[] genres) {
            this(slug, title, img, null, genres);
        }
        public Item(String slug, String title, String img, String desc, String[] genres) {
            this.slug = slug; this.title = title; this.img = img; this.desc = desc; this.genres = genres;
        }
        public boolean hasImg() { return img != null && !img.isEmpty(); }
        public boolean hasDesc() { return desc != null && !desc.isEmpty(); }
        public boolean hasGenre(String g) {
            if (genres == null) return false;
            for (String x : genres) if (x != null && x.equalsIgnoreCase(g)) return true;
            return false;
        }
        // Value-Semantik ueber den Slug: itemForSlug erzeugt frische Instanzen,
        // Dedup/Map-Lookups muessen trotzdem zusammenfallen.
        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Item)) return false;
            return slug.equals(((Item) o).slug);
        }
        @Override public int hashCode() { return slug.hashCode(); }
    }

    public static final class Episode {
        public final int season;
        public final int num;
        public final String title;
        public final String desc;
        public final long durSec;
        public Episode(int season, int num, String title, String desc, long durSec) {
            this.season = season; this.num = num; this.title = title; this.desc = desc; this.durSec = durSec;
        }
    }

    private static volatile Catalog instance;

    public final List<Item> items = new ArrayList<>();
    public final List<Item> featured = new ArrayList<>();   // echte Serien mit Bild
    /** 11k-Such-Index mit ECHTEN Slugs (von /serien gescrapt), ohne Bild. */
    public final List<Item> searchEntries = new ArrayList<>();
    public final Map<String, List<Episode>> realEpisodes = new HashMap<>();

    private final Map<String, Bitmap> bitmapCache = new HashMap<>();
    private final Map<String, Item> bySlug = new HashMap<>();
    private final Map<String, Item> searchBySlug = new HashMap<>();

    private Catalog(JSONObject root) throws Exception {
        JSONArray itemsArr = root.optJSONArray("items");
        if (itemsArr != null) {
            for (int i = 0; i < itemsArr.length(); i++) {
                JSONObject o = itemsArr.optJSONObject(i);
                if (o == null) continue;
                String slug = o.optString("slug", "");
                String title = o.optString("title", "");
                String img = o.optString("img", "");
                String desc = o.optString("desc", "");
                if (slug.isEmpty()) continue;
                String[] genres = null;
                JSONArray ga = o.optJSONArray("genres");
                if (ga != null && ga.length() > 0) {
                    genres = new String[ga.length()];
                    for (int gi = 0; gi < ga.length(); gi++) genres[gi] = ga.optString(gi, "");
                }
                Item it = new Item(slug, title, img.isEmpty() ? null : img,
                        desc.isEmpty() ? null : desc, genres);
                items.add(it);
                bySlug.put(slug, it);
                if (it.hasImg()) featured.add(it);
            }
        }
        JSONArray search = root.optJSONArray("searchList");
        if (search != null) {
            for (int i = 0; i < search.length(); i++) {
                JSONObject o = search.optJSONObject(i);
                if (o == null) continue;
                String slug = o.optString("slug", "");
                String title = o.optString("title", "");
                if (slug.isEmpty() || title.isEmpty()) continue;
                if (bySlug.containsKey(slug)) continue; // echtes Item (mit Bild) gewinnt
                Item it = new Item(slug, title, null);
                searchEntries.add(it);
                searchBySlug.put(slug, it);
            }
        }
        JSONObject series = root.optJSONObject("series");
        if (series != null) {
            Iterator<String> it = series.keys();
            while (it.hasNext()) {
                String slug = it.next();
                JSONObject s = series.optJSONObject(slug);
                if (s == null) continue;
                JSONArray eps = s.optJSONArray("episodes");
                if (eps == null) continue;
                List<Episode> list = new ArrayList<>();
                for (int i = 0; i < eps.length(); i++) {
                    JSONObject e = eps.optJSONObject(i);
                    if (e == null) continue;
                    int season = e.optInt("season", 1);
                    int num = e.optInt("num", i + 1);
                    String rawTitle = e.optString("title", "");
                    String desc = cleanDesc(e.optString("desc", ""));
                    long dur = 2200 + (Util.hash(slug + season + "-" + num) % 1800);
                    list.add(new Episode(season, num, epTitle(rawTitle, num), desc, dur));
                }
                realEpisodes.put(slug, list);
            }
        }
    }

    public static Catalog get(Context c) {
        Catalog local = instance;
        if (local != null) return local;
        synchronized (Catalog.class) {
            if (instance == null) {
                InputStream in = null;
                try {
                    in = c.getAssets().open("catalog.json");
                    byte[] buf = new byte[in.available()];
                    int read = 0;
                    while (read < buf.length) {
                        int n = in.read(buf, read, buf.length - read);
                        if (n <= 0) break;
                        read += n;
                    }
                    in.close();
                    JSONObject root = new JSONObject(new String(buf, "UTF-8"));
                    instance = new Catalog(root);
                } catch (Throwable t) {
                    try { instance = new Catalog(new JSONObject()); } catch (Throwable ignored) { } // leerer Fallback
                    android.util.Log.w("SerienStream", "Catalog-Ladefehler: " + t);
                } finally {
                    if (in != null) try { in.close(); } catch (Throwable ignored) { }
                }
            }
            return instance;
        }
    }

    public Item bySlug(String slug) {
        Item it = bySlug.get(slug);
        if (it != null) return it;
        it = searchBySlug.get(slug);
        return it != null ? it : new Item(slug, slug, null);
    }

    /**
     * Item zu einem Slug aus JEDEM Index (echte Items + synthetische
     * Such-Index-Titel). null wenn nirgends vorhanden.
     */
    public Item itemForSlug(String slug) {
        Item it = bySlug.get(slug);
        if (it != null) return it;
        Item hit = searchBySlug.get(slug);
        if (hit != null) return hit;
        for (Item s : searchEntries) {
            if (slugify(s.title).equals(slug)) return s;
        }
        return null;
    }

    /** Episoden: echte Daten wenn vorhanden, sonst synthetische Staffel 1. */
    public List<Episode> episodesFor(Item it) {
        List<Episode> real = realEpisodes.get(it.slug);
        if (real != null && !real.isEmpty()) return real;
        int n = 6 + (Util.hash(it.slug) % 4);
        List<Episode> out = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            long dur = 2200 + (Util.hash(it.slug + i) % 1600);
            // Leere Beschreibung: die Detailseite blendet die Zeile dann aus
            // (kein Demo-Text mehr).
            out.add(new Episode(1, i, "Folge " + i, "", dur));
        }
        return out;
    }

    /** Backdrop-Bitmap aus den Assets (gecacht, verkleinert decode). */
    public Bitmap backdrop(Context c, Item it) {
        if (!it.hasImg()) return null;
        Bitmap cached = bitmapCache.get(it.slug);
        if (cached != null && !cached.isRecycled()) return cached;
        InputStream in = null;
        try {
            in = c.getAssets().open(it.img);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(in, null, o);
            in.close();
            int sample = 1;
            int targetW = 640;
            while (o.outWidth / (sample * 2) >= targetW) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            in = c.getAssets().open(it.img);
            Bitmap bmp = BitmapFactory.decodeStream(in, null, o);
            in.close();
            if (bmp != null) bitmapCache.put(it.slug, bmp);
            return bmp;
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) { }
        }
    }

    /** Volltextsuche (Case-Insensitiv) ueber echte Items + 11k-Such-Index. */
    public List<Item> search(String qLower) {
        List<Item> out = new ArrayList<>();
        for (Item it : items) {
            if (out.size() >= 30) return out;
            if (it.title.toLowerCase().contains(qLower)) out.add(it);
        }
        for (Item it : searchEntries) {
            if (out.size() >= 30) break;
            if (it.title.toLowerCase().contains(qLower)) out.add(it);
        }
        return out;
    }

    /** Titel, die mit dem Buchstaben anfangen (max. n). "#" = Nicht-A-Z. */
    public List<Item> entriesStartingWith(String letter, int n) {
        List<Item> out = new ArrayList<>();
        if (letter == null || letter.isEmpty()) return out;
        for (Item it : items) {
            if (out.size() >= n) break;
            if (String.valueOf(firstChar(it.title)).equals(letter)) out.add(it);
        }
        for (Item it : searchEntries) {
            if (out.size() >= n) break;
            if (String.valueOf(firstChar(it.title)).equals(letter)) out.add(it);
        }
        return out;
    }

    private static char firstChar(String title) {
        if (title == null || title.isEmpty()) return '#';
        char c = Character.toUpperCase(title.charAt(0));
        return (c >= 'A' && c <= 'Z') ? c : '#';
    }

    /** "Beliebt bei dir": echte Serien (mit Genres), deterministische Auswahl. */
    public List<Item> featuredPicks(int n, String salt) {
        List<Item> matches = new ArrayList<>();
        for (Item it : items) if (it.genres != null && it.genres.length > 0) matches.add(it);
        return deterministicPick(matches, n, salt);
    }

    /** Items mit mindestens einem der Genome (Komma-Liste), deterministisch. */
    public List<Item> pickByGenre(String genreCsv, int n, String salt) {
        List<Item> matches = new ArrayList<>();
        if (genreCsv == null || genreCsv.isEmpty()) return matches;
        String[] gs = genreCsv.split(",");
        for (Item it : items) {
            for (String g : gs) {
                if (it.hasGenre(g.trim())) { matches.add(it); break; }
            }
        }
        return deterministicPick(matches, n, salt);
    }

    /** Stabile Pseudo-Zufallsauswahl (Hash-Ordnung mit Salt) — gleiche Auswahl
     *  ueber App-Neustarts, aber fuer den Nutzer "abwechselnd". */
    private static List<Item> deterministicPick(List<Item> src, int n, String salt) {
        if (src.size() <= n) return new ArrayList<>(src);
        List<Item> sorted = new ArrayList<>(src);
        java.util.Collections.sort(sorted, new java.util.Comparator<Item>() {
            @Override public int compare(Item a, Item b) {
                return Integer.compare(Util.hash(a.slug + "|" + salt), Util.hash(b.slug + "|" + salt));
            }
        });
        return new ArrayList<>(sorted.subList(0, n));
    }

    private static String slugify(String title) {
        return title.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
    }

    private static String epTitle(String raw, int num) {
        Matcher m = Pattern.compile("S(\\d{1,2})E(\\d{1,2})").matcher(raw == null ? "" : raw);
        if (m.find()) return "Staffel " + Integer.parseInt(m.group(1)) + " · Folge " + Integer.parseInt(m.group(2));
        if (raw == null || raw.trim().isEmpty()) return "Folge " + num;
        return raw.trim();
    }

    private static String cleanDesc(String d) {
        if (d == null) return "";
        String x = d.replaceFirst("^Schaue [^.]{5,140}? an\\.\\s*", "");
        x = x.replaceFirst("^Schaue .{5,90}? online an\\.\\s*", "");
        x = x.replaceFirst("^Alle Episoden [^.]{5,80}\\.\\s*", "");
        return x.trim();
    }
}