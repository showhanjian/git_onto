-- ============================================================
-- 迁移 04：项目身份改内部序号（2026-12-15）
-- 前置：01-schema.sql 旧结构（v2）且库内有数据
-- 内容：
--   1. t_project    增 id 自增主键；project_code 改可空 + 非空唯一
--   2. t_event      增 project_id，外键改指 t_project(id)
--   3. t_voucher    增 project_id，复合外键改指 t_event(event_no, project_id)
--   4. t_ext_fact   主键 (domain, project_code) → (domain, project_id)；project_code 降为快照可空
--   5. t_action_log project_code → project_id 可空（A-01 建档前出卡无序号）
-- 说明：
--   - 外键依赖顺序：先撤两处旧外键，才能改 t_project.project_code 可空、才能删 t_event 的旧唯一索引
--   - 孤立行（无对应项目的测试残留）：t_ext_fact 4 行删除；t_action_log 保留且 project_id=NULL
--   - 已在 2026-12-15 09:45 的库上实跑通过（49 项目 / 158 事实 / 58 日志）
-- ============================================================
SET NAMES utf8mb4;

-- ---------------- 1. t_project：内部序号作主键 ----------------
ALTER TABLE t_project ADD COLUMN id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT UNIQUE FIRST;
ALTER TABLE t_project ADD UNIQUE KEY uk_project_code (project_code);
ALTER TABLE t_project DROP PRIMARY KEY, ADD PRIMARY KEY (id);
ALTER TABLE t_project DROP INDEX id;

-- ---------------- 2. t_event：加列并回填，先撤旧外键 ----------------
ALTER TABLE t_event ADD COLUMN project_id BIGINT UNSIGNED NULL AFTER event_no;
UPDATE t_event e JOIN t_project p ON p.project_code = e.project_code SET e.project_id = p.id;
ALTER TABLE t_event DROP FOREIGN KEY fk_event_project;

-- t_voucher 的复合外键依赖 t_event 旧唯一索引，先撤
ALTER TABLE t_voucher DROP FOREIGN KEY fk_voucher_event_project;

-- ---------------- 3. t_project：列定义回改 ----------------
ALTER TABLE t_project
  MODIFY COLUMN project_code varchar(64) NULL
    COMMENT 'pm:projectCode | 业务编号，可空；非空唯一；签约完成必填',
  MODIFY COLUMN project_name varchar(256) NOT NULL
    COMMENT 'pm:projectName | 项目名称（支持中文）';
ALTER TABLE t_project COMMENT = '事实层：项目（内部序号 + 22 属性）';

-- ---------------- 4. t_event：切列、重建索引与外键 ----------------
ALTER TABLE t_event DROP INDEX uk_event_no_project, DROP INDEX idx_project_time;
ALTER TABLE t_event DROP COLUMN project_code;
ALTER TABLE t_event MODIFY COLUMN project_id BIGINT UNSIGNED NOT NULL COMMENT 'FK | 锚定 pm:projectHasEvent';
ALTER TABLE t_event
  ADD UNIQUE KEY uk_event_no_project (event_no, project_id),
  ADD KEY idx_project_time (project_id, occurred_at),
  ADD CONSTRAINT fk_event_project FOREIGN KEY (project_id) REFERENCES t_project (id)
    ON UPDATE CASCADE ON DELETE RESTRICT;

-- ---------------- 5. t_voucher：切列、重建索引与外键 ----------------
ALTER TABLE t_voucher ADD COLUMN project_id BIGINT UNSIGNED NULL AFTER voucher_no;
UPDATE t_voucher v JOIN t_project p ON p.project_code = v.project_code SET v.project_id = p.id;
ALTER TABLE t_voucher DROP INDEX idx_event_project, DROP INDEX idx_project;
ALTER TABLE t_voucher DROP COLUMN project_code;
ALTER TABLE t_voucher MODIFY COLUMN project_id BIGINT UNSIGNED NOT NULL COMMENT 'FK | 锚定 pm:projectHasDocument';
ALTER TABLE t_voucher
  ADD KEY idx_project (project_id),
  ADD KEY idx_event_project (event_no, project_id),
  ADD CONSTRAINT fk_voucher_event_project FOREIGN KEY (event_no, project_id)
    REFERENCES t_event (event_no, project_id) ON UPDATE CASCADE ON DELETE RESTRICT;

-- ---------------- 6. t_ext_fact ----------------
ALTER TABLE t_ext_fact ADD COLUMN project_id BIGINT UNSIGNED NULL AFTER domain;
UPDATE t_ext_fact f JOIN t_project p ON p.project_code = f.project_code SET f.project_id = p.id;
DELETE FROM t_ext_fact WHERE project_id IS NULL;
ALTER TABLE t_ext_fact MODIFY COLUMN project_id BIGINT UNSIGNED NOT NULL COMMENT '内部序号（调用键）';
ALTER TABLE t_ext_fact DROP PRIMARY KEY, ADD PRIMARY KEY (domain, project_id);
ALTER TABLE t_ext_fact
  MODIFY COLUMN project_code varchar(64) NULL COMMENT '业务编号快照，可空',
  ADD KEY idx_project (project_id);

-- ---------------- 7. t_action_log ----------------
ALTER TABLE t_action_log ADD COLUMN project_id BIGINT UNSIGNED NULL AFTER action_id;
UPDATE t_action_log l JOIN t_project p ON p.project_code = l.project_code SET l.project_id = p.id;
ALTER TABLE t_action_log DROP INDEX ix_proj, DROP COLUMN project_code;
ALTER TABLE t_action_log
  ADD KEY ix_proj (action_id, project_id, ts),
  MODIFY COLUMN project_id BIGINT UNSIGNED NULL COMMENT '内部序号；A-01 建档前出卡为 NULL';
