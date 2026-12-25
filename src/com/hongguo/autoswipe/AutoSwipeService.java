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
 * Core AccessibilityService for Hongguo Short Drama.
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
    private long canvasAdFirstSeenMs = 0L;
    private int feedAdSwipeAttempts = 0;
    private long countdownClearedAtMs = 0L;
    private boolean wasInCountdownAd = false;
    private int currentJitterSec = 0;
    private int currentMode = Prefs.MODE_AD_ONLY;

    private int lastKnownWinW = 0;
    private int lastKnownWinH = 0;
    private int adHandledCount = 0;
    private int timerSwipeCount = 0;

    private String currentForegroundPkg = "";
    private String currentActivityClass = "";
    private long lastAdSwipeMs = 0L;
    private String lastAdSwipeActivity = "";
    private String lastAdSwipePackage = "";
    private boolean inMisclickedLandingPage = false;
    private boolean autoBackUsedForLastSwipe = false;
    private long lastAutoBackMs = 0L;
    private boolean loggedStartDiag = false;
    private String lastSummaryLine = "等待进入红果短剧";
    private String lastSampleTexts = "";

    private static final long TICK_ACTIVE_MS = 250L;
    private static final long TICK_IDLE_MS = 850L;
    private static final long AD_SWIPE_COOLDOWN_MS = 1000L;
    private static final long FEED_AD_CONFIRM_MS = 450L;
    private static final long CANVAS_AD_CONFIRM_MS = 1000L;
    private static final long TIMER_SWIPE_COOLDOWN_MS = 1500L;
    private static final long LANDING_WINDOW_MS = 2500L;

    // Each row gives min/max fractions for X, start Y, and end Y, in priority order.
    private static final float[][] LANDSCAPE_LANES = {
            {0.72f, 0.80f, 0.56f, 0.63f, 0.14f, 0.20f},
            {0.18f, 0.28f, 0.56f, 0.63f, 0.14f, 0.20f},
            {0.72f, 0.82f, 0.46f, 0.52f, 0.10f, 0.15f},
            {0.18f, 0.28f, 0.46f, 0.52f, 0.10f, 0.15f}
    };
    private static final float[][] PORTRAIT_LANES = {
            {0.22f, 0.34f, 0.56f, 0.63f, 0.16f, 0.22f},
            {0.64f, 0.74f, 0.56f, 0.63f, 0.16f, 0.22f},
            {0.22f, 0.34f, 0.46f, 0.52f, 0.12f, 0.18f},
            {0.44f, 0.56f, 0.48f, 0.54f, 0.14f, 0.20f}
    };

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
        currentMode = prefs.getMode();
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
                applySettingsChanged();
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
        restoreSavedLogs();
        addLog("无障碍服务已连接 (v2.3.4 单活页防串页+两帧防抖)");
        handler.removeCallbacks(tickRunnable);
        handler.postDelayed(tickRunnable, 400L);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || event.getPackageName() == null) return;
        String pkg = event.getPackageName().toString();
        String cls = event.getClassName() == null ? "" : event.getClassName().toString();
        if (isIgnoredPackage(pkg)) {
            if (pkg.equals(getPackageName()) && isActivityClass(cls)) clearLandingGuard();
            return;
        }
        boolean enteringTarget = Prefs.TARGET_PACKAGE.equals(pkg) && !pkg.equals(currentForegroundPkg);
        updateForegroundPackage(pkg, cls);
        if (enteringTarget) {
            addLog("进入红果短剧");
            if (isRunning) requestImmediateTick();
        }
    }

    private void requestImmediateTick() {
        handler.removeCallbacks(tickRunnable);
        handler.post(tickRunnable);
    }

    private boolean isIgnoredPackage(String pkg) {
        return pkg.isEmpty() || pkg.equals(getPackageName()) || pkg.equals("com.android.systemui")
                || pkg.contains("inputmethod");
    }

    private static boolean isActivityClass(String cls) {
        return cls.contains(".") && !cls.startsWith("android.widget.") && !cls.startsWith("android.view.")
                && !cls.startsWith("android.app.Dialog") && !cls.startsWith("androidx.")
                && (cls.contains("Activity") || cls.contains(".pages.") || cls.contains(".poi."));
    }

    private static boolean isHomeOrSettings(String pkg) {
        String lower = pkg.toLowerCase(Locale.ROOT);
        return lower.equals("com.android.settings") || lower.contains("launcher")
                || lower.contains("home") || lower.contains("trebuchet");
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
        resetTransientAdState();
        if (!enable) clearLandingGuard();
        if (enable) {
            runningStartMs = SystemClock.elapsedRealtime();
            timerCycleStartMs = runningStartMs;
            currentJitterSec = computeJitter();
            loggedStartDiag = false;
            handler.removeCallbacks(tickRunnable);
            handler.post(tickRunnable);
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
        if (prefs.getMode() != currentMode) {
            currentMode = prefs.getMode();
            clearLandingGuard();
            timerCycleStartMs = SystemClock.elapsedRealtime();
            resetTransientAdState();
        }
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
            floatingPanel.setVisible(inTarget || inMisclickedLandingPage || getPackageName().equals(currentForegroundPkg));
        } else {
            floatingPanel.setVisible(true);
            floatingPanel.setDimmed(!inTarget && prefs.isOnlyHongguo());
        }
    }

    private void resetTransientAdState() {
        feedAdFirstSeenMs = 0L;
        canvasAdFirstSeenMs = 0L;
        feedAdSwipeAttempts = 0;
        wasInCountdownAd = false;
        countdownClearedAtMs = 0L;
    }

    private int computeJitter() {
        if (!prefs.isRandomJitter()) return 0;
        return random.nextInt(7) - 2;
    }

    private void updateForegroundPackage(String pkg, String cls) {
        boolean changed = !pkg.equals(currentForegroundPkg);
        boolean leftTarget = changed && Prefs.TARGET_PACKAGE.equals(currentForegroundPkg);
        if (changed) {
            currentForegroundPkg = pkg;
            currentActivityClass = "";
            resetTransientAdState();
        }
        if (isActivityClass(cls)) currentActivityClass = cls;
        updateLandingGuard(leftTarget);
        if (changed) updateFloatingVisibility();
    }

    private void clearLandingGuard() {
        handler.removeCallbacks(pendingAutoBackRunnable);
        inMisclickedLandingPage = false;
        lastAdSwipeMs = 0L;
        lastAdSwipeActivity = "";
        lastAdSwipePackage = "";
        updateFloatingVisibility();
    }

    private void updateLandingGuard(boolean leftTarget) {
        if (!isRunning || currentMode != Prefs.MODE_AD_ONLY || lastAdSwipeMs == 0L) return;
        if (isHomeOrSettings(currentForegroundPkg)) {
            clearLandingGuard();
            return;
        }
        boolean inTarget = Prefs.TARGET_PACKAGE.equals(currentForegroundPkg);
        boolean atOrigin = !currentActivityClass.isEmpty() && currentActivityClass.equals(lastAdSwipeActivity);
        boolean atShortSeries = currentActivityClass.contains("ShortSeries");
        boolean atDramaHome = currentActivityClass.contains("MainFragmentActivity");
        if (inMisclickedLandingPage && inTarget && (atOrigin || atShortSeries || (lastAdSwipeActivity.isEmpty() && atDramaHome))) {
            clearLandingGuard();
            resetTransientAdState();
            addLog("已从落地页返回短剧页");
            requestImmediateTick();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastAdSwipeMs > LANDING_WINDOW_MS || !Prefs.TARGET_PACKAGE.equals(lastAdSwipePackage)) return;
        boolean internalLanding = inTarget && !currentActivityClass.isEmpty()
                && !atOrigin && !atShortSeries && !atDramaHome
                && !currentActivityClass.contains("SplashActivity") && !currentActivityClass.contains("Reward")
                && !currentActivityClass.contains("ExcitingVideo");
        if (!inMisclickedLandingPage && !internalLanding && !leftTarget) return;

        if (!inMisclickedLandingPage) {
            inMisclickedLandingPage = true;
            updateFloatingVisibility();
            refreshFloatingUi();
        }
        if (!autoBackUsedForLastSwipe && now - lastAutoBackMs >= 3000L) {
            autoBackUsedForLastSwipe = true;
            lastAutoBackMs = now;
            handler.removeCallbacks(pendingAutoBackRunnable);
            handler.postDelayed(pendingAutoBackRunnable, 550L);
        }
    }

    private final Runnable pendingAutoBackRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isRunning || currentMode != Prefs.MODE_AD_ONLY || !inMisclickedLandingPage) return;
            String page = currentActivityClass.isEmpty() ? currentForegroundPkg
                    : currentActivityClass.substring(currentActivityClass.lastIndexOf('.') + 1);
            addLog("检测到划广告误入落地页[" + page + "]，自动返回");
            performGlobalAction(GLOBAL_ACTION_BACK);
        }
    };

    private long remainingSwipeCooldownMs(long now) {
        long cooldown = currentMode == Prefs.MODE_TIMER ? TIMER_SWIPE_COOLDOWN_MS : AD_SWIPE_COOLDOWN_MS;
        return lastSwipeMs == 0L ? 0L : Math.max(0L, cooldown - (now - lastSwipeMs));
    }

    private long nextTickIntervalMs() {
        if (!isRunning) return TICK_IDLE_MS;
        long remaining = remainingSwipeCooldownMs(SystemClock.elapsedRealtime());
        // Account for scan time so a nearly expired cooldown doesn't cost another full tick.
        if (remaining > 0L) return Math.min(TICK_ACTIVE_MS, remaining);
        boolean active = Prefs.TARGET_PACKAGE.equals(currentForegroundPkg)
                || feedAdFirstSeenMs != 0L || wasInCountdownAd;
        return active ? TICK_ACTIVE_MS : TICK_IDLE_MS;
    }

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            try {
                onTick();
            } catch (Throwable t) {
                addLog("异常: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            }
            handler.postDelayed(this, nextTickIntervalMs());
        }
    };

    private AccessibilityNodeInfo acquireAppRootNode(boolean watchingRedirect) {
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null && !windows.isEmpty()) {
                AccessibilityNodeInfo fallbackAppRoot = null;
                try {
                    for (AccessibilityWindowInfo win : windows) {
                        if (win == null || win.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                        AccessibilityNodeInfo r = win.getRoot();
                        if (r == null) continue;
                        CharSequence pkg = r.getPackageName();
                        String pkgStr = pkg != null ? pkg.toString() : "";
                        // During a redirect the player may still be visible behind the active app.
                        boolean preferred = watchingRedirect ? win.isActive() && !isIgnoredPackage(pkgStr)
                                : Prefs.TARGET_PACKAGE.equals(pkgStr);
                        if (preferred) {
                            if (fallbackAppRoot != null) fallbackAppRoot.recycle();
                            return r;
                        }
                        boolean fallback = watchingRedirect ? pkgStr.equals(currentForegroundPkg)
                                : !pkgStr.equals(getPackageName());
                        if (fallbackAppRoot == null && fallback) {
                            fallbackAppRoot = r;
                        } else {
                            r.recycle();
                        }
                    }
                    if (fallbackAppRoot != null) {
                        return fallbackAppRoot;
                    }
                } finally {
                    for (AccessibilityWindowInfo win : windows) {
                        if (win != null) win.recycle();
                    }
                }
            }
        } catch (Throwable ignored) {}
        return getRootInActiveWindow();
    }

    private ScreenAnalyzer.Snapshot captureCurrentSnapshot() {
        boolean watchingRedirect = inMisclickedLandingPage || (lastAdSwipeMs > 0L
                && SystemClock.elapsedRealtime() - lastAdSwipeMs <= LANDING_WINDOW_MS);
        AccessibilityNodeInfo root = acquireAppRootNode(watchingRedirect);
        if (root == null) return null;
        try {
            CharSequence rPkg = root.getPackageName();
            if (rPkg != null) {
                String rPkgStr = rPkg.toString();
                if (!isIgnoredPackage(rPkgStr)) {
                    updateForegroundPackage(rPkgStr, "");
                } else if (watchingRedirect) {
                    return null;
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
        ScreenAnalyzer.Snapshot snap = captureCurrentSnapshot();
        long now = SystemClock.elapsedRealtime();
        boolean inHongguo = Prefs.TARGET_PACKAGE.equals(currentForegroundPkg);

        if (!isRunning) {
            updateFloating(Color.parseColor("#9CA3AF"), inHongguo ? "待机" : "已暂停", "⏸", lastSummaryLine);
            return;
        }

        // Sleep timer check
        int sleepMin = prefs.getSleepMinutes();
        if (sleepMin > 0 && (now - runningStartMs) >= sleepMin * 60_000L) {
            isRunning = false;
            clearLandingGuard();
            resetTransientAdState();
            addLog("到达定时关闭(" + sleepMin + "分钟)，已自动停止");
            updateFloating(Color.parseColor("#9CA3AF"), "已定时停", "停", "已达" + sleepMin + "分钟定时关闭");
            return;
        }

        if (inMisclickedLandingPage) {
            refreshFloatingUi();
            return;
        }

        // Foreground package guard
        if (prefs.isOnlyHongguo() && !inHongguo) {
            updateFloating(Color.parseColor("#F59E0B"), "等待红果", "等", "切回红果短剧后自动继续");
            return;
        }

        boolean coolingDown = remainingSwipeCooldownMs(now) > 0L;
        // === MODE 1: PURE TIMER ===
        if (currentMode == Prefs.MODE_TIMER) {
            int targetSec = Math.max(5, prefs.getIntervalSec() + currentJitterSec);
            int elapsedSec = (int) ((now - timerCycleStartMs) / 1000L);
            int remainSec = Math.max(0, targetSec - elapsedSec);
            updateFloating(Color.parseColor("#22C55E"), "定时 " + remainSec + "s",
                    String.valueOf(remainSec), "纯定时模式 | " + lastSummaryLine);
            if (elapsedSec >= targetSec && !coolingDown) {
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
            if (!loggedStartDiag) {
                loggedStartDiag = true;
                Log.i(TAG, "首帧快照: pager=" + snap.hasFullScreenPager + " seek=" + snap.hasSeekBar
                        + " drama=" + snap.hasDramaMarker + " " + snap.toStructMetrics()
                        + " ad=" + snap.isFeedAd + "/" + snap.isCanvasCardAd
                        + " texts=" + snap.sampleTexts);
            }
            // 1. Countdown / Interstitial Ad
            // After the digits disappear, the ad may retain just its label or skip button.
            boolean countdownStillVisible = wasInCountdownAd && !snap.hasDramaMarker && !snap.hasSwipePrompt
                    && (snap.isFeedAd || snap.countdownRemainingSec == 0 || snap.safeSkipClickBounds != null);
            if (snap.isCountdownAd || countdownStillVisible) {
                feedAdFirstSeenMs = 0L;
                feedAdSwipeAttempts = 0;
                wasInCountdownAd = true;
                if (snap.countdownRemainingSec > 0) {
                    countdownClearedAtMs = 0L;
                    updateFloating(Color.parseColor("#F59E0B"), "广告 " + snap.countdownRemainingSec + "s",
                            "广" + snap.countdownRemainingSec,
                            "等待广告倒计时(" + snap.adReason + ")");
                    return;
                }
                // Countdown reached 0 or finished -> try safe Skip/Close button first
                if (prefs.isAutoClickSkip() && snap.safeSkipClickBounds != null) {
                    countdownClearedAtMs = 0L;
                    if (!coolingDown && now - lastClickSkipMs > 2500L) {
                        addLog("安全点击[" + snap.safeSkipLabel + "] (样本: " + lastSampleTexts + ")");
                        performSafeTap(snap.safeSkipClickBounds);
                        lastClickSkipMs = now;
                        adHandledCount++;
                    }
                    updateFloating(Color.parseColor("#F59E0B"), "跳过广告", "跳", snap.safeSkipLabel);
                    return;
                }
                // Give the skip button time to appear before falling back to a swipe.
                if (countdownClearedAtMs == 0L) {
                    countdownClearedAtMs = now;
                } else if (now - countdownClearedAtMs >= 800L && !coolingDown) {
                    addLog("倒计时结束自动上滑划走广告(" + snap.adReason + ")");
                    performHumanSwipeUp(snap);
                    adHandledCount++;
                    updateFloating(Color.parseColor("#F59E0B"), "划广告", "↑", lastSummaryLine);
                    return;
                }
                updateFloating(Color.parseColor("#F59E0B"), "广告结束", "广", lastSummaryLine);
                return;
            }

            // 2. Feed Ad, Lynx/Canvas Game Ad, or "上滑继续看短剧" prompt
            if (snap.isFeedAd || snap.hasSwipePrompt) {
                wasInCountdownAd = false;
                countdownClearedAtMs = 0L;
                if (snap.isCanvasCardAd) {
                    if (canvasAdFirstSeenMs == 0L) {
                        canvasAdFirstSeenMs = now;
                    }
                    // Brief stability check (600ms) so transient blank/loading frames never false-trigger
                    if (now - canvasAdFirstSeenMs < CANVAS_AD_CONFIRM_MS) {
                        updateFloating(Color.parseColor("#F59E0B"), "确认广告", "广",
                                "检测到自绘卡片(" + snap.toStructMetrics() + ")");
                        return;
                    }
                } else {
                    canvasAdFirstSeenMs = 0L;
                }
                if (feedAdFirstSeenMs == 0L) {
                    feedAdFirstSeenMs = now;
                    addLog("识别到广告: " + snap.adReason + " (" + snap.toStructMetrics()
                            + (lastSampleTexts.isEmpty() ? "" : (", 样本: " + lastSampleTexts)) + ")");
                }
                long adElapsedMs = now - feedAdFirstSeenMs;
                // Require at least 450ms (2 consecutive ticks) stability even when user sets 0s wait,
                // eliminating single-frame recycler/teardown ghost false swipes!
                long adWaitMs = Math.max(FEED_AD_CONFIRM_MS, prefs.getFeedAdWaitSec() * 1000L);
                if (feedAdSwipeAttempts == 0 && adElapsedMs < adWaitMs) {
                    long remainSec = (adWaitMs - adElapsedMs + 999L) / 1000L;
                    updateFloating(Color.parseColor("#F59E0B"),
                            prefs.getFeedAdWaitSec() == 0 ? "确认广告" : ("广告 " + remainSec + "s"),
                            "广" + remainSec, lastSummaryLine);
                    return;
                }
                if (!coolingDown) {
                    feedAdSwipeAttempts++;
                    String action = feedAdSwipeAttempts == 1 ? "划走广告" : "重划广告";
                    addLog(action + "(第" + feedAdSwipeAttempts + "次): " + snap.adReason);
                    performHumanSwipeUp(snap);
                    adHandledCount++;
                }
                String status = feedAdSwipeAttempts <= 1 ? "划广告" : "重划x" + feedAdSwipeAttempts;
                updateFloating(Color.parseColor("#F59E0B"), status, "↑", lastSummaryLine);
                return;
            }
            canvasAdFirstSeenMs = 0L;

            if (wasInCountdownAd || feedAdFirstSeenMs != 0L) {
                addLog("已回到正片播放");
                resetTransientAdState();
            }

            // 3. Standalone blocking dialog during drama (e.g. "继续观看" / "残忍离开" / "以后再说")
            if (!coolingDown && prefs.isAutoClickSkip() && snap.safeSkipClickBounds != null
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
        }

        // Normal drama playback: zero screen interference!
        String epLabel = (snap != null && snap.episodeNumber > 0) ? ("第" + snap.episodeNumber + "集") : "看剧中";
        updateFloating(Color.parseColor("#22C55E"), epLabel, "守", "正常追剧零打扰 · 遇广告自动划");
    }

    public void performHumanSwipeUp() {
        performHumanSwipeUp(null);
    }

    private void performHumanSwipeUp(ScreenAnalyzer.Snapshot snap) {
        int w = snap == null ? getEffectiveWidth() : snap.screenWidth;
        int h = snap == null ? getEffectiveHeight() : snap.screenHeight;
        float[][] lanes = w > h ? LANDSCAPE_LANES : PORTRAIT_LANES;
        float[] selected = lanes[0];
        float startX = w * randomBetween(selected[0], selected[1]);
        float startY = h * randomBetween(selected[2], selected[3]);
        if (snap != null && hitsAvoidRect(snap, startX, startY)) {
            // Keep the original first candidate as the fallback if every lane is blocked.
            for (int i = 1; i < lanes.length; i++) {
                float[] lane = lanes[i];
                float x = w * randomBetween(lane[0], lane[1]);
                float y = h * randomBetween(lane[2], lane[3]);
                if (!hitsAvoidRect(snap, x, y)) {
                    selected = lane;
                    startX = x;
                    startY = y;
                    break;
                }
            }
        }
        float endX = startX + (random.nextFloat() - 0.5f) * (w * 0.06f);
        float endY = h * randomBetween(selected[4], selected[5]);

        float ctrlX = (startX + endX) * 0.5f + (random.nextFloat() - 0.5f) * (w * 0.05f);
        float ctrlY = (startY + endY) * 0.5f;

        Path path = new Path();
        path.moveTo(startX, startY);
        path.quadTo(ctrlX, ctrlY, endX, endY);

        long durationMs = 260L + random.nextInt(61);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0L, durationMs);
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();

        lastSwipeMs = SystemClock.elapsedRealtime();
        if (dispatchGesture(gesture, null, null) && snap != null) {
            lastAdSwipeMs = lastSwipeMs;
            lastAdSwipeActivity = currentActivityClass;
            lastAdSwipePackage = snap.packageName;
            autoBackUsedForLastSwipe = false;
        }
    }

    private float randomBetween(float min, float max) {
        return min + random.nextFloat() * (max - min);
    }

    private static boolean hitsAvoidRect(ScreenAnalyzer.Snapshot snap, float x, float y) {
        for (Rect rect : snap.avoidRects) {
            if (x < rect.left - 36f || x > rect.right + 36f) continue;
            float top = rect.top - 36f;
            float bottom = rect.bottom + 36f;
            if ((y >= top && y <= bottom) || (y - 40f >= top && y - 40f <= bottom)) return true;
        }
        return false;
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
        if (inMisclickedLandingPage) {
            updateFloating(Color.parseColor("#F59E0B"), "误入落地页", "返", "已暂停划广告");
            return;
        }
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

    private void restoreSavedLogs() {
        String saved = prefs.getSavedLogs();
        if (saved == null || saved.isEmpty()) return;
        String[] lines = saved.split("\n");
        synchronized (recentLogs) {
            recentLogs.clear();
            for (String line : lines) {
                if (!line.trim().isEmpty()) {
                    recentLogs.addLast(line);
                    if (recentLogs.size() >= 26) break;
                }
            }
        }
    }

    private void addLog(String msg) {
        Log.i(TAG, msg);
        String entry = "[" + timeFmt.format(new Date()) + "] " + msg;
        StringBuilder sb = new StringBuilder();
        synchronized (recentLogs) {
            recentLogs.addFirst(entry);
            while (recentLogs.size() > 26) {
                recentLogs.removeLast();
            }
            for (String line : recentLogs) {
                sb.append(line).append('\n');
            }
        }
        if (prefs != null) {
            prefs.setSavedLogs(sb.toString());
        }
    }
}
