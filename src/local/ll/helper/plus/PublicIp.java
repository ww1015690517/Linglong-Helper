package local.ll.helper.plus;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public final class PublicIp {
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Pattern IPV4 = Pattern.compile(
            "^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$");
    private static final String[] ENDPOINTS = new String[]{
            "https://4.ipw.cn",
            "https://myip.ipip.net/ip",
            "http://ip.3322.net"
    };
    private static final long CACHE_TTL_MS = 60_000L;
    private static final long VALID_WINDOW_MS = 300_000L;

    static volatile String cachedIp = "";
    static volatile long cachedAt = 0L;
    private static final Object LOCK = new Object();
    private static boolean fetching = false;
    private static final List<Runnable> WAITERS = new ArrayList<>();

    public static String getCurrent(Context ctx) {
        long now = SystemClock.elapsedRealtime();
        if (!cachedIp.isEmpty() && now - cachedAt <= VALID_WINDOW_MS) {
            return cachedIp;
        }
        if (ctx != null) {
            SharedPreferences p = ctx.getSharedPreferences(Watch.PREF, Context.MODE_PRIVATE);
            String saved = p.getString("last_pub_ip", "");
            long savedAt = p.getLong("last_pub_ip_at", 0L);
            if (!saved.isEmpty() && System.currentTimeMillis() - savedAt <= VALID_WINDOW_MS) {
                cachedIp = saved;
                cachedAt = now;
                return saved;
            }
        }
        return "";
    }

    public static String getDisplayIp(Context ctx) {
        if (!cachedIp.isEmpty()) return cachedIp;
        if (ctx != null) {
            return ctx.getSharedPreferences(Watch.PREF, Context.MODE_PRIVATE).getString("last_pub_ip", "");
        }
        return "";
    }

    public static void refreshAsync(Context ctx, boolean force, Runnable onDone) {
        long now = SystemClock.elapsedRealtime();
        if (!force && !cachedIp.isEmpty() && now - cachedAt < CACHE_TTL_MS) {
            if (onDone != null) MAIN.post(onDone);
            return;
        }
        synchronized (LOCK) {
            if (onDone != null) WAITERS.add(onDone);
            if (fetching) return;
            fetching = true;
        }
        final Context appCtx = ctx != null ? ctx.getApplicationContext() : null;
        EXEC.execute(() -> {
            try {
                String ip = fetchBlocking();
                if (!ip.isEmpty()) {
                    cachedIp = ip;
                    cachedAt = SystemClock.elapsedRealtime();
                    if (appCtx != null) {
                        appCtx.getSharedPreferences(Watch.PREF, Context.MODE_PRIVATE)
                                .edit()
                                .putString("last_pub_ip", ip)
                                .putLong("last_pub_ip_at", System.currentTimeMillis())
                                .apply();
                    }
                }
            } finally {
                List<Runnable> cbs;
                synchronized (LOCK) {
                    fetching = false;
                    cbs = new ArrayList<>(WAITERS);
                    WAITERS.clear();
                }
                for (Runnable cb : cbs) {
                    MAIN.post(cb);
                }
            }
        });
    }

    private static String fetchBlocking() {
        for (String ep : ENDPOINTS) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(ep).openConnection();
                conn.setConnectTimeout(2500);
                conn.setReadTimeout(2500);
                conn.setUseCaches(false);
                conn.setRequestProperty("User-Agent", "curl/8.0");
                if (conn.getResponseCode() == 200) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null && sb.length() < 256) {
                        sb.append(line).append(' ');
                    }
                    br.close();
                    String ip = extractIpv4(sb.toString());
                    if (!ip.isEmpty()) return ip;
                }
            } catch (Throwable ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return "";
    }

    private static String extractIpv4(String raw) {
        if (raw == null) return "";
        String[] tokens = raw.replaceAll("[^0-9.]", " ").trim().split("\\s+");
        for (String t : tokens) {
            if (IPV4.matcher(t).matches()) return t;
        }
        return "";
    }
}
