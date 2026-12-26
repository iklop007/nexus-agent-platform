# Nexus Agent Platform — 总体架构设计文档

> 企业级多Agent智能体平台 · 金融风控智能研发场景
> 技术栈: Java 17 · Spring Boot 3.3 · Spring Cloud Alibaba(Sentinel/Nacos) · 原生 Web(免构建)

---

## 1. 定位与设计目标

面向企业级复杂任务场景(以金融风控智能研发为旗舰演示),提供**自研 Agent Runtime 与多Agent编排体系**的一体化平台,核心设计目标:

| 目标 | 落地手段 |
|---|---|
| 可靠性 | Sentinel 熔断/限流 + 模型路由降级 + 恢复级联(重试→REPLAN) + 混沌工程验证 |
| 可审计 | 事件溯源(JSONL 持久化) + 审批门审计 + 全链路 Trace |
| 安全隔离 | 每 Run 沙箱 + 工具风险分级 + RBAC + 敏感信息脱敏 + 路径穿越防护 |
| 可评估 | 内置基准集 + 确定性 Judge + 质量门禁 |
| 零依赖可运行 | 无 API Key 时任何模型自动降级绑定本地确定性仿真大脑(评测/演示/CI 模式) |

## 2. 总体架构

```
┌─────────────────────────────────────────────────────────────┐
│  接入层      Web 控制台(SSE 实时) · REST API(RBAC) · Actuator   │
├─────────────────────────────────────────────────────────────┤
│  编排层      Planner(Plan-Task 分解)                          │
│             Orchestrator(拓扑调度/并行波次/审批门/恢复级联)      │
│             Harness(Agent 定义/能力集/模型绑定)                 │
├─────────────────────────────────────────────────────────────┤
│  运行时层    Agent Runtime(自研 ReAct 工具循环)                 │
│             上下文管理(预算/压缩/记忆) · 安全隔离(沙箱/策略/脱敏) │
│             工具系统(注册表/JSON Schema/风险分级)               │
├─────────────────────────────────────────────────────────────┤
│  模型与知识  LLM 网关(路由链/重试/Sentinel 熔断限流/降级兜底)     │
│             Claude Messages API · OpenAI 兼容 · 确定性仿真大脑   │
│             知识工程(TF-IDF) · 确定性执行(SQL/静态扫描/javac)    │
├─────────────────────────────────────────────────────────────┤
│  基础设施    事件溯源 JSONL · 状态机 · 指标(Prometheus) · Trace   │
└─────────────────────────────────────────────────────────────┘
```

## 3. 核心子系统设计

### 3.1 Agent Runtime(自研)

不依赖任何开源 Agent 框架,自研 ReAct 运行引擎(`runtime/RunEngine`):

- **执行模型**: 系统提示(Agent 人设 + 平台约束)→ 模型网关调用 → `stop_reason=tool_use` 时逐个执行工具(权限判定→必要时人工审批门)→ **全部工具结果合并为单条 user 消息回传**(与 Claude Messages API 并行工具契约一致)→ 循环至 `end_turn/refusal/max_tokens/轮次上限`;
- **多 Provider 统一协议**(`llm/LlmTypes`): TEXT/TOOL_USE/TOOL_RESULT 块模型屏蔽 Provider wire 差异;
- **中断语义**: 运行取消在轮次边界生效,审批门以 `CompletableFuture` 实现,超时(5min)自动拒绝。

### 3.2 Agent Harness

- `AgentSpec`: 身份/职责/系统提示/**能力集(最小权限工具列表)**/模型绑定;
- 模型分级绑定: Leader=claude-opus-5,Worker=claude-sonnet-5(按任务复杂度路由);
- 场景模块化(`ScenarioSpec`): 一个业务场景 = Agent 集 + 规划模板 + 入口提示词,平台与业务解耦。

### 3.3 上下文管理(`context/ContextManager`)

- 预算追踪: 按模型上下文窗口(模型目录)计算占用比,每轮上报 `context.usage` 事件;
- 自动压缩: 超过压缩阈值(85%)时保留首条用户消息 + 最近 K 轮,中间以摘要占位替换(事件 `context.compacted` 留痕);
- 状态记忆: 任务结束沉淀摘要,注入下游任务 brief(跨 Agent 交接);

### 3.4 任务规划与多Agent编排(`orchestrator/Orchestrator`)

- **Plan-Task 分解**: Leader 基于场景模板 + 需求定制化规划(演示为确定性规划;真实模式 Leader 为大模型,规划产物同构,平台对规划器实现无感知);
- **拓扑调度**: 依赖关系驱动,无依赖任务同波次**并行执行**(线程池);
- **Agent 交接**: 下游任务 brief 注入上游交付摘要 + 沙箱工件路径;
- **恢复级联**: 任务失败 → 重试 → 仍失败 → **REPLAN**(Leader 基于失败上下文重规划)→ 再失败 → 运行失败归档;
- **人工审批门**: 高危工具调用时运行状态切至 WAITING_APPROVAL 并阻塞,Web 弹窗审批,超时自动拒绝,全程审计。

### 3.5 工具系统(`tools/`)

| 工具 | 风险 | 说明 |
|---|---|---|
| fs_read / fs_write | 只读/写入 | 沙箱收敛文件读写(路径穿越/符号链接防护) |
| shell | **高危** | 命令白名单 + 拒绝 shell 元字符 + 超时 + 输出上限 |
| code_scan | 只读 | 确定性静态扫描(密钥/SQL注入/空catch/质量) |
| java_test | 写入 | **真实 javac 编译 + 运行断言式测试** |
| sql_query | 只读 | 内存 SQL 引擎(JOIN 外的基本查询 + 聚合 + OR/AND 嵌套) |
| kb_search | 只读 | TF-IDF 全文检索(中英混合分词) |
| deploy_release | **高危** | 发布到 released/ + 清单生成(审批门演示载体) |

### 3.6 安全隔离(`security/`)

- **沙箱**: 每 Run 独立目录,所有文件工具强制收敛;`resolveInside` 拒绝 `..`/绝对路径/符号链接逃逸;
- **审批模式**: auto / dangerous(默认,高危审批) / strict(高危+写入审批);
- **RBAC**: admin / operator / viewer,API 层按 `X-Nexus-Role` 门禁;
- **脱敏**: 事件与工具输出统一经 `SecretRedactor`(Key/密码/手机号/身份证/卡号);

### 3.7 状态管理与异常恢复(`runtime/RunStore`)

- **事件溯源**: 全部事件追加写 `data/runs/<id>/events.jsonl`,崩溃后可从元数据快照恢复运行列表(非终态标记为中断并留痕);
- 状态机: CREATED → RUNNING ⇄ WAITING_APPROVAL → SUCCEEDED/FAILED/CANCELLED;
- 生产演进: 事件流接 Kafka + 快照入关系库,接口不变。

### 3.8 可观测性(`observability/`)

- 事件即 Trace: 每事件带 spanId/parentSpanId,前端瀑布图直接由事件流构建;
- 指标: 分钟级滚动时序(运行/成功/失败/Token/工具/降级/延迟)+ Micrometer 桥接(`/actuator/prometheus`);
- SSE 实时流 + `since` 补拉双通道,保证断线不丢事件。

### 3.9 模型网关与可靠性工程(`llm/LlmGateway`)

- **模型路由链**: 请求模型 → 全局降级链 → deterministic 兜底;Provider 绑定按"真实 Key 优先,否则降级绑定仿真大脑";
- **Sentinel 治理**(Spring Cloud Alibaba 集成): QPS 限流(超限退避等待)+ 错误率熔断(熔断期跳过上游直达兜底,窗口后半开恢复);
- **重试退避**: 仅瞬时错误(超时/限流/5xx)重试,指数退避+抖动;
- **混沌工程**: `ChaosController` 按概率模拟上游故障(仅打上游节点,兜底免疫),一键验证"故障→重试→熔断→降级→自愈"全链路;
- **Token 计量**: 真实模式以 API usage 为准,仿真模式启发式估算,按模型分桶。

### 3.10 评测中心(`eval/`)

- 基准集: 3 个风控用例 × 11 项检查(运行成功/交付物存在/关键内容/扫描零高危/发布产物/SQL 数据验证);
- 确定性 Judge: 规则化评分,可复现(真实模式可扩展 LLM-as-Judge,接口同构);
- 每个用例驱动一次完整编排运行(自动审批模式)。

## 4. 技术选型与理由

| 决策 | 选择 | 理由 |
|---|---|---|
| 后端语言 | Java 17 | 企业级工程化生态、类型安全、团队协作主流;JDK21 可无痛切虚拟线程 |
| 框架 | Spring Boot 3.3 | 事实标准,Actuator/Micrometer 开箱 |
| 微服务治理 | Spring Cloud Alibaba(Sentinel 进程内) | LLM 网关的熔断/限流/降级是**刚性需求**,Sentinel 进程内零外部进程;Nacos 作为生产扩展(本地默认关闭,保证开箱即用) |
| Agent Runtime | **自研** | JD 要求"源码级理解主流开源项目 + 架构创新";自研 Runtime 才能掌控工具循环契约、审批门、恢复策略;统一多 Provider 协议避免绑定单一框架 |
| LLM 接入 | Claude Messages API + OpenAI 兼容(DeepSeek/Qwen) | 双栈覆盖国内外;统一协议层屏蔽差异 |
| 确定性仿真大脑 | 自研 ScriptedBrain | 评测可复现、CI 零成本、无 Key 演示、任何模型的降级兜底 —— 生产上对应 LLM 回放/仿真体系 |
| 前端 | 原生 ES Module + SVG | 零构建零 npm,单 jar 部署,离线可用 |
| 持久化 | 事件溯源 JSONL | 无外部依赖;天然满足审计与恢复;接口预留 Kafka/DB 演进 |
| 演示代码工具链 | javac + 断言式 main 测试 | 用本机 JDK 真实编译运行 Agent 生成的代码,不依赖外部测试框架 |

**与主流开源项目对比**: LangGraph/AutoGen 等提供图编排与 Agent 抽象,但工具循环契约、审批门、可靠性治理与评测仍需自建;Nexus 在自研 Runtime 之上补齐了企业级治理(熔断/路由/混沌/审批/审计/评测),这是"AI Coding 平台工程化"的核心壁垒。

## 5. 生产化演进路线

1. **接入层**: Nacos 注册/配置中心(`spring.cloud.nacos.discovery.enabled=true`)、Sentinel Dashboard 可视化流控;
2. **状态层**: 事件流切 Kafka,快照入 PostgreSQL,RunStore 接口不变;
3. **模型层**: 接入更多 Provider + 缓存策略(语义缓存)、LLM-as-Judge 评测;
4. **知识层**: TF-IDF 升级向量检索(Embedding + 向量库),接口不变;
5. **执行层**: JDK 21 虚拟线程、K8s 部署、工具执行下沉到独立沙箱容器(gVisor/容器运行时);
6. **安全层**: 接入企业 SSO/审计平台,密钥走 Vault。

## 6. 演示场景: 金融风控智能研发流水线

需求 → **规划**(架构师)→ **需求分析**(知识库检索→规格)→ **规则设计** → **代码实现**(真实写码→静态扫描发现缺陷→自主修复→真机编译测试)→ **代码审查 ∥ 安全审计 ∥ 测试验证**(并行)→ **策略评估**(真实 SQL 命中率)→ **规则发布**(人工审批门)。

生成代码被真实编译运行(`build/classes/*.class`),评估报告引用真实查询数字,8 Agent × 8 任务全链路事件可审计。
