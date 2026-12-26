package com.nexus.agent.security;

/** RBAC 角色定义。 */
public final class Roles {

    private Roles() {}

    public static final String ADMIN = "admin";       // 平台管理: 规则配置/混沌注入/强制终止
    public static final String OPERATOR = "operator"; // 业务操作: 创建运行/审批/评测
    public static final String VIEWER = "viewer";     // 只读: 查看运行/指标/拓扑

    public static boolean canManage(String role) { return ADMIN.equals(role); }
    public static boolean canOperate(String role) { return ADMIN.equals(role) || OPERATOR.equals(role); }
}
