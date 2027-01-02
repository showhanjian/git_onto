package org.onto.console;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsolePropertiesTest {

    @Test
    void 默认值符合设计基线() {
        ConsoleProperties p = new ConsoleProperties();
        assertEquals("onto/console/profiles/reference.profile.yaml", p.getProfile());
        assertEquals(false, p.isReloadOnChange());
        assertEquals(false, p.isEditCommit());
        assertEquals(10_000L, p.getTimeoutMs());
        assertEquals(80, p.getGraphLimit());
        assertEquals("", p.getRepoRoot());
        assertEquals("", p.getSourceRoot());
    }

    @Test
    void 工程根自动探测到包含git的工作区() {
        ConsoleProperties p = new ConsoleProperties();
        Path root = p.resolvedRepoRoot();
        assertTrue(Files.exists(root.resolve(".git")), "应在工作区内找到 .git：" + root);
    }

    @Test
    void 相对profile按工程根解析绝对路径按原样() {
        Path root = Paths.get("").toAbsolutePath().normalize();
        for (Path p = root; p != null; p = p.getParent()) {
            if (Files.exists(p.resolve(".git"))) {
                root = p;
                break;
            }
        }
        ConsoleProperties rel = new ConsoleProperties();
        rel.setProfile("onto/console/profiles/reference.profile.yaml");
        assertEquals(root.resolve("onto/console/profiles/reference.profile.yaml").normalize(), rel.resolvedProfilePath());

        ConsoleProperties abs = new ConsoleProperties();
        Path absPath = root.resolve("custom/my.profile.yaml").toAbsolutePath();
        abs.setProfile(absPath.toString());
        assertEquals(absPath.normalize(), abs.resolvedProfilePath());
    }

    @Test
    void 事实源目录默认工程根且可覆盖() {
        ConsoleProperties p = new ConsoleProperties();
        assertEquals(p.resolvedRepoRoot(), p.resolvedSourceRoot());
        p.setSourceRoot("onto/console/demo");
        assertTrue(p.resolvedSourceRoot().endsWith(Paths.get("onto", "console", "demo")));
    }
}
