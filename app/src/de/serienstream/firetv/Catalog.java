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

    /**
     * Volltextsuche (UNSCHARF) ueber echte Items + 11k-Such-Index.
     * Punktuation/Umlaute sind egal ("swat" findet "S.W.A.T. Exiles",
     * "turkisch" findet "Türkisch fuer Anfänger"), Wortanfaenge reichen,
     * Squash-Treffer ("swatexiles") und Slug-Tokens zaehlen auch.
     * Rangordnung: exakter Titel > Wortanfang > Squash-Contains > Slug.
     */
    public List<Item> search(String q) {
        String qn = normSearch(q);        // "S.W.A.T. exiles" -> "swat exiles"
        String qs = qn.replace(" ", "");  // Squash-Variante (ohne Wortgrenzen)
        if (qs.isEmpty()) return new ArrayList<>();
        String[] qt = qn.split(" ");
        List<Item> exact = new ArrayList<>();
        List<Item> token = new ArrayList<>();
        List<Item> squash = new ArrayList<>();
        List<Item> slugHit = new ArrayList<>();
        for (Item it : items) searchHit(it, qt, qs, exact, token, squash, slugHit);
        for (Item it : searchEntries) searchHit(it, qt, qs, exact, token, squash, slugHit);
        List<Item> out = new ArrayList<>();
        appendCapped(out, exact, 30);
        appendCapped(out, token, 30);
        appendCapped(out, squash, 30);
        appendCapped(out, slugHit, 30);
        if (out.size() > 30) out = new ArrayList<>(out.subList(0, 30));
        return out;
    }

    /** Ein Item in die appropriate Rang-Stufen einordnen. */
    private static void searchHit(Item it, String[] qt, String qs,
                                  List<Item> exact, List<Item> token,
                                  List<Item> squash, List<Item> slugHit) {
        // Beide Umlaut-Faltungen: Basis ("für"->"fur") UND Transliteration
        // ("für"->"fuer") — so findet "fuer" UND "fur" beide Schreibweisen.
        String tn = normSearch(it.title);
        String tnT = normSearchT(it.title);
        String qJoin = String.join(" ", qt);
        if (tn.equals(qs) || tnT.equals(qs) || tn.equals(qJoin) || tnT.equals(qJoin)) {
            exact.add(it);
            return;
        }
        String[] tt = tn.split(" ");
        String[] ttT = tnT.split(" ");
        boolean allTokens = true;
        for (String q : qt) {
            if (!tokHit(tt, q) && !tokHit(ttT, q)) { allTokens = false; break; }
        }
        if (allTokens) { token.add(it); return; }
        if (tn.replace(" ", "").contains(qs) || tnT.replace(" ", "").contains(qs)) {
            squash.add(it);
            return;
        }
        // Letzter Zug: Slug-Tokens ("swat-exiles" -> swat, exiles),
        // jeweils in beiden Faltungen (Slugs sind mal ue-, mal u-varianten).
        boolean slugAll = true;
        for (String q : qt) {
            boolean hit = false;
            for (String s : it.slug.split("-")) {
                if (candHit(s, q)) { hit = true; break; }
            }
            if (!hit) { slugAll = false; break; }
        }
        if (slugAll) slugHit.add(it);
    }

    /** Gleichstand / Wortanfang / kurze Query darf vorangestellt sein. */
    private static boolean tokHit(String[] tt, String q) {
        for (String t : tt) {
            if (t.equals(q) || t.startsWith(q)
                    || (q.length() >= 4 && q.startsWith(t))) return true;
        }
        return false;
    }

    /** Slug-Token in allen Faltungen gegen die Query pruefen. */
    private static boolean candHit(String s, String q) {
        String b = normSearch(s);
        String t = normSearchT(s);
        return s.equals(q) || s.startsWith(q)
                || b.equals(q) || b.startsWith(q)
                || t.equals(q) || t.startsWith(q)
                || (q.length() >= 4 && q.startsWith(t));
    }

    private static void appendCapped(List<Item> out, List<Item> src, int cap) {
        for (Item it : src) {
            if (out.size() >= cap) return;
            out.add(it);
        }
    }

    /**
     * Such-Normalisierung: Kleinbuchstaben, Umlaute auf Basis折alten
     * (ä->a, ö->o, ü->u, ß->ss — Remote hat keine Umlaut-Tasten),
     * Punktuation ENTFAELLT ohne Leerzeichen ("S.W.A.T." -> "swat"),
     * echte Leerzeichen bleiben als Wortgrenzen, Mehrfach-Spaces kollabieren.
     */
    private static String normSearch(String s) {
        return stripSearchChars(foldBase(s));
    }

    /** Transliterations-Faltung: ü->ue, ö->oe, ä->ae, ß->ss (zweite Variante). */
    private static String normSearchT(String s) {
        return stripSearchChars(foldTranslit(s));
    }

    private static String foldBase(String s) {
        return s.toLowerCase()
                .replace("ä", "a").replace("ö", "o").replace("ü", "u")
                .replace("ß", "ss").replace("é", "e").replace("è", "e")
                .replace("à", "a").replace("ù", "u").replace("ç", "c")
                .replace("ñ", "n").replace("á", "a").replace("â", "a");
    }

    private static String foldTranslit(String s) {
        return s.toLowerCase()
                .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue")
                .replace("ß", "ss").replace("é", "e").replace("è", "e")
                .replace("à", "a").replace("ù", "u").replace("ç", "c")
                .replace("ñ", "n").replace("á", "a").replace("â", "a");
    }

    /** PunktuationEntfernen (ohne Leerzeichen zu setzen), Space-Kollabierung. */
    private static String stripSearchChars(String r) {
        StringBuilder sb = new StringBuilder();
        boolean pendingSpace = false;
        for (int i = 0; i < r.length(); i++) {
            char c = r.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                if (pendingSpace && sb.length() > 0) { sb.append(' '); pendingSpace = false; }
                sb.append(c);
            } else if (c == ' ') {
                pendingSpace = true;   // Wortgrenze bleibt
            } // sonst (Punktuation/Symbole): einfach weg
        }
        return sb.toString();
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