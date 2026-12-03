package com.stradaos.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * Filtro noturno (Dimmer) para condução à noite sem precisar de WRITE_SETTINGS ou SYSTEM_ALERT_WINDOW.
 * Combina ajuste de brilho da janela (WindowManager.LayoutParams.screenBrightness) com um overlay
 * pass-through sobre a interface (com trava de segurança em 70% para nunca deixar a tela ilegível).
 */
public class NightDimmer {
    private static final String PREFS = "launcher";
    private static final String K_MODE = "dimmer_mode";   // 0 = desligado, 1 = automático (tema escuro), 2 = sempre ligado
    private static final String K_LEVEL = "dimmer_level"; // 20..70 (%)
    private static final String K_WARM = "dimmer_warm";   // filtro âmbar suave

    private final Activity activity;
    private View overlay;
    private boolean lastDark;

    public NightDimmer(Activity a) {
        this.activity = a;
    }

    public static int getMode(Context c) {
        return c.getSharedPreferences(PREFS, 0).getInt(K_MODE, 0);
    }

    public static void setMode(Context c, int mode) {
        c.getSharedPreferences(PREFS, 0).edit().putInt(K_MODE, Math.max(0, Math.min(2, mode))).apply();
    }

    public static int getLevel(Context c) {
        int v = c.getSharedPreferences(PREFS, 0).getInt(K_LEVEL, 40);
        return Math.max(20, Math.min(70, v));
    }

    public static void setLevel(Context c, int pct) {
        c.getSharedPreferences(PREFS, 0).edit().putInt(K_LEVEL, Math.max(20, Math.min(70, pct))).apply();
    }

    public static boolean isWarm(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean(K_WARM, false);
    }

    public static void setWarm(Context c, boolean warm) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean(K_WARM, warm).apply();
    }

    public static boolean isActive(Context c, boolean darkTheme) {
        int m = getMode(c);
        return m == 2 || (m == 1 && darkTheme);
    }

    /** Anexa (ou atualiza) a camada de escurecimento por último no root da tela principal. */
    public void attach(FrameLayout root, boolean darkTheme) {
        if (root == null) return;
        lastDark = darkTheme;
        if (overlay == null) {
            overlay = new View(activity);
            overlay.setClickable(false);
            overlay.setFocusable(false);
            if (Build.VERSION.SDK_INT >= 21) overlay.setElevation(1000f);
        } else if (overlay.getParent() instanceof FrameLayout) {
            ((FrameLayout) overlay.getParent()).removeView(overlay);
        }
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        sync(darkTheme);
    }

    /** Atualiza intensidade do overlay e brilho da janela conforme tema e preferências. */
    public void sync(boolean darkTheme) {
        lastDark = darkTheme;
        boolean on = isActive(activity, darkTheme);
        if (overlay != null) {
            if (!on) {
                overlay.setVisibility(View.GONE);
            } else {
                int pct = getLevel(activity);
                int alpha = Math.min(180, Math.round(pct * 2.55f)); // trava de segurança <= 70%
                int color = isWarm(activity) ? Color.argb(alpha, 24, 10, 0) : Color.argb(alpha, 0, 0, 0);
                overlay.setBackgroundColor(color);
                overlay.setVisibility(View.VISIBLE);
                overlay.bringToFront();
            }
        }
        applyWindow(activity, on);
    }

    public void syncCurrent() {
        sync(lastDark);
    }

    /** Aplica apenas o brilho da janela em activities secundárias (ex.: SplitMusicActivity). */
    public static void applyWindow(Activity a) {
        if (a == null) return;
        SharedPreferences p = a.getSharedPreferences(PREFS, 0);
        int mode = p.getInt(K_MODE, 0);
        boolean dark = !Main.LIGHT || "dark".equals(p.getString("theme", "dark"));
        boolean on = mode == 2 || (mode == 1 && dark);
        applyWindow(a, on);
    }

    private static void applyWindow(Activity a, boolean on) {
        try {
            Window w = a.getWindow();
            if (w == null) return;
            WindowManager.LayoutParams lp = w.getAttributes();
            float target = on ? Math.max(0.05f, 1f - (getLevel(a) / 100f)) : -1f;
            if (Math.abs(lp.screenBrightness - target) > 0.01f) {
                lp.screenBrightness = target;
                w.setAttributes(lp);
            }
        } catch (Throwable ignored) { }
    }
}
