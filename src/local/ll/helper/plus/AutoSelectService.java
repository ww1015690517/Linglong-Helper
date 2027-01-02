package local.ll.helper.plus;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.SharedPreferences;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

public final class AutoSelectService extends AccessibilityService {
    static volatile boolean connected = false;
    static volatile long lastTargetSeenAt = 0L;
    private static final String TARGET_PKG = "com.kingsoft.android.cat";

    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean dialogHandled = false;
    private boolean scheduled = false;
    private long lastHandledAt = 0L;
    private long lastDialogSeenAt = 0L;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        connected = true;
        Watch.log(this, "自动勾选无障碍已连接");
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        connected = false;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        CharSequence pkg = event.getPackageName();
        if (pkg == null || !TARGET_PKG.equals(pkg.toString())) return;
        lastTargetSeenAt = SystemClock.elapsedRealtime();

        SharedPreferences p = getSharedPreferences(Watch.PREF, MODE_PRIVATE);
        boolean pickVault = p.getBoolean("pick_vault", true);
        boolean pickChat = p.getBoolean("pick_chat", true);
        boolean tempActive = isTempUnlockActive(p);
        boolean freeUnlock = p.getBoolean("auto_unlock", false);
        boolean ipUnlock = p.getBoolean("match_pub_ip", false);
        boolean autoUnlock = tempActive || freeUnlock || ipUnlock;
        if (!pickVault && !pickChat && !autoUnlock) return;

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;

        try {
            boolean hasDialog = containsText(root, "剑网3解锁")
                    || (containsText(root, "背包锁及交易锁") && containsText(root, "解锁"));

            long now = SystemClock.elapsedRealtime();
            if (!hasDialog) {
                if (dialogHandled && now - lastDialogSeenAt > 1200L) {
                    dialogHandled = false;
                }
                return;
            }

            lastDialogSeenAt = now;
            if (dialogHandled || scheduled) return;
            if (now - lastHandledAt < 2000L) return;

            // 若弹窗内容（包含请求IP数值及待勾选按钮）已就绪，等 220ms 确保弹窗入场动画与初始状态重置完毕再点仓库锁；否则等 160ms 再复查
            String fullText = collectDialogText(root);
            boolean hasOpts = (!pickVault || findExactText(root, "仓库锁") != null)
                    && (!pickChat || findExactText(root, "聊天锁") != null);
            boolean ready = hasOpts && (!autoUnlock || hasIpData(fullText));
            scheduled = true;
            main.postDelayed(this::processDialog, ready ? 220L : 160L);
        } catch (Throwable e) {
            Watch.log(this, "自动勾选检测异常: " + e.getClass().getSimpleName());
        } finally {
            try {
                root.recycle();
            } catch (Throwable ignored) {
            }
        }
    }

    private void processDialog() {
        scheduled = false;
        SharedPreferences p = getSharedPreferences(Watch.PREF, MODE_PRIVATE);
        boolean pickVault = p.getBoolean("pick_vault", true);
        boolean pickChat = p.getBoolean("pick_chat", true);
        boolean tempActive = isTempUnlockActive(p);
        boolean freeUnlock = p.getBoolean("auto_unlock", false);
        boolean ipUnlock = p.getBoolean("match_pub_ip", false);
        boolean autoUnlock = tempActive || freeUnlock || ipUnlock;
        if (!pickVault && !pickChat && !autoUnlock) return;

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;

        try {
            boolean hasDialog = containsText(root, "剑网3解锁")
                    || (containsText(root, "背包锁及交易锁") && containsText(root, "解锁"));
            if (!hasDialog) return;

            AccessibilityNodeInfo vaultNode = pickVault ? findExactText(root, "仓库锁") : null;
            AccessibilityNodeInfo chatNode = pickChat ? findExactText(root, "聊天锁") : null;
            AccessibilityNodeInfo unlockBtn = autoUnlock ? findDialogUnlockButton(root) : null;
            if (vaultNode == null && chatNode == null && unlockBtn == null) return;
            // 若用户勾选了仓库锁/聊天锁但节点尚未渲染出来，不要直接跳过并点解锁
            if ((pickVault && vaultNode == null) || (pickChat && chatNode == null)) {
                Watch.log(this, "等待仓库锁/聊天锁节点渲染...");
                scheduled = true;
                main.postDelayed(this::processDialog, 120L);
                return;
            }

            dialogHandled = true;
            lastHandledAt = SystemClock.elapsedRealtime();
            lastDialogSeenAt = lastHandledAt;

            String fullText = collectDialogText(root);
            String ipSummary = extractIpSummary(fullText);

            int delay = 20;

            if (vaultNode != null) {
                if (isAlreadySelected(vaultNode)) {
                    Watch.log(this, "仓库锁已处于选中状态，跳过");
                } else {
                    clickOrTap("仓库锁", vaultNode, delay);
                    delay += 45;
                }
            }

            if (chatNode != null) {
                if (isAlreadySelected(chatNode)) {
                    Watch.log(this, "聊天锁已处于选中状态，跳过");
                } else {
                    clickOrTap("聊天锁", chatNode, delay);
                    delay += 45;
                }
            }

            if (autoUnlock && unlockBtn != null) {
                final Rect ur = new Rect();
                unlockBtn.getBoundsInScreen(ur);
                final boolean autoReturn = p.getBoolean("auto_return", true);
                final int unlockDelay = Math.max(delay + 20, 60);

                if (tempActive || freeUnlock) {
                    final String logPrefix = tempActive ? "限时自动解锁生效中，" : "不限IP自动解锁，";
                    main.postDelayed(() -> performUnlockClick(ur, logPrefix, autoReturn), unlockDelay);
                } else {
                    // 仅开启了「同公网 IP 自动解锁」
                    String myIp = PublicIp.getCurrent(this);
                    if (!myIp.isEmpty()) {
                        finishIpCheckedUnlock(myIp, fullText, ipSummary, ur, autoReturn, unlockDelay);
                    } else {
                        Watch.log(this, "等待本机公网IP刷新...");
                        PublicIp.refreshAsync(this, true, () -> {
                            String freshIp = PublicIp.getCurrent(AutoSelectService.this);
                            finishIpCheckedUnlock(freshIp, fullText, ipSummary, ur, autoReturn, 0);
                        });
                    }
                }
            }
        } catch (Throwable e) {
            Watch.log(this, "自动勾选执行异常: " + e.getClass().getSimpleName());
        } finally {
            try {
                root.recycle();
            } catch (Throwable ignored) {
            }
        }
    }

    private void finishIpCheckedUnlock(String myIp, String fullText, String ipSummary,
                                       Rect ur, boolean autoReturn, int unlockDelay) {
        boolean pubIpHit = !myIp.isEmpty() && fullText.contains(myIp);
        if (!pubIpHit) {
            String reason = myIp.isEmpty() ? "未获取到本机公网IP" : "本机=" + myIp;
            Watch.log(this, "IP未匹配，已拦截自动解锁 (" + reason + " | " + ipSummary + ")");
            PublicIp.refreshAsync(this, true, null);
            main.post(() -> Toast.makeText(getApplicationContext(),
                    "请求IP与本机不一致，请手动核对！", Toast.LENGTH_LONG).show());
            return;
        }
        final String logPrefix = "同公网IP匹配(" + myIp + ")，";
        if (unlockDelay <= 0) {
            performUnlockClick(ur, logPrefix, autoReturn);
        } else {
            main.postDelayed(() -> performUnlockClick(ur, logPrefix, autoReturn), unlockDelay);
        }
    }

    private void clickOrTap(String label, AccessibilityNodeInfo node, int delayMs) {
        final Rect r = new Rect();
        node.getBoundsInScreen(r);
        int sw = getResources().getDisplayMetrics().widthPixels;
        boolean directClickable = node.isClickable();
        AccessibilityNodeInfo parent = node.getParent();
        Rect pr = new Rect();
        boolean parentSmallClickable = false;
        if (parent != null) {
            parent.getBoundsInScreen(pr);
            parentSmallClickable = parent.isClickable()
                    && !pr.isEmpty()
                    && pr.width() < sw * 0.75f
                    && pr.height() < 320;
        }
        Watch.log(this, "目标[" + label + "] bounds=" + r.toShortString()
                + " click=" + directClickable + " pClick=" + parentSmallClickable);

        // 先尝试精准 ACTION_CLICK（如果延迟为 0）；有延迟时用 re-find + ACTION_CLICK 或手势点击
        if (delayMs <= 0) {
            if (directClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                Watch.log(this, "ACTION_CLICK 成功: " + label);
                return;
            }
            if (parentSmallClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                Watch.log(this, "父节点 ACTION_CLICK 成功: " + label);
                return;
            }
            scheduleTap(label, r.centerX(), r.centerY(), 0);
        } else {
            main.postDelayed(() -> {
                AccessibilityNodeInfo freshRoot = getRootInActiveWindow();
                if (freshRoot != null) {
                    try {
                        AccessibilityNodeInfo fresh = findExactText(freshRoot, label);
                        if (fresh != null) {
                            if (trySmallActionClick(label, fresh)) return;
                            Rect fr = new Rect();
                            fresh.getBoundsInScreen(fr);
                            if (!fr.isEmpty()) {
                                scheduleTap(label, fr.centerX(), fr.centerY(), 0);
                                return;
                            }
                        }
                    } finally {
                        try {
                            freshRoot.recycle();
                        } catch (Throwable ignored) {
                        }
                    }
                }
                scheduleTap(label, r.centerX(), r.centerY(), 0);
            }, delayMs);
        }
    }

    private void performUnlockClick(Rect fallbackBounds, String logPrefix, boolean autoReturn) {
        AccessibilityNodeInfo freshRoot = getRootInActiveWindow();
        boolean clicked = false;
        if (freshRoot != null) {
            try {
                AccessibilityNodeInfo btn = findDialogUnlockButton(freshRoot);
                if (btn != null) {
                    if (trySmallActionClick("解锁", btn)) {
                        Watch.log(this, logPrefix + "已自动点击「解锁」");
                        clicked = true;
                    } else {
                        Rect fr = new Rect();
                        btn.getBoundsInScreen(fr);
                        if (!fr.isEmpty()) {
                            scheduleTap("解锁", fr.centerX(), fr.centerY(), 0);
                            Watch.log(this, logPrefix + "已手势点击「解锁」");
                            clicked = true;
                        }
                    }
                }
            } finally {
                try {
                    freshRoot.recycle();
                } catch (Throwable ignored) {
                }
            }
        }
        if (!clicked && fallbackBounds != null && !fallbackBounds.isEmpty()) {
            scheduleTap("解锁", fallbackBounds.centerX(), fallbackBounds.centerY(), 0);
            Watch.log(this, logPrefix + "已兜底点击「解锁」");
            clicked = true;
        }
        if (clicked && autoReturn) {
            scheduleReturnAfterUnlock();
        }
    }

    private void scheduleReturnAfterUnlock() {
        // 先等 550ms 确保密保锁完成解锁请求，再尝试返回原界面；若被残留弹窗或双按退出拦截，补退一次，最后兜底回桌面
        main.postDelayed(() -> {
            if (!isTargetForeground()) return;
            performGlobalAction(GLOBAL_ACTION_BACK);
            main.postDelayed(() -> {
                if (!isTargetForeground()) return;
                performGlobalAction(GLOBAL_ACTION_BACK);
                main.postDelayed(() -> {
                    if (!isTargetForeground()) return;
                    performGlobalAction(GLOBAL_ACTION_HOME);
                    Watch.log(this, "解锁完成，已返回桌面");
                }, 320L);
            }, 280L);
        }, 550L);
    }

    private boolean isTargetForeground() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        try {
            CharSequence pkg = root.getPackageName();
            return pkg != null && TARGET_PKG.equals(pkg.toString());
        } finally {
            try {
                root.recycle();
            } catch (Throwable ignored) {
            }
        }
    }

    private boolean trySmallActionClick(String label, AccessibilityNodeInfo node) {
        int sw = getResources().getDisplayMetrics().widthPixels;
        AccessibilityNodeInfo cur = node;
        for (int i = 0; i < 3 && cur != null; i++) {
            Rect r = new Rect();
            cur.getBoundsInScreen(r);
            if (cur.isClickable() && !r.isEmpty() && r.width() < sw * 0.75f && r.height() < 320) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    Watch.log(this, "ACTION_CLICK 成功: " + label + " (层" + i + ")");
                    return true;
                }
            }
            cur = cur.getParent();
        }
        return false;
    }

    static boolean isTempUnlockActive(SharedPreferences p) {
        return p != null && System.currentTimeMillis() < p.getLong("temp_unlock_until", 0L);
    }

    private static boolean hasIpData(String fullText) {
        if (fullText == null) return false;
        int idx = fullText.indexOf("请求IP");
        if (idx < 0) return false;
        String tail = fullText.substring(idx);
        return tail.contains(".") || tail.contains("(") || tail.contains("（");
    }

    private static String extractIpSummary(String fullText) {
        if (fullText == null) return "";
        int idx = fullText.indexOf("请求IP");
        if (idx >= 0) {
            String sub = fullText.substring(idx).trim();
            int end = sub.indexOf("背包锁");
            if (end > 0) sub = sub.substring(0, end).trim();
            if (sub.length() > 48) sub = sub.substring(0, 48);
            return sub;
        }
        return fullText.length() > 48 ? fullText.substring(0, 48) : fullText;
    }

    private AccessibilityNodeInfo findDialogUnlockButton(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo reject = findExactText(root, "拒绝");
        Rect rejectRect = new Rect();
        if (reject != null) reject.getBoundsInScreen(rejectRect);
        return findUnlockMatchingRow(root, rejectRect);
    }

    private AccessibilityNodeInfo findUnlockMatchingRow(AccessibilityNodeInfo node, Rect rejectRect) {
        if (node == null) return null;
        CharSequence t = node.getText();
        if (t != null && "解锁".equals(t.toString().trim())) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (!r.isEmpty()) {
                if (!rejectRect.isEmpty()) {
                    if (Math.abs(r.centerY() - rejectRect.centerY()) < 140
                            && r.centerX() > rejectRect.centerX()) {
                        return node;
                    }
                } else {
                    int h = getResources().getDisplayMetrics().heightPixels;
                    int w = getResources().getDisplayMetrics().widthPixels;
                    if (r.centerY() < h * 0.85f && r.centerX() > w / 2) {
                        return node;
                    }
                }
            }
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo hit = findUnlockMatchingRow(node.getChild(i), rejectRect);
            if (hit != null) return hit;
        }
        return null;
    }

    private void scheduleTap(final String label, final int x, final int y, int delayMs) {
        if (Build.VERSION.SDK_INT < 24 || x <= 0 || y <= 0) return;
        Runnable r = () -> {
            try {
                Path path = new Path();
                path.moveTo(x, y);
                path.lineTo(x + 1, y);
                GestureDescription.StrokeDescription stroke =
                        new GestureDescription.StrokeDescription(path, 0, 80);
                boolean ok = dispatchGesture(
                        new GestureDescription.Builder().addStroke(stroke).build(),
                        new GestureResultCallback() {
                            @Override
                            public void onCompleted(GestureDescription gd) {
                                Watch.log(AutoSelectService.this, "手势完成: " + label + " (" + x + "," + y + ")");
                            }

                            @Override
                            public void onCancelled(GestureDescription gd) {
                                Watch.log(AutoSelectService.this, "手势被取消: " + label + " (" + x + "," + y + ")");
                            }
                        }, null);
                if (!ok) {
                    Watch.log(AutoSelectService.this, "手势提交失败: " + label);
                }
            } catch (Throwable e) {
                Watch.log(AutoSelectService.this, "手势异常: " + label + " " + e.getClass().getSimpleName());
            }
        };
        if (delayMs <= 0) {
            main.post(r);
        } else {
            main.postDelayed(r, delayMs);
        }
    }

    private static boolean isAlreadySelected(AccessibilityNodeInfo node) {
        return node != null && (node.isSelected() || node.isChecked());
    }

    private static boolean containsText(AccessibilityNodeInfo node, String target) {
        if (node == null) return false;
        CharSequence t = node.getText();
        if (t != null && t.toString().contains(target)) return true;
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            if (containsText(node.getChild(i), target)) return true;
        }
        return false;
    }

    private static AccessibilityNodeInfo findExactText(AccessibilityNodeInfo node, String target) {
        if (node == null) return null;
        CharSequence t = node.getText();
        if (t != null && target.equals(t.toString().trim())) return node;
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo hit = findExactText(node.getChild(i), target);
            if (hit != null) return hit;
        }
        return null;
    }

    private static String collectDialogText(AccessibilityNodeInfo node) {
        StringBuilder sb = new StringBuilder();
        collectTextRec(node, sb);
        return sb.toString();
    }

    private static void collectTextRec(AccessibilityNodeInfo node, StringBuilder sb) {
        if (node == null || sb.length() > 1000) return;
        CharSequence t = node.getText();
        if (t != null && t.length() > 0) {
            sb.append(t).append(' ');
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            collectTextRec(node.getChild(i), sb);
        }
    }
}
