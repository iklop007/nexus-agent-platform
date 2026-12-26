package com.nexus.agent.tools;

import com.nexus.agent.security.PolicyEngine.RiskLevel;
import com.nexus.agent.security.Sandbox;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 静态代码扫描 —— 确定性软件工程工具链的一环(真实实现, 非 LLM 模拟)。
 * 检测: 硬编码密钥 / SQL 字符串拼接(注入风险) / 空 catch / 调试残留 / 待办标记。
 */
public class CodeScanTool {

    public final ToolSpec spec;

    private record Rule(String id, String severity, Pattern pattern, String message) {}

    private static final List<Rule> RULES = List.of(
            new Rule("SEC-001", "CRITICAL",
                    Pattern.compile("(?i)(password|passwd|secret|api[_-]?key|token)\\s*=\\s*\"[^\"]+\""),
                    "疑似硬编码密钥: 敏感信息不得写入源码"),
            new Rule("SEC-002", "HIGH",
                    Pattern.compile("\"[^\"]*(SELECT|UPDATE|DELETE|INSERT)[^\"]*\"\\s*\\+"),
                    "SQL 字符串拼接: 存在注入风险, 应使用参数化查询"),
            new Rule("SEC-003", "HIGH",
                    Pattern.compile("(?i)(select|update|delete|insert)[^;]*\\+\\s*(?:\"|'|\\w)"),
                    "SQL 动态拼接迹象: 存在注入风险"),
            new Rule("BUG-001", "MEDIUM",
                    Pattern.compile("catch\\s*\\([^)]*\\)\\s*\\{\\s*}"),
                    "空 catch 块: 异常被静默吞掉"),
            new Rule("BUG-002", "MEDIUM",
                    Pattern.compile("\\be\\s*\\.\\s*printStackTrace\\(\\s*\\)"),
                    "printStackTrace 直接输出: 异常信息可能泄露内部结构"),
            new Rule("QUAL-001", "LOW",
                    Pattern.compile("System\\.out\\.println"),
                    "调试输出残留: 生产代码应移除 System.out.println"),
            new Rule("QUAL-002", "INFO",
                    Pattern.compile("//\\s*(TODO|FIXME|XXX)"),
                    "待办标记"),
            new Rule("QUAL-003", "LOW",
                    Pattern.compile("(?i)double\\s+\\w+\\s*=\\s*[0-9.]+\\s*/\\s*\\d+"),
                    "整数除法赋值给 double: 可能丢失精度(应使用 double 字面量)")
    );

    public CodeScanTool(Sandbox sandbox) {
        spec = new ToolSpec(
                "code_scan",
                "对沙箱内的源码文件执行确定性静态扫描(硬编码密钥/SQL注入/异常处理/代码质量), 返回带行号与严重级别的发现清单。",
                Map.of("type", "object",
                        "properties", Map.of(
                                "path", Map.of("type", "string", "description", "沙箱内源码文件相对路径")),
                        "required", List.of("path")),
                RiskLevel.READ_ONLY,
                (ctx, input) -> {
                    long t0 = System.currentTimeMillis();
                    Path target = sandbox.resolveInside(ctx.sandboxDir(), FsReadTool.str(input, "path"));
                    if (!Files.exists(target)) {
                        return ToolResult.error("文件不存在: " + FsReadTool.str(input, "path"), System.currentTimeMillis() - t0);
                    }
                    final String content;
                    try {
                        content = Files.readString(target, StandardCharsets.UTF_8);
                    } catch (java.io.IOException e) {
                        return ToolResult.error("读取文件失败: " + e.getMessage(), System.currentTimeMillis() - t0);
                    }
                    String[] lines = content.split("\n", -1);
                    List<String> findings = new ArrayList<>();
                    for (Rule rule : RULES) {
                        Matcher m = rule.pattern().matcher(content);
                        while (m.find()) {
                            int line = 1 + countLines(content, m.start());
                            String snippet = lines[Math.min(line - 1, lines.length - 1)].trim();
                            if (snippet.length() > 90) snippet = snippet.substring(0, 90) + "...";
                            findings.add(String.format("[%s] L%d %s: %s", rule.severity(), line, rule.id(), rule.message()));
                        }
                    }
                    StringBuilder sb = new StringBuilder();
                    sb.append("静态扫描完成: ").append(target.getFileName())
                      .append(" (共 ").append(lines.length).append(" 行, ")
                      .append(findings.isEmpty() ? "0 个发现 ✓" : findings.size() + " 个发现").append(")\n");
                    if (findings.isEmpty()) {
                        sb.append("未发现严重问题。");
                    } else {
                        for (String f : findings) sb.append(f).append("\n");
                    }
                    return ToolResult.ok(sb.toString(), System.currentTimeMillis() - t0);
                });
    }

    private static int countLines(String s, int pos) {
        int count = 0;
        for (int i = 0; i < pos; i++) if (s.charAt(i) == '\n') count++;
        return count;
    }
}
