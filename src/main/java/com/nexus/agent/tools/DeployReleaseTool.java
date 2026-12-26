package com.nexus.agent.tools;

import com.nexus.agent.security.PolicyEngine.RiskLevel;
import com.nexus.agent.security.Sandbox;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 规则发布 —— 高危工具(需人工审批门)。
 * 将指定目录的交付物复制到 released/<版本>/ 并生成发布清单。
 * 生产环境对应: 触发发布流水线/上线审批单。
 */
public class DeployReleaseTool {

    public final ToolSpec spec;

    public DeployReleaseTool(Sandbox sandbox) {
        spec = new ToolSpec(
                "deploy_release",
                "将沙箱内指定目录的交付物发布到 released 目录(生成发布清单)。此操作变更发布状态, 属高危操作, 需人工审批。",
                Map.of("type", "object",
                        "properties", Map.of(
                                "dir", Map.of("type", "string", "description", "待发布目录(沙箱内相对路径), 如 src"),
                                "note", Map.of("type", "string", "description", "发布说明")),
                        "required", List.of("dir")),
                RiskLevel.DANGEROUS,
                (ctx, input) -> {
                    long t0 = System.currentTimeMillis();
                    try {
                        Path srcDir = sandbox.resolveInside(ctx.sandboxDir(), FsReadTool.str(input, "dir"));
                        if (!Files.isDirectory(srcDir)) {
                            return ToolResult.error("待发布目录不存在: " + FsReadTool.str(input, "dir"),
                                    System.currentTimeMillis() - t0);
                        }
                        String version = "v1.0-" + System.currentTimeMillis() / 1000 % 100000;
                        Path releaseDir = ctx.sandboxDir().resolve("released").resolve(version);
                        Files.createDirectories(releaseDir);
                        List<Path> files;
                        try (var stream = Files.walk(srcDir)) {
                            files = stream.filter(Files::isRegularFile).toList();
                        }
                        for (Path f : files) {
                            Path target = releaseDir.resolve(srcDir.relativize(f));
                            Files.createDirectories(target.getParent());
                            Files.copy(f, target);
                        }
                        StringBuilder manifest = new StringBuilder("# 发布清单 " + version + "\n\n");
                        manifest.append("说明: ").append(FsReadTool.str(input, "note")).append("\n");
                        manifest.append("发布人: ").append(ctx.agentName()).append("\n\n文件:\n");
                        for (Path f : files) manifest.append("- ").append(srcDir.relativize(f)).append("\n");
                        Files.writeString(ctx.sandboxDir().resolve("released").resolve("manifest-" + version + ".md"),
                                manifest.toString(), StandardCharsets.UTF_8);
                        return ToolResult.ok("发布成功: " + files.size() + " 个文件已发布至 released/" + version
                                + ", 发布清单已生成。", System.currentTimeMillis() - t0);
                    } catch (Sandbox.SandboxException e) {
                        throw e;
                    } catch (Exception e) {
                        return ToolResult.error("发布失败: " + e.getMessage(), System.currentTimeMillis() - t0);
                    }
                });
    }
}
