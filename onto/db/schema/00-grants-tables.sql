-- ============================================================
-- 单库 onto 表级授权（T1-2 建表后执行；N2：库名参数化，可同时授权 onto 与 onto_test）
-- 严格按 design §9.1 表级授权矩阵，禁止 ON <schema>.* / ALL / DDL。
-- 占位符 {{ONTO_SCHEMA}} 由 onto/scripts/apply_grants.py 渲染；执行经 onto-admin db-run。
-- ============================================================

-- 业务 6 表：t_project / t_event / t_voucher / t_ext_fact / t_action_log / bkn_project_test
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{ONTO_SCHEMA}}`.t_project        TO 'onto_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{ONTO_SCHEMA}}`.t_event          TO 'onto_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{ONTO_SCHEMA}}`.t_voucher        TO 'onto_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{ONTO_SCHEMA}}`.t_ext_fact       TO 'onto_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{ONTO_SCHEMA}}`.t_action_log     TO 'onto_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{ONTO_SCHEMA}}`.bkn_project_test TO 'onto_app'@'%';

GRANT SELECT ON `{{ONTO_SCHEMA}}`.t_project        TO 'onto_ro'@'%';
GRANT SELECT ON `{{ONTO_SCHEMA}}`.t_event          TO 'onto_ro'@'%';
GRANT SELECT ON `{{ONTO_SCHEMA}}`.t_voucher        TO 'onto_ro'@'%';
GRANT SELECT ON `{{ONTO_SCHEMA}}`.t_ext_fact       TO 'onto_ro'@'%';
GRANT SELECT ON `{{ONTO_SCHEMA}}`.t_action_log     TO 'onto_ro'@'%';
GRANT SELECT ON `{{ONTO_SCHEMA}}`.bkn_project_test TO 'onto_ro'@'%';

-- 治理 4 表：t_user_token / t_query_role / t_gate_config / t_authz_scope
-- t_user_token 含 token_jti 敏感列，仅 onto_gov_app 可见（A3 负向用例）
GRANT SELECT ON `{{ONTO_SCHEMA}}`.t_user_token    TO 'onto_gov_app'@'%';
GRANT SELECT ON `{{ONTO_SCHEMA}}`.t_query_role    TO 'onto_gov_app'@'%';
GRANT SELECT ON `{{ONTO_SCHEMA}}`.t_gate_config   TO 'onto_gov_app'@'%';
GRANT SELECT ON `{{ONTO_SCHEMA}}`.t_authz_scope   TO 'onto_gov_app'@'%';

-- 审计 3 表：t_query_log / t_audit_head / t_audit_anchor
-- 只读；写入须经 sp_audit_append（SECURITY DEFINER），不授 DML 直写
GRANT SELECT ON `{{ONTO_SCHEMA}}`.t_query_log     TO 'onto_audit_app'@'%';
GRANT SELECT ON `{{ONTO_SCHEMA}}`.t_audit_head    TO 'onto_audit_app'@'%';
GRANT SELECT ON `{{ONTO_SCHEMA}}`.t_audit_anchor  TO 'onto_audit_app'@'%';
GRANT EXECUTE ON PROCEDURE `{{ONTO_SCHEMA}}`.sp_audit_append TO 'onto_audit_app'@'%';
-- sp_audit_anchor 不授任何应用账号（防伪造锚点）
