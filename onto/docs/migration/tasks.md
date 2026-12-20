# 操作本体平台迁移任务清单（tasks）

> 回答「先做什么、如何验收」。依据 `proposal.md`（M1–M8 / A1–A11 / P0-1~P0-6）、`design.md`（§1–§12）、`S0-基线记录.md`、方案 §5 WBS（T0-1…T5-4，33.5 人日）。
> 排序原则：基线冻结 → 数据库 → 图运行层 → 服务重写 → 测试回归 → 服务化切换。
> 粒度：方案 WBS 中 >1 人日的 T2-1/T2-2/T3-1/T3-2/T3-3/T3-4/T3-5/T4-1/T4-2/T5-1 已拆为 ≤1 人日子任务（字母后缀）。
> 唯一根目录：`D:\My_play\业务本体mcp研究\onto\`（含中文，遵守 design §10/R5）；依赖包不入库。

## 状态约定

- **【已完成】**：本变更包已产出，保留编号以便追溯，不重复执行。
- **【待办】**：按依赖顺序执行；一次只取一个任务，声明编号后执行。

---

## S0 基线冻结（M1 / P0-1~P0-4）

### T0-1 冻结 172 项用例清单与金标准　P0【部分完成】
- 前置依赖：无
- 涉及文件/模块：`onto/docs/migration/baseline/`（已 35 组）、`onto/docs/migration/用例映射表.md`（待建）
- 具体工作内容：① 金标准 35 组（23 SPARQL + 12 服务层）已抓取并复现验证；② 补齐《172 项用例映射表》：ID / 服务 / 请求 / 期望状态码与响应子集 / 前置种子 / 对应旧测试文件行号，重点 Action_Control 112 项与 MCP 15 项；③ 接口契约（5 服务 13 端点 + MCP 6 工具 2 资源）落到 `design.md` §6。
- 完成标准：35 组金标准可重跑一致；172 项每项有唯一 ID 与可定位的旧测试出处；契约字段与 `svc-mcp-handshake.json` 一致。
- 验证方式：`python onto/scripts/capture_golden.py` 与 `capture_golden_services.py` 重跑比对；`grep -c '^| U' onto/docs/migration/用例映射表.md` = 172。
- 是否可并行：否（后续全部任务的验收基准）

### T0-2 冻结版本组合、目录规范与命名清单　P0【已完成 · 352bd7d】
- 前置依赖：无
- 涉及文件/模块：`onto/docs/migration/版本与命名清单.md`（待建）
- 具体工作内容：冻结 Temurin 17 / Spring Boot 3.3.x 末版 / Fuseki 5.6.0 / Ontop 5.1.0 / MariaDB Connector/J 3.x / WinSW / 容器镜像标签的具体版本与 SHA256；固化中文根路径 UTF-8 与引号规则、端口表（3030/8080/7301-7303/7311-7314/3306）；列出 §2.1 命名清单（工程/模块/jar/服务名/数据集/单库表/账号授权矩阵/配置键）。
- 完成标准：每个组件为确定版本而非区间，含校验和；命名清单覆盖 design §3/§5.3 全部条目；无遗留 `pmg-def`/`pmg-vkg` 作为目标名。
- 验证方式：清单逐项与 `design.md` §1/§5.3/§11 比对；`grep -rn 'pmg-def\|pmg-vkg' onto/docs/migration/版本与命名清单.md` 仅出现在「现网」列。
- 是否可并行：是（与 T0-1 并行）

### T0-3 建 onto-platform 多模块骨架　P0【已完成 · 4a80132】
- 前置依赖：T0-2
- 涉及文件/模块：`onto/platform/pom.xml` 及 8 个模块目录
- 具体工作内容：父 POM（artifact `onto-platform`，Spring Boot 3.3.x BOM、Jackson、HikariCP、JUnit 5）；建 common / context-discover / instances-query / action-control / ext-services / mcp-server / admin-cli / tests 八模块；统一 `-Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai`。
- 完成标准：`mvn -q -f onto/platform/pom.xml package` 成功；8 模块均可编译（空 main）。
- 验证方式：`mvn -q -f onto/platform/pom.xml clean package` 退出码 0。
- 是否可并行：否（T3-1 前置）

---

## S1 数据库（M3 / M4 / P0-5 / P0-6）

### T1-1 容器复用与单库 onto 建库授权　P0【已完成 · 8ac8f33】
- 前置依赖：T0-2
- 涉及文件/模块：`onto/db/schema/00-grants.sql`、`onto/conf/db.env.example`
- 具体工作内容：核对 `pmg-mysql` 镜像标签/数据卷/3306 发布（未发布按原镜像卷加 `-p 127.0.0.1:3306:3306` 重建）；建单库 `onto`；建 `onto_app`/`onto_ro`/`onto_gov_app`/`onto_audit_app` 四账号按 design §9.1 表级授权（禁 `ON onto.*`）；口令首次生成随机值注入环境变量，不写死。
- 完成标准：`SHOW GRANTS` 无 `ON onto.*`/`ALL`/DDL；`onto_ro` 查 `t_user_token` 返 1142；四账号可连。
- 验证方式：`docker exec -i pmg-mysql mariadb -N -B -e "SHOW GRANTS FOR 'onto_ro'@'%'" ...`；负向 `SELECT ... t_user_token` 期望 ERROR 1142。
- 是否可并行：否（T1-2/T1-4 前置）

### T1-2 DDL 合并为单库脚本并初始化　P0【已完成 · bbdfad0】
- 前置依赖：T1-1
- 涉及文件/模块：`onto/db/schema/01-business.sql`、`02-governance.sql`、`03-audit.sql`
- 具体工作内容：三份 DDL 按业务 6 表 → 治理 4 表 → 审计 3 表 + 触发器 + 过程 + 视图合并，统一 `USE onto`；跨库引用去库名（视图 `t_gate_config`、`CALL` 前缀）；经 `docker exec -i pmg-mysql mariadb` 导入（不经 JDBC 拆句）。
- 完成标准：13 表 + 1 视图 + 2 过程 + 2 触发器齐备；表数/列型与 design §5.1 一致。
- 验证方式：`docker exec -i pmg-mysql mariadb -N -B -e "SHOW TABLES" onto` 得 13 表 + 1 视图；`SHOW TRIGGERS`/`SHOW PROCEDURE STATUS` 各 2。
- 是否可并行：否

### T1-3 历史数据回灌与 C7/C8 自校验　P0【已完成 · d24165b】
- 前置依赖：T1-2
- 涉及文件/模块：`onto/db/seed/*.sql`、`onto/docs/migration/迁移记录.md`
- 具体工作内容：按 `seq` 升序、原 `created_at` 与 LONGTEXT 原文回灌历史；以旧 `t_audit_head.last_seq/last_hash` 作 onto 链头种子（不重算哈希）；动作日志延续；行数核对 + C8 哈希链自校验 + 抽样逐字段比对。
- 完成标准：行数与源库一致；C8 自校验通过；抽样历史行原文一致。
- 验证方式：`CALL onto.sp_audit_verify()`（或校验脚本）返回通过；抽样 `SELECT` 与源库逐字段 diff = 0。
- 是否可并行：否

### T1-4 Ontop 数据源配置与权限复核　P0【已完成 · 060adfa】
- 前置依赖：T1-1、T1-2
- 涉及文件/模块：`onto/conf/vkg.properties`、`onto/conf/vkg.obda`、`onto/runtime/ontop-5.1.0/jdbc/`
- 具体工作内容：`vkg.properties` 库名改 `onto`、`jdbc:mariadb://127.0.0.1:3306/onto?...`、账号改 `onto_ro`；`vkg.obda` 8 条源 SQL 无库前缀仅复核；装 MariaDB Connector/J 3.x 工程依赖与 runtime 驱动；扫描旧前缀残留（白名单限本体词表与现网说明）。
- 完成标准：Ontop 可用 `onto_ro` 查询；无旧库前缀残留；驱动类加载正常。
- 验证方式：`grep -rn 'pmg_gov\.\|pmg_audit\.' onto/conf/` 无命中；Ontop `/sparql` 探测返回成功（T2-2 联验）。
- 是否可并行：是（与 T1-3 并行）

---

## S2 图运行层（M5）

### T2-1a Fuseki 安装与 onto-def 数据集　P0【已完成 · 9946351】
- 前置依赖：T0-2
- 涉及文件/模块：`onto/runtime/fuseki-5.6.0/`、`onto/conf/onto-def.ttl`、`onto/data/fuseki-data/`
- 具体工作内容：解压 Fuseki 5.6.0（原样不改）；建 TDB2 数据集 `onto-def`；配置 `/onto-def/sparql`；UTF-8 与中文路径（`--loc` 加引号）；只绑 127.0.0.1。
- 完成标准：Fuseki `/$/ping` 与服务健康 200；数据集 `onto-def` 可见。
- 验证方式：`curl -s http://127.0.0.1:3030/$/ping` 返回 200；`curl -s http://127.0.0.1:3030/$/datasets` 含 `onto-def`。
- 是否可并行：是（与 T1 阶段并行）

### T2-1b 本体装载与三元组比对　P0【已完成 · 5ac31e9】
- 前置依赖：T2-1a
- 涉及文件/模块：`onto/conf/onto-def.ttl`（拷贝自 `ontology/pmg-ontology-v4.ttl`）
- 具体工作内容：装载本体（不修改词表与语义）；查询三元组数与 **1516** 基线比对；差异逐条书面解释（方案原载 1557 已作废）。
- 完成标准：三元组数 = 1516 或差异有书面解释；`/health` 200。
- 验证方式：`curl -s -H 'Accept: application/sparql-results+json' --data-urlencode 'query=SELECT (COUNT(*) AS ?c) WHERE {?s ?p ?o}' http://127.0.0.1:3030/onto-def/sparql` → 1516。
- 是否可并行：否

### T2-2a Ontop endpoint 安装与接库　P0【已完成 · 98c4aca】
- 前置依赖：T1-4
- 涉及文件/模块：`onto/runtime/ontop-5.1.0/`、`onto/conf/vkg.properties`
- 具体工作内容：解压 Ontop 5.1.0；启动 endpoint（:8080 `/sparql`）接 `onto`；驱动入 `jdbc\`；JDK 17 启动验证（R7 锁 5.1.0）；内存 512M–1G。
- 完成标准：Ontop 启动无异常；`/sparql` 可用；驱动加载正常。
- 验证方式：`curl -s --data-urlencode 'query=SELECT (COUNT(*) AS ?c) WHERE {?s a <http://example.org/pmg#Project>}' http://127.0.0.1:8080/sparql` 返回 51（S0 现网值）。
- 是否可并行：是（与 T2-1 并行）

### T2-2b Ontop 查询入口与驱动兜底　P0【已完成 · 98c4aca】
- 前置依赖：T2-2a
- 涉及文件/模块：`onto/conf/vkg.properties`、`onto/docs/migration/差分报告.md`
- 具体工作内容：验证 vkg 查询入口与 8 条源 SQL 映射；如 Connector/J 3.x 不被识别，连同实例退 Connector/J 9.x（`onto/runtime/ontop-5.1.0/jdbc/` 已备）；记录驱动选择。
- 完成标准：vkg 实例查询返回非空且行数合理；驱动选择书面记录。
- 验证方式：与设计 §1 S-6 兜底一致；查询返 200 非 500。
- 是否可并行：否

### T2-3 查询语料差分与推理策略　P0【已完成 · 176c026】
- 前置依赖：T2-1b、T2-2b
- 涉及文件/模块：`onto/scripts/diff_queries.py`（待建）、`onto/docs/migration/差分报告.md`
- 具体工作内容：def 七组 + vkg 查询 + 16 段 `sh:select` + `NOT EXISTS`/`SERVICE` 负向，逐字段比对 35 组金标准；先无推理，出现类型断言缺失则按物化 domain/range 闭包、RDFS 次选（书面记录）。
- 完成标准：差分 = 0 或每处差异有书面处置；`rewrite_not_exists` 保留；负向行为与现网一致。
- 验证方式：差分脚本输出 0 未解释差异；负向查询返回预期 502 而非 500。
- 是否可并行：否（S3 前置）

### T2-4 标签索引规格与命中率对比　P1【已完成 · 176c026】
- 前置依赖：T2-3
- 涉及文件/模块：`onto/platform/context-discover/`（LabelIndex 规格）、`onto/docs/migration/差分报告.md`
- 具体工作内容：定义标签索引规格（语料、打分、topN、响应形态）；新旧命中率对比，top-5 命中不降（旧分数基线 0.573/0.858 仅作参考、不沿用为判据）。
- 完成标准：规格书面成文；命中率对比报告归档；top-5 命中不低于现网。
- 验证方式：规格文档 + 命中率对比脚本输出。
- 是否可并行：是

---

## S3 服务重写（M6）

### T3-1a common：SPARQL 守卫与 HTTP 客户端　P0【已完成 · d9ea831】
- 前置依赖：T0-3
- 涉及文件/模块：`onto/platform/common/`
- 具体工作内容：SPARQL 守卫（单条/只读检查）；`SparqlHttpClient`（Fuseki/Ontop 两类端点）；统一错误码映射表（400/502/503/504，禁裸 500）；JSON 信封；UTF-8 stdio 基础。
- 完成标准：公共库单测覆盖三类上游异常映射；无裸 500。
- 验证方式：`mvn -q -f onto/platform/pom.xml test -pl common` 全绿。
- 是否可并行：否（全部服务前置）

### T3-1b common：JDBC/身份与错误映射单测　P0【已完成 · d9ea831】
- 前置依赖：T3-1a
- 涉及文件/模块：`onto/platform/common/`（JDBC 身份层、错误码表补全）
- 具体工作内容：JDBC 数据源（HikariCP）、令牌/JTI 身份解析、SQL 异常映射（1062/1142/45000）；错误码映射表单测补齐。
- 完成标准：单测覆盖 1062/1142/1644 三类；身份解析与现网点集一致。
- 验证方式：`mvn -q -f onto/platform/pom.xml test -pl common` 全绿且覆盖三类 SQL 异常。
- 是否可并行：否

### T3-2a context-discover 骨架与端点　P0【已完成 · 24a74c6】
- 前置依赖：T3-1a、T2-1b
- 涉及文件/模块：`onto/platform/context-discover/`
- 具体工作内容：`/health`、`/context`（`{sparql}` 入参）端点；接 Fuseki `CD_DEF`；响应字段 `{rowCount,bindings,elapsedMs}`。
- 完成标准：`/health` 200；`/context` 用金标准查询返回与 `svc-t1-context` 字段集一致。
- 验证方式：`curl -s http://127.0.0.1:7301/health`；`curl -s -H 'Content-Type: application/json' -d '{"sparql":...}' .../context` 与金标准 diff。
- 是否可并行：是（T3-1 完成后）

### T3-2b context-discover 校验/错误映射与 LabelIndex　P0【已完成 · 24a74c6】
- 前置依赖：T3-2a
- 涉及文件/模块：`onto/platform/context-discover/`（守卫、LabelIndex）
- 具体工作内容：`query_invalid` 400 / 503 / 504 映射；标签相似度索引（token 重叠 + 编辑距离 top-N），分数基线不沿用旧值。
- 完成标准：错误码逐条命中；标签查询响应形态与现网一致。
- 验证方式：故障注入单测 + 标签查询响应级对比（T4-1a）。
- 是否可并行：否

### T3-3a instances-query 骨架与令牌准入　P0【已完成 · 324ebf1】
- 前置依赖：T3-1b、T2-2b、T1-3
- 涉及文件/模块：`onto/platform/instances-query/`
- 具体工作内容：`/health`、`/instances`（`{sparql,operatorId,tokenJti}`）；令牌解析 + A-14 角色准入；接 Ontop `IQ_VKG` 与治理表。
- 完成标准：`/health` 200；越权 token 返 403；合法 token 放行。
- 验证方式：`curl .../health`；用 `t_user_token` 样例 token 做正负向请求。
- 是否可并行：是（T3-2 完成后）

### T3-3b instances-query 改写/限额与审计　P0【已完成 · 324ebf1】
- 前置依赖：T3-3a
- 涉及文件/模块：`onto/platform/instances-query/`（rewrite_not_exists、sp_audit_append 调用）
- 具体工作内容：`rewrite_not_exists` 改写（负向返 502）；查询限额；事前 register / 结果 result 经 `onto_audit_app` 调 `sp_audit_append` 写链。
- 完成标准：`NOT EXISTS` 负向返 502 非 500；审计链追加成功且 C8 自校验通过。
- 验证方式：负向查询断言 502；审计行数 +1 且链校验通过。
- 是否可并行：否

### T3-3c instances-query 响应级对比　P0【已完成 · 324ebf1】
- 前置依赖：T3-3b
- 涉及文件/模块：`onto/platform/instances-query/`（对比测试）
- 具体工作内容：用 `svc-t2-instances` 金标准逐字段比对状态码/错误码/行序（按集合语义）。
- 完成标准：与金标准无未解释差异。
- 验证方式：对比脚本 diff = 0。
- 是否可并行：否

### T3-4a action-control 骨架与规格加载（G1）　P0【已完成 · b01e762】
- 前置依赖：T3-1b、T2-1b、T2-2b、T1-3
- 涉及文件/模块：`onto/platform/action-control/`（spec 加载）
- 具体工作内容：13 动作规格从本体/配置加载（G1）；`/health`、`/pmg/kinetic/v1/actions` 能力目录。
- 完成标准：`/health` 200 且 `actions` = 13；能力目录与 `svc-t3-actions` 一致。
- 验证方式：`curl .../health`；`/actions` 与金标准 diff。
- 是否可并行：否（关键路径）

### T3-4b action-control G2 ODRL 判权　P0【已完成 · b01e762】
- 前置依赖：T3-4a
- 涉及文件/模块：`onto/platform/action-control/`（gate 判权）
- 具体工作内容：G2 令牌角色（本体映射）+ ODRL 授权域判定；越权返回约定错误码。
- 完成标准：角色映射与现网一致；越权用例逐条命中。
- 验证方式： JUnit 判权用例（用 T0-1 映射表）。
- 是否可并行：否

### T3-4c action-control G3 ShaclGate　P0【已完成 · b01e762】
- 前置依赖：T3-4b
- 涉及文件/模块：`onto/platform/action-control/`（自研 ShaclGate）
- 具体工作内容：原样移植 4 类形状判据；`failures[]` 拒绝理由逐字段一致（不用 jena-shacl）。
- 完成标准：形状判据与现网 16 段 `sh:select` 等价；`failures[]` 字段一致。
- 验证方式：形状负向用例 + `svc-t3` 金标准相关段比对。
- 是否可并行：否

### T3-4d action-control 13 动作与 binding 转发　P0【已完成 · b01e762】
- 前置依赖：T3-4c
- 涉及文件/模块：`onto/platform/action-control/`、`onto/conf/binding.json`
- 具体工作内容：13 动作执行路径；按 `binding.json` 转发到 ext-services（7311–7314）；路径参数内部序号口径。
- 完成标准：动作转发到正确桩端口；请求参数与现网一致。
- 验证方式：动作调外部桩后 `t_ext_fact` 有 upsert；桩访问日志核对。
- 是否可并行：否

### T3-4e action-control 卡片状态机/授权码/日志　P0【已完成 · b01e762】
- 前置依赖：T3-4d
- 涉及文件/模块：`onto/platform/action-control/`（卡片/授权码/动作日志）
- 具体工作内容：卡片状态机（open/consumed/cancelled/expired，TTL 900）；`UNIQUE(card_id,event_type)` 1062 幂等；授权码；`t_action_log` 落库；`/cards`、`/cards/{id}`、`/authcodes` 等端点。
- 完成标准：状态机迁移合法；并发双击仅一方成功（1062）；审计落库成功。
- 验证方式：写端点契约测试（不比 UUID/时间戳精确值，验状态/字段集/幂等）。
- 是否可并行：否

### T3-4f action-control 响应级对比与收尾　P0【已完成 · b01e762】
- 前置依赖：T3-4e
- 涉及文件/模块：`onto/platform/action-control/`（对比测试）
- 具体工作内容：读端点与 `svc-t3-health`/`svc-t3-actions`/`svc-t3-cards-open` 逐字段比对；写端点验契约与不变量。
- 完成标准：读端点无未解释差异；写端点契约与不变量全通过。
- 验证方式：对比脚本 + 契约测试全绿。
- 是否可并行：否

### T3-5a ext-services 四端口框架　P0【已完成 · 5a59a0e】
- 前置依赖：T3-1b、T1-3
- 涉及文件/模块：`onto/platform/ext-services/`
- 具体工作内容：单进程四端口（7311–7314）对应 contract/first/acceptance/final；`GET /facts/{project_id}` 路由。
- 完成标准：四端口均起；`/facts/8` 四域返回与 `svc-ext-*` 字段集一致。
- 验证方式：`for p in 7311 7312 7313 7314; do curl .../facts/8; done`。
- 是否可并行：是（T3-1 完成后）

### T3-5b ext-services upsert/幂等/回执　P0【已完成 · 5a59a0e】
- 前置依赖：T3-5a
- 涉及文件/模块：`onto/platform/ext-services/`（t_ext_fact 访问）
- 具体工作内容：`t_ext_fact` upsert（幂等键 1062）；权威回执字段；中文 UTF-8。
- 完成标准：重复 upsert 幂等；回执 `authoritative` 字段与金标准一致。
- 验证方式：重复请求结果一致；与 `svc-ext-*` diff。
- 是否可并行：否

### T3-6 mcp-server（stdio 6 工具 2 资源）　P0【已完成 · ef84181】
- 前置依赖：T3-1a
- 涉及文件/模块：`onto/platform/mcp-server/`
- 具体工作内容：换行分隔 JSON-RPC 2.0；`System.in/out` 字节流 + 显式 UTF-8（日志走 stderr）；`pmg_context`/`pmg_instances`/`pmg_act`/`pmg_cards(op=list|view)`/`pmg_card_submit`/`pmg_card_cancel` 六工具；`pmg://queries/actions`、`pmg://queries/action-fields` 两资源；错误 `-32601`/`-32602`、业务拒绝 `isError=true`；经 HTTP 调业务服务（保持进程边界）。
- 完成标准：握手 `initialize`→`tools/list`→`resources/list` 与 `svc-mcp-handshake.json` 逐字段一致（6 工具 2 资源）；stdio 无 GBK 乱码。
- 验证方式：复用 `capture_golden_services.py` 的 MCP 握手探针，比对工具/资源清单。
- 是否可并行：是（T3-1 完成后）

### T3-7 admin-cli　P1【已完成 · 5103de6】
- 前置依赖：T3-1b
- 涉及文件/模块：`onto/platform/admin-cli/`
- 具体工作内容：本体装载、健康检查、重载、造数 CLI 子命令（替代 demo/probe/ETL 的一次性操作）。
- 完成标准：各子命令可执行且返回 0；中文路径无乱码。
- 验证方式：逐个 CLI 子命令冒烟。
- 是否可并行：是

### T3-8 fat jar 产出与拷贝　P0【已完成 · ec188c9】
- 前置依赖：T3-2b、T3-3c、T3-4f、T3-5b、T3-6、T3-7
- 涉及文件/模块：`onto/platform/*/target/*.jar` → `onto/app/`
- 具体工作内容：6 个可执行 fat jar 打包并拷入 `onto/app/`（context-discover/instances-query/action-control/ext-services/mcp-server/admin-cli）；`-Dfile.encoding=UTF-8` 启动参数固化；运行期不访问 `platform/`。
- 完成标准：`onto/app/` 下 6 个 jar 可 `java -jar` 启动；各 `/health` 200。
- 验证方式：`ls onto/app/*.jar | wc -l` = 6；逐个启动 + `/health`。
- 是否可并行：否

---

## S4 测试回归（M7）

### T4-1a JUnit 迁移：Context_Discover 6 项　P0【已完成 · a528d8f】
- 前置依赖：T3-2b、T3-8
- 涉及文件/模块：`onto/platform/tests/`（套件按服务分包）
- 具体工作内容：6 项 1:1 迁为 JUnit 5，连真实 Fuseki:3030；报告输出 health 指纹。
- 完成标准：6/6 通过；报告含真实端点指纹（非桩）。
- 验证方式：`mvn -q -f onto/platform/pom.xml test -pl tests -Dtest=ContextDiscoverTest`。
- 是否可并行：是（六套件并行）

### T4-1b JUnit 迁移：Instances_Query 服务 7 项　P0【已完成 · a528d8f】
- 前置依赖：T3-3c、T3-8
- 涉及文件/模块：`onto/platform/tests/`
- 具体工作内容：7 项迁 JUnit 5，连 Ontop:8080 与 onto。
- 完成标准：7/7 通过；报告含 health 指纹。
- 验证方式：`mvn -q ... -Dtest=InstancesQueryServiceTest`。
- 是否可并行：是

### T4-1c JUnit 迁移：Instances_Query PoC 15 项　P0【已完成 · a528d8f】
- 前置依赖：T3-3c、T3-8
- 涉及文件/模块：`onto/platform/tests/`
- 具体工作内容：15 项 PoC 用例迁 JUnit 5。
- 完成标准：15/15 通过。
- 验证方式：`mvn -q ... -Dtest=InstancesQueryPoCTest`。
- 是否可并行：是

### T4-1d JUnit 迁移：Ext_Services 17 项　P0【已完成 · 7a7c0a8】
- 前置依赖：T3-5b、T3-8
- 涉及文件/模块：`onto/platform/tests/`
- 具体工作内容：17 项迁 JUnit 5，连四桩端口真实实例。
- 完成标准：17/17 通过。
- 验证方式：`mvn -q ... -Dtest=ExtServicesTest`。
- 是否可并行：是

### T4-1e JUnit 迁移：Action_Control 112 项　P0【已完成 · a897c37】
- 前置依赖：T3-4f、T3-8
- 涉及文件/模块：`onto/platform/tests/`
- 具体工作内容：112 项 1:1 迁 JUnit 5（G1/G2/G3/13 动作/卡片/日志/错误码）；写端点按契约与不变量断言。
- 完成标准：112/112 通过；无逐字段比对 UUID/时间戳。
- 验证方式：`mvn -q ... -Dtest=ActionControlTest`。
- 是否可并行：是（重点任务，必要时再分子集）

### T4-1f JUnit 迁移：MCP_Server 15 项　P0【已完成 · 8939825】
- 前置依赖：T3-6、T3-8
- 涉及文件/模块：`onto/platform/tests/`
- 具体工作内容：15 项迁 JUnit 5，stdio 驱动，连真实业务服务。
- 完成标准：15/15 通过；握手清单 6 工具 2 资源。
- 验证方式：`mvn -q ... -Dtest=McpServerTest`。
- 是否可并行：是

### T4-2a 差分回归：查询层　P0【已完成 · f9ab341】
- 前置依赖：T2-3、T4-1a、T4-1b
- 涉及文件/模块：`onto/scripts/diff_queries.py`、`onto/docs/migration/差分报告.md`
- 具体工作内容：def 七组/vkg/16 段 `sh:select` 逐字段比对金标准（状态码/错误码/行序按集合语义）。
- 完成标准：0 未解释差异；报告归档。
- 验证方式：差分脚本输出 + `diff` 报告。
- 是否可并行：是（与 T4-2b 并行）

### T4-2b 差分回归：服务层　P0【已完成 · 8e7e66e】
- 前置依赖：T4-1a~f、T3-8
- 涉及文件/模块：`onto/scripts/diff_services.py`、`onto/docs/migration/差分报告.md`
- 具体工作内容：12 组服务层只读金标准逐字段比对；写端点比对契约与不变量。
- 完成标准：只读 12/12 一致；写端点契约全通过。
- 验证方式：差分脚本 diff = 0 + 契约测试全绿。
- 是否可并行：是

### T4-3 故障注入　P0【已完成 · c87dd74】
- 前置依赖：T4-1a~f
- 涉及文件/模块：`onto/platform/tests/`（故障矩阵）
- 具体工作内容：停 Fuseki/Ontop/容器 → 503；模拟超时 → 504；不支持构造 → 502；并发双击 → 1062 仅一方成功；审计表直接改 → 45000；`sp_audit_anchor` 不授应用账号。
- 完成标准：故障矩阵逐条命中约定错误码，无裸 500；并发仅一方成功。
- 验证方式：`mvn -q ... -Dtest=FaultInjectionTest` + 手工停服务验证。
- 是否可并行：否

### T4-4 E2E 与 MCP 宿主联调　P0【已完成 · 4dfc2c7】
- 前置依赖：T4-1a~f
- 涉及文件/模块：`onto/platform/tests/`（E2E）、`onto/docs/migration/E2E报告.md`
- 具体工作内容：商机→签约→首付→验收→尾款全链；宿主以 `java -jar` 启动 mcp-server 走 stdio；报告含端点指纹。
- 完成标准：全链状态码正确；宿主侧 6 工具 2 资源可用且无改动。
- 验证方式：E2E 测试全绿 + 宿主探针握手成功。
- 是否可并行：否

---

## S5 服务化与切换（M8）

### T5-1a WinSW 服务定义　P1【已完成 · e45689c（定义/中文路径实测通过；管理员会话 install 状态验证待补）】
- 前置依赖：T4-1a~f（接口冻结）
- 涉及文件/模块：`onto/app/*.xml`（WinSW 定义）、`onto/docs/migration/服务清单.md`
- 具体工作内容：6 个常驻服务（MariaDB 容器、Fuseki、Ontop、三业务服务、Ext_Services 按口径）WinSW 定义；UTF-8 with BOM、路径双引号；日志与重启策略。
- 完成标准：6 个服务定义文件齐备、无中文路径失败。
- 验证方式：逐个 `winsw status` 输出已安装且路径正确。
- 是否可并行：是（与 T5-1b 并行）

### T5-1b 启动顺序与依赖链验证　P1【已完成 · f7b480b（Console 回退模式实测通过；WinSW 服务模式待管理员安装后复验）】
- 前置依赖：T5-1a
- 涉及文件/模块：`onto/scripts/start-all.ps1`
- 具体工作内容：实现依赖链 `容器就绪 → Fuseki → Ontop → Ext_Services → Action_Control → Instances_Query → Context_Discover`；MCP 由宿主按需启动；失败即停并告警。
- 完成标准：按序启动全链 `/health` 200；逆序停不残留。
- 验证方式：从停机状态执行 `start-all.ps1`，逐个 `/health` 200。
- 是否可并行：否

### T5-2 PowerShell 脚本集　P1【已完成 · c352a6c（Console 回退模式实测；WinSW 服务模式待管理员安装后复验）】
- 前置依赖：T5-1b
- 涉及文件/模块：`onto/scripts/stop-all.ps1`、`healthcheck.ps1`、`backup.ps1`、`reload.ps1`
- 具体工作内容：起停、健康检查聚合、备份（`mariadb-dump onto` + TDB2 目录）、本体重载；UTF-8 with BOM、路径双引号。
- 完成标准：各脚本可执行；备份产物落于 `onto/backup/`；恢复演练一次成功。
- 验证方式：逐个脚本冒烟 + 备份文件存在且可恢复。
- 是否可并行：否

### T5-3 手册文档　P1【已完成 · 9a2a510（三份手册；design §5.3/§8 覆盖；旧启动命令零残留）】
- 前置依赖：T5-1a
- 涉及文件/模块：`onto/docs/部署手册.md`、`运行手册.md`、`MCP宿主配置说明.md`
- 具体工作内容：部署、运行、MCP 宿主配置（启动命令改 `java -Dfile.encoding=UTF-8 -jar ...`）；错误码与回退口径。
- 完成标准：手册覆盖 design §5.3 配置键映射与 §8 错误码；无旧启动命令残留。
- 验证方式：文档评审；`grep -rn 'python graphdb/mcp_server.py' onto/docs/` 无命中。
- 是否可并行：是

### T5-4 切换与回退演练　P1【已完成 · a253f18（切换 170s；回退 264s ≤30min；数据不丢；演练记录与归档 drill-20261220-011341）】
- 前置依赖：T5-1b、T5-2、T5-3
- 涉及文件/模块：`onto/docs/migration/演练记录.md`、`onto/backup/rollback/`
- 具体工作内容：保留旧栈只读窗口；按 `seq` 升序原文回灌；切换演练与回退演练各一次；30 分钟内切回旧栈且数据不丢。
- 完成标准：切换成功；回退 ≤30 分钟；数据不丢；演练记录归档（A10/A11）。
- 验证方式：演练计时 + 数据行数/哈希比对 + 记录文件归档。
- 是否可并行：否（最终门禁）

### T5-5 通用能力层命名统一（变更 N1）　P1【已完成（2026-12-20；模块/服务/工具/路径统一 onto；116/116 全绿；diff 12/12；7/7 UP）】
- 前置依赖：T5-4
- 涉及文件/模块：`onto/platform/`（8 模块改名）、`onto/scripts/`、`onto/app/*.xml`、`onto/conf/queries/`、`onto/docs/migration/baseline/svc-*.json`、三份手册、`design.md`、`版本与命名清单.md`、技能与宿主配置
- 具体工作内容：程序侧统一 `onto` 命名空间与 4 个能力词根（context/instances/actions/cards）；工具 `onto_context/onto_instances/onto_actions/onto_card_view/onto_card_submit/onto_card_cancel`；资源 `onto://queries/*`；路径 `/onto/*`（去 `v1`）；模块/jar/WinSW 服务与日志目录改名；连接器只保留业务域词；数据库表名不变
- 完成标准：全量程序与现行文档无旧名残留（历史记录除外）；构建/启动/差分/测试全部通过；宿主与技能同步新契约
- 验证方式：`mvn clean package`、`healthcheck.ps1` 7/7、`diff_services.py` 12/12、`mvn test` 116/116、MCP 初始化工具清单、`smoke.py` 7/7；记录见 `变更-N1-通用能力命名统一.md`
- 是否可并行：否

### T5-6 数据库迁至阿里云远端 MySQL（变更 N2）　P1【已完成（2026-12-20；远端 MySQL 5.7.44 建库/授权/13 触发器；13 表逐表摘要一致；7/7 UP；diff 12/12；smoke 7/7；备份/恢复冒烟通过；mvn test 116/116 走 onto_test）】
- 前置依赖：T5-5
- 涉及文件/模块：`onto/conf/*`（db.env/db.admin.env 不入库、db.test.env、vkg.properties、db.env.example）、`onto/platform/onto-common/.../DbConfig.java`、`onto-admin`（DbAdmin：db-ping/db-run/db-provision-test）、`onto-actions/onto-connectors/onto-instances`（连接池与去库前缀）、`onto/db/schema/*`（01~03 参数化/去 USE、04-check-triggers.sql）、`onto/scripts/*`（onto-services/start-all/stop-all/healthcheck/install-services/backup/apply_grants/render_vkg_properties）、`onto/platform/onto-tests`（T、OntoActionsTest、OntoInstancesPoCTest 等）与 `pom.xml` surefire、`onto/docs/*`、`版本与命名清单.md`、`design.md`
- 具体工作内容：业务库由本地容器 `pmg-mysql`（MariaDB 11.8）迁至阿里云 `47.92.224.221:33067`（MySQL 5.7.44，单库 `onto`）；实现连接池化、会话 UTC 对齐、TLS（sslMode=trust）、CHECK 触发器补偿（1644）、去容器化运维脚本与测试库 `onto_test` 隔离；迁移 13 表数据并对齐自增。
- 完成标准：远端库 13 表+1 视图+2 过程+13 触发器；四账号表级授权矩阵通过；数据逐表行数/摘要一致；全链 7/7 UP、diff 12/12、smoke 7/7、备份恢复冒烟通过；`mvn test` 116/116（仅连 `onto_test`）；本地 `pmg-mysql` 不再为运行依赖（由用户关闭）。
- 验证方式：`mvn clean package`；`apply_grants.py verify`；`onto-admin db-run --file db/seed/04-verify.sql`（bad_rowhash=0、chain_broken=0、head_match=1）；`healthcheck.ps1` 7/7；`diff_services.py` 12/12；`backup.ps1` 备份+恢复；`mvn test` 116/116；记录见 `变更-N2-数据库迁至阿里云.md`
- 是否可并行：否

---

## 需求覆盖映射（任务并集 ⊇ 需求）

| 需求 | 对应任务 | 验收 |
|---|---|---|
| M1 冻结基线 | T0-1、T0-2（P0-1~P0-4） | A1 前置、差分基线 |
| M2 Maven 骨架 | T0-3 | A1 |
| M3 单库 onto + 授权 | T1-1、T1-2、T1-4（P0-6） | A2、A3 |
| M4 历史审计链延续 | T1-3（P0-5） | A9 |
| M5 图运行层 | T2-1a、T2-1b、T2-2a、T2-2b、T2-3、T2-4 | A4、A5 |
| M6 全 Java 服务 | T3-1a~T3-8 | A1、A6 |
| M7 172 项 JUnit + 差分 | T4-1a~T4-4 | A7、A8 |
| M8 服务化与切换 | T5-1a~T5-4 | A10、A11 |
| N1 通用能力命名统一 | T5-5 | 工具/服务/路径/基线/测试一致 |
| N2 数据库迁至阿里云 | T5-6 | 远端建库授权/数据一致/7-7 UP/diff 12-12/备份恢复/116 测试 |

## 关键路径

`T0-2 → T0-3 → T3-1a → T3-1b → T3-4a~T3-4f → T4-1e → T5-1b → T5-2 → T5-4`

## 并行建议（2 开发 + 0.5 测试/运维）

- 开发 A（底座/查询）：T0-2、T0-3、T1-1~T1-4、T2-1a/b、T2-2a/b、T3-1a/b、T3-2a/b、T3-7、T4-2a、T5-1
- 开发 B（应用）：T2-3、T3-3a~c、T3-4a~f、T3-5a/b、T3-6、T5-3
- 测试/运维：T0-1、T4-1a~f、T4-2b、T4-3、T4-4、T5-2、T5-4 核验

> 门禁：tasks.md 经确认后进入 Phase 6 生成 project_rules.md，随后做五文档一致性检查。未确认前不改代码。
