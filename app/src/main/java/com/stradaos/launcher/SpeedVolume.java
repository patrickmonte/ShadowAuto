package com.stradaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.SystemClock;

/**
 * Volume Automático por Velocidade (SDV / GALA):
 * Aumenta ou reduz gradualmente o volume de mídia (STREAM_MUSIC) conforme a velocidade do carro,
 * com histerese e tempos de espera para evitar oscilações. Respeita qualquer ajuste manual feito
 * pelo motorista nos botões do volante ou da central.
 */
public class SpeedVolume {
    private static final String PREFS = "launcher";
    private static final String K_ON = "sdv_on";
    private static final String K_LEVEL = "sdv_level"; // 1 = Suave, 2 = Médio, 3 = Forte

    private static final int[] THRESHOLDS_KMH = {50, 80, 110};
    private static final int HYSTERESIS_KMH = 8;
    private static final long UP_DWELL_MS = 3000L;
    private static final long DOWN_DWELL_MS = 4000L;

    private final Context ctx;
    private final AudioManager am;
    private int curStep = 0;
    private int wantStep = 0;
    private long wantSince = 0L;
    private int baseVol = -1;
    private int lastAppliedVol = -1;
    private int lastAppliedBoost = 0;

    public SpeedVolume(Context c) {
        this.ctx = c.getApplicationContext();
        this.am = (AudioManager) this.ctx.getSystemService(Context.AUDIO_SERVICE);
    }

    public static boolean isEnabled(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean(K_ON, false);
    }

    public static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean(K_ON, on).apply();
    }

    public static int getLevel(Context c) {
        return Math.max(1, Math.min(3, c.getSharedPreferences(PREFS, 0).getInt(K_LEVEL, 2)));
    }

    public static void setLevel(Context c, int level) {
        c.getSharedPreferences(PREFS, 0).edit().putInt(K_LEVEL, Math.max(1, Math.min(3, level))).apply();
    }

    public void onSpeed(float kmh, boolean ok) {
        if (am == null || !isEnabled(ctx)) return;
        if (!ok) {
            applyTargetStep(0);
            return;
        }
        int target = targetStepForSpeed(kmh);
        if (target == curStep) {
            wantStep = curStep;
            wantSince = 0L;
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (target != wantStep) {
            wantStep = target;
            wantSince = now;
            return;
        }
        long dwell = target > curStep ? UP_DWELL_MS : DOWN_DWELL_MS;
        if (now - wantSince >= dwell) {
            applyTargetStep(target);
        }
    }

    private int targetStepForSpeed(float kmh) {
        int s = curStep;
        while (s < THRESHOLDS_KMH.length && kmh >= THRESHOLDS_KMH[s]) s++;
        while (s > 0 && kmh < THRESHOLDS_KMH[s - 1] - HYSTERESIS_KMH) s--;
        return s;
    }

    private void applyTargetStep(int newStep) {
        if (am == null) return;
        try {
            if (am.getMode() != AudioManager.MODE_NORMAL) return;
            if (!am.isMusicActive() && newStep > curStep) return;

            int curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            if (maxVol <= 0 || curVol == 0) return;

            if (baseVol < 0 || (lastAppliedVol >= 0 && curVol != lastAppliedVol)) {
                baseVol = Math.max(1, curVol - lastAppliedBoost);
            }

            int level = getLevel(ctx);
            int maxBoost = Math.max(1, Math.round((maxVol * (level == 1 ? 0.12f : level == 2 ? 0.20f : 0.30f))));
            int boost = Math.round((maxBoost * newStep) / 3f);
            int targetVol = Math.max(1, Math.min(maxVol, baseVol + boost));

            if (targetVol != curVol) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0);
            }
            curStep = newStep;
            lastAppliedVol = targetVol;
            lastAppliedBoost = targetVol - baseVol;
        } catch (Throwable ignored) { }
    }

    /** Restaura o volume base ao encerrar o launcher. */
    public void restore() {
        if (am == null || baseVol < 0 || lastAppliedVol < 0) return;
        try {
            int curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (curVol == lastAppliedVol && curVol != baseVol) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, baseVol, 0);
            }
        } catch (Throwable ignored) { }
        curStep = 0;
        baseVol = -1;
        lastAppliedVol = -1;
        lastAppliedBoost = 0;
    }
}
