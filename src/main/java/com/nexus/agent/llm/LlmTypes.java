package com.nexus.agent.llm;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 模型网关统一消息协议 —— 屏蔽 Claude Messages API / OpenAI 兼容 API / 本地仿真大脑的差异。
 * Runtime 只依赖这一层抽象, 不感知具体 Provider 的 wire 格式。
 */
public final class LlmTypes {

    private LlmTypes() {}

    public enum Role { SYSTEM, USER, ASSISTANT }

    public enum BlockType { TEXT, TOOL_USE, TOOL_RESULT }

    public enum StopReason { END_TURN, TOOL_USE, REFUSAL, MAX_TOKENS }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static final class Block {
        public BlockType type;
        public String text;                 // TEXT
        public String toolUseId;            // TOOL_USE / TOOL_RESULT
        public String toolName;             // TOOL_USE
        public Map<String, Object> toolInput; // TOOL_USE(解析后的 JSON, 永远走 JSON 解析, 不做字符串匹配)
        public String toolContent;          // TOOL_RESULT
        public boolean toolError;           // TOOL_RESULT

        public static Block text(String text) { Block b = new Block(); b.type = BlockType.TEXT; b.text = text; return b; }
        public static Block toolUse(String id, String name, Map<String, Object> input) {
            Block b = new Block(); b.type = BlockType.TOOL_USE; b.toolUseId = id; b.toolName = name; b.toolInput = input; return b;
        }
        public static Block toolResult(String toolUseId, String content, boolean isError) {
            Block b = new Block(); b.type = BlockType.TOOL_RESULT; b.toolUseId = toolUseId; b.toolContent = content; b.toolError = isError; return b;
        }
    }

    public static final class Message {
        public Role role;
        public List<Block> blocks = new ArrayList<>();

        public static Message user(String text) { Message m = new Message(); m.role = Role.USER; m.blocks.add(Block.text(text)); return m; }
        public static Message assistant(List<Block> blocks) { Message m = new Message(); m.role = Role.ASSISTANT; m.blocks = blocks; return m; }
    }

    public static final class Usage {
        public long inputTokens;
        public long outputTokens;

        public Usage() {}
        public Usage(long inputTokens, long outputTokens) { this.inputTokens = inputTokens; this.outputTokens = outputTokens; }
        public Usage plus(Usage o) { return new Usage(inputTokens + o.inputTokens, outputTokens + o.outputTokens); }
    }

    /** 一次模型调用请求(单轮)。 */
    public static final class LlmRequest {
        public String model;
        public String system;
        public List<Message> messages = new ArrayList<>();
        public List<Map<String, Object>> tools = new ArrayList<>(); // wire 格式: {name, description, input_schema}
        public int maxTokens = 16000;
        public Map<String, String> metadata = new java.util.HashMap<>(); // agent / runId / task 等
    }

    /** 一次模型调用响应(单轮)。 */
    public static final class LlmResponse {
        public List<Block> blocks = new ArrayList<>();
        public StopReason stopReason = StopReason.END_TURN;
        public Usage usage = new Usage();
        public String model;
        public String provider;

        public String text() {
            StringBuilder sb = new StringBuilder();
            for (Block b : blocks) if (b.type == BlockType.TEXT) sb.append(b.text);
            return sb.toString();
        }

        public List<Block> toolUses() {
            List<Block> out = new ArrayList<>();
            for (Block b : blocks) if (b.type == BlockType.TOOL_USE) out.add(b);
            return out;
        }
    }

    /** 模型调用异常(网关统一异常, 供重试/降级路由使用)。 */
    public static class LlmException extends RuntimeException {
        public enum Kind { AUTH, RATE_LIMIT, TIMEOUT, SERVER, BAD_REQUEST, REFUSED }
        public final Kind kind;
        public LlmException(Kind kind, String message) { super(message); this.kind = kind; }
        public LlmException(Kind kind, String message, Throwable cause) { super(message, cause); this.kind = kind; }
    }
}
