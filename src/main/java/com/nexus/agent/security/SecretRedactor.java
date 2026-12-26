package com.nexus.agent.security;

import java.util.regex.Pattern;

/**
 * 敏感信息脱敏 —— 事件流/日志/工具输出进入可观测层前统一过滤。
 * 覆盖: API Key / 密码 / Token / 身份证号 / 手机号 / 银行卡号。
 */
public final class SecretRedactor {

    private SecretRedactor() {}

    private static final Pattern[] PATTERNS = {
            Pattern.compile("(?i)(sk-[a-zA-Z0-9_-]{10,})"),
            Pattern.compile("(?i)(api[_-]?key[\"'\\s:=]+)([a-zA-Z0-9_-]{12,})"),
            Pattern.compile("(?i)(password|passwd|secret|token)[\"'\\s:=]+([^\\s,;]{6,})"),
            Pattern.compile("\\b(1[3-9]\\d{9})\\b"),                     // 手机号
            Pattern.compile("\\b(\\d{17}[0-9Xx])\\b"),                  // 身份证
            Pattern.compile("\\b(\\d{16,19})\\b"),                      // 银行卡
    };

    public static String redact(String text) {
        if (text == null || text.isEmpty()) return text;
        String out = text;
        for (Pattern p : PATTERNS) {
            out = p.matcher(out).replaceAll("$1***REDACTED***");
        }
        return out;
    }
}
