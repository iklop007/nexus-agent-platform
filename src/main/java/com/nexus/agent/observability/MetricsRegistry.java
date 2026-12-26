package com.nexus.agent.observability;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.LongAdder;

/**
 * 平台指标注册中心 —— 进程内分钟级滚动时序 + Micrometer 桥接。
 * 生产可平滑升级为 Prometheus/PromQL 聚合, 演示环境零依赖自足。
 */
@Component
public class MetricsRegistry {

    public static final int WINDOW_MINUTES = 60;

    private final MeterRegistry meterRegistry; // 可为 null(未注入时降级)
    private final Map<String, LongAdder> counters = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> modelInTokens = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> modelOutTokens = new ConcurrentHashMap<>();

    // 分钟级滚动时序: 每分钟一个桶, 环形覆盖
    private final long[] runsPerMin = new long[WINDOW_MINUTES];
    private final long[] successPerMin = new long[WINDOW_MINUTES];
    private final long[] failPerMin = new long[WINDOW_MINUTES];
    private final long[] tokensPerMin = new long[WINDOW_MINUTES];
    private final long[] latencySumPerMin = new long[WINDOW_MINUTES];
    private final long[] latencyCountPerMin = new long[WINDOW_MINUTES];
    private final long[] toolCallsPerMin = new long[WINDOW_MINUTES];
    private final long[] degradedPerMin = new long[WINDOW_MINUTES];
    private volatile long lastMinute = System.currentTimeMillis() / 60_000;

    // 最近延迟样本(用于 p50/p95)
    private final ConcurrentLinkedDeque<Long> latencySamples = new ConcurrentLinkedDeque<>();
    private static final int MAX_SAMPLES = 500;

    public MetricsRegistry(io.micrometer.core.instrument.MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    public void incr(String name) {
        counter(name).increment();
        if (meterRegistry != null) {
            io.micrometer.core.instrument.Counter.builder("nexus." + name)
                    .description("Nexus counter " + name).register(meterRegistry).increment();
        }
    }

    public void add(String name, long delta) {
        counter(name).add(delta);
    }

    public void addTokens(String model, long in, long out) {
        modelInTokens.computeIfAbsent(model, k -> new LongAdder()).add(in);
        modelOutTokens.computeIfAbsent(model, k -> new LongAdder()).add(out);
    }

    public void recordLatency(long ms) {
        roll();
        int idx = minuteIndex(lastMinute);
        latencySumPerMin[idx] += ms;
        latencyCountPerMin[idx]++;
        latencySamples.addLast(ms);
        while (latencySamples.size() > MAX_SAMPLES) latencySamples.pollFirst();
    }

    public void recordRunEvent(RunEventType type) {
        roll();
        int idx = minuteIndex(lastMinute);
        runsPerMin[idx]++;
        switch (type) {
            case SUCCESS -> successPerMin[idx]++;
            case FAILURE -> failPerMin[idx]++;
            case DEGRADED -> degradedPerMin[idx]++;
            default -> { }
        }
    }

    public void recordTokens(long tokens) {
        roll();
        tokensPerMin[minuteIndex(lastMinute)] += tokens;
    }

    public void recordToolCall() {
        roll();
        toolCallsPerMin[minuteIndex(lastMinute)]++;
    }

    public enum RunEventType { STARTED, SUCCESS, FAILURE, DEGRADED }

    private synchronized void roll() {
        long now = System.currentTimeMillis() / 60_000;
        long diff = now - lastMinute;
        if (diff <= 0) return;
        int clear = (int) Math.min(diff, WINDOW_MINUTES);
        for (int i = 1; i <= clear; i++) {
            int idx = minuteIndex(now - i);
            runsPerMin[idx] = 0; successPerMin[idx] = 0; failPerMin[idx] = 0;
            tokensPerMin[idx] = 0; latencySumPerMin[idx] = 0; latencyCountPerMin[idx] = 0;
            toolCallsPerMin[idx] = 0; degradedPerMin[idx] = 0;
        }
        lastMinute = now;
    }

    private static int minuteIndex(long minute) {
        return (int) ((minute % WINDOW_MINUTES + WINDOW_MINUTES) % WINDOW_MINUTES);
    }

    public long get(String name) {
        LongAdder c = counters.get(name);
        return c == null ? 0 : c.sum();
    }

    public long modelInputTokens(String model) {
        LongAdder c = modelInTokens.get(model);
        return c == null ? 0 : c.sum();
    }

    public long modelOutputTokens(String model) {
        LongAdder c = modelOutTokens.get(model);
        return c == null ? 0 : c.sum();
    }

    /** 概览快照(仪表盘用)。 */
    public Map<String, Object> overview() {
        roll();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("runsTotal", get("runs.started"));
        out.put("runsSucceeded", get("runs.succeeded"));
        out.put("runsFailed", get("runs.failed"));
        out.put("runsRunning", get("runs.running"));
        out.put("approvalsPending", get("approvals.pending"));
        out.put("toolCallsTotal", get("tools.calls"));
        out.put("tokensTotal", get("tokens.total"));
        out.put("degradedEvents", get("gateway.degraded"));
        out.put("chaosEnabled", get("chaos.enabled"));
        out.put("latencyP50", percentile(50));
        out.put("latencyP95", percentile(95));
        out.put("latencySamples", latencySamples.size());

        List<Map<String, Object>> series = new ArrayList<>();
        long now = System.currentTimeMillis() / 60_000;
        for (int i = WINDOW_MINUTES - 1; i >= 0; i--) {
            int idx = minuteIndex(now - i);
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("t", (now - i) * 60_000);
            point.put("runs", runsPerMin[idx]);
            point.put("success", successPerMin[idx]);
            point.put("fail", failPerMin[idx]);
            point.put("tokens", tokensPerMin[idx]);
            point.put("toolCalls", toolCallsPerMin[idx]);
            point.put("degraded", degradedPerMin[idx]);
            point.put("latencyMs", latencyCountPerMin[idx] == 0 ? 0
                    : latencySumPerMin[idx] / latencyCountPerMin[idx]);
            series.add(point);
        }
        out.put("series", series);

        List<Map<String, Object>> models = new ArrayList<>();
        for (String m : modelInTokens.keySet()) {
            Map<String, Object> row = new HashMap<>();
            row.put("model", m);
            row.put("inputTokens", modelInputTokens(m));
            row.put("outputTokens", modelOutputTokens(m));
            models.add(row);
        }
        out.put("models", models);
        return out;
    }

    private long percentile(double p) {
        if (latencySamples.isEmpty()) return 0;
        List<Long> sorted = new ArrayList<>(latencySamples);
        sorted.sort(Long::compareTo);
        int idx = Math.min(sorted.size() - 1, (int) Math.ceil(p / 100.0 * sorted.size()) - 1);
        return sorted.get(Math.max(idx, 0));
    }

    private LongAdder counter(String name) {
        return counters.computeIfAbsent(name, k -> new LongAdder());
    }
}
