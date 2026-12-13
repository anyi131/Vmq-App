package com.shinian.pay.ui;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.LinearLayout;

/**
 * 沉浸式 + 安全区（status bar / navigation bar / 刘海 / 手势条）统一处理。
 * <p>
 * v3.7 重写要点（解决 v3.6 的「状态栏压顶」和「留白跟着滚」）：
 * <p>
 * 1. 不再给滚动容器加 padding。给 NestedScrollView 加 padding 时：
 * clipToPadding=false → 内容画进 padding 区，等于留白没生效；
 * clipToPadding=true → 留白跟着内容滚走。两种都不对。
 * <p>
 * 2. 正确做法是把原布局整体塞进一个竖直 LinearLayout 包裹层：
 * <pre>
 *   状态栏占位(spacer)
 *   原布局(match_parent, weight=1)
 *   导航栏占位(spacer)
 * </pre>
 * 系统栏区域由固定 spacer 占据，永远不会滚进内容区。
 * <p>
 * 3. 左右（横屏刘海）仍用 padding 加在原布局上，不影响垂直滚动。
 * <p>
 * 用法：setContentView 之后 {@code Insets.apply(this, findViewById(R.id.root_xxx))}。
 */
public final class Insets {

    private Insets() {
    }

    private static final int TAG_WRAPPER = 0x7f0fff01;

    public static int statusBarHeight(Activity activity) {
        if (activity == null) return 0;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                WindowInsets wi = activity.getWindow().getDecorView().getRootWindowInsets();
                if (wi != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        int top = wi.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top;
                        if (top > 0) return top;
                    } else {
                        int top = wi.getSystemWindowInsetTop();
                        if (top > 0) return top;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            int id = activity.getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) return activity.getResources().getDimensionPixelSize(id);
        } catch (Throwable ignored) {
        }
        return 0;
    }

    public static int navigationBarHeight(Activity activity) {
        if (activity == null) return 0;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                WindowInsets wi = activity.getWindow().getDecorView().getRootWindowInsets();
                if (wi != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        int b = wi.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom;
                        if (b > 0) return b;
                    } else {
                        int b = wi.getSystemWindowInsetBottom();
                        if (b > 0) return b;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            int id = activity.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
            if (id > 0) return activity.getResources().getDimensionPixelSize(id);
        } catch (Throwable ignored) {
        }
        return 0;
    }

    /** 只做窗口级沉浸设置（可在 setContentView 之前调用）。 */
    public static void applyWindow(Activity activity) {
        apply(activity, null);
    }

    /**
     * 把窗口设为 edge-to-edge，并把 contentView 的内容区与系统栏隔开。
     */
    public static void apply(final Activity activity, final View contentView) {
        if (activity == null) return;
        final Window window = activity.getWindow();
        if (window == null) return;

        try {
            // ---- 1. edge-to-edge ----
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                    | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                WindowManager.LayoutParams lp = window.getAttributes();
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                window.setAttributes(lp);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.setStatusBarContrastEnforced(false);
                window.setNavigationBarContrastEnforced(false);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false);
            } else {
                setLegacyFullscreenLayout(window);
            }

            // ---- 2. 浅背景 → 深色状态栏图标 ----
            applyLightIcons(window, true);

            // ---- 3. 系统栏留白 ----
            if (contentView == null) return;
            final ViewGroup parent = (ViewGroup) contentView.getParent();
            if (parent == null) return;

            final int basePadLeft = contentView.getPaddingLeft();
            final int basePadRight = contentView.getPaddingRight();

            View cached = parent.getTag(TAG_WRAPPER) instanceof View ? (View) parent.getTag(TAG_WRAPPER) : null;
            final SpacerWrap wrap;
            if (cached instanceof SpacerWrap && cached.getParent() == parent) {
                wrap = (SpacerWrap) cached;
            } else {
                int index = parent.indexOfChild(contentView);
                ViewGroup.LayoutParams lp = contentView.getLayoutParams();
                parent.removeView(contentView);
                wrap = new SpacerWrap(activity);
                wrap.addView(contentView, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
                parent.addView(wrap, index, lp == null
                        ? new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT)
                        : lp);
                parent.setTag(TAG_WRAPPER, wrap);
            }

            // 先用当前可得的系统栏尺寸，等 insets 回调后精修
            wrap.setSystemInsets(statusBarHeight(activity), navigationBarHeight(activity),
                    basePadLeft, basePadRight);

            contentView.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    int left = 0, top = 0, right = 0, bottom = 0;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        android.graphics.Insets bars = insets.getInsets(
                                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                        left = bars.left;
                        top = bars.top;
                        right = bars.right;
                        bottom = bars.bottom;
                    } else {
                        left = insets.getSystemWindowInsetLeft();
                        top = insets.getSystemWindowInsetTop();
                        right = insets.getSystemWindowInsetRight();
                        bottom = insets.getSystemWindowInsetBottom();
                    }
                    if (top <= 0) top = statusBarHeight(activity);
                    if (bottom <= 0) bottom = navigationBarHeight(activity);
                    wrap.setSystemInsets(top, bottom, basePadLeft + left, basePadRight + right);
                    return insets;
                }
            });
            contentView.requestApplyInsets();
        } catch (Throwable ignored) {
            // ROM 兼容问题不能让页面崩掉
        }
    }

    /**
     * 竖直包裹层：顶部固定留白 + 内容(weight=1) + 底部固定留白。
     * 系统栏留白永远不会滚进内容区。
     */
    private static final class SpacerWrap extends LinearLayout {
        private final View topSpacer;
        private final View bottomSpacer;
        private View content;

        SpacerWrap(Activity a) {
            super(a);
            setOrientation(VERTICAL);
            topSpacer = new View(a);
            bottomSpacer = new View(a);
            super.addView(topSpacer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
            super.addView(bottomSpacer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
        }

        @Override
        public void addView(View child, int index, ViewGroup.LayoutParams params) {
            if (child == topSpacer || child == bottomSpacer) {
                super.addView(child, index, params);
                return;
            }
            if (params == null) {
                params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            } else if (params instanceof LinearLayout.LayoutParams) {
                ((LinearLayout.LayoutParams) params).height = 0;
                ((LinearLayout.LayoutParams) params).weight = 1f;
            } else {
                params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            }
            content = child;
            // 内容永远夹在上下留白之间
            super.addView(child, 1, params);
        }

        void setSystemInsets(int top, int bottom, int padLeft, int padRight) {
            if (topSpacer.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams tp = (LinearLayout.LayoutParams) topSpacer.getLayoutParams();
                if (tp.height != top) {
                    tp.height = Math.max(top, 0);
                    topSpacer.setLayoutParams(tp);
                }
            }
            if (bottomSpacer.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams bp = (LinearLayout.LayoutParams) bottomSpacer.getLayoutParams();
                if (bp.height != bottom) {
                    bp.height = Math.max(bottom, 0);
                    bottomSpacer.setLayoutParams(bp);
                }
            }
            if (content != null
                    && (content.getPaddingLeft() != padLeft || content.getPaddingRight() != padRight)) {
                content.setPadding(padLeft, content.getPaddingTop(), padRight, content.getPaddingBottom());
            }
        }
    }

    private static void setLegacyFullscreenLayout(Window window) {
        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        flags |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        decor.setSystemUiVisibility(flags);
    }

    public static void applyLightIcons(Window window, boolean lightBackground) {
        if (window == null) return;
        View decor = window.getDecorView();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowInsetsController c = window.getInsetsController();
                if (c != null) {
                    int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    c.setSystemBarsAppearance(lightBackground ? mask : 0, mask);
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                int flags = decor.getSystemUiVisibility();
                if (lightBackground) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    }
                } else {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    }
                }
                decor.setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {
        }
    }
}
