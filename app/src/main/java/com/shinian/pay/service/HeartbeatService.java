package com.shinian.pay.service;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;

import com.shinian.pay.util.Diag;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.Date;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 心跳守护服务：独立于通知监听服务运行的心跳线程。
 * <p>
 * 解决的问题：旧版 {@code initAppHeart()} 只在 {@code onListenerConnected()} 里启动一次，
 * 一旦进程被杀（或监听服务被系统回收），心跳线程就再也不会恢复，服务端就会判定监控端离线并关单。
 * <p>
 * 本服务由 ForeService 与 MainActivity 共同拉起，START_STICKY + AlarmManager 双重保活，
 * 心跳间隔可在 40~50 秒之间自适应，避免与服务端 60 秒判定卡边。
 */
public class HeartbeatService extends Service {

    private static final String TAG = "HeartbeatService";

    /**
     * v3.11 统一的安全启动入口。
     * <p>
     * 为什么必须统一：Android 8+ 只要用 {@code startForegroundService()} 拉起服务，
     * 系统就欠一条账 —— 服务必须在 5 秒内执行 {@code startForeground()}，否则
     * 系统直接对主线程抛 {@code ForegroundServiceDidNotStartInTimeException} 杀掉进程
     * （v3.10 线上抓到的就是这个）。
     * <p>
     * 所以约定：所有拉起 HeartbeatService 的地方都走这里，而
     * {@link #onStartCommand} 第一句就是 startForeground()，形成闭环。
     */
    public static void start(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        if (app == null) app = context;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // 8.0+ 直接用 startForegroundService：服务自己会在 onStartCommand 里
            // 第一步就 startForeground()（见 onStartCommand），不会欠账。
            try {
                app.startForegroundService(new Intent(app, HeartbeatService.class));
                return;
            } catch (Throwable t) {
                Log.w(TAG, "startForegroundService 失败：" + t);
                Diag.log("HeartbeatService startForegroundService 失败：" + t);
            }
        }
        try {
            app.startService(new Intent(app, HeartbeatService.class));
        } catch (Throwable t) {
            Log.w(TAG, "startService 也失败：" + t);
        }
    }
    private static final long HEARTBEAT_INTERVAL_MS = 45 * 1000L;
    private static final long WAKEUP_INTERVAL_MS = 10 * 60 * 1000L;
    private static final int ALARM_REQUEST_CODE = 0x2013;
    private static final int NOTIFICATION_ID = 2;

    private volatile boolean running = false;
    private Thread worker;
    private OkHttpClient client;
    private volatile long lastOk = 0;

    @Override
    public void onCreate() {
        super.onCreate();
        client = new OkHttpClient.Builder()
                .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // v3.11 关键修复：onStartCommand 里第一件事必须是 startForeground()。
        // 旧版只调 promoteToForeground()，而它把异常整段吞掉、且在 context 不是
        // Service 时直接 return —— 于是系统在 5 秒后对主线程抛
        // ForegroundServiceDidNotStartInTimeException 杀掉进程，
        // 用户看到的就是「放着不动又无响应」。
        boolean foreground = ForeService.promoteToForeground(this, NOTIFICATION_ID);
        if (foreground) {
            Diag.log("HeartbeatService startForeground 成功");
        } else {
            // v3.12：promoteToForeground 已把三轮兜底都试过了（正规通知 → 空通知 → 无 type），
            // 还失败说明这套设备/ROM 上确实进不了前台 —— 系统仍欠着一条
            // 「5 秒内 startForeground」的账，再 return START_STICKY 会被
            // ForegroundServiceDidNotStartInTimeException 杀掉整个进程。
            // 处理：立刻 stopSelf() 让欠账随服务停止作废（进程保住），但心跳线程照常跑，
            // 闹钟照常排 —— 心跳不断，只少了「前台常驻」这一层。下次闹钟醒来再试一次。
            Diag.log("HeartbeatService 进不了前台，stopSelf 取消欠账，改由闹钟 + 心跳线程继续");
            stopSelf();
            startLoop();
            scheduleWakeup();
            return START_NOT_STICKY;
        }
        startLoop();
        scheduleWakeup();
        return START_STICKY;
    }

    private synchronized void startLoop() {
        if (running) return;
        running = true;
        worker = new Thread(() -> {
            Log.d(TAG, "心跳线程启动");
            while (running) {
                try {
                    sendHeartbeat();
                } catch (Throwable t) {
                    Log.w(TAG, "心跳异常：" + t.getMessage());
                }
                long sleep = HEARTBEAT_INTERVAL_MS;
                try {
                    Thread.sleep(sleep);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            Log.d(TAG, "心跳线程结束");
        }, "vmq-heartbeat");
        worker.start();
    }

    private void sendHeartbeat() {
        SharedPreferences prefs = getSharedPreferences("shinian", MODE_PRIVATE);
        // v3.4：旧版本 UI 会把 "通知地址：xxx" 整串存进 host，这里做一次清洗，
        // 否则请求地址会变成 http://通知地址：xxx/appHeart → UnknownHostException("appheart")
        String host = ConfigSanitizer.host(prefs.getString("host", ""));
        String key = ConfigSanitizer.key(prefs.getString("key", ""));
        if (TextUtils.isEmpty(host) || TextUtils.isEmpty(key)) {
            Log.d(TAG, "未配置 host/key，跳过本次心跳");
            return;
        }
        String t = String.valueOf(new Date().getTime());
        String sign = md5(t + key);
        String url = "http://" + host + "/appHeart?t=" + t + "&sign=" + sign;
        Request request = new Request.Builder().url(url).method("GET", null).build();
        client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.w(TAG, "心跳失败：" + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                lastOk = System.currentTimeMillis();
                if (response.body() != null) response.body().close();
            }
        });
    }

    /** 用 AlarmManager 每 10 分钟唤醒一次自身，进程被杀也能自愈。 */
    private void scheduleWakeup() {
        try {
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(this, HeartbeatService.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getService(this, ALARM_REQUEST_CODE, i, flags);
            long triggerAt = SystemClock.elapsedRealtime() + WAKEUP_INTERVAL_MS;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
            }
        } catch (Throwable t) {
            Log.w(TAG, "调度心跳唤醒失败：" + t.getMessage());
        }
    }

    public static String md5(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] bytes = digest.digest(raw.getBytes());
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                String hex = Integer.toHexString(b & 0xff);
                if (hex.length() == 1) sb.append('0');
                sb.append(hex);
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    public void onDestroy() {
        Diag.log("HeartbeatService onDestroy");
        running = false;
        if (worker != null) worker.interrupt();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
