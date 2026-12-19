package org.onto.context;

import com.fasterxml.jackson.databind.JsonNode;
import org.onto.common.SparqlHttpClient;

import java.util.*;
import java.util.regex.Pattern;

/**
 * 标签相似度索引（T3-2b，design 改造点 6 / R8，方案 A 应用层排序）。
 * 语料：rdfs:label ∪ skos:altLabel ∪ skos:definition ∪ skos:notation（实测 207 条）。
 * 打分：bi-gram Jaccard(0.55) + 编辑距离(0.25) + 子串包含(0.20)。
 * 响应：{documentID, score}，top-N（默认 5）。无 sim: / GraphDB 专有前缀依赖。
 * 旧分数基线 0.573/0.858 不沿用，只承诺 top-5 命中不降。
 */
public class LabelIndex {
    private final SparqlHttpClient client;
    private final Map<String, Set<String>> corpus = new LinkedHashMap<>();
    private static final Pattern WS = Pattern.compile("\\s+");

    private static final String CORPUS_QUERY =
            "PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#> "
                    + "PREFIX skos: <http://www.w3.org/2004/02/skos/core#> "
                    + "SELECT DISTINCT ?s ?label WHERE { "
                    + " { ?s rdfs:label ?label } UNION { ?s skos:altLabel ?label } "
                    + " UNION { ?s skos:definition ?label } UNION { ?s skos:notation ?label } }";

    public LabelIndex(SparqlHttpClient client) {
        this.client = client;
        // 启动容错：定义库不可达时不阻断服务启动（/health 报 reachable=false；查询期重试）
        try {
            reload();
        } catch (Exception ignored) {
        }
    }

    /** 从 Fuseki 拉语料（启动/定时调用）。 */
    public synchronized void reload() {
        JsonNode r = client.query(CORPUS_QUERY);
        Map<String, Set<String>> fresh = new LinkedHashMap<>();
        JsonNode binds = r.path("results").path("bindings");
        if (binds.isArray()) {
            for (JsonNode b : binds) {
                String sid = shortName(b.path("s").path("value").asText());
                String label = b.path("label").path("value").asText();
                fresh.computeIfAbsent(sid, k -> new LinkedHashSet<>()).add(label);
            }
        }
        corpus.clear();
        corpus.putAll(fresh);
    }

    public static class Hit {
        public final String documentID;
        public final double score;

        Hit(String documentID, double score) {
            this.documentID = documentID;
            this.score = score;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("documentID", documentID);
            m.put("score", Math.round(score * 10000) / 10000.0);
            return m;
        }
    }

    /** 返回 top-N 命中。空索引时尝试懒加载一次（容错）。 */
    public List<Hit> search(String intent, int topN) {
        if (corpus.isEmpty()) {
            try {
                reload();
            } catch (Exception ignored) {
            }
        }
        List<Hit> out = new ArrayList<>();
        for (Map.Entry<String, Set<String>> e : corpus.entrySet()) {
            double best = 0.0;
            for (String label : e.getValue()) {
                best = Math.max(best, score(intent, label));
            }
            out.add(new Hit(e.getKey(), best));
        }
        out.sort((a, b) -> Double.compare(b.score, a.score));
        return out.subList(0, Math.min(topN, out.size()));
    }

    private static double score(String intent, String label) {
        Set<String> ib = bigrams(intent);
        Set<String> lb = bigrams(label);
        Set<String> union = new HashSet<>(ib);
        union.addAll(lb);
        Set<String> inter = new HashSet<>(ib);
        inter.retainAll(lb);
        double jac = union.isEmpty() ? 0.0 : (double) inter.size() / union.size();
        double seq = similarity(intent, label);
        double contain = (intent.contains(label) || label.contains(intent)) ? 1.0 : 0.0;
        return 0.55 * jac + 0.25 * seq + 0.20 * contain;
    }

    private static Set<String> bigrams(String text) {
        String t = WS.matcher(text).replaceAll("").toLowerCase();
        Set<String> out = new LinkedHashSet<>();
        if (t.length() < 2) {
            if (!t.isEmpty()) out.add(t);
            return out;
        }
        for (int i = 0; i < t.length() - 1; i++) out.add(t.substring(i, i + 2));
        return out;
    }

    /** 归一化编辑距离相似度（Levenshtein），与 Python difflib 口径近似。 */
    private static double similarity(String a, String b) {
        int la = a.length(), lb = b.length();
        if (la == 0 || lb == 0) return 0.0;
        int[] prev = new int[lb + 1];
        int[] cur = new int[lb + 1];
        for (int j = 0; j <= lb; j++) prev[j] = j;
        for (int i = 1; i <= la; i++) {
            cur[0] = i;
            for (int j = 1; j <= lb; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = cur;
            cur = tmp;
        }
        int max = Math.max(la, lb);
        return 1.0 - (double) prev[lb] / max;
    }

    private static String shortName(String iri) {
        int i = iri.lastIndexOf('#');
        if (i >= 0) return iri.substring(i + 1);
        i = iri.lastIndexOf('/');
        return i >= 0 ? iri.substring(i + 1) : iri;
    }
}
