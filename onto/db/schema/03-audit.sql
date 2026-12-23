-- 单库 onto — 审计 3 表 + 视图 + 过程 + 触发器
-- 由现网 SHOW CREATE 自动改写（T1-2）：去库名前缀 / 排序规则统一 general_ci（保留 utf8mb4_bin）
-- DEFINER 统一 root@localhost；N2 起导入不再带 USE：
--   onto_admin db-run --file <本文件> --database <onto|onto_test>（连接默认库即目标库）


-- ---------- 审计 3 表 ----------
CREATE TABLE `t_query_log` (
  `seq` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `event_type` enum('register','result') NOT NULL COMMENT 'v2：先登记后执行',
  `request_id` char(26) NOT NULL COMMENT '登记号 reg_no，对调用方可见',
  `user_id` varchar(64) NOT NULL,
  `role` varchar(32) NOT NULL,
  `template_id` varchar(32) DEFAULT NULL,
  `slots_json` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL CHECK (json_valid(`slots_json`)),
  `scope_json` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'scope_mode=on 时的授权域摘要' CHECK (json_valid(`scope_json`)),
  `intent_text` varchar(512) DEFAULT NULL,
  `sparql_final` mediumtext DEFAULT NULL COMMENT '实际执行串，唯一可复核依据',
  `decision` enum('allow','deny') DEFAULT NULL,
  `deny_reason` varchar(128) DEFAULT NULL,
  `http_status` smallint(6) DEFAULT NULL,
  `row_count` int(11) DEFAULT NULL,
  `result_digest` char(64) DEFAULT NULL COMMENT '结果集摘要，不落结果数据',
  `elapsed_ms` int(11) DEFAULT NULL,
  `mapping_version` varchar(32) DEFAULT NULL,
  `onto_version` varchar(32) DEFAULT NULL,
  `client_ip` varchar(45) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `prev_hash` char(64) NOT NULL,
  `row_hash` char(64) NOT NULL,
  PRIMARY KEY (`seq`),
  KEY `idx_request` (`request_id`),
  KEY `idx_user_time` (`user_id`,`created_at`),
  KEY `idx_decision` (`decision`,`created_at`)
) ENGINE=InnoDB AUTO_INCREMENT=470 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='T2 留痕：register/result 成对，只追加，禁 UPDATE/DELETE';

CREATE TABLE `t_audit_head` (
  `id` tinyint(3) unsigned NOT NULL,
  `last_seq` bigint(20) unsigned NOT NULL,
  `last_hash` char(64) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='哈希链链头（唯一可变对象，仅过程内改）';

CREATE TABLE `t_audit_anchor` (
  `anchor_day` date NOT NULL,
  `last_seq` bigint(20) unsigned NOT NULL,
  `last_hash` char(64) NOT NULL,
  `anchored_at` datetime(3) NOT NULL,
  PRIMARY KEY (`anchor_day`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='每日链尾锚定';

-- ---------- 视图 ----------
CREATE ALGORITHM=UNDEFINED DEFINER=`root`@`localhost` SQL SECURITY DEFINER VIEW `v_query_state` AS select `r`.`request_id` AS `request_id`,`r`.`user_id` AS `user_id`,`r`.`role` AS `role`,`r`.`template_id` AS `template_id`,left(`r`.`intent_text`,40) AS `intent`,`r`.`created_at` AS `registered_at`,`x`.`decision` AS `decision`,`x`.`row_count` AS `row_count`,`x`.`created_at` AS `resolved_at`,case when `x`.`request_id` is null and timestampdiff(SECOND,`r`.`created_at`,current_timestamp(3)) <= 300 then 'registered' when `x`.`request_id` is null then 'expired' when `x`.`decision` = 'deny' then 'denied' else 'completed' end AS `state` from (`t_query_log` `r` left join `t_query_log` `x` on(`x`.`request_id` = `r`.`request_id` and `x`.`event_type` = 'result')) where `r`.`event_type` = 'register';

-- ---------- 存储过程 ----------
DELIMITER $$
CREATE DEFINER=`root`@`localhost` PROCEDURE `sp_audit_append`(
  IN p_event    VARCHAR(8),
  IN p_request  CHAR(26),
  IN p_user     VARCHAR(64),
  IN p_role     VARCHAR(32),
  IN p_template VARCHAR(32),
  IN p_slots    LONGTEXT,
  IN p_scope    LONGTEXT,
  IN p_intent   VARCHAR(512),
  IN p_sparql   MEDIUMTEXT,
  IN p_decision VARCHAR(8),
  IN p_reason   VARCHAR(128),
  IN p_status   SMALLINT,
  IN p_rows     INT,
  IN p_digest   CHAR(64),
  IN p_elapsed  INT,
  IN p_mapver   VARCHAR(32),
  IN p_ontover  VARCHAR(32),
  IN p_ip       VARCHAR(45)
)
BEGIN
  DECLARE v_prev CHAR(64);
  DECLARE v_hash CHAR(64);
  DECLARE v_ts   DATETIME(3);

  START TRANSACTION;
  
  SELECT last_hash INTO v_prev FROM t_audit_head WHERE id = 1 FOR UPDATE;
  SET v_ts = NOW(3);
  
  SET v_hash = SHA2(CONCAT_WS('|', v_prev, p_event, p_request, p_user, p_role,
      COALESCE(p_template, ''), COALESCE(p_slots, ''), COALESCE(p_sparql, ''),
      COALESCE(p_decision, ''), COALESCE(p_rows, ''),
      DATE_FORMAT(v_ts, '%Y-%m-%d %H:%i:%s.%f')), 256);

  INSERT INTO t_query_log (
      event_type, request_id, user_id, role, template_id, slots_json, scope_json,
      intent_text, sparql_final, decision, deny_reason, http_status, row_count,
      result_digest, elapsed_ms, mapping_version, onto_version, client_ip,
      created_at, prev_hash, row_hash)
  VALUES (
      p_event, p_request, p_user, p_role, p_template, p_slots, p_scope,
      p_intent, p_sparql, p_decision, p_reason, p_status, p_rows,
      p_digest, p_elapsed, p_mapver, p_ontover, p_ip,
      v_ts, v_prev, v_hash);

  UPDATE t_audit_head SET last_seq = LAST_INSERT_ID(), last_hash = v_hash WHERE id = 1;
  COMMIT;

  SELECT LAST_INSERT_ID() AS seq_, v_hash AS row_hash_;
END$$
DELIMITER ;

DELIMITER $$
CREATE DEFINER=`root`@`localhost` PROCEDURE `sp_audit_anchor`()
BEGIN
  INSERT INTO t_audit_anchor (anchor_day, last_seq, last_hash, anchored_at)
  SELECT CURDATE(), last_seq, last_hash, NOW(3) FROM t_audit_head WHERE id = 1
  ON DUPLICATE KEY UPDATE
    last_seq = VALUES(last_seq), last_hash = VALUES(last_hash), anchored_at = VALUES(anchored_at);
END$$
DELIMITER ;

-- ---------- 触发器 ----------
DELIMITER $$
CREATE DEFINER=`root`@`localhost` TRIGGER trg_query_log_no_update BEFORE UPDATE ON t_query_log
FOR EACH ROW
BEGIN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUDIT_APPEND_ONLY: t_query_log forbids UPDATE';
END$$
DELIMITER ;

DELIMITER $$
CREATE DEFINER=`root`@`localhost` TRIGGER trg_query_log_no_delete BEFORE DELETE ON t_query_log
FOR EACH ROW
BEGIN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUDIT_APPEND_ONLY: t_query_log forbids DELETE';
END$$
DELIMITER ;

