-- T1-3 历史数据回灌 — 审计 3 表（源 pmg_audit → onto）
-- 关键：t_query_log 按 seq 升序原文回灌，created_at / slots_json / scope_json / sparql_final 字节不变
--       prev_hash / row_hash 原样保留（不重算哈希）
--       t_audit_head 链头种子直接取旧库 last_seq/last_hash（不重算）；t_audit_anchor 原文迁移
-- 2026-12-19 回灌前 onto 13 表全空；回灌后执行 04-verify.sql 做 C7/C8 与逐字段比对
USE onto;

INSERT INTO onto.t_query_log
SELECT * FROM pmg_audit.t_query_log WHERE NOT EXISTS (SELECT 1 FROM onto.t_query_log) ORDER BY seq;

INSERT INTO onto.t_audit_head
SELECT * FROM pmg_audit.t_audit_head WHERE NOT EXISTS (SELECT 1 FROM onto.t_audit_head) ORDER BY id;

INSERT INTO onto.t_audit_anchor
SELECT * FROM pmg_audit.t_audit_anchor WHERE NOT EXISTS (SELECT 1 FROM onto.t_audit_anchor) ORDER BY anchor_day;
