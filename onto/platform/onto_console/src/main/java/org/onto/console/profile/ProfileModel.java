package org.onto.console.profile;

import java.util.List;
import java.util.Map;

/** Profile 显式声明的强类型模型；未声明字段为 null，由 ProfileDefaults 合成生效值（设计 §5、§3.5）。 */
public record ProfileModel(
        String name,
        int version,
        String iriBase,
        Map<String, String> prefixes,
        Map<String, LayerDef> layers,
        List<TargetDef> targets,
        GraphModel graph,
        ReadModel read,
        QueriesModel queries,
        SourceModel source,
        EditModel edit,
        ViewModel view,
        List<String> ignoredBlocks,
        String contentHash
) {
    public record LayerDef(String key, String name, String role) {
    }

    public record GraphModel(Plane1 plane1, List<CategoryDef> categories, Plane3 plane3, Budget budget) {
    }

    public record Plane1(List<String> factRelations, OccurredAction occurredAction) {
    }

    public record OccurredAction(String target, String onFact, String ofAction) {
    }

    public record CategoryDef(String key, String label, String sourceLayer, String target, List<String> via) {
    }

    public record Plane3(Integer itemsPerCategory, String paramsExpand) {
    }

    public record Budget(Integer factHops, Integer fanout, Integer nodes) {
    }

    public record ReadModel(String source, String format, Boolean strict) {
    }

    public record QueriesModel(String templatesDir, Boolean whitelistOnly, Map<String, Object> standard) {
    }

    public record SourceModel(String adapter, String file, List<String> files, List<String> sections) {
    }

    public record EditModel(List<String> targets, Boolean commit) {
    }

    public record ViewModel(String homeLayer, String homeTarget, Integer pageSize) {
    }

    public static ProfileModel empty(String contentHash) {
        return new ProfileModel("default", 1, null, null, null, null, null, null,
                null, null, null, null, List.of(), contentHash);
    }
}
