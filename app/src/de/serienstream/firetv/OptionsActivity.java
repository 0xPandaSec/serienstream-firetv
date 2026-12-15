package de.serienstream.firetv;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Optionen:waehlt den Solve-Modus fuer Turnstile-Bridge-Gates:
 *   pi     - Pi-Solver (automatisch, Raspberry im LAN)
 *   manual - selbst loesen (Seite zeigen, Häkchen per Fernbedienung)
 *   off    - kein Versuch; Fehler-Overlay mit Web-Modus-Notausgang
 * zusaetzlich: Pi-Adresse editierbar.
 */
public class OptionsActivity extends Activity {

    private SharedPreferences prefs;
    private LinearLayout modeBox;
    private EditText urlInput;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("serienstream-native", MODE_PRIVATE);
        setContentView(buildUi());
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF141414);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Util.dp(this, 48), Util.dp(this, 28), Util.dp(this, 48), Util.dp(this, 40));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText("⚙  Optionen");
        title.setTextColor(Color.WHITE);
        title.setTextSize(26);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("Wenn serienstream.to den Sicherheitscheck (Turnstile) verlangt,\n"
                + "entscheide hier, wie die App ihn angeht.");
        hint.setTextColor(0xFF9A9A9A);
        hint.setTextSize(14);
        hint.setPadding(0, Util.dp(this, 6), 0, Util.dp(this, 20));
        root.addView(hint);

        TextView sec = section("Sicherheitscheck-Modus");
        root.addView(sec);
        modeBox = new LinearLayout(this);
        modeBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(modeBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        refreshModes();

        TextView sec2 = section("Pi-Solver-Adresse");
        root.addView(sec2);
        urlInput = new EditText(this);
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setHint("http://192.168.178.167:5000");
        urlInput.setText(prefs.getString("solver_url", Resolver.SOLVER_BASE_DEFAULT));
        urlInput.setTextColor(Color.WHITE);
        urlInput.setHintTextColor(0xFF666666);
        urlInput.setTextSize(16);
        urlInput.setBackgroundColor(0xFF232323);
        urlInput.setPadding(Util.dp(this, 16), Util.dp(this, 12), Util.dp(this, 16), Util.dp(this, 12));
        applyFocus(urlInput);
        root.addView(urlInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView save = new TextView(this);
        save.setText("Adresse übernehmen");
        save.setTextColor(0xFF111111);
        save.setBackgroundColor(0xFFFFFFFF);
        save.setTextSize(16);
        save.setPadding(Util.dp(this, 24), Util.dp(this, 10), Util.dp(this, 24), Util.dp(this, 10));
        save.setFocusable(true);
        save.setClickable(true);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String u = urlInput.getText().toString().trim();
                if (u.isEmpty()) { Util.toast(OptionsActivity.this, "Leere Adresse — nichts geaendert"); return; }
                prefs.edit().putString("solver_url", u).apply();
                Util.toast(OptionsActivity.this, "Solver-Adresse gespeichert ✓");
            }
        });
        applyFocus(save);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, Util.dp(this, 12), 0, 0);
        save.setLayoutParams(slp);
        root.addView(save);

        TextView back = new TextView(this);
        back.setText("Zurück");
        back.setTextColor(0xFFE50914);
        back.setTextSize(16);
        back.setPadding(0, Util.dp(this, 30), 0, 0);
        back.setFocusable(true);
        back.setClickable(true);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        applyFocus(back);
        root.addView(back);

        return scroll;
    }

    private TextView section(String t) {
        TextView s = new TextView(this);
        s.setText(t);
        s.setTextColor(0xFFF5F5F5);
        s.setTextSize(19);
        s.setTypeface(null, android.graphics.Typeface.BOLD);
        s.setPadding(0, Util.dp(this, 10), 0, Util.dp(this, 10));
        return s;
    }

    private void refreshModes() {
        modeBox.removeAllViews();
        String cur = prefs.getString("solver_mode", "pi");
        addModeRow("pi", "Pi-Solver (automatisch)",
                "Loest Turnstile auf dem Raspberry im LAN (~20 s). Empfohlen.");
        addModeRow("manual", "Selbst lösen",
                "Zeigt die Seite: Du bestaetigst das Häkchen mit der Fernbedienung.");
        addModeRow("off", "Aus",
                "Kein Loesungsversuch. Bei Bridge-Gates: Fehler mit Web-Modus-Knopf.");
        if (cur.isEmpty()) prefs.edit().putString("solver_mode", "pi").apply();
    }

    private void addModeRow(final String key, String label, String desc) {
        boolean active = key.equals(prefs.getString("solver_mode", "pi"));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setFocusable(true);
        row.setClickable(true);
        row.setPadding(Util.dp(this, 14), Util.dp(this, 12), Util.dp(this, 14), Util.dp(this, 12));
        row.setBackgroundColor(active ? 0x33E50914 : 0x14FFFFFF);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.edit().putString("solver_mode", key).apply();
                Util.toast(OptionsActivity.this, "Modus: " + label);
                refreshModes();
            }
        });
        applyFocus(row);

        TextView l = new TextView(this);
        l.setText((active ? "✓  " : "○  ") + label);
        l.setTextColor(active ? 0xFFFFFFFF : 0xFFBDBDBD);
        l.setTextSize(17);
        row.addView(l);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextColor(0xFF8C8C8C);
        d.setTextSize(13);
        d.setPadding(0, Util.dp(this, 4), 0, 0);
        row.addView(d);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, Util.dp(this, 6), 0, 0);
        row.setLayoutParams(lp);
        modeBox.addView(row);
    }

    private void applyFocus(View v) {
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean hasFocus) {
                if (hasFocus) view.bringToFront();
                if (view.getBackground() instanceof GradientDrawable) {
                    GradientDrawable g = (GradientDrawable) view.getBackground();
                    g.setStroke(hasFocus ? Util.dp(view.getContext(), 3) : 0, Color.WHITE);
                }
                view.setScaleX(hasFocus ? 1.03f : 1f);
                view.setScaleY(hasFocus ? 1.03f : 1f);
            }
        });
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) { finish(); return true; }
        return super.onKeyDown(keyCode, event);
    }
}