package com.nexus.agent.api;

import com.nexus.agent.eval.Benchmarks;
import com.nexus.agent.eval.EvalCase;
import com.nexus.agent.eval.EvalEngine;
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

/** 评测中心: 基准用例目录 / 执行评测 / 历史报告。 */
@RestController
@RequestMapping("/api/evals")
public class EvalController {

    private final EvalEngine engine;

    public EvalController(EvalEngine engine) {
        this.engine = engine;
    }

    @GetMapping("/cases")
    public List<Map<String, Object>> cases() {
        return Benchmarks.CASES.stream().map(c -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.id());
            m.put("name", c.name());
            m.put("description", c.description());
            m.put("scenarioId", c.scenarioId());
            m.put("requirement", c.requirement());
            m.put("checkCount", c.checks().size());
            return m;
        }).toList();
    }

    public record EvalRunRequest(List<String> caseIds) {}

    @PostMapping("/run")
    public ResponseEntity<?> run(HttpServletRequest request, @RequestBody EvalRunRequest body) {
        ApiSupport.requireOperator(request);
        List<EvalCase> selected = Benchmarks.CASES.stream()
                .filter(c -> body.caseIds() == null || body.caseIds().isEmpty()
                        || body.caseIds().contains(c.id()))
                .toList();
        if (selected.isEmpty()) {
            return ResponseEntity.badRequest().body(ApiSupport.error("未匹配到基准用例"));
        }
        // 评测为同步长任务, 异步执行并立即返回(前端轮询 /api/evals/runs)
        new Thread(() -> engine.runCases(selected), "eval-runner").start();
        return ResponseEntity.ok(ApiSupport.ok("started", selected.size()));
    }

    @GetMapping("/runs")
    public List<Map<String, Object>> reports() {
        return engine.reports().stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.id());
            m.put("caseId", r.caseId());
            m.put("caseName", r.caseName());
            m.put("runId", r.runId());
            m.put("startedAt", r.startedAt());
            m.put("durationMs", r.durationMs());
            m.put("passed", r.passed());
            m.put("score", r.score());
            m.put("checks", r.checks());
            return m;
        }).toList();
    }
}
