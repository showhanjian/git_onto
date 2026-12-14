# PMG 事实层三表结构设计 v2（待确认，未执行）

- 依据：`ontology/pmg-ontology-v4.ttl`（35 个数据属性带 `skos:notation`，4 个对象属性无 notation）
- 承载：MariaDB 11.8（MySQL 协议），库 `pmg`
- 状态：**已确认并于 2026-12-13 13:52 建表**（三表 0 行；源宽表 `bkn_project_test` 15 行保持不动）
- 建表脚本：`graphdb/sql/01-schema.sql`（v2）；v1 归档为 `01-schema-v1.sql.bak`
- 数据备份：`graphdb/mysql-backup/pmg-before-v2-20261213-1350.sql`
- 取代：`graphdb/sql/01-schema.sql`（v1），差异见第 6 节

---

## 1 设计目标（四条硬约束）

| 编号 | 约束 | 由来 |
|---|---|---|
| G1 | 35 个数据属性与列 **1:1**，列名 = `skos:notation` 的字面值（`表名.列名`） | 映射由 notation 驱动，改名即失效 |
| G2 | 4 个对象属性各对应 **一个单表外键列**，映射不出现 JOIN | T2 闸门①「可重写性」：单表 SELECT 才可被 Ontop 重写 |
| G3 | 值域列存 **个体本地名**（`state-sign-signed`），不存中文标签 | IRI 可直接由模板拼出，无需 IF/CASE |
| G4 | `NULL` = 未发生 / 不适用；`0` = 明确为零 | 决定「未签约项目」是否被金额过滤命中 |

## 2 结构总览

```
t_project  21 列   PK project_code          ← 事实：项目快照（账）
t_event     8 列   PK event_no  FK project  ← 事实：动作流水（只增不改）
t_voucher   9 列   PK voucher_no FK event+project ← 事实：事件的结果物
```

三层关系全部靠"外键列冗余"落地，因此每条映射都是单表查询：

| 对象属性 | 用于该映射的表.列 | 过滤条件 |
|---|---|---|
| `pm:projectHasEvent` | `t_event.project_code` | 无 |
| `pm:projectHasDocument` | `t_voucher.project_code` | 无 |
| `pm:credentialOfEvent` | `t_voucher.event_no` | 无 |
| `pm:marksMilestone` | `t_event.project_code` + `event_no` | `action_type='act-complete'` 且 `event_type` 为签约/首款/验收/尾款 |

## 3 DDL（待确认后执行）

```sql
SET NAMES utf8mb4;

DROP TABLE IF EXISTS t_voucher;
DROP TABLE IF EXISTS t_event;
DROP TABLE IF EXISTS t_project;

-- ---------------------------------------------------------------- 项目（账）
CREATE TABLE t_project (
  project_code     varchar(64)   NOT NULL COMMENT 'pm:projectCode | 主键',
  project_name     varchar(256)  NOT NULL COMMENT 'pm:projectName',
  demand_dept      varchar(64)   DEFAULT NULL COMMENT 'pm:demandDept 源为需求分类复合枚举',
  workload         decimal(10,2) DEFAULT NULL COMMENT 'pm:workload 人月',
  project_type     varchar(32)   DEFAULT NULL COMMENT 'pm:projectType | ptype-entrust|ptype-general',
  milestone        varchar(32)   DEFAULT NULL COMMENT 'pm:milestone | ms-sign|ms-first|ms-accept|ms-final',
  sign_state       varchar(32)   DEFAULT NULL COMMENT 'pm:signingState | state-sign-*',
  sign_amount      decimal(14,2) DEFAULT NULL COMMENT 'pm:signingAmount',
  sign_date        date          DEFAULT NULL COMMENT 'pm:signingDate',
  sign_tracking    varchar(256)  DEFAULT NULL COMMENT 'pm:signingTracking 快照',
  first_state      varchar(32)   DEFAULT NULL COMMENT 'pm:firstPaymentState | state-first-*',
  first_amount     decimal(14,2) DEFAULT NULL COMMENT 'pm:firstPaymentAmount',
  first_date       date          DEFAULT NULL COMMENT 'pm:firstPaymentDate',
  accept_state     varchar(32)   DEFAULT NULL COMMENT 'pm:acceptanceState | state-accept-*',
  accept_amount    decimal(14,2) DEFAULT NULL COMMENT 'pm:acceptanceAmount',
  accept_date      date          DEFAULT NULL COMMENT 'pm:acceptanceDate',
  actual_meeting   date          DEFAULT NULL COMMENT 'pm:actualMeeting 可空',
  accept_tracking  varchar(256)  DEFAULT NULL COMMENT 'pm:acceptanceTracking 快照',
  final_state      varchar(32)   DEFAULT NULL COMMENT 'pm:finalPaymentState | state-final-*',
  final_amount     decimal(14,2) DEFAULT NULL COMMENT 'pm:finalPaymentAmount',
  final_date       date          DEFAULT NULL COMMENT 'pm:finalPaymentDate',
  PRIMARY KEY (project_code),
  KEY idx_milestone (milestone),
  KEY idx_sign_date (sign_date),
  CONSTRAINT ck_project_type CHECK (project_type IS NULL OR project_type IN ('ptype-entrust','ptype-general')),
  CONSTRAINT ck_milestone    CHECK (milestone    IS NULL OR milestone    IN ('ms-sign','ms-first','ms-accept','ms-final')),
  CONSTRAINT ck_sign_state   CHECK (sign_state   IS NULL OR sign_state   IN ('state-sign-unsigned','state-sign-signed','state-sign-void')),
  CONSTRAINT ck_first_state  CHECK (first_state  IS NULL OR first_state  IN ('state-first-unpaid','state-first-paid')),
  CONSTRAINT ck_accept_state CHECK (accept_state IS NULL OR accept_state IN ('state-accept-pending','state-accept-passed')),
  CONSTRAINT ck_final_state  CHECK (final_state  IS NULL OR final_state  IN ('state-final-unpaid','state-final-paid'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='事实层：项目（21 属性）';

-- ---------------------------------------------------------------- 事件（流水）
CREATE TABLE t_event (
  event_no       varchar(64)  NOT NULL COMMENT 'pm:eventNo | 主键，格式 {project_code}-E{n:03d}',
  project_code   varchar(64)  NOT NULL COMMENT 'FK | 锚定 pm:projectHasEvent',
  event_type     varchar(32)  NOT NULL COMMENT 'pm:eventType | evt-sign|evt-accept|evt-first|evt-final|evt-report',
  action_type    varchar(32)  NOT NULL COMMENT 'pm:actionType | act-register|act-modify|act-complete|act-void',
  occurred_at    datetime     NOT NULL COMMENT 'pm:occurredAt 本地时间',
  operator_id    varchar(64)  DEFAULT NULL COMMENT 'pm:operatorId',
  before_value   varchar(256) DEFAULT NULL COMMENT 'pm:beforeValue 语义由 event_type 决定',
  after_value    varchar(256) DEFAULT NULL COMMENT 'pm:afterValue  语义由 event_type 决定',
  PRIMARY KEY (event_no),
  UNIQUE KEY uk_event_no_project (event_no, project_code),
  KEY idx_project_time (project_code, occurred_at),
  KEY idx_type_time (event_type, occurred_at),
  CONSTRAINT fk_event_project FOREIGN KEY (project_code) REFERENCES t_project (project_code)
    ON UPDATE CASCADE ON DELETE RESTRICT,
  CONSTRAINT ck_event_type  CHECK (event_type  IN ('evt-sign','evt-accept','evt-first','evt-final','evt-report')),
  CONSTRAINT ck_action_type CHECK (action_type IN ('act-register','act-modify','act-complete','act-void'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='事实层：事件（7 属性）';

-- ---------------------------------------------------------------- 凭证（结果物）
CREATE TABLE t_voucher (
  voucher_no     varchar(64)   NOT NULL COMMENT 'pm:voucherNo | 主键，格式 {event_no}-{n:02d}',
  project_code   varchar(64)   NOT NULL COMMENT 'FK | 锚定 pm:projectHasDocument',
  event_no       varchar(64)   NOT NULL COMMENT 'FK | 锚定 pm:credentialOfEvent（本体：必填）',
  voucher_type   varchar(32)   NOT NULL COMMENT 'pm:voucherType | vtype-contract|acceptance|first-invoice|final-invoice|report',
  file_url       varchar(1024) DEFAULT NULL COMMENT 'pm:fileUrl',
  mime_type      varchar(128)  DEFAULT NULL COMMENT 'pm:mimeType',
  file_name      varchar(256)  DEFAULT NULL COMMENT 'pm:fileName',
  uploader_id    varchar(64)   DEFAULT NULL COMMENT 'pm:uploaderId',
  belongs_stage  varchar(32)   DEFAULT NULL COMMENT 'pm:belongsStage | stage-*',
  PRIMARY KEY (voucher_no),
  KEY idx_project (project_code),
  KEY idx_event_project (event_no, project_code),
  KEY idx_stage (belongs_stage),
  CONSTRAINT fk_voucher_event_project FOREIGN KEY (event_no, project_code)
    REFERENCES t_event (event_no, project_code) ON UPDATE CASCADE ON DELETE RESTRICT,
  CONSTRAINT ck_voucher_type CHECK (voucher_type IN ('vtype-contract','vtype-acceptance','vtype-first-invoice','vtype-final-invoice','vtype-report')),
  CONSTRAINT ck_belongs_stage CHECK (belongs_stage IS NULL OR belongs_stage IN ('stage-sign','stage-first','stage-accept','stage-final','stage-report'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='事实层：凭证（7 属性）';
```

## 4 与 v1 的差异

| # | v1 | v2 | 理由 |
|---|---|---|---|
| 1 | 代理列 `id` 自增 + 自然键 UNIQUE | 自然键直接作 PK，去掉 `id` | 本体 IRI 就是自然键；少一次 UNIQUE 查找，映射无需暴露隐藏列 |
| 2 | 只有索引，无外键约束 | 显式 FK（`ON UPDATE CASCADE` / `DELETE RESTRICT`） | 脏数据会让映射产出悬空 IRI，查询静默丢行 |
| 3 | `t_voucher.event_no` 可空 | `NOT NULL` | 本体 `pm:credentialOfEvent` 注明「必填」 |
| 4 | 凭证与事件的项目一致性无保障 | 复合 FK `(event_no, project_code)` | 一列外键同时锁定「挂在哪个事件」与「属于哪个项目」 |
| 5 | 无取值约束 | 状态/类型列加 `CHECK` | 防中文标签回填（本会话已发生过一次） |
| 6 | `file_url` 512 | 1024 | 对象存储签名 URL 常超 512 |

## 5 待确认决策点

| 编号 | 议题 | 建议 | 影响 |
|---|---|---|---|
| D1 | 主键是否用代理 `id` | 不用，自然键作 PK | 若保留 `id`，映射仍用自然键，`id` 成纯运维列 |
| D2 | 状态列编码 | 存本地名 + CHECK 兜底 | 存中文则映射必须写 IF/CASE，不可重写风险 |
| D3 | `event_no` 唯一范围 | 全局唯一（含项目号前缀） | 若为项目内序号，则凭证需两列外键，映射略复杂 |
| D4 | 凭证 `event_no` 是否必填 | 必填（跟本体） | 若有「无事件的历史发票」，需允许 NULL 并放弃该映射必填性 |
| D5 | 必填列范围 | `project_name`/`event_type`/`action_type`/`occurred_at`/`voucher_type` NOT NULL | 源数据缺失时 ETL 用编码兜底，否则导入失败 |
| D6 | 空值语义 | 未发生=NULL，明确为零=0 | 决定「金额>100 万」查询是否需 `FILTER(!BOUND(?amt))` |
| D7 | `occurred_at` 时区 | 存本地时间，无时区列 | 若跨时区查询，需改 UTC 或加 `occurred_tz` |
| D8 | `before_value`/`after_value` 歧义 | 暂不加 `changed_property` 列，靠 `event_type` 推定属性组 | 若要求审计到具体字段，加列并同步扩本体（v4.1 补 `pm:changedProperty`） |

## 6 执行记录

| 步骤 | 状态 | 结果 |
|---|---|---|
| 1 生成 `01-schema.sql` 并重建三表 | ✅ 2026-12-13 13:52 | t_project 21 列 / t_event 8 列 / t_voucher 9 列，均 0 行；3 PK + 1 UK + 2 FK + 10 CHECK 全部生效 |
| 2 复合 FK 负向验证 | ✅ | 凭证挂 P2、事件属 P1 → `ERROR 1452 fk_voucher_event_project` 拒绝 |
| 3 CHECK 负向验证 | ✅ | 写入中文 `已签约` → `ERROR 4025 ck_sign_state` 拒绝 |
| 4 重写 `vkg.obda`（35 数据属性 + 4 对象属性） | ✅ 2026-12-13 14:20 | 7 个 mapping；**target 必须单行**（多行报 `missing '.'`） |
| 5 `vkg.properties` 指向 `pmg-mysql:3306/pmg` | ✅ | 同网络别名可达（172.26.0.3），密码与 SSL/时区参数已修正 |
| 6 V0 → V1 → V2 验证 | 🟡 部分 | V0 全通过（35/35 属性、49 实例）；V1 通过；V2 待表2/表3 |

> `graphdb/sql/02-seed.sql` 基于 v1 结构（含 `id` 列），已与新结构不兼容，数据阶段需重写。
