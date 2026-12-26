package com.nexus.agent.llm;

import com.nexus.agent.observability.MetricsRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Random;

/**
 * 混沌工程开关 —— 按概率模拟"主模型故障", 用于演示与验证:
 *   故障 → 网关重试(退避) → 熔断触发 → 模型路由降级 → 兜底仿真大脑, 全链路自愈。
 * 生产环境的对应物是 Provider 真实故障/限流, 这里提供确定性注入手段。
 */
@Component
public class ChaosController {

    private static final Logger log = LoggerFactory.getLogger(ChaosController.class);

    private final MetricsRegistry metrics;
    private final Random random = new Random();
    private volatile boolean enabled = false;
    private volatile double failRate = 1.0;
    /** 只打前 N 次故障(0=不限), 便于演示"恢复"过程 */
    private volatile int remainingFailures = 0;

    public ChaosController(MetricsRegistry metrics) {
        this.metrics = metrics;
    }

    public boolean enabled() { return enabled; }
    public double failRate() { return failRate; }

    public synchronized void configure(boolean on, double rate, int maxFailures) {
        this.enabled = on;
        this.failRate = Math.max(0.0, Math.min(1.0, rate));
        this.remainingFailures = maxFailures;
        if (on) {
            metrics.incr("chaos.enabled");
            log.info("混沌注入已开启: failRate={} maxFailures={}", failRate, maxFailures);
        } else {
            metrics.add("chaos.enabled", -metrics.get("chaos.enabled"));
            log.info("混沌注入已关闭");
        }
    }

    /** 每次模型调用前询问: 本次是否注入故障? */
    public synchronized boolean inject() {
        if (!enabled) return false;
        if (remainingFailures == 0 && failRate <= 0) return false;
        if (remainingFailures > 0) {
            remainingFailures--;
            return true;
        }
        return random.nextDouble() < failRate;
    }

    public Map view() {
        return java.util.Map.of(
                "enabled", enabled,
                "failRate", failRate,
                "remainingFailures", Math.max(remainingFailures, 0));
    }
}
