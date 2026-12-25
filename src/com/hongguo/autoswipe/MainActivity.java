package com.hongguo.autoswipe;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Clean control center for Hongguo Auto Swipe v2.0 (Ad-only Guard + Mini Translucent Orb).
 */
public final class MainActivity extends Activity {

    private Prefs prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView tvServiceBadge;
    private TextView tvServiceHint;
    private TextView btnEnableService;
    private TextView btnStartStop;
    private TextView btnModeAdOnly;
    private TextView btnModeTimer;
    private TextView tvModeDesc;
    private TextView tvAdWaitValue;
    private SeekBar sbAdWait;
    private LinearLayout timerIntervalSection;
    private TextView tvIntervalValue;
    private SeekBar sbInterval;
    private TextView[] sleepChips;
    private final int[] sleepOptions = new int[]{0, 30, 60, 90, 120};
    private TextView tvDiagnostic;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshState();
        handler.removeCallbacks(statusPoller);
        handler.postDelayed(statusPoller, 1000L);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(statusPoller);
    }

    private final Runnable statusPoller = new Runnable() {
        @Override
        public void run() {
            refreshState();
            handler.postDelayed(this, 1200L);
        }
    };

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#121318"));
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(42), dp(18), dp(32));
        scroll.addView(root);

        // Header
        TextView title = new TextView(this);
        title.setText("果滑助手 v2.3.4");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("横竖屏划广告避开热区 · 误入详情页自动返回一次");
        subtitle.setTextColor(Color.parseColor("#9CA3AF"));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams subLp = lpMatchWrap();
        subLp.topMargin = dp(4);
        subLp.bottomMargin = dp(18);
        subtitle.setLayoutParams(subLp);
        root.addView(subtitle);

        // 1. Service Card
        LinearLayout cardPerm = makeCard();
        LinearLayout permHeader = new LinearLayout(this);
        permHeader.setOrientation(LinearLayout.HORIZONTAL);
        permHeader.setGravity(Gravity.CENTER_VERTICAL);

        TextView permTitle = makeSectionTitle("1. 无障碍服务（核心权限）");
        permTitle.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        permHeader.addView(permTitle);

        tvServiceBadge = new TextView(this);
        tvServiceBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvServiceBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        permHeader.addView(tvServiceBadge);
        cardPerm.addView(permHeader);

        tvServiceHint = new TextView(this);
        tvServiceHint.setTextColor(Color.parseColor("#9CA3AF"));
        tvServiceHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams hintLp = lpMatchWrap();
        hintLp.topMargin = dp(8);
        tvServiceHint.setLayoutParams(hintLp);
        cardPerm.addView(tvServiceHint);

        LinearLayout permBtnRow = new LinearLayout(this);
        permBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = lpMatchWrap();
        rowLp.topMargin = dp(12);
        permBtnRow.setLayoutParams(rowLp);

        btnEnableService = makeButton("去开启无障碍服务", "#E94560", true);
        btnEnableService.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAccessibilitySettings();
            }
        });
        permBtnRow.addView(btnEnableService, new LinearLayout.LayoutParams(0, dp(42), 1.2f));

        permBtnRow.addView(new View(this), new LinearLayout.LayoutParams(dp(10), 1));

        TextView btnDetails = makeButton("应用详情/保活", "#282C3A", false);
        btnDetails.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAppDetails();
            }
        });
        permBtnRow.addView(btnDetails, new LinearLayout.LayoutParams(0, dp(42), 1f));

        cardPerm.addView(permBtnRow);
        root.addView(cardPerm);

        // 2. Quick Action Card
        LinearLayout cardAction = makeCard();
        cardAction.addView(makeSectionTitle("2. 快捷控制"));

        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams arLp = lpMatchWrap();
        arLp.topMargin = dp(12);
        actRow.setLayoutParams(arLp);

        btnStartStop = makeButton("开始守护", "#22C55E", true);
        btnStartStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AutoSwipeService svc = AutoSwipeService.getInstance();
                if (svc == null) {
                    Toast.makeText(MainActivity.this, "请先开启上方「无障碍服务」", Toast.LENGTH_SHORT).show();
                    openAccessibilitySettings();
                    return;
                }
                svc.toggleRunning();
                refreshState();
            }
        });
        actRow.addView(btnStartStop, new LinearLayout.LayoutParams(0, dp(44), 1.15f));

        actRow.addView(new View(this), new LinearLayout.LayoutParams(dp(10), 1));

        TextView btnOpenHongguo = makeButton("打开红果短剧", "#3B82F6", true);
        btnOpenHongguo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchHongguo();
            }
        });
        actRow.addView(btnOpenHongguo, new LinearLayout.LayoutParams(0, dp(44), 1f));

        cardAction.addView(actRow);
        root.addView(cardAction);

        // 3. Mode & Parameters Card
        LinearLayout cardMode = makeCard();
        cardMode.addView(makeSectionTitle("3. 运行模式与参数"));

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrLp = lpMatchWrap();
        mrLp.topMargin = dp(12);
        modeRow.setLayoutParams(mrLp);

        btnModeAdOnly = makeButton("专注划广告（推荐）", "#E94560", true);
        btnModeAdOnly.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.setMode(Prefs.MODE_AD_ONLY);
                notifyService();
                refreshState();
            }
        });
        modeRow.addView(btnModeAdOnly, new LinearLayout.LayoutParams(0, dp(40), 1f));

        modeRow.addView(new View(this), new LinearLayout.LayoutParams(dp(10), 1));

        btnModeTimer = makeButton("纯定时上滑", "#282C3A", false);
        btnModeTimer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.setMode(Prefs.MODE_TIMER);
                notifyService();
                refreshState();
            }
        });
        modeRow.addView(btnModeTimer, new LinearLayout.LayoutParams(0, dp(40), 1f));
        cardMode.addView(modeRow);

        tvModeDesc = new TextView(this);
        tvModeDesc.setTextColor(Color.parseColor("#9CA3AF"));
        tvModeDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams mdLp = lpMatchWrap();
        mdLp.topMargin = dp(8);
        tvModeDesc.setLayoutParams(mdLp);
        cardMode.addView(tvModeDesc);

        // Feed Ad Wait SeekBar
        LinearLayout adHeader = new LinearLayout(this);
        adHeader.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams ahLp = lpMatchWrap();
        ahLp.topMargin = dp(14);
        adHeader.setLayoutParams(ahLp);

        TextView tvAdTitle = new TextView(this);
        tvAdTitle.setText("遇到信息流广告停留秒数（0秒=立即划走）");
        tvAdTitle.setTextColor(Color.parseColor("#E5E7EB"));
        tvAdTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        adHeader.addView(tvAdTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        tvAdWaitValue = new TextView(this);
        tvAdWaitValue.setTextColor(Color.parseColor("#F59E0B"));
        tvAdWaitValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tvAdWaitValue.setTypeface(Typeface.DEFAULT_BOLD);
        adHeader.addView(tvAdWaitValue);
        cardMode.addView(adHeader);

        sbAdWait = new SeekBar(this);
        sbAdWait.setMax(15);
        sbAdWait.setProgress(prefs.getFeedAdWaitSec());
        sbAdWait.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tvAdWaitValue.setText(progress + " 秒");
                if (fromUser) {
                    prefs.setFeedAdWaitSec(progress);
                    notifyService();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        cardMode.addView(sbAdWait, lpMatchWrap());

        // Fixed Timer Interval Section (only shown when MODE_TIMER selected)
        timerIntervalSection = new LinearLayout(this);
        timerIntervalSection.setOrientation(LinearLayout.VERTICAL);

        LinearLayout intHeader = new LinearLayout(this);
        intHeader.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams ihLp = lpMatchWrap();
        ihLp.topMargin = dp(12);
        intHeader.setLayoutParams(ihLp);

        TextView tvIntTitle = new TextView(this);
        tvIntTitle.setText("固定上滑间隔");
        tvIntTitle.setTextColor(Color.parseColor("#E5E7EB"));
        tvIntTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        intHeader.addView(tvIntTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        tvIntervalValue = new TextView(this);
        tvIntervalValue.setTextColor(Color.parseColor("#F43F5E"));
        tvIntervalValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tvIntervalValue.setTypeface(Typeface.DEFAULT_BOLD);
        intHeader.addView(tvIntervalValue);
        timerIntervalSection.addView(intHeader);

        sbInterval = new SeekBar(this);
        sbInterval.setMax(235);
        sbInterval.setProgress(Math.max(0, prefs.getIntervalSec() - 5));
        sbInterval.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int val = progress + 5;
                tvIntervalValue.setText(val + " 秒");
                if (fromUser) {
                    prefs.setIntervalSec(val);
                    notifyService();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        timerIntervalSection.addView(sbInterval, lpMatchWrap());
        cardMode.addView(timerIntervalSection, lpMatchWrap());

        // Sleep Timer Chips
        TextView tvSleepTitle = new TextView(this);
        tvSleepTitle.setText("睡前定时自动停止");
        tvSleepTitle.setTextColor(Color.parseColor("#E5E7EB"));
        tvSleepTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams stLp = lpMatchWrap();
        stLp.topMargin = dp(14);
        stLp.bottomMargin = dp(8);
        tvSleepTitle.setLayoutParams(stLp);
        cardMode.addView(tvSleepTitle);

        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        sleepChips = new TextView[sleepOptions.length];
        for (int i = 0; i < sleepOptions.length; i++) {
            final int minVal = sleepOptions[i];
            TextView chip = new TextView(this);
            chip.setText(minVal == 0 ? "不限" : (minVal + "分"));
            chip.setTextColor(Color.WHITE);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(4), dp(8), dp(4), dp(8));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    prefs.setSleepMinutes(minVal);
                    notifyService();
                    refreshState();
                }
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) cLp.leftMargin = dp(6);
            chipRow.addView(chip, cLp);
            sleepChips[i] = chip;
        }
        cardMode.addView(chipRow);
        root.addView(cardMode);

        // 4. Switches Card
        LinearLayout cardSwitches = makeCard();
        cardSwitches.addView(makeSectionTitle("4. 悬浮窗与安全选项"));

        cardSwitches.addView(makeSwitchRow(
                "运行时自动收起为半透明小圆点",
                "点击开始后缩为可自由拖动的小圆点，单击即可展开设置小窗",
                prefs.isAutoCollapseOrb(),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                        prefs.setAutoCollapseOrb(c);
                        notifyService();
                    }
                }));

        cardSwitches.addView(makeSwitchRow(
                "安全点击「跳过/关闭/继续观看」按钮",
                "倒计时广告归零后自动点顶部安全关闭按钮，绝不误点下载",
                prefs.isAutoClickSkip(),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                        prefs.setAutoClickSkip(c);
                        notifyService();
                    }
                }));

        cardSwitches.addView(makeSwitchRow(
                "仅在红果短剧前台生效",
                "切到微信/桌面自动暂停，绝不乱滑其他应用",
                prefs.isOnlyHongguo(),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                        prefs.setOnlyHongguo(c);
                        notifyService();
                    }
                }));

        cardSwitches.addView(makeSwitchRow(
                "显示悬浮控制窗",
                "看剧时随时一键启停、收起小点或手动测试上滑",
                prefs.isShowFloating(),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                        prefs.setShowFloating(c);
                        notifyService();
                    }
                }));

        cardSwitches.addView(makeSwitchRow(
                "离开红果自动隐藏悬浮窗",
                "关闭此项时，在桌面会以极低透明度显示",
                prefs.isAutoHideOutside(),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                        prefs.setAutoHideOutside(c);
                        notifyService();
                    }
                }));

        root.addView(cardSwitches);

        // 5. Live Diagnostic Card
        LinearLayout cardDiag = makeCard();
        cardDiag.addView(makeSectionTitle("5. 实时识别日志"));
        tvDiagnostic = new TextView(this);
        tvDiagnostic.setTextColor(Color.parseColor("#A1A1AA"));
        tvDiagnostic.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvDiagnostic.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams dLp = lpMatchWrap();
        dLp.topMargin = dp(8);
        tvDiagnostic.setLayoutParams(dLp);
        cardDiag.addView(tvDiagnostic);
        root.addView(cardDiag);

        // 6. Author Card
        LinearLayout cardAuthor = makeCard();
        cardAuthor.addView(makeSectionTitle("关于作者"));

        TextView tvAuthorDesc = new TextView(this);
        tvAuthorDesc.setText("作者：铁骑 Tieqi.web3\n推特主页：https://x.com/tieqi7");
        tvAuthorDesc.setTextColor(Color.parseColor("#D1D5DB"));
        tvAuthorDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams adLp = lpMatchWrap();
        adLp.topMargin = dp(8);
        tvAuthorDesc.setLayoutParams(adLp);
        cardAuthor.addView(tvAuthorDesc);

        TextView btnTwitter = makeButton("访问 铁骑 Tieqi.web3 主页", "#1D9BF0", true);
        LinearLayout.LayoutParams twLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
        twLp.topMargin = dp(12);
        btnTwitter.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAuthorTwitter();
            }
        });
        cardAuthor.addView(btnTwitter, twLp);
        root.addView(cardAuthor);

        return scroll;
    }

    private void refreshState() {
        boolean connected = AutoSwipeService.isServiceConnected();
        AutoSwipeService svc = AutoSwipeService.getInstance();
        boolean running = svc != null && svc.isRunning();

        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(10));
        if (connected) {
            badgeBg.setColor(Color.parseColor("#166534"));
            tvServiceBadge.setText("已开启");
            tvServiceBadge.setTextColor(Color.parseColor("#86EFAC"));
            tvServiceHint.setText("服务运行正常。点「开始」后会收起成半透明小圆点，看剧全程零打扰，遇到广告自动处理。");
            btnEnableService.setText("管理无障碍服务");
        } else {
            badgeBg.setColor(Color.parseColor("#7F1D1D"));
            tvServiceBadge.setText("未开启");
            tvServiceBadge.setTextColor(Color.parseColor("#FCA5A5"));
            tvServiceHint.setText("小米 15 开启方法：点下方按钮 →「已下载的应用」→ 开启「果滑助手」。");
            btnEnableService.setText("去开启无障碍服务");
        }
        tvServiceBadge.setBackground(badgeBg);

        GradientDrawable startBg = new GradientDrawable();
        startBg.setCornerRadius(dp(12));
        if (running) {
            startBg.setColor(Color.parseColor("#E94560"));
            btnStartStop.setText("暂停守护");
        } else {
            startBg.setColor(Color.parseColor("#22C55E"));
            btnStartStop.setText("开始守护");
        }
        btnStartStop.setBackground(startBg);

        boolean adOnly = prefs.getMode() == Prefs.MODE_AD_ONLY;
        styleModeBtn(btnModeAdOnly, adOnly);
        styleModeBtn(btnModeTimer, !adOnly);

        tvModeDesc.setText(adOnly
                ? "信息流广告默认识别即划，仍在广告页时每 1 秒重试。倒计时广告结束后处理，回到正片就停止上划。"
                : "每隔固定秒数自动拟人上滑一次（适合非连播场景）。");
        timerIntervalSection.setVisibility(adOnly ? View.GONE : View.VISIBLE);

        tvAdWaitValue.setText(prefs.getFeedAdWaitSec() + " 秒");
        tvIntervalValue.setText(prefs.getIntervalSec() + " 秒");

        int curSleep = prefs.getSleepMinutes();
        for (int i = 0; i < sleepOptions.length; i++) {
            GradientDrawable cbg = new GradientDrawable();
            cbg.setCornerRadius(dp(10));
            cbg.setColor(Color.parseColor(sleepOptions[i] == curSleep ? "#E94560" : "#252836"));
            sleepChips[i].setBackground(cbg);
        }

        if (svc != null) {
            tvDiagnostic.setText(svc.getDiagnosticDump());
        } else {
            String saved = prefs.getSavedLogs();
            tvDiagnostic.setText(saved.isEmpty()
                    ? "无障碍服务未连接，开启后这里会实时显示广告识别与处理日志。"
                    : "无障碍服务未连接\n--- 历史记录 ---\n" + saved);
        }
    }

    private void styleModeBtn(TextView btn, boolean selected) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(Color.parseColor(selected ? "#E94560" : "#252836"));
        if (!selected) {
            bg.setStroke(dp(1), Color.parseColor("#3A3F52"));
        }
        btn.setBackground(bg);
    }

    private LinearLayout makeSwitchRow(String title, String desc, boolean checked,
                                       CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = lpMatchWrap();
        lp.topMargin = dp(12);
        row.setLayoutParams(lp);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView tvT = new TextView(this);
        tvT.setText(title);
        tvT.setTextColor(Color.parseColor("#F3F4F6"));
        tvT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        textCol.addView(tvT);

        TextView tvD = new TextView(this);
        tvD.setText(desc);
        tvD.setTextColor(Color.parseColor("#9CA3AF"));
        tvD.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        textCol.addView(tvD);

        row.addView(textCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(this);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener(listener);
        row.addView(sw);
        return row;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        card.setBackgroundResource(R.drawable.bg_card);
        LinearLayout.LayoutParams lp = lpMatchWrap();
        lp.bottomMargin = dp(14);
        card.setLayoutParams(lp);
        return card;
    }

    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private TextView makeButton(String text, String colorHex, boolean primary) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(Color.parseColor(colorHex));
        if (!primary) {
            bg.setStroke(dp(1), Color.parseColor("#3A3F52"));
        }
        tv.setBackground(bg);
        return tv;
    }

    private void notifyService() {
        AutoSwipeService svc = AutoSwipeService.getInstance();
        if (svc != null) {
            svc.applySettingsChanged();
        }
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Throwable t) {
            Toast.makeText(this, "无法跳转，请手动进入 设置 → 更多设置 → 无障碍", Toast.LENGTH_LONG).show();
        }
    }

    private void openAppDetails() {
        try {
            Intent it = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            it.setData(Uri.parse("package:" + getPackageName()));
            startActivity(it);
        } catch (Throwable ignored) {}
    }

    private void openAuthorTwitter() {
        try {
            Intent it = new Intent(Intent.ACTION_VIEW, Uri.parse("https://x.com/tieqi7"));
            startActivity(it);
        } catch (Throwable t) {
            Toast.makeText(this, "推特主页：https://x.com/tieqi7", Toast.LENGTH_LONG).show();
        }
    }

    private void launchHongguo() {
        try {
            Intent it = getPackageManager().getLaunchIntentForPackage(Prefs.TARGET_PACKAGE);
            if (it != null) {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it);
            } else {
                Toast.makeText(this, "未找到红果短剧 (com.phoenix.read)", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "打开失败: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private LinearLayout.LayoutParams lpMatchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
