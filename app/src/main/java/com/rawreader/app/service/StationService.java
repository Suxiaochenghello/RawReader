package com.rawreader.app.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

import com.rawreader.app.AppRuntime;
import com.rawreader.app.MainActivity;

/** 保持客户端内建的站点在后台运行的前台服务。 */
public class StationService extends Service {
    public static final String ACTION_START = "com.rawreader.app.START";
    public static final String ACTION_STOP = "com.rawreader.app.STOP";
    public static final String EXTRA_TEXT = "text";
    private static final String CHANNEL = "rawreader_station";
    private static final int NOTIFY_ID = 1001;

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationChannel ch = new NotificationChannel(CHANNEL, "站点服务", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("RawReader 客户端内建站时的常驻通知");
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.createNotificationChannel(ch);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        String text = intent == null ? null : intent.getStringExtra(EXTRA_TEXT);

        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("RawReader 站点运行中")
                .setContentText(text == null ? "客户端内建站服务正在运行" : text)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
        startForeground(NOTIFY_ID, n);

        if (ACTION_STOP.equals(action) || AppRuntime.get(this).running.isEmpty()) {
            AppRuntime.get(this).stopAll();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
    }
}
