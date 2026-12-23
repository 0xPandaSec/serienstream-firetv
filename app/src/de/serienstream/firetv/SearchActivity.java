package de.serienstream.firetv;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * TV-native Suche — ohne Tippen-Zwang (der Fire-TV-Remote hat keine
 * Buchstabentasten, die Onscreen-Tastatur ist nicht D-pad-bedienbar):
 * Buchstaben-Chips A-Z + "#" als fokussierbare Kacheln, darunter die
 * Trefferliste (fokussierbare Zeilen, OK oeffnet die Detailseite).
 * Zusatz: EditText fuer Volltextsuche (Voice-Eingabe / physische Tastatur).
 */
public class SearchActivity extends Activity {

    private static final String[][] CHIP_ROWS = {
            { "A", "B", "C", "D", "E", "F", "G", "H", "I" },
            { "J", "K", "L", "M", "N", "O", "P", "Q", "R" },
            { "S", "T", "U", "V", "W", "X", "Y", "Z", "#" },
    };

    /** Deep-Link: --es query "swat" fuellt das Feld und sucht sofort. */
    public static final String EXTRA_QUERY = "query";

    private Catalog catalog;
    private LinearLayout resultsBox;
    private EditText searchInput;
    private String selectedLetter = null;
    private TextView[] chipViews = null;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        catalog = Catalog.get(this);
        setContentView(buildUi());
        // Startfokus auf Chip "A"
        final View first = chipViews != null && chipViews.length > 0 ? chipViews[0] : null;
        if (first != null) {
            first.post(new Runnable() {
                @Override public void run() { first.requestFocus(); }
            });
        }
        // Deep-Link/Test: Text setzen loest den TextWatcher -> Trefferliste
        String q0 = getIntent() != null ? getIntent().getStringExtra(EXTRA_QUERY) : null;
        if (q0 != null && !q0.trim().isEmpty() && searchInput != null) {
            searchInput.setText(q0.trim());
        }
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF141414);
        root.setPadding(Util.dp(this, 40), Util.dp(this, 20), Util.dp(this, 40), Util.dp(this, 20));

        // Kopfzeile: Titel + Volltext-Eingabe
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("🔍  Suche");
        title.setTextColor(Color.WHITE);
        title.setTextSize(24);
        title.setTypeface(null, Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        EditText input = new EditText(this);
        input.setHint("Volltext suchen… (z. B. Dexter)");
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(0xFF777777);
        input.setTextSize(16);
        input.setSingleLine(true);
        searchInput = input;
        input.setPadding(Util.dp(this, 16), Util.dp(this, 10), Util.dp(this, 16), Util.dp(this, 10));
        input.setBackgroundColor(0xFF232323);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                Util.dp(this, 560), ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.setMargins(Util.dp(this, 24), 0, 0, 0);
        input.setLayoutParams(ilp);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                String q = s.toString().trim().toLowerCase();
                if (q.length() >= 2) showHits(catalog.search(q));
                else if (selectedLetter != null) showHits(catalog.entriesStartingWith(selectedLetter, 40));
                else showHint();
            }
        });
        header.addView(input, ilp);
        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Buchstaben-Chips (3 Reihen, D-pad-navigierbar)
        chipViews = new TextView[27];
        int ci = 0;
        for (String[] row : CHIP_ROWS) {
            LinearLayout rowLayout = new LinearLayout(this);
            rowLayout.setOrientation(LinearLayout.HORIZONTAL);
            rowLayout.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, Util.dp(this, 6), 0, 0);
            for (final String letter : row) {
                final TextView chip = chip(letter);
                chipViews[ci++] = chip;
                rowLayout.addView(chip);
            }
            root.addView(rowLayout, rlp);
        }

        // Trefferliste
        resultsScroll = new ScrollView(this);
        resultsBox = new LinearLayout(this);
        resultsBox.setOrientation(LinearLayout.VERTICAL);
        resultsBox.setPadding(0, Util.dp(this, 10), 0, 0);
        resultsScroll.addView(resultsBox, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(resultsScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        showHint();
        return root;
    }

    private ScrollView resultsScroll;

    private TextView chip(final String letter) {
        TextView c = new TextView(this);
        c.setText(letter);
        c.setTextColor(0xFFE5E5E5);
        c.setTextSize(17);
        c.setTypeface(null, Typeface.BOLD);
        c.setGravity(Gravity.CENTER);
        c.setBackgroundColor(0xFF232323);
        c.setFocusable(true);
        c.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Util.dp(this, 74), Util.dp(this, 52));
        lp.setMargins(Util.dp(this, 5), 0, 0, 0);
        c.setLayoutParams(lp);
        c.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selectLetter(letter); }
        });
        c.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean hasFocus) {
                boolean sel = letter.equals(selectedLetter);
                TextView tv = (TextView) view;
                tv.setBackgroundColor(sel ? 0xFFFFFFFF : (hasFocus ? 0xFF3A3A3A : 0xFF232323));
                tv.setTextColor(sel ? 0xFF111111 : 0xFFE5E5E5);
                tv.setScaleX(hasFocus ? 1.12f : 1f);
                tv.setScaleY(hasFocus ? 1.12f : 1f);
            }
        });
        return c;
    }

    private void selectLetter(String letter) {
        selectedLetter = letter;
        // Chip-Hervorhebung zuruecksetzen/zeichnen
        for (TextView c : chipViews) {
            if (c == null) continue;
            boolean sel = letter.equals(c.getText().toString());
            c.setBackgroundColor(sel ? 0xFFFFFFFF : 0xFF232323);
            c.setTextColor(sel ? 0xFF111111 : 0xFFE5E5E5);
        }
        showHits(catalog.entriesStartingWith(letter, 40));
    }

    private void showHint() {
        resultsBox.removeAllViews();
        TextView hint = new TextView(this);
        hint.setText("Buchstaben waehlen — oder oben tippen (Voice-Eingabe).\n"
                + "# buendelt Zahlen- und Symbol-Titel.");
        hint.setTextColor(0xFF8C8C8C);
        hint.setTextSize(15);
        hint.setPadding(0, Util.dp(this, 14), 0, 0);
        resultsBox.addView(hint);
    }

    private void showHits(List<Catalog.Item> hits) {
        resultsBox.removeAllViews();
        if (hits.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("Keine Treffer.");
            none.setTextColor(0xFF8C8C8C);
            none.setTextSize(15);
            none.setPadding(0, Util.dp(this, 14), 0, 0);
            resultsBox.addView(none);
            return;
        }
        for (final Catalog.Item it : hits) {
            TextView row = new TextView(this);
            row.setText("▶  " + it.title);
            row.setTextColor(0xFFE8E8E8);
            row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            row.setSingleLine(true);
            row.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.setPadding(Util.dp(this, 18), Util.dp(this, 11), Util.dp(this, 18), Util.dp(this, 11));
            row.setFocusable(true);
            row.setClickable(true);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openDetail(it); }
            });
            row.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View view, boolean hasFocus) {
                    view.setBackgroundColor(hasFocus ? 0x33FFFFFF : 0x00FFFFFF);
                    view.setScaleX(hasFocus ? 1.02f : 1f);
                    view.setScaleY(hasFocus ? 1.02f : 1f);
                    // Z-Order ohne Umhaengen (bringToFront zerstoert die Traversierung)
                    view.setTranslationZ(hasFocus ? 4f : 0f);
                }
            });
            resultsBox.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private void openDetail(Catalog.Item it) {
        Intent i = new Intent(this, DetailActivity.class);
        i.putExtra(DetailActivity.EXTRA_SLUG, it.slug);
        startActivity(i);
    }
}