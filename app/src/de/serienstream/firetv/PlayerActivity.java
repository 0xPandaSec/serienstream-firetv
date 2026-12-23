package de.serienstream.firetv;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.hls.HlsMediaSource;

import java.util.List;
import java.util.Locale;

/**
 * Vollbild-Player (v2.0): Das versteckte Resolver-WebView loest die Episode
 * zur HLS-URL auf (Resolver.java); ExoPlayer (Media3, nativ + Hardware-Decoder)
 * spielt das fMP4-HLS mit demuxter Audio-Spur — inkl. Fortsetzen, Mediakeys,
 * Auto-Advance und Netflix-Look-Overlays.
 */
public class PlayerActivity extends Activity {

    public static final String TAG = "SerienStream";

    private SharedPreferences prefs;
    private String slug, title;
    private int season = 1, ep = 1;
    private float startFrac = 0;

    private SurfaceView surfaceView;
    private boolean surfaceReady = false;
    private WebView resolverWeb;   // 1x1dp, nur noch Resolve
    private FrameLayout root;

    private FrameLayout prepareOverlay;
    private TextView prepareText;
    private FrameLayout controlsOverlay;
    private SeekBar seekBar;
    private TextView timeLabel, topInfo;
    private Button btnPlay, btnBack10, btnFwd10, btnNext, btnSubs;
    private TextView skipIntro;
    private FrameLayout countdownOverlay;
    private TextView countdownText;
    private FrameLayout errorOverlay;
    private TextView errorText;
    private TextView bufferingBadge;

    // Playback-Status
    private ExoPlayer player;
    private boolean playerReady = false;
    private boolean playing = false;
    private boolean userPaused = false;
    private boolean seenMarkedThisEp = false;
    private long durationMs = 0;

    private AudioManager audioManager;
    private AudioManager.OnAudioFocusChangeListener focusListener;
    private long lastPosLog = 0;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable hideControlsRunnable = new Runnable() {
        @Override public void run() {
            if (playing && !controlsHasFocus()) hideControls();
        }
    };
    private final Runnable progressRunnable = new Runnable() {
        @Override public void run() {
            if (player != null && playerReady) {
                long pos = player.getCurrentPosition();
                durationMs = player.getDuration();
                if (!seekBar.isPressed()) {
                    seekBar.setProgress(durationMs > 0 ? (int) (pos * 1000 / durationMs) : 0);
                }
                timeLabel.setText(Util.fmtDur(pos / 1000) + " / " + Util.fmtDur(durationMs / 1000));
                updateSkipIntro(pos);
                if (!seenMarkedThisEp && durationMs > 0 && pos > durationMs * 0.9) {
                    seenMarkedThisEp = true;
                    try { Account.get(PlayerActivity.this).markSeen(slug, season, ep); }
                    catch (Throwable ignored) { }
                }
                long now = SystemClock.uptimeMillis();
                if (now - lastPosLog > 10_000) {
                    lastPosLog = now;
                    Log.i(TAG, "Player: pos=" + (pos / 1000) + "s dur=" + (durationMs / 1000) + "s playing=" + playing);
                }
            }
            ui.postDelayed(this, 500);
        }
    };
    private final Runnable saveRunnable = new Runnable() {
        @Override public void run() {
            savePosition();
            ui.postDelayed(this, 5000);
        }
    };

    private long ffPressTime = 0;
    private long ffLastSpeedStep = 0;
    private int ffSpeedIdx = 0;
    private int countdownValue = 5;

    // ------------------------------------------------------------- Lifecycle

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("serienstream-native", MODE_PRIVATE);
        Intent x = getIntent();
        slug = x.getStringExtra("slug");
        title = x.getStringExtra("title");
        if (title == null) title = slug;
        season = Math.max(1, x.getIntExtra("season", 1));
        ep = Math.max(1, x.getIntExtra("ep", 1));
        startFrac = Math.max(0, Math.min(1, x.getFloatExtra("startFrac", 0)));

        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        focusListener = new AudioManager.OnAudioFocusChangeListener() {
            @Override public void onAudioFocusChange(int focusChange) {
                Log.i(TAG, "Player: AudioFocus-Change " + focusChange
                        + " (0=NONE 1=LOSS 2=LOSS_TRANSIENT 3=GAIN)");
                if (focusChange == AudioManager.AUDIOFOCUS_LOSS && player != null && player.isPlaying()) {
                    player.setPlayWhenReady(false);
                    userPaused = true;
                }
            }
        };

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        buildUi();
        startResolve();
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        // Video-Surface (ExoPlayer rendert hier)
        surfaceView = new SurfaceView(this);
        SurfaceHolder holder = surfaceView.getHolder();
        holder.addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) {
                surfaceReady = true;
                if (player != null) {
                    try { player.setVideoSurfaceView(surfaceView); } catch (Throwable ignored) { }
                }
            }
            @Override public void surfaceChanged(SurfaceHolder h, int format, int width, int height) { }
            @Override public void surfaceDestroyed(SurfaceHolder h) {
                surfaceReady = false;
            }
        });
        root.addView(surfaceView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Resolver-WebView: fullscreen von Anfang an (Prepare-Overlay deckt es ab;
        // im Turnstile-Phase wird das Overlay ausgeblendet — Seite muss korrekt
        // im Vollbild laid-out sein, sonst stimmen Tap-Koordinaten nicht).
        resolverWeb = new WebView(this);
        Resolver.configure(resolverWeb);
        root.addView(resolverWeb, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        buildPrepareOverlay();
        buildControls();
        buildSkipIntro();
        buildCountdown();
        buildErrorOverlay();
        buildBufferingBadge();

        setContentView(root);
    }

    private void buildBufferingBadge() {
        bufferingBadge = new TextView(this);
        bufferingBadge.setText("⏛  Puffert…");
        bufferingBadge.setTextColor(0xFFFFFFFF);
        bufferingBadge.setTextSize(14);
        bufferingBadge.setBackgroundColor(0xB0000000);
        bufferingBadge.setPadding(Util.dp(this, 14), Util.dp(this, 6), Util.dp(this, 14), Util.dp(this, 6));
        bufferingBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.topMargin = Util.dp(this, 60);
        root.addView(bufferingBadge, lp);
    }

    private TextView prepareSub;

    private void buildPrepareOverlay() {
        prepareOverlay = new FrameLayout(this);
        prepareOverlay.setBackgroundColor(0xFF101014);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        box.setLayoutParams(blp);

        TextView panda = new TextView(this);
        panda.setText("🐼");
        panda.setTextSize(52);
        panda.setGravity(Gravity.CENTER);
        box.addView(panda);

        prepareText = new TextView(this);
        prepareText.setText("WIRD VORBEREITET…");
        prepareText.setTextColor(Color.WHITE);
        prepareText.setTextSize(24);
        prepareText.setGravity(Gravity.CENTER);
        prepareText.setPadding(0, Util.dp(this, 14), 0, 0);
        box.addView(prepareText);

        TextView sub = new TextView(this);
        sub.setId(42);
        sub.setText("");
        sub.setTextColor(0xFFB3B3B3);
        sub.setTextSize(15);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(Util.dp(this, 40), Util.dp(this, 8), Util.dp(this, 40), 0);
        box.addView(sub);
        prepareSub = sub;

        TextView hint = new TextView(this);
        hint.setText("Resolve über serienstream.to → voe → Player\n(erster Start dauert ~10–25 s, danach cached)");
        hint.setTextColor(0xFF777777);
        hint.setTextSize(13);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(Util.dp(this, 40), Util.dp(this, 22), Util.dp(this, 40), 0);
        box.addView(hint);

        prepareOverlay.addView(box);
        root.addView(prepareOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildControls() {
        controlsOverlay = new FrameLayout(this);
        controlsOverlay.setVisibility(View.GONE);

        // obere Info-Leiste
        topInfo = new TextView(this);
        topInfo.setTextColor(0xFFFFFFFF);
        topInfo.setTextSize(18);
        topInfo.setShadowLayer(6, 0, 2, 0xAA000000);
        topInfo.setPadding(Util.dp(this, 24), Util.dp(this, 16), 0, 0);
        FrameLayout.LayoutParams tip = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tip.gravity = Gravity.TOP | Gravity.START;
        controlsOverlay.addView(topInfo, tip);

        // untere Leiste
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(0xB0000000);
        bottom.setPadding(Util.dp(this, 32), Util.dp(this, 10), Util.dp(this, 32), Util.dp(this, 14));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.BOTTOM;
        controlsOverlay.addView(bottom, blp);

        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        timeLabel = new TextView(this);
        timeLabel.setTextColor(0xFFDDDDDD);
        timeLabel.setTextSize(13);
        timeLabel.setText("0:00 / 0:00");
        timeLabel.setPadding(0, 0, Util.dp(this, 12), 0);
        timeRow.addView(timeLabel);
        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setFocusable(true);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && durationMs > 0) {
                    long target = durationMs * progress / 1000;
                    timeLabel.setText(Util.fmtDur(target / 1000) + " / " + Util.fmtDur(durationMs / 1000));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                if (durationMs > 0 && playerReady) {
                    seekTo(durationMs * sb.getProgress() / 1000);
                }
            }
        });
        timeRow.addView(seekBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bottom.addView(timeRow);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        btnRow.setPadding(0, Util.dp(this, 8), 0, 0);

        btnBack10 = controlButton(this, "⟲ 10s");
        btnBack10.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { seekBy(-10000); }
        });
        btnRow.addView(btnBack10);

        btnPlay = controlButton(this, "▶");
        btnPlay.setTextSize(22);
        btnPlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { togglePlay(); }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.setMargins(Util.dp(this, 18), 0, Util.dp(this, 18), 0);
        btnPlay.setLayoutParams(plp);
        btnRow.addView(btnPlay);

        btnFwd10 = controlButton(this, "10s ⟳");
        btnFwd10.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { seekBy(10000); }
        });
        btnRow.addView(btnFwd10);

        btnSubs = controlButton(this, "CC");
        btnSubs.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Util.toast(PlayerActivity.this, "Untertitel: im nativen Player nicht verfuegbar");
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(Util.dp(this, 18), 0, 0, 0);
        btnSubs.setLayoutParams(slp);
        btnRow.addView(btnSubs);

        View spacer = new View(this);
        btnRow.addView(spacer, new LinearLayout.LayoutParams(0, 0, 1f));

        btnNext = controlButton(this, "⏭ Nächste Folge");
        btnNext.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { playNext(); }
        });
        btnRow.addView(btnNext);

        bottom.addView(btnRow);
        root.addView(controlsOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private Button controlButton(Activity a, String text) {
        Button b = new Button(a);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        b.setBackgroundColor(0x00000000);
        b.setPadding(Util.dp(a, 14), Util.dp(a, 8), Util.dp(a, 14), Util.dp(a, 8));
        b.setFocusable(true);
        applyTvFocus(b);
        return b;
    }

    private void buildSkipIntro() {
        skipIntro = new TextView(this);
        skipIntro.setText("Intro überspringen ⏭");
        skipIntro.setTextColor(0xFF111111);
        skipIntro.setBackgroundColor(0xFFF5F5F5);
        skipIntro.setTextSize(15);
        skipIntro.setPadding(Util.dp(this, 20), Util.dp(this, 10), Util.dp(this, 20), Util.dp(this, 10));
        skipIntro.setVisibility(View.GONE);
        skipIntro.setFocusable(true);
        skipIntro.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                seekTo(300_000);
                skipIntro.setVisibility(View.GONE);
                Util.toast(PlayerActivity.this, "Intro übersprungen ⏭");
            }
        });
        applyTvFocus(skipIntro);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.END | Gravity.BOTTOM;
        lp.setMargins(0, 0, Util.dp(this, 40), Util.dp(this, 130));
        root.addView(skipIntro, lp);
    }

    private void buildCountdown() {
        countdownOverlay = new FrameLayout(this);
        countdownOverlay.setBackgroundColor(0xD0000000);
        countdownOverlay.setVisibility(View.GONE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFF1F1F1F);
        box.setPadding(Util.dp(this, 26), Util.dp(this, 20), Util.dp(this, 26), Util.dp(this, 20));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                Util.dp(this, 420), ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.END | Gravity.BOTTOM;
        blp.setMargins(0, 0, Util.dp(this, 60), Util.dp(this, 140));
        countdownOverlay.addView(box, blp);

        countdownText = new TextView(this);
        countdownText.setTextColor(Color.WHITE);
        countdownText.setTextSize(18);
        box.addView(countdownText);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Util.dp(this, 14), 0, 0);

        Button now = new Button(this);
        now.setText("▶ Jetzt abspielen");
        now.setAllCaps(false);
        now.setTextColor(Color.WHITE);
        now.setBackgroundColor(0xFFE50914);
        now.setFocusable(true);
        now.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                cancelCountdown(); // beendet bei letzter Folge schon die Activity
                if (hasNextEpisode()) playNext();
            }
        });
        applyTvFocus(now);
        row.addView(now);

        Button cancel = new Button(this);
        cancel.setText("Abbrechen");
        cancel.setAllCaps(false);
        cancel.setTextColor(Color.WHITE);
        cancel.setBackgroundColor(0xFF6D6D6E);
        cancel.setFocusable(true);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cancelCountdown(); }
        });
        row.addView(cancel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(row);

        root.addView(countdownOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildErrorOverlay() {
        errorOverlay = new FrameLayout(this);
        errorOverlay.setBackgroundColor(0xF0101014);
        errorOverlay.setVisibility(View.GONE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        errorText = new TextView(this);
        errorText.setTextColor(Color.WHITE);
        errorText.setTextSize(17);
        errorText.setGravity(Gravity.CENTER);
        errorText.setPadding(Util.dp(this, 40), 0, Util.dp(this, 40), Util.dp(this, 20));
        box.addView(errorText);

        Button retry = new Button(this);
        retry.setText("Nochmal versuchen");
        retry.setAllCaps(false);
        retry.setTextColor(Color.WHITE);
        retry.setBackgroundColor(0xFFE50914);
        retry.setFocusable(true);
        retry.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                errorOverlay.setVisibility(View.GONE);
                startResolve();
            }
        });
        applyTvFocus(retry);
        box.addView(retry);

        Button webMode = new Button(this);
        webMode.setText("Im Web-Modus oeffnen");
        webMode.setAllCaps(false);
        webMode.setTextColor(Color.WHITE);
        webMode.setBackgroundColor(0xFF3949AB);
        webMode.setFocusable(true);
        webMode.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // Sicherheitscheck-Block: Seite im vollwertigen Browser-Modus
                // zeigen — dort laesst sich das Häkchen mit der Fernbedienung
                // lösen, danach läuft der Site-Player mit our Ad-Blocking.
                Intent i = new Intent(PlayerActivity.this, MainActivity.class);
                i.putExtra("startUrl", "https://serienstream.to/serie/" + slug
                        + "/staffel-" + season + "/episode-" + ep);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                finish();
            }
        });
        applyTvFocus(webMode);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.setMargins(0, Util.dp(this, 10), 0, 0);
        webMode.setLayoutParams(wlp);
        box.addView(webMode);

        errorOverlay.addView(box);
        root.addView(errorOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // ------------------------------------------------------------- Resolve + ExoPlayer

    private void startResolve() {
        playerReady = false;
        playing = false;
        userPaused = false;
        seenMarkedThisEp = false;
        durationMs = 0;
        releasePlayer();
        ui.removeCallbacks(progressRunnable);
        ui.removeCallbacks(saveRunnable);
        ui.removeCallbacks(countdownRunnable);
        prepareOverlay.setVisibility(View.VISIBLE);
        controlsOverlay.setVisibility(View.GONE);
        errorOverlay.setVisibility(View.GONE);
        countdownOverlay.setVisibility(View.GONE);
        skipIntro.setVisibility(View.GONE);
        bufferingBadge.setVisibility(View.GONE);
        // WebView wieder sichtbar (letzter Lauf hat es beim Start verdeckt) —
        // Turnstile-Phase braucht es, Fast-Path wird vom Overlay abgedeckt.
        try { resolverWeb.setVisibility(View.VISIBLE); } catch (Throwable ignored) { }
        prepareText.setText("WIRD VORBEREITET…");
        prepareSub.setText(title + " · Staffel " + season + " · Episode " + ep
                + (startFrac > 0.01 ? " · ab " + Math.round(startFrac * 100) + " %" : ""));
        Log.i(TAG, "Player: Resolve startet");
        Resolver.resolve(this, slug, season, ep, resolverWeb, new Resolver.Callback() {
            @Override public void onResult(String m3u8) {
                if (isFinishing()) return;
                prepareOverlay.setVisibility(View.VISIBLE);
                prepareText.setText("LADE STREAM…");
                startPlayback(m3u8);
            }
            @Override public void onError(String msg) {
                if (isFinishing()) return;
                Log.w(TAG, "Player: Resolve-Fehler " + msg);
                prepareOverlay.setVisibility(View.VISIBLE);
                prepareText.setText("VORBEREITUNG FEHLGESCHLAGEN");
                showError(msg);
            }
            @Override public void onPrepare(final String msg) {
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || prepareText == null) return;
                        Log.i(TAG, "Player: " + msg);
                        prepareText.setText(msg.toUpperCase(Locale.GERMAN));
                    }
                });
            }
            @Override public void onShowSite() {
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing()) return;
                        // Sicherheitscheck-Phase: Seite (Modal + Turnstile) zeigen
                        prepareOverlay.setVisibility(View.GONE);
                    }
                });
            }
        });
    }

    /** ExoPlayer mit der resolves HLS-URL starten (fMP4 + demuxte Audio-Spur). */
    private void startPlayback(String m3u8) {
        String logUrl = m3u8.length() > 140 ? m3u8.substring(0, 140) + "…" : m3u8;
        Log.i(TAG, "Player: m3u8: " + logUrl);
        // WICHTIG: Resolver-WebView (fullscreen, zeigt zuletzt die voe-Player-Seite)
        // darf das Video-Surface nicht verdecken — ausblenden + Restload stoppen.
        try {
            resolverWeb.setVisibility(View.GONE);
            resolverWeb.stopLoading();
        } catch (Throwable ignored) { }
        releasePlayer();
        try {
            player = new ExoPlayer.Builder(this).build();
            player.addListener(playerListener);
            if (surfaceReady) player.setVideoSurfaceView(surfaceView);

            DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                    .setUserAgent(Util.UA)
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(8000)
                    .setReadTimeoutMs(15000);
            HlsMediaSource.Factory msFactory = new HlsMediaSource.Factory(http)
                    .setAllowChunklessPreparation(true);
            player.setMediaSource(msFactory.createMediaSource(MediaItem.fromUri(m3u8)));
            player.prepare();
            player.setPlayWhenReady(true);
            prepareText.setText("LADE STREAM…");
        } catch (Throwable t) {
            Log.w(TAG, "startPlayback-Fehler", t);
            prepareText.setText("VORBEREITUNG FEHLGESCHLAGEN");
            showError(String.valueOf(t.getMessage()));
        }
    }

    private final Player.Listener playerListener = new Player.Listener() {
        @Override public void onPlaybackStateChanged(int playbackState) {
            ui.post(new Runnable() {
                @Override public void run() { handlePlaybackState(playbackState); }
            });
        }
        @Override public void onIsPlayingChanged(final boolean isPlaying) {
            ui.post(new Runnable() {
                @Override public void run() {
                    if (isFinishing()) return;
                    playing = isPlaying;
                    if (btnPlay != null) btnPlay.setText(isPlaying ? "❚❚" : "▶");
                    if (isPlaying) showControls();
                }
            });
        }
        @Override public void onPlayerError(final PlaybackException error) {
            ui.post(new Runnable() {
                @Override public void run() {
                    if (isFinishing()) return;
                    Log.w(TAG, "Player: ExoPlayer-Fehler " + error.getErrorCodeName() + " / " + error.getMessage());
                    playerReady = false;
                    playing = false;
                    bufferingBadge.setVisibility(View.GONE);
                    prepareText.setText("WIEDERGABE FEHLGESCHLAGEN");
                    String detail = error.getMessage() != null ? error.getMessage() : String.valueOf(error.errorCode);
                    showError("Wiedergabe-Fehler (" + error.getErrorCodeName() + "): " + detail);
                }
            });
        }
        @Override public void onTimelineChanged(Timeline timeline, int reason) {
            ui.post(new Runnable() {
                @Override public void run() {
                    if (player != null && player.getDuration() > 0) durationMs = player.getDuration();
                }
            });
        }
    };

    private void handlePlaybackState(int state) {
        if (isFinishing() || player == null) return;
        if (state == Player.STATE_READY) {
            // Badge immer verstecken — auch wenn dazwischen einmal pufferte
            // (der alte Code tat es nur beim allerersten READY).
            bufferingBadge.setVisibility(View.GONE);
            if (!playerReady) {
                playerReady = true;
                durationMs = player.getDuration();
                // Fortsetzen: gespeicherte Position oder uebergebener Bruchteil
                long saved = prefs.getLong(posKey(), 0);
                long startPos = 0;
                boolean resumeToast = false;
                if (saved > 30_000 && (durationMs <= 0 || saved < durationMs - 30_000)) {
                    startPos = saved;
                    resumeToast = true;
                } else if (startFrac > 0.01 && durationMs > 0) {
                    startPos = (long) (durationMs * startFrac);
                }
                if (startPos > 0) {
                    player.seekTo(startPos);
                    if (resumeToast) Util.toast(this, "Fortgesetzt bei " + Util.fmtDur(startPos / 1000));
                }
                prepareOverlay.setVisibility(View.GONE);
                bufferingBadge.setVisibility(View.GONE);
                showControls();
                updateTopInfo();
                ui.removeCallbacks(progressRunnable);
                ui.postDelayed(progressRunnable, 500);
                ui.removeCallbacks(saveRunnable);
                ui.postDelayed(saveRunnable, 5000);
                try {
                    // alten Focus zuerst abgeben (Folge-Wechsel), dann neu anfordern
                    try { audioManager.abandonAudioFocus(focusListener); } catch (Throwable ignored) { }
                    int fr = audioManager.requestAudioFocus(focusListener,
                            AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
                    Log.i(TAG, "Player: requestAudioFocus -> " + fr
                            + " (GAIN=" + AudioManager.AUDIOFOCUS_GAIN + ")");
                } catch (Throwable ignored) { }
                Log.i(TAG, "Player: ExoPlayer ready, Start bei " + Util.fmtDur(startPos / 1000)
                        + " / " + Util.fmtDur(durationMs / 1000));
            }
        } else if (state == Player.STATE_BUFFERING) {
            if (playerReady) bufferingBadge.setVisibility(View.VISIBLE);
        } else if (state == Player.STATE_ENDED) {
            handleEnded();
        }
    }

    private void handleEnded() {
        Log.i(TAG, "Player: Folge zu Ende");
        playing = false;
        prefs.edit().remove(posKey()).remove(posTimeKey()).commit();
        try { Account.get(this).markSeen(slug, season, ep); } catch (Throwable ignored) { }
        ui.removeCallbacks(progressRunnable);
        ui.removeCallbacks(saveRunnable);
        bufferingBadge.setVisibility(View.GONE);
        startCountdown(!hasNextEpisode());
    }

    private boolean hasNextEpisode() {
        Catalog cat = Catalog.get(this);
        Catalog.Item it = cat.bySlug(slug);
        List<Catalog.Episode> eps = cat.episodesFor(it);
        int maxEp = 0;
        for (Catalog.Episode e : eps) maxEp = Math.max(maxEp, e.num);
        return ep < maxEp;
    }

    // ------------------------------------------------------------- Steuerung

    private void togglePlay() {
        if (player == null || !playerReady) return;
        if (player.isPlaying()) {
            player.setPlayWhenReady(false);
            userPaused = true;
            showControls();
        } else {
            userPaused = false;
            player.setPlayWhenReady(true);
            ui.postDelayed(hideControlsRunnable, 4500);
        }
    }

    private void seekTo(long posMs) {
        if (player == null || !playerReady) return;
        long max = Math.max(0, durationMs - 1500);
        long target = Math.max(0, Math.min(max, posMs));
        player.seekTo(target);
        seekBar.setProgress(durationMs > 0 ? (int) (target * 1000 / durationMs) : 0);
        timeLabel.setText(Util.fmtDur(target / 1000) + " / " + Util.fmtDur(durationMs / 1000));
    }

    private void seekBy(long deltaMs) {
        if (player == null || !playerReady) return;
        player.seekTo(Math.max(0, player.getCurrentPosition() + deltaMs));
        showControls();
    }

    private void playNext() {
        if (!hasNextEpisode()) {
            Util.toast(this, "Keine weitere Folge (" + title + " · Staffel " + season + ")");
            return;
        }
        Catalog cat = Catalog.get(this);
        Catalog.Item it = cat.bySlug(slug);
        savePosition();
        ep = ep + 1;
        startFrac = 0;
        Log.i(TAG, "Player: naechste Folge " + ep + " (" + it.title + ")");
        startResolve();
    }

    private void startCountdown(boolean lastOfSeason) {
        countdownValue = 5;
        countdownOverlay.setVisibility(View.VISIBLE);
        if (lastOfSeason) {
            // letzte Folge der Staffel: kein Auto-Advance, nur Hinweis
            Catalog cat = Catalog.get(this);
            Catalog.Item it = cat.bySlug(slug);
            countdownText.setText("Staffel abgeschlossen 🎉\n" + it.title
                    + " — Folge " + ep + "\n\nZurueck zur Staffel-Übersicht");
            return;
        }
        updateCountdownText();
        ui.postDelayed(countdownRunnable, 1000);
    }

    private final Runnable countdownRunnable = new Runnable() {
        @Override public void run() {
            if (countdownOverlay.getVisibility() != View.VISIBLE) return;
            countdownValue--;
            if (countdownValue <= 0) {
                countdownOverlay.setVisibility(View.GONE);
                playNext();
                return;
            }
            updateCountdownText();
            ui.postDelayed(this, 1000);
        }
    };

    private void updateCountdownText() {
        Catalog cat = Catalog.get(this);
        Catalog.Item it = cat.bySlug(slug);
        countdownText.setText("Nächste Folge in " + countdownValue + "…\n"
                + it.title + " — Folge " + (ep + 1));
    }

    private void cancelCountdown() {
        ui.removeCallbacks(countdownRunnable);
        countdownOverlay.setVisibility(View.GONE);
        if (!hasNextEpisode()) finish(); // letzte Folge -> zurueck zur Detailseite
    }

    private void showError(String msg) {
        errorText.setText(msg == null || msg.isEmpty() ? "Unbekannter Fehler" : msg);
        errorOverlay.setVisibility(View.VISIBLE);
    }

    private void updateSkipIntro(long posMs) {
        boolean show = playerReady && posMs > 15_000 && posMs < 300_000
                && countdownOverlay.getVisibility() != View.VISIBLE;
        if (show != (skipIntro.getVisibility() == View.VISIBLE)) {
            skipIntro.setVisibility(show ? View.VISIBLE : View.GONE);
        }
    }

    private void updateTopInfo() {
        topInfo.setText(title + "  ·  S" + String.format(Locale.US, "%02d", season)
                + " E" + String.format(Locale.US, "%02d", ep));
    }

    // ------------------------------------------------------------- Controls Visibility

    private void showControls() {
        controlsOverlay.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideControlsRunnable);
        if (playing) ui.postDelayed(hideControlsRunnable, 4500);
    }

    private void hideControls() {
        controlsOverlay.setVisibility(View.GONE);
        skipIntro.setVisibility(View.GONE);
        // Fokus aus den Controls holen — sonst bleibt RIGHT/LEFT im
        // Fokus-Modus haengen (und nicht als Vorspulen durch).
        if (controlsHasFocus()) {
            View f = getCurrentFocus();
            if (f != null) f.clearFocus();
        }
    }

    private boolean controlsHasFocus() {
        View f = getCurrentFocus();
        if (f == null) return false;
        View cur = f;
        while (cur != null) {
            if (cur == controlsOverlay) return true;
            android.view.ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
        }
        return false;
    }

    // ------------------------------------------------------------- Position speichern

    private String posKey() {
        return "pos_" + slug + "_" + season + "_" + ep;
    }

    private String posTimeKey() {
        return "posT_" + slug + "_" + season + "_" + ep;
    }

    private void savePosition() {
        try {
            if (player != null && playerReady && playing) {
                long p = player.getCurrentPosition();
                // commit (nicht apply): Position muss ueberleben, auch wenn der
                // Prozess kurz danach gestoestet wird (force-stop / Task-Kill).
                prefs.edit()
                        .putLong(posKey(), p)
                        .putLong(posTimeKey(), System.currentTimeMillis())
                        .commit();
                Log.i(TAG, "Player: Position gespeichert " + posKey() + "=" + (p / 1000) + "s");
            } else {
                Log.i(TAG, "Player: savePosition uebersprungen (ready=" + playerReady
                        + " playing=" + playing + ")");
            }
        } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------- Medien-Tasten
    // dispatchKeyEvent (vor der View-Hierarchie!) — die Activity behaelt die Keys.

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int kc = event.getKeyCode();
        if (kc == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || kc == KeyEvent.KEYCODE_MEDIA_REWIND) {
            return handleFfKey(kc, event);
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            switch (kc) {
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_MEDIA_PLAY:
                case KeyEvent.KEYCODE_MEDIA_PAUSE:
                case KeyEvent.KEYCODE_HEADSETHOOK:
                    togglePlay();
                    return true;
                case KeyEvent.KEYCODE_MEDIA_STOP:
                    if (playerReady && playing) togglePlay();
                    return true;
                case KeyEvent.KEYCODE_MEDIA_NEXT:
                    playNext();
                    return true;
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    /** ⏩/⏪: Tap = ±10 s, Halten = Geschwindigkeit stufenweise (2/4/8/16x
     *  bzw. reverse). Halten springt nicht mehr zur naechsten Folge — das
     *  fruehere 700-ms-Langpress hat beim normalen Vorspulen gestört.
     *  Folge-Wechsel: ⏭-Knopf in den Controls oder MEDIA_NEXT-Taste. */
    private boolean handleFfKey(int kc, KeyEvent event) {
        boolean fwd = kc == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
        int action = event.getAction();
        long now = SystemClock.uptimeMillis();
        if (action == KeyEvent.ACTION_UP) {
            setSpeed(1f);
            ffSpeedIdx = 0;
            ffPressTime = 0;
            return true;
        }
        if (action != KeyEvent.ACTION_DOWN) return true;
        if (event.getRepeatCount() == 0) {
            ffPressTime = now;
            ffLastSpeedStep = 0;
            ffSpeedIdx = 0;
            setSpeed(1f);
            seekBy(fwd ? 10_000 : -10_000);
            return true;
        }
        // Halten: alle ~700 ms eine Stufe schneller
        if (now - ffPressTime > 450 && now - ffLastSpeedStep > 700) {
            ffLastSpeedStep = now;
            int cap = fwd ? 4 : 3;
            if (ffSpeedIdx < cap) {
                ffSpeedIdx++;
                if (fwd) setSpeed(ffSpeedIdx == 1 ? 2f : ffSpeedIdx == 2 ? 4f : ffSpeedIdx == 3 ? 8f : 16f);
                else setSpeed(ffSpeedIdx == 1 ? -2f : ffSpeedIdx == 2 ? -4f : -8f);
            }
        }
        return true;
    }

    private void setSpeed(float s) {
        try { if (player != null && playerReady) player.setPlaybackSpeed(s); } catch (Throwable ignored) { }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BACK:
                savePosition();
                finish();
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                // Vorspulen, solange die Controls nicht den Fokus haben
                if (!controlsHasFocus()) { seekBy(10_000); showControls(); return true; }
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                // Zurueckspulen (wie oben)
                if (!controlsHasFocus()) { seekBy(-10_000); showControls(); return true; }
                break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_UP:
                // Controls zeigen und Fokus hineinlegen (damit sie bedienbar sind)
                if (!controlsHasFocus()) {
                    showControls();
                    if (btnPlay != null) btnPlay.requestFocus();
                }
                break;
            default:
                break;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ------------------------------------------------------------- Utils / Lifecycle

    private void applyTvFocus(View v) {
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean hasFocus) {
                if (hasFocus) view.bringToFront();
                GradientDrawable g = (GradientDrawable) ((view instanceof Button)
                        ? ((Button) view).getBackground() : null);
                if (g != null) {
                    g.setStroke(hasFocus ? Util.dp(view.getContext(), 3) : 0, Color.WHITE);
                }
                view.setScaleX(hasFocus ? 1.06f : 1f);
                view.setScaleY(hasFocus ? 1.06f : 1f);
            }
        });
    }

    @Override protected void onPause() {
        super.onPause();
        savePosition();
        try {
            if (player != null && player.isPlaying()) {
                player.setPlayWhenReady(false);
                playing = false;
                if (btnPlay != null) btnPlay.setText("▶");
            }
        } catch (Throwable ignored) { }
        try { resolverWeb.onPause(); } catch (Throwable ignored) { }
        ui.removeCallbacks(progressRunnable);
        ui.removeCallbacks(saveRunnable);
    }

    @Override protected void onResume() {
        super.onResume();
        try { resolverWeb.onResume(); } catch (Throwable ignored) { }
        if (playerReady && !userPaused && !playing && countdownOverlay.getVisibility() != View.VISIBLE) {
            // nach Zurueck aus dem Menue: automatisch weiter
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    if (player != null && playerReady && !userPaused) {
                        player.setPlayWhenReady(true);
                        ui.postDelayed(progressRunnable, 500);
                        ui.postDelayed(saveRunnable, 5000);
                    }
                }
            }, 400);
        }
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        savePosition();
        releasePlayer();
        try {
            audioManager.abandonAudioFocus(focusListener);
        } catch (Throwable ignored) { }
        try { resolverWeb.destroy(); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    private void releasePlayer() {
        try {
            if (player != null) {
                player.removeListener(playerListener);
                player.release();
            }
        } catch (Throwable ignored) { }
        player = null;
        playerReady = false;
    }
}
