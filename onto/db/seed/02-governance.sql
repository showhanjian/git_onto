-- T1-3 历史数据回灌 — 治理 4 表（源 pmg_gov → onto）
-- 库内直导，token_jti 等敏感列按原文迁移（T1-2 授权矩阵保证仅 onto_gov_app 可见）
USE onto;

INSERT INTO onto.t_user_token
SELECT * FROM pmg_gov.t_user_token WHERE NOT EXISTS (SELECT 1 FROM onto.t_user_token) ORDER BY user_id;

INSERT INTO onto.t_query_role
SELECT * FROM pmg_gov.t_query_role WHERE NOT EXISTS (SELECT 1 FROM onto.t_query_role) ORDER BY role;

INSERT INTO onto.t_gate_config
SELECT * FROM pmg_gov.t_gate_config WHERE NOT EXISTS (SELECT 1 FROM onto.t_gate_config) ORDER BY cfg_key;

INSERT INTO onto.t_authz_scope
SELECT * FROM pmg_gov.t_authz_scope WHERE NOT EXISTS (SELECT 1 FROM onto.t_authz_scope) ORDER BY principal_type, principal_id, project_code;
