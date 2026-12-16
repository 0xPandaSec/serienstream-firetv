package de.serienstream.firetv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * FokusfaehigeNetflix-Karte: Backdrop-Bild oder Farbverlauf mit Titel,
 * optionalFortschrittsbalken + Badge. Fokus = Scale + weisser Rahmen.
 */
public class CardTile extends LinearLayout {

    private final FrameLayout frame;
    private final ImageView img;
    private final TextView gradientTitle;
    private final View progress;
    private final TextView badge;
    private final GradientDrawable stroke;
    private float scale = 1f;

    public static final int CARD_W_DP = 236;
    public static final int CARD_H_DP = 133;

    public CardTile(Context c, final Catalog.Item item, String sub, int progressPct) {
        super(c);
        setOrientation(VERTICAL);
        setFocusable(true);
        setClickable(true);

        frame = new FrameLayout(c);
        LayoutParams flp = new LayoutParams(dp(c, CARD_W_DP), dp(c, CARD_H_DP));
        flp.bottomMargin = dp(c, 2);
        frame.setLayoutParams(flp);

        Bitmap bmp = null;
        Catalog cat = Catalog.get(c);
        if (item.hasImg()) bmp = cat.backdrop(c, item);

        if (bmp != null) {
            img = new ImageView(c);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setImageBitmap(bmp);
            img.setContentDescription(item.title);
            frame.addView(img, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            gradientTitle = null;
        } else {
            img = null;
            gradientTitle = new TextView(c);
            gradientTitle.setText(item.title);
            gradientTitle.setTextColor(0xE6FFFFFF);
            gradientTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            gradientTitle.setTypeface(null, android.graphics.Typeface.BOLD);
            gradientTitle.setGravity(Gravity.CENTER);
            gradientTitle.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
            gradientTitle.setBackground(gradientFor(item.title));
            frame.addView(gradientTitle, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }

        // dunkler Scrim unten + Titel
        View scrim = new View(c);
        scrim.setBackground(scrimDrawable());
        frame.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(c, 34), Gravity.BOTTOM));
        TextView label = new TextView(c);
        label.setText(item.title);
        label.setTextColor(0xFFFFFFFF);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setPadding(dp(c, 8), 0, dp(c, 8), dp(c, 6));
        label.setGravity(Gravity.BOTTOM);
        frame.addView(label, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(c, 34), Gravity.BOTTOM));

        if (sub != null && !sub.isEmpty()) {
            badge = new TextView(c);
            badge.setText(sub);
            badge.setTextColor(0xEEEEEEEE);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            badge.setBackgroundColor(0xB0000000);
            badge.setPadding(dp(c, 6), dp(c, 2), dp(c, 6), dp(c, 2));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            blp.gravity = Gravity.TOP | Gravity.START;
            blp.setMargins(dp(c, 6), dp(c, 6), 0, 0);
            frame.addView(badge, blp);
        } else badge = null;

        if (progressPct > 0) {
            progress = new View(c);
            progress.setBackgroundColor(0xE50914);
            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                    Math.max(dp(c, 8), (int) (dp(c, CARD_W_DP - 16) * progressPct / 100f)), dp(c, 4));
            plp.gravity = Gravity.BOTTOM;
            plp.setMargins(dp(c, 8), 0, 0, dp(c, 6));
            frame.addView(progress, plp);
        } else progress = null;

        addView(frame);

        // Fokus-Rahmen (unsichtbar bis Fokus)
        stroke = new GradientDrawable();
        stroke.setCornerRadius(dp(c, 8));
        stroke.setColor(0x00000000);
        stroke.setStroke(0, 0xFFFFFF);
        frame.setForeground(stroke);
        frame.setForegroundGravity(Gravity.FILL);

        setOnFocusChangeListener(new OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                applyFocus(hasFocus);
            }
        });
        applyFocus(false);
    }

    public void applyFocus(boolean focused) {
        float target = focused ? 1.09f : 1f;
        setScaleX(target);
        setScaleY(target);
        stroke.setStroke(focused ? dp(getContext(), 3) : 0, 0xFFFFFF);
        // Z-Order statt bringToFront(): Das Umhaengen der Children hat die
        // Fokus-Traversierung durcheinandergebracht (Kacheln "hebelten" fest).
        setTranslationZ(focused ? 20f : 0f);
        invalidate();
    }

    public static GradientDrawable gradientFor(String title) {
        int h = Util.hash(title) % 360;
        int c1 = android.graphics.Color.HSVToColor(new float[]{h, 0.42f, 0.30f});
        int c2 = android.graphics.Color.HSVToColor(new float[]{(h + 45) % 360, 0.50f, 0.16f});
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        g.setCornerRadius(dpScale());
        return g;
    }

    private static int dpScale() { return 8 * 2; }

    private static GradientDrawable scrimDrawable() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, 0xCC000000});
        return g;
    }

    private static int dp(Context c, int v) { return Util.dp(c, v); }
}