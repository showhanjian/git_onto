package org.onto.console.profile;

import org.junit.jupiter.api.Test;
import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T4：字段描述符缺省值、推断规则与静态校验。 */
class FieldDescriptorTest {

    private static Map<String, Object> field(String key, String path) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("path", path);
        return m;
    }

    @Test
    void 缺省值与filterable推断() {
        FieldDescriptor plain = FieldDescriptor.parse(field("label", "rdfs:label"), "targets[0].fields[0]");
        assertEquals("one", plain.cardinality());
        assertEquals("string", plain.datatype());
        assertEquals("label", plain.label());
        assertTrue(plain.filterable());
        assertTrue(plain.sortable());
        assertFalse(plain.readOnly());

        Map<String, Object> ref = field("appliesTo", "ex:appliesTo");
        ref.put("datatype", "ref");
        ref.put("ref", "fact");
        FieldDescriptor refField = FieldDescriptor.parse(ref, "targets[0].fields[1]");
        assertEquals("ref", refField.datatype());
        assertTrue(refField.filterable(), "ref 字段默认可筛（引用选择器）");
        assertEquals("fact", refField.ref());

        FieldDescriptor id = FieldDescriptor.parse(field("id", "@id"), "targets[0].fields[2]");
        assertEquals("iri", id.datatype());
        assertFalse(id.filterable());
        assertTrue(id.sortable());
        assertTrue(id.readOnly());
        assertEquals("id", id.effectiveFacet());

        FieldDescriptor inverse = FieldDescriptor.parse(field("producedBy", "^ex:producesEvent"), "targets[0].fields[3]");
        assertFalse(inverse.filterable());
        assertTrue(inverse.readOnly(), "反向路径只读");
        assertFalse(inverse.sortable());

        FieldDescriptor type = FieldDescriptor.parse(field("instanceOf", "@type"), "targets[0].fields[4]");
        assertFalse(type.filterable());
        assertTrue(type.readOnly());

        Map<String, Object> text = field("criterion", "ex:criterion");
        text.put("datatype", "text");
        text.put("facet", "criterion");
        FieldDescriptor textField = FieldDescriptor.parse(text, "targets[0].fields[5]");
        assertTrue(textField.filterable());
        assertFalse(textField.sortable(), "长文本默认不排序");
        assertEquals("criterion", textField.effectiveFacet());
    }

    @Test
    void 显式取值覆盖推断() {
        Map<String, Object> m = field("state", "ex:state");
        m.put("datatype", "enum");
        m.put("cardinality", "many");
        m.put("filterable", false);
        FieldDescriptor f = FieldDescriptor.parse(m, "targets[0].fields[0]");
        assertEquals("many", f.cardinality());
        assertFalse(f.filterable());
        assertEquals("enum", f.effectiveFacet());

        Map<String, Object> schema = f.toSchemaMap();
        assertEquals("state", schema.get("key"));
        assertEquals("enum", schema.get("facet"));
        assertEquals(false, schema.get("filterable"));
        assertEquals(true, schema.get("sortable"));
        assertFalse(schema.containsKey("path"), "查询 schema 不暴露 RDF 路径");
        assertTrue(f.toMap().containsKey("path"), "配置描述符保留 RDF 路径");
    }

    @Test
    void 非法枚举与路径定位到配置键() {
        assertInvalid("targets[0].fields[0].datatype", "datatype", "boolean", field("x", "ex:p"));
        assertInvalid("targets[0].fields[0].cardinality", "cardinality", "list", field("x", "ex:p"));
        assertInvalid("targets[0].fields[0].facet", "facet", "raw", field("x", "ex:p"));
        assertInvalid("targets[0].fields[0].path", "path", "ex:p ex:q", field("x", "ex:p ex:q"));
        assertInvalid("targets[0].fields[0].key", "key", "BadKey", field("BadKey", "ex:p"));
    }

    @Test
    void 合法路径形态全通过() {
        for (String path : new String[]{"@id", "@type", "ex:relatesTo", "rdfs:label",
                "^ex:producesEvent", "<http://example.org/onto#p>"}) {
            assertEquals(path, FieldDescriptor.parse(field("f", path), "k").path());
        }
        assertNull(FieldDescriptor.parse(field("f", "ex:p"), "k").facet());
    }

    private static void assertInvalid(String expectedKey, String attr, String value, Map<String, Object> m) {
        m.put(attr, value);
        ApiException ex = assertThrows(ApiException.class,
                () -> FieldDescriptor.parse(m, "targets[0].fields[0]"));
        assertEquals(ErrorCode.PROFILE_INVALID, ex.error());
        assertEquals(expectedKey, ex.details().get("key"));
    }
}
