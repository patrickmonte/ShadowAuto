package com.stradaos.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;

/**
 * Mantiene vivo el reproductor MP3 integrado ({@link LocalMusic}) mientras se usan otras apps (Waze, Maps...)
 * y publica una {@link MediaSession} en Android 5+ (incluyendo Android 9) para responder automáticamente
 * a los botones físicos del volante (SWC) y teclas multimedia del sistema.
 */
public class LocalMusicService extends Service {
    private static final int ID = 7312;
    private static final String CHANNEL = "local_music";
    private static final String ACT_SYNC = "com.shadowauto.launcher.LM_SYNC";
    private static final String ACT_PLAY_PAUSE = "com.shadowauto.launcher.LM_TOGGLE";
    private static final String ACT_NEXT = "com.shadowauto.launcher.LM_NEXT";
    private static final String ACT_PREV = "com.shadowauto.launcher.LM_PREV";

    private Object sessionObj; // MediaSession en API 21+

    static void sync(Context c) {
        if (c == null) return;
        Intent i = new Intent(c, LocalMusicService.class).setAction(ACT_SYNC);
        try {
            if (Build.VERSION.SDK_INT >= 26 && LocalMusic.isPlaying()) c.startForegroundService(i);
            else c.startService(i);
        } catch (Throwable ignored) { }
    }

    static void stop(Context c) {
        if (c == null) return;
        try { c.stopService(new Intent(c, LocalMusicService.class)); } catch (Throwable ignored) { }
    }

    @Override public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 21) initSession();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent != null ? intent.getAction() : null;
        if (ACT_PLAY_PAUSE.equals(a)) {
            LocalMusic.togglePlay(this);
            return START_NOT_STICKY;
        } else if (ACT_NEXT.equals(a)) {
            LocalMusic.next(this);
            return START_NOT_STICKY;
        } else if (ACT_PREV.equals(a)) {
            LocalMusic.prev(this);
            return START_NOT_STICKY;
        }

        if (!LocalMusic.hasTrack()) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (Build.VERSION.SDK_INT >= 21) updateSession();
        Notification n = buildNotification();
        if (LocalMusic.isPlaying()) {
            startForeground(ID, n);
        } else {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_DETACH);
            else stopForeground(false);
            try {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(ID, n);
            } catch (Throwable ignored) { }
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (Build.VERSION.SDK_INT >= 21) releaseSession();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private void initSession() {
        if (Build.VERSION.SDK_INT < 21) return;
        try {
            MediaSession ms = new MediaSession(this, "StradaLocalMusic");
            ms.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
            ms.setCallback(new MediaSession.Callback() {
                @Override public void onPlay() { LocalMusic.play(LocalMusicService.this); }
                @Override public void onPause() { LocalMusic.pause(); }
                @Override public void onSkipToNext() { LocalMusic.next(LocalMusicService.this); }
                @Override public void onSkipToPrevious() { LocalMusic.prev(LocalMusicService.this); }
                @Override public void onStop() { LocalMusic.stop(); }
                @Override public void onSeekTo(long pos) { LocalMusic.seekTo(pos); }
            });
            ms.setActive(true);
            sessionObj = ms;
        } catch (Throwable ignored) { }
    }

    private void updateSession() {
        if (Build.VERSION.SDK_INT < 21 || !(sessionObj instanceof MediaSession)) return;
        try {
            MediaSession ms = (MediaSession) sessionObj;
            long actions = PlaybackState.ACTION_PLAY
                    | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE
                    | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    | PlaybackState.ACTION_STOP
                    | PlaybackState.ACTION_SEEK_TO;
            int st = LocalMusic.isPlaying() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
            ms.setPlaybackState(new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(st, LocalMusic.currentPositionMs(), LocalMusic.isPlaying() ? 1f : 0f)
                    .build());

            MediaMetadata.Builder mb = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, LocalMusic.currentTitle())
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, LocalMusic.currentArtist());
            if (LocalMusic.currentDurationMs() > 0) {
                mb.putLong(MediaMetadata.METADATA_KEY_DURATION, LocalMusic.currentDurationMs());
            }
            Bitmap art = LocalMusic.currentArt();
            if (art != null) mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
            ms.setMetadata(mb.build());
            ms.setActive(LocalMusic.hasTrack());
        } catch (Throwable ignored) { }
    }

    private void releaseSession() {
        if (Build.VERSION.SDK_INT < 21 || !(sessionObj instanceof MediaSession)) return;
        try {
            MediaSession ms = (MediaSession) sessionObj;
            ms.setActive(false);
            ms.release();
        } catch (Throwable ignored) { }
        sessionObj = null;
    }

    private PendingIntent actionIntent(String action, int req) {
        Intent i = new Intent(this, LocalMusicService.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getService(this, req, i, flags);
    }

    @SuppressWarnings("deprecation")
    private Notification buildNotification() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(new NotificationChannel(CHANNEL, I18n.t("Música MP3"), NotificationManager.IMPORTANCE_LOW));
            }
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }

        Intent open = new Intent(this, Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent pi = PendingIntent.getActivity(this, 10, open, piFlags);

        b.setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(LocalMusic.currentTitle().isEmpty() ? I18n.t("Música MP3") : LocalMusic.currentTitle())
                .setContentText(LocalMusic.currentArtist())
                .setContentIntent(pi)
                .setOngoing(LocalMusic.isPlaying());

        Bitmap art = LocalMusic.currentArt();
        if (art != null) b.setLargeIcon(art);

        if (Build.VERSION.SDK_INT >= 16) {
            b.addAction(android.R.drawable.ic_media_previous, "Prev", actionIntent(ACT_PREV, 1));
            b.addAction(LocalMusic.isPlaying() ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                    LocalMusic.isPlaying() ? "Pause" : "Play", actionIntent(ACT_PLAY_PAUSE, 2));
            b.addAction(android.R.drawable.ic_media_next, "Next", actionIntent(ACT_NEXT, 3));
        }

        if (Build.VERSION.SDK_INT >= 21 && sessionObj instanceof MediaSession) {
            try {
                Notification.MediaStyle style = new Notification.MediaStyle()
                        .setMediaSession(((MediaSession) sessionObj).getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2);
                b.setStyle(style);
            } catch (Throwable ignored) { }
        }

        return Build.VERSION.SDK_INT >= 16 ? b.build() : b.getNotification();
    }
}
