package com.hongguo.autoswipe;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Focused ad & popup detector for Hongguo Short Drama (com.phoenix.read) — v2.3.3.
 * Zero interference with normal episode playback (both portrait and landscape hidden-HUD):
 * 1. Swipeable feed ads ("广告", "推广", "立即下载", "点击进入直播间", "点击进入游戏", "上滑继续看短剧", etc.)
 * 2. Countdown / interstitial ads ("5s", "15秒后可跳过", "后可关闭", "领取奖励", etc.)
 * 3. Live-stream & bullet ad cards (ttlive_player_render_view / LivePlayerView)
 * 4. Tight Lynx/Canvas self-drawn ad card fingerprint:
 *    - Requires >= 5 consecutive nested full-screen FrameLayouts (Lynx cards have 6-7; normal episodes <= 3)
 *    - Requires NO RelativeLayout inside ViewPager2's RecyclerView (normal portrait & landscape episodes always have RelativeLayouts)
 *    - Requires real TextureView/SurfaceView/WebView (NOT LottieAnimationView/ImageView)
 *    - Requires 0 TextViews, 0 texts, 0 SeekBars, 0 clickable controls inside RecyclerView
 * 5. Drama-title shield: never triggers on drama titles containing "第X集" or ambiguous words when drama markers are visible.
 */
public final class ScreenAnalyzer {

    private static final Pattern COUNTDOWN_PATTERN = Pattern.compile("(\\d{1,2})\\s*(?:s|S|秒)(?:后|可|跳过|关闭|领取|领奖励|解锁)?");
    private static final Pattern EPISODE_PATTERN = Pattern.compile("第\\s*(\\d+)\\s*集");

    // Unambiguous ad badges/buttons (safe even if a drama marker exists on screen)
    private static final String[] STRONG_AD_KEYWORDS = new String[]{
            "广告", "广告详情", "广告剩余", "立即下载", "点击下载", "免费下载",
            "应用详情", "下载应用", "打开快应用", "去下载",
            "点击进入直播间", "点击进入游戏", "立即试玩", "开始试玩", "点击试玩", "免费试玩"
    };

    // Secondary ad keywords (only trigger when NO drama marker / SeekBar is present)
    private static final String[] SOFT_AD_KEYWORDS = new String[]{
            "推广", "查看详情", "了解详情", "立即领取", "立即体验",
            "点击跳转", "跳转至", "立即打开", "立即购买",
            "进入直播间", "直播中", "讲解中", "小黄车",
            "去抢购", "立即抢购", "进入游戏"
    };

    // Prompts explicitly telling user to swipe past an ad/card to continue watching
    private static final String[] SWIPE_PROMPT_KEYWORDS = new String[]{
            "上滑继续看短剧", "上滑继续观看", "滑动继续观看", "上滑跳过",
            "上滑看下一集", "上滑继续看剧", "上滑继续"
    };

    // Never click anything containing these words (prevent accidental ad installs/redirects)
    private static final String[] DANGER_CLICK_KEYWORDS = new String[]{
            "下载", "安装", "详情", "体验", "打开", "领取", "查看", "立即",
            "购买", "拼团", "抢购", "领券", "预约", "跳转", "解锁", "去看看",
            "直播间", "小黄车", "进入游戏", "试玩"
    };

    // Safe skip / close / dismiss button labels (when no countdown digits remain)
    private static final String[] SAFE_SKIP_EXACT = new String[]{
            "跳过", "跳过广告", "关闭", "关闭广告", "关闭视频",
            "不再提示", "以后再说", "残忍离开", "继续观看", "继续看剧", "取消"
    };

    public static final class Snapshot {
        public String packageName = "";
        public int screenWidth;
        public int screenHeight;

        public int episodeNumber = -1;
        public boolean hasDramaMarker = false;
        public boolean hasSeekBar = false;
        public int textViewCount = 0;

        // Structural fingerprint for ViewPager2's active page (detects Canvas/Lynx game & live ads)
        public boolean hasFullScreenPager = false;
        public int pagerNodeCount = 0;
        public int pagerClickableCount = 0;
        public boolean pagerHasRealMediaSurface = false;
        public boolean pagerHasRelativeLayout = false;
        public boolean pagerHasLivePlayerView = false;
        public int pagerMaxFullFrameChain = 0;

        public boolean isFeedAd = false;
        public boolean isCanvasCardAd = false;
        public boolean isCountdownAd = false;
        public boolean hasSwipePrompt = false;
        public int countdownRemainingSec = -1;
        public String adReason = "";
        private String softAdCandidate = "";

        public Rect safeSkipClickBounds = null;
        public String safeSkipLabel = "";

        public int nodeCount = 0;
        public final List<String> sampleTexts = new ArrayList<>();
        public final List<Rect> avoidRects = new ArrayList<>();

        public String toSummaryLine() {
            StringBuilder sb = new StringBuilder();
            if (isCountdownAd) {
                sb.append("倒计时广告");
                if (countdownRemainingSec > 0) sb.append("(").append(countdownRemainingSec).append("s)");
                if (!adReason.isEmpty()) sb.append("[").append(adReason).append("]");
            } else if (hasSwipePrompt) {
                sb.append("上滑提示[").append(adReason).append("]");
            } else if (isCanvasCardAd) {
                sb.append("自绘卡片广告[").append(adReason).append("]");
            } else if (isFeedAd) {
                sb.append("信息流广告[").append(adReason).append("]");
            } else {
                sb.append("正常追剧");
                if (episodeNumber > 0) sb.append(" 第").append(episodeNumber).append("集");
            }
            if (safeSkipClickBounds != null) {
                sb.append(" [可点:").append(safeSkipLabel).append("]");
            }
            return sb.toString();
        }

        public String toStructMetrics() {
            return "n=" + nodeCount + ",rv=" + pagerNodeCount + ",tv=" + textViewCount
                    + ",clk=" + pagerClickableCount + ",chain=" + pagerMaxFullFrameChain
                    + ",rl=" + pagerHasRelativeLayout + ",surf=" + pagerHasRealMediaSurface;
        }
    }

    public static Snapshot analyze(AccessibilityNodeInfo root, int fallbackW, int fallbackH) {
        Snapshot snap = new Snapshot();
        if (root == null) {
            snap.screenWidth = fallbackW;
            snap.screenHeight = fallbackH;
            return snap;
        }

        Rect rootRect = new Rect();
        root.getBoundsInScreen(rootRect);
        snap.screenWidth = rootRect.width() > 200 ? rootRect.width() : fallbackW;
        snap.screenHeight = rootRect.height() > 200 ? rootRect.height() : fallbackH;

        CharSequence pkg = root.getPackageName();
        snap.packageName = pkg != null ? pkg.toString() : "";

        Rect initialClip = new Rect(0, 0, snap.screenWidth, snap.screenHeight);
        walk(root, snap, 0, false, 0, initialClip);

        // Only promote a soft ad keyword if we are NOT on a normal drama episode screen
        if (snap.adReason.isEmpty() && !snap.softAdCandidate.isEmpty()
                && !snap.hasDramaMarker && !snap.hasSeekBar) {
            snap.adReason = snap.softAdCandidate;
        }

        // Only promote LivePlayerView structural match when the active page is NOT a normal drama episode
        // (normal drama episodes always have RelativeLayout / drama markers / SeekBar; Lynx live ads have rl=false).
        if (snap.adReason.isEmpty() && snap.pagerHasLivePlayerView
                && !snap.pagerHasRelativeLayout && !snap.hasDramaMarker && !snap.hasSeekBar) {
            snap.adReason = "直播广告";
        }

        boolean sawAdKeyword = !snap.adReason.isEmpty();
        boolean sawCountdown = snap.countdownRemainingSec > 0
                || (snap.countdownRemainingSec == 0 && sawAdKeyword);

        if (sawCountdown) {
            snap.isCountdownAd = true;
            snap.isFeedAd = false;
        } else if (snap.hasSwipePrompt) {
            snap.isFeedAd = true;
            snap.isCountdownAd = false;
        } else if (sawAdKeyword) {
            if (!snap.hasDramaMarker && snap.safeSkipClickBounds != null) {
                snap.isCountdownAd = true;
                snap.isFeedAd = false;
            } else {
                snap.isFeedAd = true;
            }
        } else if (isLynxCanvasCardAd(snap)) {
            snap.isCanvasCardAd = true;
            snap.isFeedAd = true;
            snap.adReason = "游戏/互动卡片广告";
        }

        return snap;
    }

    /**
     * Strict structural fingerprint for self-drawn Lynx/Canvas ad cards (mini-games, playable ads,
     * live-stream promos) embedded in Hongguo's ViewPager2 player.
     *
     * Verified against real device captures:
     * - Normal landscape hidden-HUD episode: chain <= 3, pagerHasRelativeLayout = true, only Lottie ImageViews
     * - Normal portrait episode: has SeekBar, TextViews, clickable buttons, RelativeLayouts, chain <= 2
     * - Portrait Lynx game ad ("魔塔勇士"): chain = 7, pagerHasRelativeLayout = false, TextureView = true, rv = 15..17, tv = 0, clk = 0
     * - Landscape Lynx live ad ("兰知春序"): chain = 6, pagerHasRelativeLayout = false, TextureView = true, tv = 0, clk = 0
     */
    private static boolean isLynxCanvasCardAd(Snapshot snap) {
        if (!snap.hasFullScreenPager) return false;
        if (!snap.sampleTexts.isEmpty()) return false;
        if (snap.textViewCount > 0 || snap.hasSeekBar || snap.hasDramaMarker) return false;
        if (snap.pagerClickableCount > 0) return false;
        if (snap.pagerHasRelativeLayout) return false;
        if (snap.pagerNodeCount < 6 || snap.pagerNodeCount > 65) return false;
        return snap.pagerMaxFullFrameChain >= 5 && snap.pagerHasRealMediaSurface;
    }

    private static void walk(AccessibilityNodeInfo node, Snapshot snap, int depth,
                             boolean insidePager, int fullFrameChain, Rect clipRect) {
        if (node == null || depth > 45 || snap.nodeCount > 2200) return;
        snap.nodeCount++;

        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);

        if (bounds.width() > 0 && bounds.height() > 0) {
            if (!isRectInClip(bounds, clipRect)) {
                return;
            }
        }

        boolean inScreen = bounds.width() > 0 && bounds.height() > 0
                && isRectInClip(bounds, clipRect);

        String cls = node.getClassName() != null ? node.getClassName().toString() : "";
        String viewId = node.getViewIdResourceName() != null ? node.getViewIdResourceName() : "";
        String combined = getNodeLabel(node);

        Rect childClip = clipRect;
        if (inScreen && (cls.contains("ViewPager") || cls.contains("RecyclerView"))) {
            Rect narrowed = new Rect(clipRect);
            if (narrowed.intersect(bounds)) {
                childClip = narrowed;
            }
        }

        boolean isFullish = inScreen
                && bounds.width() >= snap.screenWidth * 0.85f
                && bounds.height() >= snap.screenHeight * 0.78f;

        boolean nowInsidePager = insidePager;
        int nextFrameChain = fullFrameChain;

        if (inScreen) {
            if (!insidePager && isFullish && cls.contains("RecyclerView")) {
                snap.hasFullScreenPager = true;
                nowInsidePager = true;
                nextFrameChain = 0;
            } else if (insidePager) {
                snap.pagerNodeCount++;
                if (node.isClickable()) {
                    snap.pagerClickableCount++;
                }
                if (cls.contains("RelativeLayout")) {
                    snap.pagerHasRelativeLayout = true;
                }
                // Only real media surfaces (NOT ImageView / LottieAnimationView which appear in normal drama)
                if (cls.contains("TextureView") || cls.contains("SurfaceView") || cls.contains("WebView")) {
                    snap.pagerHasRealMediaSurface = true;
                }
                if (isFullish && cls.endsWith("FrameLayout")) {
                    nextFrameChain = fullFrameChain + 1;
                    if (nextFrameChain > snap.pagerMaxFullFrameChain) {
                        snap.pagerMaxFullFrameChain = nextFrameChain;
                    }
                } else {
                    nextFrameChain = 0;
                }
            }

            if (cls.contains("TextView")) {
                snap.textViewCount++;
            }
            if (cls.contains("SeekBar")) {
                snap.hasSeekBar = true;
            }

            if (snap.avoidRects.size() < 60 && bounds.width() >= 16 && bounds.height() >= 16) {
                double areaRatio = ((double) bounds.width() * bounds.height())
                        / Math.max(1.0, (double) snap.screenWidth * snap.screenHeight);
                if ((areaRatio <= 0.45 || bounds.height() <= snap.screenHeight * 0.35f)
                        && (node.isClickable() || containsDangerKeyword(combined))) {
                    snap.avoidRects.add(new Rect(bounds));
                }
            }

            // Direct resource/class detection for live-stream & bullet ad containers
            // Record large live player view; final promotion happens in analyze() only when rl=false & no drama markers.
            if ((cls.contains("LivePlayerView")
                    || cls.contains("livesdkapi")
                    || viewId.endsWith(":id/ttlive_player_render_view"))
                    && bounds.height() >= snap.screenHeight * 0.55f) {
                snap.pagerHasLivePlayerView = true;
            } else if (snap.adReason.isEmpty()
                    && (cls.contains("LynxCardView") || cls.contains("WrapperBulletView"))
                    && bounds.width() >= snap.screenWidth * 0.60f
                    && bounds.height() >= snap.screenHeight * 0.60f) {
                snap.adReason = "卡片广告";
            }
        }

        if (inScreen && !combined.isEmpty() && combined.length() <= 60) {
            if (snap.sampleTexts.size() < 24 && !snap.sampleTexts.contains(combined)) {
                snap.sampleTexts.add(combined);
            }

            // Drama episode marker (e.g. "卿本红尘却相宜 第61集")
            boolean isEpisodeTitleNode = false;
            Matcher em = EPISODE_PATTERN.matcher(combined);
            if (em.find()) {
                isEpisodeTitleNode = true;
                if (snap.episodeNumber < 0) {
                    try {
                        snap.episodeNumber = Integer.parseInt(em.group(1));
                        snap.hasDramaMarker = true;
                    } catch (NumberFormatException ignored) {}
                }
            }
            if (combined.equals("选集") || combined.equals("720P") || combined.equals("1080P")) {
                snap.hasDramaMarker = true;
            }

            // Never run ad keyword checks against a drama's own episode title!
            if (!isEpisodeTitleNode) {
                if (!snap.hasSwipePrompt) {
                    for (String kw : SWIPE_PROMPT_KEYWORDS) {
                        if (combined.contains(kw)) {
                            snap.hasSwipePrompt = true;
                            if (snap.adReason.isEmpty()) snap.adReason = combined;
                            break;
                        }
                    }
                }

                Matcher cm = COUNTDOWN_PATTERN.matcher(combined);
                if (cm.find()) {
                    boolean hasAdContext = combined.contains("跳过")
                            || combined.contains("关闭")
                            || combined.contains("领取")
                            || combined.contains("奖励")
                            || combined.contains("广告")
                            || combined.contains("解锁");
                    if (hasAdContext || combined.matches("^\\d{1,2}\\s*[sS秒]$")) {
                        try {
                            int rem = Integer.parseInt(cm.group(1));
                            if (rem >= 0 && rem <= 90) {
                                snap.countdownRemainingSec = Math.max(snap.countdownRemainingSec, rem);
                                if ((rem > 0 || hasAdContext) && snap.adReason.isEmpty()) snap.adReason = combined;
                            }
                        } catch (NumberFormatException ignored) {}
                    }
                }

                if (snap.adReason.isEmpty()) {
                    for (String kw : STRONG_AD_KEYWORDS) {
                        if (combined.equals(kw) || (combined.length() <= 14 && combined.contains(kw))) {
                            snap.adReason = combined;
                            break;
                        }
                    }
                }

                if (snap.adReason.isEmpty() && snap.softAdCandidate.isEmpty()) {
                    for (String kw : SOFT_AD_KEYWORDS) {
                        if (combined.equals(kw) || (combined.length() <= 14 && combined.contains(kw))) {
                            snap.softAdCandidate = combined;
                            break;
                        }
                    }
                }

                if (snap.safeSkipClickBounds == null && isSafeSkipText(combined)) {
                    boolean isUpperArea = bounds.top < snap.screenHeight * 0.38f;
                    boolean isDialogAction = combined.equals("残忍离开")
                            || combined.equals("以后再说")
                            || combined.equals("继续观看")
                            || combined.equals("继续看剧")
                            || combined.equals("不再提示");
                    if (isUpperArea || isDialogAction) {
                        snap.safeSkipClickBounds = new Rect(bounds);
                        snap.safeSkipLabel = combined;
                    }
                }
            }
        }

        int childCount = node.getChildCount();
        // When entering the full-screen ViewPager2 RecyclerView, ONLY walk the single active page
        // child with the largest visible intersection area. This completely isolates the current
        // episode from recycled/previous/next off-screen live-ad or drama sibling pages!
        if (!insidePager && nowInsidePager && childCount > 1) {
            AccessibilityNodeInfo bestChild = null;
            long bestScore = -1L;
            long clipArea = Math.max(1L, (long) childClip.width() * childClip.height());
            for (int i = 0; i < childCount; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child == null) continue;
                Rect cb = new Rect();
                child.getBoundsInScreen(cb);
                Rect inter = new Rect(childClip);
                long area = inter.intersect(cb) ? (long) inter.width() * inter.height() : 0L;
                // Prefer visible-to-user children covering at least 50% of the pager
                boolean visible = child.isVisibleToUser();
                long score = area + (visible && area >= clipArea / 2 ? clipArea * 2L : 0L);
                if (area >= clipArea / 2 && score >= bestScore) {
                    if (bestChild != null) bestChild.recycle();
                    bestChild = child;
                    bestScore = score;
                } else {
                    child.recycle();
                }
            }
            if (bestChild != null) {
                try {
                    walk(bestChild, snap, depth + 1, true, nextFrameChain, childClip);
                } finally {
                    bestChild.recycle();
                }
            }
            return;
        }

        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    walk(child, snap, depth + 1, nowInsidePager, nextFrameChain, childClip);
                } finally {
                    child.recycle();
                }
            }
        }
    }

    private static boolean isRectInClip(Rect r, Rect clip) {
        return r.right > clip.left && r.bottom > clip.top && r.left < clip.right && r.top < clip.bottom;
    }

    private static String getNodeLabel(AccessibilityNodeInfo n) {
        CharSequence t = n.getText();
        if (t != null) {
            String s = t.toString().trim();
            if (!s.isEmpty()) return s;
        }
        CharSequence d = n.getContentDescription();
        if (d != null) {
            String s = d.toString().trim();
            if (!s.isEmpty()) return s;
        }
        return "";
    }

    private static boolean containsDangerKeyword(String s) {
        if (s == null || s.isEmpty()) return false;
        for (String bad : DANGER_CLICK_KEYWORDS) {
            if (s.contains(bad)) return true;
        }
        return false;
    }

    private static boolean isSafeSkipText(String s) {
        if (s == null || s.isEmpty() || s.length() > 8 || containsDangerKeyword(s)) return false;
        for (int i = 0; i < s.length(); i++) {
            if (Character.isDigit(s.charAt(i))) return false;
        }
        for (String ok : SAFE_SKIP_EXACT) {
            if (s.equals(ok)) return true;
        }
        return false;
    }
}
