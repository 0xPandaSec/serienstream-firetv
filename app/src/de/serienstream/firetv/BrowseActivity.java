package de.serienstream.firetv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Netflix-Aehnliche Brows-Oberfläche (v2.0, nativ):
 * Hero + Reihen (Fortsetzen / Meine Liste / Themen) + Suche + D-pad-Steuerung.
 * Kacheln oeffnen DetailActivity, Abspielen startet PlayerActivity.
 */
public class BrowseActivity extends Activity {

    private static final String TAG = "SerienStream";
    private static final int CURRENT_VERSION_CODE = 11;

    private Catalog catalog;
    private SharedPreferences prefs;

    private ScrollView scroll;
    private LinearLayout content;
    private TextView navLogo;

    // --- Manuelle Reihen-/Fokussteuerung (Netflix-style, deterministisch).
    // rows.get(0) ist immer die Navbar; danach die Inhaltsreihen.
    private static final class Row {
        final List<View> cards = new ArrayList<>();
        HorizontalScrollView hsv; // null = Navbar (keine HSV, immer sichtbar)
    }
    private final List<Row> rows = new ArrayList<>();
    private Row navRow;
    private int curRow = 1;  // Startfokus: erste Inhaltsreihe
    private int curCol = 0;

    // Themen-Reihen: Genre-Schluessel (Komma-getrennt) filtert Katalog-Items
    // mit echtem Poster. Leere Reihen werden uebersprungen.
    private static final String[][] ROWS = {
            { "Thriller & Krimi", "crime,thriller,mystery" },
            { "Sci-Fi, Fantasy & Horror", "scifi,fantasy,horror" },
            { "Action & Abenteuer", "action,adventure" },
            { "Doku & Reality", "doc,reality" },
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        catalog = Catalog.get(this);
        prefs = getSharedPreferences("serienstream-native", MODE_PRIVATE);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        buildUi();

        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() { Updater.check(BrowseActivity.this, false, CURRENT_VERSION_CODE); }
        }, 6000);
        Log.i(TAG, "Browse: gestartet (catalog " + catalog.items.size() + " Titel)");
    }

    // ------------------------------------------------------------------ UI-Aufbau

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF141414);

        root.addView(buildNav());

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 0, 0, Util.dp(this, 60));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        rebuildRows();
    }

    private View buildNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.setPadding(Util.dp(this, 40), Util.dp(this, 14), Util.dp(this, 40), Util.dp(this, 10));
        nav.setBackgroundColor(0xE6141414);

        navLogo = new TextView(this);
        navLogo.setText("🐼 SerienStream");
        navLogo.setTextColor(0xFFE50914);
        navLogo.setTextSize(19);
        navLogo.setTypeface(null, Typeface.BOLD);
        nav.addView(navLogo, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View spacer = new View(this);
        nav.addView(spacer, new LinearLayout.LayoutParams(0, 0, 1f));

        navRow = new Row();
        addNav(nav, "Suche", new Runnable() {
            @Override public void run() { openSearch(); } });
        addNav(nav, "Meine Liste", new Runnable() {
            @Override public void run() { rebuildRows(); Util.toast(BrowseActivity.this, "Meine Liste aktualisiert"); } });
        addNav(nav, "Optionen", new Runnable() {
            @Override public void run() {
                startActivity(new Intent(BrowseActivity.this, OptionsActivity.class)); } });
        addNav(nav, "Web-Modus", new Runnable() {
            @Override public void run() {
                startActivity(new Intent(BrowseActivity.this, MainActivity.class)); } });
        addNav(nav, "DNS-Check", new Runnable() {
            @Override public void run() { Updater.checkDns(BrowseActivity.this, true); } });
        addNav(nav, "Update", new Runnable() {
            @Override public void run() { Updater.check(BrowseActivity.this, true, CURRENT_VERSION_CODE); } });

        return nav;
    }

    /** Nav-Button erstellen, anordnen und in der Navigations-Reihe registrieren. */
    private void addNav(LinearLayout nav, String label, final Runnable action) {
        TextView t = navButton(label, action);
        nav.addView(t);
        navRow.cards.add(t);
    }

    private TextView navButton(final String label, final Runnable action) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(0xFFE5E5E5);
        t.setTextSize(14);
        t.setPadding(Util.dp(this, 14), Util.dp(this, 8), Util.dp(this, 14), Util.dp(this, 8));
        t.setFocusable(true);
        t.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Util.dp(this, 6), 0, 0, 0);
        t.setLayoutParams(lp);
        applyTvFocus(t);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { action.run(); }
        });
        return t;
    }

    /** Rows komplett neu aufbauen (nach Suche/Liste-Aenderung). */
    private void rebuildRows() {
        content.removeAllViews();
        rows.clear();
        if (navRow != null) rows.add(navRow);

        addSectionTitle("Fortsetzen");
        List<Map.Entry<Catalog.Item, CardTile>> cont = continueWatching();
        if (cont.isEmpty()) {
            addEmptyHint("Noch nichts gestartet — klick dir was rein!");
        } else {
            addRowWithOpeners(cont, continueOpeners);
        }

        addSectionTitle("Meine Liste");
        List<Catalog.Item> my = myListItems();
        if (my.isEmpty()) {
            addEmptyHint("In der Detailseite mit „＋ Meine Liste“ füllen.");
        } else {
            addRowWithOpeners(itemsToCards(my, null, 0), null);
        }

        // "Beliebt bei dir": echte Serien (mit Genre/Poster), deterministische Auswahl
        List<Catalog.Item> popular = catalog.featuredPicks(14, "beliebt");
        if (!popular.isEmpty()) {
            addSectionTitle("Beliebt bei dir");
            addRowWithOpeners(itemsToCards(popular, null, 0), null);
        }

        for (String[] r : ROWS) {
            List<Catalog.Item> picks = catalog.pickByGenre(r[1], 14, r[0]);
            if (picks.isEmpty()) continue; // leere Reihe komplett ueberspringen
            addSectionTitle(r[0]);
            addRowWithOpeners(itemsToCards(picks, null, 0), null);
        }

        refocusTrackedPosition();
    }

    /** Nach dem rebuild: Fokus auf gemerkte Zeile/Spalte setzen. */
    private void refocusTrackedPosition() {
        content.post(new Runnable() {
            @Override public void run() {
                if (rows.size() <= 1) return;
                curRow = clamp(curRow, 1, rows.size() - 1);
                Row row = rows.get(curRow);
                curCol = clamp(curCol, 0, Math.max(0, row.cards.size() - 1));
                focusInRow(row, curCol);
            }
        });
    }

    private void addSectionTitle(String t) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextColor(0xFFF5F5F5);
        tv.setTextSize(19);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(Util.dp(this, 40), Util.dp(this, 18), 0, Util.dp(this, 10));
        content.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addEmptyHint(String t) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextColor(0xFF8C8C8C);
        tv.setTextSize(14);
        tv.setPadding(Util.dp(this, 40), 0, 0, Util.dp(this, 14));
        content.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** Horizontale Reihe aus Kacheln; registriert die Reihe fuer die Fernbedienungssteuerung.
     *  openers (Item -> Folge) erlauben Direkt-Resume statt Detailseite. */
    private void addRowWithOpeners(List<Map.Entry<Catalog.Item, CardTile>> cards,
                                   final Map<Catalog.Item, Integer> openers) {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.HORIZONTAL);
        inner.setPadding(Util.dp(this, 40), Util.dp(this, 4), Util.dp(this, 40), Util.dp(this, 10));
        Row row = new Row();
        row.hsv = hsv;
        for (Map.Entry<Catalog.Item, CardTile> e : cards) {
            final Catalog.Item item = e.getKey();
            final CardTile card = e.getValue();
            final Integer resumeEp = openers != null ? openers.get(item) : null;
            card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (resumeEp != null && resumeEp > 0) launchPlayer(item, resumeEp);
                    else openDetail(item);
                }
            });
            card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View v, boolean hasFocus) {
                    ((CardTile) v).applyFocus(hasFocus);
                    if (hasFocus) scrollHorizontallyIntoView(hsv, (View) v);
                }
            });
            inner.addView(card);
            row.cards.add(card);
        }
        hsv.addView(inner);
        content.addView(hsv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rows.add(row);
    }

    /** Player direkt mit gespeicherter Folge starten (Resume passiert im Player). */
    private void launchPlayer(Catalog.Item item, int epNum) {
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra("slug", item.slug);
        i.putExtra("title", item.title);
        i.putExtra("season", 1);
        i.putExtra("ep", epNum);
        startActivity(i);
    }

    /** CardTile-Fokus sichtbar halten: HSV seitlich mitscrollen. */
    private void scrollHorizontallyIntoView(final HorizontalScrollView hsv, final View child) {
        hsv.post(new Runnable() {
            @Override public void run() {
                int left = child.getLeft();
                int right = left + child.getWidth();
                int sl = hsv.getScrollX(), sw = hsv.getWidth();
                int target = sl;
                if (left < sl + Util.dp(BrowseActivity.this, 40)) target = left - Util.dp(BrowseActivity.this, 40);
                else if (right > sl + sw - Util.dp(BrowseActivity.this, 40)) target = right - sw + Util.dp(BrowseActivity.this, 40);
                hsv.scrollTo(Math.max(0, target), hsv.getScrollY());
            }
        });
    }

    private List<Map.Entry<Catalog.Item, CardTile>> itemsToCards(List<Catalog.Item> items, String sub, int pct) {
        List<Map.Entry<Catalog.Item, CardTile>> out = new ArrayList<>();
        for (Catalog.Item it : items) out.add(cardEntry(it, sub, pct));
        return out;
    }

    private Map.Entry<Catalog.Item, CardTile> cardEntry(Catalog.Item it, String sub, int pct) {
        return new java.util.AbstractMap.SimpleEntry<>(it, new CardTile(this, it, sub, pct));
    }

    // ------------------------------------------------------------------ Fortsetzen / Meine Liste

    /** Fortsetzen-Reihe: gespeicherte Positionen -> Kacheln mit Prozent-Balken.
     *  Pro Serie nur eine Kachel (die hoechste gespeicherte Folge). */
    private final Map<Catalog.Item, Integer> continueOpeners = new java.util.HashMap<>();

    private List<Map.Entry<Catalog.Item, CardTile>> continueWatching() {
        continueOpeners.clear();
        Map<String, ?> all = prefs.getAll();
        java.util.LinkedHashMap<Catalog.Item, long[]> best = new java.util.LinkedHashMap<>();
        // long[] = {pos, season, ep, zeitstempel}
        for (Map.Entry<String, ?> e : all.entrySet()) {
            if (!e.getKey().startsWith("pos_")) continue;
            Object val = e.getValue();
            if (!(val instanceof Long)) continue;
            long pos = (Long) val;
            if (pos <= 30_000) continue;
            // Key-Format: pos_<slug>_<season>_<ep>; Slugs enthalten keine Unterstriche
            String rest = e.getKey().substring(4);
            int sIdx = rest.lastIndexOf("_");
            int s2 = sIdx > 0 ? rest.lastIndexOf("_", sIdx - 1) : -1;
            if (s2 <= 0) continue;
            String slug = rest.substring(0, s2);
            int season = parseIntOr(rest.substring(s2 + 1, sIdx), 1);
            int epNum = parseIntOr(rest.substring(sIdx + 1), 0);
            Catalog.Item it = catalog.itemForSlug(slug);
            if (it == null) continue;
            Object tv = all.get("posT_" + rest);
            long ts = (tv instanceof Long) ? (Long) tv : 0;
            long[] cur = best.get(it);
            // zuletztgeschaut gewinnt; Gleichstand -> hoehere Folge
            if (cur == null || ts > cur[3] || (ts == cur[3] && epNum > cur[2])) {
                best.put(it, new long[]{ pos, season, epNum, ts });
            }
        }
        List<Map.Entry<Catalog.Item, CardTile>> out = new ArrayList<>();
        for (Map.Entry<Catalog.Item, long[]> e : best.entrySet()) {
            Catalog.Item it = e.getKey();
            long pos = e.getValue()[0];
            int epNum = (int) e.getValue()[2];
            continueOpeners.put(it, epNum);
            // Prozent grob aus Dauer-Schaetzung
            List<Catalog.Episode> eps = catalog.episodesFor(it);
            long dur = eps.isEmpty() ? 2700_000 : eps.get(0).durSec * 1000;
            int pct = (int) Math.min(99, Math.max(2, pos * 100 / dur));
            out.add(new java.util.AbstractMap.SimpleEntry<>(it,
                    new CardTile(this, it, "Folge " + epNum + " · " + pct + " %", pct)));
        }
        return out;
    }

    private static int parseIntOr(String s, int fallback) {
        try { return Integer.parseInt(s); } catch (Throwable t) { return fallback; }
    }

    private List<Catalog.Item> myListItems() {
        Set<String> set = prefs.getStringSet("mylist", new HashSet<String>());
        List<Catalog.Item> out = new ArrayList<>();
        if (set == null) return out;
        for (String slug : set) {
            Catalog.Item it = catalog.itemForSlug(slug);
            if (it != null) out.add(it);
        }
        return out;
    }

    // ------------------------------------------------------------------ Navigation

    private void openDetail(Catalog.Item item) {
        Intent i = new Intent(this, DetailActivity.class);
        i.putExtra(DetailActivity.EXTRA_SLUG, item.slug);
        startActivity(i);
    }

    // ------------------------------------------------------------------ Suche

    private void openSearch() {
        final EditText input = new EditText(this);
        input.setHint("Titel suchen… (z. B. Dexter)");
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(0xFF777777);
        input.setTextSize(17);
        input.setPadding(Util.dp(this, 20), Util.dp(this, 14), Util.dp(this, 20), Util.dp(this, 14));

        final TextView results = new TextView(this);
        results.setTextColor(0xFFB3B3B3);
        results.setTextSize(14);
        results.setPadding(Util.dp(this, 20), 0, Util.dp(this, 20), Util.dp(this, 10));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(input);
        box.addView(results);

        final AlertDialog[] holder = new AlertDialog[1];
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                String q = s.toString().trim().toLowerCase();
                if (q.length() < 2) { results.setText(""); return; }
                final List<Catalog.Item> hits = search(q);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < Math.min(hits.size(), 8); i++) {
                    sb.append("▶ ").append(hits.get(i).title)
                      .append(hits.get(i).hasImg() ? "" : "   (ohne Bild)")
                      .append("\n");
                }
                if (hits.size() > 8) sb.append("… ").append(hits.size() - 8).append(" weitere Treffer\n");
                if (hits.isEmpty()) sb.append("Keine Treffer für „").append(q).append("“");
                results.setText(sb.toString());
                // Erster Treffer per Enter oeffnen: Dialog-Default-Action ist der Positive-Button
                if (!hits.isEmpty() && holder[0] != null) {
                    holder[0].getButton(AlertDialog.BUTTON_POSITIVE).setText("Öffnen: " + hits.get(0).title);
                    holder[0].getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            holder[0].dismiss();
                            openDetail(hits.get(0));
                        }
                    });
                }
            }
        });

        new AlertDialog.Builder(this)
                .setTitle("Suche (11.000+ Titel)")
                .setView(box)
                .setPositiveButton("Öffnen", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { }
                })
                .setNegativeButton("Schließen", null)
                .show();
    }

    /** Simple case-insensitive substring search over the catalog. */
    private List<Catalog.Item> search(String qLower) {
        List<Catalog.Item> out = new ArrayList<>();
        for (Catalog.Item it : catalog.items) {
            if (out.size() >= 50) break;
            if (it.title.toLowerCase().contains(qLower)) out.add(it);
        }
        return out;
    }

    // ------------------------------------------------------------------ Fokus-Look + Tasten

    private void applyTvFocus(View v) {
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean hasFocus) {
                if (hasFocus) view.bringToFront();
                view.setScaleX(hasFocus ? 1.08f : 1f);
                view.setScaleY(hasFocus ? 1.08f : 1f);
                if (view instanceof TextView) {
                    GradientDrawable g = new GradientDrawable();
                    g.setCornerRadius(Util.dp(view.getContext(), 6));
                    if (hasFocus) {
                        g.setColor(0x33FFFFFF);
                        g.setStroke(Util.dp(view.getContext(), 2), 0xDDDDDD);
                    } else g.setColor(0x00FFFFFF);
                    view.setBackground(g);
                }
            }
        });
    }

    // ------------------------------------------------------------------ Fernbedienungs-Navigation
    // Deterministische Reihen-/Spaltensteuerung (Netflix-style). WICHTIG:
    // UP/DOWN werden im View-Baum (ScrollView-Kette) verschluckt, bevor sie
    // Activity.onKeyDown erreichen — deshalb greift dispatchKeyEvent frueher.
    // LEFT/RIGHT kommen durch; der DownTime-Guard verhindert Doppel-Handling.

    private long navHandledDownTime = -1;

    private static boolean isArrow(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int kc = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN && isArrow(kc)) {
            navHandledDownTime = event.getDownTime();
            handleArrow(kc);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (isArrow(keyCode)) {
            if (event.getDownTime() == navHandledDownTime) return true; // schon in dispatchKeyEvent
            if (handleArrow(keyCode)) return true;
        }
        if (keyCode == KeyEvent.KEYCODE_SEARCH || keyCode == KeyEvent.KEYCODE_BUTTON_C) {
            openSearch();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private boolean handleArrow(int keyCode) {
        if (rows.isEmpty()) return false;
        curRow = clamp(curRow, 0, rows.size() - 1);
        Row row = rows.get(curRow);
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                curCol = clamp(curCol - 1, 0, Math.max(0, row.cards.size() - 1));
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                curCol = clamp(curCol + 1, 0, Math.max(0, row.cards.size() - 1));
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (curRow == 0) return true;
                curRow--;
                curCol = clamp(curCol, 0, Math.max(0, rows.get(curRow).cards.size() - 1));
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (curRow >= rows.size() - 1) return true;
                curRow++;
                curCol = clamp(curCol, 0, Math.max(0, rows.get(curRow).cards.size() - 1));
                break;
            default:
                return false;
        }
        focusInRow(rows.get(curRow), curCol);
        return true;
    }

    private void focusInRow(Row row, int col) {
        if (row == null || col < 0 || col >= row.cards.size()) return;
        View v = row.cards.get(col);
        v.requestFocus();
        ensureVisible(row, v);
    }

    /** Vertical scroll the outer ScrollView so the card's row is fully visible.
     *  Horizontal scrolling is handled by the card's focus listener (HSV). */
    private void ensureVisible(Row row, View v) {
        if (row.hsv == null) return; // navbar: always visible
        int y = v.getTop();
        View p = (View) v.getParent();
        while (p != null && p != content) { y += p.getTop(); p = (View) p.getParent(); }
        int top = y - Util.dp(this, 12);
        int bottom = y + v.getHeight() + Util.dp(this, 12);
        int sy = scroll.getScrollY();
        int vh = scroll.getHeight();
        if (vh <= 0) return;
        if (top < sy) scroll.scrollTo(0, Math.max(0, top));
        else if (bottom > sy + vh) {
            scroll.scrollTo(0, Math.min(Math.max(0, content.getHeight() - vh), bottom - vh));
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    @Override protected void onResume() {
        super.onResume();
        // Nach Detail/Liste-Aenderung frisch bauen
        rebuildRows();
        navLogo.setText("🐼 SerienStream");
    }
}
