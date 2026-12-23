-- 单库 onto — 业务 6 表
-- 由现网 SHOW CREATE 自动改写（T1-2）：去库名前缀 / 排序规则统一 general_ci（保留 utf8mb4_bin）
-- DEFINER 统一 root@localhost；N2 起导入不再带 USE：
--   onto_admin db-run --file <本文件> --database <onto|onto_test>（连接默认库即目标库）


-- ---------- 业务 6 表 ----------
CREATE TABLE `t_project` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `project_code` varchar(64) DEFAULT NULL COMMENT 'pm:projectCode | 业务编号，可空；非空唯一；签约完成必填',
  `project_name` varchar(256) NOT NULL COMMENT 'pm:projectName | 项目名称（支持中文）',
  `demand_dept` varchar(64) DEFAULT NULL COMMENT 'pm:demandDept 源为需求分类复合枚举（来源-部门）',
  `workload` decimal(10,2) DEFAULT NULL COMMENT 'pm:workload 人月（源表口径）',
  `project_type` varchar(32) DEFAULT NULL COMMENT 'pm:projectType | ptype-entrust|ptype-general',
  `milestone` varchar(32) DEFAULT NULL COMMENT 'pm:milestone | ms-sign|ms-first|ms-accept|ms-final',
  `sign_state` varchar(32) DEFAULT NULL COMMENT 'pm:signingState | state-sign-*',
  `sign_amount` decimal(14,2) DEFAULT NULL COMMENT 'pm:signingAmount',
  `sign_date` date DEFAULT NULL COMMENT 'pm:signingDate',
  `sign_tracking` varchar(256) DEFAULT NULL COMMENT 'pm:signingTracking 快照',
  `first_state` varchar(32) DEFAULT NULL COMMENT 'pm:firstPaymentState | state-first-*',
  `first_amount` decimal(14,2) DEFAULT NULL COMMENT 'pm:firstPaymentAmount',
  `first_date` date DEFAULT NULL COMMENT 'pm:firstPaymentDate',
  `accept_state` varchar(32) DEFAULT NULL COMMENT 'pm:acceptanceState | state-accept-*',
  `accept_amount` decimal(14,2) DEFAULT NULL COMMENT 'pm:acceptanceAmount',
  `accept_date` date DEFAULT NULL COMMENT 'pm:acceptanceDate',
  `actual_meeting` date DEFAULT NULL COMMENT 'pm:actualMeeting 可空',
  `accept_tracking` varchar(256) DEFAULT NULL COMMENT 'pm:acceptanceTracking 快照',
  `final_state` varchar(32) DEFAULT NULL COMMENT 'pm:finalPaymentState | state-final-*',
  `final_amount` decimal(14,2) DEFAULT NULL COMMENT 'pm:finalPaymentAmount',
  `final_date` date DEFAULT NULL COMMENT 'pm:finalPaymentDate',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_project_code` (`project_code`),
  KEY `idx_milestone` (`milestone`),
  KEY `idx_sign_date` (`sign_date`),
  CONSTRAINT `ck_project_type` CHECK (`project_type` is null or `project_type` in ('ptype-entrust','ptype-general')),
  CONSTRAINT `ck_milestone` CHECK (`milestone` is null or `milestone` in ('ms-sign','ms-first','ms-accept','ms-final')),
  CONSTRAINT `ck_sign_state` CHECK (`sign_state` is null or `sign_state` in ('state-sign-unsigned','state-sign-signed','state-sign-void')),
  CONSTRAINT `ck_first_state` CHECK (`first_state` is null or `first_state` in ('state-first-unpaid','state-first-paid')),
  CONSTRAINT `ck_accept_state` CHECK (`accept_state` is null or `accept_state` in ('state-accept-pending','state-accept-passed')),
  CONSTRAINT `ck_final_state` CHECK (`final_state` is null or `final_state` in ('state-final-unpaid','state-final-paid'))
) ENGINE=InnoDB AUTO_INCREMENT=55 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='事实层：项目（内部序号 + 22 属性）';

CREATE TABLE `t_event` (
  `event_no` varchar(64) NOT NULL COMMENT 'pm:eventNo | 主键，格式 {project_code}-E{n:03d}',
  `project_id` bigint(20) unsigned NOT NULL COMMENT 'FK | 锚定 pm:projectHasEvent',
  `event_type` varchar(32) NOT NULL COMMENT 'pm:eventType | evt-sign|evt-accept|evt-first|evt-final|evt-report',
  `action_type` varchar(32) NOT NULL COMMENT 'pm:actionType | act-register|act-modify|act-complete|act-void',
  `occurred_at` datetime NOT NULL COMMENT 'pm:occurredAt 本地时间',
  `operator_id` varchar(64) DEFAULT NULL COMMENT 'pm:operatorId',
  `before_value` varchar(256) DEFAULT NULL COMMENT 'pm:beforeValue 语义由 event_type 决定',
  `after_value` varchar(256) DEFAULT NULL COMMENT 'pm:afterValue  语义由 event_type 决定',
  PRIMARY KEY (`event_no`),
  UNIQUE KEY `uk_event_no_project` (`event_no`,`project_id`),
  KEY `idx_type_time` (`event_type`,`occurred_at`),
  KEY `idx_project_time` (`project_id`,`occurred_at`),
  CONSTRAINT `fk_event_project` FOREIGN KEY (`project_id`) REFERENCES `t_project` (`id`) ON UPDATE CASCADE,
  CONSTRAINT `ck_event_type` CHECK (`event_type` in ('evt-sign','evt-accept','evt-first','evt-final','evt-report')),
  CONSTRAINT `ck_action_type` CHECK (`action_type` in ('act-register','act-modify','act-complete','act-void'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='事实层：事件（7 属性）';

CREATE TABLE `t_voucher` (
  `voucher_no` varchar(64) NOT NULL COMMENT 'pm:voucherNo | 主键，格式 {event_no}-{n:02d}',
  `project_id` bigint(20) unsigned NOT NULL COMMENT 'FK | 锚定 pm:projectHasDocument',
  `event_no` varchar(64) NOT NULL COMMENT 'FK | 锚定 pm:credentialOfEvent（本体必填）',
  `voucher_type` varchar(32) NOT NULL COMMENT 'pm:voucherType | vtype-contract|vtype-acceptance|vtype-first-invoice|vtype-final-invoice|vtype-report',
  `file_url` varchar(1024) DEFAULT NULL COMMENT 'pm:fileUrl',
  `mime_type` varchar(128) DEFAULT NULL COMMENT 'pm:mimeType',
  `file_name` varchar(256) DEFAULT NULL COMMENT 'pm:fileName',
  `uploader_id` varchar(64) DEFAULT NULL COMMENT 'pm:uploaderId',
  `belongs_stage` varchar(32) DEFAULT NULL COMMENT 'pm:belongsStage | stage-*',
  PRIMARY KEY (`voucher_no`),
  KEY `idx_stage` (`belongs_stage`),
  KEY `idx_project` (`project_id`),
  KEY `idx_event_project` (`event_no`,`project_id`),
  CONSTRAINT `fk_voucher_event_project` FOREIGN KEY (`event_no`, `project_id`) REFERENCES `t_event` (`event_no`, `project_id`) ON UPDATE CASCADE,
  CONSTRAINT `ck_voucher_type` CHECK (`voucher_type` in ('vtype-contract','vtype-acceptance','vtype-first-invoice','vtype-final-invoice','vtype-report')),
  CONSTRAINT `ck_belongs_stage` CHECK (`belongs_stage` is null or `belongs_stage` in ('stage-sign','stage-first','stage-accept','stage-final','stage-report'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='事实层：凭证（7 属性）';

CREATE TABLE `t_ext_fact` (
  `domain` varchar(16) NOT NULL COMMENT 'contract|first|acceptance|final',
  `project_id` bigint(20) unsigned NOT NULL COMMENT '内部序号（调用键）',
  `project_code` varchar(64) DEFAULT NULL COMMENT '业务编号快照，可空',
  `state` varchar(32) NOT NULL COMMENT '外部状态：draft/effective/void/expecting/received/pending/passed',
  `onto_state` varchar(32) DEFAULT NULL COMMENT '对应本体状态本地名，如 state-sign-signed',
  `amount` decimal(14,2) DEFAULT NULL,
  `biz_date` date DEFAULT NULL,
  `doc_no` varchar(64) DEFAULT NULL COMMENT '合同号/发票号/验收单号',
  `bank_ref` varchar(64) DEFAULT NULL COMMENT '到账流水（首付/尾款）',
  `conclusion` varchar(8) DEFAULT NULL COMMENT '验收结论 pass|fail',
  `ver` int(11) NOT NULL DEFAULT 0 COMMENT 'CAS 版本，每次成功写 +1',
  `idem_key` varchar(128) DEFAULT NULL COMMENT '最近一次幂等键',
  `receipt_no` varchar(64) DEFAULT NULL COMMENT '最近一次回执号',
  `updated_at` datetime NOT NULL DEFAULT current_timestamp() ON UPDATE current_timestamp(),
  PRIMARY KEY (`domain`,`project_id`),
  KEY `idx_idem` (`idem_key`),
  KEY `idx_project` (`project_id`),
  CONSTRAINT `ck_ext_domain` CHECK (`domain` in ('contract','first','acceptance','final')),
  CONSTRAINT `ck_ext_state` CHECK (`state` in ('draft','effective','void','expecting','received','pending','passed')),
  CONSTRAINT `ck_ext_ver` CHECK (`ver` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='动力层外部服务事实（mock）';

CREATE TABLE `t_action_log` (
  `log_id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `ts` datetime(3) NOT NULL DEFAULT current_timestamp(3),
  `trace_id` char(32) NOT NULL COMMENT '一次调用串联',
  `card_id` char(26) DEFAULT NULL COMMENT '仅四类卡片事件有值',
  `actor` varchar(32) NOT NULL COMMENT '操作者（本体角色或工号）',
  `action_id` varchar(8) NOT NULL COMMENT 'A-01..A-13',
  `project_id` bigint(20) unsigned DEFAULT NULL COMMENT '内部序号；A-01 建档前出卡为 NULL',
  `event_type` varchar(24) NOT NULL,
  `outcome` varchar(16) NOT NULL COMMENT 'pass/reject/error/pending',
  `payload` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '字段值/判定依据/回执' CHECK (json_valid(`payload`)),
  `payload_sha` char(64) NOT NULL COMMENT 'payload 摘要，防篡改',
  PRIMARY KEY (`log_id`),
  UNIQUE KEY `uk_card_event` (`card_id`,`event_type`) COMMENT '每卡每类生命周期事件仅一次',
  KEY `ix_trace` (`trace_id`),
  KEY `ix_proj` (`action_id`,`project_id`,`ts`),
  CONSTRAINT `ck_event` CHECK (`event_type` in ('card_issue','card_consumed','card_cancelled','card_expired','gate_reject','forward_ok','forward_fail','auth_code_issue','auth_code_used')),
  CONSTRAINT `ck_outcome` CHECK (`outcome` in ('pass','reject','error','pending')),
  CONSTRAINT `ck_card_only` CHECK (`event_type` not in ('card_issue','card_consumed','card_cancelled','card_expired') or `card_id` is not null)
) ENGINE=InnoDB AUTO_INCREMENT=106 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='T3 动作事件日志';

CREATE TABLE `bkn_project_test` (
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
) ENGINE=InnoDB AUTO_INCREMENT=16 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='项目明细（源系统宽表）';

