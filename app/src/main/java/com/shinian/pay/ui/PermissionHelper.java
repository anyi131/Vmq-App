package com.shinian.pay.ui;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

/**
 * 权限自助跳转：把「手动翻设置」变成「点一下直接到目标页」。
 * <p>
 * 说明：Android 出于安全考虑，不允许应用替用户"一键授权"敏感权限，
 * 但允许应用把用户直接送到对应的系统设置页，用户只需点开关即可。
 * 这里把所有能直达的入口都收拢起来，并对每种 ROM 做降级兜底。
 */
public final class PermissionHelper {

    private static final String TAG = "PermissionHelper";

    private PermissionHelper() {
    }

    /** 应用详情页（权限总入口）。 */
    public static boolean openAppDetail(Activity a) {
        if (a == null) return false;
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + a.getPackageName()));
            a.startActivity(i);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "openAppDetail fail: " + t.getMessage());
            return openAppList(a);
        }
    }

    /** 应用列表（部分 ROM 不支持详情页深链）。 */
    public static boolean openAppList(Activity a) {
        try {
            a.startActivity(new Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS));
            return true;
        } catch (Throwable t) {
            return openSettingsHome(a);
        }
    }

    /** 通知使用权（通知监听服务必需）。 */
    public static boolean openNotificationAccess(Activity a) {
        if (a == null) return false;
        // 0. 优先用 resolveActivity 判断能否打开，避免 startActivity 抛异常被误判
        Intent std = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        if (a.getPackageManager().resolveActivity(std, 0) != null) {
            try {
                a.startActivity(std);
                return true;
            } catch (Throwable ignored) {
            }
        }
        // 1. AOSP 具体 Activity
        try {
            ComponentName cn = new ComponentName("com.android.settings",
                    "com.android.settings.Settings$NotificationAccessSettingsActivity");
            Intent i = new Intent();
            i.setComponent(cn);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
            return true;
        } catch (Throwable ignored) {
        }
        // 2. Android 13+ 统一的通知使用权（部分 ROM 只认这个）
        try {
            ComponentName cn = new ComponentName("com.android.settings",
                    "com.android.settings.notification.NotificationAccessSettings");
            Intent i = new Intent();
            i.setComponent(cn);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
            return true;
        } catch (Throwable ignored) {
        }
        // 3. 小米 HyperOS / MIUI
        try {
            ComponentName cn = new ComponentName("com.miui.securitycenter",
                    "com.miui.permcenter.permissions.AppPermissionsTabActivity");
            Intent i = new Intent();
            i.setComponent(cn);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
            return true;
        } catch (Throwable ignored) {
        }
        // 4. 兜底：跳到应用详情页，提示用户手动找「通知使用权」
        Toast.makeText(a, "请到「设置 → 应用 → 特殊权限 → 通知使用权」中开启本应用",
                Toast.LENGTH_LONG).show();
        return openAppDetail(a);
    }

    /** 电池优化白名单（直接弹系统对话框，用户点「允许」即可）。 */
    public static boolean requestIgnoreBattery(Activity a) {
        if (a == null) return false;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PowerManager pm = (PowerManager) a.getSystemService(Context.POWER_SERVICE);
                if (pm != null && pm.isIgnoringBatteryOptimizations(a.getPackageName())) {
                    return true;
                }
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + a.getPackageName()));
                a.startActivity(i);
                return true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "requestIgnoreBattery fail: " + t.getMessage());
        }
        try {
            a.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            return true;
        } catch (Throwable ignored) {
            return openAppDetail(a);
        }
    }

    /** 自启动管理（小米/OPPO/vivo 等各有入口，逐个试）。 */
    public static boolean openAutoStart(Activity a) {
        if (a == null) return false;
        String[][] targets = {
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                {"com.letv.android.letvsafe", "com.letv.android.letvsafe.AutobootManageActivity"},
        };
        for (String[] t : targets) {
            try {
                Intent i = new Intent();
                i.setComponent(new ComponentName(t[0], t[1]));
                a.startActivity(i);
                return true;
            } catch (Throwable ignored) {
            }
        }
        return openAppDetail(a);
    }

    /** 系统设置首页。 */
    public static boolean openSettingsHome(Activity a) {
        try {
            a.startActivity(new Intent(Settings.ACTION_SETTINGS));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
