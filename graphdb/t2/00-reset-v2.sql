-- =============================================================
-- v2 精简版一次性迁移：清空 v1 审计链与旧授权表
-- 前置：v1 审计链已归档到 graphdb/t2/audit-v1-export.sql
-- 说明：v1 的事件名是 attempt，v2 改为 register；角色模型由
--       「属性组 + 模板 ACL + 范围注入」收敛为「两角色准入」。
-- 执行一次后，再跑 01-governance.sql 建 v2 结构。
-- =============================================================

USE pmg_audit;
DROP TABLE IF EXISTS t_query_log_demo;
DROP TABLE IF EXISTS t_query_log;
DROP TABLE IF EXISTS t_audit_head;
DROP TABLE IF EXISTS t_audit_anchor;

USE pmg_gov;
DROP TABLE IF EXISTS t_role_group;
DROP TABLE IF EXISTS t_role_template;
DROP TABLE IF EXISTS t_query_role;
DROP TABLE IF EXISTS t_gate_config;

-- v1 的范围种子基于 role-owner/role-manager，v2 角色已改名，旧数据作废
TRUNCATE TABLE t_authz_scope;
