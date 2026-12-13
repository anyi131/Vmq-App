package com.shinian.pay.receiver;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import com.shinian.pay.service.HeartbeatService;

/**
 * 开机自启 / 闹钟唤醒接收器（v3.5 新增）
 * <p>
 * 1. 手机重启后系统发出 ACTION_BOOT_COMPLETED，重新拉起心跳守护服务 ——
 *    此前 AlarmManager 的唤醒闹钟在重启后会全部失效，导致重启后心跳彻底断掉。
 * 2. 心跳闹钟走的是 {@link PendingIntent#getService}，在 Android 12+ 上
 *    从后台启动前台服务会被限制，可能出现 {@code ForegroundServiceStartNotAllowedException}，
 *    这里吞掉异常并重排闹钟，保证心跳链条不中断。
 */
public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "BootReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        Log.d(TAG, "onReceive: " + action);

        try {
            Intent svc = new Intent(context, HeartbeatService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svc);
            } else {
                context.startService(svc);
            }
        } catch (Throwable t) {
            // Android 12+ 后台启动前台服务受限，退化为普通 startService，由服务自身降级
            Log.w(TAG, "startForegroundService fail: " + t);
            try {
                context.startService(new Intent(context, HeartbeatService.class));
            } catch (Throwable ignored) {
            }
        }

        // 顺手补一次 AlarmManager 待唤醒闹钟（进程重建后 PendingIntent 可能已丢失）
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                Intent i = new Intent(context, HeartbeatService.class);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    flags |= PendingIntent.FLAG_IMMUTABLE;
                }
                PendingIntent pi = PendingIntent.getService(context, 0x2013, i, flags);
                long triggerAt = SystemClock.elapsedRealtime() + 60 * 1000L;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
                } else {
                    am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "reschedule alarm fail: " + t);
        }
    }
}
