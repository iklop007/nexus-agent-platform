package com.nexus.agent.security;

import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 沙箱文件系统 —— 每个 Run 拥有独立工作目录, 所有工具的文件操作被强制收敛在其中。
 * 路径穿越防护: 规范化后校验必须位于沙箱根内, 拒绝符号链接逃逸。
 */
@Component
public class Sandbox {

    private final Path root;

    public Sandbox(com.nexus.agent.config.NexusProperties props) {
        String configured = props.getSecurity().getSandboxRoot();
        this.root = Paths.get(configured == null || configured.isBlank()
                ? props.getDataDir() + "/sandbox" : configured).toAbsolutePath().normalize();
        try {
            Files.createDirectories(root);
        } catch (Exception e) {
            throw new IllegalStateException("无法创建沙箱根目录: " + root, e);
        }
    }

    public Path root() { return root; }

    /** 某 Run 的沙箱目录(惰性创建)。 */
    public Path runDir(String runId) {
        Path dir = root.resolve(sanitizeId(runId));
        try {
            Files.createDirectories(dir);
        } catch (Exception e) {
            throw new SandboxException("创建运行沙箱失败: " + e.getMessage());
        }
        return dir;
    }

    /**
     * 将(模型给出的不可信)相对路径解析为沙箱内绝对路径。
     * 任何逃逸尝试(.. / 绝对路径 / 符号链接)一律拒绝。
     */
    public Path resolveInside(Path runDir, String untrustedPath) {
        if (untrustedPath == null || untrustedPath.isBlank()) {
            throw new SandboxException("路径为空");
        }
        Path candidate;
        try {
            Path p = Paths.get(untrustedPath);
            candidate = p.isAbsolute() ? runDir.resolve(p.toString().substring(1)).normalize()
                                       : runDir.resolve(p).normalize();
        } catch (Exception e) {
            throw new SandboxException("非法路径: " + untrustedPath);
        }
        if (!candidate.startsWith(runDir)) {
            throw new SandboxException("路径穿越被拒绝: " + untrustedPath);
        }
        // 防御符号链接逃逸: 校验已存在路径的真实位置
        try {
            if (Files.exists(candidate)) {
                Path real = candidate.toRealPath();
                if (!real.startsWith(runDir.toRealPath())) {
                    throw new SandboxException("符号链接逃逸被拒绝: " + untrustedPath);
                }
            }
        } catch (SandboxException e) {
            throw e;
        } catch (Exception ignored) {
        }
        return candidate;
    }

    public static String sanitizeId(String id) {
        return id == null ? "unknown" : id.replaceAll("[^a-zA-Z0-9_-]", "_");
    }

    public static class SandboxException extends RuntimeException {
        public SandboxException(String message) { super(message); }
    }
}
