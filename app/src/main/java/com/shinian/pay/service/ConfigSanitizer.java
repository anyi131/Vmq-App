package com.shinian.pay.service;

/**
 * v3.4 配置清洗工具（服务层使用，避免依赖 UI 层）。
 * <p>
 * 历史问题：旧版 MainActivity 会把 TextView 的完整文案
 * （如 "通知地址：vmq.52yfx.cn"）当成 host 存进 SharedPreferences，
 * 后台心跳拼出 http://通知地址：xxx/appHeart，最终报
 * {@code Unable to resolve host "appheart": No address associated with hostname}。
 */
public final class ConfigSanitizer {

    private ConfigSanitizer() {
    }

    public static String host(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        String[] prefixes = {"通知地址：", "通知地址:", "地址：", "地址:", "服务器地址：", "服务器地址:"};
        for (String p : prefixes) {
            if (s.startsWith(p)) {
                s = s.substring(p.length()).trim();
            }
        }
        if (s.regionMatches(true, 0, "http://", 0, 7)) s = s.substring(7);
        if (s.regionMatches(true, 0, "https://", 0, 8)) s = s.substring(8);
        int slash = s.indexOf('/');
        if (slash > 0) s = s.substring(0, slash);
        s = s.trim().replace(" ", "");
        while (s.startsWith("/")) s = s.substring(1);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (s.contains("请手动配置") || s.equalsIgnoreCase("null")) return "";
        return s;
    }

    public static String key(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.startsWith("通讯密钥：")) s = s.substring(5).trim();
        if (s.startsWith("通讯密钥:")) s = s.substring(5).trim();
        return s;
    }
}
