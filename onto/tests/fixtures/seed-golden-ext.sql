-- 服务层金标准外部桩（svc-ext-7311..7314）回执夹具：固定宿主三要素回灌 4 条 external.receipt 基线事件。
-- 背景：t_audit_log 只追加、不提供静态回灌；环境重建后旧栈快照对应的回执行缺失，GET /{domain}/facts/8
--       按三元组隔离查不到回执（404）。本脚本经 sp_event_append 追加，链式哈希与 biz_seq 由过程保证。
-- 口径：三元组 u-owner01 / golden-session / golden-trace（与金标准 headers 一致）；
--       回执值冻结自 2026-12-19 旧栈快照，仅用于外部桩 authoritative 回执契约回归，
--       与业务库 pmg 当前里程碑不联动（外部桩回执独立存储，由外部系统权威回写）。
-- 幂等：过程按 payload._idem = p_dedup_key 去重，故两者同取 GOLDEN-EXT-<domain>；
--       回执展示字段 idemKey 仍保留基线原值（contract/acceptance 为 null）。重复执行不追加新行。
-- 执行：java -Dfile.encoding=UTF-8 -jar onto/app/onto_admin.jar db-run --file onto/tests/fixtures/seed-golden-ext.sql --database onto --user onto_app --password-env ONTO_APP_PASSWORD

CALL sp_event_append('u-owner01', 'golden-session', 'golden-trace', 'external.receipt',
  '{"_idem":"GOLDEN-EXT-contract","domain":"contract","projectId":"8","projectCode":"220385-25067","state":"effective","ontoState":"state-sign-signed","amount":"3768000.00","bizDate":"2025-06-02","docNo":"HT-220385-25067","bankRef":null,"conclusion":null,"ver":1,"idemKey":null,"receiptNo":"SEED-CONT-220385-25067"}',
  'GOLDEN-EXT-contract');

CALL sp_event_append('u-owner01', 'golden-session', 'golden-trace', 'external.receipt',
  '{"_idem":"GOLDEN-EXT-first","domain":"first","projectId":"8","projectCode":"220385-25067","state":"expecting","ontoState":"state-first-unpaid","amount":"48000.00","bizDate":"2026-12-14","docNo":"SK-DEMO-1214172955","bankRef":null,"conclusion":null,"ver":1,"idemKey":"220385-25067:first","receiptNo":"RCPT-FUND-20261214172957-0cb214"}',
  'GOLDEN-EXT-first');

CALL sp_event_append('u-owner01', 'golden-session', 'golden-trace', 'external.receipt',
  '{"_idem":"GOLDEN-EXT-acceptance","domain":"acceptance","projectId":"8","projectCode":"220385-25067","state":"passed","ontoState":"state-accept-passed","amount":"3554716.98","bizDate":"2026-06-25","docNo":"ACC-220385-25067","bankRef":null,"conclusion":"pass","ver":1,"idemKey":null,"receiptNo":"SEED-ACCE-220385-25067"}',
  'GOLDEN-EXT-acceptance');

CALL sp_event_append('u-owner01', 'golden-session', 'golden-trace', 'external.receipt',
  '{"_idem":"GOLDEN-EXT-final","domain":"final","projectId":"8","projectCode":"220385-25067","state":"received","ontoState":"state-final-paid","amount":"72000.00","bizDate":"2026-12-14","docNo":"WK-DEMO-1214172955","bankRef":"BANK-WK-DEMO-1214172955","conclusion":null,"ver":2,"idemKey":"220385-25067:final:complete","receiptNo":"RCPT-FUND-20261214173004-7a79fb"}',
  'GOLDEN-EXT-final');

SELECT 'golden-ext-seed' AS step, COUNT(*) AS rows_now FROM t_audit_log
 WHERE user_id = 'u-owner01' AND session_id = 'golden-session' AND trace_id = 'golden-trace'
   AND event_type = 'external.receipt';
