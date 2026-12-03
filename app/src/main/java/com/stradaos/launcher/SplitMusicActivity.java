package com.stradaos.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Tela de Música em alto contraste e fonte gigante para uso em Tela Dividida (Android 7–9+)
 * ao lado do Waze ou outro navegador, controlando automaticamente o player ativo
 * (MP3 Local, Spotify, Amazon Music, YouTube Music ou Bluetooth).
 */
public class SplitMusicActivity extends Activity {

    private static final int BG = 0xFF0A0D12;
    private static final int CARD = 0xFF151A23;
    private static final int BTN = 0xFF222A38;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int SOFT = 0xFFD0D8E4;
    private static final int MUTED = 0xFF8C97A8;

    private final Handler h = new Handler(Looper.getMainLooper());
    private NowPlaying nowPlaying;
    private MediaWatcher mediaWatcher;

    private TextView clockTv, sourceTv, titleTv, artistTv, timeTv, playBtn, hintTv;
    private ImageView artIv;
    private ProgressBar progressBar;

    private String curOrigin;
    private String curSource;
    private String curTitle;
    private String curArtist;
    private Bitmap curArt;
    private boolean isPlaying;
    private long durMs = -1;
    private long posBaseMs = 0;
    private long posBaseAt = 0;
    private int accent = 0xFFFE3211;
    private float S = 1f;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            updateClock();
            updateProgress();
            h.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences prefs = getSharedPreferences("launcher", MODE_PRIVATE);
        I18n.init(this, prefs);
        accent = Main.RED != 0 ? Main.RED : 0xFFFE3211;

        DisplayMetrics dm = getResources().getDisplayMetrics();
        float minDim = Math.min(dm.widthPixels, dm.heightPixels);
        S = Math.max(0.75f, Math.min(1.45f, minDim / 480f));

        buildUi();
        bindMediaSources();

        // Se já entrou em tela dividida, abre o Waze/navegador automaticamente na outra metade
        if (getIntent().getBooleanExtra("launch_nav", false)) {
            h.postDelayed(new Runnable() {
                @Override public void run() { launchNavAdjacent(false); }
            }, 350);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        NightDimmer.applyWindow(this);
        updateHint();
        updateClock();
        h.removeCallbacks(ticker);
        h.post(ticker);
        if (LocalMusic.hasTrack()) {
            LocalMusic.setListener(this, localListener);
        }
    }

    @Override protected void onPause() {
        h.removeCallbacks(ticker);
        super.onPause();
    }

    @Override protected void onDestroy() {
        h.removeCallbacks(ticker);
        try { if (nowPlaying != null) nowPlaying.stop(); } catch (Throwable ignored) { }
        try { if (mediaWatcher != null) mediaWatcher.stop(); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    @Override public void onMultiWindowModeChanged(boolean isInMultiWindowMode) {
        super.onMultiWindowModeChanged(isInMultiWindowMode);
        updateHint();
        if (isInMultiWindowMode) {
            h.postDelayed(new Runnable() {
                @Override public void run() { launchNavAdjacent(false); }
            }, 300);
        }
    }

    private final NowPlaying.Listener localListener = new NowPlaying.Listener() {
        @Override public void onTrack(final NowPlaying.Track t) {
            h.post(new Runnable() { @Override public void run() { applyTrack(t); } });
        }
    };

    private void bindMediaSources() {
        LocalMusic.setListener(this, localListener);
        nowPlaying = new NowPlaying(this, new NowPlaying.Listener() {
            @Override public void onTrack(final NowPlaying.Track t) {
                h.post(new Runnable() { @Override public void run() { applyTrack(t); } });
            }
        });
        try { nowPlaying.start(); } catch (Throwable ignored) { }

        if (Build.VERSION.SDK_INT >= 21) {
            try {
                mediaWatcher = new MediaWatcher(this, new NowPlaying.Listener() {
                    @Override public void onTrack(final NowPlaying.Track t) {
                        h.post(new Runnable() { @Override public void run() { applyTrack(t); } });
                    }
                });
                mediaWatcher.start();
            } catch (Throwable ignored) {
                mediaWatcher = null;
            }
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(px(16), px(14), px(16), px(14));

        // ── Topo: Relógio grande + Badge da fonte + Botão Home ──
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        clockTv = tv("00:00", 30, TEXT, true);
        top.addView(clockTv, new LinearLayout.LayoutParams(-2, -2));

        sourceTv = tv("MP3", 15, Color.WHITE, true);
        sourceTv.setPadding(px(12), px(5), px(12), px(5));
        sourceTv.setBackground(pill(accent, 14));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.leftMargin = px(12);
        top.addView(sourceTv, slp);

        View spacer = new View(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));

        TextView homeBtn = tv("⌂", 24, TEXT, true);
        homeBtn.setGravity(Gravity.CENTER);
        homeBtn.setBackground(pill(BTN, 14));
        homeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(SplitMusicActivity.this, Main.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            }
        });
        top.addView(homeBtn, new LinearLayout.LayoutParams(px(50), px(44)));
        root.addView(top, new LinearLayout.LayoutParams(-1, -2));

        // ── Centro: Card de Música em alto contraste e fonte gigante ──
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setBackground(pill(CARD, 22));
        card.setPadding(px(18), px(16), px(18), px(16));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, 0, 1);
        clp.topMargin = px(12);
        clp.bottomMargin = px(12);

        artIv = new ImageView(this);
        artIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artIv.setBackground(pill(BTN, 18));
        artIv.setVisibility(View.GONE);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(px(96), px(96));
        alp.bottomMargin = px(12);
        card.addView(artIv, alp);

        titleTv = tv(I18n.t("Toque para escolher música"), 28, TEXT, true);
        titleTv.setGravity(Gravity.CENTER);
        titleTv.setMaxLines(2);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(titleTv, new LinearLayout.LayoutParams(-1, -2));

        artistTv = tv(I18n.t("MP3 · Spotify · Amazon Music"), 20, SOFT, false);
        artistTv.setGravity(Gravity.CENTER);
        artistTv.setMaxLines(1);
        artistTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams arlp = new LinearLayout.LayoutParams(-1, -2);
        arlp.topMargin = px(6);
        card.addView(artistTv, arlp);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        progressBar.setProgress(0);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, px(8));
        plp.topMargin = px(14);
        card.addView(progressBar, plp);

        timeTv = tv("", 15, MUTED, true);
        timeTv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.topMargin = px(4);
        card.addView(timeTv, tlp);

        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openMusicPicker(); }
        });
        root.addView(card, clp);

        // ── Controles gigantes de reprodução ──
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);

        TextView prevBtn = bigBtn("⏮", BTN, 28);
        prevBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendCommand(-1); }
        });
        controls.addView(prevBtn, new LinearLayout.LayoutParams(0, px(74), 1));

        playBtn = bigBtn("▶", accent, 34);
        playBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendCommand(0); }
        });
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(0, px(74), 1.35f);
        pblp.leftMargin = px(12);
        pblp.rightMargin = px(12);
        controls.addView(playBtn, pblp);

        TextView nextBtn = bigBtn("⏭", BTN, 28);
        nextBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendCommand(1); }
        });
        controls.addView(nextBtn, new LinearLayout.LayoutParams(0, px(74), 1));
        root.addView(controls, new LinearLayout.LayoutParams(-1, -2));

        // ── Barra inferior de atalhos rápidos: MP3 / Waze / Streaming ──
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.topMargin = px(12);

        TextView mp3Btn = quickBtn("♪ MP3");
        mp3Btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openMusicPicker(); }
        });
        bar.addView(mp3Btn, new LinearLayout.LayoutParams(0, px(50), 1));

        TextView wazeBtn = quickBtn("🗺 Waze");
        wazeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchNavAdjacent(true); }
        });
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, px(50), 1);
        wlp.leftMargin = px(8);
        wlp.rightMargin = px(8);
        bar.addView(wazeBtn, wlp);

        TextView appBtn = quickBtn("♫ App");
        appBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openExternalMusic(); }
        });
        bar.addView(appBtn, new LinearLayout.LayoutParams(0, px(50), 1));
        root.addView(bar, blp);

        // ── Dica de tela dividida (só aparece fora do modo Multi-Window) ──
        hintTv = tv(I18n.t("Para dividir a tela: abra Recentes e fixe ao lado do Waze"), 13, MUTED, false);
        hintTv.setGravity(Gravity.CENTER);
        hintTv.setPadding(px(8), px(8), px(8), 0);
        root.addView(hintTv, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);
    }

    private void updateHint() {
        if (hintTv == null) return;
        boolean multi = Build.VERSION.SDK_INT >= 24 && isInMultiWindowMode();
        hintTv.setVisibility(multi ? View.GONE : View.VISIBLE);
    }

    private void updateClock() {
        if (clockTv != null) {
            clockTv.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
        }
    }

    private void updateProgress() {
        if (progressBar == null || timeTv == null) return;
        if (durMs <= 0) {
            progressBar.setProgress(0);
            timeTv.setText("");
            return;
        }
        long pos = posBaseMs;
        if (isPlaying && posBaseAt > 0) {
            pos += (SystemClock.elapsedRealtime() - posBaseAt);
        }
        if (pos > durMs) pos = durMs;
        if (pos < 0) pos = 0;
        int pct = (int) ((pos * 1000L) / durMs);
        progressBar.setProgress(Math.max(0, Math.min(1000, pct)));
        timeTv.setText(fmtTime(pos) + "  /  " + fmtTime(durMs));
    }

    private void applyTrack(NowPlaying.Track t) {
        if (t == null) return;
        if ("bt".equals(t.origin) && "local".equals(curOrigin) && LocalMusic.isPlaying() && !Boolean.TRUE.equals(t.playing)) {
            return;
        }
        boolean hasContent = t.title != null || t.artist != null;
        if (curOrigin != null && !curOrigin.equals(t.origin) && !hasContent) return;
        if (hasContent && !t.clear) curOrigin = t.origin;
        if (t.clear) {
            curOrigin = null;
            curTitle = null;
            curArtist = null;
            curSource = null;
            curArt = null;
            durMs = -1;
            isPlaying = false;
            render();
            return;
        }
        if (t.title != null) curTitle = t.title;
        if (t.artist != null) curArtist = t.artist;
        if (t.source != null) curSource = t.source;
        if (t.durationMs > 0) durMs = t.durationMs;
        if (t.artSet) curArt = t.art;
        if (t.positionMs >= 0) {
            posBaseMs = t.positionMs;
            posBaseAt = SystemClock.elapsedRealtime();
        }
        if (t.playing != null) isPlaying = t.playing;
        render();
    }

    private void render() {
        sourceTv.setText(curSource != null && !curSource.isEmpty() ? curSource : "MP3");
        titleTv.setText(curTitle != null && !curTitle.isEmpty() ? curTitle : I18n.t("Toque para escolher música"));
        artistTv.setText(curArtist != null && !curArtist.isEmpty() ? curArtist : I18n.t("MP3 · Spotify · Amazon Music"));
        playBtn.setText(isPlaying ? "⏸" : "▶");
        if (curArt != null) {
            artIv.setImageBitmap(curArt);
            artIv.setVisibility(View.VISIBLE);
        } else {
            artIv.setVisibility(View.GONE);
        }
        updateProgress();
    }

    private void sendCommand(int which) {
        if ("local".equals(curOrigin) || LocalMusic.isPlaying()) {
            if (which == 1) LocalMusic.next(this);
            else if (which == -1) LocalMusic.prev(this);
            else if (!LocalMusic.togglePlay(this)) openMusicPicker();
            return;
        }
        if (mediaWatcher != null && "ms".equals(curOrigin)) {
            try {
                if (mediaWatcher.command(which)) return;
            } catch (Throwable ignored) { }
        }
        if (which == 0 && LocalMusic.togglePlay(this)) return;
        int code = which == 1 ? KeyEvent.KEYCODE_MEDIA_NEXT
                : which == -1 ? KeyEvent.KEYCODE_MEDIA_PREVIOUS
                : KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        dispatchMediaKey(code);
    }

    private void dispatchMediaKey(int code) {
        long t = SystemClock.uptimeMillis();
        KeyEvent down = new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0);
        KeyEvent up = new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0);
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am != null) {
            try {
                java.lang.reflect.Method m = AudioManager.class.getMethod("dispatchMediaKeyEvent", KeyEvent.class);
                m.invoke(am, down);
                m.invoke(am, up);
                return;
            } catch (Throwable ignored) { }
        }
        Intent i1 = new Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, down);
        Intent i2 = new Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, up);
        try { sendOrderedBroadcast(i1, null); sendOrderedBroadcast(i2, null); } catch (Throwable ignored) { }
    }

    private void openMusicPicker() {
        final AlertDialog[] dd = new AlertDialog[1];
        final MusicPicker mp = new MusicPicker(this, LocalMusic.currentPath(), new MusicPicker.Cb() {
            @Override public void chosen(File folder, List<File> tracks, int index) {
                if (!tracks.isEmpty() && index >= 0) {
                    LocalMusic.playList(SplitMusicActivity.this, folder, tracks, index);
                }
                try { if (dd[0] != null) dd[0].dismiss(); } catch (Throwable ignored) { }
            }
        });
        AlertDialog.Builder b = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
        b.setTitle(I18n.t("Elegir música")).setView(mp).setNegativeButton(I18n.t("Cancelar"), null);
        dd[0] = b.show();
        dd[0].setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) { mp.stop(); }
        });
        dd[0].setOnKeyListener(new DialogInterface.OnKeyListener() {
            @Override public boolean onKey(DialogInterface d, int code, KeyEvent e) {
                if (code != KeyEvent.KEYCODE_BACK) return false;
                if (e.getAction() == KeyEvent.ACTION_UP && !mp.up()) d.dismiss();
                return true;
            }
        });
    }

    /** Abre o Waze (ou navegador instalado) na janela adjacente em modo Tela Dividida. */
    private void launchNavAdjacent(boolean warnIfMissing) {
        String[] navOrder = {"com.waze", "com.google.android.apps.maps", "net.osmand.plus", "net.osmand", "app.organicmaps"};
        Intent launch = null;
        for (String pkg : navOrder) {
            launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) break;
        }
        if (launch == null) {
            if (warnIfMissing) Toast.makeText(this, I18n.t("Instale o Waze na central para usar em tela dividida"), Toast.LENGTH_LONG).show();
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 24) {
            launch.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT);
        }
        try { startActivity(launch); } catch (Throwable ignored) { }
    }

    /** Abre Spotify, Amazon Music ou YouTube Music instalado na central. */
    private void openExternalMusic() {
        String[] pkgs = {"com.spotify.music", "com.amazon.mp3", "com.google.android.apps.youtube.music", "deezer.android.app"};
        for (String pkg : pkgs) {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (Build.VERSION.SDK_INT >= 24) i.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT);
                try { startActivity(i); return; } catch (Throwable ignored) { }
            }
        }
        openMusicPicker();
    }

    private int px(float v) { return Math.round(v * S); }

    private TextView tv(String t, float size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextColor(color);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * S);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private TextView bigBtn(String label, int bg, float size) {
        TextView v = tv(label, size, Color.WHITE, true);
        v.setGravity(Gravity.CENTER);
        v.setBackground(pill(bg, 20));
        return v;
    }

    private TextView quickBtn(String label) {
        TextView v = tv(label, 16, TEXT, true);
        v.setGravity(Gravity.CENTER);
        v.setBackground(pill(BTN, 14));
        return v;
    }

    private GradientDrawable pill(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(radiusDp));
        return d;
    }

    private static String fmtTime(long ms) {
        long sec = ms / 1000;
        return String.format(Locale.US, "%d:%02d", sec / 60, sec % 60);
    }
}
