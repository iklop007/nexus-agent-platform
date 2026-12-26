package com.nexus.agent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nexus.agent.llm.LlmTypes.Block;
import com.nexus.agent.llm.LlmTypes.LlmException;
import com.nexus.agent.llm.LlmTypes.LlmRequest;
import com.nexus.agent.llm.LlmTypes.LlmResponse;
import com.nexus.agent.llm.LlmTypes.Message;
import com.nexus.agent.llm.LlmTypes.StopReason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Claude Messages API 适配器 —— 严格按官方 wire 协议实现。
 *
 * 关键契约(与官方文档对齐):
 *  - POST https://api.anthropic.com/v1/messages
 *  - Headers: x-api-key / anthropic-version: 2023-06-01
 *  - 当前模型(claude-opus-5 / claude-sonnet-5): 不支持采样参数(temperature/top_p 会 400),
 *    不显式传 thinking 即默认 adaptive thinking;
 *  - 多工具调用: 所有 tool_result 必须在同一条 user 消息中一次性回传;
 *  - stop_reason 必须处理: end_turn / tool_use / max_tokens / refusal(安全检查拒答);
 *  - 工具输入永远用 JSON 解析, 不做字符串匹配。
 *
 * 说明: 平台是"多 Provider 统一网关"架构(Anthropic / OpenAI 兼容 / 本地仿真),
 * 统一使用 JDK 原生 java.net.http 栈 + 统一流式/协议映射层, 保持零外部 SDK 依赖。
 */
@Component
public class AnthropicProvider implements LlmProvider {

    private static final Logger log = LoggerFactory.getLogger(AnthropicProvider.class);
    private static final String ENDPOINT = "https://api.anthropic.com/v1/messages";
    private static final String API_VERSION = "2023-06-01";

    private final ObjectMapper mapper;
    private final HttpClient http;
    private final String apiKey;

    public AnthropicProvider(ObjectMapper mapper,
                             @Value("${ANTHROPIC_API_KEY:}") String apiKey) {
        this.mapper = mapper;
        this.apiKey = apiKey;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    @Override public String name() { return "anthropic"; }
    @Override public boolean isReal() { return true; }
    @Override public boolean configured() { return apiKey != null && !apiKey.isBlank(); }

    @Override
    public LlmResponse complete(LlmRequest request) {
        if (!configured()) {
            throw new LlmException(LlmException.Kind.AUTH, "ANTHROPIC_API_KEY 未配置");
        }
        ObjectNode body = buildBody(request);
        HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(ENDPOINT))
                .timeout(Duration.ofSeconds(120))
                .header("Content-Type", "application/json")
                .header("x-api-key", apiKey)
                .header("anthropic-version", API_VERSION)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        try {
            HttpResponse<String> resp = http.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 429) {
                throw new LlmException(LlmException.Kind.RATE_LIMIT, "Anthropic 限流(429)");
            }
            if (resp.statusCode() == 401 || resp.statusCode() == 403) {
                throw new LlmException(LlmException.Kind.AUTH, "Anthropic 鉴权失败(" + resp.statusCode() + ")");
            }
            if (resp.statusCode() >= 500) {
                throw new LlmException(LlmException.Kind.SERVER, "Anthropic 服务端错误(" + resp.statusCode() + ")");
            }
            if (resp.statusCode() != 200) {
                throw new LlmException(LlmException.Kind.BAD_REQUEST, "Anthropic 请求错误(" + resp.statusCode() + "): " + resp.body());
            }
            return parseResponse(resp.body(), request);
        } catch (LlmException e) {
            throw e;
        } catch (java.net.http.HttpTimeoutException e) {
            throw new LlmException(LlmException.Kind.TIMEOUT, "Anthropic 请求超时", e);
        } catch (Exception e) {
            throw new LlmException(LlmException.Kind.SERVER, "Anthropic 网络错误: " + e.getMessage(), e);
        }
    }

    private ObjectNode buildBody(LlmRequest request) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", request.model);
        body.put("max_tokens", request.maxTokens);
        if (request.system != null && !request.system.isBlank()) {
            // 稳定的 system 前缀 + cache_control: 多轮 agent 循环中命中 prompt cache
            ArrayNode system = body.putArray("system");
            ObjectNode textBlock = system.addObject();
            textBlock.put("type", "text");
            textBlock.put("text", request.system);
            textBlock.set("cache_control", mapper.createObjectNode().put("type", "ephemeral"));
        }
        ArrayNode messages = body.putArray("messages");
        for (Message m : request.messages) {
            ObjectNode msg = messages.addObject();
            msg.put("role", m.role.name().toLowerCase());
            ArrayNode content = msg.putArray("content");
            for (Block b : m.blocks) {
                switch (b.type) {
                    case TEXT -> content.addObject().put("type", "text").put("text", b.text);
                    case TOOL_USE -> {
                        ObjectNode tu = content.addObject();
                        tu.put("type", "tool_use");
                        tu.put("id", b.toolUseId);
                        tu.put("name", b.toolName);
                        tu.set("input", mapper.valueToTree(b.toolInput));
                    }
                    case TOOL_RESULT -> {
                        ObjectNode tr = content.addObject();
                        tr.put("type", "tool_result");
                        tr.put("tool_use_id", b.toolUseId);
                        tr.put("content", b.toolContent);
                        if (b.toolError) tr.put("is_error", true);
                    }
                }
            }
        }
        if (!request.tools.isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            for (Map<String, Object> tool : request.tools) {
                ObjectNode t = tools.addObject();
                t.put("name", (String) tool.get("name"));
                t.put("description", (String) tool.get("description"));
                t.set("input_schema", mapper.valueToTree(tool.get("input_schema")));
            }
        }
        return body;
    }

    private LlmResponse parseResponse(String body, LlmRequest request) {
        try {
            JsonNode root = mapper.readTree(body);
            String stop = root.path("stop_reason").asText("end_turn");
            LlmResponse out = new LlmResponse();
            out.model = root.path("model").asText(request.model);
            out.provider = name();
            JsonNode usage = root.path("usage");
            out.usage = new LlmTypes.Usage(usage.path("input_tokens").asLong(), usage.path("output_tokens").asLong());
            for (JsonNode block : root.path("content")) {
                String type = block.path("type").asText();
                switch (type) {
                    case "text" -> out.blocks.add(Block.text(block.path("text").asText()));
                    case "thinking" -> { /* 思维块不回传 UI, 忽略 */ }
                    case "tool_use" -> out.blocks.add(Block.toolUse(
                            block.path("id").asText(),
                            block.path("name").asText(),
                            mapper.convertValue(block.path("input"), Map.class)));
                    default -> log.debug("忽略未知 content block: {}", type);
                }
            }
            // stop_reason 分派 —— 安全检查拒答必须显式处理, 不能盲目读 content
            out.stopReason = switch (stop) {
                case "tool_use" -> StopReason.TOOL_USE;
                case "max_tokens" -> StopReason.MAX_TOKENS;
                case "refusal" -> StopReason.REFUSAL;
                default -> StopReason.END_TURN;
            };
            if (out.stopReason == StopReason.REFUSAL) {
                JsonNode details = root.path("stop_details");
                log.warn("模型拒答: category={} explanation={}",
                        details.path("category").asText("unknown"),
                        details.path("explanation").asText(""));
                out.blocks.add(Block.text("(模型安全策略拒绝了本次请求: "
                        + details.path("category").asText("unknown") + ")"));
            }
            return out;
        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            throw new LlmException(LlmException.Kind.SERVER, "Anthropic 响应解析失败: " + e.getMessage(), e);
        }
    }
}
