-- ============================================================
-- 业务库 pmg — CHECK 约束补偿触发器（N2：目标库为 MySQL 5.7）
-- 背景：MySQL 5.7 只解析但不执行 CHECK 约束（01~03 中的 ck_* 会被静默丢弃）；
--      为保持"非法状态写不进库"的数据库层不变量，把业务事实 3 表的 CHECK 改写为
--       BEFORE INSERT / BEFORE UPDATE 触发器（SIGNAL SQLSTATE '45000'，errno 1644）。
-- 错误消息格式：'CHECK_FAILED: <约束名>'，便于上层与测试断言。
-- 导入：onto_admin db-run --file onto/db/schema/04-check-triggers.sql --database pmg（仅业务库；onto 平台库不含业务表）
-- 兼容性：MySQL 5.7 / 8.x 与 MariaDB 10.2+ 均支持 SIGNAL 触发器。
-- ============================================================

DELIMITER $$
CREATE TRIGGER trg_t_project_checks_bi BEFORE INSERT ON t_project
FOR EACH ROW
BEGIN
  IF NEW.project_type IS NOT NULL AND NEW.project_type NOT IN ('ptype-entrust','ptype-general') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_project_type';
  END IF;
  IF NEW.milestone IS NOT NULL AND NEW.milestone NOT IN ('ms-sign','ms-first','ms-accept','ms-final') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_milestone';
  END IF;
  IF NEW.sign_state IS NOT NULL AND NEW.sign_state NOT IN ('state-sign-unsigned','state-sign-signed','state-sign-void') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_sign_state';
  END IF;
  IF NEW.first_state IS NOT NULL AND NEW.first_state NOT IN ('state-first-unpaid','state-first-paid') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_first_state';
  END IF;
  IF NEW.accept_state IS NOT NULL AND NEW.accept_state NOT IN ('state-accept-pending','state-accept-passed') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_accept_state';
  END IF;
  IF NEW.final_state IS NOT NULL AND NEW.final_state NOT IN ('state-final-unpaid','state-final-paid') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_final_state';
  END IF;
END$$
DELIMITER ;

DELIMITER $$
CREATE TRIGGER trg_t_project_checks_bu BEFORE UPDATE ON t_project
FOR EACH ROW
BEGIN
  IF NEW.project_type IS NOT NULL AND NEW.project_type NOT IN ('ptype-entrust','ptype-general') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_project_type';
  END IF;
  IF NEW.milestone IS NOT NULL AND NEW.milestone NOT IN ('ms-sign','ms-first','ms-accept','ms-final') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_milestone';
  END IF;
  IF NEW.sign_state IS NOT NULL AND NEW.sign_state NOT IN ('state-sign-unsigned','state-sign-signed','state-sign-void') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_sign_state';
  END IF;
  IF NEW.first_state IS NOT NULL AND NEW.first_state NOT IN ('state-first-unpaid','state-first-paid') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_first_state';
  END IF;
  IF NEW.accept_state IS NOT NULL AND NEW.accept_state NOT IN ('state-accept-pending','state-accept-passed') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_accept_state';
  END IF;
  IF NEW.final_state IS NOT NULL AND NEW.final_state NOT IN ('state-final-unpaid','state-final-paid') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_final_state';
  END IF;
END$$
DELIMITER ;

DELIMITER $$
CREATE TRIGGER trg_t_event_checks_bi BEFORE INSERT ON t_event
FOR EACH ROW
BEGIN
  IF NEW.event_type NOT IN ('evt-sign','evt-accept','evt-first','evt-final','evt-report') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_event_type';
  END IF;
  IF NEW.action_type NOT IN ('act-register','act-modify','act-complete','act-void') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_action_type';
  END IF;
END$$
DELIMITER ;

DELIMITER $$
CREATE TRIGGER trg_t_event_checks_bu BEFORE UPDATE ON t_event
FOR EACH ROW
BEGIN
  IF NEW.event_type NOT IN ('evt-sign','evt-accept','evt-first','evt-final','evt-report') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_event_type';
  END IF;
  IF NEW.action_type NOT IN ('act-register','act-modify','act-complete','act-void') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_action_type';
  END IF;
END$$
DELIMITER ;

DELIMITER $$
CREATE TRIGGER trg_t_voucher_checks_bi BEFORE INSERT ON t_voucher
FOR EACH ROW
BEGIN
  IF NEW.voucher_type NOT IN ('vtype-contract','vtype-acceptance','vtype-first-invoice','vtype-final-invoice','vtype-report') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_voucher_type';
  END IF;
  IF NEW.belongs_stage IS NOT NULL AND NEW.belongs_stage NOT IN ('stage-sign','stage-first','stage-accept','stage-final','stage-report') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_belongs_stage';
  END IF;
END$$
DELIMITER ;

DELIMITER $$
CREATE TRIGGER trg_t_voucher_checks_bu BEFORE UPDATE ON t_voucher
FOR EACH ROW
BEGIN
  IF NEW.voucher_type NOT IN ('vtype-contract','vtype-acceptance','vtype-first-invoice','vtype-final-invoice','vtype-report') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_voucher_type';
  END IF;
  IF NEW.belongs_stage IS NOT NULL AND NEW.belongs_stage NOT IN ('stage-sign','stage-first','stage-accept','stage-final','stage-report') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHECK_FAILED: ck_belongs_stage';
  END IF;
END$$
DELIMITER ;
