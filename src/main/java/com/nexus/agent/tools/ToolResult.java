package com.nexus.agent.tools;

/** 工具执行结果 —— 失败时 isError=true, 错误信息会反馈给模型由其调整策略(异常恢复闭环)。 */
public record ToolResult(String content, boolean isError, long latencyMs) {

    public static ToolResult ok(String content, long latencyMs) {
        return new ToolResult(content, false, latencyMs);
    }

    public static ToolResult error(String message, long latencyMs) {
        return new ToolResult("Error: " + message, true, latencyMs);
    }

    /** 截断过长输出, 保护上下文预算。 */
    public static String truncate(String content, int maxChars) {
        if (content == null) return "";
        if (content.length() <= maxChars) return content;
        return content.substring(0, maxChars)
                + "\n... [输出截断, 共 " + content.length() + " 字符]";
    }
}
