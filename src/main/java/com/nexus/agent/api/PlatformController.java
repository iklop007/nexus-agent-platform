package com.nexus.agent.api;

import com.nexus.agent.harness.AgentRegistry;
import com.nexus.agent.llm.ChaosController;
import com.nexus.agent.llm.LlmGateway;
import com.nexus.agent.observability.MetricsRegistry;
import com.nexus.agent.runtime.EventHub;
import com.nexus.agent.runtime.RunStore;
import com.nexus.agent.scenario.ScenarioRegistry;
import com.nexus.agent.security.PolicyEngine;
import com.nexus.agent.tools.ToolRegistry;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 平台总览 / 目录 / 混沌工程 / 安全策略。 */
@RestController
@RequestMapping("/api/platform")
public class PlatformController {

    private final MetricsRegistry metrics;
    private final RunStore store;
    private final AgentRegistry agents;
    private final ToolRegistry tools;
    private final ScenarioRegistry scenarios;
    private final LlmGateway gateway;
    private final ChaosController chaos;
    private final PolicyEngine policy;
    private final EventHub hub;

    public PlatformController(MetricsRegistry metrics, RunStore store, AgentRegistry agents,
                              ToolRegistry tools, ScenarioRegistry scenarios, LlmGateway gateway,
                              ChaosController chaos, PolicyEngine policy, EventHub hub) {
        this.metrics = metrics;
        this.store = store;
        this.agents = agents;
        this.tools = tools;
        this.scenarios = scenarios;
        this.gateway = gateway;
        this.chaos = chaos;
        this.policy = policy;
        this.hub = hub;
    }

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        Map<String, Object> m = metrics.overview();
        Map<String, Object> system = new LinkedHashMap<>();
        system.put("runsStored", store.count());
        system.put("agents", agents.all().size());
        system.put("tools", tools.all().size());
        system.put("scenarios", scenarios.all().size());
        system.put("liveStreams", hub.activeStreams().size());
        m.put("system", system);
        return m;
    }

    @GetMapping("/agents")
    public List<Map<String, Object>> agents() {
        return agents.catalog();
    }

    @GetMapping("/tools")
    public List<Map<String, Object>> tools() {
        return tools.catalog();
    }

    @GetMapping("/scenarios")
    public List<Map<String, Object>> scenarios() {
        return scenarios.catalog();
    }

    @GetMapping("/models")
    public List<Map<String, Object>> models() {
        return gateway.modelBindings();
    }

    @GetMapping("/chaos")
    public Map<String, Object> chaosView() {
        return chaos.view();
    }

    @PostMapping("/chaos")
    public ResponseEntity<?> configureChaos(HttpServletRequest request, @RequestBody Map<String, Object> body) {
        ApiSupport.requireAdmin(request);
        boolean enabled = Boolean.TRUE.equals(body.get("enabled"));
        double rate = body.get("failRate") instanceof Number n ? n.doubleValue() : 1.0;
        int max = body.get("maxFailures") instanceof Number n ? n.intValue() : 0;
        chaos.configure(enabled, rate, max);
        return ResponseEntity.ok(ApiSupport.ok("chaos", chaos.view()));
    }

    @GetMapping("/security/policies")
    public Map<String, Object> policies() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("approvalModes", List.of(
                Map.of("mode", PolicyEngine.MODE_AUTO, "label", "全自动", "desc", "所有工具直接执行(评测/回归场景)"),
                Map.of("mode", PolicyEngine.MODE_DANGEROUS, "label", "高危审批(默认)", "desc", "仅高危工具(发布/Shell)需人工审批"),
                Map.of("mode", PolicyEngine.MODE_STRICT, "label", "严格审批", "desc", "高危+写入类工具均需人工审批")));
        m.put("toolRisks", tools.catalog());
        m.put("roles", List.of(
                Map.of("role", "admin", "capabilities", "全量管理(含混沌注入与强制终止)"),
                Map.of("role", "operator", "capabilities", "创建运行/审批/评测"),
                Map.of("role", "viewer", "capabilities", "只读(查看运行/指标/拓扑)")));
        m.put("auditLog", policy.auditLog().stream()
                .map(r -> Map.of("runId", r.runId(), "agent", r.agent(), "tool", r.tool(),
                        "decision", r.decision(), "operator", r.operator()))
                .toList());
        return m;
    }
}
