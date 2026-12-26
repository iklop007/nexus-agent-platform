package com.nexus.agent.tools;

import com.nexus.agent.security.PolicyEngine.RiskLevel;
import com.nexus.agent.security.Sandbox;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 受限 Shell 执行 —— 高危工具(需人工审批)。
 * 纵深防御: 命令白名单 + 拒绝 shell 元字符(管道/重定向/命令替换/链式执行) + 超时 + 输出上限 + 沙箱 cwd。
 */
public class ShellTool {

    private static final Set<String> ALLOWLIST = Set.of(
            "ls", "cat", "grep", "find", "wc", "head", "tail", "mkdir", "javac", "java", "pwd");
    private static final int TIMEOUT_SECONDS = 30;
    private static final int MAX_OUTPUT = 32000;

    public final ToolSpec spec;

    public ShellTool(Sandbox sandbox) {
        spec = new ToolSpec(
                "shell",
                "在沙箱工作目录执行受限 shell 命令(白名单: ls/cat/grep/find/wc/head/tail/mkdir/javac/java/pwd)。用于编译与运行生成的 Java 代码。此工具为高危操作, 需人工审批。",
                Map.of("type", "object",
                        "properties", Map.of(
                                "command", Map.of("type", "string", "description", "单条命令, 不支持管道/重定向/命令替换")),
                        "required", List.of("command")),
                RiskLevel.DANGEROUS,
                (ctx, input) -> {
                    long t0 = System.currentTimeMillis();
                    String command = FsReadTool.str(input, "command").trim();
                    if (command.isEmpty()) {
                        return ToolResult.error("命令为空", System.currentTimeMillis() - t0);
                    }
                    // 1. 拒绝 shell 元字符(blocklist 之外的元字符一律视为注入尝试)
                    if (command.matches(".*[|&;<>`$(){}\\\\].*")) {
                        return ToolResult.error("命令包含被禁止的 shell 元字符(管道/重定向/命令替换等): " + command,
                                System.currentTimeMillis() - t0);
                    }
                    // 2. 命令白名单
                    String[] parts = command.split("\\s+");
                    if (!ALLOWLIST.contains(parts[0])) {
                        return ToolResult.error("命令不在白名单内: " + parts[0] + "(允许: " + ALLOWLIST + ")",
                                System.currentTimeMillis() - t0);
                    }
                    // 3. 沙箱 cwd 执行
                    try {
                        ProcessBuilder pb = new ProcessBuilder(parts);
                        pb.directory(ctx.sandboxDir().toFile());
                        pb.redirectErrorStream(true);
                        Process process = pb.start();
                        StringBuilder out = new StringBuilder();
                        try (var reader = process.inputReader()) {
                            char[] buf = new char[8192];
                            long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS);
                            while (true) {
                                long remain = deadline - System.currentTimeMillis();
                                if (remain <= 0) {
                                    process.destroyForcibly();
                                    return ToolResult.error("命令执行超时(" + TIMEOUT_SECONDS + "s), 已强制终止",
                                            System.currentTimeMillis() - t0);
                                }
                                if (!reader.ready()) {
                                    if (!process.isAlive()) break;
                                    Thread.sleep(50);
                                    continue;
                                }
                                int n = reader.read(buf);
                                if (n < 0) break;
                                out.append(buf, 0, n);
                                if (out.length() > MAX_OUTPUT * 2) {
                                    process.destroyForcibly();
                                    out.append("\n[输出超限, 已终止]");
                                    break;
                                }
                            }
                        }
                        if (!process.waitFor(5, TimeUnit.SECONDS)) {
                            process.destroyForcibly();
                        }
                        int exit = process.exitValue();
                        String body = ToolResult.truncate(out.toString(), MAX_OUTPUT);
                        if (exit == 0) {
                            return ToolResult.ok(body.isEmpty() ? "(命令执行成功, 无输出)" : body,
                                    System.currentTimeMillis() - t0);
                        }
                        return ToolResult.error("退出码 " + exit + "\n" + body, System.currentTimeMillis() - t0);
                    } catch (java.io.IOException e) {
                        return ToolResult.error("命令执行失败: " + e.getMessage(), System.currentTimeMillis() - t0);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return ToolResult.error("命令执行被中断", System.currentTimeMillis() - t0);
                    }
                });
    }
}
