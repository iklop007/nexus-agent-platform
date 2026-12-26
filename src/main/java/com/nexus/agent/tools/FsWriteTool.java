package com.nexus.agent.tools;

import com.nexus.agent.security.PolicyEngine.RiskLevel;
import com.nexus.agent.security.Sandbox;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** 沙箱文件写入 —— 写入级风险, 严格收敛在 Run 沙箱目录内, 自动创建父目录。 */
public class FsWriteTool {

    public final ToolSpec spec;

    public FsWriteTool(Sandbox sandbox) {
        spec = new ToolSpec(
                "fs_write",
                "在沙箱工作区内创建或覆盖文本文件(需求文档/规格/源码/测试/报告等交付工件)。路径为沙箱内相对路径。",
                Map.of("type", "object",
                        "properties", Map.of(
                                "path", Map.of("type", "string", "description", "沙箱内相对路径, 如 src/RiskEngine.java"),
                                "content", Map.of("type", "string", "description", "文件完整内容")),
                        "required", List.of("path", "content")),
                RiskLevel.WRITE,
                (ctx, input) -> {
                    long t0 = System.currentTimeMillis();
                    Path target = sandbox.resolveInside(ctx.sandboxDir(), FsReadTool.str(input, "path"));
                    String content = FsReadTool.str(input, "content");
                    if (content.isEmpty()) {
                        return ToolResult.error("文件内容不能为空", System.currentTimeMillis() - t0);
                    }
                    try {
                        Files.createDirectories(target.getParent());
                        Files.writeString(target, content, StandardCharsets.UTF_8);
                        long size = Files.size(target);
                        return ToolResult.ok("已写入 " + target.getFileName() + " (" + size + " 字节)",
                                System.currentTimeMillis() - t0);
                    } catch (java.io.IOException e) {
                        return ToolResult.error("写入失败: " + e.getMessage(), System.currentTimeMillis() - t0);
                    }
                });
    }
}
