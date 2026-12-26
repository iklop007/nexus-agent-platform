package com.nexus.agent.model;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模型目录 —— 平台可路由的模型清单, 含能力分级与计费口径(美元/百万token)。
 * 真实价格以官方定价页为准, 此处为演示口径。
 */
@Component
public class ModelRegistry {

    public enum ProviderType { ANTHROPIC, OPENAI_COMPAT, DETERMINISTIC }

    public enum Tier { PRIMARY, SECONDARY, LIGHT, DETERMINISTIC }

    public record ModelCard(
            String id, String name, ProviderType providerType, Tier tier,
            long contextWindow, double inputPrice, double outputPrice, String note) {}

    private final Map<String, ModelCard> models = new LinkedHashMap<>();

    public ModelRegistry() {
        add("claude-opus-5", "Claude Opus 5", ProviderType.ANTHROPIC, Tier.PRIMARY,
                1_000_000, 5.0, 25.0, "复杂推理与长程 Agent 编排主模型");
        add("claude-sonnet-5", "Claude Sonnet 5", ProviderType.ANTHROPIC, Tier.SECONDARY,
                1_000_000, 3.0, 15.0, "编码/Agent 工作负载, 高性价比执行模型");
        add("claude-haiku-4-5", "Claude Haiku 4.5", ProviderType.ANTHROPIC, Tier.LIGHT,
                200_000, 1.0, 5.0, "轻量抽取/分类等短任务");
        add("deepseek-chat", "DeepSeek V3", ProviderType.OPENAI_COMPAT, Tier.SECONDARY,
                128_000, 0.27, 1.1, "OpenAI 兼容端点, 国内低延迟");
        add("qwen-max", "通义千问 Max", ProviderType.OPENAI_COMPAT, Tier.SECONDARY,
                128_000, 2.0, 6.0, "OpenAI 兼容端点");
        add("deterministic", "Nexus 仿真大脑", ProviderType.DETERMINISTIC, Tier.DETERMINISTIC,
                200_000, 0, 0, "本地确定性引擎: 演示/评测/CI/降级兜底");
    }

    private void add(String id, String name, ProviderType pt, Tier tier,
                     long ctx, double in, double out, String note) {
        models.put(id, new ModelCard(id, name, pt, tier, ctx, in, out, note));
    }

    public ModelCard get(String id) { return models.get(id); }

    public List<ModelCard> all() { return new ArrayList<>(models.values()); }
}
