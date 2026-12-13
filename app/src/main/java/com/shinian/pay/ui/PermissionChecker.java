package com.shinian.pay.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.app.NotificationManagerCompat;

import com.shinian.pay.R;

/**
 * 「一键配置」权限检查面板：
 * 列出监听必需的关键权限，逐项显示状态，点击即可直达对应系统设置页。
 * <p>
 * 由于 Android 不允许第三方应用代替用户授权敏感权限，
 * 这里做的是「把翻设置的过程压缩成一次点击」，而不是真的替用户授权。
 */
public final class PermissionChecker {

    private PermissionChecker() {
    }

    /** 单个检查项。 */
    private static class Item {
        final String title;
        final String desc;
        final boolean granted;

        Item(String title, String desc, boolean granted) {
            this.title = title;
            this.desc = desc;
            this.granted = granted;
        }
    }

    /** 通知监听权限是否已授予。 */
    public static boolean hasNotificationAccess(Context ctx) {
        try {
            return NotificationManagerCompat.getEnabledListenerPackages(ctx)
                    .contains(ctx.getPackageName());
        } catch (Throwable t) {
            // 部分 ROM 该 API 返回不全，退化为读 Secure 设置
            try {
                String flat = Settings.Secure.getString(ctx.getContentResolver(),
                        "enabled_notification_listeners");
                return flat != null && flat.contains(ctx.getPackageName());
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    /** 是否已加入电池优化白名单。 */
    public static boolean isIgnoringBattery(Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    /** 是否已授予通知权限（Android 13+）。 */
    public static boolean hasPostNotification(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true;
        try {
            return NotificationManagerCompat.from(ctx).areNotificationsEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 弹出「一键配置」面板。
     *
     * @param activity 宿主 Activity
     * @param force    为 true 时不可点空白关闭，且总是显示（首次启动 / 手动点击入口）
     */
    public static void show(final android.app.Activity activity, final boolean force) {
        if (activity == null || activity.isFinishing()) return;

        final boolean notif = hasNotificationAccess(activity);
        final boolean battery = isIgnoringBattery(activity);
        final boolean post = hasPostNotification(activity);

        final boolean allOk = notif && battery && post;
        if (allOk && !force) {
            return;
        }

        final Item[] items = new Item[]{
                new Item("通知使用权（必须）",
                        notif ? "已授权，可以读取微信/支付宝收款通知"
                                : "未授权 —— 无法监听到账消息，点击前往授权",
                        notif),
                new Item("允许通知显示（Android 13+）",
                        post ? "已允许，前台服务通知可以正常显示"
                                : "未允许 —— 前台服务可能被系统回收，点击前往授权",
                        post),
                new Item("电池优化白名单",
                        battery ? "已加入，后台不会被省电策略清理"
                                : "未加入 —— 息屏后容易被杀，点击一键申请",
                        battery),
                new Item("自启动",
                        false ? "" : "点击前往自启动管理（不同品牌路径不同）",
                        false),
        };

        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (activity.getResources().getDisplayMetrics().density * 20);
        container.setPadding(pad, (int) (pad * 0.6f), pad, 0);

        final AlertDialog[] dialogRef = new AlertDialog[1];

        for (int i = 0; i < items.length; i++) {
            final Item item = items[i];
            View row = LayoutInflater.from(activity).inflate(android.R.layout.simple_list_item_2, container, false);
            TextView t1 = row.findViewById(android.R.id.text1);
            TextView t2 = row.findViewById(android.R.id.text2);

            String mark = item.granted ? "✅  " : "⚠️  ";
            t1.setText(mark + item.title);

            // 自启动没有可靠的检测 API，单独处理文案
            String desc = item.desc;
            if (i == 3) {
                desc = "点击前往自启动管理（不同品牌路径不同）";
            }
            t2.setText(desc);
            t2.setAlpha(item.granted ? 0.6f : 1f);

            final int index = i;
            row.setBackgroundResource(android.R.drawable.list_selector_background);
            row.setClickable(true);
            row.setOnClickListener(v -> {
                switch (index) {
                    case 0:
                        PermissionHelper.openNotificationAccess(activity);
                        break;
                    case 1:
                        PermissionHelper.openAppDetail(activity);
                        break;
                    case 2:
                        PermissionHelper.requestIgnoreBattery(activity);
                        break;
                    case 3:
                        PermissionHelper.openAutoStart(activity);
                        break;
                }
                // 跳转后关闭面板，用户回来重新打开会看到最新状态
                if (dialogRef[0] != null) {
                    dialogRef[0].dismiss();
                }
            });
            container.addView(row);
        }

        TextView tip = new TextView(activity);
        tip.setText("\n系统不允许应用代你授权敏感权限，这里帮你直达设置页，\n点开开关后返回即可。");
        tip.setTextSize(11);
        tip.setAlpha(0.6f);
        container.addView(tip);

        AlertDialog.Builder b = new AlertDialog.Builder(activity);
        b.setTitle("一键配置权限");
        b.setView(container);
        b.setCancelable(!force);
        b.setPositiveButton("重新检查", (d, w) -> show(activity, false));
        b.setNegativeButton("关闭", null);
        dialogRef[0] = b.create();
        dialogRef[0].show();
    }
}
