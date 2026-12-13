package com.shinian.pay.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.os.Build;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageButton;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;

import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.shinian.pay.R;

/**
 * 统一界面样式工具：状态栏沉浸、标题栏隐藏、返回键、按钮点击缩放反馈、图标灰色滤镜。
 * 所有方法都对 null / 异常做了兜底，保证低版本与特殊 ROM 下不崩溃。
 */
public final class UiKit {

    private UiKit() {
    }

    /** 隐藏 ActionBar。状态栏处理见 {@link #applyImmersive(AppCompatActivity, View)}。 */
    public static void applyImmersive(AppCompatActivity activity) {
        if (activity == null || activity.isFinishing()) return;
        try {
            ActionBar bar = activity.getSupportActionBar();
            if (bar != null) bar.hide();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 隐藏 ActionBar + edge-to-edge + 给根容器让出安全区。
     * <p>
     * v3.6：必须在 setContentView 之后调用，并把根容器传进来，
     * 否则内容会顶到状态栏下面（旧版就是漏了这一步）。
     *
     * @param contentView 布局根容器（LinearLayout / NestedScrollView 等）
     */
    public static void applyImmersive(AppCompatActivity activity, View contentView) {
        applyImmersive(activity);
        Insets.apply(activity, contentView);
    }

    /** 绑定返回按钮（自动 finish），按钮为空时安全跳过。 */
    public static void bindBack(android.app.Activity activity, int viewId) {
        if (activity == null) return;
        View v = activity.findViewById(viewId);
        if (v == null) return;
        v.setOnClickListener(view -> activity.finish());
        applyPressFeedback(v);
    }

    /** 图标按钮着色（null 安全）。 */
    public static void tintIcon(android.widget.ImageView view, int colorRes) {
        if (view == null) return;
        try {
            view.setColorFilter(ContextCompat.getColor(view.getContext(), colorRes));
        } catch (Throwable ignored) {
        }
    }

    /** 给任意 View 添加按下缩放 + 轻微变暗的反馈（替代旧的 ripple 背景）。 */
    public static void applyPressFeedback(final View view) {
        if (view == null) return;
        view.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, android.view.MotionEvent event) {
                switch (event.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        v.animate().scaleX(0.97f).scaleY(0.97f)
                                .setDuration(80).setInterpolator(new DecelerateInterpolator()).start();
                        break;
                    case android.view.MotionEvent.ACTION_CANCEL:
                    case android.view.MotionEvent.ACTION_UP:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                        break;
                }
                return false;
            }
        });
    }

    /** 页面进入动效：轻微上浮 + 淡入。 */
    public static void enterAnimation(View root) {
        if (root == null) return;
        // v3.7：只做淡入，不做 translationY。
        // 之前对根容器做 Y 位移，配合 Insets 包裹层会让页面在动画期间整体下移、
        // 视觉上像「留白在滚动」，也容易和状态栏留白错位。
        root.setAlpha(0f);
        root.animate()
                .alpha(1f)
                .setDuration(180)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    /** 状态徽标配色（成功/失败/警告），用于首页右上角连接状态。 */
    public static void setStatusBadge(android.widget.TextView badge, boolean ok, String text) {
        if (badge == null) return;
        badge.setText(text == null ? "" : text);
        try {
            badge.setBackgroundResource(ok ? R.drawable.bg_badge_success : R.drawable.bg_badge_error);
            badge.setTextColor(ContextCompat.getColor(badge.getContext(),
                    ok ? R.color.md_success : R.color.md_error));
        } catch (Throwable ignored) {
        }
    }
}
