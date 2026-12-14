-- =============================================================
-- 演示/用例身份（同一份身份表，不另建测试库）
--
-- 用途：T3 用例与 demo_t3.py 的 operator 只带 tokenJti，服务端据此解析角色；
--       这些行让「id → 角色」的映射在库里可见、可改、可审，而不是写死在测试里。
-- 令牌命名：jti-<user_id>-test（仅本地环境；生产由登录态签发）
--
-- 执行：docker exec -i pmg-mysql mariadb -uroot -ppmg123 < graphdb/t2/04-identities-demo.sql
-- =============================================================

USE pmg_gov;

INSERT INTO t_user_token (user_id, display_name, role, org_code, token_jti, status) VALUES
  ('fzr01',    '负责人01', 'role-A', '260385', 'jti-fzr01-test',     'active'),
  ('fzr02',    '负责人02', 'role-A', '260385', 'jti-fzr02-test',     'active'),
  ('guanli01', '管理者01', 'role-B', '260385', 'jti-guanli01-test',  'active'),
  ('caiwu01',  '财务01',   'role-C', '260385', 'jti-caiwu01-test',   'active'),
  ('caiwu02',  '财务02',   'role-C', '260385', 'jti-caiwu02-test',   'active'),
  ('caiwu03',  '财务03',   'role-C', '260385', 'jti-caiwu03-test',   'active'),
  ('caiwu04',  '财务04',   'role-C', '260385', 'jti-caiwu04-test',   'active'),
  ('caiwu99',  '财务99',   'role-C', '260385', 'jti-caiwu99-test',   'active'),
  ('host01',   '宿主01',   'role-C', '260385', 'jti-host01-test',    'active'),
  ('host02',   '宿主02',   'role-C', '260385', 'jti-host02-test',    'active'),
  ('host03',   '宿主03',   'role-C', '260385', 'jti-host03-test',    'active'),
  ('hostmcp',  '宿主MCP',  'role-C', '260385', 'jti-hostmcp-test',  'active'),
  ('hostmcp2', '宿主MCP2', 'role-B', '260385', 'jti-hostmcp2-test', 'active'),
  ('u-system01','系统账号', 'role-system','260385','jti-system01-test',  'active')
ON DUPLICATE KEY UPDATE
  display_name = VALUES(display_name),
  role         = VALUES(role),
  token_jti    = VALUES(token_jti),
  status       = VALUES(status);

SELECT user_id, display_name, role, status, token_jti FROM t_user_token
 WHERE user_id IN ('fzr01','fzr02','guanli01','caiwu01','caiwu02','caiwu03','caiwu04','caiwu99','host02','host03')
 ORDER BY role, user_id;
