package org.onto.console.profile;

import org.onto.console.ConsoleProperties;
import org.onto.console.query.TtlStore;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 生效配置合成（设计 §3.5）：内置默认 &lt; TTL 推导 &lt; Profile 显式。
 * 同时提供配置页所需的 {key, value, source, default, editable, hint} 列表。
 */
public final class ProfileDefaults {

    public static final List<String> STANDARD_LAYER_KEYS = List.of("L1", "L2", "L3", "L4", "L5", "L6");
    public static final Map<String, String> STANDARD_LAYER_NAMES = Map.of(
            "L1", "元模型层", "L2", "本体层", "L3", "事实层",
            "L4", "事理层", "L5", "行动层", "L6", "治理层");

    /** 内置 8 类目 + 兜底「其他」（设计 §3.5、§4）。 */
    public static final List<ProfileModel.CategoryDef> BUILTIN_CATEGORIES = List.of(
            cat("attribute", "属性", "L2", null),
            cat("rule", "规则", "L4", null),
            cat("constraint", "约束", "L4", null),
            cat("state-dependency", "状态依赖", "L4", null),
            cat("parameter", "参数", "L5", null),
            cat("policy", "策略", "L5", null),
            cat("event", "事件", "L6", null),
            cat("human-in-loop", "人工介入", "L5", null),
            cat("other", "其他", "", null)
    );

    private ProfileDefaults() {
    }

    public record EffectiveProfile(
            ProfileModel explicit,
            Map<String, String> prefixes,
            String iriBase,
            String primaryPrefix,
            Map<String, ProfileModel.LayerDef> layers,
            List<TargetDef> targets,
            List<String> factRelations,
            ProfileModel.OccurredAction occurredAction,
            List<ProfileModel.CategoryDef> categories,
            int itemsPerCategory,
            String paramsExpand,
            int factHops,
            int fanout,
            int nodes,
            String templatesDir,
            boolean whitelistOnly,
            String readSource,
            String readFormat,
            boolean readStrict,
            String sourceAdapter,
            List<String> sections,
            TtlStore.TtlSourceSpec sourceSpec,
            List<String> editTargets,
            boolean editCommit,
            String homeLayer,
            String homeTarget,
            int pageSize
    ) {
        public TargetDef target(String key) {
            for (TargetDef t : targets) {
                if (t.key().equals(key)) {
                    return t;
                }
            }
            return null;
        }
    }

    public record ConfigItem(
            String key, Object value, String source, Object defaultVal, boolean editable, String hint
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("key", key);
            map.put("value", value);
            map.put("source", source);
            map.put("default", defaultVal);
            map.put("editable", editable);
            map.put("hint", hint);
            return map;
        }
    }

    public static EffectiveProfile compose(ProfileModel model, ConsoleProperties properties,
                                           TtlInspector inspector) {
        Map<String, String> derivedPrefixes = new LinkedHashMap<>(inspector.prefixes());
        Map<String, String> prefixes = derivedPrefixes;
        boolean prefixesExplicit = model.prefixes() != null && !model.prefixes().isEmpty();
        if (prefixesExplicit) {
            prefixes = new LinkedHashMap<>(derivedPrefixes);
            prefixes.putAll(model.prefixes());
        }

        Set<String> candidateTypes = new LinkedHashSet<>();
        if (model.targets() != null) {
            for (TargetDef t : model.targets()) {
                if (t.type() != null) {
                    candidateTypes.add(expand(t.type(), prefixes));
                }
            }
        }
        String derivedPrimary = inspector.derivePrimaryPrefix(candidateTypes);
        String iriBase = model.iriBase() != null && !model.iriBase().isBlank()
                ? model.iriBase()
                : derivedPrimary;

        Map<String, ProfileModel.LayerDef> layers = new LinkedHashMap<>();
        for (String key : STANDARD_LAYER_KEYS) {
            ProfileModel.LayerDef explicit = model.layers() == null ? null : model.layers().get(key);
            layers.put(key, explicit != null
                    ? new ProfileModel.LayerDef(key,
                            explicit.name() != null ? explicit.name() : STANDARD_LAYER_NAMES.get(key),
                            explicit.role())
                    : new ProfileModel.LayerDef(key, STANDARD_LAYER_NAMES.get(key), ""));
        }

        List<TargetDef> targets = model.targets() == null ? List.of() : model.targets();
        List<String> factRelations = deriveFactRelations(model, targets, prefixes);
        ProfileModel.OccurredAction occurredAction = model.graph() != null && model.graph().plane1() != null
                ? model.graph().plane1().occurredAction() : null;
        List<ProfileModel.CategoryDef> categories = deriveCategories(model);

        int itemsPerCategory = intOrDefault(model.graph() != null && model.graph().plane3() != null
                ? model.graph().plane3().itemsPerCategory() : null, 20);
        String paramsExpand = model.graph() != null && model.graph().plane3() != null
                && model.graph().plane3().paramsExpand() != null
                ? model.graph().plane3().paramsExpand() : "field";
        int factHops = intOrDefault(model.graph() != null && model.graph().budget() != null
                ? model.graph().budget().factHops() : null, 1);
        int fanout = intOrDefault(model.graph() != null && model.graph().budget() != null
                ? model.graph().budget().fanout() : null, 24);
        int nodes = intOrDefault(model.graph() != null && model.graph().budget() != null
                ? model.graph().budget().nodes() : null, properties == null ? 80 : properties.getGraphLimit());

        String templatesDir = model.queries() != null && model.queries().templatesDir() != null
                ? model.queries().templatesDir() : "conf/queries";
        boolean whitelistOnly = model.queries() == null || model.queries().whitelistOnly() == null
                || model.queries().whitelistOnly();
        String readSource = model.read() != null && model.read().source() != null
                ? model.read().source() : "ttl";
        String readFormat = model.read() != null && model.read().format() != null
                ? model.read().format() : "turtle";
        boolean readStrict = model.read() == null || model.read().strict() == null || model.read().strict();
        String sourceAdapter = model.source() != null && model.source().adapter() != null
                ? model.source().adapter() : "ttl-sections";
        List<String> sections = model.source() == null || model.source().sections() == null
                ? List.of() : model.source().sections();

        TtlStore.TtlSourceSpec sourceSpec = resolveSpec(model, properties);
        List<String> editTargets = model.edit() == null || model.edit().targets() == null
                ? List.of() : model.edit().targets();
        boolean editCommit = (model.edit() != null && Boolean.TRUE.equals(model.edit().commit()))
                || (properties != null && properties.isEditCommit());

        String[] home = deriveHome(model, targets);
        int pageSize = model.view() != null && model.view().pageSize() != null
                ? model.view().pageSize() : 50;

        return new EffectiveProfile(model, prefixes, iriBase, derivedPrimary, layers, targets,
                factRelations, occurredAction, categories, itemsPerCategory, paramsExpand,
                factHops, fanout, nodes, templatesDir, whitelistOnly, readSource, readFormat, readStrict,
                sourceAdapter, sections, sourceSpec, editTargets, editCommit, home[0], home[1], pageSize);
    }

    public static List<ConfigItem> configItems(EffectiveProfile eff, Set<String> explicitKeys) {
        ProfileModel m = eff.explicit();
        List<ConfigItem> items = new ArrayList<>();
        add(items, explicitKeys, "read.source", eff.readSource(), "ttl", false,
                "唯一读取源，固定为 ttl");
        add(items, explicitKeys, "read.format", eff.readFormat(), "turtle", false,
                "TTL（Turtle）解析格式");
        add(items, explicitKeys, "read.strict", eff.readStrict(), true, true,
                "解析失败即拒绝加载/重载，不回退其他数据源");
        addDerived(items, explicitKeys, "namespace.prefixes", eff.prefixes(), Map.of(), true,
                "从 TTL @prefix 推导；显式项覆盖推导项");
        addDerived(items, explicitKeys, "namespace.iriBase", eff.iriBase(), "", true,
                "主命名空间，默认取目标类型命中最多的命名空间");
        add(items, explicitKeys, "layers", eff.layers(), Map.of(), false,
                "六层语义与层名固定；未绑定目标的层视为未启用");
        add(items, explicitKeys, "targets", eff.targets(), List.of(), true,
                "每层可查询/可展示的目标类型与字段描述符；配置页从 TTL 发现后确认写入");
        add(items, explicitKeys, "queries.templatesDir", eff.templatesDir(), "conf/queries", true,
                "只读查询模板目录，缺失时仅用内置模板");
        add(items, explicitKeys, "queries.whitelistOnly", eff.whitelistOnly(), true, false,
                "仅允许白名单模板与参数化构造器");
        addDerived(items, explicitKeys, "graph.plane1.factRelations", eff.factRelations(), List.of(), true,
                "事实-事实关系白名单；省略时取 fact 目标中 ref→fact 的字段谓词");
        add(items, explicitKeys, "graph.plane1.occurredAction", eff.occurredAction(), null, true,
                "已发生行动绑定 {target,onFact,ofAction}；null 时只画事实网络");
        add(items, explicitKeys, "graph.categories", eff.categories(), BUILTIN_CATEGORIES, true,
                "内置 8 类目 + 兜底「其他」；显式追加自定义类目，空类目不下发");
        add(items, explicitKeys, "graph.plane3.itemsPerCategory", eff.itemsPerCategory(), 20, true,
                "单类目一次下钻的条目上限");
        add(items, explicitKeys, "graph.plane3.paramsExpand", eff.paramsExpand(), "field", true,
                "参数类目条目展开字段表");
        add(items, explicitKeys, "graph.budget.factHops", eff.factHops(), 1, true,
                "图层 1 事实关系跳数（1 或 2）");
        add(items, explicitKeys, "graph.budget.fanout", eff.fanout(), 24, true,
                "单节点扇出上限，超出折叠为聚合节点");
        add(items, explicitKeys, "graph.budget.nodes", eff.nodes(), 80, true,
                "图层 1 总节点上限（可被 CONSOLE_GRAPH_LIMIT 覆盖）");
        add(items, explicitKeys, "source.adapter", eff.sourceAdapter(), "ttl-sections", false,
                "TTL 分段块适配器");
        add(items, explicitKeys, "source.file", sourceFileOf(m), "", true,
                "唯一事实源文件（TTL），相对 console.source-root 解析");
        add(items, explicitKeys, "source.sections", eff.sections(), List.of(), true,
                "段头列表，省略时自动识别标准段头");
        add(items, explicitKeys, "edit.targets", eff.editTargets(), List.of(), true,
                "允许就地编辑的目标；缺省 [] 为全只读");
        add(items, explicitKeys, "edit.commit", eff.editCommit(), false, true,
                "保存后是否自动 git add + commit（默认只写工作区）");
        addDerived(items, explicitKeys, "view.home.layer", eff.homeLayer(), "L3", true,
                "首屏落点层，默认 L3 首个 target");
        addDerived(items, explicitKeys, "view.home.target", eff.homeTarget(), null, true,
                "首屏落点目标");
        add(items, explicitKeys, "view.pageSize", eff.pageSize(), 50, true,
                "表视图默认每页行数（20 / 50 / 100）");
        return items;
    }

    private static void add(List<ConfigItem> out, Set<String> explicitKeys, String key,
                            Object value, Object defaultVal, boolean editable, String hint) {
        String source = explicitKeys.contains(key) ? "explicit" : "default";
        out.add(new ConfigItem(key, value, source, defaultVal, editable, hint));
    }

    private static void addDerived(List<ConfigItem> out, Set<String> explicitKeys, String key,
                                   Object value, Object defaultVal, boolean editable, String hint) {
        boolean present = value != null && !(value instanceof String s && s.isEmpty())
                && !(value instanceof Map<?, ?> m && m.isEmpty())
                && !(value instanceof List<?> l && l.isEmpty());
        String source = explicitKeys.contains(key) ? "explicit" : (present ? "derived" : "default");
        out.add(new ConfigItem(key, value, source, defaultVal, editable, hint));
    }

    private static List<String> deriveFactRelations(ProfileModel model, List<TargetDef> targets,
                                                    Map<String, String> prefixes) {
        if (model.graph() != null && model.graph().plane1() != null
                && model.graph().plane1().factRelations() != null) {
            return model.graph().plane1().factRelations();
        }
        TargetDef fact = findByLayer(targets, "L3");
        if (fact == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (FieldDescriptor f : fact.fields()) {
            if ("ref".equals(f.datatype()) && fact.key().equals(f.ref())
                    && !f.path().startsWith("^") && !out.contains(f.path())) {
                out.add(f.path());
            }
        }
        return out;
    }

    private static List<ProfileModel.CategoryDef> deriveCategories(ProfileModel model) {
        List<ProfileModel.CategoryDef> out = new ArrayList<>(BUILTIN_CATEGORIES);
        if (model.graph() == null || model.graph().categories() == null) {
            return out;
        }
        for (ProfileModel.CategoryDef c : model.graph().categories()) {
            boolean replaced = false;
            for (int i = 0; i < out.size(); i++) {
                if (out.get(i).key().equals(c.key())) {
                    out.set(i, c);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) {
                out.add(c);
            }
        }
        return out;
    }

    private static String[] deriveHome(ProfileModel model, List<TargetDef> targets) {
        String layer = model.view() != null && model.view().homeLayer() != null
                ? model.view().homeLayer() : null;
        String target = model.view() != null && model.view().homeTarget() != null
                ? model.view().homeTarget() : null;
        if (target == null) {
            TargetDef home = findByLayer(targets, "L3");
            if (home == null && !targets.isEmpty()) {
                home = targets.get(0);
            }
            if (home != null) {
                target = home.key();
                if (layer == null) {
                    layer = home.layer();
                }
            }
        }
        if (layer == null) {
            layer = "L3";
        }
        return new String[]{layer, target};
    }

    private static TargetDef findByLayer(List<TargetDef> targets, String layer) {
        for (TargetDef t : targets) {
            if (layer.equals(t.layer())) {
                return t;
            }
        }
        return null;
    }

    public static TtlStore.TtlSourceSpec resolveSpec(ProfileModel model, ConsoleProperties properties) {
        List<String> declared = new ArrayList<>();
        if (model.source() != null) {
            if (model.source().file() != null && !model.source().file().isBlank()) {
                declared.add(model.source().file());
            }
            if (model.source().files() != null) {
                declared.addAll(model.source().files());
            }
        }
        if (declared.isEmpty()) {
            throw new org.onto.console.web.ApiException(org.onto.console.web.ErrorCode.PROFILE_INVALID,
                    "Profile 缺少唯一必填项 source.file", Map.of("key", "source.file"));
        }
        Path root = properties == null ? Path.of("") : properties.resolvedSourceRoot();
        List<Path> files = new ArrayList<>();
        for (String rel : declared) {
            Path p = Path.of(rel);
            files.add((p.isAbsolute() ? p : root.resolve(p)).normalize());
        }
        boolean strict = model.read() == null || model.read().strict() == null || model.read().strict();
        return new TtlStore.TtlSourceSpec(files, model.name() == null ? "default" : model.name(), strict);
    }

    public static String expand(String value, Map<String, String> prefixes) {
        if (value == null) {
            return null;
        }
        String v = value.startsWith("^") ? value.substring(1) : value;
        if (v.startsWith("<") && v.endsWith(">")) {
            return v.substring(1, v.length() - 1);
        }
        int colon = v.indexOf(':');
        if (colon > 0 && !v.substring(0, colon).contains("/")) {
            String ns = prefixes.get(v.substring(0, colon));
            return ns == null ? null : ns + v.substring(colon + 1);
        }
        return v.contains("://") ? v : null;
    }

    private static String sourceFileOf(ProfileModel m) {
        return m.source() == null ? null : m.source().file();
    }

    private static int intOrDefault(Integer value, int fallback) {
        return value == null ? fallback : value;
    }

    private static ProfileModel.CategoryDef cat(String key, String label, String sourceLayer, String target) {
        return new ProfileModel.CategoryDef(key, label, sourceLayer, target, List.of());
    }
}
