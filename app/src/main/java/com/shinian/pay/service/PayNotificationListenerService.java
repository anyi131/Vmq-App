package com.shinian.pay.service;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.icu.text.SimpleDateFormat;
import android.os.*;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;
import androidx.core.app.NotificationCompat;
import com.shinian.pay.ui.MainActivity;
import okhttp3.*;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;


public class PayNotificationListenerService extends NotificationListenerService {

    private static final String TAG = "PayNotService";
    private String host = "";
    private String key = "";
    private Thread newThread = null;
    private PowerManager.WakeLock mWakeLock = null;
    private OkHttpClient okHttpClient; // 复用 OkHttpClient 实例
    private Handler mainHandler; // 复用主线程 Handler

    // MD5 加密
    public static String md5(String string) {
        if (TextUtils.isEmpty(string)) {
            return "";
        }
        MessageDigest md5 = null;
        try {
            md5 = MessageDigest.getInstance("MD5");
            byte[] bytes = md5.digest(string.getBytes());
            String result = "";
            for (byte b : bytes) {
                String temp = Integer.toHexString(b & 0xff);
                if (temp.length() == 1) {
                    temp = "0" + temp;
                }
                result += temp;
            }
            return result;
        } catch (NoSuchAlgorithmException e) {
            e.printStackTrace();
        }
        return "";
    }

    // 释放设备电源锁
    public void releaseWakeLock() {
        if (null != mWakeLock) {
            mWakeLock.release();
            mWakeLock = null;
        }
    }

    // 心跳进程
    public void initAppHeart() {
        Log.d(TAG, "开始启动心跳线程");

        // 防止重复启动
        if (newThread != null) {
            return;
        }
        // 申请设备电源锁
        acquireWakeLock(this);

        // 初始化复用的 OkHttpClient
        if (okHttpClient == null) {
            okHttpClient = new OkHttpClient.Builder()
                    .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                    .build();
        }

        newThread = new Thread(() -> {
            Log.d(TAG, "心跳线程启动！");
            while (true) {
                try {
                    SharedPreferences read = getSharedPreferences("shinian", MODE_PRIVATE);
                    host = ConfigSanitizer.host(read.getString("host", ""));
                    key = ConfigSanitizer.key(read.getString("key", ""));

                    // v3.10：没配置 host/key 时不要发请求（旧版会请求 "http:///appHeart"）
                    if (TextUtils.isEmpty(host) || TextUtils.isEmpty(key)) {
                        Thread.sleep(50 * 1000);
                        continue;
                    }

                    String t = String.valueOf(new Date().getTime());
                    String sign = md5(t + key);
                    Request request = new Request.Builder()
                            .url("http://" + host + "/appHeart?t=" + t + "&sign=" + sign)
                            .method("GET", null)
                            .build();

                    Call call = okHttpClient.newCall(request);
                    call.enqueue(new Callback() {
                        @Override
                        public void onFailure(Call call, IOException e) {
                            final String error = e.getMessage();
                            // v3.10：mainHandler 可能在 onListenerConnected 之前为空（旧版直接 NPE 崩线程）
                            if (mainHandler == null) {
                                mainHandler = new Handler(Looper.getMainLooper());
                            }
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {

                                    if (MainActivity.LogsTextView != null && !MainActivity.LogsTextView.getText().toString().contains("心跳状态错误")) {
                                        //发送监听日志
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                                            sendMonitorLogs(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())
                                                    + "\n" + "心跳状态错误，请重新配置或切换网络环境!\n错误详情：" + error);
                                        }
                                        Toast.makeText(getApplicationContext(), "心跳状态错误，请重新配置或切换网络!", Toast.LENGTH_SHORT).show();
                                    }
                                }
                            });
                        }

                        @Override
                        public void onResponse(Call call, Response response) throws IOException {
                            try {
                                Log.d(TAG, "onResponse heard: " + response.body().string());
                            } catch (Throwable t1) {
                                Log.w(TAG, "心跳响应读取失败：" + t1.getMessage());
                            }
                        }
                    });

                    Thread.sleep(50 * 1000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Throwable t2) {
                    // v3.10：旧版一旦某次循环抛异常，整个心跳线程就静默死掉
                    Log.e(TAG, "心跳循环异常（已忽略，继续）", t2);
                    try {
                        Thread.sleep(10 * 1000);
                    } catch (InterruptedException ie2) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            Log.w(TAG, "心跳线程结束");
        }, "vmq-listener-heartbeat");
        newThread.start();
    }


    // 支付平台包名常量
    private static final String PACKAGE_WECHAT = "com.tencent.mm";
    private static final String PACKAGE_WECHAT_WORK = "com.tencent.wework";
    private static final String PACKAGE_ALIPAY = "com.eg.android.AlipayGphone";
    private static final String PACKAGE_SELF = "com.shinian.pay";
    
    // 微信支付标题关键字
    private static final String[] WECHAT_PAY_TITLES = {
        "微信支付", "微信收款助手", "微信收款商业版", "对外收款", "企业微信","Weixin Cashier Assistant"
    };

    /**
     * 标题模糊匹配关键字（覆盖新版"微信收款到账""收款到账通知""经营账户收款"等模板）。
     * 旧实现用 equals 精确比对，模板一改就整条丢弃且不留日志。
     */
    private static final String[] WECHAT_TITLE_KEYWORDS = {
        "微信支付", "微信收款", "收款助手", "收款商业版", "收款到账", "收款通知",
        "经营账户", "对外收款", "企业微信", "收钱码", "Weixin", "WeChat"
    };
    
    // 金额提取正则表达式（预编译提升性能）
    private static final java.util.regex.Pattern MONEY_PATTERN = 
            java.util.regex.Pattern.compile("\\d+(?:\\.\\d+)?");

    /**
     * 当收到一条消息的时候回调，sbn 即收到的消息
     */
    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        // 获取配置（只在需要时读取）
        SharedPreferences read = getSharedPreferences("shinian", MODE_PRIVATE);
        host = ConfigSanitizer.host(read.getString("host", ""));
        key = ConfigSanitizer.key(read.getString("key", ""));
        
        // 获取通知对象和包名（只获取一次）
        Notification notification = sbn.getNotification();
        String pkg = sbn.getPackageName();
        
        if (notification == null) {
            return;
        }
        
        Bundle extras = notification.extras;
        if (extras == null) {
            return;
        }
        
        String title = extras.getString(NotificationCompat.EXTRA_TITLE, "");
        String content = extras.getString(NotificationCompat.EXTRA_TEXT, "");
        Log.d(TAG, "包名: " + pkg);
        // 根据包名分发处理逻辑
        if (PACKAGE_WECHAT.equals(pkg) || PACKAGE_WECHAT_WORK.equals(pkg)) {
            handleWechatNotification(title, content);
        } else if (PACKAGE_ALIPAY.equals(pkg)) {
            handleAlipayNotification(title, content);
        } else if (PACKAGE_SELF.equals(pkg)) {
            handleSelfTestNotification(content);
        }
    }
    
    /**
     * 从文本内容中提取金额数字
     * @param content 包含金额的文本内容
     * @return 提取到的金额字符串，如果未找到则返回 null
     */
    public static String getMoney(String content) {
        // 空值检查
        if (content == null || content.isEmpty()) return null;

        // 支持多种关键词：收款、付款、到账、转入
        int startIndex = -1;
        String[] keywords = {"收款", "付款", "到账", "转入"};
        for (String keyword : keywords) {
            int index = content.indexOf(keyword);
            if (index >= 0) {
                startIndex = index;
                break;
            }
        }

        // 如果没有找到任何关键词，尝试从整个内容中提取
        String searchText = (startIndex >= 0) ? content.substring(startIndex) : content;

        List<String> validAmounts = new ArrayList<>();
        // 创建正则表达式模式
        java.util.regex.Matcher matcher = MONEY_PATTERN.matcher(searchText);

        while (matcher.find()) {
            String matched = matcher.group();
            if (isValidNumber(matched)) {
                try {
                    double amount = Double.parseDouble(matched);
                    // 金额范围
                    if (amount >= 0.01 && amount <= 999999.99) {
                        validAmounts.add(matched);
                    }
                } catch (NumberFormatException e) {
                    Log.w(TAG, "getMoney: 匹配到无效金额：" + matched);
                }
            }
        }

        if (!validAmounts.isEmpty()) return validAmounts.get(0);
        return null;
    }
    
    /**
     * 处理支付宝收款通知
     */
    private void handleAlipayNotification(String title, String content) {
        if (TextUtils.isEmpty(title) && TextUtils.isEmpty(content)) {
            return;
        }
        
        String money = null;
        String platform = "";
        int platformType = 2;
        
        // 判断是普通收款还是店员通收款（添加括号明确优先级）
        boolean isNormalPay = (title.contains("成功收款") && content.contains("已转入余额")) 
                             || content.contains("通过扫码向你付款");
        boolean isStaffPay = title.contains("店员通") || content.contains("支付宝成功收款");
        
        if (isNormalPay) {
            // 普通收款：优先从标题获取金额
            platform = "支付宝";
            money = getMoney(title);
            if (money == null || money.isEmpty()) {
                money = getMoney(content);
            }
        } else if (isStaffPay) {
            // 店员通收款：优先从内容获取金额
            platform = "支付宝店员";
            platformType = 2; // 保持和普通支付宝一致
            money = getMoney(content);
            if (money == null || money.isEmpty()) {
                money = getMoney(title);
            }
        } else {
            return; // 不匹配的收款类型，直接返回
        }
        
        // 重试一次避免掉单
        if (money == null || money.isEmpty()) {
            if (isNormalPay) {
                money = getMoney(content);
            } else {
                money = getMoney(title);
            }
        }
        
        if (money != null && !money.isEmpty()) {
            try {
                double amount = Double.parseDouble(money);
                Toast.makeText(this, "匹配成功：" + platform + "到账" + money + "元", Toast.LENGTH_LONG).show();
                Log.d(TAG, "onAccessibilityEvent: 匹配成功：" + platform + "到账 " + money + "元");
                appPush(platformType, amount);
            } catch (NumberFormatException e) {
                Log.e(TAG, "解析" + platform + "金额失败：" + money, e);
                showMoneyParseErrorToast(platform);
            }
        } else {
            showMoneyParseErrorToast(platform);
        }
    }
    
    /**
     * 处理自检测试通知
     */
    private void handleSelfTestNotification(String content) {
        if ("测试推送通知，如果程序正常，则会提示监听权限正常".equals(content)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                sendMonitorLogs(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()) 
                               + "\n" + "测试收款监听权限正常！");
            }
        }
    }
    
    /**
     * 显示金额解析错误提示（避免频繁弹出 Toast）
     */
    private void showMoneyParseErrorToast(String platform) {
        if (mainHandler == null) {
            mainHandler = new Handler(Looper.getMainLooper());
        }

        // 记录到日志框
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            sendMonitorLogs(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())
                    + "\n" + "监听到" + platform + "收款消息但未匹配到金额！");
        }

        mainHandler.post(() ->
            Toast.makeText(getApplicationContext(),
                "监听到" + platform + "收款消息但未匹配到金额！",
                Toast.LENGTH_SHORT).show()
        );
    }

    //当移除一条消息的时候回调，sbn是被移除的消息
    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {

    }

    // 申请设备电源锁
    @SuppressLint("InvalidWakeLockTag")
    public void acquireWakeLock(Context context) {
        if (null == mWakeLock) {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            mWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE, "WakeLock");
            if (null != mWakeLock) {
                mWakeLock.acquire();
            }
        }
    }

    /**
     * 推送收款通知到服务器
     * @param type 支付类型：1-微信，2-支付宝
     * @param price 收款金额
     */
    public void appPush(final int type, final double price) {
        SharedPreferences read = getSharedPreferences("shinian", MODE_PRIVATE);
        host = ConfigSanitizer.host(read.getString("host", ""));
        key = ConfigSanitizer.key(read.getString("key", ""));
    
        // 格式化价格，避免精度问题（例如：0.1 变成 0.10000000000000000555）
        String priceStr = String.format("%.2f", price);
            
        Log.d(TAG, "appPush: 开始 - 类型:" + type + ", 金额:" + priceStr);
    
        // 构建请求 URL
        String t = String.valueOf(new Date().getTime());
        String sign = md5(type + priceStr + t + key);
        String url = buildPushUrl(host, type, priceStr, t, sign);
            
        Log.d(TAG, "appPush: URL:" + url);
    
        // 使用复用的 OkHttpClient 实例
        if (okHttpClient == null) {
            okHttpClient = new OkHttpClient.Builder()
                    .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                    .build();
        }
    
        Request request = new Request.Builder().url(url).method("GET", null).build();
        Call call = okHttpClient.newCall(request);
        call.enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                // v3.7：ConnectException 等常常 message 为 null，日志里会变成 "null"，
                // 用户看到一脸问号，这里统一用可读描述
                String error = describeIoError(e);
                Log.e(TAG, "appPush: 请求失败 - " + error);
                    
                // 发送失败日志
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    sendMonitorLogs(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()) 
                            + "\n" + "通知回调失败：" + error);
                }
                    
                // 请求失败后延迟 1 秒自动补回调
                scheduleRetryCallback(type, price, priceStr);
            }
    
            @Override
            public void onResponse(Call call, Response response) throws IOException {
                try {
                    if (response == null) {
                        Log.w(TAG, "appPush: 响应为空，跳过");
                        return;
                    }
                    int httpCode = response.code();
                    String str = response.body() == null ? "" : response.body().string();

                    // v3.7：空响应体不再抛 JSONException。
                    // 服务端对已处理过的重复推送、或 301 未跟随等情况会返回 0 字节，
                    // 旧版直接 new JSONObject("") → "End of input at character 0 of"，
                    // 日志里看起来像失败，实际上一笔已经入账了。
                    if (str == null || str.trim().isEmpty()) {
                        Log.d(TAG, "appPush: 服务端返回空响应(HTTP " + httpCode + ")，视为已处理");
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                            sendMonitorLogs(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())
                                    + "\n" + "通知回调：服务端无返回内容(HTTP " + httpCode + ")，无需补发");
                        }
                        cancelNotification(type);
                        return;
                    }

                    JSONObject result = new JSONObject(str);
                    String msg = result.optString("msg", "");
                    int code = result.optInt("code", -1);

                    logPushResult(type, priceStr, msg, str, false);

                    // v3.7：以 code==1 为准，而不是只看 msg 文本
                    if (code == 1) {
                        cancelNotification(type);
                    } else {
                        Log.w(TAG, "appPush: 服务端未确认 - code:" + code + ", msg:" + msg);
                        scheduleRetryCallback(type, price, priceStr);
                    }

                } catch (JSONException e) {
                    String error = e.getMessage();
                    Log.e(TAG, "appPush: JSON解析失败 - " + error);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        sendMonitorLogs(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())
                                + "\n" + "通知回调失败：" + error);
                    }
                    scheduleRetryCallback(type, price, priceStr);
                } catch (Throwable t) {
                    Log.e(TAG, "appPush: 回调处理异常", t);
                }
            }
        });

    }

    /**
     * 清除支付通知（防止通知栏堆积）
     * @param type 支付类型：1-微信，2-支付宝
     */
    private void cancelNotification(int type) {
        try {
            // 获取所有活跃的通知
            StatusBarNotification[] activeNotifications = getActiveNotifications();
            if (activeNotifications == null || activeNotifications.length == 0) {
                return;
            }

            // 根据支付类型确定要清除的通知包名
            String targetPackage = (type == 1) ? PACKAGE_WECHAT : PACKAGE_ALIPAY;

            // 遍历并清除指定包名的通知
            for (StatusBarNotification sbn : activeNotifications) {
                if (sbn != null && targetPackage.equals(sbn.getPackageName())) {
                    // 取消该通知
                    cancelNotification(sbn.getKey());
                    Log.d(TAG, "cancelNotification: 已清除" + (type == 1 ? "微信" : "支付宝") +
                            "通知 - " + sbn.getPackageName());
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "cancelNotification: 清除通知失败 - " + e.getMessage());
        }
    }

    /**
     * 构建推送 URL（消除重复代码）
     */
    private String buildPushUrl(String host, int type, String priceStr, String t, String sign) {
        return "http://" +
                host +
                "/appPush?t=" +
                t +
                "&type=" +
                type +
                "&price=" +
                priceStr +
                "&sign=" +
                sign;
    }
        
    /**
     * 记录推送结果日志（消除重复代码）
     */
    private void logPushResult(int type, String priceStr, String msg, String data, boolean isRetry) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            String prefix = isRetry ? "自动补回调：" : "";
            String payType = (type == 1) ? "微信支付" : "支付宝";
            String logContent = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())
                    + "\n"
                    + prefix + "监听到" + payType + "收款" + priceStr + "元"
                    + "\t" + "通知回调状态：" + msg
                    + "\n" + "通知回调信息：" + data;
            sendMonitorLogs(logContent);
        }
    }
        
    /** 每次推送的重试计数：key = type + "|" + priceStr，防止无限重试。 */
    private final java.util.Map<String, Integer> retryCounter = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int MAX_RETRY = 3;
    private static final long RETRY_DELAY_MS = 1500L;

    /**
     * 延迟重试回调。
     * <p>
     * v3.7 修复：
     * 1. 网络请求挪到子线程 —— 旧版用 getHtml() 在 postDelayed 的 Runnable 里跑，
     * 而该 Handler 绑的是主线程 Looper，等于在主线程做同步网络请求，会 ANR。
     * 2. 加重试次数上限（MAX_RETRY），避免服务端异常时无限补发。
     * 3. 空响应/非 JSON 响应不再当作异常抛出，直接判定为「已处理」。
     */
    private void scheduleRetryCallback(final int type, final double price, final String priceStr) {
        final String retryKey = type + "|" + priceStr;
        Integer n = retryCounter.get(retryKey);
        final int attempt = (n == null ? 0 : n) + 1;

        if (attempt > MAX_RETRY) {
            retryCounter.remove(retryKey);
            Log.w(TAG, "appPush: 补回调放弃，已达 " + MAX_RETRY + " 次 - " + retryKey);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                sendMonitorLogs(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())
                        + "\n" + "补回调已尝试 " + MAX_RETRY + " 次仍未确认，请手动核对后台订单");
            }
            return;
        }
        retryCounter.put(retryKey, attempt);
        Log.d(TAG, "appPush: 计划补回调 第 " + attempt + " 次 - " + retryKey);

        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                // 真正联网放到后台线程，绝不占用主线程
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        doRetryOnce(type, price, priceStr, attempt, retryKey);
                    }
                }, "vmq-retry-" + attempt).start();
            }
        }, RETRY_DELAY_MS);
    }

    /** 单次补回调（在后台线程执行）。 */
    private void doRetryOnce(final int type, final double price, final String priceStr,
                            final int attempt, final String retryKey) {
        String data = "";
        try {
            String t = String.valueOf(new Date().getTime());
            String sign = md5(type + priceStr + t + key);
            String url = buildPushUrl(host, type, priceStr, t, sign);

            data = getHtml(url);

            if (data == null || data.trim().isEmpty()) {
                Log.d(TAG, "appPush: 补回调第 " + attempt + " 次返回空内容，视为已处理");
                retryCounter.remove(retryKey);
                return;
            }

            JSONObject jsonObject = new JSONObject(data);
            int code = jsonObject.optInt("code", -1);
            String message = jsonObject.optString("msg", "");

            if (code == 1) {
                logPushResult(type, priceStr, message, data, true);
                retryCounter.remove(retryKey);
                final String okData = data;
                // Service 没有 runOnUiThread，用主线程 Handler 回到 UI
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(getApplicationContext(),
                                "补通知回调成功：" + okData,
                                Toast.LENGTH_SHORT).show();
                    }
                });
            } else {
                Log.w(TAG, "appPush: 补回调未确认 - code:" + code + ", msg:" + message);
                scheduleRetryCallback(type, price, priceStr);
            }
        } catch (JSONException e) {
            Log.w(TAG, "appPush: 补回调返回非 JSON：" + safePrefix(data));
            scheduleRetryCallback(type, price, priceStr);
        } catch (Throwable e) {
            String error = describeIoError(e);
            Log.e(TAG, "appPush: 补回调异常 - " + error);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                sendMonitorLogs(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())
                        + "\n" + "补回调第 " + attempt + " 次失败：" + error);
            }
            scheduleRetryCallback(type, price, priceStr);
        }
    }

    /** 把网络异常翻译成一句人话（很多异常的 message 是 null）。 */
    private String describeIoError(Throwable e) {
        if (e == null) return "未知错误";
        String msg = e.getMessage();
        String name = e.getClass().getSimpleName();
        if (e instanceof java.net.UnknownHostException) {
            return "无法解析服务器地址（网络断开或地址填错）";
        }
        if (e instanceof java.net.SocketTimeoutException) {
            return "连接服务器超时";
        }
        if (e instanceof java.net.ConnectException) {
            return "连接被拒绝（服务器未响应）";
        }
        if (e instanceof javax.net.ssl.SSLException) {
            return "HTTPS 握手失败";
        }
        return (msg == null || msg.trim().isEmpty()) ? name : (name + ": " + msg);
    }

    /** 日志里截断长文本，避免刷屏。 */
    private String safePrefix(String s) {
        if (s == null) return "null";
        s = s.replace("\n", " ").trim();
        return s.length() <= 80 ? s : s.substring(0, 80) + "…";
    }

    /**
     * 验证字符串是否为合法的数字格式
     * @param str 待验证的字符串
     * @return true ，false
     */
    private static boolean isValidNumber(String str) {
        if (str == null || str.isEmpty()) {
            return false;
        }

        // 不能以小数点开头或结尾，且只能包含一个小数点
        int dotCount = 0;
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            if (c == '.') {
                dotCount++;
                // 不能有超过一个小数点，或者小数点在开头/结尾
                if (dotCount > 1 || i == 0 || i == str.length() - 1) {
                    return false;
                }
            } else if (!Character.isDigit(c)) {
                return false;
            }
        }
        return true;
    }
    
    /**
     * 处理微信收款通知
     */
    private void handleWechatNotification(String title, String content) {
        // null
        if (TextUtils.isEmpty(title) && TextUtils.isEmpty(content)) return;


        // 标题匹配：先精确（保持原行为），再模糊关键字（兼容新模板）
        boolean isPayTitle = false;
        for (String payTitle : WECHAT_PAY_TITLES) {
            if (payTitle.equals(title)) {
                isPayTitle = true;
                break;
            }
        }
        if (!isPayTitle) {
            for (String kw : WECHAT_TITLE_KEYWORDS) {
                if (title != null && title.contains(kw)) {
                    isPayTitle = true;
                    break;
                }
            }
        }
        if (!isPayTitle) {
            // 新版微信收款通知常见形态：标题是"微信收款到账"/"收款到账通知"，正文含"收款"
            if (content != null && content.contains("收款") && (content.contains("元") || content.contains("到账"))) {
                isPayTitle = true;
            }
        }
        // title 不匹配
        if (!isPayTitle) return;

        // 忽略非入账类消息（"已支付"是付款成功提示，不是收款）
        if (content == null || !content.contains("收款") || content.contains("已支付")) return;


        // 尝试获取金额（重试一次避免掉单）
        String money = getMoney(content);
        if (money == null || money.isEmpty()) {
            money = getMoney(content);
        }

        if (money != null && !money.isEmpty()) {
            try {
                double amount = Double.parseDouble(money);
                Toast.makeText(this, "匹配成功：微信到账" + money + "元", Toast.LENGTH_LONG).show();
                Log.d(TAG, "onAccessibilityEvent: 匹配成功：微信到账 " + money + "元");
                appPush(1, amount);
            } catch (NumberFormatException e) {
                Log.e(TAG, "解析微信金额失败：" + money, e);
                showMoneyParseErrorToast("微信");
            }
        } else {
            showMoneyParseErrorToast("微信");
        }
    }

    // 监听服务连接成功时回调初始化心跳线程
    @Override
    public void onListenerConnected() {
        // 初始化主线程 Handler（只初始化一次）
        if (mainHandler == null) {
            mainHandler = new Handler(Looper.getMainLooper());
        }

        // 初始化心跳线程
        initAppHeart();
        // 兜底：启动独立心跳服务（进程被杀后仍能自愈）
        try {
            Intent hb = new Intent(this, HeartbeatService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(hb);
            } else {
                startService(hb);
            }
        } catch (Throwable t) {
            Log.w(TAG, "启动心跳守护服务失败：" + t.getMessage());
        }
        //延迟发送监听日志
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    sendMonitorLogs(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())
                            + "\n" + "监听服务开启成功！");
                }
            }
        }, 1000);
    }

    // 监听日志
    // v3.10：所有 SharedPreferences 读写改 apply()（异步）。旧版每条日志一次 commit()，
    // 心跳/回调一多就在主线程做同步 fsync，日志越多越慢 —— 这是「放着不动就无响应」的来源之一。
    private void sendMonitorLogs(String msgStr) {
        SharedPreferences read = getSharedPreferences("items", MODE_PRIVATE);
        String logsStr = read.getString("logsStr", "");
            
        // 计算当前日志行数，只保留最近 20 条
        int lineCount = 0;
        int lastIndex = -1;
        for (int i = 0; i < logsStr.length(); i++) {
            if (logsStr.charAt(i) == '\n') {
                lineCount++;
                if (lineCount >= 20) {
                    lastIndex = i;
                    break;
                }
            }
        }
            
        // 如果超过 20 行，截取最后一部分
        if (lastIndex >= 0 && lastIndex < logsStr.length() - 1) {
            logsStr = logsStr.substring(lastIndex + 1);
        }
            
        // 追加新日志
        logsStr = msgStr + "\n" + logsStr;
            
        SharedPreferences.Editor editor = getSharedPreferences("items", MODE_PRIVATE).edit();
        editor.putString("logsStr", logsStr);
        // v3.10：改 apply()。commit() 是同步 fsync，旧版每记一条日志就阻塞一次调用线程
        editor.apply();
    
        //创建消息对象并发送
        Message msg = new Message();
        msg.what = 0;
        Bundle bundle = new Bundle();
        bundle.putString("logsStr", logsStr);
        msg.setData(bundle);
        // v3.10：用 removeMessages(0) 去重 —— 旧版每次 sendMessage 会堆一条，
        // 主线程要重复 setText 整个日志块多次，日志越堆越卡。
        MainActivity.monitorLogHandler.removeMessages(0);
        MainActivity.monitorLogHandler.sendMessage(msg);
    }

    // 获取 HTML（确保资源正确关闭）
    public String getHtml(String path) throws Exception {
        HttpURLConnection conn = null;
        InputStream inStream = null;
        try {
            URL url = new URL(path);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8 * 1000);
            conn.setReadTimeout(10 * 1000); // v3.9：原代码读未设超时，网络卡住会永久阻塞
                
            //通过输入流获取 html 数据
            inStream = conn.getInputStream();
            //获取 html 的二进制数组
            byte[] data = readInputStream(inStream);
            //获取指定字符集解码指定的字节数组构造一个新的字符串
            return new String(data, StandardCharsets.UTF_8);
        } finally {
            // 关闭输入流
            if (inStream != null) {
                try {
                    inStream.close();
                } catch (IOException e) {
                    Log.e(TAG, "关闭输入流失败", e);
                }
            }
            // 断开连接
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // 读取输入流 获取 HTML 二进制数组（调用后需关闭输入流）
    public byte[] readInputStream(InputStream inStream) throws Exception {
        ByteArrayOutputStream outStream = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int len = 0;
        while ((len = inStream.read(buffer)) != -1) {
            outStream.write(buffer, 0, len);
        }
        return outStream.toByteArray();
    }


}
