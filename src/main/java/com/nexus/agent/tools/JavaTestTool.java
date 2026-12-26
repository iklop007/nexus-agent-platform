package com.nexus.agent.tools;

import com.nexus.agent.security.PolicyEngine.RiskLevel;
import com.nexus.agent.security.Sandbox;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Java 代码测试执行 —— 真实编译 + 真实运行(确定性执行系统)。
 * 流程: 收集沙箱内 .java → javac 编译 → 逐个运行 *Test 主类(约定输出 PASS/FAIL 断言) → 汇总报告。
 * 这是"Agent 与软件工程工具链深度融合"的直接体现: 生成的代码被真实验证。
 */
public class JavaTestTool {

    public final ToolSpec spec;

    public JavaTestTool(Sandbox sandbox) {
        spec = new ToolSpec(
                "java_test",
                "编译并运行沙箱内的 Java 代码与测试(测试类以 Test 结尾, main 方法打印 PASS/FAIL 断言)。返回编译错误或测试通过/失败明细。",
                Map.of("type", "object",
                        "properties", Map.of(
                                "dir", Map.of("type", "string", "description", "沙箱内源码目录相对路径, 如 src")),
                        "required", List.of("dir")),
                RiskLevel.WRITE,
                (ctx, input) -> {
                    long t0 = System.currentTimeMillis();
                    Path srcDir = sandbox.resolveInside(ctx.sandboxDir(), FsReadTool.str(input, "dir"));
                    if (!Files.isDirectory(srcDir)) {
                        return ToolResult.error("目录不存在: " + FsReadTool.str(input, "dir"), System.currentTimeMillis() - t0);
                    }
                    // 1. 收集源码
                    final List<Path> sources;
                    try (var stream = Files.walk(srcDir)) {
                        sources = stream.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList());
                    } catch (java.io.IOException e) {
                        return ToolResult.error("遍历目录失败: " + e.getMessage(), System.currentTimeMillis() - t0);
                    }
                    if (sources.isEmpty()) {
                        return ToolResult.error("目录下没有 .java 文件", System.currentTimeMillis() - t0);
                    }
                    // 2. 编译
                    Path outDir = ctx.sandboxDir().resolve("build").resolve("classes");
                    try {
                        Files.createDirectories(outDir);
                    } catch (java.io.IOException e) {
                        return ToolResult.error("创建编译目录失败: " + e.getMessage(), System.currentTimeMillis() - t0);
                    }
                    List<String> javacArgs = new ArrayList<>();
                    javacArgs.add("javac");
                    javacArgs.add("-encoding"); javacArgs.add("UTF-8");
                    javacArgs.add("-d"); javacArgs.add(outDir.toString());
                    for (Path s : sources) javacArgs.add(s.toString());
                    ExecResult compile = exec(javacArgs, ctx.sandboxDir().toFile(), 60);
                    if (compile.exitCode != 0) {
                        return ToolResult.error("编译失败:\n" + ToolResult.truncate(compile.output, 4000),
                                System.currentTimeMillis() - t0);
                    }
                    // 3. 运行测试类
                    List<Path> testClasses = sources.stream()
                            .filter(p -> p.getFileName().toString().endsWith("Test.java"))
                            .collect(Collectors.toList());
                    StringBuilder report = new StringBuilder();
                    report.append("编译成功(").append(sources.size()).append(" 个源文件)\n");
                    int pass = 0, fail = 0;
                    for (Path t : testClasses) {
                        String className = t.getFileName().toString().replace(".java", "");
                        ExecResult run = exec(List.of("java", "-cp", outDir.toString(), className),
                                ctx.sandboxDir().toFile(), 30);
                        boolean ok = run.exitCode == 0;
                        if (ok) pass++; else fail++;
                        report.append(ok ? "✓ PASS " : "✗ FAIL ").append(className).append("\n");
                        if (!ok) report.append(ToolResult.truncate(run.output, 2000)).append("\n");
                    }
                    if (testClasses.isEmpty()) {
                        report.append("(未发现 *Test 测试类, 仅完成编译验证)");
                    } else {
                        report.append(String.format("结果: %d 通过 / %d 失败", pass, fail));
                    }
                    boolean overall = fail == 0;
                    return overall
                            ? ToolResult.ok(report.toString(), System.currentTimeMillis() - t0)
                            : ToolResult.error(report.toString(), System.currentTimeMillis() - t0);
                });
    }

    private record ExecResult(int exitCode, String output) {}

    private static ExecResult exec(List<String> args, java.io.File cwd, int timeoutSeconds) {
        try {
            ProcessBuilder pb = new ProcessBuilder(args);
            pb.directory(cwd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (var in = p.getInputStream()) {
                byte[] buf = new byte[8192];
                long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(timeoutSeconds);
                while (true) {
                    long remain = deadline - System.currentTimeMillis();
                    if (remain <= 0) {
                        p.destroyForcibly();
                        return new ExecResult(-1, buffer.toString() + "\n[执行超时, 已强制终止]");
                    }
                    if (in.available() <= 0 && !p.isAlive()) break;
                    if (in.available() > 0) {
                        int n = in.read(buf);
                        if (n < 0) break;
                        buffer.write(buf, 0, n);
                    } else {
                        try { Thread.sleep(30); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
                    }
                }
            }
            p.waitFor(5, TimeUnit.SECONDS);
            if (p.isAlive()) p.destroyForcibly();
            return new ExecResult(p.exitValue(), buffer.toString());
        } catch (Exception e) {
            return new ExecResult(-1, "执行环境异常: " + e.getMessage()
                    + "(请确认本机已安装 JDK, javac/java 在 PATH 中)");
        }
    }
}
