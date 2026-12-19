-- T1-3 历史数据回灌 — 业务 6 表（源 pmg → onto）
-- 库内 INSERT ... SELECT 直导：保留 created_at 与 LONGTEXT 原文字节、AUTO_INCREMENT 显式 seq；不重算哈希
-- 回灌顺序遵循外键依赖：t_project → t_event → t_voucher；其余无依赖
-- 幂等：每条 INSERT 带 WHERE NOT EXISTS 守卫，重复执行不产生重复行
USE onto;

INSERT INTO onto.t_project
SELECT * FROM pmg.t_project WHERE NOT EXISTS (SELECT 1 FROM onto.t_project) ORDER BY id;

INSERT INTO onto.t_event
SELECT * FROM pmg.t_event WHERE NOT EXISTS (SELECT 1 FROM onto.t_event) ORDER BY occurred_at, event_no;

INSERT INTO onto.t_voucher
SELECT * FROM pmg.t_voucher WHERE NOT EXISTS (SELECT 1 FROM onto.t_voucher) ORDER BY voucher_no;

INSERT INTO onto.t_ext_fact
SELECT * FROM pmg.t_ext_fact WHERE NOT EXISTS (SELECT 1 FROM onto.t_ext_fact) ORDER BY domain, project_id;

INSERT INTO onto.t_action_log
SELECT * FROM pmg.t_action_log WHERE NOT EXISTS (SELECT 1 FROM onto.t_action_log) ORDER BY log_id;

INSERT INTO onto.bkn_project_test
SELECT * FROM pmg.bkn_project_test WHERE NOT EXISTS (SELECT 1 FROM onto.bkn_project_test) ORDER BY id;
