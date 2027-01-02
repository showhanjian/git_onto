package org.onto.console.query;

import org.eclipse.rdf4j.model.BNode;
import org.eclipse.rdf4j.model.IRI;
import org.eclipse.rdf4j.model.Literal;
import org.eclipse.rdf4j.model.Statement;
import org.eclipse.rdf4j.model.Value;
import org.eclipse.rdf4j.model.impl.LinkedHashModel;
import org.eclipse.rdf4j.model.impl.SimpleValueFactory;
import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.rio.Rio;

import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 规范化 N-Triples 内容指纹（设计 §5.5）。
 *
 * <p>对三元组集合做空白节点颜色迭代归一化，再以 RDF4J N-Triples 序列化并逐行排序，
 * 取 UTF-8 字节的 SHA-256，返回 {@code sha256:<hex>}。格式空白、前缀写法、注释与空白节点
 * 编号变化均不影响指纹；三元组语义变化必然改变指纹。</p>
 *
 * <p>对完全对称、颜色不可区分的空白节点以原始编号作确定性终结；该极端情形不在本期语义范围。</p>
 */
public final class CanonicalNTriples {

    private static final int MAX_REFINEMENT_ROUNDS = 8;
    private static final String HEX = "0123456789abcdef";

    private CanonicalNTriples() {
    }

    public static String fingerprint(Iterable<Statement> statements) {
        List<Statement> list = new ArrayList<>();
        for (Statement st : statements) {
            list.add(st);
        }
        Set<BNode> bnodes = new HashSet<>();
        for (Statement st : list) {
            addIfBNode(st.getSubject(), bnodes);
            addIfBNode(st.getObject(), bnodes);
        }
        Map<BNode, BNode> canonical = canonicalBlankNodes(bnodes, list);
        LinkedHashModel model = new LinkedHashModel();
        for (Statement st : list) {
            model.add(
                    map(st.getSubject(), canonical),
                    st.getPredicate(),
                    map(st.getObject(), canonical),
                    map(st.getContext(), canonical)
            );
        }
        StringWriter writer = new StringWriter();
        Rio.write(model, writer, RDFFormat.NTRIPLES);
        List<String> lines = new ArrayList<>();
        for (String line : writer.toString().split("\\R")) {
            if (!line.isBlank()) {
                lines.add(line);
            }
        }
        Collections.sort(lines);
        return "sha256:" + sha256(String.join("\n", lines));
    }

    private static Map<BNode, BNode> canonicalBlankNodes(Set<BNode> bnodes, List<Statement> statements) {
        Map<BNode, BNode> result = new LinkedHashMap<>();
        if (bnodes.isEmpty()) {
            return result;
        }
        Map<BNode, String> colors = new HashMap<>();
        for (BNode b : bnodes) {
            colors.put(b, sha256(signature(b, statements, null)));
        }
        for (int round = 0; round < MAX_REFINEMENT_ROUNDS; round++) {
            final Map<BNode, String> current = colors;
            Map<BNode, String> next = new HashMap<>();
            for (BNode b : bnodes) {
                next.put(b, sha256(signature(b, statements, current)));
            }
            colors = next;
            if (new HashSet<>(colors.values()).size() == bnodes.size()) {
                break;
            }
        }
        final Map<BNode, String> finalColors = colors;
        List<BNode> ordered = new ArrayList<>(bnodes);
        ordered.sort((a, b) -> {
            int cmp = finalColors.get(a).compareTo(finalColors.get(b));
            return cmp != 0 ? cmp : a.getID().compareTo(b.getID());
        });
        SimpleValueFactory vf = SimpleValueFactory.getInstance();
        for (int i = 0; i < ordered.size(); i++) {
            result.put(ordered.get(i), vf.createBNode("c" + i));
        }
        return result;
    }

    /** 生成某空白节点的邻接签名；colors 为 null 时用占位符表示邻节点，否则用邻节点颜色。 */
    private static String signature(BNode target, List<Statement> statements, Map<BNode, String> colors) {
        List<String> parts = new ArrayList<>();
        for (Statement st : statements) {
            boolean inSubject = st.getSubject().equals(target);
            boolean inObject = st.getObject().equals(target);
            if (!inSubject && !inObject) {
                continue;
            }
            parts.add(
                    (inSubject ? "@S@" : term(st.getSubject(), colors))
                            + " " + term(st.getPredicate(), colors)
                            + " " + (inObject ? "@S@" : term(st.getObject(), colors))
            );
        }
        Collections.sort(parts);
        return String.join("\n", parts);
    }

    private static String term(Value value, Map<BNode, String> colors) {
        if (value instanceof BNode bnode) {
            return colors == null ? "@B@" : colors.getOrDefault(bnode, "@B@");
        }
        if (value instanceof IRI iri) {
            return "<" + iri.stringValue() + ">";
        }
        if (value instanceof Literal lit) {
            StringBuilder sb = new StringBuilder("\"").append(escape(lit.getLabel())).append('"');
            if (lit.getLanguage().isPresent()) {
                sb.append('@').append(lit.getLanguage().get());
            } else {
                sb.append("^^<").append(lit.getDatatype().stringValue()).append('>');
            }
            return sb.toString();
        }
        return String.valueOf(value);
    }

    private static String escape(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private static <V extends Value> void addIfBNode(V value, Set<BNode> out) {
        if (value instanceof BNode bnode) {
            out.add(bnode);
        }
    }

    private static <V extends Value> V map(V value, Map<BNode, BNode> canonical) {
        if (value instanceof BNode bnode) {
            @SuppressWarnings("unchecked")
            V mapped = (V) canonical.getOrDefault(bnode, bnode);
            return mapped;
        }
        return value;
    }

    public static String sha256(String text) {
        return sha256(text.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(HEX.charAt((b >>> 4) & 0xF)).append(HEX.charAt(b & 0xF));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
