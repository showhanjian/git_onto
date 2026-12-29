# 操作本体平台（onto）

面向业务操作的操作本体平台：以本体定义驱动业务系统的“读（语义供给 / 实例查询）”与“写（动作控制 / 外部回执）”，
事实数据仍留在业务库，本体侧不落库。

当前工程口径为 **P0–P4 Spring Boot 改造后版本**：5 个常驻服务（WinSW）+ 1 个按需 MCP stdio 服务，定义库 Fuseki TDB2，
虚拟知识图（VKG）由内嵌 `ontop-rdf4j 5.5.0` 只读投影业务库提供。

## 目录结构

| 路径 | 内容 |
|---|---|
| `onto/conf/` | 本体 TTL（`pmg-ontology-v4.ttl`）、OBDA 映射（`vkg.obda`）、连接绑定（`binding.json`）、查询集；`db.env.example` 为本地配置模板 |
| `onto/db/` | 建表、授权、种子与自校验 SQL（`schema/`、`seed/`），含 MySQL 5.7 兼容触发器 |
| `onto/platform/` | Maven 多模块源码：`onto_common` / `onto_context` / `onto_instances` / `onto_actions` / `onto_connectors` / `onto_mcp` / `onto_admin` / `onto_tests` |
| `onto/scripts/` | 构建与运维脚本：`bootstrap.ps1`（依赖下载 + 编译落盘）、`start-all.ps1` / `stop-all.ps1`、`healthcheck.ps1`、`reload.ps1`、`backup.ps1`、`install-services.ps1`、`apply_grants.py`、查询/服务差分 `diff_queries.py` / `diff_services.py` |
| `onto/app/` | 5 份 WinSW 服务定义 XML 与 `onto_mcp.jar.sha256`（二进制由 `bootstrap.ps1` 生成，不入库） |
| `onto/tests/` | 查询差分用例（`.rq`）、金标准基线、外部回执夹具 |
| `onto/docs/` | 设计与方案文档，当前口径见 **总体方案 v2** 与 **详细设计 v2** |
| `.workbuddy/memory/` | 工程工作日志（按日追加） |

## 文档导航

- 总体方案（当前）：`onto/docs/操作本体·总体方案-v2.html`
- 详细设计（当前）：`onto/docs/操作本体·详细设计-v2.html`
- 历史版本：`操作本体·总体方案.html`、`操作本体·详细设计.html`（v1）、`操作本体·SpringBoot改造优化方案.html`
- 建模示例：`onto/docs/贷前尽调报告·业务本体建模方案.html`

## 在新机器上恢复可运行环境

1. 准备 JDK 17、Maven 3.9+、Python 3、PowerShell 5.1+。
2. `onto\conf\db.env.example` 复制为 `db.env`，填写数据库连接与口令（`db.env` 不入库）。
3. 运行 `powershell -ExecutionPolicy Bypass -File onto\scripts\bootstrap.ps1`：下载 Fuseki 5.3.0 与 WinSW、编译 7 个 jar 至 `onto/app/`、初始化配置。
4. 数据库初始化：`python onto\scripts\apply_grants.py accounts` / `tables` / `verify`，按 `onto\db\` 建表并导入种子，然后 `render_vkg_properties.py`。
5. 管理员执行 `onto\scripts\install-services.ps1`，随后 `start-all.ps1`。
6. 装载本体：`java -jar onto\app\onto_admin.jar load --file onto\conf\pmg-ontology-v4.ttl --dataset onto_def`。
7. 自检：`onto\scripts\healthcheck.ps1`；回归：`diff_queries.py`、`diff_services.py`。

## 不入库内容（由 `.gitignore` 排除，均已本地清理）

- 构建产物：`onto/platform/*/target/`、`onto/app/*.jar`、`onto/app/*.exe`
- 第三方运行时：`onto/runtime/`（`bootstrap.ps1` 按 SHA-256 重新下载）
- 运行期数据：`onto/data/fuseki-data/`（TDB2 定义库，可由本体 TTL 重建）、`onto/data/logs/`
- 打包与缓存：`onto/dist/`、`onto/.cache/`、`onto/backup/`
- 本地口令与个性化配置：`onto/conf/db.env`、`db.admin.env`、`vkg.properties.local`
- 编辑器 / 工具目录：`.vscode/`、`.github/modernize/`、`.workbuddy/tmp/`、`onto/.tmp/`

仓库只包含源码、配置模板、SQL、脚本、测试资产与文档，克隆体积约 3 MB。
