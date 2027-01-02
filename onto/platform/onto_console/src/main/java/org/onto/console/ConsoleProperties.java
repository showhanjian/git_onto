package org.onto.console;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 运行期配置项（设计 §8.3）。默认值见 application.yml；可由同名环境变量覆盖：
 * CONSOLE_PROFILE / CONSOLE_PORT / CONSOLE_REPO_ROOT / CONSOLE_SOURCE_ROOT /
 * CONSOLE_RELOAD_ON_CHANGE / CONSOLE_EDIT_COMMIT / CONSOLE_TIMEOUT_MS / CONSOLE_GRAPH_LIMIT。
 *
 * <p>控制台不持有也不接受任何 SPARQL 端点或数据库连接配置。</p>
 */
@ConfigurationProperties(prefix = "console")
public class ConsoleProperties {

    /** 当前 Profile 路径；相对路径按工程根解析。 */
    private String profile = "onto/console/profiles/reference.profile.yaml";

    /** Git 工作区根；留空时自动探测（向上查找 .git）。 */
    private String repoRoot = "";

    /** 事实源相对目录；留空时取工程根。 */
    private String sourceRoot = "";

    /** 监听 TTL 文件变更并自动重载内存仓。 */
    private boolean reloadOnChange = false;

    /** 保存后是否自动 git add + commit（缺省取 Profile 的 edit.commit）。 */
    private boolean editCommit = false;

    /** 查询超时（毫秒）。 */
    private long timeoutMs = 10_000L;

    /** 图层 1 节点上限（可被 Profile 的 graph.budget.nodes 覆盖）。 */
    private int graphLimit = 80;

    public String getProfile() {
        return profile;
    }

    public void setProfile(String profile) {
        this.profile = profile;
    }

    public String getRepoRoot() {
        return repoRoot;
    }

    public void setRepoRoot(String repoRoot) {
        this.repoRoot = repoRoot;
    }

    public String getSourceRoot() {
        return sourceRoot;
    }

    public void setSourceRoot(String sourceRoot) {
        this.sourceRoot = sourceRoot;
    }

    public boolean isReloadOnChange() {
        return reloadOnChange;
    }

    public void setReloadOnChange(boolean reloadOnChange) {
        this.reloadOnChange = reloadOnChange;
    }

    public boolean isEditCommit() {
        return editCommit;
    }

    public void setEditCommit(boolean editCommit) {
        this.editCommit = editCommit;
    }

    public long getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(long timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public int getGraphLimit() {
        return graphLimit;
    }

    public void setGraphLimit(int graphLimit) {
        this.graphLimit = graphLimit;
    }

    /** 工程根：显式配置优先；否则自工作目录向上查找 .git，找不到则回退工作目录。 */
    public Path resolvedRepoRoot() {
        if (repoRoot != null && !repoRoot.isBlank()) {
            return Paths.get(repoRoot).toAbsolutePath().normalize();
        }
        Path dir = Paths.get("").toAbsolutePath().normalize();
        for (Path p = dir; p != null; p = p.getParent()) {
            if (Files.exists(p.resolve(".git"))) {
                return p;
            }
        }
        return dir;
    }

    /** Profile 绝对路径：绝对路径原样使用，相对路径按工程根解析。 */
    public Path resolvedProfilePath() {
        Path p = Paths.get(profile);
        return (p.isAbsolute() ? p : resolvedRepoRoot().resolve(p)).normalize();
    }

    /** 事实源目录：默认工程根。 */
    public Path resolvedSourceRoot() {
        if (sourceRoot != null && !sourceRoot.isBlank()) {
            return Paths.get(sourceRoot).toAbsolutePath().normalize();
        }
        return resolvedRepoRoot();
    }
}
