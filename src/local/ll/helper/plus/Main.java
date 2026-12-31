package local.ll.helper.plus;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.text.InputType;
import android.view.Gravity;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public final class Main extends Activity {
    private static final int BLUE = 0xff125ece;
    private static final int INK = 0xff132034;
    private static final int MUTED = 0xff6b7a90;

    private SharedPreferences p;
    private LinearLayout box;
    private TextView status;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refresh();
            if (AutoSelectService.isTempUnlockActive(p)) {
                uiHandler.postDelayed(this, 1000L);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        p = getSharedPreferences(Watch.PREF, MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xffffffff);
        scroll.setFillViewport(true);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(
                    insets.getSystemWindowInsetLeft(),
                    insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),
                    insets.getSystemWindowInsetBottom()
            );
            return insets;
        });

        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(24));
        scroll.addView(box, new ScrollView.LayoutParams(-1, -2));

        TextView title = new TextView(this);
        title.setText("玲珑助手 Plus 1.7");
        title.setTextSize(21);
        title.setTextColor(INK);
        title.getPaint().setFakeBoldText(true);
        box.addView(title);

        TextView tip = label("独立轻量版 · 仅响应「玲珑密保锁」解锁请求，纯事件触发低功耗。请在密保锁内核对来源后手动确认。", 12, MUTED);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.topMargin = dp(6);
        box.addView(tip, tlp);

        Switch swOn = new Switch(this);
        swOn.setText("监听解锁请求");
        swOn.setTextSize(15);
        swOn.setTextColor(INK);
        swOn.setChecked(p.getBoolean("on", true));
        swOn.setOnCheckedChangeListener((b, on) -> {
            p.edit().putBoolean("on", on).apply();
            KeepAliveService.sync(this);
            refresh();
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(14);
        box.addView(swOn, slp);

        Switch swKa = new Switch(this);
        swKa.setText("常驻防冻结（防止系统后台冻结导致不弹）");
        swKa.setTextSize(14);
        swKa.setTextColor(INK);
        swKa.setChecked(p.getBoolean("keepalive", true));
        swKa.setOnCheckedChangeListener((b, on) -> {
            p.edit().putBoolean("keepalive", on).apply();
            KeepAliveService.sync(this);
            refresh();
        });
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(-1, -2);
        klp.topMargin = dp(8);
        box.addView(swKa, klp);

        TextView pickTitle = label("弹出后自动操作（需开启下方无障碍）", 13, MUTED);
        LinearLayout.LayoutParams ptlp = new LinearLayout.LayoutParams(-1, -2);
        ptlp.topMargin = dp(12);
        box.addView(pickTitle, ptlp);

        LinearLayout pickRow = new LinearLayout(this);
        pickRow.setOrientation(LinearLayout.HORIZONTAL);
        CheckBox cbVault = new CheckBox(this);
        cbVault.setText("仓库锁");
        cbVault.setChecked(p.getBoolean("pick_vault", true));
        cbVault.setOnCheckedChangeListener((b, c) -> {
            p.edit().putBoolean("pick_vault", c).apply();
            refresh();
        });
        pickRow.addView(cbVault, new LinearLayout.LayoutParams(0, -2, 1f));

        CheckBox cbChat = new CheckBox(this);
        cbChat.setText("聊天锁");
        cbChat.setChecked(p.getBoolean("pick_chat", true));
        cbChat.setOnCheckedChangeListener((b, c) -> {
            p.edit().putBoolean("pick_chat", c).apply();
            refresh();
        });
        pickRow.addView(cbChat, new LinearLayout.LayoutParams(0, -2, 1f));
        box.addView(pickRow, new LinearLayout.LayoutParams(-1, -2));

        CheckBox cbMatchPubIp = new CheckBox(this);
        cbMatchPubIp.setText("仅同公网 IP 时自动解锁（路由器重拨自动同步）");
        cbMatchPubIp.setChecked(p.getBoolean("match_pub_ip", true));
        cbMatchPubIp.setOnCheckedChangeListener((b, c) -> {
            p.edit().putBoolean("match_pub_ip", c).apply();
            if (c) PublicIp.refreshAsync(this, true, this::refresh);
            refresh();
        });
        LinearLayout.LayoutParams mplp = new LinearLayout.LayoutParams(-1, -2);
        mplp.leftMargin = dp(22);

        CheckBox cbAutoUnlock = new CheckBox(this);
        cbAutoUnlock.setText("自动点击「解锁」（总开关，默认关闭）");
        cbAutoUnlock.setTextColor(0xffb45309);
        boolean initAutoUnlock = p.getBoolean("auto_unlock", false);
        cbAutoUnlock.setChecked(initAutoUnlock);
        cbMatchPubIp.setEnabled(initAutoUnlock);
        cbMatchPubIp.setAlpha(initAutoUnlock ? 1f : 0.45f);
        cbAutoUnlock.setOnCheckedChangeListener((b, c) -> {
            if (!c) {
                p.edit().putBoolean("auto_unlock", false).apply();
                cbMatchPubIp.setEnabled(false);
                cbMatchPubIp.setAlpha(0.45f);
                refresh();
                return;
            }
            if (p.getBoolean("auto_unlock", false)) return;
            new AlertDialog.Builder(this)
                    .setTitle("安全提示")
                    .setMessage("开启后，收到剑网3解锁弹窗时会自动点击「解锁」。建议保持下方「仅同公网 IP 时自动解锁」开启，确认开启吗？")
                    .setPositiveButton("确认开启", (d, w) -> {
                        p.edit().putBoolean("auto_unlock", true).apply();
                        cbMatchPubIp.setEnabled(true);
                        cbMatchPubIp.setAlpha(1f);
                        refresh();
                    })
                    .setNegativeButton("取消", (d, w) -> {
                        cbAutoUnlock.setChecked(false);
                        cbMatchPubIp.setEnabled(false);
                        cbMatchPubIp.setAlpha(0.45f);
                        refresh();
                    })
                    .setOnCancelListener(d -> {
                        cbAutoUnlock.setChecked(false);
                        cbMatchPubIp.setEnabled(false);
                        cbMatchPubIp.setAlpha(0.45f);
                        refresh();
                    })
                    .show();
        });
        box.addView(cbAutoUnlock, new LinearLayout.LayoutParams(-1, -2));
        box.addView(cbMatchPubIp, mplp);

        TextView tempTitle = label("限时自动解锁（支持加速器、流量不同IP情况，到期恢复手动）", 12, MUTED);
        LinearLayout.LayoutParams ttlp = new LinearLayout.LayoutParams(-1, -2);
        ttlp.topMargin = dp(8);
        box.addView(tempTitle, ttlp);

        LinearLayout tempRow = new LinearLayout(this);
        tempRow.setOrientation(LinearLayout.HORIZONTAL);
        tempRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(-1, dp(36));
        trlp.topMargin = dp(6);
        box.addView(tempRow, trlp);

        EditText etMin = new EditText(this);
        etMin.setSingleLine(true);
        etMin.setInputType(InputType.TYPE_CLASS_NUMBER);
        etMin.setGravity(Gravity.CENTER);
        etMin.setTextSize(13);
        etMin.setTextColor(INK);
        etMin.setHint("分钟");
        etMin.setText(String.valueOf(p.getInt("temp_minutes", 5)));
        etMin.setPadding(dp(8), 0, dp(8), 0);
        GradientDrawable mbg = new GradientDrawable();
        mbg.setCornerRadius(dp(99));
        mbg.setColor(0xfff7f9fc);
        mbg.setStroke(dp(1), 0xffdbe3ee);
        etMin.setBackground(mbg);
        tempRow.addView(etMin, new LinearLayout.LayoutParams(dp(64), -1));

        TextView unit = label(" 分钟", 12, MUTED);
        tempRow.addView(unit, new LinearLayout.LayoutParams(-2, -2));

        TextView bStart = pillBtn("开启限时", 0xffffffff, BLUE, 12, 36);
        bStart.setOnClickListener(v -> {
            String raw = etMin.getText() == null ? "" : etMin.getText().toString().trim();
            int mins = 0;
            try {
                mins = Integer.parseInt(raw);
            } catch (Throwable ignored) {
            }
            if (mins < 1 || mins > 1440) {
                Toast.makeText(this, "请输入 1 ~ 1440 之间的分钟数", Toast.LENGTH_SHORT).show();
                return;
            }
            final int finalMins = mins;
            new AlertDialog.Builder(this)
                    .setTitle("安全提示")
                    .setMessage("确认开启 " + finalMins + " 分钟限时自动解锁吗？\n\n倒计时内将跳过公网 IP 校验直接自动点击「解锁」（支持加速器、流量等不同 IP 情况），到期后自动恢复原设置。")
                    .setPositiveButton("确认开启", (d, w) -> {
                        p.edit().putInt("temp_minutes", finalMins).apply();
                        startTempUnlock(finalMins);
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
        LinearLayout.LayoutParams bslp = new LinearLayout.LayoutParams(0, -1, 1f);
        bslp.leftMargin = dp(8);
        tempRow.addView(bStart, bslp);

        TextView bOff = pillBtn("立即停止", 0xffb91c1c, 0xfffee2e2, 12, 36);
        bOff.setOnClickListener(v -> stopTempUnlock());
        LinearLayout.LayoutParams bofflp = new LinearLayout.LayoutParams(0, -1, 1f);
        bofflp.leftMargin = dp(8);
        tempRow.addView(bOff, bofflp);

        CheckBox cbAutoReturn = new CheckBox(this);
        cbAutoReturn.setText("自动解锁后返回原界面 / 桌面");
        cbAutoReturn.setChecked(p.getBoolean("auto_return", true));
        cbAutoReturn.setOnCheckedChangeListener((b, c) -> {
            p.edit().putBoolean("auto_return", c).apply();
            refresh();
        });
        LinearLayout.LayoutParams arlp = new LinearLayout.LayoutParams(-1, -2);
        arlp.topMargin = dp(6);
        box.addView(cbAutoReturn, arlp);

        addActionRow("设置通知使用权", () -> openIntent(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)),
                "开启自动勾选(无障碍)", () -> openIntent(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        addActionRow("上层悬浮窗权限", () -> {
                    Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName()));
                    openIntent(i);
                },
                "应用信息与省电", () -> {
                    Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + getPackageName()));
                    openIntent(i);
                });

        addActionRow("测试打开密保锁", () -> {
                    String t = Watch.target(this, true);
                    if (t.isEmpty()) Toast.makeText(this, "未找到「玲珑密保锁」", Toast.LENGTH_SHORT).show();
                    else Watch.launch(this, t, null);
                    refresh();
                },
                "清空日志", () -> {
                    p.edit().remove("log").apply();
                    refresh();
                });

        status = label("", 12, 0xff334155);
        status.setPadding(dp(12), dp(12), dp(12), dp(12));
        status.setTextIsSelectable(true);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setCornerRadius(dp(12));
        sbg.setColor(0xfff7f9fc);
        status.setBackground(sbg);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(-1, -2);
        stlp.topMargin = dp(14);
        box.addView(status, stlp);

        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0) {
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
                }
            } catch (Throwable ignored) {
            }
        }
        KeepAliveService.sync(this);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        KeepAliveService.sync(this);
        PublicIp.refreshAsync(this, false, this::refresh);
        refresh();
        uiHandler.removeCallbacks(ticker);
        if (AutoSelectService.isTempUnlockActive(p)) {
            uiHandler.postDelayed(ticker, 1000L);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiHandler.removeCallbacks(ticker);
    }

    private void startTempUnlock(int minutes) {
        long until = System.currentTimeMillis() + minutes * 60_000L;
        p.edit().putLong("temp_unlock_until", until).apply();
        Watch.log(this, "已开启限时自动解锁 (" + minutes + " 分钟)");
        Toast.makeText(this, "已开启 " + minutes + " 分钟限时自动解锁", Toast.LENGTH_SHORT).show();
        uiHandler.removeCallbacks(ticker);
        uiHandler.postDelayed(ticker, 1000L);
        refresh();
    }

    private void stopTempUnlock() {
        p.edit().remove("temp_unlock_until").apply();
        uiHandler.removeCallbacks(ticker);
        Watch.log(this, "已关闭限时自动解锁");
        Toast.makeText(this, "已关闭限时自动解锁", Toast.LENGTH_SHORT).show();
        refresh();
    }

    private void addActionRow(String leftTxt, Runnable leftAct, String rightTxt, Runnable rightAct) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, dp(38));
        rlp.topMargin = dp(10);
        box.addView(row, rlp);

        TextView l = pillBtn(leftTxt, BLUE, 0xffeaf3ff, 13, 38);
        l.setOnClickListener(v -> leftAct.run());
        row.addView(l, new LinearLayout.LayoutParams(0, -1, 1f));

        TextView r = pillBtn(rightTxt, BLUE, 0xffeaf3ff, 13, 38);
        r.setOnClickListener(v -> rightAct.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
        lp.leftMargin = dp(10);
        row.addView(r, lp);
    }

    private void openIntent(Intent i) {
        try {
            startActivity(i);
        } catch (Throwable e) {
            Toast.makeText(this, "系统未提供此入口", Toast.LENGTH_SHORT).show();
        }
    }

    private void refresh() {
        boolean on = p.getBoolean("on", true);
        boolean granted = false;
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && Build.VERSION.SDK_INT >= 27) {
                granted = nm.isNotificationListenerAccessGranted(new ComponentName(this, Watch.class));
            }
        } catch (Throwable ignored) {
        }
        boolean overlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
        String targetPkg = Watch.target(this, false);
        String log = p.getString("log", "");
        StringBuilder sb = new StringBuilder();
        String pubIp = PublicIp.getDisplayIp(this);
        boolean matchPubIp = p.getBoolean("match_pub_ip", true);
        long remainMs = p.getLong("temp_unlock_until", 0L) - System.currentTimeMillis();
        String tempStr;
        if (remainMs > 0) {
            long sec = (remainMs + 999) / 1000;
            tempStr = (sec / 60) + "分" + (sec % 60) + "秒后自动关闭";
        } else {
            tempStr = "未开启";
        }
        sb.append("助手开关：").append(on ? "开" : "关")
                .append("  ·  监听服务：").append(Watch.connected ? "已连接" : "未连接")
                .append("\n通知使用权：").append(granted ? "已授予" : "尚未授予")
                .append("  ·  上层权限：").append(overlay ? "已开启" : "未开启")
                .append("\n防冻结保活：").append(KeepAliveService.running ? "运行中" : "未运行")
                .append("  ·  自动勾选无障碍：").append(AutoSelectService.connected ? "已开启" : "未开启")
                .append("\n自动点解锁：").append(p.getBoolean("auto_unlock", false) ? "已开启" : "关闭")
                .append("  ·  解锁后返回：").append(p.getBoolean("auto_return", true) ? "开" : "关")
                .append("\n限时自动解锁：").append(tempStr)
                .append("\n同公网IP放行：").append(matchPubIp ? "开" : "关")
                .append("  ·  本机IP：").append(pubIp.isEmpty() ? "获取中…" : pubIp)
                .append("\n目标应用：").append(targetPkg.isEmpty() ? "未找到" : targetPkg)
                .append("\n\n最近记录\n").append(log.isEmpty() ? "暂无" : log);
        status.setText(sb.toString());
    }

    private TextView label(String text, int sp, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        return tv;
    }

    private TextView pillBtn(String text, int fg, int bgColor, int sp, int heightDp) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(fg);
        tv.getPaint().setFakeBoldText(true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), 0, dp(12), 0);
        tv.setHeight(dp(heightDp));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(99));
        bg.setColor(bgColor);
        tv.setBackground(bg);
        return tv;
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}
