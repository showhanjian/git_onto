-- =============================================================
-- T2 闸门（v2 精简版）：角色准入 + 事前登记 + 只追加留痕
--   pmg_gov   主体、角色准入、闸门配置（范围开关保留，默认关）
--   pmg_audit 事前登记(register) / 结果(result)，哈希链，只追加
-- 账号：pmg_ro(业务只读) / pmg_gov_app(治理只读) / pmg_audit_app(只能调过程)
-- 执行：root@pmg-mysql；从 v1 迁移先跑 00-reset-v2.sql
-- =============================================================

CREATE DATABASE IF NOT EXISTS pmg_gov   DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS pmg_audit DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;

-- -------------------------------------------------------------
-- 1 治理配置
-- -------------------------------------------------------------
USE pmg_gov;

-- 登录态 → 用户/角色。角色只在服务端解析，绝不接受请求体自报
CREATE TABLE IF NOT EXISTS t_user_token (
  user_id      VARCHAR(64)  NOT NULL COMMENT '业务用户工号',
  display_name VARCHAR(64)  NOT NULL,
  role         VARCHAR(32)  NOT NULL COMMENT 'pm:role-A / role-B / role-cashier / role-auditor',
  org_code     VARCHAR(32)  NOT NULL COMMENT '所属机构',
  token_jti    VARCHAR(64)  NOT NULL COMMENT '令牌唯一标识，等值检索',
  status       ENUM('active','disabled') NOT NULL DEFAULT 'active',
  PRIMARY KEY (user_id),
  UNIQUE KEY uk_jti (token_jti)
) ENGINE=InnoDB COMMENT='T2 主体：登录态映射';

-- 角色准入：只有 can_query=1 的角色可发起业务查询
-- onto_local 显式记录与本体命名的映射，避免配置与语义两张皮
CREATE TABLE IF NOT EXISTS t_query_role (
  role       VARCHAR(32) NOT NULL,
  onto_local VARCHAR(32) NOT NULL COMMENT '本体个体本地名（v4: role-owner / role-manager）',
  label      VARCHAR(32) NOT NULL,
  can_query  TINYINT(1)  NOT NULL DEFAULT 0,
  can_audit  TINYINT(1)  NOT NULL DEFAULT 0,
  PRIMARY KEY (role)
) ENGINE=InnoDB COMMENT='角色准入白名单';

-- 闸门运行参数：行级范围默认关闭，开启即按 t_authz_scope 注入
CREATE TABLE IF NOT EXISTS t_gate_config (
  cfg_key   VARCHAR(32) NOT NULL,
  cfg_value VARCHAR(64) NOT NULL,
  PRIMARY KEY (cfg_key)
) ENGINE=InnoDB COMMENT='闸门运行参数';

-- 数据范围（v2 默认不使用；保留结构，scope_mode=on 时生效）
CREATE TABLE IF NOT EXISTS t_authz_scope (
  principal_type ENUM('user','role') NOT NULL,
  principal_id   VARCHAR(64) NOT NULL,
  project_code   VARCHAR(32) NOT NULL,
  granted_by     VARCHAR(64) NOT NULL,
  granted_at     DATETIME NOT NULL,
  PRIMARY KEY (principal_type, principal_id, project_code),
  KEY idx_code (project_code)
) ENGINE=InnoDB COMMENT='T2 数据范围（预留，v2 默认关闭）';

-- -------------------------------------------------------------
-- 2 审计留痕
-- -------------------------------------------------------------
USE pmg_audit;

CREATE TABLE IF NOT EXISTS t_query_log (
  seq             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  event_type      ENUM('register','result') NOT NULL COMMENT 'v2：先登记后执行',
  request_id      CHAR(26) NOT NULL COMMENT '登记号 reg_no，对调用方可见',
  user_id         VARCHAR(64) NOT NULL,
  role            VARCHAR(32) NOT NULL,
  template_id     VARCHAR(32) DEFAULT NULL,
  slots_json      JSON DEFAULT NULL,
  scope_json      JSON DEFAULT NULL COMMENT 'scope_mode=on 时的授权域摘要',
  intent_text     VARCHAR(512) DEFAULT NULL,
  sparql_final    MEDIUMTEXT DEFAULT NULL COMMENT '实际执行串，唯一可复核依据',
  decision        ENUM('allow','deny') DEFAULT NULL,
  deny_reason     VARCHAR(128) DEFAULT NULL,
  http_status     SMALLINT DEFAULT NULL,
  row_count       INT DEFAULT NULL,
  result_digest   CHAR(64) DEFAULT NULL COMMENT '结果集摘要，不落结果数据',
  elapsed_ms      INT DEFAULT NULL,
  mapping_version VARCHAR(32) DEFAULT NULL,
  onto_version    VARCHAR(32) DEFAULT NULL,
  client_ip       VARCHAR(45) DEFAULT NULL,
  created_at      DATETIME(3) NOT NULL,
  prev_hash       CHAR(64) NOT NULL,
  row_hash        CHAR(64) NOT NULL,
  PRIMARY KEY (seq),
  KEY idx_request (request_id),
  KEY idx_user_time (user_id, created_at),
  KEY idx_decision (decision, created_at)
) ENGINE=InnoDB COMMENT='T2 留痕：register/result 成对，只追加，禁 UPDATE/DELETE';

-- 链头：单行，串行化追加
CREATE TABLE IF NOT EXISTS t_audit_head (
  id        TINYINT UNSIGNED NOT NULL,
  last_seq  BIGINT UNSIGNED NOT NULL,
  last_hash CHAR(64) NOT NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB COMMENT='哈希链链头（唯一可变对象，仅过程内改）';

INSERT IGNORE INTO t_audit_head (id, last_seq, last_hash)
VALUES (1, 0, REPEAT('0', 64));

-- 每日锚定：把当日尾哈希固化，供离线核对
CREATE TABLE IF NOT EXISTS t_audit_anchor (
  anchor_day  DATE NOT NULL,
  last_seq    BIGINT UNSIGNED NOT NULL,
  last_hash   CHAR(64) NOT NULL,
  anchored_at DATETIME(3) NOT NULL,
  PRIMARY KEY (anchor_day)
) ENGINE=InnoDB COMMENT='每日链尾锚定';

-- -------------------------------------------------------------
-- 3 只追加：触发器 + 无写权限双保险
-- -------------------------------------------------------------
DROP TRIGGER IF EXISTS trg_query_log_no_update;
DROP TRIGGER IF EXISTS trg_query_log_no_delete;

DELIMITER //
CREATE TRIGGER trg_query_log_no_update BEFORE UPDATE ON t_query_log
FOR EACH ROW
BEGIN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUDIT_APPEND_ONLY: t_query_log forbids UPDATE';
END//

CREATE TRIGGER trg_query_log_no_delete BEFORE DELETE ON t_query_log
FOR EACH ROW
BEGIN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUDIT_APPEND_ONLY: t_query_log forbids DELETE';
END//
DELIMITER ;

-- -------------------------------------------------------------
-- 4 唯一写入口：存储过程（应用账号无表级 INSERT 权限）
-- -------------------------------------------------------------
DROP PROCEDURE IF EXISTS sp_audit_append;

DELIMITER //
CREATE PROCEDURE sp_audit_append(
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
  -- 行锁串行化，保证链序与 seq 一致
  SELECT last_hash INTO v_prev FROM t_audit_head WHERE id = 1 FOR UPDATE;
  SET v_ts = NOW(3);
  -- 规范化串：verifier 用同一表达式复算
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
END//
DELIMITER ;

DROP PROCEDURE IF EXISTS sp_audit_anchor;
DELIMITER //
CREATE PROCEDURE sp_audit_anchor()
BEGIN
  INSERT INTO t_audit_anchor (anchor_day, last_seq, last_hash, anchored_at)
  SELECT CURDATE(), last_seq, last_hash, NOW(3) FROM t_audit_head WHERE id = 1
  ON DUPLICATE KEY UPDATE
    last_seq = VALUES(last_seq), last_hash = VALUES(last_hash), anchored_at = VALUES(anchored_at);
END//
DELIMITER ;

-- -------------------------------------------------------------
-- 5 账号与权限
-- -------------------------------------------------------------
CREATE USER IF NOT EXISTS 'pmg_ro'@'%'         IDENTIFIED BY 'pmg_ro_2026';
CREATE USER IF NOT EXISTS 'pmg_gov_app'@'%'    IDENTIFIED BY 'pmg_gov_2026';
CREATE USER IF NOT EXISTS 'pmg_audit_app'@'%'  IDENTIFIED BY 'pmg_audit_2026';

GRANT SELECT ON pmg.*       TO 'pmg_ro'@'%';
GRANT SELECT ON pmg_gov.*   TO 'pmg_gov_app'@'%';
-- 审计账号：只有过程执行权与查询权，没有 INSERT/UPDATE/DELETE
GRANT SELECT ON pmg_audit.* TO 'pmg_audit_app'@'%';
GRANT EXECUTE ON PROCEDURE pmg_audit.sp_audit_append TO 'pmg_audit_app'@'%';
GRANT EXECUTE ON PROCEDURE pmg_audit.sp_audit_anchor TO 'pmg_audit_app'@'%';

FLUSH PRIVILEGES;

-- -------------------------------------------------------------
-- 6 种子：角色准入与登录态
-- -------------------------------------------------------------
USE pmg_gov;

INSERT INTO t_query_role (role, onto_local, label, can_query, can_audit) VALUES
  ('role-A',       'role-owner',   '项目负责人', 1, 0),
  ('role-B',       'role-manager', '管理者',     1, 0),
  ('role-cashier', 'role-cashier', '出纳',       0, 0),
  ('role-auditor', 'role-auditor', '审计员',     0, 1)
ON DUPLICATE KEY UPDATE
  onto_local = VALUES(onto_local), label = VALUES(label),
  can_query = VALUES(can_query), can_audit = VALUES(can_audit);

INSERT INTO t_gate_config (cfg_key, cfg_value) VALUES
  ('scope_mode',  'off'),
  ('max_rows',    '200'),
  ('reg_ttl_sec', '300')
ON DUPLICATE KEY UPDATE cfg_value = VALUES(cfg_value);

INSERT INTO t_user_token (user_id, display_name, role, org_code, token_jti, status) VALUES
  ('u-owner01',   '张项目', 'role-A',       '260385', 'jti-owner01-a1b2c3', 'active'),
  ('u-manager01', '李管理', 'role-B',       '260385', 'jti-mgr01-d4e5f6',   'active'),
  ('u-cashier01', '王出纳', 'role-cashier', '260385', 'jti-cash01-g7h8i9',  'active'),
  ('u-audit01',   '赵审计', 'role-auditor', '000000', 'jti-audit01-j1k2l3', 'active')
ON DUPLICATE KEY UPDATE
  display_name = VALUES(display_name), role = VALUES(role),
  token_jti = VALUES(token_jti), status = VALUES(status);

-- -------------------------------------------------------------
-- 7 登记状态视图（不存状态字段，由事件推导，避免 UPDATE）
-- -------------------------------------------------------------
USE pmg_audit;

CREATE OR REPLACE VIEW v_query_state AS
SELECT r.request_id,
       r.user_id,
       r.role,
       r.template_id,
       LEFT(r.intent_text, 40) AS intent,
       r.created_at AS registered_at,
       x.decision,
       x.row_count,
       x.created_at AS resolved_at,
       CASE
         WHEN x.request_id IS NULL
              AND TIMESTAMPDIFF(SECOND, r.created_at, NOW(3)) <=
                  (SELECT CAST(cfg_value AS UNSIGNED) FROM pmg_gov.t_gate_config WHERE cfg_key='reg_ttl_sec')
           THEN 'registered'
         WHEN x.request_id IS NULL THEN 'expired'
         WHEN x.decision = 'deny' THEN 'denied'
         ELSE 'completed'
       END AS state
FROM t_query_log r
LEFT JOIN t_query_log x
       ON x.request_id = r.request_id AND x.event_type = 'result'
WHERE r.event_type = 'register';
