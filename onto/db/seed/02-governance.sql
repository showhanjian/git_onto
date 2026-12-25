-- 历史数据回灌 — 运行依赖 2 表（源 pmg_gov → onto）
-- 库内直导，token_jti 等敏感列按原文迁移；平台库为库级访问权
USE onto;

INSERT INTO onto.t_user_token
SELECT * FROM pmg_gov.t_user_token WHERE NOT EXISTS (SELECT 1 FROM onto.t_user_token) ORDER BY user_id;

INSERT INTO onto.t_gate_config
SELECT * FROM pmg_gov.t_gate_config WHERE NOT EXISTS (SELECT 1 FROM onto.t_gate_config) ORDER BY cfg_key;
