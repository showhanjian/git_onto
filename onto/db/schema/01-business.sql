-- 业务库 pmg — 业务事实 3 表（t_project / t_event / t_voucher，VKG 投影的权威源）
-- 由现网 SHOW CREATE 自动改写（T1-2）：去库名前缀 / 排序规则统一 general_ci（保留 utf8mb4_bin）
-- DEFINER 统一 root@localhost；导入不带 USE：
--   onto_admin db-run --file <本文件> --database pmg（连接默认库即目标库）
-- 说明：onto 平台库不存业务事实；本文件仅用于业务库 pmg 的建表/重建。


-- ---------- 业务事实 3 表（t_project / t_event / t_voucher） ----------

-- ---------- 业务事实 3 表 ----------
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

