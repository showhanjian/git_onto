-- ============================================================
-- 单库 onto 四账号创建（T1-1；N2：目标库为远端 MySQL 5.7，库名参数化）
-- 占位符 {{ONTO_SCHEMA}} / {{*_PASSWORD}} 由 onto/scripts/apply_grants.py 渲染后经 onto_admin db-run 执行；
-- 本文件不含真实口令；账号 host 统一 '%'（沿用原授权矩阵）。
-- 此时仅建库与账号（USAGE 级），表级授权见 00-grants-tables.sql（建表后执行）。
-- ============================================================

CREATE DATABASE IF NOT EXISTS `{{ONTO_SCHEMA}}`
  CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;

CREATE USER IF NOT EXISTS 'onto_app'@'%' IDENTIFIED BY '{{ONTO_APP_PASSWORD}}';
CREATE USER IF NOT EXISTS 'onto_ro'@'%' IDENTIFIED BY '{{ONTO_RO_PASSWORD}}';
CREATE USER IF NOT EXISTS 'onto_gov_app'@'%' IDENTIFIED BY '{{ONTO_GOV_APP_PASSWORD}}';
CREATE USER IF NOT EXISTS 'onto_audit_app'@'%' IDENTIFIED BY '{{ONTO_AUDIT_APP_PASSWORD}}';

-- 重复执行时同步口令（幂等）
ALTER USER 'onto_app'@'%' IDENTIFIED BY '{{ONTO_APP_PASSWORD}}';
ALTER USER 'onto_ro'@'%' IDENTIFIED BY '{{ONTO_RO_PASSWORD}}';
ALTER USER 'onto_gov_app'@'%' IDENTIFIED BY '{{ONTO_GOV_APP_PASSWORD}}';
ALTER USER 'onto_audit_app'@'%' IDENTIFIED BY '{{ONTO_AUDIT_APP_PASSWORD}}';
