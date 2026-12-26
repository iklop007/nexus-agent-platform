package com.nexus.agent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Nexus Agent Platform — 企业级多Agent智能体平台
 *
 * 核心能力(与平台总体架构一一对应):
 *  - Agent Runtime   : 自研 ReAct 运行引擎(工具调用循环/中断/恢复)
 *  - Agent Harness   : Agent 定义与注册、能力/工具集/模型路由绑定
 *  - 上下文管理       : 上下文预算、滑动窗口、自动压缩与记忆
 *  - 任务规划与调度    : Plan-Task 分解、Leader-Worker 编排、并行调度、人工审批门
 *  - 工具调用         : 工具注册表 + JSON Schema + 权限策略 + 沙箱执行
 *  - 多Agent协同      : 协作图、Agent 交接、并行子任务
 *  - 状态管理与恢复    : 事件溯源(JSONL) + 检查点 + 重试/降级/重规划
 *  - 安全隔离         : RBAC、沙箱文件系统、命令白名单、敏感信息脱敏
 *  - 可观测性         : Span 追踪、SSE 事件流、指标聚合(Prometheus)
 *  - 质量与评测       : 基准集 + Judge 评分 + 质量门禁
 *
 * 模型层双模: 配置真实 API Key 走 Claude/OpenAI 兼容网关;
 *            未配置时自动降级到 deterministic 本地仿真大脑(评测/演示/CI 模式)。
 */
@SpringBootApplication
@EnableAsync
@ConfigurationPropertiesScan
public class NexusApplication {

    public static void main(String[] args) {
        SpringApplication.run(NexusApplication.class, args);
    }
}
