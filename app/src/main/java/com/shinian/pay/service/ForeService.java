package com.shinian.pay.service;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;
import androidx.annotation.Nullable;
import com.shinian.pay.R;
import com.shinian.pay.ui.MainActivity;


public class ForeService extends Service {

    /**
     * 通知栏常驻类
     */
    private static final String TAG = "ForeService";
    private static final String NOTIFICATION_CHANNEL_ID = "vmq_core_service";
    private static final String NOTIFICATION_CHANNEL_NAME = "V免签监控端_Pro 核心服务";
    private static final int NOTIFICATION_ID = 1;

    @Override
    public void onCreate() {
        Log.d(TAG, "onCreate() called");
        super.onCreate();
        // 注意：不在这里调用 setNotification()
        // Android 14 要求在 onStartCommand 中快速调用 startForeground()
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d(TAG, "onStartCommand() called");
        // Android 14 关键修复：立即调用 startForeground()
        // 必须在 5 秒内完成，越快越好
        setNotification();
        // 顺带拉起独立心跳守护服务，形成双保险
        try {
            HeartbeatService.start(this);
        } catch (Throwable t) {
            Log.w(TAG, "启动心跳守护服务失败：" + t.getMessage());
        }
        // 确保服务被杀死后重启
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        Log.d(TAG, "onDestroy() called");
        stopForeground(true);
        super.onDestroy();
    }

    /**
     * 设置前台服务通知
     * <p>
     * v3.11：方法内所有失败路径都必须「至少调用一次 startForeground」——
     * 这个 Service 一般由 {@code startForegroundService()} 拉起，系统欠着一条
     * 「5 秒内必须 startForeground」的账。旧版在 notificationManager == null 时
     * 直接 return（连降级都不走），或者两层 catch 都失败时什么都不做，
     * 系统就会抛 ForegroundServiceDidNotStartInTimeException 杀进程（= 用户看到的「无响应」）。
     * 所以这里改成：兜底通知（纯 Notification()，无需渠道），确保一定会调一次。
     */
    public void setNotification() {
        Log.d(TAG, "设置前台通知");

        boolean started = false;
        try {
            NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (notificationManager == null) {
                Log.e(TAG, "通知管理器不可用");
            } else {
                // 创建通知渠道（Android O 及以上）
                createNotificationChannel(notificationManager);

                // 构建通知
                Notification notification = buildNotification();

                // 启动前台服务，指定前台服务类型
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    // Android 14+：specialUse，避免 dataSync 类服务被系统限制时长
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                    Log.d(TAG, "使用 Android 14+ specialUse 方式启动前台服务");
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // Android 12~13 需要指定前台服务类型
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
                    Log.d(TAG, "使用 Android 12+ 方式启动前台服务");
                } else {
                    // Android 8.0+ / 7.x 及以下
                    startForeground(NOTIFICATION_ID, notification);
                    Log.d(TAG, "使用旧版本方式启动前台服务");
                }
                started = true;
            }
        } catch (Exception e) {
            Log.e(TAG, "启动前台服务失败：" + e.getMessage(), e);
            // 如果启动失败，尝试降级方案
            try {
                Notification notification = buildNotification();
                startForeground(NOTIFICATION_ID, notification);
                Log.d(TAG, "使用降级方案启动前台服务成功");
                started = true;
            } catch (Exception e2) {
                Log.e(TAG, "降级方案也失败了：" + e2.getMessage(), e2);
            }
        }
        if (!started) {
            // 最后兜底：哪怕通知内容不好看，也必须把 startForeground 兑现掉，
            // 否则系统一定会在 5 秒后抛 ForegroundServiceDidNotStartInTimeException。
            try {
                Notification fallback = new Notification();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(NOTIFICATION_ID, fallback, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                } else {
                    startForeground(NOTIFICATION_ID, fallback);
                }
                Log.w(TAG, "使用兜底空通知完成 startForeground");
            } catch (Throwable t3) {
                Log.e(TAG, "兜底 startForeground 仍失败：" + t3.getMessage(), t3);
            }
        }
    }
    
    /**
     * 创建通知渠道（Android O 及以上必需）
     * @param notificationManager 通知管理器
     */
    private void createNotificationChannel(NotificationManager notificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                NOTIFICATION_CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT
            );
            channel.enableLights(true);
            channel.setLightColor(Color.GREEN);
            channel.setShowBadge(true);
            notificationManager.createNotificationChannel(channel);
        }
    }
    
    /**
     * 构建前台服务通知
     * @return 通知对象
     */
    private Notification buildNotification() {
        String content = "服务正在后台运行中！";
        Intent intent = new Intent(this, MainActivity.class);

        // Android 14 兼容性修复：使用 FLAG_IMMUTABLE
        int pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                pendingIntentFlags
        );
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder builder = new Notification.Builder(this, NOTIFICATION_CHANNEL_ID);
            builder.setLargeIcon(BitmapFactory.decodeResource(getResources(), R.drawable.ic_notification))
                   .setSmallIcon(R.drawable.ic_notification)
                   .setContentTitle(getString(R.string.app_name))
                   .setContentText(content)
                   .setWhen(System.currentTimeMillis())
                   .setContentIntent(pendingIntent)
                    .setAutoCancel(false)
                    .setOngoing(true); // 设置为常驻通知
            // Android 10+ setTicker 已废弃，但为了兼容保留
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                builder.setTicker(content);
            }
            Notification notification = builder.build();
            notification.flags = Notification.FLAG_ONGOING_EVENT;
            return notification;
        } else {
            Notification.Builder builder = new Notification.Builder(this);
            builder.setLargeIcon(BitmapFactory.decodeResource(getResources(), R.drawable.ic_notification))
                   .setSmallIcon(R.drawable.ic_notification)
                   .setContentTitle(getString(R.string.app_name))
                   .setContentText(content)
                   .setTicker(content)
                   .setWhen(System.currentTimeMillis())
                   .setContentIntent(pendingIntent)
                    .setAutoCancel(false)
                    .setOngoing(true);
            Notification notification = builder.build();
            notification.flags = Notification.FLAG_ONGOING_EVENT;
            return notification;
        }
    }


    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /**
     * 供其它服务复用的前台通知（避免重复实现渠道与 PendingIntent 逻辑）。
     * <p>
     * ⚠️ v3.11 修复：旧版这个方法整个包在 {@code catch (Throwable ignored)} 里，
     * 而且只有在 {@code context instanceof Service} 时才调用 {@code startForeground()}。
     * 调用方 {@link HeartbeatService} 是由 {@code startForegroundService()} 拉起的
     * （系统欠着一条「5 秒内必须 startForeground」的账），一旦这里没真正执行
     * {@code startForeground()}，系统就会对主线程抛
     * {@code ForegroundServiceDidNotStartInTimeException} —— 用户看到的就是「无响应」。
     * <p>
     * 现在：返回是否真的成功调用了 startForeground；即使通知构建失败，也会用一条
     * 最简空通知补一次 startForeground —— 宁可通知栏难看，也绝不能让系统欠账杀进程。
     * 异常不再被吞掉，改为记日志。
     */
    public static boolean promoteToForeground(Context context, int notificationId) {
        if (context == null) return false;
        try {
            if (!(context instanceof Service)) {
                Log.w(TAG, "promoteToForeground: context 不是 Service，无法 startForeground");
                return false;
            }
            Service svc = (Service) context;
            try {
                NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        NotificationChannel channel = new NotificationChannel(
                                NOTIFICATION_CHANNEL_ID, "V免签监控端_Pro 核心服务", NotificationManager.IMPORTANCE_LOW);
                        channel.setDescription("用于显示核心服务运行状态");
                        nm.createNotificationChannel(channel);
                    }
                } else {
                    Log.e(TAG, "promoteToForeground: 通知管理器不可用（降级为空通知）");
                }
                Notification.Builder builder;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    builder = new Notification.Builder(context, NOTIFICATION_CHANNEL_ID);
                } else {
                    builder = new Notification.Builder(context);
                }
                builder.setContentTitle("V免签监控端_Pro")
                        .setContentText("收款监听与心跳服务运行中")
                        .setSmallIcon(R.drawable.ic_notification)
                        .setOngoing(true);
                Notification notification = builder.build();
                startForegroundFor(svc, notificationId, notification);
                Log.d(TAG, "promoteToForeground 成功 id=" + notificationId);
                return true;
            } catch (Throwable t) {
                Log.e(TAG, "promoteToForeground 构建通知失败，改用空通知兜底：" + t, t);
                try {
                    startForegroundFor(svc, notificationId, new Notification());
                    Log.w(TAG, "promoteToForeground 空通知兜底成功 id=" + notificationId);
                    return true;
                } catch (Throwable t2) {
                    Log.e(TAG, "promoteToForeground 空通知兜底也失败：" + t2, t2);
                    return false;
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "promoteToForeground 失败：" + t, t);
            return false;
        }
    }

    /** 按 SDK 版本选对应的 startForeground 重载（Android 14+ 需要 foregroundServiceType）。 */
    private static void startForegroundFor(Service svc, int notificationId, Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Android 14+：specialUse 更宽松，不会被 dataSync 的 6 小时限制打断
            svc.startForeground(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            svc.startForeground(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            svc.startForeground(notificationId, notification);
        }
    }
}
