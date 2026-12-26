package com.shinian.pay.util;

import android.content.Context;
import android.os.Build;
import android.os.Debug;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * v3.10 诊断日志落盘。
 * <p>
 * 目的：解决「放着不动就没响应」这种只能猜的问题 ——
 * 把崩溃堆栈、主线程卡顿（watchdog）堆栈、当前 Activity 周期事件写进
 * {@code /sdcard/Android/data/<pkg>/files/vmq_diag.log}，
 * 用户下次直接把这个文件发过来就能定位。
 * <p>
 * 全部方法都吞异常：诊断代码本身绝不能成为新的崩溃源。
 */
public final class Diag {

    private static final String TAG = "VmqDiag";
    private static final String FILE_NAME = "vmq_diag.log";
    private static final long MAX_BYTES = 256 * 1024L;

    private static File sFile;
    private static final Object LOCK = new Object();

    private Diag() {
    }

    public static void init(Context ctx) {
        try {
            File dir = new File(ctx.getFilesDir(), "diag");
            if (!dir.exists()) dir.mkdirs();
            sFile = new File(dir, FILE_NAME);
        } catch (Throwable ignored) {
        }
    }

    public static File file() {
        return sFile;
    }

    private static String now() {
        try {
            return new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
        } catch (Throwable t) {
            return "?";
        }
    }

    private static void write(String line) {
        synchronized (LOCK) {
            try {
                if (sFile == null) return;
                if (sFile.length() > MAX_BYTES) {
                    // 超过 256KB 就截掉前半，保留最近的部分
                    byte[] all = readAll(sFile);
                    if (all != null && all.length > MAX_BYTES / 2) {
                        int keep = all.length - (int) (MAX_BYTES / 2);
                        byte[] tail = new byte[all.length - keep];
                        System.arraycopy(all, keep, tail, 0, tail.length);
                        FileOutputStream f = new FileOutputStream(sFile, false);
                        try {
                            f.write("\n----(旧日志已截断)----\n".getBytes("UTF-8"));
                            f.write(tail);
                        } finally {
                            f.close();
                        }
                    }
                }
                FileOutputStream out = new FileOutputStream(sFile, true);
                try {
                    out.write((line + "\n").getBytes("UTF-8"));
                } finally {
                    out.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static byte[] readAll(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                byte[] buf = new byte[(int) Math.min(f.length(), MAX_BYTES + 4096)];
                int n = 0, r;
                while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
                byte[] out = new byte[n];
                System.arraycopy(buf, 0, out, 0, n);
                return out;
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    /** 埋点：记录一条生命周期/操作事件（线程名 + 时间）。 */
    public static void log(String msg) {
        try {
            write("[" + now() + "][" + Thread.currentThread().getName() + "] " + msg);
        } catch (Throwable ignored) {
        }
    }

    /** 未捕获异常落盘（含堆栈）。 */
    public static void error(String tag, Throwable t) {
        try {
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println("[" + now() + "] !! " + tag + " : " + t);
            t.printStackTrace(pw);
            pw.flush();
            write(sw.toString());
        } catch (Throwable ignored) {
        }
    }

    /** 把主线程此刻的调用栈抓下来（用于卡顿现场）。 */
    public static void dumpMainThread(String reason) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("\n================ 主线程卡顿 ================\n");
            sb.append("[").append(now()).append("] ").append(reason).append("\n");
            try {
                sb.append("设备: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
                        .append(" Android ").append(Build.VERSION.RELEASE).append("\n");
            } catch (Throwable ignored) {
            }
            try {
                sb.append("内存: ").append(android.os.Process.myPid()).append(" pid, ")
                        .append(Runtime.getRuntime().maxMemory() / 1024 / 1024).append("MB max\n");
            } catch (Throwable ignored) {
            }
            StackTraceElement[] st = null;
            try {
                st = Looper.getMainLooper().getThread().getStackTrace();
            } catch (Throwable ignored) {
            }
            if (st != null) {
                for (StackTraceElement e : st) {
                    sb.append("\tat ").append(e.toString()).append("\n");
                }
            } else {
                sb.append("（取不到主线程栈）\n");
            }
            sb.append("============================================\n");
            write(sb.toString());
        } catch (Throwable ignored) {
        }
    }

    /** 读取诊断日志全文（「我的上报」用）。 */
    public static String readAll() {
        synchronized (LOCK) {
            byte[] all = sFile == null ? null : readAll(sFile);
            if (all == null) return "";
            try {
                return new String(all, "UTF-8");
            } catch (Throwable t) {
                return "";
            }
        }
    }

    /** 清空诊断日志。 */
    public static void clear() {
        synchronized (LOCK) {
            try {
                if (sFile != null && sFile.exists()) {
                    FileOutputStream out = new FileOutputStream(sFile, false);
                    out.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
