-- ============================================================
-- 两账号授权（平台库 → onto_app；业务库 → pmg_app）
--   onto_app：{{PLAT_SCHEMA}} 库级访问权（SELECT/INSERT/UPDATE/DELETE/EXECUTE，不含 DDL）
--   pmg_app ：{{BIZ_SCHEMA}} 三张业务事实表读写（t_project / t_event / t_voucher）
--   两账号互不跨界：onto_app 无业务库授权；pmg_app 无平台库授权。
-- 占位符 {{BIZ_SCHEMA}} / {{PLAT_SCHEMA}} 由 onto/scripts/apply_grants.py 渲染
-- ============================================================

-- ---------- 平台库 {{PLAT_SCHEMA}}：onto_app 库级访问权 ----------
GRANT SELECT, INSERT, UPDATE, DELETE, EXECUTE ON `{{PLAT_SCHEMA}}`.* TO 'onto_app'@'%';

-- ---------- 业务库 {{BIZ_SCHEMA}}：pmg_app 三业务表读写 ----------
-- 写路径：onto_connectors（BizFactWriter）与 onto_actions 的 A-01 建档；读路径：Ontop VKG 投影
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{BIZ_SCHEMA}}`.t_project TO 'pmg_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{BIZ_SCHEMA}}`.t_event   TO 'pmg_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `{{BIZ_SCHEMA}}`.t_voucher TO 'pmg_app'@'%';
