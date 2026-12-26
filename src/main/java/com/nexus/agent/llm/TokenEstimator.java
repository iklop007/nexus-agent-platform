package com.nexus.agent.llm;

import com.nexus.agent.llm.LlmTypes.Block;
import com.nexus.agent.llm.LlmTypes.LlmRequest;

/**
 * 本地 Token 估算器。
 * 真实 Provider 的 token 用量以 API 返回的 usage 为准;
 * 确定性仿真模式下用启发式估算(中文按字符、英文按 ~4字符/token 分段),
 * 用于上下文预算管理与成本展示。
 */
public final class TokenEstimator {

    private TokenEstimator() {}

    /** 估算文本 token 数。 */
    public static long estimateText(String text) {
        if (text == null || text.isEmpty()) return 0;
        long tokens = 0;
        int asciiRun = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 128) {
                asciiRun++;
                if (asciiRun == 4) { tokens++; asciiRun = 0; }
            } else {
                tokens++;            // 非 ASCII(CJK 等)按字符计
                if (asciiRun > 0) { tokens++; asciiRun = 0; }
            }
        }
        return tokens + (asciiRun > 0 ? 1 : 0);
    }

    public static long estimateRequest(LlmRequest req) {
        long total = req.system == null ? 0 : estimateText(req.system);
        for (LlmTypes.Message m : req.messages) {
            for (Block b : m.blocks) {
                switch (b.type) {
                    case TEXT -> total += estimateText(b.text);
                    case TOOL_USE -> total += estimateText(b.toolName) + 20
                            + estimateText(String.valueOf(b.toolInput));
                    case TOOL_RESULT -> total += estimateText(b.toolContent) + 10;
                }
            }
        }
        for (var tool : req.tools) total += estimateText(String.valueOf(tool)) + 24;
        return total;
    }
}
