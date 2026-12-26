package com.nexus.agent.llm;

import com.alibaba.csp.sentinel.Entry;
import com.alibaba.csp.sentinel.EntryType;
import com.alibaba.csp.sentinel.SphU;
import com.alibaba.csp.sentinel.Tracer;
import com.alibaba.csp.sentinel.slots.block.BlockException;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import com.alibaba.csp.sentinel.slots.block.degrade.circuitbreaker.CircuitBreakerStrategy;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.nexus.agent.config.NexusProperties;
import com.nexus.agent.llm.LlmTypes.LlmException;
import com.nexus.agent.llm.LlmTypes.LlmRequest;
import com.nexus.agent.llm.LlmTypes.LlmResponse;
import com.nexus.agent.model.ModelRegistry;
import com.nexus.agent.observability.MetricsRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;

import java.util.ArrayList;
import java.util.List;

/**
 * LLM 模型网关 —— 平台模型访问的唯一入口, 承担:
 *
 *  1. 模型路由链   : 请求模型 → 全局降级链 → deterministic 兜底, 逐步降级;
 *  2. Provider 绑定 : 真实 Provider(有 Key)优先, 无 Key 时任何模型别名降级绑定到本地仿真大脑;
 *  3. Sentinel 治理 : QPS 限流 + 错误率熔断(Sentinel 进程内, 无外部依赖);
 *                    熔断打开期间直接走兜底, 不重试上游 —— 半开自动恢复;
 *  4. 重试退避     : 仅对瞬时错误(超时/限流/5xx)重试, 指数退避 + 抖动;
 *  5. 混沌注入     : 演示"主模型故障 → 熔断 → 降级 → 自愈"完整可靠性链路;
 *  6. 计量         : token 计量(按模型)、延迟分位、降级事件, 全部入指标注册中心。
 */
@Component
public class LlmGateway {

    private static final Logger log = LoggerFactory.getLogger(LlmGateway.class);
    public static final String RESOURCE = "nexus.llm.gateway";

    private final AnthropicProvider anthropic;
    private final OpenAiCompatProvider openAiCompat;
    private final ScriptedBrainProvider scripted;
    private final ModelRegistry modelRegistry;
    private final MetricsRegistry metrics;
    private final ChaosController chaos;
    private final NexusProperties props;

    public LlmGateway(AnthropicProvider anthropic, OpenAiCompatProvider openAiCompat,
                      ScriptedBrainProvider scripted, ModelRegistry modelRegistry,
                      MetricsRegistry metrics, ChaosController chaos, NexusProperties props) {
        this.anthropic = anthropic;
        this.openAiCompat = openAiCompat;
        this.scripted = scripted;
        this.modelRegistry = modelRegistry;
        this.metrics = metrics;
        this.chaos = chaos;
        this.props = props;
    }

    @PostConstruct
    public void initSentinelRules() {
        NexusProperties.Llm.Sentinel s = props.getLlm().getSentinel();
        List<FlowRule> flow = new ArrayList<>();
        FlowRule qps = new FlowRule(RESOURCE);
        qps.setGrade(1); // QPS 模式
        qps.setCount(s.getQpsLimit());
        flow.add(qps);
        FlowRuleManager.loadRules(flow);

        List<DegradeRule> degrade = new ArrayList<>();
        DegradeRule dr = new DegradeRule(RESOURCE);
        dr.setGrade(CircuitBreakerStrategy.ERROR_RATIO.getType());
        dr.setCount(s.getDegradeErrorRatio());
        dr.setTimeWindow(s.getDegradeWindowSeconds());
        dr.setMinRequestAmount(5);
        dr.setStatIntervalMs(10_000);
        degrade.add(dr);
        DegradeRuleManager.loadRules(degrade);
        log.info("Sentinel 规则已装载: QPS={} 熔断错误率={} 窗口={}s",
                s.getQpsLimit(), s.getDegradeErrorRatio(), s.getDegradeWindowSeconds());
    }

    public record GatewayResult(LlmResponse response, String model, String provider,
                                int attempts, boolean degraded, String degradeReason, long latencyMs) {}

    /** 以请求模型为起点沿路由链调用, 失败逐步降级, 保证最终必有结果(兜底大脑永不失败)。 */
    public GatewayResult complete(String requestedModel, LlmRequest request) {
        long start = System.currentTimeMillis();
        request.model = requestedModel;

        List<String> chain = buildChain(requestedModel);
        LlmException last = null;
        int attempts = 0;
        boolean degraded = false;
        String degradeReason = null;

        for (String model : chain) {
            LlmProvider provider = bind(model);
            boolean isCircuitOpen = false;

            // 兜底节点(本地确定性引擎)不受 Sentinel 治理 —— 治理对象是外部依赖
            boolean isBareFallback = "deterministic".equals(model);
            Entry entry = null;
            try {
                if (!isBareFallback) {
                    entry = SphU.entry(RESOURCE, EntryType.OUT, 1, model);
                }
            } catch (BlockException be) {
                boolean flowLimited = be.getRule() instanceof FlowRule;
                if (flowLimited) {
                    // 限流 → 退避等待后重试(限流是暂时的, 排队而非降级)
                    entry = waitForQuota(model, be);
                    if (entry == null) {
                        degraded = true;
                        degradeReason = "Sentinel 限流等待超时";
                        metrics.incr("gateway.blocked");
                        log.warn("网关限流等待超时, model={}", model);
                        continue;
                    }
                } else {
                    // 熔断 → 跳过该模型, 沿路由链降级(半开自动恢复)
                    isCircuitOpen = true;
                    degraded = true;
                    degradeReason = "Sentinel 熔断(" + be.getRule().getResource() + ")";
                    metrics.incr("gateway.blocked");
                    log.warn("网关被熔断拦截, model={}", model);
                }
            }

            if (!isCircuitOpen) {
                // 混沌注入: 只打上游模型节点(链上非兜底节点), 平台内 deterministic 兜底免疫
                boolean injected = !"deterministic".equals(model) && chaos.inject();
                if (injected) {
                    metrics.incr("chaos.injections");
                    log.warn("混沌注入: 模拟上游模型 {} 故障, 沿路由链降级", model);
                    degraded = true;
                    degradeReason = "[混沌注入] 模拟上游模型故障";
                    Tracer.traceEntry(new LlmException(LlmException.Kind.SERVER, "[混沌注入] 模拟模型故障"), entry);
                    metrics.incr("gateway.degraded");
                    metrics.recordRunEvent(MetricsRegistry.RunEventType.DEGRADED);
                    if (entry != null) entry.exit();
                    continue;
                }
                try {
                    LlmResponse resp = callWithRetry(provider, model, request);
                    attempts++;
                    long latency = System.currentTimeMillis() - start;
                    if (attempts > 1 || !model.equals(requestedModel)) {
                        degraded = true;
                        degradeReason = "主模型调用失败, 路由降级至 " + model;
                    }
                    account(resp, model, provider);
                    return new GatewayResult(resp, model, provider.name(), attempts, degraded, degradeReason, latency);
                } catch (LlmException e) {
                    attempts++;
                    last = e;
                    Tracer.traceEntry(e, entry); // 计入 Sentinel 错误率(熔断依据)
                    degraded = true;
                    degradeReason = e.kind + ": " + e.getMessage();
                    log.warn("模型 {} 调用失败({}次尝试): {} — 沿路由链降级", model, attempts, e.getMessage());
                } finally {
                    if (entry != null) entry.exit();
                }
            } else if (entry != null) {
                entry.exit();
            }
            metrics.incr("gateway.degraded");
            metrics.recordRunEvent(MetricsRegistry.RunEventType.DEGRADED);
        }

        // 理论不可达: deterministic 兜底不会失败
        throw last != null ? last
                : new LlmException(LlmException.Kind.SERVER, "模型路由链耗尽");
    }

    /** 限流退避: 最多等待 3 次(200ms/400ms/800ms), 期间配额恢复则获得 entry。 */
    private Entry waitForQuota(String model, BlockException first) {
        for (int i = 0; i < 3; i++) {
            try {
                Thread.sleep(200L * (1L << i));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
            try {
                return SphU.entry(RESOURCE, EntryType.OUT, 1, model);
            } catch (BlockException ignored) {
            }
        }
        return null;
    }

    /** 构建路由链: 请求模型 → 全局降级链(去重) → deterministic。 */
    private List<String> buildChain(String requestedModel) {
        List<String> chain = new ArrayList<>();
        chain.add(requestedModel);
        for (String m : props.getLlm().getRoute()) {
            if (!chain.contains(m)) chain.add(m);
        }
        if (!chain.contains("deterministic")) chain.add("deterministic");
        return chain;
    }

    /** Provider 绑定: 真实 Provider(已配置 Key)优先, 否则降级绑定到本地仿真大脑。 */
    public LlmProvider bind(String model) {
        ModelRegistry.ModelCard card = modelRegistry.get(model);
        if (card == null) return scripted;
        return switch (card.providerType()) {
            case ANTHROPIC -> anthropic.configured() ? anthropic : scripted;
            case OPENAI_COMPAT -> openAiCompat.configured() ? openAiCompat : scripted;
            case DETERMINISTIC -> scripted;
        };
    }

    private LlmResponse callWithRetry(LlmProvider provider, String model, LlmRequest request)
            throws LlmException {
        LlmException last = null;
        int maxRetries = props.getLlm().getMaxRetries();
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            try {
                long t0 = System.currentTimeMillis();
                LlmResponse resp = provider.complete(request);
                metrics.recordLatency(System.currentTimeMillis() - t0);
                return resp;
            } catch (LlmException e) {
                last = e;
                if (!retryable(e) || attempt == maxRetries) throw e;
                try {
                    long backoff = props.getLlm().getRetryBackoffMs() * (1L << attempt)
                            + (long) (Math.random() * 200);
                    Thread.sleep(backoff);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw last;
    }

    private static boolean retryable(LlmException e) {
        return switch (e.kind) {
            case TIMEOUT, RATE_LIMIT, SERVER -> true;
            default -> false;
        };
    }

    private void account(LlmResponse resp, String model, LlmProvider provider) {
        metrics.addTokens(model, resp.usage.inputTokens, resp.usage.outputTokens);
        metrics.add("tokens.total", resp.usage.inputTokens + resp.usage.outputTokens);
        metrics.recordTokens(resp.usage.inputTokens + resp.usage.outputTokens);
        if (!provider.isReal()) metrics.incr("gateway.scripted.calls");
    }

    /** 当前模型绑定视图(前端模型路由面板)。 */
    public List<java.util.Map<String, Object>> modelBindings() {
        List<java.util.Map<String, Object>> out = new ArrayList<>();
        for (ModelRegistry.ModelCard card : modelRegistry.all()) {
            LlmProvider p = bind(card.id());
            java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("id", card.id());
            row.put("name", card.name());
            row.put("tier", card.tier().name());
            row.put("contextWindow", card.contextWindow());
            row.put("effectiveProvider", p.name());
            row.put("isReal", p.isReal());
            row.put("configured", p.configured());
            out.add(row);
        }
        return out;
    }
}
