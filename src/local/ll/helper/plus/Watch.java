package local.ll.helper.plus;

import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.format.DateFormat;
import android.util.Log;
import java.util.Date;
import java.util.List;

public final class Watch extends NotificationListenerService {
    static final String NAME = "玲珑密保锁";
    static final String DEFAULT_PKG = "com.kingsoft.android.cat";
    static final String PREF = "ll_helper";
    static volatile boolean connected = false;
    static volatile long last = 0L;
    static volatile String cachedPkg = "";
    private static volatile String lastNotifKey = "";
    private static volatile long lastNotifPostTime = 0L;
    private static final long PENDING_TTL_MS = 120_000L;
    private static volatile String pendingPkg = "";
    private static volatile String pendingKey = "";
    private static volatile PendingIntent pendingIntent = null;
    private static volatile long pendingAt = 0L;
    private BroadcastReceiver unlockReceiver;

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        connected = true;
        target(this, true);
        registerUnlockReceiver();
        log(this, "系统已连接通知监听");
        KeepAliveService.sync(this);
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        connected = false;
        log(this, "监听断开");
        try {
            requestRebind(new ComponentName(this, Watch.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        connected = false;
        unregisterUnlockReceiver();
        super.onDestroy();
    }

    private void registerUnlockReceiver() {
        if (unlockReceiver != null) return;
        unlockReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || !Intent.ACTION_USER_PRESENT.equals(intent.getAction())) return;
                String pkg = pendingPkg;
                PendingIntent pi = pendingIntent;
                long at = pendingAt;
                clearPending();
                if (pkg == null || pkg.isEmpty()) return;
                if (SystemClock.elapsedRealtime() - at > PENDING_TTL_MS) {
                    log(Watch.this, "锁屏期间的解锁请求已超时，跳过");
                    return;
                }
                SharedPreferences p = getSharedPreferences(PREF, MODE_PRIVATE);
                if (!p.getBoolean("on", true)) return;
                log(Watch.this, "检测到屏幕解锁，补弹密保锁");
                PublicIp.refreshAsync(Watch.this, true, null);
                final long triggerAt = SystemClock.elapsedRealtime();
                Handler h = new Handler(Looper.getMainLooper());
                h.postDelayed(() -> {
                    last = SystemClock.elapsedRealtime();
                    launch(Watch.this, pkg, pi);
                }, 120L);
                // 澎湃 OS 解锁动画期间首轮拉起偶尔会被吞掉，若 1600ms 内仍未切到密保锁才补拉一次（不重复发 PendingIntent）
                h.postDelayed(() -> {
                    if (AutoSelectService.lastTargetSeenAt < triggerAt) {
                        log(Watch.this, "解锁首轮未拉起，自动重试");
                        launch(Watch.this, pkg, null);
                    }
                }, 1600L);
            }
        };
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_USER_PRESENT);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(unlockReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(unlockReceiver, f);
            }
        } catch (Throwable e) {
            unlockReceiver = null;
            log(this, "注册解锁监听失败: " + e.getClass().getSimpleName());
        }
    }

    private void unregisterUnlockReceiver() {
        if (unlockReceiver == null) return;
        try {
            unregisterReceiver(unlockReceiver);
        } catch (Throwable ignored) {
        }
        unlockReceiver = null;
    }

    private static void clearPending() {
        pendingPkg = "";
        pendingKey = "";
        pendingIntent = null;
        pendingAt = 0L;
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null) return;
        String key = sbn.getKey();
        if (key != null && !pendingKey.isEmpty() && key.equals(pendingKey)) {
            clearPending();
        }
    }

    static String target(Context ctx, boolean forceRefresh) {
        if (ctx == null) return "";
        if (!forceRefresh && cachedPkg != null && !cachedPkg.isEmpty()) {
            return cachedPkg;
        }
        PackageManager pm = ctx.getPackageManager();
        // 优先直接检查默认包名，避免全机扫描
        try {
            if (pm.getLaunchIntentForPackage(DEFAULT_PKG) != null) {
                cachedPkg = DEFAULT_PKG;
                return cachedPkg;
            }
        } catch (Throwable ignored) {
        }
        try {
            Intent q = new Intent(Intent.ACTION_MAIN);
            q.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> list = pm.queryIntentActivities(q, 0);
            if (list != null) {
                for (ResolveInfo ri : list) {
                    CharSequence lbl = ri.loadLabel(pm);
                    String s = lbl != null ? lbl.toString().trim() : "";
                    if (NAME.equals(s) || s.contains(NAME)) {
                        String p = ri.activityInfo != null ? ri.activityInfo.packageName : "";
                        if (!p.isEmpty()) {
                            cachedPkg = p;
                            return cachedPkg;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return cachedPkg == null ? "" : cachedPkg;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        SharedPreferences p = getSharedPreferences(PREF, MODE_PRIVATE);
        if (!p.getBoolean("on", true)) return;

        String fromPkg = sbn.getPackageName();
        if (fromPkg == null || fromPkg.isEmpty()) return;

        String targetPkg = target(this, false);
        if (!targetPkg.isEmpty() && !targetPkg.equals(fromPkg)) return;
        if (targetPkg.isEmpty()) {
            try {
                CharSequence appLabel = getPackageManager().getApplicationLabel(
                        getPackageManager().getApplicationInfo(fromPkg, 0));
                if (appLabel == null || !appLabel.toString().contains(NAME)) return;
                cachedPkg = fromPkg;
                targetPkg = fromPkg;
            } catch (Throwable e) {
                return;
            }
        }

        Notification n = sbn.getNotification();
        if (n == null) return;
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
            log(this, "收到分组摘要，跳过");
            return;
        }

        String text = extractText(n);
        String compact = text.replaceAll("[ \\u3000\\n\\r]+", "");
        if (compact.isEmpty()) return;

        boolean isUnlock = compact.contains("解锁") || (compact.contains("来自") && compact.contains("请求"));
        if (!isUnlock) {
            if (compact.contains("登录")) {
                log(this, "收到登录提醒，跳过");
            } else {
                String preview = compact.length() > 36 ? compact.substring(0, 36) : compact;
                log(this, "收到密保锁通知未匹配: " + preview);
            }
            return;
        }

        String key = sbn.getKey() != null ? sbn.getKey() : "";
        long postTime = sbn.getPostTime();
        if (!key.isEmpty() && key.equals(lastNotifKey) && postTime == lastNotifPostTime) {
            return;
        }

        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (km != null && km.isKeyguardLocked()) {
            pendingPkg = targetPkg;
            pendingKey = key;
            pendingIntent = n.contentIntent;
            pendingAt = SystemClock.elapsedRealtime();
            registerUnlockReceiver();
            log(this, "锁屏收到解锁请求，待解锁后自动弹出");
            return;
        }

        clearPending();
        long now = SystemClock.elapsedRealtime();
        if (now - last < 4000L) return;
        last = now;
        lastNotifKey = key;
        lastNotifPostTime = postTime;

        log(this, "匹配到解锁请求");
        PublicIp.refreshAsync(this, false, null);
        launch(this, targetPkg, n.contentIntent);
    }

    private static String extractText(Notification n) {
        StringBuilder sb = new StringBuilder();
        Bundle ex = n.extras;
        if (ex != null) {
            for (String k : new String[]{
                    Notification.EXTRA_TITLE,
                    Notification.EXTRA_TEXT,
                    Notification.EXTRA_BIG_TEXT,
                    Notification.EXTRA_SUB_TEXT
            }) {
                Object v = ex.get(k);
                if (v != null) sb.append(v).append(' ');
            }
        }
        if (n.tickerText != null) sb.append(n.tickerText);
        return sb.toString().trim();
    }

    static boolean launch(Context ctx, String targetPkg, PendingIntent contentIntent) {
        if (targetPkg == null || targetPkg.isEmpty()) {
            log(ctx, "未能确定目标应用");
            return false;
        }
        Intent launchIntent = ctx.getPackageManager().getLaunchIntentForPackage(targetPkg);
        if (launchIntent == null) {
            log(ctx, "未找到目标应用启动入口");
            return false;
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);

        boolean started = false;
        try {
            ctx.startActivity(launchIntent);
            boolean overlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx);
            log(ctx, "已后台拉起密保锁 (overlay=" + overlay + ")");
            started = true;
        } catch (Throwable e) {
            log(ctx, "直接拉起失败: " + e.getClass().getSimpleName());
        }

        if (contentIntent != null) {
            final Context appCtx = ctx.getApplicationContext();
            final long launchAt = SystemClock.elapsedRealtime();
            Runnable sendPi = () -> {
                try {
                    if (Build.VERSION.SDK_INT >= 34) {
                        ActivityOptions opts = ActivityOptions.makeBasic();
                        opts.setPendingIntentBackgroundActivityStartMode(
                                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                        contentIntent.send(appCtx, 0, null, null, null, null, opts.toBundle());
                    } else {
                        contentIntent.send();
                    }
                    log(appCtx, "已兜底补发通知直达");
                } catch (Throwable e) {
                    log(appCtx, "补发通知直达失败: " + e.getClass().getSimpleName());
                }
            };
            if (started) {
                // 避免冷启动期间误触发二次通知直达弹窗：仅在 1200ms 内未切到密保锁时才兜底补发
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    if (AutoSelectService.lastTargetSeenAt < launchAt) {
                        sendPi.run();
                    }
                }, 1200L);
            } else {
                sendPi.run();
                started = true;
            }
        }
        return started;
    }

    static void log(Context ctx, String msg) {
        Log.i("LLWatch", msg);
        if (ctx == null) return;
        SharedPreferences p = ctx.getSharedPreferences(PREF, MODE_PRIVATE);
        String ts = DateFormat.format("MM-dd HH:mm:ss", new Date()).toString();
        String old = p.getString("log", "");
        String next = ts + "  " + msg + (old.isEmpty() ? "" : "\n" + old);
        if (next.length() > 6000) next = next.substring(0, 6000);
        p.edit().putString("log", next).apply();
    }
}
