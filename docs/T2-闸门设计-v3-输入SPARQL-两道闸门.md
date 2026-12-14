# T2 闸门设计 v3（精简版）：输入 SPARQL，两道闸门

- 状态：**已实测**（GraphDB 10.8.0 + MariaDB 11.8，49 条项目实例，15 个用例全通过）
- 取代：`T2-闸门设计-v2-角色准入与事前登记.md`、`T2-闸门设计-可授权与可追责-v1.md`（均保留作历史，v1 审计链已归档 `graphdb/t2/audit-v1-export.sql`）
- 代码：`graphdb/t2/`
- 口径：**输入为单条 SPARQL**（`Instances_Query(sparql)`，签名不变）；运行期**两道闸门**——① 角色准入、② 事前登记与结果留痕
- 边界：**不限制范围、只保证可追责**。role-A / role-B 可读全部 35 属性与 49 个项目，任何查询均留痕

---

## 1 相比前两版删了什么

| 前版 | v3 | 原因 |
|---|---|---|
| 模板库 + 槽位声明 + 谓词白名单 | **删除**（`templates.json` 降为示例查询集） | 维护四套资产换取"可限制"，试点只有 2 角色 / 49 项目，不划算 |
| 属性组 G1–G7 + 角色-模板 ACL | **删除** | A/B 权限相同，列级授权无差异可分 |
| 行级范围注入（`VALUES`）默认开启 | **搁置**：`scope_mode=off`；打开即 403 `scope_unsupported` | 自由 SPARQL 无已知变量名，注入无从谈起 |
| 事件名 `attempt` | `register` | 语义从"尝试"变为"登记" |
| 运行期 AST 三道闸门 | **两道**：角色准入 + 登记留痕 | 可执行性运行期判不了（合法查询仍 500） |

保留且不可删的三样：**服务端解析角色**、**业务只读账号**、**只追加 + 哈希链**。

---

## 2 链路

| 步 | 动作 | 失败处理 |
|---|---|---|
| 1 | 令牌 → 用户/角色（`t_user_token`） | 401，register + result 各一条 |
| 2 | **写 `register` 事件**，生成 `reg_no` | 写不进则不执行（fail-closed） |
| 3 | 角色准入：角色 ∈ 本体 **A-14「SPARQL 查询」的 `odrl:permission`** | 403 `no_permission` |
| 4 | 形态前置：单条、仅 `SELECT`、无 `LIMIT` 补 200 | 400 `query_not_select` / `query_not_single` / `query_empty` |
| 5 | 范围开关（默认 off；on 即拒绝） | 403 `scope_unsupported:free_sparql` |
| 6 | 执行查询（GraphDB Ontop 仓库 `pmg-vkg`） | 502 `rewrite_unavailable` / 504 `timeout` / 503 `dependency_unavailable`，结果仍留痕 |
| 7 | 写 `result`（行数 + 结果摘要 `sha256`） | 日志写失败即报错，不静默成功 |

**登记在准入之前**。出纳、伪造令牌、写语句这些被拒的请求也有登记行——这是"事前"的实际含义：先记录，再判断。

---

## 3 角色准入（判据在本体，不在代码）

可查角色 = 本体 `pm:A-14`（SPARQL 查询）的 `odrl:permission` 集合，服务启动后从定义库读并缓存：

| 角色 | 本体标签 | A-14 许可 | 可查实例 |
|---|---|---|---|
| `role-A` | 项目负责人 | ✓ | ✓ |
| `role-B` | 管理者 | ✓ | ✓ |
| `role-C` | 出纳 | ✓ | ✓ |
| `role-system` | 系统 | — | — |

三点说明：

1. **出纳可查是本体口径**。v2 曾以「出纳只管钱到没到」为由把 `role-cashier` 挡在外面，但那是配置里的判断，不是本体里的规则；v4 本体给 A-14 授权了 role-A/B/C 三方。要收回许可，改本体的 `policy-A14`，不改代码。
2. **`t_query_role` 已降级**：`can_query` 不再作为授权权威，只留作历史对照（表注释已标注）。原表里的 `role-cashier` / `role-auditor` 与 `onto_local`（`role-owner` / `role-manager`）在本体 v4 中并不存在，属早期命名，已由 `03-identity-align.sql` 对齐。
3. **身份与准入是两件事**：身份 = 令牌 → `t_user_token` → 角色（`graphdb/common/identity.py`，T2/T3 共用）；准入 = 角色是否在许可集。令牌缺失或无效 → 401 `unauthorized`，不会走到准入。

## 4 事前登记

### 4.1 登记了什么

| 字段 | 含义 |
|---|---|
| `request_id` | 登记号 `reg_no`，回传调用方，后续结果可指回它 |
| `user_id` / `role` | 服务端解析的身份，非请求自报 |
| `template_id` | 固定 `RAW_SPARQL`（区分审计员通道的 `AUDIT_LOOKUP`） |
| `slots_json` | 计划摘要：SPARQL 字符数 + 前 16 位 `sha256`，不重复存全文 |
| `intent_text` | 用户原话 |
| `created_at` | 登记时间 |

`result` 行再补：实际执行的 `sparql_final`、判定、行数、结果摘要、耗时。**计划与事实分两行**，这是能对账的前提。

### 4.2 状态不落字段

一旦给登记表加 `status` 就要 `UPDATE`，与只追加冲突。状态由事件推导（视图 `v_query_state`）：`registered` / `completed` / `denied` / `expired`（TTL 默认 300 秒）。

实测抽检：

```
C392688… u-owner01   role-A      RAW_SPARQL    completed  2
8F0B1D4… u-manager01 role-B      RAW_SPARQL    completed  1
B630E922… u-cashier01 role-cashier RAW_SPARQL    denied     0
3D53EC0C… u-owner01   unknown     RAW_SPARQL    denied     0
88EE786B… u-audit01   role-auditor AUDIT_LOOKUP completed  5
```

### 4.3 单阶段 vs 两阶段

现在是单阶段：登记与执行在同一次调用内，只保证先后，不构成"未登记不得执行"的外部约束。要强到那一步，改成两阶段（先调 `register` 拿号，再带号执行），代价是多一次往返。`reg_no` 已对外可见，执行侧校验号存在、属于本人、未过期即可，不需要改表。

---

## 5 留痕与不可改

- 应用账号 `pmg_audit_app` 无表级 `INSERT`，只能 `CALL sp_audit_append`；过程内锁链头、算哈希、推进链头。
- 触发器拦 `UPDATE`/`DELETE`，root 也不例外（实测 `ERROR 1644 AUDIT_APPEND_ONLY`）。
- 只存结果摘要，不落结果数据；审计库不成为第二数据源。
- 链校验逐行复算 + 前后链接，实测 32 行 0 异常；副本表改 1 行即 `hash_ok=0`，断点可定位。
- 每日锚定写 `t_audit_anchor`，链尾以 `sp_audit_anchor()` 当次结果为准（不在此写死 seq / hash）。

审计员通道 `audit_lookup` 只读留痕、不看业务数据，且**查看行为本身也留痕**（`AUDIT_LOOKUP`）。

---

## 6 实测（15/15，输入为 SPARQL）

| 用例 | 场景 | 结果 |
|---|---|---|
| C1 | role-A 查签约金额 > 100 万 | 200，2 个项目 |
| C2 | role-B 查单项目详情 | 200，1 行，含跟踪与验收/尾款状态 |
| C3 | 出纳查询 | 403 `role_not_permitted`，登记仍写入 |
| C4 | 伪造 token | 401，register + result 两条 |
| C5 | 登记先于结果 | register 无判定、标 `RAW_SPARQL` → result 紧随 1 个 seq |
| C6 | `pmg_ro` 写业务表 | 1142 拒绝 |
| C7 | root 改/删审计行 | 1644 拒绝 |
| C8 | 哈希链校验 | 32 行，异常 0 |
| C9 | 审计员查留痕 / 出纳查留痕 | 200 / 403 |
| C10 | 打开 `scope_mode` | 403 `scope_unsupported:free_sparql` |
| C11 | SPARQL 写语句 | 400 `sparql_not_read_only`，留痕完整 |
| C12 | 查询未写 `LIMIT` | 自动补 `LIMIT 200` |
| C13 | 副本表改 1 行 | `hash_ok=0`，断点可定位 |
| C14 | 匿名直连 GraphDB 7200 | 返回 49 个实例，无令牌无留痕 |

---

## 7 仍需处理

| # | 事项 | 影响 |
|---|---|---|
| G1 | GraphDB 7200 绑 0.0.0.0，免费版无 RBAC | 闸门可被完全绕过，**上线阻断** |
| G2 | 无谓词白名单、无行级范围 | A/B 全量可见；需业务方书面确认，否则回切模板化 |
| G3 | `t_project` 无归属主体列 | 范围机制即便恢复，也无可用授权域 |
| G4 | 过期登记无清理任务 | `registered` 会长期堆积，需定时归档 |
| G5 | 审计时间为容器 UTC（本地 14:40 写 06:40） | 需明确 UTC 口径或统一 +08:00 |
| G6 | 锚定表可被高权限重算；口令硬编码 | 需外送 WORM；口令迁环境变量 |

---

## 8 复现

```bash
# 从 v1 迁移（一次性）
docker exec -i pmg-mysql mariadb -uroot -ppmg123 --default-character-set=utf8mb4 < graphdb/t2/00-reset-v2.sql
docker exec -i pmg-mysql mariadb -uroot -ppmg123 --default-character-set=utf8mb4 < graphdb/t2/01-governance.sql

cd graphdb/t2
python run_cases.py

# 单次查询 / 审计员查留痕（输入即 SPARQL）
python t2_gate.py --user u-owner01 --token jti-owner01-a1b2c3 \
  --sparql 'PREFIX : <http://example.org/pmg#> SELECT ?code ?amt WHERE { ?p a :Project ; :projectCode ?code ; :signingAmount ?amt . FILTER(?amt > 1000000) }' \
  --intent "签约金额超100万"
python t2_gate.py --user u-audit01 --token jti-audit01-j1k2l3 --audit
```
