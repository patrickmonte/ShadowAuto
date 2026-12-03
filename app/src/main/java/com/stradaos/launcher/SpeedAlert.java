package com.stradaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * Alerta de excesso de velocidade: unifica o limite da via (quando há navegação ativa) com um
 * limite manual configurável (ex.: 60/80/100/110/120 km/h), usando histerese e cooldown para
 * evitar alertas repetidos sem vazar instâncias de ToneGenerator.
 */
public class SpeedAlert {
    private static final String PREFS = "launcher";
    private static final String K_ON = "speed_alert_on";
    private static final String K_LIMIT = "speed_alert_kmh";
    private static final String K_SOUND = "speed_alert_sound";
    private static final int TOLERANCE_KMH = 5;
    private static final long BEEP_COOLDOWN_MS = 15000L;

    static final int[] LIMITS = {60, 80, 100, 110, 120};

    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean over;
    private long lastBeepAt;

    public SpeedAlert(Context c) {
        this.ctx = c.getApplicationContext();
    }

    public static boolean isEnabled(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean(K_ON, false);
    }

    public static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean(K_ON, on).apply();
    }

    public static int getManualLimit(Context c) {
        return c.getSharedPreferences(PREFS, 0).getInt(K_LIMIT, 110);
    }

    public static void setManualLimit(Context c, int kmh) {
        c.getSharedPreferences(PREFS, 0).edit().putInt(K_LIMIT, kmh).apply();
    }

    public static boolean isSoundEnabled(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean(K_SOUND, true);
    }

    public static void setSoundEnabled(Context c, boolean on) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean(K_SOUND, on).apply();
    }

    /** Limite efetivo em km/h (prioriza o limite da via na navegação integrada, se existir). */
    public int effectiveLimitKmh() {
        if (Nav.active != null && Nav.curSpeedLimitKmh > 0) return Nav.curSpeedLimitKmh;
        if (isEnabled(ctx)) return getManualLimit(ctx);
        return 0;
    }

    /** Atualiza estado com a velocidade atual em km/h; retorna true quando está acima do limite. */
    public boolean update(float kmh, boolean ok) {
        if (!ok || !isEnabled(ctx)) {
            over = false;
            return false;
        }
        int lim = effectiveLimitKmh();
        if (lim <= 0) {
            over = false;
            return false;
        }
        if (!over && kmh >= lim + TOLERANCE_KMH) {
            over = true;
            maybeBeep();
        } else if (over && kmh <= Math.max(0, lim - 2)) {
            over = false;
        } else if (over) {
            maybeBeep();
        }
        return over;
    }

    private void maybeBeep() {
        if (!isSoundEnabled(ctx)) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastBeepAt < BEEP_COOLDOWN_MS) return;
        lastBeepAt = now;
        try {
            final ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 260);
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    try { tg.release(); } catch (Throwable ignored) { }
                }
            }, 400);
        } catch (Throwable ignored) { }
    }
}
