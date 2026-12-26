package com.nexus.agent.tools;

import com.nexus.agent.security.PolicyEngine.RiskLevel;
import com.nexus.agent.security.Sandbox;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 沙箱文件读取 —— 只读, 支持目录列表与文本读取(带长度上限)。 */
public class FsReadTool {

    public final ToolSpec spec;

    public FsReadTool(Sandbox sandbox) {
        spec = new ToolSpec(
                "fs_read",
                "读取沙箱工作区内的文件内容或目录列表。读取需求文档/规格/代码/测试报告等工件时使用。",
                Map.of("type", "object",
                        "properties", Map.of(
                                "path", Map.of("type", "string", "description", "沙箱内相对路径, 如 docs/spec.md; 目录则返回文件列表"),
                                "max_chars", Map.of("type", "integer", "description", "最大返回字符数, 默认 8000")),
                        "required", List.of("path")),
                RiskLevel.READ_ONLY,
                (ctx, input) -> {
                    long t0 = System.currentTimeMillis();
                    Path target = sandbox.resolveInside(ctx.sandboxDir(), str(input, "path"));
                    if (Files.isDirectory(target)) {
                        try (var stream = Files.list(target)) {
                            List<Path> files = stream.sorted().collect(Collectors.toList());
                            StringBuilder sb = new StringBuilder("目录 " + target.getFileName() + " 内容:\n");
                            if (files.isEmpty()) sb.append("(空目录)");
                            for (Path f : files) {
                                sb.append(Files.isDirectory(f) ? "[dir]  " : "       ")
                                  .append(f.getFileName()).append(Files.isDirectory(f) ? "/" : "")
                                  .append("\n");
                            }
                            return ToolResult.ok(sb.toString(), System.currentTimeMillis() - t0);
                        } catch (java.io.IOException e) {
                            return ToolResult.error("读取目录失败: " + e.getMessage(), System.currentTimeMillis() - t0);
                        }
                    }
                    if (!Files.exists(target)) {
                        return ToolResult.error("文件不存在: " + str(input, "path"), System.currentTimeMillis() - t0);
                    }
                    int max = input.get("max_chars") instanceof Number n ? n.intValue() : 8000;
                    try {
                        String content = Files.readString(target, StandardCharsets.UTF_8);
                        return ToolResult.ok(ToolResult.truncate(content, max), System.currentTimeMillis() - t0);
                    } catch (java.io.IOException e) {
                        return ToolResult.error("读取文件失败: " + e.getMessage(), System.currentTimeMillis() - t0);
                    }
                });
    }

    static String str(Map<String, Object> input, String key) {
        Object v = input.get(key);
        return v == null ? "" : String.valueOf(v);
    }
}
