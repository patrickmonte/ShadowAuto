package com.stradaos.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Reproductor MP3/audio integrado en el launcher (sin salir a otra app):
 * - Reproduce archivos de la memoria interna y de memorias USB con {@link MediaPlayer}.
 * - Lee etiquetas ID3 y carátula incrustada en segundo plano ({@link MediaMetadataRetriever}).
 * - Maneja {@link AudioManager} AudioFocus (pausa en llamadas / baja volumen con avisos del GPS).
 * - Guarda carpeta, pista y posición exacta para continuar al encender el carro.
 * - Se coordina con {@link LocalMusicService} para seguir sonando en segundo plano y responder a
 *   los botones del volante vía {@link android.media.session.MediaSession}.
 */
public class LocalMusic {
    private static final String PREFS = "strada_local_music";
    private static final String K_DIR = "dir";
    private static final String K_PATH = "path";
    private static final String K_POS = "pos";
    private static final String K_SHUFFLE = "shuffle";
    private static final String K_REPEAT = "repeat"; // 0 = carpeta, 1 = repetir pista

    private static final String[] EXTS = {
        ".mp3", ".m4a", ".aac", ".flac", ".ogg", ".opus", ".wav", ".wma"
    };

    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static final ExecutorService metaExec = Executors.newSingleThreadExecutor();
    private static final Random rng = new Random();

    private static Context appCtx;
    private static MediaPlayer mp;
    private static List<File> queue = new ArrayList<File>();
    private static int index = -1;
    private static boolean playing;
    private static boolean prepared;
    private static boolean pausedByFocus;
    private static boolean shuffle;
    private static int repeatMode; // 0 = loop folder, 1 = repeat one
    private static int pendingSeekMs = -1;
    private static int failStreak;
    private static int trackSeq;

    private static String curTitle;
    private static String curArtist;
    private static String curAlbum;
    private static Bitmap curArt;
    private static long curDurationMs = -1;

    private static NowPlaying.Listener listener;
    private static Object focusRequest; // AudioFocusRequest en API 26+
    private static boolean noisyRegistered;
    private static boolean prefsLoaded;

    private static final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                pause();
            }
        }
    };

    private static final AudioManager.OnAudioFocusChangeListener focusListener = new AudioManager.OnAudioFocusChangeListener() {
        @Override public void onAudioFocusChange(int change) {
            if (change == AudioManager.AUDIOFOCUS_LOSS) {
                pausedByFocus = false;
                pause();
            } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                if (playing) {
                    pausedByFocus = true;
                    pauseInternal(false);
                }
            } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                if (mp != null && prepared) {
                    try { mp.setVolume(0.25f, 0.25f); } catch (Throwable ignored) { }
                }
            } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
                if (mp != null && prepared) {
                    try { mp.setVolume(1f, 1f); } catch (Throwable ignored) { }
                }
                if (pausedByFocus) {
                    pausedByFocus = false;
                    resumeInternal();
                }
            }
        }
    };

    private static final Runnable posSaver = new Runnable() {
        @Override public void run() {
            if (!playing || mp == null || !prepared) return;
            saveState();
            ui.postDelayed(this, 5000);
        }
    };

    /** ¿Este nombre de archivo corresponde a un audio soportado? */
    public static boolean isAudio(String name) {
        if (name == null) return false;
        String low = name.toLowerCase(Locale.US);
        if (low.startsWith("._") || low.startsWith(".")) return false;
        for (String ext : EXTS) if (low.endsWith(ext)) return true;
        return false;
    }

    /** Busca archivos de audio en una carpeta (y subcarpetas), evitando carpetas del sistema. */
    public static void scan(File dir, int depth, List<File> out, Set<String> seen, int[] budget) {
        if (dir == null || depth > 8 || budget[0] <= 0) return;
        String name = dir.getName();
        if (depth > 0 && (name.startsWith(".") || "Android".equals(name) || "StradaDiag".equals(name)
                || "LOST.DIR".equals(name) || "Ringtones".equals(name) || "Notifications".equals(name)
                || "Alarms".equals(name))) return;
        String canon;
        try { canon = dir.getCanonicalPath(); } catch (Throwable e) { canon = dir.getAbsolutePath(); }
        if (!seen.add(canon)) return;
        File[] list;
        try { list = dir.listFiles(); } catch (Throwable e) { return; }
        if (list == null) return;
        for (File f : list) {
            if (budget[0] <= 0) return;
            budget[0]--;
            if (f.isDirectory()) {
                scan(f, depth + 1, out, seen, budget);
            } else if (f.isFile() && f.length() > 10240 && isAudio(f.getName())) {
                out.add(f);
            }
        }
    }

    public static void setListener(Context c, NowPlaying.Listener l) {
        if (c != null) initPrefs(c);
        listener = l;
        if (l != null && hasTrack()) {
            emitTrack();
        }
    }

    private static void initPrefs(Context c) {
        appCtx = c.getApplicationContext();
        if (prefsLoaded) return;
        prefsLoaded = true;
        SharedPreferences p = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        shuffle = p.getBoolean(K_SHUFFLE, false);
        repeatMode = p.getInt(K_REPEAT, 0);
    }

    public static boolean isPlaying() { return playing; }
    public static boolean hasTrack() { return index >= 0 && index < queue.size(); }
    public static boolean isShuffle() { return shuffle; }
    public static int getRepeatMode() { return repeatMode; }

    public static String currentPath() {
        return hasTrack() ? queue.get(index).getAbsolutePath() : "";
    }

    public static String currentTitle() { return curTitle != null ? curTitle : ""; }
    public static String currentArtist() { return curArtist != null ? curArtist : ""; }
    public static Bitmap currentArt() { return curArt; }
    public static long currentDurationMs() { return curDurationMs; }

    public static long currentPositionMs() {
        if (mp != null && prepared) {
            try { return Math.max(0, mp.getCurrentPosition()); } catch (Throwable ignored) { }
        }
        return pendingSeekMs >= 0 ? pendingSeekMs : 0;
    }

    public static void toggleShuffle(Context c) {
        initPrefs(c);
        shuffle = !shuffle;
        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_SHUFFLE, shuffle).apply();
    }

    public static void toggleRepeat(Context c) {
        initPrefs(c);
        repeatMode = (repeatMode + 1) % 2;
        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(K_REPEAT, repeatMode).apply();
    }

    /** Inicia la reproducción de una lista (carpeta) desde el índice elegido. */
    public static void playList(Context c, File folder, List<File> files, int startIndex) {
        initPrefs(c);
        if (files == null || files.isEmpty()) return;
        queue = new ArrayList<File>(files);
        index = Math.max(0, Math.min(startIndex, queue.size() - 1));
        failStreak = 0;
        pendingSeekMs = -1;
        if (folder != null) {
            appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(K_DIR, folder.getAbsolutePath()).apply();
        }
        startCurrent(true);
    }

    /**
     * Play / Pausa. Si no hay nada cargado todavía, intenta restaurar la última pista guardada.
     * Devuelve false si no había ninguna pista guardada (para abrir el selector).
     */
    public static boolean togglePlay(Context c) {
        initPrefs(c);
        if (playing) {
            pause();
            return true;
        }
        if (mp != null && prepared && hasTrack()) {
            resumeInternal();
            return true;
        }
        if (hasTrack()) {
            startCurrent(true);
            return true;
        }
        return restoreLast(c, true);
    }

    public static void play(Context c) {
        initPrefs(c);
        if (playing) return;
        if (mp != null && prepared && hasTrack()) {
            resumeInternal();
        } else if (hasTrack()) {
            startCurrent(true);
        } else {
            restoreLast(c, true);
        }
    }

    public static void pause() {
        pausedByFocus = false;
        pauseInternal(true);
    }

    private static void pauseInternal(boolean abandonFocus) {
        ui.removeCallbacks(posSaver);
        if (mp != null && prepared) {
            try {
                if (mp.isPlaying()) mp.pause();
            } catch (Throwable ignored) { }
        }
        playing = false;
        saveState();
        unregisterNoisy();
        if (abandonFocus) abandonAudioFocus();
        emitTrack();
        if (appCtx != null) LocalMusicService.sync(appCtx);
    }

    public static void stop() {
        ui.removeCallbacks(posSaver);
        pausedByFocus = false;
        saveState();
        releasePlayer();
        playing = false;
        unregisterNoisy();
        abandonAudioFocus();
        emitTrack();
        if (appCtx != null) LocalMusicService.stop(appCtx);
    }

    public static void next(Context c) {
        initPrefs(c);
        if (queue.isEmpty() && !restoreLast(c, false)) return;
        if (queue.isEmpty()) return;
        if (shuffle && queue.size() > 1) {
            int n = index;
            for (int tries = 0; tries < 5 && n == index; tries++) n = rng.nextInt(queue.size());
            index = n;
        } else {
            index = (index + 1) % queue.size();
        }
        failStreak = 0;
        pendingSeekMs = -1;
        startCurrent(true);
    }

    public static void prev(Context c) {
        initPrefs(c);
        if (queue.isEmpty() && !restoreLast(c, false)) return;
        if (queue.isEmpty()) return;
        if (mp != null && prepared && currentPositionMs() > 4000) {
            try {
                mp.seekTo(0);
                emitTrack();
                if (appCtx != null) LocalMusicService.sync(appCtx);
                return;
            } catch (Throwable ignored) { }
        }
        index = (index - 1 + queue.size()) % queue.size();
        failStreak = 0;
        pendingSeekMs = -1;
        startCurrent(true);
    }

    public static void seekTo(long posMs) {
        if (mp != null && prepared) {
            try {
                int target = (int) Math.max(0, posMs);
                mp.seekTo(target);
                emitTrack();
                if (appCtx != null) LocalMusicService.sync(appCtx);
            } catch (Throwable ignored) { }
        }
    }

    /** Restaura la última carpeta y pista guardadas (por ejemplo al arrancar el carro). */
    private static boolean restoreLast(Context c, boolean autoPlay) {
        initPrefs(c);
        SharedPreferences p = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String lastPath = p.getString(K_PATH, null);
        String lastDir = p.getString(K_DIR, null);
        int lastPos = p.getInt(K_POS, 0);
        File dir = lastDir != null ? new File(lastDir) : (lastPath != null ? new File(lastPath).getParentFile() : null);
        if (dir == null || !dir.isDirectory()) return false;
        File[] list;
        try { list = dir.listFiles(); } catch (Throwable e) { return false; }
        if (list == null) return false;
        List<File> found = new ArrayList<File>();
        for (File f : list) if (f.isFile() && f.length() > 10240 && isAudio(f.getName())) found.add(f);
        if (found.isEmpty()) return false;
        Collections.sort(found, new Comparator<File>() {
            @Override public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); }
        });
        int idx = 0;
        if (lastPath != null) {
            for (int i = 0; i < found.size(); i++) {
                if (found.get(i).getAbsolutePath().equals(lastPath)) { idx = i; break; }
            }
        }
        queue = found;
        index = idx;
        pendingSeekMs = Math.max(0, lastPos);
        failStreak = 0;
        if (autoPlay) startCurrent(true);
        return true;
    }

    private static void startCurrent(final boolean autoPlay) {
        if (!hasTrack() || appCtx == null) return;
        final File file = queue.get(index);
        if (!file.exists()) {
            handleError();
            return;
        }
        releasePlayer();
        prepared = false;
        playing = false;
        pausedByFocus = false;

        final int seq = ++trackSeq;
        curTitle = stripExt(file.getName());
        curArtist = file.getParentFile() != null ? file.getParentFile().getName() : "";
        curAlbum = "";
        curArt = null;
        curDurationMs = -1;
        emitTrack();

        loadMetadataAsync(file, seq);

        if (autoPlay && !requestAudioFocus()) {
            return;
        }

        try {
            MediaPlayer p = new MediaPlayer();
            if (Build.VERSION.SDK_INT >= 21) {
                p.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build());
            } else {
                p.setAudioStreamType(AudioManager.STREAM_MUSIC);
            }
            p.setDataSource(file.getAbsolutePath());
            p.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer player) {
                    if (player != mp) return;
                    prepared = true;
                    failStreak = 0;
                    int dur = player.getDuration();
                    if (dur > 0) curDurationMs = dur;
                    if (pendingSeekMs > 0 && (dur <= 0 || pendingSeekMs < dur - 2000)) {
                        try { player.seekTo(pendingSeekMs); } catch (Throwable ignored) { }
                    }
                    pendingSeekMs = -1;
                    if (autoPlay) {
                        try {
                            player.setVolume(1f, 1f);
                            player.start();
                            playing = true;
                            registerNoisy();
                            ui.removeCallbacks(posSaver);
                            ui.postDelayed(posSaver, 5000);
                        } catch (Throwable e) {
                            handleError();
                            return;
                        }
                    }
                    saveState();
                    emitTrack();
                    LocalMusicService.sync(appCtx);
                }
            });
            p.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer player) {
                    if (player != mp) return;
                    if (repeatMode == 1) {
                        pendingSeekMs = -1;
                        startCurrent(true);
                    } else {
                        next(appCtx);
                    }
                }
            });
            p.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer player, int what, int extra) {
                    if (player != mp) return true;
                    handleError();
                    return true;
                }
            });
            mp = p;
            p.prepareAsync();
        } catch (Throwable e) {
            handleError();
        }
    }

    private static void resumeInternal() {
        if (mp == null || !prepared) return;
        if (!requestAudioFocus()) return;
        try {
            mp.setVolume(1f, 1f);
            mp.start();
            playing = true;
            registerNoisy();
            ui.removeCallbacks(posSaver);
            ui.postDelayed(posSaver, 5000);
            emitTrack();
            if (appCtx != null) LocalMusicService.sync(appCtx);
        } catch (Throwable e) {
            startCurrent(true);
        }
    }

    private static void handleError() {
        releasePlayer();
        playing = false;
        failStreak++;
        if (queue.size() > 1 && failStreak < Math.min(queue.size(), 5)) {
            index = (index + 1) % queue.size();
            pendingSeekMs = -1;
            ui.postDelayed(new Runnable() {
                @Override public void run() { startCurrent(true); }
            }, 250);
        } else {
            unregisterNoisy();
            abandonAudioFocus();
            emitTrack();
            if (appCtx != null) LocalMusicService.sync(appCtx);
        }
    }

    private static void releasePlayer() {
        prepared = false;
        if (mp != null) {
            try { mp.reset(); } catch (Throwable ignored) { }
            try { mp.release(); } catch (Throwable ignored) { }
            mp = null;
        }
    }

    private static void loadMetadataAsync(final File file, final int seq) {
        metaExec.execute(new Runnable() {
            @Override public void run() {
                String t = null, a = null, al = null;
                long dur = -1;
                Bitmap art = null;
                MediaMetadataRetriever mmr = null;
                try {
                    mmr = new MediaMetadataRetriever();
                    mmr.setDataSource(file.getAbsolutePath());
                    t = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                    a = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                    if (a == null || a.trim().isEmpty()) {
                        a = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST);
                    }
                    al = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
                    String dStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    if (dStr != null) {
                        try { dur = Long.parseLong(dStr.trim()); } catch (Throwable ignored) { }
                    }
                    byte[] pic = mmr.getEmbeddedPicture();
                    if (pic != null && pic.length > 0) {
                        art = decodeArt(pic, 512);
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (mmr != null) try { mmr.release(); } catch (Throwable ignored) { }
                }
                final String ft = (t != null && !t.trim().isEmpty()) ? t.trim() : stripExt(file.getName());
                final String fa = (a != null && !a.trim().isEmpty()) ? a.trim()
                        : (file.getParentFile() != null ? file.getParentFile().getName() : "");
                final String fal = al != null ? al.trim() : "";
                final long fdur = dur;
                final Bitmap fart = art;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (seq != trackSeq) return;
                        curTitle = ft;
                        curArtist = fa;
                        curAlbum = fal;
                        if (fdur > 0) curDurationMs = fdur;
                        curArt = fart;
                        emitTrack();
                        if (appCtx != null) LocalMusicService.sync(appCtx);
                    }
                });
            }
        });
    }

    private static Bitmap decodeArt(byte[] data, int maxSide) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            int sample = 1;
            while (o.outWidth / sample > maxSide * 2 || o.outHeight / sample > maxSide * 2) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(data, 0, data.length, o);
        } catch (Throwable e) {
            return null;
        }
    }

    private static boolean requestAudioFocus() {
        if (appCtx == null) return false;
        AudioManager am = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return true;
        int res;
        if (Build.VERSION.SDK_INT >= 26) {
            if (focusRequest == null) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setOnAudioFocusChangeListener(focusListener, ui)
                        .build();
            }
            res = am.requestAudioFocus((AudioFocusRequest) focusRequest);
        } else {
            res = am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        return res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private static void abandonAudioFocus() {
        if (appCtx == null) return;
        AudioManager am = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                if (focusRequest != null) am.abandonAudioFocusRequest((AudioFocusRequest) focusRequest);
            } else {
                am.abandonAudioFocus(focusListener);
            }
        } catch (Throwable ignored) { }
    }

    private static void registerNoisy() {
        if (appCtx == null || noisyRegistered) return;
        try {
            appCtx.registerReceiver(noisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            noisyRegistered = true;
        } catch (Throwable ignored) { }
    }

    private static void unregisterNoisy() {
        if (appCtx == null || !noisyRegistered) return;
        try {
            appCtx.unregisterReceiver(noisyReceiver);
        } catch (Throwable ignored) { }
        noisyRegistered = false;
    }

    private static void saveState() {
        if (appCtx == null || !hasTrack()) return;
        File f = queue.get(index);
        int pos = (int) currentPositionMs();
        SharedPreferences.Editor ed = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        ed.putString(K_PATH, f.getAbsolutePath());
        if (f.getParentFile() != null) ed.putString(K_DIR, f.getParentFile().getAbsolutePath());
        ed.putInt(K_POS, Math.max(0, pos));
        ed.apply();
    }

    private static void emitTrack() {
        final NowPlaying.Listener l = listener;
        if (l == null) return;
        final NowPlaying.Track t = new NowPlaying.Track();
        t.origin = "local";
        t.source = "MP3";
        if (!hasTrack()) {
            t.clear = true;
        } else {
            t.title = curTitle;
            t.artist = curArtist;
            t.album = curAlbum;
            t.playing = playing;
            t.durationMs = curDurationMs;
            t.positionMs = currentPositionMs();
            t.art = curArt;
            t.artSet = true;
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            l.onTrack(t);
        } else {
            ui.post(new Runnable() {
                @Override public void run() {
                    NowPlaying.Listener cur = listener;
                    if (cur != null) cur.onTrack(t);
                }
            });
        }
    }

    static String stripExt(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}
