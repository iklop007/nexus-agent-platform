package com.nexus.agent.scenario;

/**
 * 风控规则引擎代码模板(确定性大脑脚本的产出物, 被真实编译与测试)。
 * V1 故意植入两类缺陷(硬编码密钥 / 空 catch), 用于演示 Agent 的
 * "静态扫描发现问题 → 自主修复 → 复扫通过"闭环; V2 为修复后的干净版本。
 */
final class CodeTemplates {

    private CodeTemplates() {}

    static final String RISK_ENGINE_V1 = """
            import java.util.List;

            /**
             * 消费信贷反欺诈规则引擎
             * 规则: 大额交易 / 夜间大额 / 高危设备 / 境外大额
             */
            public class RiskEngine {

                // 演示用密钥: 请勿在生产代码中硬编码密钥(评审会要求移除)
                private static final String AUDIT_SECRET = "sk-demo-hardcoded-secret-123456";

                public record RiskDecision(boolean blocked, String rule, String reason) {}

                public static RiskDecision evaluate(String userId, double amount, int hour,
                                                    String deviceType, String country) {
                    try {
                        if (amount > 5000) {
                            return new RiskDecision(true, "R1", "单笔金额超过 5000 阈值");
                        }
                        if (hour >= 0 && hour < 4 && amount > 2000) {
                            return new RiskDecision(true, "R2", "凌晨大额交易(0-4点)");
                        }
                        if ("EMULATOR".equals(deviceType) || "ROOTED".equals(deviceType)) {
                            return new RiskDecision(true, "R3", "高危设备: " + deviceType);
                        }
                        if (!"CN".equals(country) && amount > 3000) {
                            return new RiskDecision(true, "R4", "境外大额交易: " + country);
                        }
                        return new RiskDecision(false, "PASS", "通过");
                    } catch (Exception e) {
                        // 空 catch 掩盖异常(评审要求修复)
                    }
                    return new RiskDecision(false, "PASS", "通过");
                }

                public static void main(String[] args) {
                    List<String[]> cases = List.of(
                            new String[]{"u1", "6500", "14", "APP", "CN", "true"},
                            new String[]{"u2", "500", "10", "APP", "CN", "false"},
                            new String[]{"u3", "2500", "2", "APP", "CN", "true"},
                            new String[]{"u4", "400", "9", "ROOTED", "CN", "true"},
                            new String[]{"u5", "3200", "15", "APP", "US", "true"});
                    int pass = 0;
                    for (String[] c : cases) {
                        RiskDecision d = evaluate(c[0], Double.parseDouble(c[1]),
                                Integer.parseInt(c[2]), c[3], c[4]);
                        boolean ok = d.blocked() == Boolean.parseBoolean(c[5]);
                        System.out.println((ok ? "PASS " : "FAIL ") + d.rule() + " " + d.reason());
                        if (ok) pass++;
                    }
                    System.out.println(pass + "/" + cases.size() + " cases passed");
                }
            }
            """;

    static final String RISK_ENGINE_V2 = """
            import java.util.List;

            /**
             * 消费信贷反欺诈规则引擎
             * 规则: 大额交易 / 夜间大额 / 高危设备 / 境外大额
             */
            public class RiskEngine {

                public record RiskDecision(boolean blocked, String rule, String reason) {}

                public static RiskDecision evaluate(String userId, double amount, int hour,
                                                    String deviceType, String country) {
                    if (userId == null || userId.isBlank()) {
                        throw new IllegalArgumentException("userId 不能为空");
                    }
                    if (amount > 5000) {
                        return new RiskDecision(true, "R1", "单笔金额超过 5000 阈值");
                    }
                    if (hour >= 0 && hour < 4 && amount > 2000) {
                        return new RiskDecision(true, "R2", "凌晨大额交易(0-4点)");
                    }
                    if ("EMULATOR".equals(deviceType) || "ROOTED".equals(deviceType)) {
                        return new RiskDecision(true, "R3", "高危设备: " + deviceType);
                    }
                    if (!"CN".equals(country) && amount > 3000) {
                        return new RiskDecision(true, "R4", "境外大额交易: " + country);
                    }
                    return new RiskDecision(false, "PASS", "通过");
                }

                public static void main(String[] args) {
                    List<String[]> cases = List.of(
                            new String[]{"u1", "6500", "14", "APP", "CN", "true"},
                            new String[]{"u2", "500", "10", "APP", "CN", "false"},
                            new String[]{"u3", "2500", "2", "APP", "CN", "true"},
                            new String[]{"u4", "400", "9", "ROOTED", "CN", "true"},
                            new String[]{"u5", "3200", "15", "APP", "US", "true"});
                    int pass = 0;
                    for (String[] c : cases) {
                        RiskDecision d = evaluate(c[0], Double.parseDouble(c[1]),
                                Integer.parseInt(c[2]), c[3], c[4]);
                        boolean ok = d.blocked() == Boolean.parseBoolean(c[5]);
                        System.out.println((ok ? "PASS " : "FAIL ") + d.rule() + " " + d.reason());
                        if (ok) pass++;
                    }
                    System.out.println(pass + "/" + cases.size() + " cases passed");
                }
            }
            """;

    static final String RISK_ENGINE_TEST = """
            /**
             * RiskEngine 测试套件 —— main 断言式测试(平台 java_test 工具约定)。
             */
            public class RiskEngineTest {

                private static int passed = 0, failed = 0;

                private static void check(String name, boolean condition) {
                    if (condition) { passed++; System.out.println("PASS " + name); }
                    else { failed++; System.out.println("FAIL " + name); }
                }

                public static void main(String[] args) {
                    // R1: 大额拦截
                    check("R1-block", RiskEngine.evaluate("u1", 6500, 14, "APP", "CN").blocked());
                    check("R1-pass-normal", !RiskEngine.evaluate("u2", 500, 10, "APP", "CN").blocked());
                    // R2: 凌晨大额
                    check("R2-night", RiskEngine.evaluate("u3", 2500, 2, "APP", "CN").blocked());
                    check("R2-day-pass", !RiskEngine.evaluate("u3", 2500, 14, "APP", "CN").blocked());
                    // R3: 高危设备
                    check("R3-rooted", RiskEngine.evaluate("u4", 400, 9, "ROOTED", "CN").blocked());
                    check("R3-normal-device", !RiskEngine.evaluate("u4", 400, 9, "APP", "CN").blocked());
                    // R4: 境外大额
                    check("R4-overseas", RiskEngine.evaluate("u5", 3200, 15, "APP", "US").blocked());
                    check("R4-domestic-pass", !RiskEngine.evaluate("u5", 3200, 15, "APP", "CN").blocked());
                    // 边界: 输入校验
                    boolean threw = false;
                    try { RiskEngine.evaluate(null, 100, 10, "APP", "CN"); }
                    catch (IllegalArgumentException e) { threw = true; }
                    check("boundary-null-user", threw);

                    System.out.println(passed + "/" + (passed + failed) + " tests passed");
                    if (failed > 0) System.exit(1);
                }
            }
            """;
}
