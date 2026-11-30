package com.hongguo.autoswipe;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Core AccessibilityService for Hongguo Short Drama — v2.0.
 * Default MODE_AD_ONLY:
 * - Zero interference during normal episode playback (Hongguo auto-advances episodes natively)
 * - Automatically detects & handles feed ads, swipe-to-continue prompts, and countdown/interstitial ads
 * - Retries swipe cleanly if an ad temporarily blocks swiping for the first few seconds
 * - Auto-collapses into a freely draggable translucent mini orb while running
 */
public final class AutoSwipeService extends AccessibilityService {

    private static final String TAG = "HongguoSwipe";
    private static volatile AutoSwipeService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private final LinkedList<String> recentLogs = new LinkedList<>();
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.CHINA);

    private Prefs prefs;
    private FloatingPanel floatingPanel;
    private WindowManager wm;

    private boolean isRunning = false;
    private long runningStartMs = 0L;
    private long timerCycleStartMs = 0L;
    private long lastSwipeMs = 0L;
    private long lastClickSkipMs = 0L;
    private long feedAdFirstSeenMs = 0L;
    private long countdownClearedAtMs = 0L;
    private boolean wasInCountdownAd = false;
    private int currentJitterSec = 0;

    private int lastKnownWinW = 0;
    private int lastKnownWinH = 0;
    private int adHandledCount = 0;
    private int timerSwipeCount = 0;

    private String currentForegroundPkg = "";
    private String lastSummaryLine = "等待进入红果短剧";
    private String lastSampleTexts = "";

    private static final long TICK_INTERVAL_MS = 850L;
    private static final long SWIPE_COOLDOWN_MS = 3200L;

    public static AutoSwipeService getInstance() {
        return instance;
    }

    public static boolean isServiceConnected() {
        return instance != null;
    }

    public boolean isRunning() {
        return isRunning;
    }

    public String getDiagnosticDump() {
        StringBuilder sb = new StringBuilder();
        sb.append("当前前台: ").append(currentForegroundPkg.isEmpty() ? "(未知)" : currentForegroundPkg)
          .append(" (").append(lastKnownWinW).append("x").append(lastKnownWinH).append(")\n");
        sb.append("状态: ").append(isRunning ? "运行中" : "已暂停")
          .append(" | 已处理广告: ").append(adHandledCount).append(" 次");
        if (timerSwipeCount > 0) sb.append(" | 定时滑: ").append(timerSwipeCount).append(" 次");
        sb.append("\n");
        sb.append("当前识别: ").append(lastSummaryLine).append("\n");
        if (!lastSampleTexts.isEmpty()) {
            sb.append("文本样本: ").append(lastSampleTexts).append("\n");
        }
        sb.append("--- 最近日志 ---\n");
        synchronized (recentLogs) {
            for (String line : recentLogs) {
                sb.append(line).append("\n");
            }
        }
        return sb.toString();
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        prefs = new Prefs(this);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);

        floatingPanel = new FloatingPanel(this, prefs, new FloatingPanel.Listener() {
            @Override
            public void onToggleRunning() {
                toggleRunning();
            }

            @Override
            public void onManualSwipe() {
                addLog("手动触发测试上滑");
                performHumanSwipeUp();
                resetTransientAdState();
            }

            @Override
            public void onToggleMode() {
                int next = (prefs.getMode() == Prefs.MODE_AD_ONLY) ? Prefs.MODE_TIMER : Prefs.MODE_AD_ONLY;
                prefs.setMode(next);
                addLog("切换模式 -> " + (next == Prefs.MODE_AD_ONLY ? "专注划广告" : "纯定时上滑"));
                timerCycleStartMs = SystemClock.elapsedRealtime();
                resetTransientAdState();
                refreshFloatingUi();
            }

            @Override
            public void onAdjustParam(int step) {
                if (prefs.getMode() == Prefs.MODE_AD_ONLY) {
                    prefs.setFeedAdWaitSec(prefs.getFeedAdWaitSec() + step);
                    addLog("调整信息流广告停留 -> " + prefs.getFeedAdWaitSec() + "s");
                } else {
                    prefs.setIntervalSec(prefs.getIntervalSec() + step * 10);
                    addLog("调整定时上滑间隔 -> " + prefs.getIntervalSec() + "s");
                }
                refreshFloatingUi();
            }

            @Override
            public void onOpenApp() {
                Intent it = new Intent(AutoSwipeService.this, MainActivity.class);
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(it);
            }
        });

        if (prefs.isShowFloating()) {
            floatingPanel.show();
        }
        addLog("无障碍服务已连接 (v2.1 专注划广告+直播卡片识别)");
        handler.removeCallbacks(tickRunnable);
        handler.postDelayed(tickRunnable, 400L);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            CharSequence pkg = event.getPackageName();
            if (pkg != null) {
                String pkgStr = pkg.toString();
                if (!pkgStr.equals(getPackageName())
                        && !pkgStr.equals("com.android.systemui")
                        && !pkgStr.contains("inputmethod")) {
                    if (!pkgStr.equals(currentForegroundPkg)) {
                        currentForegroundPkg = pkgStr;
                        if (Prefs.TARGET_PACKAGE.equals(pkgStr)) {
                            addLog("进入红果短剧");
                            resetTransientAdState();
                        }
                        updateFloatingVisibility();
                    }
                }
            }
        }
    }

    @Override
    public void onInterrupt() {
        addLog("服务被系统中断");
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (floatingPanel != null) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (floatingPanel != null) floatingPanel.clampToScreen();
                }
            }, 350L);
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        if (floatingPanel != null) {
            floatingPanel.hide();
        }
        instance = null;
    }

    public void toggleRunning() {
        setRunning(!isRunning);
    }

    public void setRunning(boolean enable) {
        isRunning = enable;
        if (enable) {
            runningStartMs = SystemClock.elapsedRealtime();
            timerCycleStartMs = runningStartMs;
            currentJitterSec = computeJitter();
            resetTransientAdState();
            addLog("开始守护 (" + (prefs.getMode() == Prefs.MODE_AD_ONLY ? "专注划广告" : "纯定时上滑") + ")");
            if (prefs.isAutoCollapseOrb() && floatingPanel != null && floatingPanel.isAttached()) {
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (isRunning && floatingPanel != null && floatingPanel.isAttached()) {
                            floatingPanel.setCollapsedToOrb(true);
                        }
                    }
                }, 350L);
            }
        } else {
            addLog("已暂停");
        }
        refreshFloatingUi();
    }

    public void applySettingsChanged() {
        if (floatingPanel != null) {
            if (prefs.isShowFloating() && !floatingPanel.isAttached()) {
                floatingPanel.show();
            } else if (!prefs.isShowFloating() && floatingPanel.isAttached()) {
                floatingPanel.hide();
            }
            updateFloatingVisibility();
        }
        currentJitterSec = computeJitter();
        refreshFloatingUi();
    }

    private void updateFloatingVisibility() {
        if (floatingPanel == null || !floatingPanel.isAttached()) return;
        boolean inTarget = Prefs.TARGET_PACKAGE.equals(currentForegroundPkg);
        if (prefs.isAutoHideOutside()) {
            floatingPanel.setVisible(inTarget || getPackageName().equals(currentForegroundPkg));
        } else {
            floatingPanel.setVisible(true);
            floatingPanel.setDimmed(!inTarget && prefs.isOnlyHongguo());
        }
    }

    private void resetTransientAdState() {
        feedAdFirstSeenMs = 0L;
        wasInCountdownAd = false;
        countdownClearedAtMs = 0L;
    }

    private int computeJitter() {
        if (!prefs.isRandomJitter()) return 0;
        return random.nextInt(7) - 2;
    }

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            try {
                onTick();
            } catch (Throwable t) {
                addLog("异常: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            }
            handler.postDelayed(this, TICK_INTERVAL_MS);
        }
    };

    private AccessibilityNodeInfo acquireAppRootNode() {
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null && !windows.isEmpty()) {
                AccessibilityNodeInfo fallbackAppRoot = null;
                for (AccessibilityWindowInfo win : windows) {
                    if (win == null) continue;
                    if (win.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                    AccessibilityNodeInfo r = win.getRoot();
                    if (r == null) continue;
                    CharSequence pkg = r.getPackageName();
                    String pkgStr = pkg != null ? pkg.toString() : "";
                    if (Prefs.TARGET_PACKAGE.equals(pkgStr)) {
                        if (fallbackAppRoot != null) fallbackAppRoot.recycle();
                        return r;
                    }
                    if (fallbackAppRoot == null && !pkgStr.equals(getPackageName())) {
                        fallbackAppRoot = r;
                    } else {
                        r.recycle();
                    }
                }
                if (fallbackAppRoot != null) {
                    return fallbackAppRoot;
                }
            }
        } catch (Throwable ignored) {}
        return getRootInActiveWindow();
    }

    private ScreenAnalyzer.Snapshot captureCurrentSnapshot() {
        AccessibilityNodeInfo root = acquireAppRootNode();
        if (root == null) return null;
        try {
            CharSequence rPkg = root.getPackageName();
            if (rPkg != null) {
                String rPkgStr = rPkg.toString();
                if (!rPkgStr.equals(getPackageName()) && !rPkgStr.equals("com.android.systemui")) {
                    if (!rPkgStr.equals(currentForegroundPkg)) {
                        currentForegroundPkg = rPkgStr;
                        updateFloatingVisibility();
                    }
                }
            }
            boolean inHongguo = Prefs.TARGET_PACKAGE.equals(currentForegroundPkg);
            if (!inHongguo && prefs.isOnlyHongguo()) {
                lastSummaryLine = "不在红果短剧(" + currentForegroundPkg + ")";
                return null;
            }
            DisplayMetrics dm = getDisplayMetrics();
            ScreenAnalyzer.Snapshot snap = ScreenAnalyzer.analyze(root, dm.widthPixels, dm.heightPixels);
            lastKnownWinW = snap.screenWidth;
            lastKnownWinH = snap.screenHeight;
            lastSummaryLine = snap.toSummaryLine();
            StringBuilder sample = new StringBuilder();
            int limit = Math.min(10, snap.sampleTexts.size());
            for (int i = 0; i < limit; i++) {
                if (i > 0) sample.append(" | ");
                sample.append(snap.sampleTexts.get(i));
            }
            lastSampleTexts = sample.toString();
            return snap;
        } finally {
            root.recycle();
        }
    }

    private void onTick() {
        long now = SystemClock.elapsedRealtime();
        ScreenAnalyzer.Snapshot snap = captureCurrentSnapshot();
        boolean inHongguo = Prefs.TARGET_PACKAGE.equals(currentForegroundPkg);

        if (!isRunning) {
            updateFloating(Color.parseColor("#9CA3AF"), inHongguo ? "待机" : "已暂停", "⏸", lastSummaryLine);
            return;
        }

        // Sleep timer check
        int sleepMin = prefs.getSleepMinutes();
        if (sleepMin > 0 && (now - runningStartMs) >= sleepMin * 60_000L) {
            isRunning = false;
            addLog("到达定时关闭(" + sleepMin + "分钟)，已自动停止");
            updateFloating(Color.parseColor("#9CA3AF"), "已定时停", "停", "已达" + sleepMin + "分钟定时关闭");
            return;
        }

        // Foreground package guard
        if (prefs.isOnlyHongguo() && !inHongguo) {
            updateFloating(Color.parseColor("#F59E0B"), "等待红果", "等", "切回红果短剧后自动继续");
            return;
        }

        // Cooldown right after a swipe
        if (now - lastSwipeMs < SWIPE_COOLDOWN_MS) {
            updateFloating(Color.parseColor("#F59E0B"), "切换中", "↑", lastSummaryLine);
            return;
        }

        // === MODE 1: PURE TIMER ===
        if (prefs.getMode() == Prefs.MODE_TIMER) {
            int targetSec = Math.max(5, prefs.getIntervalSec() + currentJitterSec);
            int elapsedSec = (int) ((now - timerCycleStartMs) / 1000L);
            int remainSec = Math.max(0, targetSec - elapsedSec);
            updateFloating(Color.parseColor("#22C55E"), "定时 " + remainSec + "s",
                    String.valueOf(remainSec), "纯定时模式 | " + lastSummaryLine);
            if (elapsedSec >= targetSec) {
                addLog("定时上滑(" + elapsedSec + "s)");
                performHumanSwipeUp();
                timerSwipeCount++;
                timerCycleStartMs = now;
                currentJitterSec = computeJitter();
            }
            return;
        }

        // === MODE 0 (DEFAULT): AD-ONLY GUARD ===
        // Never touch screen during normal drama playback; only act when ads or blocking popups appear.
        if (snap != null) {
            // 1. Countdown / Interstitial Ad
            if (snap.isCountdownAd) {
                feedAdFirstSeenMs = 0L;
                wasInCountdownAd = true;
                if (snap.countdownRemainingSec > 0) {
                    countdownClearedAtMs = 0L;
                    updateFloating(Color.parseColor("#F59E0B"), "广告 " + snap.countdownRemainingSec + "s",
                            "广" + snap.countdownRemainingSec,
                            "等待广告倒计时(" + snap.adReason + ")");
                    return;
                }
                // Countdown reached 0 or finished -> try safe Skip/Close button first
                if (prefs.isAutoClickSkip() && snap.safeSkipClickBounds != null && now - lastClickSkipMs > 2500L) {
                    addLog("安全点击[" + snap.safeSkipLabel + "] (样本: " + lastSampleTexts + ")");
                    performSafeTap(snap.safeSkipClickBounds);
                    lastClickSkipMs = now;
                    adHandledCount++;
                    updateFloating(Color.parseColor("#F59E0B"), "跳过广告", "跳", "已点: " + snap.safeSkipLabel);
                    return;
                }
                // If still on ad screen without a clickable Skip button for > 2s after countdown ended, try swiping
                if (countdownClearedAtMs == 0L) {
                    countdownClearedAtMs = now;
                } else if (now - countdownClearedAtMs >= 2000L) {
                    addLog("倒计时结束自动上滑划走广告(" + snap.adReason + ")");
                    performHumanSwipeUp();
                    adHandledCount++;
                    countdownClearedAtMs = 0L;
                    return;
                }
                updateFloating(Color.parseColor("#F59E0B"), "广告结束", "广", lastSummaryLine);
                return;
            }

            // 2. Feed Ad or "上滑继续观看" prompt
            if (snap.isFeedAd || snap.hasSwipePrompt) {
                wasInCountdownAd = false;
                if (feedAdFirstSeenMs == 0L) {
                    feedAdFirstSeenMs = now;
                    addLog("识别到广告: " + snap.adReason + " (样本: " + lastSampleTexts + ")");
                }
                int adElapsed = (int) ((now - feedAdFirstSeenMs) / 1000L);
                int adWait = prefs.getFeedAdWaitSec();
                int adRemain = Math.max(0, adWait - adElapsed);
                updateFloating(Color.parseColor("#F59E0B"), "广告 " + adRemain + "s",
                        adRemain > 0 ? ("广" + adRemain) : "↑", lastSummaryLine);
                if (adElapsed >= adWait) {
                    addLog("划走广告: " + snap.adReason);
                    performHumanSwipeUp();
                    adHandledCount++;
                    // Reset first-seen so if ad temporarily blocked swipe, retry happens cleanly after cooldown
                    feedAdFirstSeenMs = 0L;
                }
                return;
            }

            // 3. Standalone blocking dialog during drama (e.g. "继续观看" / "残忍离开" / "以后再说")
            if (prefs.isAutoClickSkip() && snap.safeSkipClickBounds != null
                    && (snap.safeSkipLabel.equals("继续观看")
                        || snap.safeSkipLabel.equals("继续看剧")
                        || snap.safeSkipLabel.equals("以后再说")
                        || snap.safeSkipLabel.equals("残忍离开"))
                    && now - lastClickSkipMs > 3000L) {
                addLog("关闭遮挡弹窗[" + snap.safeSkipLabel + "]");
                performSafeTap(snap.safeSkipClickBounds);
                lastClickSkipMs = now;
                adHandledCount++;
                updateFloating(Color.parseColor("#F59E0B"), "关弹窗", "关", "已点: " + snap.safeSkipLabel);
                return;
            }

            // Back to normal drama playback -> clear transient ad timers & stay completely silent!
            if (wasInCountdownAd || feedAdFirstSeenMs != 0L) {
                addLog("已回到正片播放");
                resetTransientAdState();
            }
        }

        // Normal drama playback: zero screen interference!
        String epLabel = (snap != null && snap.episodeNumber > 0) ? ("第" + snap.episodeNumber + "集") : "看剧中";
        updateFloating(Color.parseColor("#22C55E"), epLabel, "守", "正常追剧零打扰 · 遇广告自动划");
    }

    public void performHumanSwipeUp() {
        int w = getEffectiveWidth();
        int h = getEffectiveHeight();
        boolean isLandscape = w > h;

        // In landscape, swipe along the clean right-side margin (70%-78%) to avoid tapping
        // center buttons like "点击进入直播间"; in portrait use center-middle (44%-58%).
        float startX = isLandscape
                ? w * (0.70f + random.nextFloat() * 0.08f)
                : w * (0.44f + random.nextFloat() * 0.14f);
        float endX = startX + (random.nextFloat() - 0.5f) * (w * 0.06f);
        float startY = h * (0.76f + random.nextFloat() * 0.07f);
        float endY = h * (0.18f + random.nextFloat() * 0.07f);

        float ctrlX = (startX + endX) * 0.5f + (random.nextFloat() - 0.5f) * (w * 0.05f);
        float ctrlY = (startY + endY) * 0.5f;

        Path path = new Path();
        path.moveTo(startX, startY);
        path.quadTo(ctrlX, ctrlY, endX, endY);

        long durationMs = 260L + random.nextInt(140);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0L, durationMs);
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();

        lastSwipeMs = SystemClock.elapsedRealtime();
        dispatchGesture(gesture, null, null);
    }

    private void performSafeTap(Rect bounds) {
        if (bounds == null || bounds.isEmpty()) return;
        float cx = bounds.exactCenterX() + (random.nextFloat() - 0.5f) * Math.min(10f, bounds.width() * 0.18f);
        float cy = bounds.exactCenterY() + (random.nextFloat() - 0.5f) * Math.min(10f, bounds.height() * 0.18f);

        Path path = new Path();
        path.moveTo(cx, cy);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0L, 65L + random.nextInt(35));
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
        dispatchGesture(gesture, null, null);
    }

    private void refreshFloatingUi() {
        int color = isRunning ? Color.parseColor("#22C55E") : Color.parseColor("#9CA3AF");
        String status = isRunning ? "看剧中" : "待机";
        String orb = isRunning ? "守" : "⏸";
        updateFloating(color, status, orb, lastSummaryLine);
    }

    private void updateFloating(int dotColor, String shortStatus, String orbText, String debugLine) {
        if (floatingPanel != null && floatingPanel.isAttached()) {
            floatingPanel.updateState(isRunning, dotColor, shortStatus, orbText, debugLine);
        }
    }

    private int getEffectiveWidth() {
        if (lastKnownWinW > 200) return lastKnownWinW;
        return getDisplayMetrics().widthPixels;
    }

    private int getEffectiveHeight() {
        if (lastKnownWinH > 200) return lastKnownWinH;
        return getDisplayMetrics().heightPixels;
    }

    private DisplayMetrics getDisplayMetrics() {
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        return dm;
    }

    private void addLog(String msg) {
        Log.i(TAG, msg);
        String entry = "[" + timeFmt.format(new Date()) + "] " + msg;
        synchronized (recentLogs) {
            recentLogs.addFirst(entry);
            while (recentLogs.size() > 26) {
                recentLogs.removeLast();
            }
        }
    }
}
