-- =============================================================
-- 身份对齐：角色名与本体 RoleValue 一致（2026-12-14）
--
-- 背景：原型早期的身份表用了 role-cashier / role-auditor，并借
--       t_query_role.onto_local 映射到 role-owner / role-manager ——
--       这些个体在本体 v4 里并不存在。本体实际只有四个角色：
--         role-A（项目负责人）/ role-B（管理者）/ role-C（出纳）/ role-system（系统）
-- 处置：以本体为准，改数据不改本体；判定权交给本体策略（T3 ODRL / T2 取 A-14 permission）
--
-- 执行：docker exec -i pmg-mysql mariadb -uroot -ppmg123 < graphdb/t2/03-identity-align.sql
-- =============================================================

USE pmg_gov;

-- 1 角色名对齐本体
UPDATE t_user_token SET role='role-C' WHERE role='role-cashier';

-- 2 本体中不存在的角色一律停用（不是删：保留历史，禁用登录态）
UPDATE t_user_token
   SET status='disabled'
 WHERE role NOT IN ('role-A','role-B','role-C','role-system');

-- 3 角色准入表降级为「历史的可查清单」：授权权威改为本体 A-14 的 permission
--    这里同步一次数值，只为让旧 PoC 的对照输出不与新口径互相矛盾
UPDATE t_query_role SET can_query=1 WHERE role IN ('role-A','role-B','role-C');
UPDATE t_query_role SET can_query=0 WHERE role NOT IN ('role-A','role-B','role-C');
ALTER TABLE t_query_role COMMENT='已降级：查询许可权威改为本体 A-14 的 odrl:permission，本表仅留历史对照';

-- 4 核对
SELECT user_id, display_name, role, status, token_jti FROM t_user_token ORDER BY user_id;
SELECT role, onto_local, label, can_query FROM t_query_role ORDER BY role;
