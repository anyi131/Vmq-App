package com.shinian.pay.ui;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

/**
 * 沉浸式 + 安全区（status bar / navigation bar / 刘海 / 手势条）统一处理。
 * <p>
 * v3.6 修复：旧版 UiKit 只改了状态栏颜色，没有为内容让出安全区，
 * 导致页面顶到状态栏下面、按钮被状态栏图标压住。
 * <p>
 * 做法：
 * 1. 窗口设为 edge-to-edge（内容延伸到状态栏/导航栏之下，视觉更通透）
 * 2. 真正的内容容器加上 statusBar / navBar / displayCutout 的 padding
 * 3. 同时兼容 Android 5.0 ~ 15+ 的 API 差异
 */
public final class Insets {

    private Insets() {
    }

    /** 顶部栏专用的状态栏高度（dp）。扫码页等需要手动布局时使用。 */
    public static int statusBarHeight(Activity activity) {
        if (activity == null) return 0;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets ins = activity.getWindow()
                        .getDecorView().getRootWindowInsets()
                        .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars());
                if (ins != null) return ins.top;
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

    /**
     * 只做窗口级沉浸设置（可在 setContentView 之前调用）。
     * 不带 contentView，因此不会处理安全区内边距。
     */
    public static void applyWindow(Activity activity) {
        apply(activity, null);
    }

    /**
     * 把窗口设为 edge-to-edge，并给 contentView 留出安全区内边距。
     * <p>
     * contentView 必须是根容器（LinearLayout / NestedScrollView / FrameLayout 均可），
     * 我们会把安全区高度加到它原有的 padding 上，不会覆盖已设置的 padding。
     * 传 null 时只处理窗口，不处理 padding。
     */
    public static void apply(final Activity activity, final View contentView) {
        if (activity == null) return;
        final Window window = activity.getWindow();
        if (window == null) return;

        try {
            // ---- 1. 让内容延伸到状态栏/导航栏之下 ----
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                        | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
                window.setStatusBarColor(Color.TRANSPARENT);
                window.setNavigationBarColor(Color.TRANSPARENT);
            }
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
            // Android 15+ 强制 edge-to-edge，这里显式声明避免被系统二次改写
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false);
            } else {
                setLegacyFullscreenLayout(window);
            }

            // ---- 2. 状态栏/导航栏图标颜色 ----
            applyLightIcons(window, true);

            // ---- 3. 给内容容器让出安全区 ----
            if (contentView == null) return;
            final int basePaddingLeft = contentView.getPaddingLeft();
            final int basePaddingTop = contentView.getPaddingTop();
            final int basePaddingRight = contentView.getPaddingRight();
            final int basePaddingBottom = contentView.getPaddingBottom();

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
                    v.setPadding(basePaddingLeft + left,
                            basePaddingTop + top,
                            basePaddingRight + right,
                            basePaddingBottom + bottom);
                    return insets;
                }
            });
            contentView.requestApplyInsets();
        } catch (Throwable ignored) {
            // 任何 ROM 兼容问题都不能让页面崩掉
        }
    }

    /** Android 5.0~10 用旧的 systemUiVisibility 打开 edge-to-edge。 */
    private static void setLegacyFullscreenLayout(Window window) {
        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        flags |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        decor.setSystemUiVisibility(flags);
    }

    /**
     * 浅色背景 → 深色图标；深色背景 → 浅色图标。
     * Android 6.0+ 支持 LIGHT_STATUS_BAR，8.0+ 支持 LIGHT_NAVIGATION_BAR，
     * Android 11+ 用 WindowInsetsController 更可靠。
     */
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
