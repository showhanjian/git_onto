-- T1-3 回灌后校验 SQL 部分：行数核对 + C7/C8 哈希链自校验 + 链头种子一致性
-- 逐字段字节级 diff 见 onto/scripts/verify_seed.py（--raw 导出比对；EXCEPT 在 bin 列上触发 1271，故不采用）
-- 判据：src_rows=dst_rows（全部 13 表）；bad_rowhash=0；chain_broken=0；head_match=1
-- 执行：docker exec -i pmg-mysql mariadb -uroot -ppmg123 --table < onto/db/seed/04-verify.sql

SELECT '=== 1. 13 表行数核对（源 vs onto）===' AS section;

SELECT 't_project' AS tbl,(SELECT COUNT(*) FROM pmg.t_project) src_rows,(SELECT COUNT(*) FROM onto.t_project) dst_rows
UNION ALL SELECT 't_event',(SELECT COUNT(*) FROM pmg.t_event),(SELECT COUNT(*) FROM onto.t_event)
UNION ALL SELECT 't_voucher',(SELECT COUNT(*) FROM pmg.t_voucher),(SELECT COUNT(*) FROM onto.t_voucher)
UNION ALL SELECT 't_ext_fact',(SELECT COUNT(*) FROM pmg.t_ext_fact),(SELECT COUNT(*) FROM onto.t_ext_fact)
UNION ALL SELECT 't_action_log',(SELECT COUNT(*) FROM pmg.t_action_log),(SELECT COUNT(*) FROM onto.t_action_log)
UNION ALL SELECT 'bkn_project_test',(SELECT COUNT(*) FROM pmg.bkn_project_test),(SELECT COUNT(*) FROM onto.bkn_project_test)
UNION ALL SELECT 't_user_token',(SELECT COUNT(*) FROM pmg_gov.t_user_token),(SELECT COUNT(*) FROM onto.t_user_token)
UNION ALL SELECT 't_query_role',(SELECT COUNT(*) FROM pmg_gov.t_query_role),(SELECT COUNT(*) FROM onto.t_query_role)
UNION ALL SELECT 't_gate_config',(SELECT COUNT(*) FROM pmg_gov.t_gate_config),(SELECT COUNT(*) FROM onto.t_gate_config)
UNION ALL SELECT 't_authz_scope',(SELECT COUNT(*) FROM pmg_gov.t_authz_scope),(SELECT COUNT(*) FROM onto.t_authz_scope)
UNION ALL SELECT 't_query_log',(SELECT COUNT(*) FROM pmg_audit.t_query_log),(SELECT COUNT(*) FROM onto.t_query_log)
UNION ALL SELECT 't_audit_head',(SELECT COUNT(*) FROM pmg_audit.t_audit_head),(SELECT COUNT(*) FROM onto.t_audit_head)
UNION ALL SELECT 't_audit_anchor',(SELECT COUNT(*) FROM pmg_audit.t_audit_anchor),(SELECT COUNT(*) FROM onto.t_audit_anchor);

SELECT '=== 2. C8 行哈希重算（不一致期望 0）===' AS section;
SELECT COUNT(*) AS bad_rowhash FROM onto.t_query_log t
WHERE t.row_hash <> SHA2(CONCAT_WS('|',t.prev_hash,t.event_type,t.request_id,t.user_id,t.role,
 COALESCE(t.template_id,''),COALESCE(t.slots_json,''),COALESCE(t.sparql_final,''),
 COALESCE(t.decision,''),COALESCE(t.row_count,''),
 DATE_FORMAT(t.created_at,'%Y-%m-%d %H:%i:%s.%f')),256);

SELECT '=== 3. C7 链衔接（断链期望 0）===' AS section;
SELECT COUNT(*) AS chain_broken FROM
 (SELECT seq,prev_hash,LAG(row_hash) OVER (ORDER BY seq) AS prior FROM onto.t_query_log) x
WHERE x.prev_hash <> COALESCE(x.prior, REPEAT('0',64));

SELECT '=== 4. 链头种子与末行一致性 ===' AS section;
SELECT id,last_seq,last_hash FROM onto.t_audit_head;
SELECT (SELECT row_hash FROM onto.t_query_log ORDER BY seq DESC LIMIT 1)
     = (SELECT last_hash FROM onto.t_audit_head WHERE id=1) AS head_match;
