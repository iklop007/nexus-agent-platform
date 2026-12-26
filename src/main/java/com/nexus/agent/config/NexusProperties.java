package com.nexus.agent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/** 平台配置(nacos 配置中心接入后, 同一份配置可集中管理)。 */
@ConfigurationProperties(prefix = "nexus")
public class NexusProperties {

    private String dataDir = "./data";

    private final Llm llm = new Llm();
    private final Runtime runtime = new Runtime();
    private final Security security = new Security();
    private final Observability observability = new Observability();

    public String getDataDir() { return dataDir; }
    public void setDataDir(String dataDir) { this.dataDir = dataDir; }
    public Llm getLlm() { return llm; }
    public Runtime getRuntime() { return runtime; }
    public Security getSecurity() { return security; }
    public Observability getObservability() { return observability; }

    public static class Llm {
        /** 模型路由链: 主模型 → 降级模型 → ... → deterministic 兜底 */
        private List<String> route = List.of("claude-opus-5", "claude-sonnet-5", "deterministic");
        private int requestTimeoutSeconds = 120;
        private int maxRetries = 2;
        private long retryBackoffMs = 800;
        private int maxTokensPerTurn = 16000;
        private final Context context = new Context();
        private final Sentinel sentinel = new Sentinel();

        public List<String> getRoute() { return route; }
        public void setRoute(List<String> route) { this.route = route; }
        public int getRequestTimeoutSeconds() { return requestTimeoutSeconds; }
        public void setRequestTimeoutSeconds(int v) { this.requestTimeoutSeconds = v; }
        public int getMaxRetries() { return maxRetries; }
        public void setMaxRetries(int v) { this.maxRetries = v; }
        public long getRetryBackoffMs() { return retryBackoffMs; }
        public void setRetryBackoffMs(long v) { this.retryBackoffMs = v; }
        public int getMaxTokensPerTurn() { return maxTokensPerTurn; }
        public void setMaxTokensPerTurn(int v) { this.maxTokensPerTurn = v; }
        public Context getContext() { return context; }
        public Sentinel getSentinel() { return sentinel; }

        public static class Context {
            private double warningThresholdRatio = 0.7;
            private double compactThresholdRatio = 0.85;
            public double getWarningThresholdRatio() { return warningThresholdRatio; }
            public void setWarningThresholdRatio(double v) { this.warningThresholdRatio = v; }
            public double getCompactThresholdRatio() { return compactThresholdRatio; }
            public void setCompactThresholdRatio(double v) { this.compactThresholdRatio = v; }
        }

        public static class Sentinel {
            private double qpsLimit = 5;
            private double degradeErrorRatio = 0.5;
            private int degradeWindowSeconds = 30;
            public double getQpsLimit() { return qpsLimit; }
            public void setQpsLimit(double v) { this.qpsLimit = v; }
            public double getDegradeErrorRatio() { return degradeErrorRatio; }
            public void setDegradeErrorRatio(double v) { this.degradeErrorRatio = v; }
            public int getDegradeWindowSeconds() { return degradeWindowSeconds; }
            public void setDegradeWindowSeconds(int v) { this.degradeWindowSeconds = v; }
        }
    }

    public static class Runtime {
        private int maxTurnsPerAgent = 12;
        private int executorPoolSize = 8;
        public int getMaxTurnsPerAgent() { return maxTurnsPerAgent; }
        public void setMaxTurnsPerAgent(int v) { this.maxTurnsPerAgent = v; }
        public int getExecutorPoolSize() { return executorPoolSize; }
        public void setExecutorPoolSize(int v) { this.executorPoolSize = v; }
    }

    public static class Security {
        private boolean approvalRequiredByDefault = true;
        private String sandboxRoot;
        public boolean isApprovalRequiredByDefault() { return approvalRequiredByDefault; }
        public void setApprovalRequiredByDefault(boolean v) { this.approvalRequiredByDefault = v; }
        public String getSandboxRoot() { return sandboxRoot; }
        public void setSandboxRoot(String v) { this.sandboxRoot = v; }
    }

    public static class Observability {
        private int metricsWindowMinutes = 60;
        public int getMetricsWindowMinutes() { return metricsWindowMinutes; }
        public void setMetricsWindowMinutes(int v) { this.metricsWindowMinutes = v; }
    }
}
