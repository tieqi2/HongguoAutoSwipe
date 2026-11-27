package com.hongguo.autoswipe;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Dual-state floating overlay (v2.0):
 * 1. Collapsed: 36dp translucent draggable orb ("守" when watching drama, "广2" when handling ad, "⏸" paused).
 * 2. Expanded: Start/Pause, manual swipe, collapse, mode switch (划广告 / 定时), quick ad-wait/interval +/-, settings.
 */
public final class FloatingPanel {

    public interface Listener {
        void onToggleRunning();
        void onManualSwipe();
        void onToggleMode();
        void onAdjustParam(int delta);
        void onOpenApp();
    }

    private final Context ctx;
    private final WindowManager wm;
    private final Prefs prefs;
    private final Listener listener;

    private WindowManager.LayoutParams params;
    private FrameLayout rootContainer;

    private TextView orbView;
    private GradientDrawable orbBg;

    private LinearLayout expandedView;
    private View statusDot;
    private TextView btnToggle;
    private TextView tvStatus;
    private TextView tvModeBtn;
    private TextView btnMinus;
    private TextView tvParamLabel;
    private TextView btnPlus;
    private TextView tvDebugLine;

    private boolean attached = false;
    private boolean collapsedToOrb = false;
    private boolean dimmed = false;

    public FloatingPanel(Context ctx, Prefs prefs, Listener listener) {
        this.ctx = ctx;
        this.wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        this.prefs = prefs;
        this.listener = listener;
    }

    public boolean isAttached() {
        return attached;
    }

    public void show() {
        if (attached) return;
        buildViews();
        DisplayMetrics dm = getMetrics();
        int defX = Math.max(dp(12), dm.widthPixels - dp(210));
        int defY = Math.max(dp(64), (int) (dm.heightPixels * 0.24f));
        int savedX = clamp(prefs.getFloatX(defX), 0, Math.max(0, dm.widthPixels - dp(50)));
        int savedY = clamp(prefs.getFloatY(defY), dp(20), Math.max(dp(20), dm.heightPixels - dp(50)));

        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = savedX;
        params.y = savedY;

        try {
            wm.addView(rootContainer, params);
            attached = true;
            applyCollapseState();
        } catch (Throwable ignored) {
            attached = false;
        }
    }

    public void hide() {
        if (!attached || rootContainer == null) return;
        try {
            wm.removeView(rootContainer);
        } catch (Throwable ignored) {}
        attached = false;
        rootContainer = null;
    }

    public void setCollapsedToOrb(boolean collapse) {
        if (this.collapsedToOrb == collapse) return;
        this.collapsedToOrb = collapse;
        applyCollapseState();
        clampToScreen();
    }

    public void setDimmed(boolean dim) {
        this.dimmed = dim;
        applyAlpha();
    }

    public void setVisible(boolean visible) {
        if (rootContainer != null) {
            rootContainer.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    public void clampToScreen() {
        if (!attached || rootContainer == null || params == null) return;
        DisplayMetrics dm = getMetrics();
        int estW = collapsedToOrb ? dp(40) : dp(220);
        int estH = collapsedToOrb ? dp(40) : dp(96);
        params.x = clamp(params.x, 0, Math.max(0, dm.widthPixels - estW));
        params.y = clamp(params.y, dp(20), Math.max(dp(20), dm.heightPixels - estH));
        try {
            wm.updateViewLayout(rootContainer, params);
        } catch (Throwable ignored) {}
    }

    public void updateState(boolean running, int dotColor, String statusText, String orbText, String debugLine) {
        if (!attached || rootContainer == null) return;

        if (orbView != null && orbBg != null) {
            orbView.setText(orbText != null && !orbText.isEmpty() ? orbText : (running ? "守" : "⏸"));
            orbBg.setStroke(dp(2), dotColor);
        }

        if (statusDot != null && statusDot.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) statusDot.getBackground()).setColor(dotColor);
        }
        if (btnToggle != null) {
            btnToggle.setText(running ? "暂停" : "开始");
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(12));
            bg.setColor(running ? Color.parseColor("#E94560") : Color.parseColor("#22C55E"));
            btnToggle.setBackground(bg);
        }
        if (tvStatus != null) {
            tvStatus.setText(statusText);
        }
        boolean adOnly = prefs.getMode() == Prefs.MODE_AD_ONLY;
        if (tvModeBtn != null) {
            tvModeBtn.setText(adOnly ? "划广告" : "纯定时");
        }
        if (btnMinus != null && btnPlus != null && tvParamLabel != null) {
            btnMinus.setText(adOnly ? "-1s" : "-10s");
            btnPlus.setText(adOnly ? "+1s" : "+10s");
            tvParamLabel.setText(adOnly ? ("等" + prefs.getFeedAdWaitSec() + "s") : (prefs.getIntervalSec() + "s"));
        }
        if (tvDebugLine != null && debugLine != null) {
            tvDebugLine.setText(debugLine);
        }
    }

    private void applyCollapseState() {
        if (orbView == null || expandedView == null) return;
        orbView.setVisibility(collapsedToOrb ? View.VISIBLE : View.GONE);
        expandedView.setVisibility(collapsedToOrb ? View.GONE : View.VISIBLE);
        applyAlpha();
    }

    private void applyAlpha() {
        if (rootContainer == null) return;
        if (collapsedToOrb) {
            rootContainer.setAlpha(dimmed ? 0.25f : 0.48f);
        } else {
            rootContainer.setAlpha(dimmed ? 0.42f : 0.94f);
        }
    }

    private void buildViews() {
        rootContainer = new FrameLayout(ctx);

        // 1. Mini Translucent Orb
        orbView = new TextView(ctx);
        int orbSize = dp(36);
        orbView.setLayoutParams(new FrameLayout.LayoutParams(orbSize, orbSize));
        orbView.setGravity(Gravity.CENTER);
        orbView.setText("⏸");
        orbView.setTextColor(Color.WHITE);
        orbView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        orbView.setTypeface(Typeface.DEFAULT_BOLD);
        orbView.setSingleLine(true);

        orbBg = new GradientDrawable();
        orbBg.setShape(GradientDrawable.OVAL);
        orbBg.setColor(Color.parseColor("#CC141720"));
        orbBg.setStroke(dp(2), Color.parseColor("#9CA3AF"));
        orbView.setBackground(orbBg);

        attachDragListener(orbView, new Runnable() {
            @Override
            public void run() {
                setCollapsedToOrb(false);
            }
        });
        rootContainer.addView(orbView);

        // 2. Expanded Control Window
        expandedView = new LinearLayout(ctx);
        expandedView.setOrientation(LinearLayout.VERTICAL);
        expandedView.setPadding(dp(10), dp(8), dp(10), dp(8));

        GradientDrawable expBg = new GradientDrawable();
        expBg.setCornerRadius(dp(18));
        expBg.setColor(Color.parseColor("#E8161922"));
        expBg.setStroke(dp(1), Color.parseColor("#44FFFFFF"));
        expandedView.setBackground(expBg);

        // Row 1
        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout dragHandle = new LinearLayout(ctx);
        dragHandle.setOrientation(LinearLayout.HORIZONTAL);
        dragHandle.setGravity(Gravity.CENTER_VERTICAL);
        dragHandle.setPadding(dp(2), dp(4), dp(6), dp(4));

        statusDot = new View(ctx);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(9), dp(9));
        dotLp.rightMargin = dp(6);
        statusDot.setLayoutParams(dotLp);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(Color.parseColor("#9CA3AF"));
        statusDot.setBackground(dotBg);
        dragHandle.addView(statusDot);

        tvStatus = new TextView(ctx);
        tvStatus.setText("待机");
        tvStatus.setTextColor(Color.parseColor("#F3F4F6"));
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvStatus.setSingleLine(true);
        dragHandle.addView(tvStatus);

        attachDragListener(dragHandle, null);
        topRow.addView(dragHandle);

        btnToggle = makePillButton("开始", "#22C55E");
        btnToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onToggleRunning();
            }
        });
        topRow.addView(btnToggle);

        TextView btnSwipe = makePillButton("↑", "#2D3344");
        btnSwipe.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onManualSwipe();
            }
        });
        topRow.addView(btnSwipe);

        TextView btnCollapse = makePillButton("收起", "#2D3344");
        btnCollapse.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setCollapsedToOrb(true);
            }
        });
        topRow.addView(btnCollapse);

        expandedView.addView(topRow);

        // Row 2
        LinearLayout rowControls = new LinearLayout(ctx);
        rowControls.setOrientation(LinearLayout.HORIZONTAL);
        rowControls.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rcLp.topMargin = dp(7);
        rowControls.setLayoutParams(rcLp);

        tvModeBtn = makePillButton("划广告", "#3B82F6");
        tvModeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onToggleMode();
            }
        });
        ((LinearLayout.LayoutParams) tvModeBtn.getLayoutParams()).leftMargin = 0;
        rowControls.addView(tvModeBtn);

        btnMinus = makePillButton("-1s", "#2D3344");
        btnMinus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onAdjustParam(-1);
            }
        });
        rowControls.addView(btnMinus);

        tvParamLabel = new TextView(ctx);
        tvParamLabel.setText("等" + prefs.getFeedAdWaitSec() + "s");
        tvParamLabel.setTextColor(Color.parseColor("#E5E7EB"));
        tvParamLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvParamLabel.setPadding(dp(4), 0, dp(4), 0);
        rowControls.addView(tvParamLabel);

        btnPlus = makePillButton("+1s", "#2D3344");
        btnPlus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onAdjustParam(1);
            }
        });
        rowControls.addView(btnPlus);

        TextView btnSettings = makePillButton("设置", "#2D3344");
        btnSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onOpenApp();
            }
        });
        rowControls.addView(btnSettings);

        expandedView.addView(rowControls);

        // Row 3
        tvDebugLine = new TextView(ctx);
        tvDebugLine.setText("识别状态: 等待进入红果短剧");
        tvDebugLine.setTextColor(Color.parseColor("#9CA3AF"));
        tvDebugLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        tvDebugLine.setMaxLines(2);
        LinearLayout.LayoutParams dbgLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dbgLp.topMargin = dp(6);
        tvDebugLine.setLayoutParams(dbgLp);
        expandedView.addView(tvDebugLine);

        rootContainer.addView(expandedView);
    }

    private TextView makePillButton(String text, String colorHex) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(8), dp(5), dp(8), dp(5));

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(11));
        bg.setColor(Color.parseColor(colorHex));
        tv.setBackground(bg);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(5);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void attachDragListener(View handle, final Runnable onTapAction) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;
            private boolean moved;
            private long downTimeMs;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (params == null || rootContainer == null) return false;
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = params.x;
                        initialY = params.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        moved = false;
                        downTimeMs = System.currentTimeMillis();
                        if (collapsedToOrb) {
                            rootContainer.setAlpha(0.92f);
                        }
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(event.getRawX() - initialTouchX);
                        int dy = Math.round(event.getRawY() - initialTouchY);
                        if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) {
                            moved = true;
                        }
                        if (moved) {
                            DisplayMetrics dm = getMetrics();
                            int w = Math.max(dp(36), rootContainer.getWidth());
                            int h = Math.max(dp(36), rootContainer.getHeight());
                            params.x = clamp(initialX + dx, 0, Math.max(0, dm.widthPixels - w));
                            params.y = clamp(initialY + dy, dp(16), Math.max(dp(16), dm.heightPixels - h));
                            try {
                                wm.updateViewLayout(rootContainer, params);
                            } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (moved) {
                            prefs.setFloatPos(params.x, params.y);
                        } else if (onTapAction != null && (System.currentTimeMillis() - downTimeMs) < 500L) {
                            onTapAction.run();
                        }
                        applyAlpha();
                        return true;
                }
                return false;
            }
        });
    }

    private DisplayMetrics getMetrics() {
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        return dm;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
