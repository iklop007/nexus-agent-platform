package com.nexus.agent.knowledge;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 知识库 —— 文档存储 + TF-IDF 全文检索(真实实现, 无外部依赖)。
 * 生产可平滑替换为向量库(Embedding 检索), 检索接口保持不变;
 * 确定性模式使用统计检索, 保证评测可复现。
 */
@Component
public class KnowledgeStore {

    public record Doc(long id, String title, String category, String content) {}

    private final Map<Long, Doc> docs = new ConcurrentHashMap<>();
    private final AtomicLong seq = new AtomicLong();
    private volatile TfIdfIndex index = new TfIdfIndex(List.of());

    public synchronized long add(String title, String category, String content) {
        long id = seq.incrementAndGet();
        docs.put(id, new Doc(id, title, category, content));
        index = new TfIdfIndex(new ArrayList<>(docs.values()));
        return id;
    }

    public List<Doc> all() {
        return docs.values().stream()
                .sorted((a, b) -> Long.compare(a.id(), b.id()))
                .collect(java.util.stream.Collectors.toList());
    }

    public Doc get(long id) { return docs.get(id); }

    public long count() { return docs.size(); }

    /** 检索: 返回 top-k 文档及得分/命中片段。 */
    public List<Map<String, Object>> search(String query, int k) {
        return index.search(query, k);
    }

    /**
     * TF-IDF 索引 —— 分词: ASCII 词元(小写字母数字串) + CJK 字符二元组(bigram)。
     * 打分: 查询词元在文档中的 TF × IDF, 按文档长度归一化。
     */
    static final class TfIdfIndex {

        private final List<Doc> corpus;
        private final Map<Long, Map<String, Double>> docVectors = new HashMap<>();
        private final Map<String, Double> idf = new HashMap<>();
        private final int docCount;

        TfIdfIndex(List<Doc> corpus) {
            this.corpus = corpus;
            this.docCount = corpus.size();
            Map<String, Integer> df = new HashMap<>();
            for (Doc doc : corpus) {
                Map<String, Double> tf = termFreq(doc.content());
                docVectors.put(doc.id(), tf);
                for (String term : tf.keySet()) df.merge(term, 1, Integer::sum);
            }
            for (Map.Entry<String, Integer> e : df.entrySet()) {
                idf.put(e.getKey(), Math.log((docCount + 1.0) / (e.getValue() + 1.0)) + 1.0);
            }
        }

        List<Map<String, Object>> search(String query, int k) {
            Map<String, Double> queryVec = termFreq(query);
            if (queryVec.isEmpty() || docCount == 0) return List.of();
            List<Map<String, Object>> results = new ArrayList<>();
            for (Doc doc : corpus) {
                double score = cosine(queryVec, docVectors.get(doc.id()));
                if (score <= 0) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", doc.id());
                row.put("title", doc.title());
                row.put("category", doc.category());
                row.put("score", Math.round(score * 10000) / 10000.0);
                row.put("snippet", snippet(doc.content(), queryVec.keySet()));
                results.add(row);
            }
            results.sort((a, b) -> Double.compare((double) b.get("score"), (double) a.get("score")));
            return results.subList(0, Math.min(k, results.size()));
        }

        private double cosine(Map<String, Double> a, Map<String, Double> b) {
            if (b == null || b.isEmpty()) return 0;
            double dot = 0;
            for (Map.Entry<String, Double> e : a.entrySet()) {
                Double v = b.get(e.getKey());
                if (v != null) dot += e.getValue() * v * idf.getOrDefault(e.getKey(), 1.0);
            }
            double na = norm(a), nb = norm(b);
            return (na == 0 || nb == 0) ? 0 : dot / (na * nb);
        }

        private double norm(Map<String, Double> v) {
            double sum = 0;
            for (double x : v.values()) sum += x * x;
            return Math.sqrt(sum);
        }

        private Map<String, Double> termFreq(String text) {
            Map<String, Double> tf = new HashMap<>();
            List<String> tokens = tokenize(text);
            for (String t : tokens) tf.merge(t, 1.0, Double::sum);
            double max = tf.values().stream().mapToDouble(d -> d).max().orElse(1);
            for (Map.Entry<String, Double> e : tf.entrySet()) e.setValue(e.getValue() / max);
            return tf;
        }

        static List<String> tokenize(String text) {
            List<String> tokens = new ArrayList<>();
            if (text == null) return tokens;
            StringBuilder ascii = new StringBuilder();
            StringBuilder cjk = new StringBuilder();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (Character.isLetterOrDigit(c) && c < 128) {
                    if (cjk.length() > 0) { addCjkBigrams(tokens, cjk.toString()); cjk.setLength(0); }
                    ascii.append(Character.toLowerCase(c));
                } else {
                    if (ascii.length() > 0) { tokens.add(ascii.toString()); ascii.setLength(0); }
                    if (Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN
                            || Character.UnicodeScript.of(c) == Character.UnicodeScript.HIRAGANA
                            || Character.UnicodeScript.of(c) == Character.UnicodeScript.KATAKANA) {
                        cjk.append(c);
                    } else if (cjk.length() > 0) {
                        addCjkBigrams(tokens, cjk.toString());
                        cjk.setLength(0);
                    }
                }
            }
            if (ascii.length() > 0) tokens.add(ascii.toString());
            if (cjk.length() > 0) addCjkBigrams(tokens, cjk.toString());
            return tokens;
        }

        private static void addCjkBigrams(List<String> tokens, String s) {
            if (s.length() == 1) { tokens.add(s); return; }
            for (int i = 0; i < s.length() - 1; i++) tokens.add(s.substring(i, i + 2));
        }

        private String snippet(String content, java.util.Set<String> terms) {
            int best = content.length() / 2;
            for (String t : terms) {
                int idx = content.indexOf(t);
                if (idx >= 0 && Math.abs(idx - content.length() / 2) < Math.abs(best - content.length() / 2)) best = idx;
            }
            int from = Math.max(0, best - 60);
            int to = Math.min(content.length(), from + 160);
            return (from > 0 ? "…" : "") + content.substring(from, to).replace("\n", " ") + (to < content.length() ? "…" : "");
        }
    }
}
