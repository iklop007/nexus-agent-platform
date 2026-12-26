package com.nexus.agent.eval;

import com.nexus.agent.config.NexusProperties;
import com.nexus.agent.orchestrator.Orchestrator;
import com.nexus.agent.runtime.RunRecord;
import com.nexus.agent.runtime.RunState;
import com.nexus.agent.runtime.RunStore;
import com.nexus.agent.scenario.ScenarioRegistry;
import com.nexus.agent.scenario.ScenarioSpec;
import com.nexus.agent.security.PolicyEngine;
import com.nexus.agent.security.Sandbox;
import com.nexus.agent.tools.SqlEngine;
import com.nexus.agent.tools.ToolCallContext;
import com.nexus.agent.tools.ToolRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 评测中心 —— Agent 质量保障体系的执行引擎:
 * 基准集驱动真实编排运行 → 规则化 Judge 逐项评分 → 产出可审计的评测报告。
 * (真实模式可扩展 LLM-as-Judge, 通过统一 Check 接口接入。)
 */
@Component
public class EvalEngine {

    private static final Logger log = LoggerFactory.getLogger(EvalEngine.class);

    private final Orchestrator orchestrator;
    private final RunStore store;
    private final ScenarioRegistry scenarios;
    private final Sandbox sandbox;
    private final SqlEngine sql;
    private final ToolRegistry tools;
    private final List<EvalReport> reports = new CopyOnWriteArrayList<>();

    public EvalEngine(Orchestrator orchestrator, RunStore store, ScenarioRegistry scenarios,
                      Sandbox sandbox, SqlEngine sql, ToolRegistry tools) {
        this.orchestrator = orchestrator;
        this.store = store;
        this.scenarios = scenarios;
        this.sandbox = sandbox;
        this.sql = sql;
        this.tools = tools;
    }

    public record EvalReport(
            String id,
            String caseId,
            String caseName,
            String runId,
            long startedAt,
            long durationMs,
            boolean passed,
            double score,
            List<Map<String, Object>> checks) {}

    /** 运行一组基准用例(同步阻塞直至全部完成)。 */
    public List<EvalReport> runCases(List<EvalCase> cases) {
        List<EvalReport> out = new ArrayList<>();
        for (EvalCase c : cases) {
            out.add(runCase(c));
        }
        reports.addAll(out);
        return out;
    }

    public EvalReport runCase(EvalCase c) {
        long start = System.currentTimeMillis();
        ScenarioSpec scenario = scenarios.get(c.scenarioId());
        String runId = orchestrator.start(scenario, c.requirement(),
                PolicyEngine.MODE_AUTO, true);
        RunRecord run = awaitTerminal(runId);

        List<Map<String, Object>> checks = new ArrayList<>();
        int passed = 0;
        for (EvalCase.Check check : c.checks()) {
            Map<String, Object> result = evaluate(check, run);
            if (Boolean.TRUE.equals(result.get("pass"))) passed++;
            checks.add(result);
        }
        double score = checks.isEmpty() ? 0 : (double) passed / checks.size();
        EvalReport report = new EvalReport("eval-" + java.util.UUID.randomUUID().toString().substring(0, 8),
                c.id(), c.name(), runId, start, System.currentTimeMillis() - start,
                passed == checks.size(), Math.round(score * 100) / 100.0, checks);
        log.info("评测用例 {} 完成: score={}", c.name(), report.score());
        return report;
    }

    /** 等待运行至终态(评测最大等待 5 分钟)。 */
    private RunRecord awaitTerminal(String runId) {
        long deadline = System.currentTimeMillis() + 300_000;
        while (System.currentTimeMillis() < deadline) {
            RunRecord run = store.get(runId);
            if (run != null && run.state.terminal()) return run;
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return store.get(runId);
    }

    /** 规则化 Judge: 逐项评分。 */
    private Map<String, Object> evaluate(EvalCase.Check check, RunRecord run) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", check.name());
        out.put("type", check.type());
        try {
            switch (check.type()) {
                case "run-succeeded" -> {
                    boolean pass = run != null && run.state == RunState.SUCCEEDED;
                    out.put("pass", pass);
                    out.put("detail", run == null ? "运行不存在" : "运行状态: " + run.state);
                }
                case "artifact-exists" -> {
                    Path p = sandbox.resolveInside(sandbox.runDir(run.id), check.params().get("path"));
                    boolean pass = Files.exists(p);
                    out.put("pass", pass);
                    out.put("detail", pass ? "交付物存在: " + check.params().get("path")
                            : "交付物缺失: " + check.params().get("path"));
                }
                case "artifact-contains" -> {
                    Path p = sandbox.resolveInside(sandbox.runDir(run.id), check.params().get("path"));
                    boolean pass = Files.exists(p)
                            && Files.readString(p).contains(check.params().get("contains"));
                    out.put("pass", pass);
                    out.put("detail", pass ? "关键内容已包含: " + check.params().get("contains")
                            : "关键内容缺失: " + check.params().get("contains"));
                }
                case "scan-clean" -> {
                    Path p = sandbox.resolveInside(sandbox.runDir(run.id), check.params().get("path"));
                    var scanTool = tools.get("code_scan");
                    var ctx = new ToolCallContext(run.id, "eval", "judge", sandbox.runDir(run.id),
                            null, null);
                    var result = scanTool.handler().execute(ctx, Map.of("path", check.params().get("path")));
                    boolean clean = !result.isError()
                            && (result.content().contains("0 个发现")
                                || (!result.content().contains("[CRITICAL]") && !result.content().contains("[HIGH]")));
                    out.put("pass", clean);
                    out.put("detail", clean ? "静态扫描零高危发现" : "静态扫描存在高危发现");
                }
                case "sql-check" -> {
                    SqlEngine.Result r = sql.query(check.params().get("query"));
                    String actual = r.rows().isEmpty() ? "" : String.valueOf(r.rows().get(0).get(0));
                    boolean pass = check.params().get("expect").equals(actual);
                    out.put("pass", pass);
                    out.put("detail", "查询结果 " + actual + " (期望 " + check.params().get("expect") + ")");
                }
                default -> {
                    out.put("pass", false);
                    out.put("detail", "未知检查类型: " + check.type());
                }
            }
        } catch (Exception e) {
            out.put("pass", false);
            out.put("detail", "检查异常: " + e.getMessage());
        }
        return out;
    }

    public List<EvalReport> reports() {
        return reports;
    }
}
