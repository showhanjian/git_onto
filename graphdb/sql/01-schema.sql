-- ============================================================
-- PMG 事实层三表结构 v3（内部序号身份，2026-12-15）
-- 依据：ontology/pmg-ontology-v4.ttl（36 数据属性 skos:notation，4 对象属性）
-- 设计稿：graphdb/sql/00-schema-design-v2.md
-- 库：pmg（MariaDB 11.8）
-- 身份变更：
--   t_project.id   内部序号（BIGINT 自增，主键，唯一索引）；本体 pm:serialId；实例 IRI 依据
--   project_code   业务编号，可空（登记/变更可空），非空唯一（UNIQUE），签约完成（A-04）必填
--   project_name   项目名称，非空，utf8mb4 支持中文
--   关联表（t_event / t_voucher / t_ext_fact / t_action_log）一律用 project_id 关联
-- ============================================================
SET NAMES utf8mb4;

-- ------------------------------------------------------------
-- A. 源系统宽表（ETL 来源，保持原样，不参与本体映射）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `bkn_project_test` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `project_no` varchar(64) DEFAULT NULL COMMENT '项目编码',
  `project_name` varchar(256) DEFAULT NULL COMMENT '项目名称',
  `demand_type` varchar(64) DEFAULT NULL COMMENT '需求分类',
  `workload` decimal(10,2) DEFAULT NULL COMMENT '工作量',
  `extra_work` decimal(10,2) DEFAULT NULL COMMENT '补记',
  `remark` varchar(256) DEFAULT NULL COMMENT '备注',
  `sign_status` varchar(32) DEFAULT NULL COMMENT '签约状态',
  `sign_amt` decimal(14,2) DEFAULT NULL COMMENT '签约金额',
  `sign_date` date DEFAULT NULL COMMENT '签约日期',
  `sign_followup` varchar(256) DEFAULT NULL COMMENT '签约跟踪',
  `attend_start` date DEFAULT NULL COMMENT '考勤开始',
  `attend_end` date DEFAULT NULL COMMENT '考勤结束',
  `accept_status` varchar(32) DEFAULT NULL COMMENT '验收状态',
  `accept_amt` decimal(14,2) DEFAULT NULL COMMENT '验收金额',
  `accept_date` date DEFAULT NULL COMMENT '验收日期',
  `actual_handover` date DEFAULT NULL COMMENT '实际上会',
  `accept_followup` varchar(256) DEFAULT NULL COMMENT '验收跟踪',
  `first_pay_status` varchar(32) DEFAULT NULL COMMENT '首付状态',
  `first_pay_amt` decimal(14,2) DEFAULT NULL COMMENT '首付金额',
  `first_pay_date` date DEFAULT NULL COMMENT '首付日期',
  `final_pay_status` varchar(32) DEFAULT NULL COMMENT '尾款状态',
  `final_pay_amt` decimal(14,2) DEFAULT NULL COMMENT '尾款金额',
  `final_pay_date` date DEFAULT NULL COMMENT '尾款日期',
  `profit_rate` decimal(10,4) DEFAULT NULL COMMENT '毛利率',
  `profit_amt` decimal(14,2) DEFAULT NULL COMMENT '毛利额',
  `owner` varchar(50) DEFAULT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='项目明细（源系统宽表）';

-- ------------------------------------------------------------
-- B. 事实层三表
-- ------------------------------------------------------------
DROP TABLE IF EXISTS t_voucher;
DROP TABLE IF EXISTS t_event;
DROP TABLE IF EXISTS t_project;

-- 项目（账）：内部序号主键 + 22 个数据属性，1:1
CREATE TABLE t_project (
  id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT 'pm:serialId | 内部序号，主键（唯一索引）',
  project_code     varchar(64)   DEFAULT NULL COMMENT 'pm:projectCode | 业务编号，可空；非空唯一；签约完成必填',
  project_name     varchar(256)  NOT NULL COMMENT 'pm:projectName | 项目名称（支持中文）',
  demand_dept      varchar(64)   DEFAULT NULL COMMENT 'pm:demandDept 源为需求分类复合枚举（来源-部门）',
  workload         decimal(10,2) DEFAULT NULL COMMENT 'pm:workload 人月（源表口径）',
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
  PRIMARY KEY (id),
  UNIQUE KEY uk_project_code (project_code),
  KEY idx_milestone (milestone),
  KEY idx_sign_date (sign_date),
  CONSTRAINT ck_project_type CHECK (project_type IS NULL OR project_type IN ('ptype-entrust','ptype-general')),
  CONSTRAINT ck_milestone    CHECK (milestone    IS NULL OR milestone    IN ('ms-sign','ms-first','ms-accept','ms-final')),
  CONSTRAINT ck_sign_state   CHECK (sign_state   IS NULL OR sign_state   IN ('state-sign-unsigned','state-sign-signed','state-sign-void')),
  CONSTRAINT ck_first_state  CHECK (first_state  IS NULL OR first_state  IN ('state-first-unpaid','state-first-paid')),
  CONSTRAINT ck_accept_state CHECK (accept_state IS NULL OR accept_state IN ('state-accept-pending','state-accept-passed')),
  CONSTRAINT ck_final_state  CHECK (final_state  IS NULL OR final_state  IN ('state-final-unpaid','state-final-paid'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='事实层：项目（内部序号 + 22 属性）';

-- 事件（流水）：7 个数据属性 + 外键（按内部序号）
CREATE TABLE t_event (
  event_no       varchar(64)     NOT NULL COMMENT 'pm:eventNo | 主键，格式 {project_id}-E{n:03d}',
  project_id     BIGINT UNSIGNED NOT NULL COMMENT 'FK | 锚定 pm:projectHasEvent',
  event_type     varchar(32)     NOT NULL COMMENT 'pm:eventType | evt-sign|evt-accept|evt-first|evt-final|evt-report',
  action_type    varchar(32)     NOT NULL COMMENT 'pm:actionType | act-register|act-modify|act-complete|act-void',
  occurred_at    datetime        NOT NULL COMMENT 'pm:occurredAt 本地时间',
  operator_id    varchar(64)     DEFAULT NULL COMMENT 'pm:operatorId',
  before_value   varchar(256)    DEFAULT NULL COMMENT 'pm:beforeValue 语义由 event_type 决定',
  after_value    varchar(256)    DEFAULT NULL COMMENT 'pm:afterValue  语义由 event_type 决定',
  PRIMARY KEY (event_no),
  UNIQUE KEY uk_event_no_project (event_no, project_id),
  KEY idx_project_time (project_id, occurred_at),
  KEY idx_type_time (event_type, occurred_at),
  CONSTRAINT fk_event_project FOREIGN KEY (project_id) REFERENCES t_project (id)
    ON UPDATE CASCADE ON DELETE RESTRICT,
  CONSTRAINT ck_event_type  CHECK (event_type  IN ('evt-sign','evt-accept','evt-first','evt-final','evt-report')),
  CONSTRAINT ck_action_type CHECK (action_type IN ('act-register','act-modify','act-complete','act-void'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='事实层：事件（7 属性）';

-- 凭证（结果物）：7 个数据属性 + 双外键（按内部序号）
CREATE TABLE t_voucher (
  voucher_no     varchar(64)     NOT NULL COMMENT 'pm:voucherNo | 主键，格式 {event_no}-{n:02d}',
  project_id     BIGINT UNSIGNED NOT NULL COMMENT 'FK | 锚定 pm:projectHasDocument',
  event_no       varchar(64)     NOT NULL COMMENT 'FK | 锚定 pm:credentialOfEvent（本体必填）',
  voucher_type   varchar(32)     NOT NULL COMMENT 'pm:voucherType | vtype-contract|vtype-acceptance|vtype-first-invoice|vtype-final-invoice|vtype-report',
  file_url       varchar(1024)   DEFAULT NULL COMMENT 'pm:fileUrl',
  mime_type      varchar(128)    DEFAULT NULL COMMENT 'pm:mimeType',
  file_name      varchar(256)    DEFAULT NULL COMMENT 'pm:fileName',
  uploader_id    varchar(64)     DEFAULT NULL COMMENT 'pm:uploaderId',
  belongs_stage  varchar(32)     DEFAULT NULL COMMENT 'pm:belongsStage | stage-*',
  PRIMARY KEY (voucher_no),
  KEY idx_project (project_id),
  KEY idx_event_project (event_no, project_id),
  KEY idx_stage (belongs_stage),
  CONSTRAINT fk_voucher_event_project FOREIGN KEY (event_no, project_id)
    REFERENCES t_event (event_no, project_id) ON UPDATE CASCADE ON DELETE RESTRICT,
  CONSTRAINT ck_voucher_type CHECK (voucher_type IN ('vtype-contract','vtype-acceptance','vtype-first-invoice','vtype-final-invoice','vtype-report')),
  CONSTRAINT ck_belongs_stage CHECK (belongs_stage IS NULL OR belongs_stage IN ('stage-sign','stage-first','stage-accept','stage-final','stage-report'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='事实层：凭证（7 属性）';
