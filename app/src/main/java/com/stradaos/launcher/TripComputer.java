package com.stradaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import java.util.Locale;

/**
 * Computador de Bordo (Trip A / Trip B): registra distância percorrida, tempo em movimento,
 * velocidade média e velocidade máxima, persistindo automaticamente em SharedPreferences("launcher").
 */
public class TripComputer {
    private static final String PREFS = "launcher";
    private static final String K_ON = "trip_on";

    private final SharedPreferences prefs;
    private final float[] distM = new float[2];
    private final long[] movingMs = new long[2];
    private final float[] maxKmh = new float[2];
    private float pendingM;
    private long lastSavedAt;
    private long lastSpeedAt;

    public TripComputer(Context c) {
        this.prefs = c.getApplicationContext().getSharedPreferences(PREFS, 0);
        for (int i = 0; i < 2; i++) {
            String p = prefix(i);
            distM[i] = prefs.getFloat(p + "dist_m", 0f);
            movingMs[i] = prefs.getLong(p + "moving_ms", 0L);
            maxKmh[i] = prefs.getFloat(p + "max_kmh", 0f);
        }
        lastSavedAt = SystemClock.elapsedRealtime();
    }

    public static boolean isEnabled(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean(K_ON, true);
    }

    public static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean(K_ON, on).apply();
    }

    private static String prefix(int trip) {
        return trip == 1 ? "trip_b_" : "trip_a_";
    }

    /** Soma distância já filtrada pelo pipeline de GPS/OBD. */
    public void onDistance(float meters) {
        if (meters <= 0 || !prefs.getBoolean(K_ON, true)) return;
        distM[0] += meters;
        distM[1] += meters;
        pendingM += meters;
        long now = SystemClock.elapsedRealtime();
        if (pendingM >= 200f || now - lastSavedAt > 60000L) {
            flush();
        }
    }

    /** Atualiza velocidade máxima e tempo em movimento (km/h >= 3). */
    public void onSpeed(float kmh, boolean ok) {
        long now = SystemClock.elapsedRealtime();
        if (!ok || !prefs.getBoolean(K_ON, true)) {
            lastSpeedAt = 0;
            return;
        }
        if (kmh >= 3f) {
            if (lastSpeedAt > 0) {
                long dt = now - lastSpeedAt;
                if (dt > 0 && dt <= 10000L) {
                    movingMs[0] += dt;
                    movingMs[1] += dt;
                }
            }
            if (kmh > maxKmh[0] && kmh < 320f) maxKmh[0] = kmh;
            if (kmh > maxKmh[1] && kmh < 320f) maxKmh[1] = kmh;
            lastSpeedAt = now;
        } else {
            lastSpeedAt = 0;
        }
        if (now - lastSavedAt > 60000L) flush();
    }

    public void reset(int trip) {
        int i = trip == 1 ? 1 : 0;
        distM[i] = 0f;
        movingMs[i] = 0L;
        maxKmh[i] = 0f;
        flush();
    }

    public void flush() {
        pendingM = 0f;
        lastSavedAt = SystemClock.elapsedRealtime();
        SharedPreferences.Editor e = prefs.edit();
        for (int i = 0; i < 2; i++) {
            String p = prefix(i);
            e.putFloat(p + "dist_m", distM[i]);
            e.putLong(p + "moving_ms", movingMs[i]);
            e.putFloat(p + "max_kmh", maxKmh[i]);
        }
        e.apply();
    }

    public String summary(int trip, boolean mph) {
        int i = trip == 1 ? 1 : 0;
        float km = distM[i] / 1000f;
        float distShown = mph ? km * 0.621371f : km;
        String dUnit = mph ? "mi" : "km";
        String sUnit = mph ? "mph" : "km/h";

        float hrs = movingMs[i] / 3600000f;
        float avg = hrs > 0.002f ? (distShown / hrs) : 0f;
        float max = mph ? maxKmh[i] * 0.621371f : maxKmh[i];

        long totalMin = movingMs[i] / 60000L;
        long hh = totalMin / 60L;
        long mm = totalMin % 60L;
        String timeStr = hh > 0 ? String.format(Locale.US, "%dh%02d", hh, mm)
                : String.format(Locale.US, "%d min", mm);

        return String.format(Locale.US, "%.1f %s · Méd %d %s · Máx %d %s · %s",
                distShown, dUnit, Math.round(avg), sUnit, Math.round(max), sUnit, timeStr);
    }
}
