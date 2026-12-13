package com.shinian.pay.ui;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.shinian.pay.R;

/**
 * 「一键配置权限」面板（v3.5）
 * <p>
 * 列出运行监控所必需的全部权限（含运行时权限、通知使用权、通知显示、
 * 电池优化白名单、自启动、相机、相册），逐项显示状态并可一键直达系统设置页。
 * <p>
 * Android 不允许第三方应用代替用户授权敏感权限，这里做的是
 * 「把翻设置的过程压缩成一次点击」，而不是真的替用户授权。
 */
public final class PermissionChecker {

    private PermissionChecker() {
    }

    /** 相册读取运行时权限请求码（与 MainActivity 保持一致，避免冲突）。 */
    public static final int REQ_MEDIA = 11005;

    private static final int INDEX_NOTIF_ACCESS = 0;
    private static final int INDEX_NOTIF_SHOW = 1;
    private static final int INDEX_BATTERY = 2;
    private static final int INDEX_AUTOSTART = 3;
    private static final int INDEX_CAMERA = 4;
    private static final int INDEX_MEDIA = 5;

    /** 单个检查项。 */
    private static class Item {
        final String title;
        final String grantedDesc;
        final String deniedDesc;
        final boolean granted;
        final String actionText;

        Item(String title, String grantedDesc, String deniedDesc, boolean granted, String actionText) {
            this.title = title;
            this.grantedDesc = grantedDesc;
            this.deniedDesc = deniedDesc;
            this.granted = granted;
            this.actionText = actionText;
        }
    }

    // ===================== 各项权限状态检测 =====================

    /** 通知使用权（监听微信/支付宝收款通知，核心权限）。 */
    public static boolean hasNotificationAccess(Context ctx) {
        try {
            if (NotificationManagerCompat.getEnabledListenerPackages(ctx)
                    .contains(ctx.getPackageName())) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        // 部分 ROM 该 API 返回不全，退化为读 Secure 设置
        try {
            String flat = Settings.Secure.getString(ctx.getContentResolver(),
                    "enabled_notification_listeners");
            return flat != null && flat.contains(ctx.getPackageName());
        } catch (Throwable ignored) {
            return false;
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

    /** 是否已授予通知显示权限（Android 13+ 需要 POST_NOTIFICATIONS）。 */
    public static boolean hasPostNotification(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            try {
                return NotificationManagerCompat.from(ctx).areNotificationsEnabled();
            } catch (Throwable t) {
                return true;
            }
        }
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** 相机（扫码配置需要）。 */
    public static boolean hasCamera(Context ctx) {
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** 相册读取（扫码可从相册选图，Android 13+ 用 READ_MEDIA_IMAGES）。 */
    public static boolean hasMediaRead(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_IMAGES)
                    == PackageManager.PERMISSION_GRANTED;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // 分区存储，选图走 Photo Picker，无需额外权限
            return true;
        }
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** 必需项是否全部通过（用于判断要不要自动弹面板）。 */
    public static boolean allRequiredGranted(Context ctx) {
        return hasNotificationAccess(ctx) && isIgnoringBattery(ctx);
    }

    // ===================== 权限面板 =====================

    /**
     * 弹出「一键配置」面板。
     *
     * @param activity 宿主 Activity
     * @param force    为 true 时总是显示（手动点击入口）；为 false 时全部通过则不显示
     */
    public static void show(final Activity activity, final boolean force) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;

        final boolean notifAccess = hasNotificationAccess(activity);
        final boolean notifShow = hasPostNotification(activity);
        final boolean battery = isIgnoringBattery(activity);
        final boolean camera = hasCamera(activity);
        final boolean media = hasMediaRead(activity);

        // 首次自动弹出：必需项（通知使用权 + 电池白名单）都 OK 就不打扰用户
        if (!force && allRequiredGranted(activity) && notifShow) {
            return;
        }

        final Item[] items = new Item[]{
                new Item("通知使用权",
                        "已开启，可以读取微信 / 支付宝收款通知",
                        "未开启 —— 无法监听到账消息，监控完全失效",
                        notifAccess, "去开启"),
                new Item("允许通知显示",
                        "已允许，前台服务通知可以正常显示",
                        "未允许 —— 前台服务可能被系统回收",
                        notifShow, "去开启"),
                new Item("电池优化白名单",
                        "已加入，后台不会被省电策略清理",
                        "未加入 —— 息屏后容易被杀，心跳会断",
                        battery, "去设置"),
                new Item("自启动 / 后台运行",
                        "系统没有可靠的检测接口，请确认已允许自启动",
                        "未确认 —— 重启手机后应用可能不会自动运行",
                        false, "去设置"),
                new Item("相机",
                        "已授权，可以扫码配置",
                        "未授权 —— 无法扫描二维码配置",
                        camera, "去开启"),
                new Item("相册读取",
                        "已授权，可从相册选二维码图片",
                        "未授权 —— 无法从相册导入二维码",
                        media, "去开启"),
        };

        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (activity.getResources().getDisplayMetrics().density * 20);
        container.setPadding(pad, (int) (pad * 0.6f), pad, 0);

        final AlertDialog[] dialogRef = new AlertDialog[1];

        for (int i = 0; i < items.length; i++) {
            final Item item = items[i];
            View row = LayoutInflater.from(activity)
                    .inflate(android.R.layout.simple_list_item_2, container, false);
            TextView t1 = row.findViewById(android.R.id.text1);
            TextView t2 = row.findViewById(android.R.id.text2);

            String mark = item.granted ? "✅ " : "⚠️ ";
            t1.setText(mark + item.title);
            t1.setTextSize(15);
            t2.setText(item.granted ? item.grantedDesc : item.deniedDesc);
            t2.setTextSize(12);
            t2.setAlpha(item.granted ? 0.6f : 1f);

            final int index = i;
            row.setOnClickListener(v -> {
                if (dialogRef[0] != null) {
                    dialogRef[0].dismiss();
                }
                handleClick(activity, index);
            });
            container.addView(row);
        }

        TextView tip = new TextView(activity);
        tip.setText("\n系统不允许应用代你授权敏感权限，这里帮你直达设置页，\n点开开关后返回即可。\n");
        tip.setTextSize(11);
        tip.setAlpha(0.6f);
        tip.setGravity(Gravity.START);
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

    private static void handleClick(Activity activity, int index) {
        switch (index) {
            case INDEX_NOTIF_ACCESS:
                PermissionHelper.openNotificationAccess(activity);
                break;
            case INDEX_NOTIF_SHOW:
                openNotificationSettings(activity);
                break;
            case INDEX_BATTERY:
                if (isIgnoringBattery(activity)) {
                    PermissionHelper.requestIgnoreBattery(activity);
                } else {
                    PermissionHelper.requestIgnoreBattery(activity);
                }
                break;
            case INDEX_AUTOSTART:
                PermissionHelper.openAutoStart(activity);
                break;
            case INDEX_CAMERA:
                requestCamera(activity);
                break;
            case INDEX_MEDIA:
                requestMedia(activity);
                break;
        }
    }

    /** 打开「通知」设置页（Android 8+ 用 channel 级页面，低版本用应用详情）。 */
    public static void openNotificationSettings(Activity activity) {
        try {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName());
            activity.startActivity(i);
            return;
        } catch (Throwable ignored) {
        }
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(activity, "请手动到设置 → 应用 → 通知 中开启", Toast.LENGTH_LONG).show();
        }
    }

    /** 申请相机权限。 */
    public static void requestCamera(Activity activity) {
        try {
            ActivityCompat.requestPermissions(activity,
                    new String[]{Manifest.permission.CAMERA},
                    com.shinian.pay.manager.AppConstants.REQ_PERM_CAMERA);
        } catch (Throwable t) {
            PermissionHelper.openAppDetail(activity);
        }
    }

    /** 申请相册读取权限（按系统版本分支）。 */
    public static void requestMedia(Activity activity) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ActivityCompat.requestPermissions(activity,
                        new String[]{Manifest.permission.READ_MEDIA_IMAGES}, REQ_MEDIA);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Toast.makeText(activity, "当前系统可直接从相册选取，无需额外授权",
                        Toast.LENGTH_SHORT).show();
            } else {
                ActivityCompat.requestPermissions(activity,
                        new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_MEDIA);
            }
        } catch (Throwable t) {
            PermissionHelper.openAppDetail(activity);
        }
    }
}
