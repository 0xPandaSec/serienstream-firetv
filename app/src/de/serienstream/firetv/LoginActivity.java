package de.serienstream.firetv;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Konto-Anmeldung (v16): E-Mail + Passwort fuer serienstream.to.
 * Handoff vom PC:  --es email X --es pass Y --es auto 1  (tools/tv-login.ps1)
 * Damit laufen Wunschliste + gesehene-Episoden-Sync (PC <-> TV).
 */
public class LoginActivity extends Activity {

    private static final String TAG = "SerienStream";

    private TextView status;
    private EditText emailField;
    private EditText passField;
    private Button loginBtn;
    private Button logoutBtn;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final Account acc = Account.get(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF141414);
        root.setPadding(Util.dp(this, 60), Util.dp(this, 40), Util.dp(this, 60), Util.dp(this, 20));
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("🐼  Konto — SerienStream");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(24);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, 0, 0, Util.dp(this, 8));
        root.addView(title);

        status = new TextView(this);
        status.setTextColor(0xFFB3B3B3);
        status.setTextSize(15);
        status.setPadding(0, 0, 0, Util.dp(this, 20));
        root.addView(status);

        emailField = field("E-Mail-Adresse", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        root.addView(emailField);
        passField = field("Passwort", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        root.addView(passField);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, Util.dp(this, 14), 0, 0);
        loginBtn = button("Anmelden", 0xFFE50914);
        loginBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doLogin(); }
        });
        row.addView(loginBtn);
        logoutBtn = button("Abmelden", 0xFF6D6D6E);
        logoutBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                acc.logout();
                Util.toast(LoginActivity.this, "Abgemeldet");
                render();
            }
        });
        row.addView(logoutBtn);
        root.addView(row);

        TextView hint = new TextView(this);
        hint.setText("Handoff vom PC:  tools\\tv-login.ps1\n"
                + "(Credentials in tools\\credentials.local.txt — Zeile 1 E-Mail, Zeile 2 Passwort)\n"
                + "Sync: gesehene Episoden + Wunschliste laufen zwischen PC und TV.");
        hint.setTextColor(0xFF777777);
        hint.setTextSize(13);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, Util.dp(this, 24), 0, 0);
        root.addView(hint);

        setContentView(root);
        render();

        // Handoff-Extras (adb): automatisch anmelden
        String em = getIntent().getStringExtra("email");
        String pw = getIntent().getStringExtra("pass");
        String auto = getIntent().getStringExtra("auto");
        if (em != null && !em.isEmpty() && pw != null && !pw.isEmpty()) {
            emailField.setText(em);
            passField.setText(pw);
            if ("1".equals(auto)) loginBtn.post(new Runnable() {
                @Override public void run() { loginBtn.performClick(); }
            });
        }
    }

    private EditText field(String hint, int inputType) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(inputType);
        e.setSingleLine(true);
        e.setTextColor(0xFFFFFFFF);
        e.setHintTextColor(0xFF777777);
        e.setTextSize(16);
        e.setPadding(Util.dp(this, 16), Util.dp(this, 10), Util.dp(this, 16), Util.dp(this, 10));
        e.setBackgroundColor(0xFF232323);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Util.dp(this, 560), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, Util.dp(this, 6), 0, 0);
        e.setLayoutParams(lp);
        return e;
    }

    private Button button(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(0xFFFFFFFF);
        b.setTextSize(16);
        b.setBackgroundColor(color);
        b.setFocusable(true);
        b.setClickable(true);
        b.setPadding(Util.dp(this, 26), Util.dp(this, 10), Util.dp(this, 26), Util.dp(this, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Util.dp(this, 8), 0, Util.dp(this, 8), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void render() {
        final Account acc = Account.get(this);
        if (acc.isLoggedIn()) {
            status.setText("Angemeldet als " + acc.email()
                    + " — Sync aktiv (gesehene Episoden + Wunschliste).");
            emailField.setVisibility(View.GONE);
            passField.setVisibility(View.GONE);
            loginBtn.setVisibility(View.GONE);
            logoutBtn.setVisibility(View.VISIBLE);
        } else {
            status.setText("Nicht angemeldet. Anmeldung synchronisiert die gesehenen "
                    + "Episoden vom PC und die Wunschliste.");
            emailField.setVisibility(View.VISIBLE);
            passField.setVisibility(View.VISIBLE);
            loginBtn.setVisibility(View.VISIBLE);
            logoutBtn.setVisibility(View.GONE);
        }
    }

    private void doLogin() {
        String em = emailField.getText().toString().trim();
        String pw = passField.getText().toString();
        if (em.isEmpty() || pw.isEmpty()) {
            Util.toast(this, "E-Mail und Passwort eingeben");
            return;
        }
        status.setText("Anmeldung laeuft…");
        loginBtn.setEnabled(false);
        Account.get(this).login(em, pw, new Account.Callback() {
            @Override public void onResult(boolean ok, String msg) {
                loginBtn.setEnabled(true);
                if (isFinishing()) return;
                if (ok) {
                    Util.toast(LoginActivity.this, msg);
                    finish();
                } else {
                    status.setText(msg + " — bitte prüfen.");
                }
            }
        });
    }
}
