-- N2：历史数据回灌/迁移后的数据库自校验 SQL（适配远端 MySQL 5.7，去库名前缀与窗口函数）
-- 判据：13 表行数可核对；bad_rowhash=0；chain_broken=0；head_match=1；head_seq_match=1
-- 执行（root 口令经环境变量 DB_ROOT_PASSWORD 提供，不写入仓库）：
--   $env:DB_ROOT_PASSWORD = "<root口令>"
--   java -Dfile.encoding=UTF-8 -jar onto\app\onto_admin.jar db-run --file onto\db\seed\04-verify.sql --database onto --user root
-- 历史 T1-3 跨库源对照（pmg/pmg_gov/pmg_audit）已归档于迁移记录；本文件面向单库 onto。

SELECT '=== 1. 13 表现状行数 ===' AS section;

SELECT 'bkn_project_test' AS tbl, COUNT(*) AS rows_now FROM bkn_project_test
UNION ALL SELECT 't_action_log', COUNT(*) FROM t_action_log
UNION ALL SELECT 't_audit_anchor', COUNT(*) FROM t_audit_anchor
UNION ALL SELECT 't_audit_head', COUNT(*) FROM t_audit_head
UNION ALL SELECT 't_authz_scope', COUNT(*) FROM t_authz_scope
UNION ALL SELECT 't_event', COUNT(*) FROM t_event
UNION ALL SELECT 't_ext_fact', COUNT(*) FROM t_ext_fact
UNION ALL SELECT 't_gate_config', COUNT(*) FROM t_gate_config
UNION ALL SELECT 't_project', COUNT(*) FROM t_project
UNION ALL SELECT 't_query_log', COUNT(*) FROM t_query_log
UNION ALL SELECT 't_query_role', COUNT(*) FROM t_query_role
UNION ALL SELECT 't_user_token', COUNT(*) FROM t_user_token
UNION ALL SELECT 't_voucher', COUNT(*) FROM t_voucher;

SELECT '=== 2. C8 行哈希重算（不一致期望 0）===' AS section;
SELECT COUNT(*) AS bad_rowhash FROM t_query_log t
WHERE t.row_hash <> SHA2(CONCAT_WS('|',t.prev_hash,t.event_type,t.request_id,t.user_id,t.role,
 COALESCE(t.template_id,''),COALESCE(t.slots_json,''),COALESCE(t.sparql_final,''),
 COALESCE(t.decision,''),COALESCE(t.row_count,''),
 DATE_FORMAT(t.created_at,'%Y-%m-%d %H:%i:%s.%f')),256);

SELECT '=== 3. C7 链衔接（断链期望 0；MySQL 5.7 无窗口函数，按 seq 相关子查询取前行）===' AS section;
SELECT COUNT(*) AS chain_broken FROM t_query_log q
WHERE q.prev_hash <> COALESCE(
  (SELECT p.row_hash FROM t_query_log p WHERE p.seq < q.seq ORDER BY p.seq DESC LIMIT 1),
  REPEAT('0',64));

SELECT '=== 4. 链头种子与末行一致性 ===' AS section;
SELECT id,last_seq,last_hash FROM t_audit_head;
SELECT (SELECT row_hash FROM t_query_log ORDER BY seq DESC LIMIT 1)
     = (SELECT last_hash FROM t_audit_head WHERE id=1) AS head_match;
SELECT (SELECT MAX(seq) FROM t_query_log)
     = (SELECT last_seq FROM t_audit_head WHERE id=1) AS head_seq_match;
