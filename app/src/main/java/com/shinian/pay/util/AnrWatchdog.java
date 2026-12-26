package com.shinian.pay.util;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * v3.10 主线程卡顿看门狗。
 * <p>
 * 原理：主线程 Handler 每 2 秒 post 一次心跳；如果某次超过 6 秒才回来，
 * 说明主线程被阻塞了（很可能就是用户看到的「无响应」），
 * 立刻把主线程当前调用栈写进诊断日志，事后能直接看到卡在哪一行。
 * <p>
 * 同时把 Activity 的 create/resume/pause/destroy 时间点写进日志，
 * 用于判断「放着不动」时到底还有没有界面事件在发生。
 */
public final class AnrWatchdog {

    private static final long TICK_MS = 2000L;
    private static final long STALL_MS = 6000L;

    private static boolean started = false;
    private static long lastTick = 0;

    private AnrWatchdog() {
    }

    public static void install(Application app) {
        if (started || app == null) return;
        started = true;
        try {
            final Handler h = new Handler(Looper.getMainLooper());
            app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override
                public void onActivityCreated(Activity activity, Bundle b) {
                    Diag.log("Activity onCreate " + activity.getClass().getSimpleName());
                }

                @Override
                public void onActivityStarted(Activity activity) {
                }

                @Override
                public void onActivityResumed(Activity activity) {
                    Diag.log("Activity onResume " + activity.getClass().getSimpleName());
                }

                @Override
                public void onActivityPaused(Activity activity) {
                    Diag.log("Activity onPause " + activity.getClass().getSimpleName());
                }

                @Override
                public void onActivityStopped(Activity activity) {
                }

                @Override
                public void onActivitySaveInstanceState(Activity activity, Bundle b) {
                }

                @Override
                public void onActivityDestroyed(Activity activity) {
                    Diag.log("Activity onDestroy " + activity.getClass().getSimpleName());
                }
            });

            lastTick = System.currentTimeMillis();
            h.postDelayed(TICK, TICK_MS);
        } catch (Throwable ignored) {
        }
    }

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            try {
                long now = System.currentTimeMillis();
                long gap = now - lastTick;
                if (gap > STALL_MS) {
                    Diag.dumpMainThread("主线程已被阻塞 " + gap + "ms（看门狗触发）");
                }
                lastTick = now;
                new Handler(Looper.getMainLooper()).postDelayed(this, TICK_MS);
            } catch (Throwable ignored) {
            }
        }
    };
}
