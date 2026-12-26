package com.nexus.agent.tools;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存 SQL 引擎 —— 确定性执行系统: Agent 对风控数据集的查询真实执行。
 * 支持: SELECT 列/聚合(COUNT/SUM/AVG/MAX/MIN) FROM 表 [WHERE 条件 AND ...] [ORDER BY col ASC|DESC] [LIMIT n]
 * 仅用于受控只读演示数据; 生产环境此工具对接真实数仓(权限收敛 + 审计)。
 */
@Component
public class SqlEngine {

    public static final class Table {
        final String name;
        final List<String> columns;
        final List<List<Object>> rows = new ArrayList<>();

        public Table(String name, List<String> columns) { this.name = name; this.columns = columns; }
        public void row(Object... values) { rows.add(List.of(values)); }
    }

    private final Map<String, Table> tables = new ConcurrentHashMap<>();

    public synchronized void register(Table table) {
        tables.put(table.name.toLowerCase(), table);
    }

    public List<String> tables() {
        return new ArrayList<>(tables.keySet());
    }

    public record Result(List<String> columns, List<List<Object>> rows, int totalRows) {}

    public Result query(String sql) throws IllegalArgumentException {
        String s = sql.trim();
        if (!s.regionMatches(true, 0, "SELECT", 0, 6)) {
            throw new IllegalArgumentException("仅支持 SELECT 查询");
        }
        int fromIdx = indexOfKeyword(s, "FROM");
        if (fromIdx < 0) throw new IllegalArgumentException("缺少 FROM");
        String colPart = s.substring(6, fromIdx).trim();
        String rest = s.substring(fromIdx + 4).trim();

        // 解析 FROM table
        int whereIdx = indexOfKeyword(rest, "WHERE");
        int orderIdx = indexOfKeyword(rest, "ORDER BY");
        int limitIdx = indexOfKeyword(rest, "LIMIT");
        int tableEnd = rest.length();
        for (int i : new int[]{whereIdx, orderIdx, limitIdx}) if (i >= 0) tableEnd = Math.min(tableEnd, i);
        String tableName = rest.substring(0, tableEnd).trim();
        Table table = tables.get(tableName.toLowerCase());
        if (table == null) {
            throw new IllegalArgumentException("表不存在: " + tableName + "(可用表: " + tables.keySet() + ")");
        }

        // WHERE —— OR-of-AND 规范形式解析(支持一层括号嵌套)
        List<List<String[]>> orGroups = new ArrayList<>(); // OR 组; 组内为 AND 条件 [col, op, value]
        if (whereIdx >= 0) {
            int condEnd = rest.length();
            for (int i : new int[]{orderIdx, limitIdx}) if (i >= 0) condEnd = Math.min(condEnd, i);
            String where = rest.substring(whereIdx + 5, condEnd).trim();
            orGroups = parseBoolGroups(where);
        }

        // ORDER BY / LIMIT
        String orderCol = null;
        boolean orderDesc = false;
        if (orderIdx >= 0) {
            int orderEnd = limitIdx >= 0 ? limitIdx : rest.length();
            String order = rest.substring(orderIdx + 8, orderEnd).trim();
            String[] parts = order.split("\\s+");
            orderCol = parts[0].trim();
            orderDesc = parts.length > 1 && parts[1].equalsIgnoreCase("DESC");
        }
        int limit = limitIdx >= 0 ? Integer.parseInt(rest.substring(limitIdx + 5).trim()) : 200;

        // 过滤: 空条件全量; OR 组内 AND, 组间 OR
        List<List<Object>> filtered = new ArrayList<>();
        for (List<Object> row : table.rows) {
            boolean match = orGroups.isEmpty();
            for (List<String[]> group : orGroups) {
                boolean groupMatch = true;
                for (String[] cond : group) {
                    if (!matches(table, row, cond)) { groupMatch = false; break; }
                }
                if (groupMatch) { match = true; break; }
            }
            if (match) filtered.add(row);
        }

        // 聚合
        boolean aggregate = colPart.toUpperCase().contains("(");
        Result result;
        if (aggregate) {
            result = aggregate(colPart, table, filtered);
        } else {
            List<String> cols = colPart.equals("*")
                    ? table.columns
                    : splitColumns(colPart);
            for (String c : cols) {
                if (!table.columns.contains(c)) throw new IllegalArgumentException("列不存在: " + c);
            }
            // 排序基于原表行(投影前), 排序列索引用原表
            if (orderCol != null) {
                int colIdx = table.columns.indexOf(orderCol);
                if (colIdx < 0) throw new IllegalArgumentException("排序列不存在: " + orderCol);
                final boolean desc = orderDesc;
                filtered.sort((a, b) -> {
                    Object va = a.get(colIdx), vb = b.get(colIdx);
                    if (va == null || vb == null) return 0;
                    int cmp = va instanceof Number na && vb instanceof Number nb
                            ? Double.compare(na.doubleValue(), nb.doubleValue())
                            : String.valueOf(va).compareTo(String.valueOf(vb));
                    return desc ? -cmp : cmp;
                });
            }
            List<List<Object>> rows = new ArrayList<>();
            for (List<Object> row : filtered) {
                List<Object> out = new ArrayList<>();
                for (String c : cols) out.add(row.get(table.columns.indexOf(c)));
                rows.add(out);
            }
            if (rows.size() > limit) rows = rows.subList(0, limit);
            result = new Result(cols, rows, filtered.size());
        }
        return result;
    }

    private Result aggregate(String colPart, Table table, List<List<Object>> rows) {
        String expr = colPart.trim();
        int l = expr.indexOf('('), r = expr.indexOf(')');
        String fn = expr.substring(0, l).trim().toUpperCase();
        String col = expr.substring(l + 1, r).trim();
        if ("COUNT".equals(fn) && "*".equals(col)) {
            return new Result(List.of("count(*)"), List.of(List.of((long) rows.size())), rows.size());
        }
        int idx = table.columns.indexOf(col);
        if (idx < 0) throw new IllegalArgumentException("聚合列不存在: " + col);
        double sum = 0;
        long count = 0;
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        for (List<Object> row : rows) {
            Object v = row.get(idx);
            if (!(v instanceof Number n)) continue;
            count++;
            sum += n.doubleValue();
            min = Math.min(min, n.doubleValue());
            max = Math.max(max, n.doubleValue());
        }
        Object value = switch (fn) {
            case "COUNT" -> count;
            case "SUM" -> round2(sum);
            case "AVG" -> count == 0 ? 0 : round2(sum / count);
            case "MIN" -> count == 0 ? null : min;
            case "MAX" -> count == 0 ? null : max;
            default -> throw new IllegalArgumentException("不支持的聚合函数: " + fn);
        };
        return new Result(List.of(fn.toLowerCase() + "(" + col + ")"), List.of(List.of(value)), rows.size());
    }

    private boolean matches(Table table, List<Object> row, String[] cond) {
        int idx = table.columns.indexOf(cond[0]);
        if (idx < 0) throw new IllegalArgumentException("条件列不存在: " + cond[0]);
        Object actual = row.get(idx);
        String op = cond[1];
        Object expected = coerce(actual, cond[2]);
        if ("=".equals(op)) return compare(actual, expected) == 0;
        if ("!=".equals(op)) return compare(actual, expected) != 0;
        if (">".equals(op)) return compare(actual, expected) > 0;
        if ("<".equals(op)) return compare(actual, expected) < 0;
        if (">=".equals(op)) return compare(actual, expected) >= 0;
        if ("<=".equals(op)) return compare(actual, expected) <= 0;
        throw new IllegalArgumentException("不支持的操作符: " + op);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private int compare(Object a, Object b) {
        if (a == null || b == null) return 0;
        if (a instanceof Number && b instanceof Number) return Double.compare(((Number) a).doubleValue(), ((Number) b).doubleValue());
        if (a instanceof Comparable && a.getClass().isInstance(b)) return ((Comparable) a).compareTo(b);
        return String.valueOf(a).compareTo(String.valueOf(b));
    }

    private Object coerce(Object actual, String literal) {
        if (actual instanceof Number) {
            try { return Double.parseDouble(literal); } catch (Exception ignored) {}
        }
        String v = literal.trim();
        if (v.length() >= 2 && ((v.startsWith("'") && v.endsWith("'")) || (v.startsWith("\"") && v.endsWith("\"")))) {
            return v.substring(1, v.length() - 1);
        }
        return v;
    }

    private static String[] parseCond(String part) {
        // 取位置最靠前的操作符(而非固定顺序), 避免 "a < 1 AND b > 2" 误匹配后面的 ">"
        String[] ops = {">=", "<=", "!=", "=", ">", "<"};
        int bestIdx = -1;
        String bestOp = null;
        for (String op : ops) {
            int idx = part.indexOf(op);
            if (idx > 0 && (bestIdx == -1 || idx < bestIdx)) {
                bestIdx = idx;
                bestOp = op;
            }
        }
        if (bestOp == null) return null;
        return new String[]{part.substring(0, bestIdx).trim(), bestOp,
                part.substring(bestIdx + bestOp.length()).trim()};
    }

    private static int indexOfKeyword(String s, String kw) {
        for (int i = 0; i <= s.length() - kw.length(); i++) {
            boolean boundaryLeft = i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1));
            boolean boundaryRight = i + kw.length() >= s.length()
                    || !Character.isLetterOrDigit(s.charAt(i + kw.length()));
            if (boundaryLeft && boundaryRight && s.regionMatches(true, i, kw, 0, kw.length())) return i;
        }
        return -1;
    }

    /** 按顶层关键字拆分(忽略引号与括号内部的关键字)。 */
    private static List<String> splitTopLevel(String where, String keyword) {
        List<String> parts = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuote = false;
        int depth = 0;
        for (int i = 0; i < where.length(); i++) {
            char c = where.charAt(i);
            if (c == '\'' || c == '"') inQuote = !inQuote;
            if (!inQuote) {
                if (c == '(') depth++;
                else if (c == ')') depth--;
            }
            if (!inQuote && depth == 0 && i + keyword.length() <= where.length()
                    && where.regionMatches(true, i, keyword, 0, keyword.length())
                    && (i == 0 || !Character.isLetterOrDigit(where.charAt(i - 1)))
                    && (i + keyword.length() >= where.length()
                        || !Character.isLetterOrDigit(where.charAt(i + keyword.length())))) {
                if (!cur.toString().isBlank()) parts.add(cur.toString().trim());
                cur.setLength(0);
                i += keyword.length() - 1;
                continue;
            }
            cur.append(c);
        }
        if (!cur.toString().isBlank()) parts.add(cur.toString().trim());
        return parts;
    }

    /** 布尔表达式解析: OR 分组 → 组内 AND; 括号内 OR 展开为独立 OR 组。 */
    private static List<List<String[]>> parseBoolGroups(String where) {
        List<List<String[]>> orGroups = new ArrayList<>();
        for (String orPart : splitTopLevel(where.trim(), "OR")) {
            String stripped = stripParens(orPart.trim());
            List<String> innerOr = splitTopLevel(stripped, "OR");
            if (innerOr.size() > 1) {
                // 括号内 OR: 每个分支独立成 OR 组
                for (String inner : innerOr) {
                    List<String[]> group = parseAndGroup(inner);
                    if (!group.isEmpty()) orGroups.add(group);
                }
            } else {
                orGroups.addAll(parseAndGroupOr(stripped));
            }
        }
        return orGroups;
    }

    /** AND 组解析; AND 原子内含 OR 时做笛卡尔展开为多个 OR 组(如 "A AND (B OR C)")。 */
    private static List<List<String[]>> parseAndGroupOr(String expr) {
        List<List<String[]>> result = new ArrayList<>();
        result.add(new ArrayList<>());
        for (String part : splitTopLevel(stripParens(expr.trim()), "AND")) {
            String strippedPart = stripParens(part.trim());
            List<List<String[]>> options;
            List<String> orParts = splitTopLevel(strippedPart, "OR");
            if (orParts.size() > 1) {
                options = new ArrayList<>();
                for (String o : orParts) {
                    String inner = stripParens(o.trim());
                    List<String> innerOr = splitTopLevel(inner, "OR");
                    if (innerOr.size() > 1) {
                        options.addAll(parseBoolGroups(o)); // 嵌套 OR 递归展开
                    } else {
                        List<String[]> g = parseAndGroup(inner);
                        if (!g.isEmpty()) options.add(g);
                    }
                }
            } else {
                List<String[]> g = parseAndGroup(strippedPart);
                options = g.isEmpty() ? List.of() : List.of(g);
            }
            if (options.isEmpty()) continue;
            List<List<String[]>> next = new ArrayList<>();
            for (List<String[]> base : result) {
                for (List<String[]> opt : options) {
                    List<String[]> merged = new ArrayList<>(base);
                    merged.addAll(opt);
                    next.add(merged);
                }
            }
            result = next;
        }
        return result;
    }

    private static List<String[]> parseAndGroup(String expr) {
        List<String[]> group = new ArrayList<>();
        for (String part : splitTopLevel(stripParens(expr.trim()), "AND")) {
            String[] parsed = parseCond(stripParens(part.trim()));
            if (parsed != null) group.add(parsed);
        }
        return group;
    }

    /** 剥离外层成对括号。 */
    private static String stripParens(String s) {
        while (s.startsWith("(") && s.endsWith(")")) {
            int depth = 0;
            boolean whole = true;
            for (int i = 0; i < s.length(); i++) {
                if (s.charAt(i) == '(') depth++;
                else if (s.charAt(i) == ')') {
                    depth--;
                    if (depth == 0 && i < s.length() - 1) { whole = false; break; }
                }
            }
            if (!whole) break;
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    private static List<String> splitColumns(String colPart) {
        List<String> cols = new ArrayList<>();
        for (String c : colPart.split(",")) cols.add(c.trim());
        return cols;
    }

    private static double round2(double v) { return Math.round(v * 100) / 100.0; }

    /** 渲染为对齐文本表(模型友好)。 */
    public static String render(Result result, int maxRows) {
        StringBuilder sb = new StringBuilder();
        List<Integer> widths = new ArrayList<>();
        for (String c : result.columns()) widths.add(Math.max(c.length(), 12));
        List<List<Object>> rows = result.rows().size() > maxRows
                ? result.rows().subList(0, maxRows) : result.rows();
        for (List<Object> row : rows) {
            for (int i = 0; i < row.size() && i < widths.size(); i++) {
                widths.set(i, Math.max(widths.get(i), String.valueOf(row.get(i)).length()));
            }
        }
        for (int i = 0; i < result.columns().size(); i++) {
            sb.append(String.format("%-" + widths.get(i) + "s  ", result.columns().get(i)));
        }
        sb.append("\n");
        sb.append("-".repeat(sb.length())).append("\n");
        for (List<Object> row : rows) {
            for (int i = 0; i < result.columns().size(); i++) {
                String v = i < row.size() ? String.valueOf(row.get(i)) : "";
                sb.append(String.format("%-" + widths.get(i) + "s  ", v));
            }
            sb.append("\n");
        }
        sb.append("(共 ").append(result.totalRows()).append(" 行");
        if (result.totalRows() > rows.size()) sb.append(", 仅显示前 ").append(rows.size()).append(" 行");
        sb.append(")");
        return sb.toString();
    }

    /** 表模式目录(供 Agent 了解可用数据)。 */
    public String schema() {
        StringBuilder sb = new StringBuilder();
        for (Table t : tables.values()) {
            sb.append("表 ").append(t.name).append("(").append(String.join(", ", t.columns))
              .append(") — ").append(t.rows.size()).append(" 行\n");
        }
        return sb.toString();
    }

    public static Map<String, Object> rowMap(Result result, int i) {
        Map<String, Object> m = new HashMap<>();
        for (int c = 0; c < result.columns().size(); c++) {
            m.put(result.columns().get(c), i < result.rows().size() && c < result.rows().get(i).size()
                    ? result.rows().get(i).get(c) : null);
        }
        return m;
    }

    /** 便捷: 执行查询并返回全部行(供评测 judge 使用)。 */
    public List<Map<String, Object>> queryAsMaps(String sql) {
        Result r = query(sql);
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < r.rows().size(); i++) out.add(rowMap(r, i));
        return out;
    }
}
