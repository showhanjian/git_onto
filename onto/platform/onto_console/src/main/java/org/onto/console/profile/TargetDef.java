package org.onto.console.profile;

import java.util.List;

/** 每层可查询的目标类型及其字段描述符（设计 §5 Profile 模型）。 */
public record TargetDef(
        String key,
        String layer,
        String type,
        String labelProperty,
        List<FieldDescriptor> fields,
        List<String> relations
) {
    public TargetDef {
        fields = fields == null ? List.of() : List.copyOf(fields);
        relations = relations == null ? List.of() : List.copyOf(relations);
    }
}
