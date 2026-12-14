-- ============================================================
-- PMG T2 验证种子数据
-- 设计意图：
--   1. 宽表 15 行覆盖金额边界（<100万 / =100万 / >100万 / 无签约 / 作废）
--   2. 宽表 → 三表 ETL，演示"源系统"与"事实层"的列级对齐
--   3. 事件/凭证按项目状态生成，覆盖对象属性三链
-- 取值风格：数据库存业务中文，个体 IRI 由 Ontop 映射期 CASE WHEN 转换
-- ============================================================
SET NAMES utf8mb4;

-- ------------------------------------------------------------
-- 1. 源宽表数据
-- ------------------------------------------------------------
INSERT INTO bkn_project_test
(project_no, project_name, demand_type, workload, extra_work, remark,
 sign_status, sign_amt, sign_date, sign_followup,
 attend_start, attend_end,
 accept_status, accept_amt, accept_date, actual_handover, accept_followup,
 first_pay_status, first_pay_amt, first_pay_date,
 final_pay_status, final_pay_amt, final_pay_date,
 profit_rate, profit_amt, owner)
VALUES
('PRJ-2026-001','核心系统升级改造','委托',260.00,0.00,'重点交付','已签约',2800000.00,'2026-01-15','已完成合同签署','2026-01-20','2026-06-15','已验收',2800000.00,'2026-06-20','2026-06-10','验收一次通过','已收款',840000.00,'2026-02-10','未收款',1960000.00,NULL,0.3200,896000.00,'张伟'),
('PRJ-2026-002','数据中台建设','委托',180.00,0.00,NULL,'已签约',1500000.00,'2026-02-01','正常履约','2026-02-05','2026-05-10','已验收',1500000.00,'2026-05-15','2026-05-08','客户确认通过','已收款',450000.00,'2026-02-20','已收款',1050000.00,'2026-06-01',0.2800,420000.00,'李娜'),
('PRJ-2026-003','渠道整合优化','一般',95.00,0.00,NULL,'已签约',980000.00,'2026-03-01','待验收推进','2026-03-05',NULL,'待验收',NULL,NULL,NULL,NULL,'已收款',294000.00,'2026-03-20','未收款',NULL,NULL,0.2500,245000.00,'王强'),
('PRJ-2026-004','客户画像平台','一般',140.00,0.00,NULL,'已签约',1200000.00,'2026-03-10','需求变更一次','2026-03-15',NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL,'未收款',NULL,NULL,0.2600,312000.00,'张伟'),
('PRJ-2026-005','反欺诈建模服务','委托',420.00,0.00,NULL,'已签约',3500000.00,'2026-01-20','已交付模型','2026-01-25','2026-08-05','已验收',3500000.00,'2026-08-10','2026-08-01','模型效果达标','已收款',1050000.00,'2026-02-15','已收款',2450000.00,'2026-09-01',0.3500,1225000.00,'赵敏'),
('PRJ-2026-006','报表平台迁移','一般',60.00,0.00,NULL,'已签约',450000.00,'2026-04-01','小规模交付','2026-04-08',NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL,'未收款',NULL,NULL,0.2200,99000.00,'李娜'),
('PRJ-2026-007','移动端渠道改造','一般',NULL,NULL,'商机跟进中','未签约',NULL,NULL,'客户预算待批',NULL,NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL,'未收款',NULL,NULL,NULL,NULL,'王强'),
('PRJ-2026-008','风控引擎升级','委托',300.00,0.00,NULL,'已签约',2200000.00,'2026-02-10','已上线','2026-02-18','2026-07-10','已验收',2200000.00,'2026-07-15','2026-07-05','运行稳定','已收款',660000.00,'2026-03-01','已收款',1540000.00,'2026-08-01',0.3000,660000.00,'赵敏'),
('PRJ-2026-009','监管报送系统','一般',110.00,0.00,'边界值样本','已签约',1000000.00,'2026-04-10','金额恰为百万','2026-04-15','2026-09-15','已验收',1000000.00,'2026-09-20','2026-09-12','监管口径通过','已收款',300000.00,'2026-05-01','已收款',700000.00,'2026-10-01',0.2400,240000.00,'张伟'),
('PRJ-2026-010','积分权益系统','一般',115.00,0.00,'边界值样本','已签约',1000001.00,'2026-04-15','金额略超百万','2026-04-20',NULL,'待验收',NULL,NULL,NULL,NULL,'已收款',300000.30,'2026-05-10','未收款',NULL,NULL,0.2700,270000.00,'李娜'),
('PRJ-2026-011','信用评级模型','委托',200.00,0.00,'已作废样本','已作废',800000.00,'2026-05-01','客户取消立项','2026-05-05',NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL,'未收款',NULL,NULL,NULL,NULL,'王强'),
('PRJ-2026-012','供应链金融平台','委托',520.00,20.00,'最大金额样本','已签约',5600000.00,'2026-01-05','联合交付','2026-01-10','2026-07-20','已验收',5600000.00,'2026-07-28','2026-07-18','联合验收通过','已收款',1680000.00,'2026-01-25','已收款',3920000.00,'2026-08-20',0.3800,2128000.00,'赵敏'),
('PRJ-2026-013','网点智能排队','一般',45.00,0.00,NULL,'已签约',380000.00,'2026-06-01','小额快速交付','2026-06-05','2026-11-05','已验收',380000.00,'2026-11-10','2026-11-02','现场验收通过','已收款',114000.00,'2026-06-20','未收款',266000.00,NULL,0.2000,76000.00,'李娜'),
('PRJ-2026-014','统一支付网关','委托',350.00,0.00,NULL,'已签约',4200000.00,'2026-02-20','核心系统','2026-02-25','2026-08-25','已验收',4200000.00,'2026-08-30','2026-08-22','全链路压测通过','已收款',1260000.00,'2026-03-15','已收款',2940000.00,'2026-09-15',0.3300,1386000.00,'张伟'),
('PRJ-2026-015','数据治理咨询','一般',80.00,0.00,'商机跟进中','未签约',NULL,NULL,'方案已提交',NULL,NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL,'未收款',NULL,NULL,0.1800,0.00,'王强');

-- ------------------------------------------------------------
-- 2. ETL：宽表 → t_project（21 个本体属性）
--    缺列说明：demand_dept 无来源置空；milestone 按状态推导
-- ------------------------------------------------------------
INSERT INTO t_project
(project_code, project_name, demand_dept, workload, project_type, milestone,
 sign_state, sign_amount, sign_date, sign_tracking,
 first_state, first_amount, first_date,
 accept_state, accept_amount, accept_date, actual_meeting, accept_tracking,
 final_state, final_amount, final_date)
SELECT
  project_no,
  project_name,
  NULL,                                     -- demandDept：宽表无「需求部门」列
  workload,
  demand_type,                              -- 委托/一般，恰好满足 projectType 取值
  CASE
    WHEN final_pay_status = '已收款'  THEN '尾款'
    WHEN accept_status    = '已验收'  THEN '验收'
    WHEN first_pay_status = '已收款'  THEN '首付'
    WHEN sign_amt IS NOT NULL         THEN '签约'
    ELSE NULL
  END,
  sign_status,
  sign_amt,
  sign_date,
  sign_followup,
  first_pay_status,
  first_pay_amt,
  first_pay_date,
  accept_status,
  accept_amt,
  accept_date,
  actual_handover,
  accept_followup,
  final_pay_status,
  final_pay_amt,
  final_pay_date
FROM bkn_project_test
ORDER BY id;

-- ------------------------------------------------------------
-- 3. 事件：按状态从项目表派生（账与流水分离）
-- ------------------------------------------------------------
INSERT INTO t_event (project_code, event_no, event_type, action_type, occurred_at, operator_id, before_value, after_value)
SELECT project_code, CONCAT(project_code,'-E01'), 'evt-sign',
       CASE WHEN sign_state = '已作废' THEN 'act-void' ELSE 'act-complete' END,
       TIMESTAMP(sign_date, '10:00:00'), '张伟',
       '未签约', sign_state
FROM t_project WHERE sign_amount IS NOT NULL;

INSERT INTO t_event (project_code, event_no, event_type, action_type, occurred_at, operator_id, before_value, after_value)
SELECT project_code, CONCAT(project_code,'-E02'), 'evt-first', 'act-complete',
       TIMESTAMP(first_date, '14:30:00'), '李娜', '未收款', '已收款'
FROM t_project WHERE first_state = '已收款';

INSERT INTO t_event (project_code, event_no, event_type, action_type, occurred_at, operator_id, before_value, after_value)
SELECT project_code, CONCAT(project_code,'-E03'), 'evt-accept', 'act-complete',
       TIMESTAMP(accept_date, '16:00:00'), '王强', '待验收', '已验收'
FROM t_project WHERE accept_state = '已验收';

INSERT INTO t_event (project_code, event_no, event_type, action_type, occurred_at, operator_id, before_value, after_value)
SELECT project_code, CONCAT(project_code,'-E04'), 'evt-final', 'act-complete',
       TIMESTAMP(final_date, '09:15:00'), '赵敏', '未收款', '已收款'
FROM t_project WHERE final_state = '已收款';

-- ------------------------------------------------------------
-- 4. 凭证：挂事件 + 挂项目，覆盖凭证类型全集
-- ------------------------------------------------------------
INSERT INTO t_voucher (project_code, event_no, voucher_no, voucher_type, file_url, mime_type, file_name, uploader_id, belongs_stage)
SELECT project_code, CONCAT(project_code,'-E01'), CONCAT(project_code,'-V01','-CT'),
       'vtype-contract', CONCAT('oss://pmg/contract/',project_code,'.pdf'),
       'application/pdf', CONCAT(project_name,'-合同订单.pdf'), '张伟', 'stage-sign'
FROM t_project WHERE sign_amount IS NOT NULL;

INSERT INTO t_voucher (project_code, event_no, voucher_no, voucher_type, file_url, mime_type, file_name, uploader_id, belongs_stage)
SELECT project_code, CONCAT(project_code,'-E03'), CONCAT(project_code,'-V03','-AC'),
       'vtype-acceptance', CONCAT('oss://pmg/accept/',project_code,'.pdf'),
       'application/pdf', CONCAT(project_name,'-验收单.pdf'), '王强', 'stage-accept'
FROM t_project WHERE accept_state = '已验收';

INSERT INTO t_voucher (project_code, event_no, voucher_no, voucher_type, file_url, mime_type, file_name, uploader_id, belongs_stage)
SELECT project_code, CONCAT(project_code,'-E02'), CONCAT(project_code,'-V02','-IV'),
       'vtype-first-invoice', CONCAT('oss://pmg/invoice/',project_code,'-first.pdf'),
       'application/pdf', CONCAT(project_name,'-首付发票.pdf'), '李娜', 'stage-first'
FROM t_project WHERE first_state = '已收款';

INSERT INTO t_voucher (project_code, event_no, voucher_no, voucher_type, file_url, mime_type, file_name, uploader_id, belongs_stage)
SELECT project_code, CONCAT(project_code,'-E04'), CONCAT(project_code,'-V04','-IV'),
       'vtype-final-invoice', CONCAT('oss://pmg/invoice/',project_code,'-final.pdf'),
       'application/pdf', CONCAT(project_name,'-尾款发票.pdf'), '赵敏', 'stage-final'
FROM t_project WHERE final_state = '已收款';

-- ------------------------------------------------------------
-- 5. 自检
-- ------------------------------------------------------------
SELECT '源宽表' AS 表, COUNT(*) AS 行数 FROM bkn_project_test
UNION ALL SELECT 't_project', COUNT(*) FROM t_project
UNION ALL SELECT 't_event', COUNT(*) FROM t_event
UNION ALL SELECT 't_voucher', COUNT(*) FROM t_voucher;

SELECT '签约金额>100万' AS 口径, COUNT(*) AS 项目数 FROM t_project WHERE sign_amount > 1000000
UNION ALL SELECT '签约金额=100万', COUNT(*) FROM t_project WHERE sign_amount = 1000000
UNION ALL SELECT '签约金额<100万', COUNT(*) FROM t_project WHERE sign_amount < 1000000
UNION ALL SELECT '无签约金额', COUNT(*) FROM t_project WHERE sign_amount IS NULL;
