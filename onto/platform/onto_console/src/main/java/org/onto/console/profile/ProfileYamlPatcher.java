package org.onto.console.profile;

import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Profile YAML 最小改写（设计 §6.5）：保留注释与未改行，按配置键定位并就地替换或删除显式项。
 * 传 null 即删除显式项、恢复默认。
 */
public final class ProfileYamlPatcher {

    private static final Pattern KEY_LINE = Pattern.compile("^(\\s*)([A-Za-z0-9_.-]+):\\s*(.*)$");
    private static final Pattern INLINE_ENTRY = Pattern.compile("([A-Za-z0-9_.-]+)\\s*:\\s*");

    private ProfileYamlPatcher() {
    }

    private record Line(String raw, int indent, String key, String rest, String path) {
        boolean isContainer() {
            return !key.isEmpty() && (rest.isEmpty() || rest.startsWith("#"));
        }
    }

    public static String patch(String original, Map<String, Object> changes) {
        List<String> lines = new ArrayList<>(List.of(original.split("\\R", -1)));
        for (Map.Entry<String, Object> change : changes.entrySet()) {
            String path = change.getKey();
            Object value = change.getValue();
            lines = apply(lines, path, value);
        }
        return String.join("\n", pruneEmptyContainers(lines));
    }

    private static List<String> apply(List<String> lines, String path, Object value) {
        List<Line> parsed = parse(lines);
        int idx = -1;
        for (int i = 0; i < parsed.size(); i++) {
            if (parsed.get(i).path().equals(path)) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            // 支持嵌套在单行流映射中的键，如 graph: { budget: { factHops: 1 } }
            String[] parts = path.split("\\.");
            for (int len = parts.length - 1; len >= 1; len--) {
                String prefix = String.join(".", java.util.Arrays.copyOf(parts, len));
                for (int i = 0; i < parsed.size(); i++) {
                    Line line = parsed.get(i);
                    if (line.path().equals(prefix) && !line.isContainer()
                            && line.rest().startsWith("{") && line.rest().endsWith("}")) {
                        String[] remaining = java.util.Arrays.copyOfRange(parts, len, parts.length);
                        String updated = editFlowPath(line.rest(), remaining, value);
                        if (updated != null) {
                            lines.set(i, line.raw().substring(0, line.indent()) + line.key() + ": " + updated);
                            return lines;
                        }
                    }
                }
            }
        }
        if (idx >= 0) {
            Line line = parsed.get(idx);
            if (value == null) {
                return removeKey(lines, parsed, idx);
            }
            String leading = line.raw().substring(0, line.indent());
            String[] serialized = serializeBlockOrInline(value, line.indent() + 2).split("\n");
            if (line.isContainer()) {
                removeChildren(lines, parsed, idx);
            }
            lines.set(idx, leading + line.key() + ": " + serialized[0]);
            if (serialized.length > 1) {
                List<String> extra = new ArrayList<>();
                for (int i = 1; i < serialized.length; i++) {
                    extra.add(serialized[i]);
                }
                if (!line.isContainer()) {
                    extra.add(0, "");
                }
                lines.addAll(idx + 1, extra);
            }
            return lines;
        }
        return insert(lines, parsed, path, value);
    }

    private static List<String> removeKey(List<String> lines, List<Line> parsed, int idx) {
        Line line = parsed.get(idx);
        String rest = line.rest();
        if (!rest.isEmpty() && rest.startsWith("{") && rest.endsWith("}")) {
            String key = line.key();
            String updated = removeFromFlowMap(rest, key);
            if (updated != null) {
                lines.set(idx, line.raw().substring(0, line.indent()) + key + ": " + updated);
                return lines;
            }
        }
        int end = idx + 1;
        while (end < parsed.size() && parsed.get(end).indent() > line.indent()) {
            end++;
        }
        List<String> out = new ArrayList<>(lines);
        for (int i = end - 1; i >= idx; i--) {
            out.remove(i);
        }
        return out;
    }

    private static void removeChildren(List<String> lines, List<Line> parsed, int idx) {
        int indent = parsed.get(idx).indent();
        int end = idx + 1;
        while (end < parsed.size() && parsed.get(end).indent() > indent) {
            end++;
        }
        for (int i = end - 1; i >= idx + 1; i--) {
            lines.remove(i);
        }
        parsed.subList(idx + 1, end).clear();
    }

    private static List<String> insert(List<String> lines, List<Line> parsed, String path, Object value) {
        if (value == null) {
            return lines;
        }
        String[] parts = path.split("\\.");
        // 查找最长已存在的祖先块
        int ancestorIdx = -1;
        int matchedSegments = 0;
        for (int len = parts.length - 1; len >= 1; len--) {
            String prefix = String.join(".", java.util.Arrays.copyOf(parts, len));
            for (int i = 0; i < parsed.size(); i++) {
                if (parsed.get(i).path().equals(prefix)) {
                    ancestorIdx = i;
                    matchedSegments = len;
                    break;
                }
            }
            if (ancestorIdx >= 0) {
                break;
            }
        }
        int indent = 0;
        int insertAt = lines.size();
        if (ancestorIdx >= 0) {
            Line ancestor = parsed.get(ancestorIdx);
            String[] remaining = java.util.Arrays.copyOfRange(parts, matchedSegments, parts.length);
            if (!ancestor.isContainer() && ancestor.rest().startsWith("{") && ancestor.rest().endsWith("}")) {
                String updated = editFlowPath(ancestor.rest(), remaining, value);
                if (updated != null) {
                    lines.set(ancestorIdx, ancestor.raw().substring(0, ancestor.indent())
                            + ancestor.key() + ": " + updated);
                    return lines;
                }
            }
            indent = ancestor.indent() + 2;
            insertAt = ancestorIdx + 1;
            while (insertAt < parsed.size() && parsed.get(insertAt).indent() > ancestor.indent()) {
                insertAt++;
            }
        }
        List<String> toInsert = new ArrayList<>();
        for (int i = matchedSegments; i < parts.length - 1; i++) {
            toInsert.add(" ".repeat(indent) + parts[i] + ":");
            indent += 2;
        }
        String serialized = serializeBlockOrInline(value, indent + 2);
        String[] serializedLines = serialized.split("\n");
        toInsert.add(" ".repeat(indent) + parts[parts.length - 1] + ": " + serializedLines[0]);
        for (int i = 1; i < serializedLines.length; i++) {
            toInsert.add(" ".repeat(indent + 2) + serializedLines[i]);
        }
        lines.addAll(insertAt, toInsert);
        return lines;
    }

    private static String serializeBlockOrInline(Object value, int childIndent) {
        if (value instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?>) {
            DumperOptions opts = new DumperOptions();
            opts.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
            opts.setIndent(2);
            opts.setWidth(10000);
            String dumped = new Yaml(opts).dump(value);
            StringBuilder sb = new StringBuilder();
            for (String line : dumped.split("\\R")) {
                if (!line.isBlank()) {
                    if (sb.length() > 0) {
                        sb.append('\n');
                    }
                    sb.append(line);
                }
            }
            return sb.toString();
        }
        return inline(value);
    }

    private static String inline(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof String s) {
            if (s.isEmpty() || s.contains(": ") || s.contains("#") || s.contains("\n")
                    || s.startsWith("{") || s.startsWith("[") || s.startsWith("\"")
                    || s.startsWith("'") || s.equals("null") || s.equals("true") || s.equals("false")) {
                return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
            }
            return s;
        }
        if (value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value);
        }
        if (value instanceof List<?> list) {
            List<String> parts = new ArrayList<>();
            for (Object item : list) {
                parts.add(inline(item));
            }
            return "[" + String.join(", ", parts) + "]";
        }
        if (value instanceof Map<?, ?> map) {
            List<String> parts = new ArrayList<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                parts.add(inline(String.valueOf(e.getKey())) + ": " + inline(e.getValue()));
            }
            return "{" + String.join(", ", parts) + "}";
        }
        return inline(String.valueOf(value));
    }

    /** 递归编辑嵌套流映射中的键；返回更新后的流映射，null 表示路径不存在且无法编辑。 */
    private static String editFlowPath(String flow, String[] segments, Object value) {
        String inner = flow.substring(1, flow.length() - 1).trim();
        Matcher m = INLINE_ENTRY.matcher(inner);
        while (m.find()) {
            if (!m.group(1).equals(segments[0])) {
                continue;
            }
            int valueStart = m.end();
            int valueEnd = findValueEnd(inner, valueStart);
            String currentValue = inner.substring(valueStart, valueEnd).trim();
            String before = inner.substring(0, m.start());
            String after = inner.substring(valueEnd);
            if (segments.length == 1) {
                if (value == null) {
                    String b = before.trim();
                    String a = after.trim();
                    if (b.endsWith(",")) {
                        b = b.substring(0, b.length() - 1).trim();
                    }
                    if (a.startsWith(",")) {
                        a = a.substring(1).trim();
                    }
                    String joined = b.isEmpty() ? a : (a.isEmpty() ? b : b + ", " + a);
                    return "{" + joined + "}";
                }
                return "{" + before + m.group(1) + ": " + inline(value) + after + "}";
            }
            if (!currentValue.startsWith("{") || !currentValue.endsWith("}")) {
                return null;
            }
            String nested = editFlowPath(currentValue, java.util.Arrays.copyOfRange(segments, 1, segments.length), value);
            if (nested == null) {
                return null;
            }
            return "{" + before + m.group(1) + ": " + nested + after + "}";
        }
        if (value == null) {
            return null;
        }
        Object toInsert = value;
        for (int i = segments.length - 1; i >= 1; i--) {
            Map<String, Object> wrap = new LinkedHashMap<>();
            wrap.put(segments[i], toInsert);
            toInsert = wrap;
        }
        String suffix = inner.isEmpty() ? "" : ", ";
        return "{" + inner + suffix + segments[0] + ": " + inline(toInsert) + "}";
    }

    private static String putIntoFlowMap(String flow, String key, Object value) {
        String inner = flow.substring(1, flow.length() - 1).trim();
        Matcher m = INLINE_ENTRY.matcher(inner);
        List<String> parts = new ArrayList<>();
        int last = 0;
        boolean found = false;
        while (m.find()) {
            String k = m.group(1);
            if (k.equals(key)) {
                int valueStart = m.end();
                int valueEnd = findValueEnd(inner, valueStart);
                parts.add(inner.substring(last, m.start()) + k + ": " + inline(value));
                last = valueEnd;
                found = true;
                break;
            }
        }
        if (found) {
            parts.add(inner.substring(last));
            return "{" + String.join("", parts).trim() + "}";
        }
        return inner.isEmpty()
                ? "{" + key + ": " + inline(value) + "}"
                : "{" + inner + ", " + key + ": " + inline(value) + "}";
    }

    private static String removeFromFlowMap(String flow, String key) {
        String inner = flow.substring(1, flow.length() - 1).trim();
        Matcher m = INLINE_ENTRY.matcher(inner);
        while (m.find()) {
            if (m.group(1).equals(key)) {
                int valueStart = m.end();
                int valueEnd = findValueEnd(inner, valueStart);
                String before = inner.substring(0, m.start()).trim();
                String after = inner.substring(valueEnd).trim();
                if (before.endsWith(",")) {
                    before = before.substring(0, before.length() - 1).trim();
                }
                if (after.startsWith(",")) {
                    after = after.substring(1).trim();
                }
                String joined = before.isEmpty() ? after : (after.isEmpty() ? before : before + ", " + after);
                return "{" + joined + "}";
            }
        }
        return null;
    }

    private static int findValueEnd(String text, int start) {
        int depth = 0;
        boolean quoted = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (!quoted) {
                if (c == '{' || c == '[') {
                    depth++;
                } else if (c == '}' || c == ']') {
                    if (depth == 0) {
                        return i;
                    }
                    depth--;
                } else if (c == ',' && depth == 0) {
                    return i;
                }
            }
        }
        return text.length();
    }

    /** 删除因恢复默认而变空的容器块头，避免留下 graph: 之类的空映射。 */
    private static List<String> pruneEmptyContainers(List<String> lines) {
        boolean changed = true;
        while (changed) {
            changed = false;
            List<Line> parsed = parse(lines);
            for (int i = 0; i < parsed.size(); i++) {
                Line line = parsed.get(i);
                if (!line.isContainer()) {
                    continue;
                }
                boolean hasContent = false;
                for (int j = i + 1; j < parsed.size(); j++) {
                    if (parsed.get(j).indent() <= line.indent()) {
                        break;
                    }
                    String child = parsed.get(j).raw().trim();
                    if (!child.isEmpty() && !child.startsWith("#")) {
                        hasContent = true;
                        break;
                    }
                }
                if (!hasContent) {
                    lines.remove(i);
                    changed = true;
                    break;
                }
            }
        }
        return lines;
    }

    private static List<Line> parse(List<String> lines) {
        List<Line> out = new ArrayList<>();
        List<Integer> indents = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        for (String raw : lines) {
            Matcher m = KEY_LINE.matcher(raw);
            if (m.matches()) {
                int indent = m.group(1).length();
                String key = m.group(2);
                String rest = m.group(3).trim();
                while (!indents.isEmpty() && indents.get(indents.size() - 1) >= indent) {
                    indents.remove(indents.size() - 1);
                    keys.remove(keys.size() - 1);
                }
                indents.add(indent);
                keys.add(key);
                out.add(new Line(raw, indent, key, rest, String.join(".", keys)));
            } else {
                int leading = 0;
                while (leading < raw.length() && raw.charAt(leading) == ' ') {
                    leading++;
                }
                out.add(new Line(raw, leading, "", "", ""));
            }
        }
        return out;
    }
}
