package de.serienstream.firetv;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Netflix-Aehnliche Detailseite: Backdrop-Hero, Meta, Beschreibung,
 * Actions und Episodenliste (echte Dexter-Daten oder synthetische Staffel).
 */
public class DetailActivity extends Activity {

    public static final String EXTRA_SLUG = "slug";
    private static final String TAG = "SerienStream";

    private Catalog.Item item;
    private Catalog catalog;
    private SharedPreferences prefs;
    private LinearLayout episodeBox;
    /** Konto-Seen-Status (season-ep -> true), async von der Serien-Seite. */
    private Map<String, Boolean> siteSeen = new HashMap<>();

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        catalog = Catalog.get(this);
        prefs = getSharedPreferences("serienstream-native", MODE_PRIVATE);
        String slug = getIntent().getStringExtra(EXTRA_SLUG);
        item = catalog.bySlug(slug == null ? "" : slug);
        buildUi();
        refreshSiteSeen();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF141414);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(buildHero());
        root.addView(buildActions());
        root.addView(buildEpisodeHeader());

        episodeBox = new LinearLayout(this);
        episodeBox.setOrientation(LinearLayout.VERTICAL);
        episodeBox.setPadding(Util.dp(this, 48), 0, Util.dp(this, 48), Util.dp(this, 48));
        root.addView(episodeBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        fillEpisodes();

        setContentView(scroll);
    }

    private View buildHero() {
        FrameLayout hero = new FrameLayout(this);
        hero.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Util.dp(this, 300)));

        Bitmap bmp = catalog.backdrop(this, item);
        if (bmp != null) {
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setImageBitmap(bmp);
            hero.addView(img, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        } else {
            View grad = new View(this);
            grad.setBackground(CardTile.gradientFor(item.title));
            hero.addView(grad, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }

        // Dunkler Verlauf ueber dem Bild
        View scrim = new View(this);
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{
                0x66141414, 0x22141414, 0xEE141414}));
        hero.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Titel + Meta unten links
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.BOTTOM | Gravity.START;
        tlp.setMargins(Util.dp(this, 48), 0, 0, Util.dp(this, 20));
        text.setLayoutParams(tlp);

        TextView title = new TextView(this);
        title.setText(item.title);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(30);
        title.setShadowLayer(8, 0, 2, 0xCC000000);
        text.addView(title);

        List<Catalog.Episode> eps = catalog.episodesFor(item);
        TextView meta = new TextView(this);
        meta.setText("2024 – 2025  ·  Staffel 1  ·  " + eps.size() + " Folgen  ·  FSK 16  ·  HD");
        meta.setTextColor(0xFFB3B3B3);
        meta.setTextSize(14);
        meta.setPadding(0, Util.dp(this, 6), 0, 0);
        text.addView(meta);

        // Serien-Synopsis (gescrapte Meta-Description), falls vorhanden
        if (item.hasDesc()) {
            TextView synopsis = new TextView(this);
            synopsis.setText(item.desc);
            synopsis.setTextColor(0xFFB3B3B3);
            synopsis.setTextSize(14);
            synopsis.setMaxLines(3);
            synopsis.setEllipsize(android.text.TextUtils.TruncateAt.END);
            synopsis.setPadding(0, Util.dp(this, 8), Util.dp(this, 48), 0);
            text.addView(synopsis);
        }

        hero.addView(text);
        return hero;
    }

    private View buildActions() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(Util.dp(this, 48), Util.dp(this, 16), Util.dp(this, 48), Util.dp(this, 8));

        TextView play = actionButton(this, "▶  Abspielen", true);
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { playFirstUnwatched(); }
        });
        row.addView(play);

        TextView myList = actionButton(this, myListActive() ? "✓  In meiner Liste" : "＋  Meine Liste", false);
        myList.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleMyList(myList); }
        });
        row.addView(myList);

        return row;
    }

    private TextView actionButton(Activity a, String text, boolean primary) {
        TextView b = new TextView(a);
        b.setText(text);
        b.setTextColor(primary ? 0xFF111111 : 0xFFFFFFFF);
        b.setTextSize(17);
        b.setPadding(Util.dp(a, 26), Util.dp(a, 12), Util.dp(a, 26), Util.dp(a, 12));
        b.setBackground(primary ? whiteRounded() : grayRounded());
        b.setFocusable(true);
        b.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, Util.dp(a, 14), 0);
        b.setLayoutParams(lp);
        applyTvFocus(b);
        return b;
    }

    private void toggleMyList(TextView b) {
        String key = "mylist";
        java.util.Set<String> set = prefs.getStringSet(key, new java.util.HashSet<String>());
        java.util.Set<String> next = new java.util.HashSet<>(set);
        if (next.contains(item.slug)) {
            next.remove(item.slug);
            Util.toast(this, "„" + item.title + "\" entfernt");
        } else {
            next.add(item.slug);
            Util.toast(this, "„" + item.title + "\" zu meiner Liste ✓");
        }
        prefs.edit().putStringSet(key, next).apply();
        b.setText(next.contains(item.slug) ? "✓  In meiner Liste" : "＋  Meine Liste");
    }

    private boolean myListActive() {
        java.util.Set<String> set = prefs.getStringSet("mylist", new java.util.HashSet<String>());
        return set != null && set.contains(item.slug);
    }

    private View buildEpisodeHeader() {
        TextView h = new TextView(this);
        h.setText("Episoden — Staffel 1");
        h.setTextColor(0xFFF5F5F5);
        h.setTextSize(20);
        h.setPadding(Util.dp(this, 48), Util.dp(this, 18), 0, Util.dp(this, 6));
        return h;
    }

    private void fillEpisodes() {
        episodeBox.removeAllViews();
        List<Catalog.Episode> eps = catalog.episodesFor(item);
        for (final Catalog.Episode ep : eps) {
            episodeBox.addView(buildEpisodeRow(ep));
        }
    }

    private View buildEpisodeRow(final Catalog.Episode ep) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setClickable(true);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, Util.dp(this, 6), 0, Util.dp(this, 6));
        row.setLayoutParams(rlp);
        row.setPadding(Util.dp(this, 10), Util.dp(this, 8), Util.dp(this, 10), Util.dp(this, 8));

        // Folgenummer
        TextView num = new TextView(this);
        num.setText(String.valueOf(ep.num));
        num.setTextColor(0xFFB3B3B3);
        num.setTextSize(17);
        num.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                Util.dp(this, 34), ViewGroup.LayoutParams.MATCH_PARENT);
        row.addView(num, nlp);

        // Thumbnail (Serien-Backdrop, abgedunkelt + Folgen-Label)
        FrameLayout thumb = new FrameLayout(this);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                Util.dp(this, 148), Util.dp(this, 83));
        tlp.setMargins(Util.dp(this, 6), 0, Util.dp(this, 14), 0);
        Bitmap bmp = catalog.backdrop(this, item);
        if (bmp != null) {
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setImageBitmap(bmp);
            thumb.addView(img, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        } else {
            View g = new View(this);
            g.setBackground(CardTile.gradientFor(item.title + ep.num));
            thumb.addView(g, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
        TextView epLabel = new TextView(this);
        epLabel.setText(String.format(Locale.US, "S%02dE%02d", ep.season, ep.num));
        epLabel.setTextColor(0xDDDDDDDD);
        epLabel.setTextSize(11);
        epLabel.setBackgroundColor(0x99000000);
        epLabel.setPadding(Util.dp(this, 6), Util.dp(this, 2), Util.dp(this, 6), Util.dp(this, 2));
        FrameLayout.LayoutParams epp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        epp.gravity = Gravity.TOP | Gravity.START;
        epp.setMargins(4, 4, 0, 0);
        thumb.addView(epLabel, epp);

        // Fortschrittsbalken wenn gespeichert
        long pos = prefs.getLong(posKeyStr(ep.num), 0);
        if (pos > 30_000 && pos < ep.durSec * 1000 - 30_000) {
            View pg = new View(this);
            pg.setBackgroundColor(0xE50914);
            int pct = (int) (pos * 100 / (ep.durSec * 1000));
            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                    Math.max(8, (148 - 12) * pct / 100), Util.dp(this, 4));
            plp.gravity = Gravity.BOTTOM;
            plp.setMargins(Util.dp(this, 6), 0, 0, Util.dp(this, 6));
            thumb.addView(pg, plp);
        }
        row.addView(thumb, tlp);

        // Info: Titel + Dauer + Beschreibung
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        info.setLayoutParams(ilp);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView t = new TextView(this);
        Boolean seen = siteSeen.get(ep.season + "-" + ep.num);
        boolean isSeen = seen != null && seen;
        t.setText(isSeen ? "✅  " + ep.title : ep.title);
        t.setTextColor(isSeen ? 0xFF8C8C8C : 0xFFF5F5F5);
        t.setTextSize(15);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleRow.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView dur = new TextView(this);
        dur.setText(Util.fmtDur(ep.durSec));
        dur.setTextColor(0xFFB3B3B3);
        dur.setTextSize(13);
        dur.setPadding(Util.dp(this, 10), 0, 0, 0);
        titleRow.addView(dur);
        info.addView(titleRow);

        // Beschreibung nur wenn vorhanden (leere Zeilen spare ich aus —
        // synthetische Folgen haben keine Beschreibung mehr)
        if (ep.desc != null && !ep.desc.isEmpty()) {
            TextView d = new TextView(this);
            d.setText(ep.desc);
            d.setTextColor(0xFFCFCFCF);
            d.setTextSize(13);
            d.setMaxLines(2);
            d.setEllipsize(android.text.TextUtils.TruncateAt.END);
            d.setPadding(0, Util.dp(this, 4), 0, 0);
            info.addView(d);
        }

        row.addView(info);
        applyTvFocus(row);

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openPlayer(ep); }
        });
        row.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                v.setBackgroundColor(hasFocus ? 0x22FFFFFF : 0x00FFFFFF);
            }
        });
        return row;
    }

    /** Konto-Seen-Status (gesehene Episoden vom PC) asynchron nachladen. */
    private void refreshSiteSeen() {
        final Account acc = Account.get(this);
        if (!acc.isLoggedIn()) return;
        acc.fetchSeriesAsync(item.slug, new Account.Callback() {
            @Override public void onResult(boolean ok, String msg) {
                Map<String, Account.EpInfo> m = acc.cachedEpisodes(item.slug);
                if (m == null) return;
                Map<String, Boolean> seen = new HashMap<>();
                for (Map.Entry<String, Account.EpInfo> e : m.entrySet())
                    seen.put(e.getKey(), e.getValue().seen);
                siteSeen = seen;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!isFinishing()) fillEpisodes();
                    }
                });
            }
        });
    }

    private String posKeyStr(int epNum) {
        return "pos_" + item.slug + "_" + 1 + "_" + epNum;
    }

    private void openPlayer(Catalog.Episode ep) {
        long pos = prefs.getLong(posKeyStr(ep.num), 0);
        float startFrac = 0;
        if (pos > 30_000) startFrac = Math.min(0.98f, pos / (float) (ep.durSec * 1000));
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra("slug", item.slug);
        i.putExtra("title", item.title);
        i.putExtra("season", ep.season);
        i.putExtra("ep", ep.num);
        i.putExtra("startFrac", startFrac);
        startActivity(i);
    }

    private void playFirstUnwatched() {
        List<Catalog.Episode> eps = catalog.episodesFor(item);
        for (Catalog.Episode ep : eps) {
            Boolean seen = siteSeen.get(ep.season + "-" + ep.num);
            if (seen != null && seen) continue;  // kontoseitig schon gesehen
            long pos = prefs.getLong(posKeyStr(ep.num), 0);
            if (pos <= 30_000 || pos >= ep.durSec * 1000 - 30_000) { openPlayer(ep); return; }
        }
        openPlayer(eps.get(0)); // alles geschaut → von vorn
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) { finish(); return true; }
        return super.onKeyDown(keyCode, event);
    }

    // ------------------------------------------------------------- Fokus-Look

    private void applyTvFocus(View v) {
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean hasFocus) {
                if (hasFocus) view.bringToFront();
                view.setScaleX(hasFocus ? 1.05f : 1f);
                view.setScaleY(hasFocus ? 1.05f : 1f);
            }
        });
    }

    private GradientDrawable whiteRounded() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFFFFFFFF);
        g.setCornerRadius(Util.dp(this, 6));
        return g;
    }

    private GradientDrawable grayRounded() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xB36D6D6E);
        g.setCornerRadius(Util.dp(this, 6));
        return g;
    }
}