-- 外部服务事实表（mock 四服务共用；真实系统各自实现，此表仅为可跑的替身）
-- 库：pmg（MariaDB 11.8）
CREATE TABLE IF NOT EXISTS `t_ext_fact` (
  `domain`       varchar(16)   NOT NULL COMMENT 'contract|first|acceptance|final',
  `project_id`   bigint(20) unsigned NOT NULL COMMENT '调用键，t_project.id（内部序号）',
  `project_code` varchar(64)   DEFAULT NULL COMMENT '业务编号快照，可空；签约完成时确认',
  `state`        varchar(32)   NOT NULL COMMENT '外部状态：draft/effective/void/expecting/received/pending/passed',
  `onto_state`   varchar(32)   DEFAULT NULL COMMENT '对应本体状态本地名，如 state-sign-signed',
  `amount`       decimal(14,2) DEFAULT NULL,
  `biz_date`     date          DEFAULT NULL,
  `doc_no`       varchar(64)   DEFAULT NULL COMMENT '合同号/发票号/验收单号',
  `bank_ref`     varchar(64)   DEFAULT NULL COMMENT '到账流水（首付/尾款）',
  `conclusion`   varchar(8)    DEFAULT NULL COMMENT '验收结论 pass|fail',
  `ver`          int(11)       NOT NULL DEFAULT 0 COMMENT 'CAS 版本，每次成功写 +1',
  `idem_key`     varchar(128)  DEFAULT NULL COMMENT '最近一次幂等键',
  `receipt_no`   varchar(64)   DEFAULT NULL COMMENT '最近一次回执号',
  `updated_at`   datetime      NOT NULL DEFAULT current_timestamp() ON UPDATE current_timestamp(),
  PRIMARY KEY (`domain`,`project_id`),
  KEY `idx_project` (`project_id`),
  KEY `idx_idem` (`idem_key`),
  CONSTRAINT `ck_ext_domain` CHECK (`domain` IN ('contract','first','acceptance','final')),
  CONSTRAINT `ck_ext_state`  CHECK (`state` IN ('draft','effective','void','expecting','received','pending','passed')),
  CONSTRAINT `ck_ext_ver`    CHECK (`ver` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='动力层外部服务事实（mock）';
