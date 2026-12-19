-- ============================================================
-- 单库 onto 表级授权（T1-2 建表后执行）
-- 严格按 design §9.1 表级授权矩阵，禁止 ON onto.* / ALL / DDL。
-- 前置：onto 库 13 表 + 1 视图 + 2 过程已由 T1-2 建成。
-- 执行：docker exec -i pmg-mysql mariadb -uroot -ppmg123 < 本文件
-- ============================================================

-- 业务 6 表：t_project / t_event / t_voucher / t_ext_fact / t_action_log / bkn_project_test
GRANT SELECT, INSERT, UPDATE, DELETE ON onto.t_project        TO 'onto_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON onto.t_event          TO 'onto_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON onto.t_voucher        TO 'onto_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON onto.t_ext_fact       TO 'onto_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON onto.t_action_log     TO 'onto_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON onto.bkn_project_test TO 'onto_app'@'%';

GRANT SELECT ON onto.t_project        TO 'onto_ro'@'%';
GRANT SELECT ON onto.t_event          TO 'onto_ro'@'%';
GRANT SELECT ON onto.t_voucher        TO 'onto_ro'@'%';
GRANT SELECT ON onto.t_ext_fact       TO 'onto_ro'@'%';
GRANT SELECT ON onto.t_action_log     TO 'onto_ro'@'%';
GRANT SELECT ON onto.bkn_project_test TO 'onto_ro'@'%';

-- 治理 4 表：t_user_token / t_query_role / t_gate_config / t_authz_scope
-- t_user_token 含 token_jti 敏感列，仅 onto_gov_app 可见（A3 负向用例）
GRANT SELECT ON onto.t_user_token    TO 'onto_gov_app'@'%';
GRANT SELECT ON onto.t_query_role    TO 'onto_gov_app'@'%';
GRANT SELECT ON onto.t_gate_config   TO 'onto_gov_app'@'%';
GRANT SELECT ON onto.t_authz_scope   TO 'onto_gov_app'@'%';

-- 审计 3 表：t_query_log / t_audit_head / t_audit_anchor
-- 只读；写入须经 sp_audit_append（SECURITY DEFINER），不授 DML 直写
GRANT SELECT ON onto.t_query_log     TO 'onto_audit_app'@'%';
GRANT SELECT ON onto.t_audit_head    TO 'onto_audit_app'@'%';
GRANT SELECT ON onto.t_audit_anchor  TO 'onto_audit_app'@'%';
GRANT EXECUTE ON PROCEDURE onto.sp_audit_append TO 'onto_audit_app'@'%';
-- sp_audit_anchor 不授任何应用账号（防伪造锚点）
