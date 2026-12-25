-- 新口径自校验 SQL（MySQL 5.7，面向 t_audit_log 统一留痕表）
-- 判据：平台库 3 表行数可核对；bad_rowhash=0；chain_broken=0；first_prev_zero=1；seq_gap=0
-- 执行：
--   java -Dfile.encoding=UTF-8 -jar onto\app\onto_admin.jar db-run --file onto\db\seed\04-verify.sql --database onto --user root

SELECT '=== 1. 表行数 ===' AS section;

SELECT 't_audit_log' AS tbl, COUNT(*) AS rows_now FROM t_audit_log
UNION ALL SELECT 't_user_token', COUNT(*) FROM t_user_token
UNION ALL SELECT 't_gate_config', COUNT(*) FROM t_gate_config;

SELECT '=== 2. 行哈希重算（不一致期望 0）===' AS section;
SELECT COUNT(*) AS bad_rowhash FROM t_audit_log t
WHERE t.row_hash <> SHA2(CONCAT_WS('|', t.prev_hash, t.user_id, t.session_id, t.trace_id,
 t.biz_seq, t.event_type, DATE_FORMAT(t.occurred_at, '%Y-%m-%d %H:%i:%s.%f'), t.payload_json), 256);

SELECT '=== 3. 链衔接（断链期望 0；按 event_id 相关子查询取前行）===' AS section;
SELECT COUNT(*) AS chain_broken FROM t_audit_log q
WHERE q.prev_hash <> COALESCE(
  (SELECT p.row_hash FROM t_audit_log p WHERE p.event_id < q.event_id ORDER BY p.event_id DESC LIMIT 1),
  REPEAT('0', 64));

SELECT '=== 4. 链首全零（期望 1）===' AS section;
-- 空表（尚未写入任何事件）视为通过，输出 1
SELECT COALESCE((SELECT prev_hash FROM t_audit_log ORDER BY event_id LIMIT 1) = REPEAT('0', 64), 1) AS first_prev_zero;

SELECT '=== 5. 业务序号连续性（缺口期望 0）===' AS section;
SELECT COUNT(*) AS seq_gap FROM (
  SELECT user_id, session_id, trace_id
  FROM t_audit_log
  GROUP BY user_id, session_id, trace_id
  HAVING MIN(biz_seq) <> 1 OR COUNT(*) <> MAX(biz_seq)
) g;
