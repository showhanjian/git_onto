-- ============================================================
-- 单库 onto 四账号创建（T1-1）
-- 口令占位符 {{*_PASSWORD}} 由 onto/scripts/apply_grants.py
-- 从本地 onto/conf/db.env（不入库）注入；本文件不含真实口令。
-- 账号 host 统一 '%'，与完成标准 SHOW GRANTS FOR ...@'%' 对齐。
-- 此时仅建账号（USAGE 级），表级授权见 00-grants-tables.sql（T1-2 建表后执行）。
-- ============================================================

CREATE DATABASE IF NOT EXISTS onto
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
