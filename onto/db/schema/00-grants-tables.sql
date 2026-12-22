-- ============================================================
-- 双库表级授权（分库后：业务库 {{BIZ_SCHEMA}} + 平台库 {{PLAT_SCHEMA}}）
-- 严格按《数据库拆分方案-业务库与平台库》授权矩阵；禁止 ON <schema>.* / ALL / DDL。
-- 占位符 {{BIZ_SCHEMA}} / {{PLAT_SCHEMA}} 由 onto/scripts/apply_grants.py 渲染；
-- 执行经 onto-admin db-run。账号本身为全局用户（见 00-grants.sql），只按库授表级权限。
--
-- 业务库（差异化事实）：t_project / t_event / t_voucher —— VKG 只读投影
--   注：t_ext_fact 经分析归平台库（动力层外部桩回执，非业务权威源）；
--       bkn_project_test 为源系统宽表历史快照，用户决定不纳入业务库，随平台库留存。
-- 平台库（标准化治理/审计底座）：t_ext_fact / t_action_log / 治理 4 表 / 审计 3 表 + 视图 + 过程
-- ============================================================

-- ---------- 业务库 {{BIZ_SCHEMA}} ----------
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{BIZ_SCHEMA}}`.t_project TO 'onto_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{BIZ_SCHEMA}}`.t_event   TO 'onto_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{BIZ_SCHEMA}}`.t_voucher TO 'onto_app'@'%';
GRANT SELECT ON `{{BIZ_SCHEMA}}`.t_project TO 'onto_ro'@'%';
GRANT SELECT ON `{{BIZ_SCHEMA}}`.t_event   TO 'onto_ro'@'%';
GRANT SELECT ON `{{BIZ_SCHEMA}}`.t_voucher TO 'onto_ro'@'%';

-- ---------- 平台库 {{PLAT_SCHEMA}} ----------
-- 动力层外部桩回执 + 动作事件日志（onto_app 读写）
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{PLAT_SCHEMA}}`.t_ext_fact   TO 'onto_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{PLAT_SCHEMA}}`.t_action_log TO 'onto_app'@'%';
GRANT SELECT ON `{{PLAT_SCHEMA}}`.t_ext_fact   TO 'onto_ro'@'%';
GRANT SELECT ON `{{PLAT_SCHEMA}}`.t_action_log TO 'onto_ro'@'%';
-- 源宽表历史快照（不纳入业务库，仅平台库留存）
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{PLAT_SCHEMA}}`.bkn_project_test TO 'onto_app'@'%';
GRANT SELECT ON `{{PLAT_SCHEMA}}`.bkn_project_test TO 'onto_ro'@'%';

-- 治理 4 表：t_user_token / t_query_role / t_gate_config / t_authz_scope
-- t_user_token 含 token_jti 敏感列，仅 onto_gov_app 可见（A3 负向用例）
GRANT SELECT ON `{{PLAT_SCHEMA}}`.t_user_token  TO 'onto_gov_app'@'%';
GRANT SELECT ON `{{PLAT_SCHEMA}}`.t_query_role  TO 'onto_gov_app'@'%';
GRANT SELECT ON `{{PLAT_SCHEMA}}`.t_gate_config TO 'onto_gov_app'@'%';
GRANT SELECT ON `{{PLAT_SCHEMA}}`.t_authz_scope TO 'onto_gov_app'@'%';

-- 审计 3 表：t_query_log / t_audit_head / t_audit_anchor
-- 只读；写入须经 sp_audit_append（SECURITY DEFINER），不授 DML 直写
GRANT SELECT ON `{{PLAT_SCHEMA}}`.t_query_log    TO 'onto_audit_app'@'%';
GRANT SELECT ON `{{PLAT_SCHEMA}}`.t_audit_head   TO 'onto_audit_app'@'%';
GRANT SELECT ON `{{PLAT_SCHEMA}}`.t_audit_anchor TO 'onto_audit_app'@'%';
GRANT EXECUTE ON PROCEDURE `{{PLAT_SCHEMA}}`.sp_audit_append TO 'onto_audit_app'@'%';
-- sp_audit_anchor 不授任何应用账号（防伪造锚点）
