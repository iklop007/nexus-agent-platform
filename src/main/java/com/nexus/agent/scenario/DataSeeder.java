package com.nexus.agent.scenario;

import com.nexus.agent.knowledge.KnowledgeStore;
import com.nexus.agent.tools.SqlEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;

/** 演示数据种子: 风控知识库文档 + 交易/用户/设备数据集(SQL 引擎)。 */
@Component
public class DataSeeder {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final KnowledgeStore knowledge;
    private final SqlEngine sql;

    public DataSeeder(KnowledgeStore knowledge, SqlEngine sql) {
        this.knowledge = knowledge;
        this.sql = sql;
    }

    @PostConstruct
    public void seed() {
        seedKnowledge();
        seedSql();
        log.info("演示数据已就绪: 知识库 {} 篇文档, SQL 表: {}", knowledge.count(), sql.tables());
    }

    private void seedKnowledge() {
        if (knowledge.count() > 0) return;
        knowledge.add("反欺诈规则设计手册", "风控规范",
                "消费信贷反欺诈规则设计手册。单笔大额交易阈值建议 5000 元; 凌晨 0-4 点大额阈值建议 2000 元; "
                        + "境外交易大额阈值建议 3000 元。高危设备(模拟器 EMULATOR、已越狱 ROOTED)一律拦截。"
                        + "规则按优先级短路求值, 首个命中即返回决策。每条决策必须携带规则编号与拦截理由, "
                        + "满足审计与可解释性要求。阈值应按季度用最新欺诈样本回归标定, 上线后监控误杀率。");
        knowledge.add("消费信贷监管合规要点", "监管合规",
                "消费信贷业务监管合规要点: 用户数据采集遵循最小必要原则; 风控模型决策需可解释, "
                        + "拒绝原因需留痕; 敏感数据加密存储, 访问需审批; 涉及自动化决策的规则上线前"
                        + "须经过风险评审与人工复核; 定期报送监管要求的风险指标。风控系统代码"
                        + "不得硬编码密钥与凭证, 不得将异常静默吞掉, 防止审计信息缺失。");
        knowledge.add("风控代码规范(Java)", "工程规范",
                "风控系统 Java 代码规范: 1) 禁止在源码中硬编码 API Key、密钥、口令等敏感信息; "
                        + "2) 禁止空 catch 块, 异常必须记录并处理或显式上抛; 3) 禁止 SQL 字符串拼接, "
                        + "必须使用参数化查询; 4) 外部输入必须校验(空值、范围、格式); "
                        + "5) 金额计算使用 BigDecimal 或明确精度语义, 注意整数除法陷阱; "
                        + "6) 移除调试输出(System.out.println); 7) 公共方法需说明前置条件。");
        knowledge.add("测试与验收标准", "工程规范",
                "风控系统测试与验收标准: 规则引擎必须覆盖每条规则的正反用例、阈值边界用例与输入异常用例; "
                        + "断言式测试需包含预期拦截/放行结果; 发布前质量门禁: 编译零错误、测试全通过、"
                        + "静态扫描零严重发现、代码审查与安全审计通过、策略评估命中率达标。"
                        + "测试失败不得发布, 修复后需完整回归。");
        knowledge.add("规则发布流程规范", "发布流程",
                "风控规则发布流程规范: 1) 需求评审; 2) 规则设计与阈值标定; 3) 实现与自检; "
                        + "4) 代码审查; 5) 安全审计; 6) 测试验证; 7) 策略评估(数据集命中率与精准率); "
                        + "8) 人工审批发布。发布为高危操作, 必须经授权人审批并留痕。"
                        + "发布后持续监控误杀率与拦截率, 异常时快速回滚。");
        knowledge.add("设备风险识别指南", "风控规范",
                "设备风险识别指南: EMULATOR(模拟器)与 ROOTED(已越狱/root 设备)是高危设备类型, "
                        + "此类设备发起的交易欺诈概率显著高于正常设备, 规则引擎应直接拦截。"
                        + "APP 与 H5 为常规渠道。设备指纹结合行为特征可进一步提升识别精度, "
                        + "但设备类型本身已具备独立拦截价值。");
    }

    private void seedSql() {
        if (!sql.tables().isEmpty()) return;

        SqlEngine.Table transactions = new SqlEngine.Table(
                "transactions", java.util.List.of("id", "user_id", "amount", "hour", "device", "country", "is_fraud"));
        String[] devices = {"APP", "APP", "APP", "H5", "APP", "EMULATOR", "APP", "ROOTED", "APP", "APP"};
        String[] countries = {"CN", "CN", "CN", "CN", "CN", "CN", "US", "CN", "CN", "SG"};
        for (int i = 0; i < 40; i++) {
            String user = "u" + (i % 12);
            double amount = (i % 10) * 800 + 150;
            int hour = (i * 5) % 24;
            String device = devices[i % 10];
            String country = countries[i % 10];
            // 欺诈标签独立于规则(模拟人工/外部判定), 使规则命中率与精准率具有评估意义
            boolean fraud = (i % 7 == 0) || (amount > 6000 && hour < 8);
            transactions.row(i + 1, user, amount, hour, device, country, fraud);
        }
        sql.register(transactions);

        SqlEngine.Table users = new SqlEngine.Table(
                "users", java.util.List.of("id", "age", "credit_score", "risk_level"));
        for (int i = 0; i < 12; i++) {
            int score = 500 + (i * 43) % 400;
            users.row("u" + i, 22 + (i * 3) % 35, score,
                    score < 620 ? "HIGH" : (score < 750 ? "MEDIUM" : "LOW"));
        }
        sql.register(users);

        SqlEngine.Table deviceRisk = new SqlEngine.Table(
                "device_risk", java.util.List.of("device_id", "user_id", "type", "jailbroken"));
        deviceRisk.row("d1", "u0", "APP", false);
        deviceRisk.row("d2", "u3", "ROOTED", true);
        deviceRisk.row("d3", "u5", "EMULATOR", true);
        deviceRisk.row("d4", "u7", "APP", false);
        deviceRisk.row("d5", "u9", "H5", false);
        sql.register(deviceRisk);
    }
}
