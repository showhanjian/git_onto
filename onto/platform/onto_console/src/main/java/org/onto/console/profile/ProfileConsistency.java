package org.onto.console.profile;

import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Profile 显式声明与当前 TTL 的一致性对账（设计 §3.5、§6.5）。
 * 冲突一律返回 422 PROFILE_TTL_MISMATCH 并定位到配置键，不静默忽略。
 */
public final class ProfileConsistency {

    private ProfileConsistency() {
    }

    public record Violation(String key, String message) {
    }

    public static void verify(ProfileModel model, ProfileDefaults.EffectiveProfile eff, TtlInspector inspector) {
        List<Violation> errors = new ArrayList<>();
        Map<String, String> prefixes = eff.prefixes();
        List<TargetDef> targets = model.targets() == null ? List.of() : model.targets();

        checkPrefixes(model, inspector, errors);

        Set<String> targetKeys = new HashSet<>();
        Map<String, String> targetLayers = new LinkedHashMap<>();
        for (int i = 0; i < targets.size(); i++) {
            TargetDef t = targets.get(i);
            String base = "targets[" + i + "]";
            if (t.key() == null || t.key().isBlank()) {
                errors.add(new Violation(base + ".key", "target 缺少 key"));
                continue;
            }
            targetKeys.add(t.key());
            targetLayers.put(t.key(), t.layer());
            String typeIri = ProfileDefaults.expand(t.type(), prefixes);
            if (typeIri == null || !inspector.usedClasses().contains(typeIri)) {
                errors.add(new Violation(base + ".type", "TTL 中不存在类型 " + t.type()));
            }
            if (t.labelProperty() != null) {
                String pred = ProfileDefaults.expand(t.labelProperty(), prefixes);
                if (pred == null || !inspector.usedPredicates().contains(pred)) {
                    errors.add(new Violation(base + ".labelProperty", "TTL 中不存在谓词 " + t.labelProperty()));
                }
            }
            for (int j = 0; j < t.fields().size(); j++) {
                FieldDescriptor f = t.fields().get(j);
                String fKey = base + ".fields[" + j + "]";
                if (!"@id".equals(f.path()) && !"@type".equals(f.path())) {
                    String pred = ProfileDefaults.expand(f.path(), prefixes);
                    if (pred == null || !inspector.usedPredicates().contains(pred)) {
                        errors.add(new Violation(fKey + ".path", "TTL 中不存在谓词 " + f.path()));
                    }
                }
                if (f.ref() != null && !targetKeys.contains(f.ref())) {
                    // 允许前向引用：稍后统一复核
                }
            }
        }
        // 前向引用统一复核
        for (int i = 0; i < targets.size(); i++) {
            TargetDef t = targets.get(i);
            for (int j = 0; j < t.fields().size(); j++) {
                FieldDescriptor f = t.fields().get(j);
                if (f.ref() != null && !targetKeys.contains(f.ref())) {
                    errors.add(new Violation("targets[" + i + "].fields[" + j + "].ref",
                            "ref 指向未声明的 target: " + f.ref()));
                }
            }
        }

        checkFactRelations(model, eff, inspector, targets, errors);
        checkOccurredAction(model, eff, inspector, targets, targetKeys, targetLayers, errors);
        checkCategories(model, eff.prefixes(), inspector, targetKeys, errors);
        checkEditTargets(model, targetKeys, targetLayers, errors);
        checkView(model, targetKeys, targetLayers, errors);

        if (!errors.isEmpty()) {
            Violation first = errors.get(0);
            List<Map<String, Object>> details = new ArrayList<>();
            for (Violation v : errors) {
                details.add(Map.of("key", v.key(), "message", v.message()));
            }
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("key", first.key());
            d.put("errors", details);
            throw new ApiException(ErrorCode.PROFILE_TTL_MISMATCH,
                    "Profile 与 TTL 对账失败: " + first.message(), d);
        }
    }

    private static void checkPrefixes(ProfileModel model, TtlInspector inspector, List<Violation> errors) {
        if (model.prefixes() == null) {
            return;
        }
        for (Map.Entry<String, String> e : model.prefixes().entrySet()) {
            String fromTtl = inspector.prefixes().get(e.getKey());
            if (fromTtl != null && !fromTtl.equals(e.getValue())) {
                errors.add(new Violation("namespace.prefixes." + e.getKey(),
                        "前缀 " + e.getKey() + " 与 TTL 声明不一致: " + e.getValue() + " ≠ " + fromTtl));
            }
        }
    }

    private static void checkFactRelations(ProfileModel model, ProfileDefaults.EffectiveProfile eff,
                                           TtlInspector inspector, List<TargetDef> targets,
                                           List<Violation> errors) {
        ProfileModel.Plane1 plane1 = model.graph() == null ? null : model.graph().plane1();
        if (plane1 == null || plane1.factRelations() == null) {
            return;
        }
        String factType = null;
        for (TargetDef t : targets) {
            if ("L3".equals(t.layer()) && t.type() != null) {
                factType = ProfileDefaults.expand(t.type(), eff.prefixes());
                break;
            }
        }
        for (int i = 0; i < plane1.factRelations().size(); i++) {
            String rel = plane1.factRelations().get(i);
            String key = "graph.plane1.factRelations[" + i + "]";
            String pred = ProfileDefaults.expand(rel, eff.prefixes());
            if (pred == null || !inspector.usedPredicates().contains(pred)) {
                errors.add(new Violation(key, "TTL 中不存在事实关系谓词 " + rel));
            } else if (factType != null) {
                Set<String> objects = inspector.predicatesByObjectType().get(factType);
                if (objects == null || !objects.contains(pred)) {
                    errors.add(new Violation(key, "谓词 " + rel + " 的实例未指向事实层类型（层归属不符）"));
                }
            }
        }
    }

    private static void checkOccurredAction(ProfileModel model, ProfileDefaults.EffectiveProfile eff,
                                            TtlInspector inspector, List<TargetDef> targets,
                                            Set<String> targetKeys, Map<String, String> targetLayers,
                                            List<Violation> errors) {
        ProfileModel.OccurredAction oa = eff.occurredAction();
        if (oa == null) {
            return;
        }
        String base = "graph.plane1.occurredAction";
        if (oa.target() == null || !targetKeys.contains(oa.target())) {
            errors.add(new Violation(base + ".target", "行动实例目标未声明: " + oa.target()));
        } else if (!"L5".equals(targetLayers.get(oa.target()))) {
            errors.add(new Violation(base + ".target", "行动实例目标须属于 L5: " + oa.target()));
        }
        String onFact = ProfileDefaults.expand(oa.onFact(), eff.prefixes());
        String ofAction = ProfileDefaults.expand(oa.ofAction(), eff.prefixes());
        if (onFact == null || !inspector.usedPredicates().contains(onFact)) {
            errors.add(new Violation(base + ".onFact", "TTL 中不存在谓词 " + oa.onFact()));
        }
        if (ofAction == null || !inspector.usedPredicates().contains(ofAction)) {
            errors.add(new Violation(base + ".ofAction", "TTL 中不存在谓词 " + oa.ofAction()));
        }
        for (TargetDef t : targets) {
            if ("L3".equals(t.layer()) && t.type() != null && onFact != null) {
                String factType = ProfileDefaults.expand(t.type(), eff.prefixes());
                Set<String> objs = inspector.predicatesByObjectType().get(factType);
                if (objs == null || !objs.contains(onFact)) {
                    errors.add(new Violation(base + ".onFact", "谓词 " + oa.onFact() + " 未指向事实层实例"));
                }
            }
        }
        if (ofAction != null) {
            boolean pointsToL5 = false;
            for (TargetDef t : targets) {
                if ("L5".equals(t.layer()) && t.type() != null) {
                    String actType = ProfileDefaults.expand(t.type(), eff.prefixes());
                    Set<String> objs = inspector.predicatesByObjectType().get(actType);
                    if (objs != null && objs.contains(ofAction)) {
                        pointsToL5 = true;
                        break;
                    }
                }
            }
            if (!pointsToL5) {
                errors.add(new Violation(base + ".ofAction", "谓词 " + oa.ofAction() + " 未指向 L5 动作定义"));
            }
        }
    }

    private static void checkCategories(ProfileModel model, Map<String, String> prefixes,
                                        TtlInspector inspector, Set<String> targetKeys, List<Violation> errors) {
        ProfileModel.GraphModel graph = model.graph();
        if (graph == null || graph.categories() == null) {
            return;
        }
        for (int i = 0; i < graph.categories().size(); i++) {
            ProfileModel.CategoryDef c = graph.categories().get(i);
            String base = "graph.categories[" + i + "]";
            if (c.key() == null || c.key().isBlank()) {
                errors.add(new Violation(base + ".key", "类目缺少 key"));
            }
            if (c.target() != null && !targetKeys.contains(c.target())) {
                errors.add(new Violation(base + ".target", "类目 target 未声明: " + c.target()));
            }
            if (c.sourceLayer() != null && !c.sourceLayer().isBlank()
                    && !ProfileDefaults.STANDARD_LAYER_KEYS.contains(c.sourceLayer())) {
                errors.add(new Violation(base + ".sourceLayer", "未知层键: " + c.sourceLayer()));
            }
            if (c.via() != null) {
                for (int j = 0; j < c.via().size(); j++) {
                    String pred = ProfileDefaults.expand(c.via().get(j), prefixes);
                    if (pred == null || !inspector.usedPredicates().contains(pred)) {
                        errors.add(new Violation(base + ".via[" + j + "]", "TTL 中不存在谓词 " + c.via().get(j)));
                    }
                }
            }
        }
    }

    private static void checkEditTargets(ProfileModel model, Set<String> targetKeys,
                                         Map<String, String> targetLayers, List<Violation> errors) {
        ProfileModel.EditModel edit = model.edit();
        if (edit == null || edit.targets() == null) {
            return;
        }
        for (int i = 0; i < edit.targets().size(); i++) {
            String key = edit.targets().get(i);
            String path = "edit.targets[" + i + "]";
            if (!targetKeys.contains(key)) {
                errors.add(new Violation(path, "edit.targets 指向未声明的 target: " + key));
            } else if ("L1".equals(targetLayers.get(key))) {
                errors.add(new Violation(path, "L1 元模型目标不可编辑: " + key));
            }
        }
    }

    private static void checkView(ProfileModel model, Set<String> targetKeys,
                                  Map<String, String> targetLayers, List<Violation> errors) {
        ProfileModel.ViewModel view = model.view();
        if (view == null) {
            return;
        }
        if (view.homeTarget() != null && !targetKeys.contains(view.homeTarget())) {
            errors.add(new Violation("view.home.target", "首屏目标未声明: " + view.homeTarget()));
        }
        if (view.homeLayer() != null && !ProfileDefaults.STANDARD_LAYER_KEYS.contains(view.homeLayer())) {
            errors.add(new Violation("view.home.layer", "未知层键: " + view.homeLayer()));
        } else if (view.homeLayer() != null && view.homeTarget() != null
                && view.homeLayer() != null && targetLayers.get(view.homeTarget()) != null
                && !view.homeLayer().equals(targetLayers.get(view.homeTarget()))) {
            errors.add(new Violation("view.home.layer", "首屏层与目标所属层不一致"));
        }
    }
}
