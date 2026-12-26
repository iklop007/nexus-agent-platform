# Nexus Agent Platform · 企业级多Agent智能体平台

面向企业级复杂任务场景的**自研 Agent Runtime + 多Agent编排平台**,旗舰演示场景为**金融风控智能研发流水线**:
8 个专业 Agent 协作完成 需求分析 → 规则设计 → 代码实现(真实编译测试) → 代码审查 ∥ 安全审计 ∥ 测试验证(并行) → 策略评估(真实 SQL) → **人工审批发布** 全流程。

> 技术栈: Java 17 · Spring Boot 3.3 · Spring Cloud Alibaba(Sentinel / Nacos) · 原生 Web(免构建)
> 零依赖开箱即用: 无 API Key 时自动降级到本地确定性仿真大脑; 配置真实 Key 后切换 Claude / DeepSeek 等真实模型。

## 快速开始

```bash
# 前置: JDK 17 + Maven(国内网络已内置阿里云镜像)
mvn spring-boot:run
# 打开 http://localhost:8080
```

**四条演示路径**:

| 演示 | 操作 | 看点 |
|---|---|---|
| ① 完整流水线 + 审批门 | 编排台 → 提交需求(默认"高危审批"模式)→ 实时观看 → 规则发布时**弹窗审批** | 多Agent协作/真实编译/SQL评估/人工审批 |
| ② 评测中心 | 评测中心 → 运行全部基准 | 3 用例 × 11 项检查,确定性 Judge |
| ③ 可靠性自愈 | 顶栏开启**混沌注入**(admin)→ 提交运行 | 主模型 100% 故障 → 重试 → 熔断 → 降级 → 仍成功 |
| ④ 安全与权限 | 顶栏切换角色为 viewer → 提交运行 | RBAC 403 拒绝; 工具与权限页查看审批模式与审计日志 |

## 接入真实大模型(可选)

```bash
export ANTHROPIC_API_KEY=sk-ant-...        # Claude Opus 5 / Sonnet 5(网关默认路由)
export DEEPSEEK_API_KEY=sk-...             # OpenAI 兼容端点(DeepSeek/Qwen)
# 未配置时, 全部模型自动降级绑定本地确定性仿真大脑, 功能完全一致
```

## 项目亮点 ↔ 岗位能力映射

| JD 能力要求 | 本项目落地 |
|---|---|
| Agent Runtime / Harness 核心技术 | 自研 ReAct 运行引擎(`runtime/RunEngine`)、Agent 定义/能力集/模型绑定(`harness/`) |
| 上下文管理 | 预算追踪 + 自动压缩 + 状态记忆(`context/ContextManager`) |
| 任务规划与调度 | Plan-Task 分解 + 拓扑调度 + 并行波次(`orchestrator/`) |
| 工具调用 | 8 工具注册表 + JSON Schema + 风险分级 + 沙箱执行(`tools/`) |
| 多Agent协同 | Leader-Worker + Agent 交接(上游摘要注入) + 并行子任务 |
| 复杂任务执行/状态管理/异常恢复 | 状态机 + 事件溯源(JSONL 检查点) + 恢复级联(重试→REPLAN) |
| 安全隔离 | 每 Run 沙箱 + 路径穿越防护 + 审批门 + RBAC + 日志脱敏(`security/`) |
| 可观测性 | 事件即 Trace(spanId 瀑布) + 分钟级指标 + Prometheus + SSE(`observability/`) |
| 系统扩展 | 模块化分层, Nacos/Kafka/向量库演进路径见 `docs/architecture.md` |
| 与软件工程工具链融合 | 生成代码**真实 javac 编译运行**、静态扫描、断言测试、发布流水线 |
| Agent 工程化与质量保障 | 评测中心: 基准集 + 确定性 Judge + 质量门禁(`eval/`) |
| 大模型融合(知识工程/确定性工具) | 双 Provider 网关(Claude + OpenAI 兼容) + TF-IDF 知识库 + 内存 SQL 引擎 |
| 开源项目源码级理解/架构创新 | 自研 Runtime 而非套壳; 与 LangGraph/AutoGen 对比见架构文档 §4 |

## 目录结构

```
src/main/java/com/nexus/agent/
├── llm/            模型网关: 路由链/Sentinel 熔断限流/重试/混沌/Provider(Claude·OpenAI兼容·仿真大脑)
├── runtime/        Agent Runtime: ReAct 引擎/状态机/事件溯源 RunStore/EventHub
├── harness/        Agent 定义与注册
├── context/        上下文管理(预算/压缩/记忆)
├── planner/        Plan-Task 规划模型
├── orchestrator/   多Agent编排(拓扑调度/并行/审批门/恢复级联)
├── tools/          工具系统(文件/Shell/静态扫描/javac测试/SQL引擎/知识检索/发布)
├── security/       沙箱/权限策略/RBAC/脱敏
├── observability/  指标注册中心(Micrometer 桥接)
├── knowledge/      知识库(TF-IDF 检索)
├── eval/           评测中心(基准集/规则化 Judge)
├── scenario/       金融风控智能研发场景(Agent/大脑脚本/代码模板/演示数据)
├── api/            REST 控制器(运行/平台/评测/知识库)
└── config/         配置与执行线程池
docs/architecture.md  总体架构设计文档
data/                 运行时数据(运行事件 JSONL/沙箱工件, 自动生成)
```

## 生产化扩展(Spring Cloud Alibaba)

- **Sentinel**: 已进程内集成(QPS 限流 + 错误率熔断),生产可加装 Dashboard 可视化;
- **Nacos**: 依赖已内置, 本地默认关闭; 生产将 `spring.cloud.nacos.discovery.enabled` 置 true 并配置 `server-addr` 即可注册/集中配置;
- 其余演进(向量检索/LLM-as-Judge/Kafka/虚拟线程)见 `docs/architecture.md` §5。
