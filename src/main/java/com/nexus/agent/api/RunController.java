package com.nexus.agent.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.agent.orchestrator.Orchestrator;
import com.nexus.agent.runtime.EventHub;
import com.nexus.agent.runtime.RunEvent;
import com.nexus.agent.runtime.RunRecord;
import com.nexus.agent.runtime.RunStore;
import com.nexus.agent.runtime.RunState;
import com.nexus.agent.scenario.ScenarioRegistry;
import com.nexus.agent.scenario.ScenarioSpec;
import com.nexus.agent.security.PolicyEngine;
import com.nexus.agent.security.Sandbox;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** 运行管理: 创建 / 列表 / 详情 / 事件流(SSE) / 审批 / 取消 / 工件。 */
@RestController
@RequestMapping("/api/runs")
public class RunController {

    private static final Logger log = LoggerFactory.getLogger(RunController.class);

    private final Orchestrator orchestrator;
    private final RunStore store;
    private final EventHub hub;
    private final ScenarioRegistry scenarios;
    private final Sandbox sandbox;
    private final ObjectMapper mapper;

    // SSE 订阅句柄(断开时清理)
    private final Map<String, Consumer<RunEvent>> liveSubscribers = new ConcurrentHashMap<>();

    public RunController(Orchestrator orchestrator, RunStore store, EventHub hub,
                         ScenarioRegistry scenarios, Sandbox sandbox, ObjectMapper mapper) {
        this.orchestrator = orchestrator;
        this.store = store;
        this.hub = hub;
        this.scenarios = scenarios;
        this.sandbox = sandbox;
        this.mapper = mapper;
    }

    public record CreateRunRequest(String scenarioId, String requirement,
                                   String approvalMode, boolean autoApprove) {}

    @PostMapping
    public ResponseEntity<?> create(HttpServletRequest request, @RequestBody CreateRunRequest body) {
        ApiSupport.requireOperator(request);
        ScenarioSpec scenario = scenarios.get(body.scenarioId());
        if (scenario == null) {
            return ResponseEntity.badRequest().body(ApiSupport.error("场景不存在: " + body.scenarioId()));
        }
        if (body.requirement() == null || body.requirement().isBlank()) {
            return ResponseEntity.badRequest().body(ApiSupport.error("需求不能为空"));
        }
        String mode = body.approvalMode() == null || body.approvalMode().isBlank()
                ? PolicyEngine.MODE_DANGEROUS : body.approvalMode();
        String runId = orchestrator.start(scenario, body.requirement().trim(), mode, body.autoApprove());
        return ResponseEntity.ok(ApiSupport.ok("runId", runId));
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return store.list().stream().map(RunRecord::toView).toList();
    }

    @GetMapping("/{runId}")
    public Map<String, Object> detail(@PathVariable String runId) {
        RunRecord run = require(runId);
        return run.toView();
    }

    /** 事件查询(重连补拉: since=seq)。 */
    @GetMapping("/{runId}/events")
    public List<RunEvent> events(@PathVariable String runId, @RequestParam(defaultValue = "0") long since) {
        require(runId);
        return store.events(runId, since);
    }

    /** 事件实时流(SSE)。 */
    @GetMapping(value = "/{runId}/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable String runId) {
        require(runId);
        SseEmitter emitter = new SseEmitter(0L);
        @SuppressWarnings("unchecked")
        Consumer<RunEvent>[] holder = new Consumer[1];
        holder[0] = event -> {
            try {
                emitter.send(SseEmitter.event()
                        .id(String.valueOf(event.seq()))
                        .name("event")
                        .data(mapper.writeValueAsString(event), MediaType.APPLICATION_JSON));
            } catch (Exception e) {
                // 客户端断开
                hub.unsubscribe(runId, holder[0]);
            }
        };
        Consumer<RunEvent> consumer = holder[0];
        hub.subscribe(runId, consumer);
        liveSubscribers.put(runId, consumer);
        emitter.onCompletion(() -> hub.unsubscribe(runId, consumer));
        emitter.onTimeout(() -> hub.unsubscribe(runId, consumer));
        return emitter;
    }

    public record ApprovalRequest(boolean approve) {}

    @PostMapping("/{runId}/approve")
    public ResponseEntity<?> approve(HttpServletRequest request, @PathVariable String runId,
                                     @RequestBody ApprovalRequest body) {
        ApiSupport.requireOperator(request);
        RunRecord run = require(runId);
        if (!orchestrator.approve(run, body.approve())) {
            return ResponseEntity.badRequest().body(ApiSupport.error("当前没有待审批的操作"));
        }
        return ResponseEntity.ok(ApiSupport.ok("approved", body.approve()));
    }

    @PostMapping("/{runId}/cancel")
    public ResponseEntity<?> cancel(HttpServletRequest request, @PathVariable String runId) {
        ApiSupport.requireOperator(request);
        RunRecord run = require(runId);
        if (run.state.terminal()) {
            return ResponseEntity.badRequest().body(ApiSupport.error("运行已处于终态: " + run.state));
        }
        orchestrator.cancel(run);
        return ResponseEntity.ok(ApiSupport.ok("cancelled", true));
    }

    /** 沙箱工件读取(文本)。 */
    @GetMapping("/{runId}/artifacts/**")
    public ResponseEntity<String> artifact(@PathVariable String runId, HttpServletRequest request) {
        RunRecord run = require(runId);
        String path = request.getRequestURI().split("/artifacts/", 2)[1];
        try {
            Path p = sandbox.resolveInside(sandbox.runDir(run.id), path);
            if (!Files.exists(p) || Files.isDirectory(p)) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body("交付物不存在: " + path);
            }
            String content = Files.readString(p, StandardCharsets.UTF_8);
            if (content.length() > 64_000) {
                content = content.substring(0, 64_000) + "\n... [内容过长, 已截断]";
            }
            return ResponseEntity.ok(content);
        } catch (Sandbox.SandboxException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(e.getMessage());
        }
    }

    private RunRecord require(String runId) {
        RunRecord run = store.get(runId);
        if (run == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "运行不存在: " + runId);
        }
        return run;
    }
}
