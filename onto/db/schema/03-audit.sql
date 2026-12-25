-- 平台库 onto — 统一留痕表 t_audit_log + 视图 + 过程 + 触发器
-- 3 表收敛口径：t_user_token / t_gate_config（运行依赖）+ t_audit_log（统一留痕）
-- 不设链头表：sp_event_append 事务内锁末行取 prev_hash；MySQL 5.7 兼容（无窗口函数 / CHECK 不执行）

-- ---------- 统一留痕表 ----------
CREATE TABLE `t_audit_log` (
  `event_id` bigint(20) unsigned NOT NULL AUTO_INCREMENT COMMENT '全局写入顺序与哈希链顺序',
  `user_id` varchar(64) NOT NULL COMMENT '宿主带入：用户',
  `session_id` varchar(128) NOT NULL COMMENT '宿主带入：会话',
  `trace_id` varchar(128) NOT NULL COMMENT '宿主带入：会话下的交易流水（不假设全局唯一）',
  `biz_seq` int(10) unsigned NOT NULL COMMENT '业务序号：单次交易内从 1 起严格连续',
  `event_type` varchar(64) NOT NULL COMMENT '点分两级事件分类：query.register / action.card_issue / external.receipt 等',
  `occurred_at` datetime(3) NOT NULL COMMENT '事件时间，参与哈希',
  `prev_hash` char(64) NOT NULL COMMENT '前一条 event_id 的 row_hash；空表首行 64 位全零',
  `row_hash` char(64) NOT NULL COMMENT '本行指纹，SHA2 覆盖全字段',
  `payload_json` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '各类型内容描述的唯一载体',
  PRIMARY KEY (`event_id`),
  UNIQUE KEY `uk_trace_step` (`user_id`,`session_id`,`trace_id`,`biz_seq`),
  KEY `idx_session` (`user_id`,`session_id`),
  KEY `idx_type_time` (`event_type`,`occurred_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='统一留痕：只追加，全链路哈希链，宿主三要素定位交易';

-- ---------- 视图 ----------
-- 查询状态推导：同一交易 (user_id, session_id, trace_id) 内 query.register 与紧邻 query.result
CREATE OR REPLACE ALGORITHM=UNDEFINED DEFINER=`root`@`localhost` SQL SECURITY DEFINER VIEW `v_query_state` AS
select `r`.`user_id` AS `user_id`,
       `r`.`session_id` AS `session_id`,
       `r`.`trace_id` AS `trace_id`,
       `r`.`biz_seq` AS `reg_seq`,
       `r`.`event_id` AS `reg_event_id`,
       left(JSON_UNQUOTE(JSON_EXTRACT(`r`.`payload_json`,'$.intent')),40) AS `intent`,
       `r`.`occurred_at` AS `registered_at`,
       JSON_UNQUOTE(JSON_EXTRACT(`x`.`payload_json`,'$.decision')) AS `decision`,
       JSON_UNQUOTE(JSON_EXTRACT(`x`.`payload_json`,'$.rowCount')) AS `row_count`,
       `x`.`occurred_at` AS `resolved_at`,
       case
         when `x`.`event_id` is null and timestampdiff(SECOND,`r`.`occurred_at`,current_timestamp(3)) <= 300 then 'registered'
         when `x`.`event_id` is null then 'expired'
         when JSON_UNQUOTE(JSON_EXTRACT(`x`.`payload_json`,'$.decision')) = 'deny' then 'denied'
         else 'completed'
       end AS `state`
from (`t_audit_log` `r`
left join `t_audit_log` `x`
  on (`x`.`user_id` = `r`.`user_id`
  and `x`.`session_id` = `r`.`session_id`
  and `x`.`trace_id` = `r`.`trace_id`
  and `x`.`event_type` = 'query.result'
  and `x`.`biz_seq` = `r`.`biz_seq` + 1))
where `r`.`event_type` = 'query.register';

-- ---------- 存储过程 ----------
DROP PROCEDURE IF EXISTS `sp_event_append`;
DELIMITER $$
CREATE DEFINER=`root`@`localhost` PROCEDURE `sp_event_append`(
  IN p_user       VARCHAR(64),
  IN p_session    VARCHAR(128),
  IN p_trace      VARCHAR(128),
  IN p_event_type VARCHAR(64),
  IN p_payload    LONGTEXT,
  IN p_dedup_key  VARCHAR(128)
)
BEGIN
  DECLARE v_prev  CHAR(64);
  DECLARE v_hash  CHAR(64);
  DECLARE v_seq   INT UNSIGNED;
  DECLARE v_ts    DATETIME(3);
  DECLARE v_eid   BIGINT UNSIGNED;
  DECLARE v_lock  INT DEFAULT 0;

  -- 任何异常退出都释放弃锁并回滚，避免连接级锁泄漏
  DECLARE EXIT HANDLER FOR SQLEXCEPTION
  BEGIN
    IF v_lock = 1 THEN DO RELEASE_LOCK('onto_audit_log_append'); END IF;
    ROLLBACK;
    RESIGNAL;
  END;

  sp_event_append_body: BEGIN

  IF p_user IS NULL OR p_user = '' OR p_session IS NULL OR p_session = '' OR p_trace IS NULL OR p_trace = '' THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'TRACE_CONTEXT_REQUIRED: user_id/session_id/trace_id';
  END IF;
  IF p_event_type IS NULL OR p_event_type = '' THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_event_type';
  END IF;
  IF p_payload IS NULL OR NOT JSON_VALID(p_payload) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_payload_json';
  END IF;

  -- 哈希链须全局串行：命名锁串行化写入（行锁无法阻止"末行之后"的并发插入，会取到同号）
  SET v_lock = GET_LOCK('onto_audit_log_append', 10);
  IF v_lock <> 1 THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUDIT_BUSY: t_audit_log 写入排队超时';
  END IF;

  START TRANSACTION;

  SELECT `row_hash` INTO v_prev FROM `t_audit_log` ORDER BY `event_id` DESC LIMIT 1 FOR UPDATE;
  IF v_prev IS NULL THEN SET v_prev = REPEAT('0', 64); END IF;

  -- 业务幂等：同三元组、同事件类型、同 _idem 已落库则不重复追加，也不占 biz_seq
  IF p_dedup_key IS NOT NULL AND p_dedup_key <> '' THEN
    IF EXISTS (SELECT 1 FROM `t_audit_log`
                WHERE `user_id` = p_user AND `session_id` = p_session AND `trace_id` = p_trace
                  AND `event_type` = p_event_type
                  AND JSON_UNQUOTE(JSON_EXTRACT(`payload_json`, '$._idem')) = p_dedup_key) THEN
      ROLLBACK;
      DO RELEASE_LOCK('onto_audit_log_append');
      SET v_lock = 0;
      SELECT 0 AS `event_id_`, 0 AS `biz_seq_`, '' AS `row_hash_`;
      LEAVE sp_event_append_body;
    END IF;
  END IF;

  SELECT COALESCE(MAX(`biz_seq`), 0) + 1 INTO v_seq FROM `t_audit_log`
    WHERE `user_id` = p_user AND `session_id` = p_session AND `trace_id` = p_trace;

  SET v_ts = NOW(3);
  SET v_hash = SHA2(CONCAT_WS('|', v_prev, p_user, p_session, p_trace, v_seq,
      p_event_type, DATE_FORMAT(v_ts, '%Y-%m-%d %H:%i:%s.%f'), p_payload), 256);

  INSERT INTO `t_audit_log`
      (`user_id`, `session_id`, `trace_id`, `biz_seq`, `event_type`, `occurred_at`,
       `prev_hash`, `row_hash`, `payload_json`)
  VALUES
      (p_user, p_session, p_trace, v_seq, p_event_type, v_ts, v_prev, v_hash, p_payload);

  SET v_eid = LAST_INSERT_ID();
  COMMIT;
  DO RELEASE_LOCK('onto_audit_log_append');
  SET v_lock = 0;

  SELECT v_eid AS `event_id_`, v_seq AS `biz_seq_`, v_hash AS `row_hash_`;
  END sp_event_append_body;
END$$
DELIMITER ;

-- ---------- 触发器（整表只追加） ----------
DROP TRIGGER IF EXISTS `trg_audit_log_no_update`;
DROP TRIGGER IF EXISTS `trg_audit_log_no_delete`;
DELIMITER $$
CREATE DEFINER=`root`@`localhost` TRIGGER `trg_audit_log_no_update` BEFORE UPDATE ON `t_audit_log`
FOR EACH ROW
BEGIN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUDIT_APPEND_ONLY: t_audit_log forbids UPDATE';
END$$
DELIMITER ;

DELIMITER $$
CREATE DEFINER=`root`@`localhost` TRIGGER `trg_audit_log_no_delete` BEFORE DELETE ON `t_audit_log`
FOR EACH ROW
BEGIN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUDIT_APPEND_ONLY: t_audit_log forbids DELETE';
END$$
DELIMITER ;
