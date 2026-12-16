package com.yorgo.browser;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/** Keeps the app alive while a video plays in the background, with Pause/Play and Close. */
public class MediaService extends Service {
    static final String EXTRA_PLAYING = "playing";
    static final String ACTION_PLAY = "com.yorgo.browser.PLAY";
    static final String ACTION_PAUSE = "com.yorgo.browser.PAUSE";
    static final String ACTION_CLOSE = "com.yorgo.browser.CLOSE";
    private static final String CHANNEL = "playback";
    private static final int ID = 7;

    /** Refreshes the notification's Pause/Play button while the service runs. */
    static void update(Context context, boolean playing) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(ID, build(context, playing));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (action != null) {
            Video video = Video.live();
            if (video != null) video.fromNotification(action);
            else if (ACTION_CLOSE.equals(action)) stopSelf();
            if (ACTION_CLOSE.equals(action)) stopSelf();
            return START_NOT_STICKY;
        }
        boolean playing = intent == null || intent.getBooleanExtra(EXTRA_PLAYING, true);
        Notification n = build(this, playing);
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(ID, n);
        return START_NOT_STICKY;
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        stopSelf();
    }

    @Override public void onDestroy() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(true);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private static Notification build(Context c, boolean playing) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Video playing", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(c, 0,
                new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        PendingIntent toggle = PendingIntent.getService(c, 1,
                new Intent(c, MediaService.class).setAction(playing ? ACTION_PAUSE : ACTION_PLAY), flags);
        PendingIntent close = PendingIntent.getService(c, 2,
                new Intent(c, MediaService.class).setAction(ACTION_CLOSE), flags);
        return new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_play)
                .setContentTitle("Playing in My Browser")
                .setContentText(playing ? "Video keeps playing with the screen off" : "Paused")
                .setContentIntent(open)
                .setOngoing(playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .addAction(new Notification.Action.Builder(null, playing ? "Pause" : "Play", toggle).build())
                .addAction(new Notification.Action.Builder(null, "Close", close).build())
                .build();
    }
}
