package org.onto.console.query;

import org.eclipse.rdf4j.model.Model;
import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.rio.Rio;
import org.junit.jupiter.api.Test;

import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CanonicalNTriplesTest {

    private static Model parse(String ttl) throws Exception {
        return Rio.parse(new StringReader(ttl), "http://example.org/onto#", RDFFormat.TURTLE);
    }

    @Test
    void 空白与注释变化不影响指纹() throws Exception {
        String a = """
                @prefix ex: <http://example.org/onto#> .
                ex:A ex:p ex:B .
                """;
        String b = """
                # 注释与空白差异
                @prefix e: <http://example.org/onto#> .

                e:A   e:p   e:B  .
                """;
        assertEquals(CanonicalNTriples.fingerprint(parse(a)), CanonicalNTriples.fingerprint(parse(b)));
        assertTrue(CanonicalNTriples.fingerprint(parse(a)).startsWith("sha256:"));
    }

    @Test
    void 空白节点编号变化不影响指纹() throws Exception {
        String a = """
                @prefix ex: <http://example.org/onto#> .
                _:x1 ex:p ex:A ; ex:q "值" .
                ex:B ex:r _:x1 .
                """;
        String b = """
                @prefix ex: <http://example.org/onto#> .
                _:zz ex:q "值" ; ex:p ex:A .
                ex:B ex:r _:zz .
                """;
        assertEquals(CanonicalNTriples.fingerprint(parse(a)), CanonicalNTriples.fingerprint(parse(b)));
    }

    @Test
    void 三元组语义变化改变指纹() throws Exception {
        String a = "@prefix ex: <http://example.org/onto#> . ex:A ex:p ex:B .";
        String b = "@prefix ex: <http://example.org/onto#> . ex:A ex:p ex:C .";
        assertNotEquals(CanonicalNTriples.fingerprint(parse(a)), CanonicalNTriples.fingerprint(parse(b)));
    }

    @Test
    void 含转义字符的字面量稳定序列化() throws Exception {
        String a = "@prefix ex: <http://example.org/onto#> . ex:A ex:p \"第一行\\n\\\"引号\\\"\"@zh .";
        String b = "@prefix e: <http://example.org/onto#> . e:A e:p \"第一行\\n\\\"引号\\\"\"@zh .";
        assertEquals(CanonicalNTriples.fingerprint(parse(a)), CanonicalNTriples.fingerprint(parse(b)));
    }
}
