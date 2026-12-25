package com.hongguo.autoswipe;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    public static final String TARGET_PACKAGE = "com.phoenix.read";
    private static final String FILE_NAME = "hongguo_autoswipe_prefs";

    /** Mode 0 (default): Only handle ads & blocking prompts; never interrupt normal drama playback. */
    public static final int MODE_AD_ONLY = 0;
    /** Mode 1: Pure fixed-interval swipe timer. */
    public static final int MODE_TIMER = 1;

    private static final String KEY_MODE = "mode";
    private static final String KEY_INTERVAL_SEC = "interval_sec";
    private static final String KEY_FEED_AD_WAIT_SEC = "feed_ad_wait_sec_v22";
    private static final String KEY_AUTO_COLLAPSE_ORB = "auto_collapse_orb";
    private static final String KEY_AUTO_CLICK_SKIP = "auto_click_skip";
    private static final String KEY_ONLY_HONGGUO = "only_hongguo";
    private static final String KEY_RANDOM_JITTER = "random_jitter";
    private static final String KEY_SLEEP_MIN = "sleep_min";
    private static final String KEY_SHOW_FLOATING = "show_floating";
    private static final String KEY_AUTO_HIDE_OUTSIDE = "auto_hide_outside";
    private static final String KEY_FLOAT_X = "float_x";
    private static final String KEY_FLOAT_Y = "float_y";
    private static final String KEY_SAVED_LOGS = "saved_logs";

    private final SharedPreferences sp;

    public Prefs(Context ctx) {
        this.sp = ctx.getApplicationContext().getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE);
    }

    public int getMode() { return sp.getInt(KEY_MODE, MODE_AD_ONLY); }
    public void setMode(int mode) { sp.edit().putInt(KEY_MODE, mode).apply(); }

    public int getIntervalSec() { return sp.getInt(KEY_INTERVAL_SEC, 90); }
    public void setIntervalSec(int sec) { sp.edit().putInt(KEY_INTERVAL_SEC, Math.max(5, Math.min(300, sec))).apply(); }

    /** Seconds to wait before the first feed ad swipe (0s = instant). */
    public int getFeedAdWaitSec() { return sp.getInt(KEY_FEED_AD_WAIT_SEC, 0); }
    public void setFeedAdWaitSec(int sec) { sp.edit().putInt(KEY_FEED_AD_WAIT_SEC, Math.max(0, Math.min(15, sec))).apply(); }

    public boolean isAutoCollapseOrb() { return sp.getBoolean(KEY_AUTO_COLLAPSE_ORB, true); }
    public void setAutoCollapseOrb(boolean v) { sp.edit().putBoolean(KEY_AUTO_COLLAPSE_ORB, v).apply(); }

    public boolean isAutoClickSkip() { return sp.getBoolean(KEY_AUTO_CLICK_SKIP, true); }
    public void setAutoClickSkip(boolean v) { sp.edit().putBoolean(KEY_AUTO_CLICK_SKIP, v).apply(); }

    public boolean isOnlyHongguo() { return sp.getBoolean(KEY_ONLY_HONGGUO, true); }
    public void setOnlyHongguo(boolean v) { sp.edit().putBoolean(KEY_ONLY_HONGGUO, v).apply(); }

    public boolean isRandomJitter() { return sp.getBoolean(KEY_RANDOM_JITTER, true); }
    public void setRandomJitter(boolean v) { sp.edit().putBoolean(KEY_RANDOM_JITTER, v).apply(); }

    public int getSleepMinutes() { return sp.getInt(KEY_SLEEP_MIN, 60); }
    public void setSleepMinutes(int min) { sp.edit().putInt(KEY_SLEEP_MIN, min).apply(); }

    public boolean isShowFloating() { return sp.getBoolean(KEY_SHOW_FLOATING, true); }
    public void setShowFloating(boolean v) { sp.edit().putBoolean(KEY_SHOW_FLOATING, v).apply(); }

    public boolean isAutoHideOutside() { return sp.getBoolean(KEY_AUTO_HIDE_OUTSIDE, false); }
    public void setAutoHideOutside(boolean v) { sp.edit().putBoolean(KEY_AUTO_HIDE_OUTSIDE, v).apply(); }

    public int getFloatX(int def) { return sp.getInt(KEY_FLOAT_X, def); }
    public int getFloatY(int def) { return sp.getInt(KEY_FLOAT_Y, def); }
    public void setFloatPos(int x, int y) { sp.edit().putInt(KEY_FLOAT_X, x).putInt(KEY_FLOAT_Y, y).apply(); }

    public String getSavedLogs() { return sp.getString(KEY_SAVED_LOGS, ""); }
    public void setSavedLogs(String logs) { sp.edit().putString(KEY_SAVED_LOGS, logs).apply(); }
}
