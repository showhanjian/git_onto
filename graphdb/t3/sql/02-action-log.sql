-- T3 动作日志（append-only）
-- 一张表同时承载：卡片生命周期 / 闸门判定留痕 / 转发回执
-- 设计依据：卡片是"发生过的事件"，不是实体；状态由事件推导，不落 status 字段
--
-- 一次性消费的实现：UNIQUE(card_id, event_type)
--   card_issue / card_consumed / card_cancelled / card_expired 四类事件带 card_id，
--   同卡同类事件只能有一行 → 并发双击必然有一方 1062。
--   其余事件（gate_reject / forward_ok / forward_fail / auth_code_*）card_id 置 NULL，
--   NULL 不参与唯一约束，可多条。
--   （MariaDB 生成列不支持 IF()/CAST()，故不用生成列方案，改用组合唯一键）

DROP TABLE IF EXISTS t_action_log;

CREATE TABLE t_action_log (
  log_id       BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  ts           DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  trace_id     CHAR(32)        NOT NULL                COMMENT '一次调用串联',
  card_id      CHAR(26)        NULL                    COMMENT '仅四类卡片事件有值',
  actor        VARCHAR(32)     NOT NULL                COMMENT '操作者（本体角色或工号）',
  action_id    VARCHAR(8)      NOT NULL                COMMENT 'A-01..A-13',
  project_id   BIGINT UNSIGNED NULL                    COMMENT '内部序号；A-01 建档前出卡为 NULL',
  event_type   VARCHAR(24)     NOT NULL,
  outcome      VARCHAR(16)     NOT NULL                COMMENT 'pass/reject/error/pending',
  payload      JSON            NULL                    COMMENT '字段值/判定依据/回执',
  payload_sha  CHAR(64)        NOT NULL                COMMENT 'payload 摘要，防篡改',
  PRIMARY KEY (log_id),
  UNIQUE KEY uk_card_event (card_id, event_type)       COMMENT '每卡每类生命周期事件仅一次',
  KEY ix_trace (trace_id),
  KEY ix_proj (action_id, project_id, ts),
  CONSTRAINT ck_event CHECK (event_type IN (
    'card_issue','card_consumed','card_cancelled','card_expired',
    'gate_reject','forward_ok','forward_fail',
    'auth_code_issue','auth_code_used')),
  CONSTRAINT ck_outcome CHECK (outcome IN ('pass','reject','error','pending')),
  CONSTRAINT ck_card_only CHECK (
    event_type NOT IN ('card_issue','card_consumed','card_cancelled','card_expired')
    OR card_id IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='T3 动作事件日志';

-- 事件语义
--   card_issue      出卡，payload={missing:[...], expires_at, fields_present}
--   card_consumed   回填通过并已消费（唯一约束保证一次性）
--   card_cancelled  用户取消或重开新卡
--   card_expired    惰性判定的过期登记
--   gate_reject     任一闸门不过，payload={stage:auth|param|precond, reason, detail}
--   forward_ok      外部调用成功，payload=回执副本
--   forward_fail    外部调用失败/超时，payload={code, detail}
--   auth_code_issue A-03 的 duty：role-B 签发一次性授权码
--   auth_code_used  A-03 消费该码（唯一性由 payload.code 在应用层配 auth_code_issue 保证）

-- 卡片是否还开着：有 issue、无 consumed/cancelled
--   SELECT 1 FROM t_action_log a
--   WHERE a.card_id=? AND a.event_type='card_issue'
--     AND NOT EXISTS (SELECT 1 FROM t_action_log b
--                     WHERE b.card_id=a.card_id
--                       AND b.event_type IN ('card_consumed','card_cancelled'));
