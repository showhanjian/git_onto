-- ============================================================
-- 两账号创建（平台库 onto → onto_app；业务库 pmg → pmg_app）
-- 占位符 {{ONTO_SCHEMA}} / {{ONTO_APP_PASSWORD}} / {{PMG_APP_PASSWORD}} 由 onto/scripts/apply_grants.py 渲染后经 onto_admin db-run 执行；
-- 本文件不含真实口令；账号 host 统一 '%'。
-- 此时仅建库与账号（USAGE 级），表级授权见 00-grants-tables.sql（建表后执行）。
-- 重复执行会重置两账号授权（REVOKE ALL），再由 00-grants-tables.sql 精确授予；
-- 旧账号 onto_ro / onto_gov_app / onto_audit_app 一并 DROP（不可恢复）。
-- ============================================================

CREATE DATABASE IF NOT EXISTS `{{ONTO_SCHEMA}}`
  CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;

CREATE USER IF NOT EXISTS 'onto_app'@'%' IDENTIFIED BY '{{ONTO_APP_PASSWORD}}';
CREATE USER IF NOT EXISTS 'pmg_app'@'%'  IDENTIFIED BY '{{PMG_APP_PASSWORD}}';

-- 重复执行时同步口令（幂等）
ALTER USER 'onto_app'@'%' IDENTIFIED BY '{{ONTO_APP_PASSWORD}}';
ALTER USER 'pmg_app'@'%'  IDENTIFIED BY '{{PMG_APP_PASSWORD}}';

-- 清空既有授权（避免历史跨界授权残留），随后由 00-grants-tables.sql 重建
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'onto_app'@'%';
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'pmg_app'@'%';

-- 收拢账号：旧只读/治理/审计账号不再使用
DROP USER IF EXISTS 'onto_ro'@'%';
DROP USER IF EXISTS 'onto_gov_app'@'%';
DROP USER IF EXISTS 'onto_audit_app'@'%';
