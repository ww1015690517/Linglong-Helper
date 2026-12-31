package local.ll.helper.plus;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

public final class KeepAliveService extends Service {
    private static final String CHANNEL_ID = "ll_keepalive";
    private static final int NOTIF_ID = 1001;
    static volatile boolean running = false;

    static void sync(Context ctx) {
        if (ctx == null) return;
        SharedPreferences p = ctx.getSharedPreferences(Watch.PREF, MODE_PRIVATE);
        boolean on = p.getBoolean("on", true);
        boolean keepAlive = p.getBoolean("keepalive", true);
        Intent i = new Intent(ctx, KeepAliveService.class);
        if (on && keepAlive) {
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    ctx.startForegroundService(i);
                } else {
                    ctx.startService(i);
                }
            } catch (Throwable e) {
                Watch.log(ctx, "防冻结保活启动失败: " + e.getClass().getSimpleName());
            }
        } else {
            try {
                ctx.stopService(i);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ensureChannel();
        PendingIntent pi = PendingIntent.getActivity(
                this, 0,
                new Intent(this, Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                Build.VERSION.SDK_INT >= 23
                        ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                        : PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        Notification n = nb
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle("玲珑助手运行中")
                .setContentText("正在静默监听玲珑密保锁解锁通知")
                .setOngoing(true)
                .setContentIntent(pi)
                .build();

        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, n);
            }
            running = true;
        } catch (Throwable e) {
            running = false;
            Watch.log(this, "前台保活异常: " + e.getClass().getSimpleName());
            stopSelf();
        }
        return START_STICKY;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "防冻结静默保活", NotificationManager.IMPORTANCE_MIN);
        ch.setShowBadge(false);
        ch.setSound(null, null);
        ch.enableLights(false);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
    }

    @Override
    public void onDestroy() {
        running = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
