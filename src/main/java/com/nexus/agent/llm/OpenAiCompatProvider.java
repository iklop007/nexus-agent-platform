package com.nexus.agent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nexus.agent.llm.LlmTypes.Block;
import com.nexus.agent.llm.LlmTypes.BlockType;
import com.nexus.agent.llm.LlmTypes.LlmException;
import com.nexus.agent.llm.LlmTypes.LlmRequest;
import com.nexus.agent.llm.LlmTypes.LlmResponse;
import com.nexus.agent.llm.LlmTypes.Message;
import com.nexus.agent.llm.LlmTypes.StopReason;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * OpenAI 兼容 Chat Completions 适配器 —— 覆盖 DeepSeek / 通义千问 / GLM / OpenAI 等端点。
 * 统一映射到平台消息协议(与 AnthropicProvider 相同的抽象契约)。
 */
@Component
public class OpenAiCompatProvider implements LlmProvider {

    private final ObjectMapper mapper;
    private final HttpClient http;

    private final String deepseekKey;
    private final String openaiKey;
    private final String baseUrl;

    public OpenAiCompatProvider(ObjectMapper mapper,
                                @Value("${DEEPSEEK_API_KEY:}") String deepseekKey,
                                @Value("${OPENAI_API_KEY:}") String openaiKey,
                                @Value("${nexus.llm.openai-base-url:https://api.deepseek.com}") String baseUrl) {
        this.mapper = mapper;
        this.deepseekKey = deepseekKey;
        this.openaiKey = openaiKey;
        this.baseUrl = baseUrl;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    @Override public String name() { return "openai-compat"; }
    @Override public boolean isReal() { return true; }

    @Override
    public boolean configured() {
        return !deepseekKey.isBlank() || !openaiKey.isBlank();
    }

    private String keyFor(String model) {
        if (model.startsWith("gpt") && !openaiKey.isBlank()) return openaiKey;
        return deepseekKey;
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        String key = keyFor(request.model);
        if (key.isBlank()) {
            throw new LlmException(LlmException.Kind.AUTH, "未配置 OpenAI 兼容端点 API Key");
        }
        ObjectNode body = mapper.createObjectNode();
        body.put("model", request.model);
        body.put("max_tokens", request.maxTokens);
        ArrayNode messages = body.putArray("messages");
        if (request.system != null && !request.system.isBlank()) {
            messages.addObject().put("role", "system").put("content", request.system);
        }
        for (Message m : request.messages) {
            if (m.role == LlmTypes.Role.SYSTEM) continue;
            ObjectNode msg = messages.addObject();
            msg.put("role", m.role == LlmTypes.Role.ASSISTANT ? "assistant" : "user");
            boolean complex = m.blocks.size() != 1 || m.blocks.get(0).type != BlockType.TEXT;
            if (!complex) {
                msg.put("content", m.blocks.get(0).text);
                continue;
            }
            ArrayNode content = msg.putArray("content");
            for (Block b : m.blocks) {
                switch (b.type) {
                    case TEXT -> content.addObject().put("type", "text").put("text", b.text);
                    case TOOL_USE -> {
                        ObjectNode tu = content.addObject();
                        tu.put("type", "tool_call");
                        tu.put("id", b.toolUseId);
                        tu.put("function", mapper.createObjectNode()
                                .put("name", b.toolName)
                                .put("arguments", mapper.valueToTree(b.toolInput).toString()));
                        content.add(tu);
                    }
                    case TOOL_RESULT -> {
                        content.addObject()
                                .put("type", "tool")
                                .put("tool_call_id", b.toolUseId)
                                .put("content", b.toolError ? "Error: " + b.toolContent : b.toolContent);
                    }
                }
            }
        }
        if (!request.tools.isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            for (Map<String, Object> tool : request.tools) {
                ObjectNode t = tools.addObject();
                t.put("type", "function");
                t.put("function", mapper.createObjectNode()
                        .put("name", (String) tool.get("name"))
                        .put("description", (String) tool.get("description"))
                        .set("parameters", mapper.valueToTree(tool.get("input_schema"))));
            }
        }

        String url = baseUrl + "/chat/completions";
        HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(120))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + key)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        try {
            HttpResponse<String> resp = http.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 429) {
                throw new LlmException(LlmException.Kind.RATE_LIMIT, "OpenAI 兼容端点限流(429)");
            }
            if (resp.statusCode() == 401 || resp.statusCode() == 403) {
                throw new LlmException(LlmException.Kind.AUTH, "OpenAI 兼容端点鉴权失败");
            }
            if (resp.statusCode() >= 500) {
                throw new LlmException(LlmException.Kind.SERVER, "OpenAI 兼容端点服务端错误(" + resp.statusCode() + ")");
            }
            if (resp.statusCode() != 200) {
                throw new LlmException(LlmException.Kind.BAD_REQUEST, "请求错误(" + resp.statusCode() + "): " + resp.body());
            }
            return parseResponse(resp.body(), request);
        } catch (LlmException e) {
            throw e;
        } catch (java.net.http.HttpTimeoutException e) {
            throw new LlmException(LlmException.Kind.TIMEOUT, "OpenAI 兼容端点超时", e);
        } catch (Exception e) {
            throw new LlmException(LlmException.Kind.SERVER, "网络错误: " + e.getMessage(), e);
        }
    }

    private LlmResponse parseResponse(String body, LlmRequest request) {
        try {
            JsonNode root = mapper.readTree(body);
            JsonNode choice = root.path("choices").get(0);
            JsonNode message = choice.path("message");
            LlmResponse out = new LlmResponse();
            out.model = root.path("model").asText(request.model);
            out.provider = name();
            JsonNode usage = root.path("usage");
            out.usage = new LlmTypes.Usage(
                    usage.path("prompt_tokens").asLong(),
                    usage.path("completion_tokens").asLong());

            if (message.hasNonNull("content") && !message.path("content").asText().isBlank()) {
                out.blocks.add(Block.text(message.path("content").asText()));
            }
            for (JsonNode tc : message.path("tool_calls")) {
                String id = tc.path("id").asText(UUID.randomUUID().toString());
                String name = tc.path("function").path("name").asText();
                String args = tc.path("function").path("arguments").asText();
                out.blocks.add(Block.toolUse(id, name, mapper.readValue(args, Map.class)));
            }
            String finish = choice.path("finish_reason").asText("stop");
            out.stopReason = switch (finish) {
                case "tool_calls" -> StopReason.TOOL_USE;
                case "length" -> StopReason.MAX_TOKENS;
                default -> StopReason.END_TURN;
            };
            return out;
        } catch (Exception e) {
            throw new LlmException(LlmException.Kind.SERVER, "响应解析失败: " + e.getMessage(), e);
        }
    }
}
