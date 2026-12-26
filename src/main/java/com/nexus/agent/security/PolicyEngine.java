package com.nexus.agent.security;

import com.nexus.agent.config.NexusProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 工具权限策略引擎 —— 三层防线:
 *  1. Agent 能力集:  Agent 定义只携带其角色所需的工具(最小权限);
 *  2. 工具风险分级:  READ_ONLY 直接放行; WRITE 记录审计; DANGEROUS 需人工审批;
 *  3. 审批门禁:     审批未通过时工具不执行, 结果以 is_error 反馈给模型, 由其调整路径。
 */
@Component
public class PolicyEngine {

    private final NexusProperties props;

    public PolicyEngine(NexusProperties props) {
        this.props = props;
    }

    public enum RiskLevel {
        READ_ONLY("只读"),
        WRITE("写入"),
        DANGEROUS("高危");

        public final String label;
        RiskLevel(String label) { this.label = label; }
    }

    /** 审批模式: auto=全自动 / dangerous=仅高危工具审批(默认) / strict=高危+写入均审批 */
    public static final String MODE_AUTO = "auto";
    public static final String MODE_DANGEROUS = "dangerous";
    public static final String MODE_STRICT = "strict";

    /** 判定一次工具调用是否需要人工审批。 */
    public boolean requiresApproval(RiskLevel risk, String approvalMode) {
        if (MODE_AUTO.equals(approvalMode)) return false;
        if (MODE_STRICT.equals(approvalMode)) return risk != RiskLevel.READ_ONLY;
        // dangerous(默认): 仅高危工具需审批
        return risk == RiskLevel.DANGEROUS;
    }

    /** 审批记录(Audit)。 */
    public record ApprovalRecord(String runId, String taskId, String agent,
                                 String tool, String description, String decision, String operator) {}

    private final List<ApprovalRecord> auditLog = new java.util.concurrent.CopyOnWriteArrayList<>();

    public void audit(ApprovalRecord record) {
        auditLog.add(record);
    }

    public List<ApprovalRecord> auditLog() {
        return auditLog;
    }
}
