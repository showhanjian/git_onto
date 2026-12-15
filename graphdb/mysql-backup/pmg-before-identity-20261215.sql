/*M!999999\- enable the sandbox mode */ 
-- MariaDB dump 10.19-11.8.8-MariaDB, for debian-linux-gnu (x86_64)
--
-- Host: localhost    Database: pmg
-- ------------------------------------------------------
-- Server version	11.8.8-MariaDB-ubu2404

/*!40101 SET @OLD_CHARACTER_SET_CLIENT=@@CHARACTER_SET_CLIENT */;
/*!40101 SET @OLD_CHARACTER_SET_RESULTS=@@CHARACTER_SET_RESULTS */;
/*!40101 SET @OLD_COLLATION_CONNECTION=@@COLLATION_CONNECTION */;
/*!40101 SET NAMES utf8mb4 */;
/*!40103 SET @OLD_TIME_ZONE=@@TIME_ZONE */;
/*!40103 SET TIME_ZONE='+00:00' */;
/*!40014 SET @OLD_UNIQUE_CHECKS=@@UNIQUE_CHECKS, UNIQUE_CHECKS=0 */;
/*!40014 SET @OLD_FOREIGN_KEY_CHECKS=@@FOREIGN_KEY_CHECKS, FOREIGN_KEY_CHECKS=0 */;
/*!40101 SET @OLD_SQL_MODE=@@SQL_MODE, SQL_MODE='NO_AUTO_VALUE_ON_ZERO' */;
/*M!100616 SET @OLD_NOTE_VERBOSITY=@@NOTE_VERBOSITY, NOTE_VERBOSITY=0 */;

--
-- Table structure for table `bkn_project_test`
--

DROP TABLE IF EXISTS `bkn_project_test`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bkn_project_test` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `project_no` varchar(64) DEFAULT NULL COMMENT '项目编码',
  `project_name` varchar(256) DEFAULT NULL COMMENT '项目名称',
  `demand_type` varchar(64) DEFAULT NULL COMMENT '需求分类',
  `workload` decimal(10,2) DEFAULT NULL COMMENT '工作量',
  `extra_work` decimal(10,2) DEFAULT NULL COMMENT '补记',
  `remark` varchar(256) DEFAULT NULL COMMENT '备注',
  `sign_status` varchar(32) DEFAULT NULL COMMENT '签约状态',
  `sign_amt` decimal(14,2) DEFAULT NULL COMMENT '签约金额',
  `sign_date` date DEFAULT NULL COMMENT '签约日期',
  `sign_followup` varchar(256) DEFAULT NULL COMMENT '签约跟踪',
  `attend_start` date DEFAULT NULL COMMENT '考勤开始',
  `attend_end` date DEFAULT NULL COMMENT '考勤结束',
  `accept_status` varchar(32) DEFAULT NULL COMMENT '验收状态',
  `accept_amt` decimal(14,2) DEFAULT NULL COMMENT '验收金额',
  `accept_date` date DEFAULT NULL COMMENT '验收日期',
  `actual_handover` date DEFAULT NULL COMMENT '实际上会',
  `accept_followup` varchar(256) DEFAULT NULL COMMENT '验收跟踪',
  `first_pay_status` varchar(32) DEFAULT NULL COMMENT '首付状态',
  `first_pay_amt` decimal(14,2) DEFAULT NULL COMMENT '首付金额',
  `first_pay_date` date DEFAULT NULL COMMENT '首付日期',
  `final_pay_status` varchar(32) DEFAULT NULL COMMENT '尾款状态',
  `final_pay_amt` decimal(14,2) DEFAULT NULL COMMENT '尾款金额',
  `final_pay_date` date DEFAULT NULL COMMENT '尾款日期',
  `profit_rate` decimal(10,4) DEFAULT NULL COMMENT '毛利率',
  `profit_amt` decimal(14,2) DEFAULT NULL COMMENT '毛利额',
  `owner` varchar(50) DEFAULT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=16 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='项目明细（源系统宽表）';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `bkn_project_test`
--

SET @OLD_AUTOCOMMIT=@@AUTOCOMMIT, @@AUTOCOMMIT=0;
LOCK TABLES `bkn_project_test` WRITE;
/*!40000 ALTER TABLE `bkn_project_test` DISABLE KEYS */;
INSERT INTO `bkn_project_test` VALUES
(1,'PRJ-2026-001','核心系统升级改造','委托',260.00,0.00,'重点交付','已签约',2800000.00,'2026-01-15','已完成合同签署','2026-01-20','2026-06-15','已验收',2800000.00,'2026-06-20','2026-06-10','验收一次通过','已收款',840000.00,'2026-02-10','未收款',1960000.00,NULL,0.3200,896000.00,'张伟'),
(2,'PRJ-2026-002','数据中台建设','委托',180.00,0.00,NULL,'已签约',1500000.00,'2026-02-01','正常履约','2026-02-05','2026-05-10','已验收',1500000.00,'2026-05-15','2026-05-08','客户确认通过','已收款',450000.00,'2026-02-20','已收款',1050000.00,'2026-06-01',0.2800,420000.00,'李娜'),
(3,'PRJ-2026-003','渠道整合优化','一般',95.00,0.00,NULL,'已签约',980000.00,'2026-03-01','待验收推进','2026-03-05',NULL,'待验收',NULL,NULL,NULL,NULL,'已收款',294000.00,'2026-03-20','未收款',NULL,NULL,0.2500,245000.00,'王强'),
(4,'PRJ-2026-004','客户画像平台','一般',140.00,0.00,NULL,'已签约',1200000.00,'2026-03-10','需求变更一次','2026-03-15',NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL,'未收款',NULL,NULL,0.2600,312000.00,'张伟'),
(5,'PRJ-2026-005','反欺诈建模服务','委托',420.00,0.00,NULL,'已签约',3500000.00,'2026-01-20','已交付模型','2026-01-25','2026-08-05','已验收',3500000.00,'2026-08-10','2026-08-01','模型效果达标','已收款',1050000.00,'2026-02-15','已收款',2450000.00,'2026-09-01',0.3500,1225000.00,'赵敏'),
(6,'PRJ-2026-006','报表平台迁移','一般',60.00,0.00,NULL,'已签约',450000.00,'2026-04-01','小规模交付','2026-04-08',NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL,'未收款',NULL,NULL,0.2200,99000.00,'李娜'),
(7,'PRJ-2026-007','移动端渠道改造','一般',NULL,NULL,'商机跟进中','未签约',NULL,NULL,'客户预算待批',NULL,NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL,'未收款',NULL,NULL,NULL,NULL,'王强'),
(8,'PRJ-2026-008','风控引擎升级','委托',300.00,0.00,NULL,'已签约',2200000.00,'2026-02-10','已上线','2026-02-18','2026-07-10','已验收',2200000.00,'2026-07-15','2026-07-05','运行稳定','已收款',660000.00,'2026-03-01','已收款',1540000.00,'2026-08-01',0.3000,660000.00,'赵敏'),
(9,'PRJ-2026-009','监管报送系统','一般',110.00,0.00,'边界值样本','已签约',1000000.00,'2026-04-10','金额恰为百万','2026-04-15','2026-09-15','已验收',1000000.00,'2026-09-20','2026-09-12','监管口径通过','已收款',300000.00,'2026-05-01','已收款',700000.00,'2026-10-01',0.2400,240000.00,'张伟'),
(10,'PRJ-2026-010','积分权益系统','一般',115.00,0.00,'边界值样本','已签约',1000001.00,'2026-04-15','金额略超百万','2026-04-20',NULL,'待验收',NULL,NULL,NULL,NULL,'已收款',300000.30,'2026-05-10','未收款',NULL,NULL,0.2700,270000.00,'李娜'),
(11,'PRJ-2026-011','信用评级模型','委托',200.00,0.00,'已作废样本','已作废',800000.00,'2026-05-01','客户取消立项','2026-05-05',NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL,'未收款',NULL,NULL,NULL,NULL,'王强'),
(12,'PRJ-2026-012','供应链金融平台','委托',520.00,20.00,'最大金额样本','已签约',5600000.00,'2026-01-05','联合交付','2026-01-10','2026-07-20','已验收',5600000.00,'2026-07-28','2026-07-18','联合验收通过','已收款',1680000.00,'2026-01-25','已收款',3920000.00,'2026-08-20',0.3800,2128000.00,'赵敏'),
(13,'PRJ-2026-013','网点智能排队','一般',45.00,0.00,NULL,'已签约',380000.00,'2026-06-01','小额快速交付','2026-06-05','2026-11-05','已验收',380000.00,'2026-11-10','2026-11-02','现场验收通过','已收款',114000.00,'2026-06-20','未收款',266000.00,NULL,0.2000,76000.00,'李娜'),
(14,'PRJ-2026-014','统一支付网关','委托',350.00,0.00,NULL,'已签约',4200000.00,'2026-02-20','核心系统','2026-02-25','2026-08-25','已验收',4200000.00,'2026-08-30','2026-08-22','全链路压测通过','已收款',1260000.00,'2026-03-15','已收款',2940000.00,'2026-09-15',0.3300,1386000.00,'张伟'),
(15,'PRJ-2026-015','数据治理咨询','一般',80.00,0.00,'商机跟进中','未签约',NULL,NULL,'方案已提交',NULL,NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL,'未收款',NULL,NULL,0.1800,0.00,'王强');
/*!40000 ALTER TABLE `bkn_project_test` ENABLE KEYS */;
UNLOCK TABLES;
COMMIT;
SET AUTOCOMMIT=@OLD_AUTOCOMMIT;

--
-- Table structure for table `t_action_log`
--

DROP TABLE IF EXISTS `t_action_log`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_action_log` (
  `log_id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `ts` datetime(3) NOT NULL DEFAULT current_timestamp(3),
  `trace_id` char(32) NOT NULL COMMENT '一次调用串联',
  `card_id` char(26) DEFAULT NULL COMMENT '仅四类卡片事件有值',
  `actor` varchar(32) NOT NULL COMMENT '操作者（本体角色或工号）',
  `action_id` varchar(8) NOT NULL COMMENT 'A-01..A-13',
  `project_code` varchar(64) NOT NULL,
  `event_type` varchar(24) NOT NULL,
  `outcome` varchar(16) NOT NULL COMMENT 'pass/reject/error/pending',
  `payload` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '字段值/判定依据/回执' CHECK (json_valid(`payload`)),
  `payload_sha` char(64) NOT NULL COMMENT 'payload 摘要，防篡改',
  PRIMARY KEY (`log_id`),
  UNIQUE KEY `uk_card_event` (`card_id`,`event_type`) COMMENT '每卡每类生命周期事件仅一次',
  KEY `ix_trace` (`trace_id`),
  KEY `ix_proj` (`action_id`,`project_code`,`ts`),
  CONSTRAINT `ck_event` CHECK (`event_type` in ('card_issue','card_consumed','card_cancelled','card_expired','gate_reject','forward_ok','forward_fail','auth_code_issue','auth_code_used')),
  CONSTRAINT `ck_outcome` CHECK (`outcome` in ('pass','reject','error','pending')),
  CONSTRAINT `ck_card_only` CHECK (`event_type` not in ('card_issue','card_consumed','card_cancelled','card_expired') or `card_id` is not null)
) ENGINE=InnoDB AUTO_INCREMENT=65 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='T3 动作事件日志';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `t_action_log`
--

SET @OLD_AUTOCOMMIT=@@AUTOCOMMIT, @@AUTOCOMMIT=0;
LOCK TABLES `t_action_log` WRITE;
/*!40000 ALTER TABLE `t_action_log` DISABLE KEYS */;
INSERT INTO `t_action_log` VALUES
(1,'2026-12-15 00:35:40.650','t1',NULL,'role-C','A-05','260385-15','gate_reject','reject','{\"a\": 1}','f9d86028c6e0d64e225186f96acb69338b2c59764df79162107f5c4bb34d1310'),
(2,'2026-12-15 00:35:40.794','t1','C1','role-C','A-05','260385-15','card_issue','pending','{\"missing\": [\"amount\"]}','9bf1c7aca49d9222d919eb775387b1f1e0fb81f0e31696b884b73cb352280436'),
(3,'2026-12-15 00:35:41.353','t4','C1','role-C','A-05','260385-15','card_consumed','pass','{\"amount\": 100}','d966b277e8317db59b077107cbb42d727f5f344e6dcd131f511c16bee9f6837c'),
(4,'2026-12-15 00:35:41.627','p0','C0100','role-C','A-05','260385-15','card_issue','pending','{\"missing\": [\"amount\"]}','9bf1c7aca49d9222d919eb775387b1f1e0fb81f0e31696b884b73cb352280436'),
(5,'2026-12-15 00:35:41.772','p0','C0100','role-C','A-05','260385-15','card_consumed','pass','{\"amount\": 102, \"worker\": 2}','80e0a1fb464dc9e26bbcc2ff6fdfea71e23f1e784ba17cfec1c28fe6e093aa11'),
(7,'2026-12-15 00:35:41.931','p1','C0101','role-C','A-05','260385-15','card_issue','pending','{\"missing\": [\"amount\"]}','9bf1c7aca49d9222d919eb775387b1f1e0fb81f0e31696b884b73cb352280436'),
(8,'2026-12-15 00:35:42.082','p1','C0101','role-C','A-05','260385-15','card_consumed','pass','{\"amount\": 101, \"worker\": 1}','9252c732c5ea6437585acb5abe78f6977c8c47e2d564fd3d7c70cee3e10f262c'),
(10,'2026-12-15 00:35:42.231','p2','C0102','role-C','A-05','260385-15','card_issue','pending','{\"missing\": [\"amount\"]}','9bf1c7aca49d9222d919eb775387b1f1e0fb81f0e31696b884b73cb352280436'),
(11,'2026-12-15 00:35:42.379','p2','C0102','role-C','A-05','260385-15','card_consumed','pass','{\"amount\": 101, \"worker\": 1}','9252c732c5ea6437585acb5abe78f6977c8c47e2d564fd3d7c70cee3e10f262c'),
(13,'2026-12-15 00:35:42.529','p3','C0103','role-C','A-05','260385-15','card_issue','pending','{\"missing\": [\"amount\"]}','9bf1c7aca49d9222d919eb775387b1f1e0fb81f0e31696b884b73cb352280436'),
(14,'2026-12-15 00:35:42.682','p3','C0103','role-C','A-05','260385-15','card_consumed','pass','{\"amount\": 101, \"worker\": 1}','9252c732c5ea6437585acb5abe78f6977c8c47e2d564fd3d7c70cee3e10f262c'),
(16,'2026-12-15 00:35:42.835','p4','C0104','role-C','A-05','260385-15','card_issue','pending','{\"missing\": [\"amount\"]}','9bf1c7aca49d9222d919eb775387b1f1e0fb81f0e31696b884b73cb352280436'),
(17,'2026-12-15 00:35:42.980','p4','C0104','role-C','A-05','260385-15','card_consumed','pass','{\"amount\": 102, \"worker\": 2}','80e0a1fb464dc9e26bbcc2ff6fdfea71e23f1e784ba17cfec1c28fe6e093aa11'),
(19,'2026-12-15 00:35:47.564','488deaf973c043f4a08f3c174a9fd699','C4a3506b0cdc74d55af4f1bbed','caiwu01','A-05','220385-25071','card_issue','pending','{\"mode\": \"confirm\", \"missing\": [], \"present\": [\"projectId\", \"stage\", \"amount\", \"date\", \"voucherId\"], \"present_map\": {\"projectId\": \"220385-25071\", \"stage\": \"first\", \"amount\": 5000.0, \"date\": \"2026-12-14\", \"voucherId\": \"INV-E1-001\"}, \"expires_at\": \"2026-12-15 08:50:47\", \"ttl\": 900}','c73e9a91ef66a6bcee628334b19c86a8f71678c32089f52963c17ee4859ddab9'),
(20,'2026-12-15 00:35:48.405','826fb2b7175046778d374e7b9b9b4ac9','C4a3506b0cdc74d55af4f1bbed','caiwu01','A-05','220385-25071','card_consumed','pass','{\"fields\": {\"_confirm\": true}, \"mode\": \"confirm\"}','13c286c0de28b1a0ab6e41d877c555b40903b862907ad41ad5255592297cebe6'),
(21,'2026-12-15 00:35:48.738','826fb2b7175046778d374e7b9b9b4ac9',NULL,'caiwu01','A-05','220385-25071','forward_ok','pass','{\"receipt\": {\"receiptId\": \"RCPT-FUND-20261214140634-9b6317\", \"status\": \"applied\", \"authoritative\": {\"system\": \"fund\", \"domain\": \"first\", \"projectCode\": \"220385-25071\", \"state\": \"expecting\", \"ontoState\": \"state-first-unpaid\", \"amount\": 5000.0, \"date\": \"2026-12-14\", \"docNo\": \"INV-E1-001\", \"bankRef\": null, \"conclusion\": null, \"version\": 1}, \"echo\": {\"idempotencyKey\": \"220385-25071:first\", \"replayed\": true}, \"receivedAt\": \"2026-12-15T08:35:48+08:00\"}}','ef3a911f084b364db429bef5815bd328c1c6abeff906dead05d6be9b9eafa04e'),
(22,'2026-12-15 00:35:49.454','52d96bd4c8b2451c9584d7a61e74d3da','Cd395e929c6334cf0942b94b86','caiwu02','A-05','220385-25072','card_issue','pending','{\"mode\": \"fill\", \"missing\": [{\"field\": \"amount\", \"desc\": \"人工路径必填\", \"type\": \"decimal\", \"enum\": [], \"required\": true}, {\"field\": \"date\", \"desc\": \"人工路径必填\", \"type\": \"date\", \"enum\": [], \"required\": true}, {\"field\": \"voucherId\", \"desc\": \"凭证 IRI\", \"type\": \"string\", \"enum\": [], \"required\": true}], \"present\": [\"projectId\", \"stage\"], \"present_map\": {\"projectId\": \"220385-25072\", \"stage\": \"first\"}, \"expires_at\": \"2026-12-15 08:50:49\", \"ttl\": 900}','cd24ba141047c28bf8137040444e7c8a4afc5f9ad857ddca3365f151d6902e88'),
(23,'2026-12-15 00:35:50.399','bbad64d948c3446b95bb195bcf0014ad','Cd395e929c6334cf0942b94b86','caiwu02','A-05','220385-25072','card_consumed','pass','{\"fields\": {\"amount\": 8000, \"date\": \"2026-12-15\", \"voucherId\": \"INV-E3-001\"}, \"mode\": \"fill\"}','fc0bf2fda4aa7f3caa03f0d8e36c86fe7cb0fb5eee6a9a9dc4dd68fd4243986a'),
(24,'2026-12-15 00:35:50.699','bbad64d948c3446b95bb195bcf0014ad',NULL,'caiwu02','A-05','220385-25072','forward_ok','pass','{\"receipt\": {\"receiptId\": \"RCPT-FUND-20261214140706-7f2287\", \"status\": \"applied\", \"authoritative\": {\"system\": \"fund\", \"domain\": \"first\", \"projectCode\": \"220385-25072\", \"state\": \"expecting\", \"ontoState\": \"state-first-unpaid\", \"amount\": 8000.0, \"date\": \"2026-12-15\", \"docNo\": \"INV-E3-001\", \"bankRef\": null, \"conclusion\": null, \"version\": 1}, \"echo\": {\"idempotencyKey\": \"220385-25072:first\", \"replayed\": true}, \"receivedAt\": \"2026-12-15T08:35:50+08:00\"}}','2ccf886c8b7175d12f0509798f3bac1ec84fedf8e26d11ea47aee5a36dc1c2e1'),
(25,'2026-12-15 00:35:51.007','3a6bdc8f27c74425ab66daa4aeea04d2',NULL,'guanli01','A-02','220385-25071','gate_reject','reject','{\"stage\": \"auth\", \"code\": \"prohibition\", \"reason\": \"角色 role-B 被本动作明确禁止\"}','d738636f19185805bd9ea013fd9872b687d61a10c429e5542e5e09f9da3357e3'),
(26,'2026-12-15 00:35:51.297','c2f23bbc5e2f4bcf80500aa51754760a',NULL,'fzr01','A-07','220385-25071','gate_reject','reject','{\"stage\": \"auth\", \"code\": \"prohibition\", \"reason\": \"角色 role-A 被本动作明确禁止\"}','43f23950e28b3ae1579557b6c6b0b3096d5e77d336f156ad0014816930e977f1'),
(27,'2026-12-15 00:35:52.033','035d3585a7df436d999b82d7515b6ae1',NULL,'fzr01','A-03','BIZ-2026-01','gate_reject','reject','{\"stage\": \"auth\", \"code\": \"duty_unmet\", \"reason\": \"本动作需先由 role-B 签发一次性授权码\"}','71d0d94c027447ea590d6bcd7d59d5d99e6d88c98685c24bd037380b257d936b'),
(28,'2026-12-15 00:35:52.337','b2a86012d02943ef802aebeecea3cd9f',NULL,'guanli01','A-03','BIZ-2026-01','auth_code_issue','pass','{\"code\": \"AC-E5-TEST\", \"issuedBy\": \"role-B\"}','d9e2c245f6e831a34f70016370acd87f223ac31e8d85c157fc53218bddad82e1'),
(29,'2026-12-15 00:35:53.075','fe8c120ba7624079a9fb0842f7f14ce4','C192c8be83d584e819c9fa78d6','fzr01','A-03','BIZ-2026-01','card_issue','pending','{\"mode\": \"confirm\", \"missing\": [], \"present\": [\"projectId\", \"authCode\"], \"present_map\": {\"projectId\": \"BIZ-2026-01\", \"authCode\": \"AC-E5-TEST\"}, \"expires_at\": \"2026-12-15 08:50:52\", \"ttl\": 900}','312f01e46f87c827840e2549231f0274bbef45f91beef0bd0aa7df7357bce05e'),
(30,'2026-12-15 00:35:53.652','ca0707243eed4acf9eee45a9c6d7b75e','Ca37b8e3c68474214abf2176ab','fzr02','A-04','220385-25067','card_issue','pending','{\"mode\": \"confirm\", \"missing\": [], \"present\": [\"projectId\", \"stage\", \"amount\", \"date\", \"voucherId\"], \"present_map\": {\"projectId\": \"220385-25067\", \"stage\": \"sign\", \"amount\": 1000.0, \"date\": \"2026-12-14\", \"voucherId\": \"HT-E6-001\"}, \"expires_at\": \"2026-12-15 08:50:53\", \"ttl\": 900}','c368fca8cf2b38fc85072bb4be4a0d7618f34f7c1af4baf075d0bf3c290ec9dc'),
(31,'2026-12-15 00:35:54.510','a5c9c8b35cd54d8ba0870a5f40c1dbb4','Ca37b8e3c68474214abf2176ab','fzr02','A-04','220385-25067','card_consumed','pass','{\"fields\": {\"_confirm\": true}, \"mode\": \"confirm\"}','13c286c0de28b1a0ab6e41d877c555b40903b862907ad41ad5255592297cebe6'),
(32,'2026-12-15 00:35:54.697','a5c9c8b35cd54d8ba0870a5f40c1dbb4',NULL,'fzr02','A-04','220385-25067','gate_reject','reject','{\"stage\": \"precond\", \"code\": \"guard_unmet\", \"failures\": [{\"shape\": \"shape-sign-unsigned\", \"label\": \"签约状态为未签约\", \"why\": \"签约状态不是未签约\", \"expect\": \"state-sign-unsigned\", \"actual\": [\"state-sign-signed\"]}]}','ddf46deccef9628c8deca8f8e6f18da0ad4d6cc68c5bdc73c9c5a108f159e719'),
(33,'2026-12-15 00:35:54.995','ee824a77a994489bb46c3a91de8de6da',NULL,'caiwu01','A-05','220385-25071','gate_reject','reject','{\"stage\": \"param\", \"code\": \"param_invalid\", \"invalid\": [{\"field\": \"stage\", \"value\": \"bogus\", \"why\": \"取值应为 sign/first/accept/final\"}]}','97f34faaffa143e46c1be210060462286517cec1ada52eeea47242e37db5ba67'),
(34,'2026-12-15 00:35:55.297','8dfd063e3c3847ffb3c149846ceabaad','C29a789ae261d4078aafad24ea','caiwu03','A-05','220385-25074','card_issue','pending','{\"mode\": \"confirm\", \"missing\": [], \"present\": [\"projectId\", \"stage\", \"amount\", \"date\", \"voucherId\"], \"present_map\": {\"projectId\": \"220385-25074\", \"stage\": \"first\", \"amount\": 3000.0, \"date\": \"2026-12-14\", \"voucherId\": \"INV-E8-001\"}, \"expires_at\": \"2026-12-15 08:50:55\", \"ttl\": 900}','c0989ccd30961092ec234f9f9806f3e7eba73f0daf70420874e9b51772a22ff2'),
(35,'2026-12-15 00:35:56.442','f90fb3a17d204c6493e18d8d077c5895','C29a789ae261d4078aafad24ea','caiwu03','A-05','220385-25074','card_consumed','pass','{\"fields\": {\"_confirm\": true}, \"mode\": \"confirm\"}','13c286c0de28b1a0ab6e41d877c555b40903b862907ad41ad5255592297cebe6'),
(37,'2026-12-15 00:35:56.749','f90fb3a17d204c6493e18d8d077c5895',NULL,'caiwu03','A-05','220385-25074','forward_ok','pass','{\"receipt\": {\"receiptId\": \"RCPT-FUND-20261214140710-a7b940\", \"status\": \"applied\", \"authoritative\": {\"system\": \"fund\", \"domain\": \"first\", \"projectCode\": \"220385-25074\", \"state\": \"expecting\", \"ontoState\": \"state-first-unpaid\", \"amount\": 3000.0, \"date\": \"2026-12-14\", \"docNo\": \"INV-E8-001\", \"bankRef\": null, \"conclusion\": null, \"version\": 1}, \"echo\": {\"idempotencyKey\": \"220385-25074:first\", \"replayed\": true}, \"receivedAt\": \"2026-12-15T08:35:56+08:00\"}}','58809e31e1e9704005e5e7f4b14a6abed3422807a0053c0458f5524e907dd5c8'),
(38,'2026-12-15 00:35:57.056','bdfcfc1f85fa4345bf79e9d460030af3','C9f1fd29bee084bfea438c6ac5','caiwu04','A-05','220385-25072','card_issue','pending','{\"mode\": \"confirm\", \"missing\": [], \"present\": [\"projectId\", \"stage\", \"amount\", \"date\", \"voucherId\"], \"present_map\": {\"projectId\": \"220385-25072\", \"stage\": \"first\", \"amount\": 1.0, \"date\": \"2026-12-14\", \"voucherId\": \"INV-E9-001\"}, \"expires_at\": \"2026-01-01 00:00:00\", \"ttl\": 900}','937c7c9a97531b1aa1ef4144a7f989985f3bdc6b5744d367ac1edc9102ed4022'),
(39,'2026-12-15 00:35:58.039','f1908586f7124a72bf4db51d0ccabb1b',NULL,'caiwu04','A-05','220385-25072','gate_reject','reject','{\"stage\": \"card\", \"code\": \"card_expired\", \"cardId\": \"C9f1fd29bee084bfea438c6ac5\"}','6687581be183a7066b7a73cbe4de4c6faaa6ef882be69c1c5e46818b43ffd8fd'),
(40,'2026-12-15 00:35:58.635','11af6be65174446eb6acb24abe7f5ca9',NULL,'nobody','A-05','220385-25071','gate_reject','reject','{\"stage\": \"identity\", \"code\": \"unauthorized\", \"detail\": \"令牌无效或已停用\"}','a620d903405562ab2eab73ea7c64d1b8f18ce00637ec46565541458ed3807012'),
(41,'2026-12-15 00:35:59.851','e840b496c940476ab5a1e8527cb0459a','C00e0f760522d42f4a09c1ea6d','host01','A-05','220385-25066','card_issue','pending','{\"mode\": \"fill\", \"missing\": [{\"field\": \"amount\", \"desc\": \"人工路径必填\", \"type\": \"decimal\", \"enum\": [], \"required\": true}, {\"field\": \"date\", \"desc\": \"人工路径必填\", \"type\": \"date\", \"enum\": [], \"required\": true}, {\"field\": \"voucherId\", \"desc\": \"凭证 IRI\", \"type\": \"string\", \"enum\": [], \"required\": true}], \"present\": [\"projectId\", \"stage\"], \"present_map\": {\"projectId\": \"220385-25066\", \"stage\": \"first\"}, \"expires_at\": \"2026-12-15 08:50:59\", \"ttl\": 900}','c4c9b1b0d90f33108dcd9963748b69618bf9acd7dc56ec7def1d6033d98130da'),
(42,'2026-12-15 00:36:01.381','610c9b4652f442fbaa6d8520b2dcb409','C00e0f760522d42f4a09c1ea6d','host01','A-05','220385-25066','card_cancelled','pass','{\"reason\": \"L5 测试\"}','830ab8ccbe36f7c3fcb272a3880d7778055b088d6ec7eca039b645087fcef8cf'),
(43,'2026-12-15 00:36:03.304','f90b0adf161d4c9895e0e3752e2e63f3','C1e26f88233d8469f9052df516','host02','A-05','220385-25066','card_issue','pending','{\"mode\": \"fill\", \"missing\": [{\"field\": \"amount\", \"desc\": \"人工路径必填\", \"type\": \"decimal\", \"enum\": [], \"required\": true}, {\"field\": \"date\", \"desc\": \"人工路径必填\", \"type\": \"date\", \"enum\": [], \"required\": true}, {\"field\": \"voucherId\", \"desc\": \"凭证 IRI\", \"type\": \"string\", \"enum\": [], \"required\": true}], \"present\": [\"projectId\", \"stage\"], \"present_map\": {\"projectId\": \"220385-25066\", \"stage\": \"first\"}, \"expires_at\": \"2026-12-15 08:51:03\", \"ttl\": 900}','05f78b68e4bf5552c9ae026d10e4e53b1e982f10a5c2d8ede37420b833b52a3d'),
(44,'2026-12-15 00:36:04.774','155a631ccee34802a46f04c1af26ab1b','C1e26f88233d8469f9052df516','host02','A-05','220385-25066','card_cancelled','pass','{\"reason\": null}','9cab758ff0dc8c4db89a5ff743d5a679a53c8281364bf79c67827eed57b80061'),
(45,'2026-12-15 00:36:05.401','743afe2800e44f6698c2965322e73789','Cba600ca789004e7cb3587fc96','hostmcp','A-05','220385-25066','card_issue','pending','{\"mode\": \"fill\", \"missing\": [{\"field\": \"amount\", \"desc\": \"人工路径必填\", \"type\": \"decimal\", \"enum\": [], \"required\": true}, {\"field\": \"date\", \"desc\": \"人工路径必填\", \"type\": \"date\", \"enum\": [], \"required\": true}, {\"field\": \"voucherId\", \"desc\": \"凭证 IRI\", \"type\": \"string\", \"enum\": [], \"required\": true}], \"present\": [\"projectId\", \"stage\"], \"present_map\": {\"projectId\": \"220385-25066\", \"stage\": \"first\"}, \"expires_at\": \"2026-12-15 08:51:05\", \"ttl\": 900}','a0c607653105642a216585019f2436272b2bdf263778cb15c7704196ff0e8682'),
(46,'2026-12-15 00:36:06.246','4c174265ffb44e3c8d52c17f91e2fabe','Cba600ca789004e7cb3587fc96','hostmcp','A-05','220385-25066','card_cancelled','pass','{\"reason\": \"MCP 测试\"}','1abb2db7709ddacd3003bd0702d1c8909cc5c5cf187597ea5da656998185773d'),
(47,'2026-12-15 00:36:06.831','a41d7731fa6c4df2aa59e3f2137c46f4',NULL,'hostmcp2','A-02','220385-25065','gate_reject','reject','{\"stage\": \"auth\", \"code\": \"prohibition\", \"reason\": \"角色 role-B 被本动作明确禁止\"}','d738636f19185805bd9ea013fd9872b687d61a10c429e5542e5e09f9da3357e3'),
(48,'2026-12-15 00:50:30.853','ecebc91218f14f8dbd1219c68d85bbbb','C27433a2a0c094a43ac2f3855b','hostmcp','A-05','220385-25066','card_issue','pending','{\"mode\": \"fill\", \"missing\": [{\"field\": \"amount\", \"desc\": \"人工路径必填\", \"type\": \"decimal\", \"enum\": [], \"required\": true}, {\"field\": \"date\", \"desc\": \"人工路径必填\", \"type\": \"date\", \"enum\": [], \"required\": true}, {\"field\": \"voucherId\", \"desc\": \"凭证 IRI\", \"type\": \"string\", \"enum\": [], \"required\": true}], \"present\": [\"projectId\", \"stage\"], \"present_map\": {\"projectId\": \"220385-25066\", \"stage\": \"first\"}, \"expires_at\": \"2026-12-15 09:05:30\", \"ttl\": 900}','abc3286f6960d7062f1d2788d79889865cbc8bfb8f090674768c017a2cc59830'),
(49,'2026-12-15 00:50:32.063','2a10e50557944da68d30898dbd37fc14','C27433a2a0c094a43ac2f3855b','hostmcp','A-05','220385-25066','card_consumed','pass','{\"fields\": {\"amount\": 1000, \"date\": \"2026-12-15\", \"voucherId\": \"V-MCP\"}, \"mode\": \"fill\"}','a518b7f2676566ba7b662e417cedf209cce0dd88a6d222fb567046ab2cbf2d37'),
(50,'2026-12-15 00:50:32.745','2a10e50557944da68d30898dbd37fc14',NULL,'hostmcp','A-05','220385-25066','forward_ok','pass','{\"receipt\": {\"receiptId\": \"RCPT-FUND-20261215085032-bf7057\", \"status\": \"applied\", \"authoritative\": {\"system\": \"fund\", \"domain\": \"first\", \"projectCode\": \"220385-25066\", \"state\": \"expecting\", \"ontoState\": \"state-first-unpaid\", \"amount\": 1000.0, \"date\": \"2026-12-15\", \"docNo\": \"V-MCP\", \"bankRef\": null, \"conclusion\": null, \"version\": 1}, \"echo\": {\"idempotencyKey\": \"220385-25066:first\", \"replayed\": false}, \"receivedAt\": \"2026-12-15T08:50:32+08:00\"}}','b6c8a7e243a1f8366b9a2cb32109305e3d086ea64b4cf8078c95eb4c1fddb579'),
(51,'2026-12-15 00:50:33.406','599e4d35ad644508bcc9e4fb72d27479','C0b5142589a6445efa196e75c8','hostmcp','A-05','220385-25068','card_issue','pending','{\"mode\": \"fill\", \"missing\": [{\"field\": \"amount\", \"desc\": \"人工路径必填\", \"type\": \"decimal\", \"enum\": [], \"required\": true}, {\"field\": \"date\", \"desc\": \"人工路径必填\", \"type\": \"date\", \"enum\": [], \"required\": true}, {\"field\": \"voucherId\", \"desc\": \"凭证 IRI\", \"type\": \"string\", \"enum\": [], \"required\": true}], \"present\": [\"projectId\", \"stage\"], \"present_map\": {\"projectId\": \"220385-25068\", \"stage\": \"first\"}, \"expires_at\": \"2026-12-15 09:05:33\", \"ttl\": 900}','e00bdb76ee42fbec0dc16a6843642b3a2d521ab88cbf1c7cb51b56154b0357e3'),
(52,'2026-12-15 00:50:34.396','8ed8c1d199164c05b4e9a3db961f235a','C0b5142589a6445efa196e75c8','hostmcp','A-05','220385-25068','card_cancelled','pass','{\"reason\": \"MCP 统一层测试\"}','41e48776488b009f6712ecbc22d4008cd6ae2b315a214643e927bc918196000c'),
(53,'2026-12-15 01:19:50.622','4587e86ba92b49cea984f6dfeecd0d37','C5908991a4e8e4584bfcca52b8','fzr01','A-01','测试项目123','card_issue','pending','{\"mode\": \"fill\", \"missing\": [{\"field\": \"amount\", \"desc\": \"人工路径必填\", \"type\": \"decimal\", \"enum\": [], \"required\": true}, {\"field\": \"date\", \"desc\": \"人工路径必填\", \"type\": \"date\", \"enum\": [], \"required\": true}, {\"field\": \"voucherId\", \"desc\": \"凭证 IRI\", \"type\": \"string\", \"enum\": [], \"required\": true}], \"present\": [\"projectId\", \"stage\"], \"present_map\": {\"projectId\": \"测试项目123\", \"stage\": \"sign\"}, \"expires_at\": \"2026-12-15 09:34:50\", \"ttl\": 900}','82e21b9bfafbd07dce53ef952961293a83726c5873da2661ebd65dec6f1c214f'),
(54,'2026-12-15 01:22:16.355','089c2aba7cf546ba827d5b98ca56abc4',NULL,'fzr01','A-01','测试项目123','gate_reject','reject','{\"stage\": \"param\", \"code\": \"card_incomplete\", \"missing\": [\"voucherId\"]}','8dc1a44bd769d97185b2fc520b52e59da64c5863737a3409b99486ea74d47559'),
(55,'2026-12-15 01:22:59.853','6519caca1ff940ff8df00d40c9628728','C5908991a4e8e4584bfcca52b8','fzr01','A-01','测试项目123','card_consumed','pass','{\"fields\": {\"amount\": 880000, \"date\": \"2026-12-15\", \"voucherId\": \"HT-20261215-001\"}, \"mode\": \"fill\"}','16acfd76bd7e9521ebaa108b0c15ce525b45982c8158a5b33156fe1984238715'),
(56,'2026-12-15 01:25:08.615','6bc3f7479eed463c809cd0feb4346131','C41c59ddad3ce4f64ae1539cd5','fzr01','A-01','测试项目123','card_issue','pending','{\"mode\": \"confirm\", \"missing\": [], \"present\": [\"projectId\", \"stage\", \"amount\", \"date\", \"voucherId\"], \"present_map\": {\"projectId\": \"测试项目123\", \"stage\": \"sign\", \"amount\": 880000.0, \"date\": \"2026-12-15\", \"voucherId\": \"HT-20261215-001\"}, \"expires_at\": \"2026-12-15 09:40:08\", \"ttl\": 900}','d8e953256d436333a39688ff2d487a0622ec1cdc1d0c962bf0ba9403327aa89c'),
(57,'2026-12-15 01:25:14.805','e686f904e3ba40a9a6ec725e258f8001','C41c59ddad3ce4f64ae1539cd5','fzr01','A-01','测试项目123','card_consumed','pass','{\"fields\": {\"_confirm\": true}, \"mode\": \"confirm\"}','13c286c0de28b1a0ab6e41d877c555b40903b862907ad41ad5255592297cebe6'),
(58,'2026-12-15 01:25:14.990','e686f904e3ba40a9a6ec725e258f8001',NULL,'fzr01','A-01','测试项目123','forward_fail','error','{\"code\": \"upstream_unreachable\", \"why\": \"外部不可达\", \"upstream\": null, \"receipt\": {\"code\": \"upstream_unreachable\", \"detail\": \"\'ascii\' codec can\'t encode characters in position 16-19: ordinal not in range(128)\"}}','0a5d9c77edf11e18438a5ec4713a7b5749fb27cd7e091c94e69674d46da32014'),
(59,'2026-12-15 01:26:17.492','be8f228d7c4a4385bb742472549997c1','C82fbb643dfb747b7b245188be','fzr01','A-01','测试项目123','card_issue','pending','{\"mode\": \"confirm\", \"missing\": [], \"present\": [\"projectId\", \"stage\", \"amount\", \"date\", \"voucherId\"], \"present_map\": {\"projectId\": \"测试项目123\", \"stage\": \"sign\", \"amount\": 880000.0, \"date\": \"2026-12-15\", \"voucherId\": \"HT-20261215-001\"}, \"expires_at\": \"2026-12-15 09:41:17\", \"ttl\": 900}','4997dfa95ef0be0293b57a962e7ece59382aa5815080f7c257d8b24551a88d49'),
(60,'2026-12-15 01:26:22.894','828772fa5e644125928907a3ade21cac','C82fbb643dfb747b7b245188be','fzr01','A-01','测试项目123','card_consumed','pass','{\"fields\": {\"_confirm\": true}, \"mode\": \"confirm\"}','13c286c0de28b1a0ab6e41d877c555b40903b862907ad41ad5255592297cebe6'),
(61,'2026-12-15 01:26:23.065','828772fa5e644125928907a3ade21cac',NULL,'fzr01','A-01','测试项目123','forward_fail','error','{\"code\": \"upstream_unreachable\", \"why\": \"外部不可达\", \"upstream\": null, \"receipt\": {\"code\": \"upstream_unreachable\", \"detail\": \"\'latin-1\' codec can\'t encode characters in position 0-3: ordinal not in range(256)\"}}','9302b20e3a585722848768090bc54ed90eb7647c6c924dce9b87d556f47bf522'),
(62,'2026-12-15 01:26:45.766','6a0ce9d0eb1f43698e3abdc1dc6935aa','C8b8db46449fa4fc191f032ffa','fzr01','A-01','测试项目123','card_issue','pending','{\"mode\": \"confirm\", \"missing\": [], \"present\": [\"projectId\", \"stage\", \"amount\", \"date\", \"voucherId\"], \"present_map\": {\"projectId\": \"测试项目123\", \"stage\": \"sign\", \"amount\": 880000.0, \"date\": \"2026-12-15\", \"voucherId\": \"HT-20261215-001\"}, \"expires_at\": \"2026-12-15 09:41:45\", \"ttl\": 900}','d71902d5d3f4c7b22b9a9777cc4886d6ecee95cf53fe43a9fe185dbea9f20ba8'),
(63,'2026-12-15 01:26:50.156','8610c30cc73b4013980171b53d991998','C8b8db46449fa4fc191f032ffa','fzr01','A-01','测试项目123','card_consumed','pass','{\"fields\": {\"_confirm\": true}, \"mode\": \"confirm\"}','13c286c0de28b1a0ab6e41d877c555b40903b862907ad41ad5255592297cebe6'),
(64,'2026-12-15 01:26:50.334','8610c30cc73b4013980171b53d991998',NULL,'fzr01','A-01','测试项目123','forward_fail','error','{\"code\": \"param_invalid\", \"why\": \"param_invalid\", \"upstream\": 400, \"receipt\": {\"status\": \"rejected\", \"code\": \"param_invalid\", \"message\": \"projectCode 非法\", \"detail\": {}}}','7a23422aa8c2cd938d5ab8745b75bb8a2fd28fd009cd9a1e88fbce26d6f7cece');
/*!40000 ALTER TABLE `t_action_log` ENABLE KEYS */;
UNLOCK TABLES;
COMMIT;
SET AUTOCOMMIT=@OLD_AUTOCOMMIT;

--
-- Table structure for table `t_event`
--

DROP TABLE IF EXISTS `t_event`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_event` (
  `event_no` varchar(64) NOT NULL COMMENT 'pm:eventNo | 主键，格式 {project_code}-E{n:03d}',
  `project_code` varchar(64) NOT NULL COMMENT 'FK | 锚定 pm:projectHasEvent',
  `event_type` varchar(32) NOT NULL COMMENT 'pm:eventType | evt-sign|evt-accept|evt-first|evt-final|evt-report',
  `action_type` varchar(32) NOT NULL COMMENT 'pm:actionType | act-register|act-modify|act-complete|act-void',
  `occurred_at` datetime NOT NULL COMMENT 'pm:occurredAt 本地时间',
  `operator_id` varchar(64) DEFAULT NULL COMMENT 'pm:operatorId',
  `before_value` varchar(256) DEFAULT NULL COMMENT 'pm:beforeValue 语义由 event_type 决定',
  `after_value` varchar(256) DEFAULT NULL COMMENT 'pm:afterValue  语义由 event_type 决定',
  PRIMARY KEY (`event_no`),
  UNIQUE KEY `uk_event_no_project` (`event_no`,`project_code`),
  KEY `idx_project_time` (`project_code`,`occurred_at`),
  KEY `idx_type_time` (`event_type`,`occurred_at`),
  CONSTRAINT `fk_event_project` FOREIGN KEY (`project_code`) REFERENCES `t_project` (`project_code`) ON UPDATE CASCADE,
  CONSTRAINT `ck_event_type` CHECK (`event_type` in ('evt-sign','evt-accept','evt-first','evt-final','evt-report')),
  CONSTRAINT `ck_action_type` CHECK (`action_type` in ('act-register','act-modify','act-complete','act-void'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='事实层：事件（7 属性）';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `t_event`
--

SET @OLD_AUTOCOMMIT=@@AUTOCOMMIT, @@AUTOCOMMIT=0;
LOCK TABLES `t_event` WRITE;
/*!40000 ALTER TABLE `t_event` DISABLE KEYS */;
/*!40000 ALTER TABLE `t_event` ENABLE KEYS */;
UNLOCK TABLES;
COMMIT;
SET AUTOCOMMIT=@OLD_AUTOCOMMIT;

--
-- Table structure for table `t_ext_fact`
--

DROP TABLE IF EXISTS `t_ext_fact`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_ext_fact` (
  `domain` varchar(16) NOT NULL COMMENT 'contract|first|acceptance|final',
  `project_code` varchar(64) NOT NULL COMMENT '调用键，与 t_project.project_code 对齐',
  `state` varchar(32) NOT NULL COMMENT '外部状态：draft/effective/void/expecting/received/pending/passed',
  `onto_state` varchar(32) DEFAULT NULL COMMENT '对应本体状态本地名，如 state-sign-signed',
  `amount` decimal(14,2) DEFAULT NULL,
  `biz_date` date DEFAULT NULL,
  `doc_no` varchar(64) DEFAULT NULL COMMENT '合同号/发票号/验收单号',
  `bank_ref` varchar(64) DEFAULT NULL COMMENT '到账流水（首付/尾款）',
  `conclusion` varchar(8) DEFAULT NULL COMMENT '验收结论 pass|fail',
  `ver` int(11) NOT NULL DEFAULT 0 COMMENT 'CAS 版本，每次成功写 +1',
  `idem_key` varchar(128) DEFAULT NULL COMMENT '最近一次幂等键',
  `receipt_no` varchar(64) DEFAULT NULL COMMENT '最近一次回执号',
  `updated_at` datetime NOT NULL DEFAULT current_timestamp() ON UPDATE current_timestamp(),
  PRIMARY KEY (`domain`,`project_code`),
  KEY `idx_idem` (`idem_key`),
  CONSTRAINT `ck_ext_domain` CHECK (`domain` in ('contract','first','acceptance','final')),
  CONSTRAINT `ck_ext_state` CHECK (`state` in ('draft','effective','void','expecting','received','pending','passed')),
  CONSTRAINT `ck_ext_ver` CHECK (`ver` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='动力层外部服务事实（mock）';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `t_ext_fact`
--

SET @OLD_AUTOCOMMIT=@@AUTOCOMMIT, @@AUTOCOMMIT=0;
LOCK TABLES `t_ext_fact` WRITE;
/*!40000 ALTER TABLE `t_ext_fact` DISABLE KEYS */;
INSERT INTO `t_ext_fact` VALUES
('acceptance','220385-24045','passed','state-accept-passed',5000.00,'2026-12-15','YS-DEMO-1215083405',NULL,'pass',2,'220385-24045:accept:complete','RCPT-ACCE-20261215083413-c3b4f5','2026-12-15 00:34:13'),
('acceptance','220385-24052','passed','state-accept-passed',498113.21,'2025-11-01','ACC-220385-24052',NULL,'pass',1,NULL,'SEED-ACCE-220385-24052','2026-12-14 04:07:39'),
('acceptance','220385-25062','passed','state-accept-passed',158490.57,'2025-10-03','ACC-220385-25062',NULL,'pass',1,NULL,'SEED-ACCE-220385-25062','2026-12-14 04:07:39'),
('acceptance','220385-25063','passed','state-accept-passed',56603.77,'2025-12-03','ACC-220385-25063',NULL,'pass',1,NULL,'SEED-ACCE-220385-25063','2026-12-14 04:07:39'),
('acceptance','220385-25064','passed','state-accept-passed',554716.98,'2025-10-03','ACC-220385-25064',NULL,'pass',1,NULL,'SEED-ACCE-220385-25064','2026-12-14 04:07:39'),
('acceptance','220385-25065','passed','state-accept-passed',135849.06,'2025-11-03','ACC-220385-25065',NULL,'pass',1,NULL,'SEED-ACCE-220385-25065','2026-12-14 04:07:39'),
('acceptance','220385-25066','passed','state-accept-passed',226415.09,'2025-12-03','ACC-220385-25066',NULL,'pass',1,NULL,'SEED-ACCE-220385-25066','2026-12-14 04:07:39'),
('acceptance','220385-25067','passed','state-accept-passed',3554716.98,'2026-06-25','ACC-220385-25067',NULL,'pass',1,NULL,'SEED-ACCE-220385-25067','2026-12-14 04:07:39'),
('acceptance','220385-25068','passed','state-accept-passed',101886.79,'2026-03-23','ACC-220385-25068',NULL,'pass',1,NULL,'SEED-ACCE-220385-25068','2026-12-14 04:07:39'),
('acceptance','220385-25069','passed','state-accept-passed',735849.06,'2026-06-25','ACC-220385-25069',NULL,'pass',1,NULL,'SEED-ACCE-220385-25069','2026-12-14 04:07:39'),
('acceptance','220385-25070','passed','state-accept-passed',407547.17,'2026-09-11','ACC-220385-25070',NULL,'pass',1,NULL,'SEED-ACCE-220385-25070','2026-12-14 04:07:39'),
('acceptance','220385-25071','passed','state-accept-passed',226415.09,'2026-06-25','ACC-220385-25071',NULL,'pass',1,NULL,'SEED-ACCE-220385-25071','2026-12-14 04:07:39'),
('acceptance','220385-25072','passed','state-accept-passed',0.00,'2026-10-15','ACC-220385-25072',NULL,'pass',1,NULL,'SEED-ACCE-220385-25072','2026-12-14 04:07:39'),
('acceptance','220385-25073','passed','state-accept-passed',67924.53,'2026-09-11','ACC-220385-25073',NULL,'pass',1,NULL,'SEED-ACCE-220385-25073','2026-12-14 04:07:39'),
('acceptance','220385-25074','passed','state-accept-passed',101887.00,'2026-05-28','ACC-220385-25074',NULL,'pass',1,NULL,'SEED-ACCE-220385-25074','2026-12-14 04:07:39'),
('acceptance','220385-25075','passed','state-accept-passed',90566.04,'2026-09-17','ACC-220385-25075',NULL,'pass',1,NULL,'SEED-ACCE-220385-25075','2026-12-14 04:07:39'),
('acceptance','220385-25076','passed','state-accept-passed',56603.77,'2026-06-25','ACC-220385-25076',NULL,'pass',1,NULL,'SEED-ACCE-220385-25076','2026-12-14 04:07:39'),
('acceptance','220385-25077','passed','state-accept-passed',45283.02,'2026-06-30','ACC-220385-25077',NULL,'pass',1,NULL,'SEED-ACCE-220385-25077','2026-12-14 04:07:39'),
('acceptance','220385-25078','passed','state-accept-passed',67924.53,'2026-03-23','ACC-220385-25078',NULL,'pass',1,NULL,'SEED-ACCE-220385-25078','2026-12-14 04:07:39'),
('acceptance','220390','passed','state-accept-passed',459905.66,'2024-12-01','ACC-220390',NULL,'pass',1,NULL,'SEED-ACCE-220390','2026-12-14 04:07:39'),
('acceptance','260385-1','passed','state-accept-passed',488773.58,'2026-05-14','ACC-260385-1',NULL,'pass',1,NULL,'SEED-ACCE-260385-1','2026-12-14 04:07:39'),
('acceptance','260385-10','passed','state-accept-passed',788702.83,'2027-05-30','ACC-260385-10',NULL,'pass',1,NULL,'SEED-ACCE-260385-10','2026-12-14 04:07:39'),
('acceptance','260385-11','passed','state-accept-passed',177735.85,'2026-12-31','ACC-260385-11',NULL,'pass',1,NULL,'SEED-ACCE-260385-11','2026-12-14 04:07:39'),
('acceptance','260385-12','passed','state-accept-passed',77759.43,'2027-05-31','ACC-260385-12',NULL,'pass',1,NULL,'SEED-ACCE-260385-12','2026-12-14 04:07:39'),
('acceptance','260385-13','passed','state-accept-passed',355471.70,'2027-05-31','ACC-260385-13',NULL,'pass',1,NULL,'SEED-ACCE-260385-13','2026-12-14 04:07:39'),
('acceptance','260385-14','passed','state-accept-passed',766485.85,'2026-12-31','ACC-260385-14',NULL,'pass',1,NULL,'SEED-ACCE-260385-14','2026-12-14 04:07:39'),
('acceptance','260385-15','passed','state-accept-passed',5000.00,'2026-12-15','YS-DEMO-1215083350',NULL,'pass',2,'260385-15:accept:complete','RCPT-ACCE-20261215083354-a6c04a','2026-12-15 00:33:55'),
('acceptance','260385-16','passed','state-accept-passed',44433.96,'2026-12-11','ACC-260385-16',NULL,'pass',1,NULL,'SEED-ACCE-260385-16','2026-12-14 04:07:39'),
('acceptance','260385-17','passed','state-accept-passed',933113.21,'2027-04-30','ACC-260385-17',NULL,'pass',1,NULL,'SEED-ACCE-260385-17','2026-12-14 04:07:39'),
('acceptance','260385-18','passed','state-accept-passed',5000.00,'2026-12-15','YS-DEMO-1215083422',NULL,'pass',2,'260385-18:accept:complete','RCPT-ACCE-20261215083426-442cc7','2026-12-15 00:34:26'),
('acceptance','260385-19','passed','state-accept-passed',5000.00,'2026-12-15','YS-DEMO-1215083432',NULL,'pass',2,'260385-19:accept:complete','RCPT-ACCE-20261215083436-bc729c','2026-12-15 00:34:36'),
('acceptance','260385-2','passed','state-accept-passed',222169.81,'2026-06-11','ACC-260385-2',NULL,'pass',1,NULL,'SEED-ACCE-260385-2','2026-12-14 04:07:39'),
('acceptance','260385-3','passed','state-accept-passed',88867.92,'2026-05-21','ACC-260385-3',NULL,'pass',1,NULL,'SEED-ACCE-260385-3','2026-12-14 04:07:39'),
('acceptance','260385-4','passed','state-accept-passed',133301.89,'2026-06-11','ACC-260385-4',NULL,'pass',1,NULL,'SEED-ACCE-260385-4','2026-12-14 04:07:39'),
('acceptance','260385-5','passed','state-accept-passed',99976.42,'2026-06-25','ACC-260385-5',NULL,'pass',1,NULL,'SEED-ACCE-260385-5','2026-12-14 04:07:39'),
('acceptance','260385-7','passed','state-accept-passed',155518.87,'2026-09-23','ACC-260385-7',NULL,'pass',1,NULL,'SEED-ACCE-260385-7','2026-12-14 04:07:39'),
('acceptance','260385-8','passed','state-accept-passed',88867.92,'2026-09-23','ACC-260385-8',NULL,'pass',1,NULL,'SEED-ACCE-260385-8','2026-12-14 04:07:39'),
('acceptance','260385-9','passed','state-accept-passed',66650.94,'2027-01-29','ACC-260385-9',NULL,'pass',1,NULL,'SEED-ACCE-260385-9','2026-12-14 04:07:39'),
('acceptance','BIZ-2026-02','passed','state-accept-passed',33325.47,NULL,'ACC-BIZ-2026-02',NULL,'pass',1,NULL,'SEED-ACCE-BIZ-2026-02','2026-12-14 04:07:39'),
('acceptance','T-9001','passed','state-accept-passed',90000.00,'2026-12-15','ACC-T1',NULL,'pass',2,'a3','RCPT-ACCE-20261215083615-351908','2026-12-15 00:36:15'),
('contract','220385-24045','effective','state-sign-signed',648000.00,'2024-07-01','HT-220385-24045',NULL,NULL,1,NULL,'SEED-CONT-220385-24045','2026-12-14 04:07:39'),
('contract','220385-24052','effective','state-sign-signed',528000.00,'2024-09-01','HT-220385-24052',NULL,NULL,1,NULL,'SEED-CONT-220385-24052','2026-12-14 04:07:39'),
('contract','220385-25062','effective','state-sign-signed',168000.00,'2025-04-01','HT-220385-25062',NULL,NULL,1,NULL,'SEED-CONT-220385-25062','2026-12-14 04:07:39'),
('contract','220385-25063','effective','state-sign-signed',60000.00,'2025-04-01','HT-220385-25063',NULL,NULL,1,NULL,'SEED-CONT-220385-25063','2026-12-14 04:07:39'),
('contract','220385-25064','effective','state-sign-signed',588000.00,'2025-04-20','HT-220385-25064',NULL,NULL,1,NULL,'SEED-CONT-220385-25064','2026-12-14 04:07:39'),
('contract','220385-25065','effective','state-sign-signed',144000.00,'2025-05-20','HT-220385-25065',NULL,NULL,1,NULL,'SEED-CONT-220385-25065','2026-12-14 04:07:39'),
('contract','220385-25066','effective','state-sign-signed',240000.00,'2025-05-11','HT-220385-25066',NULL,NULL,1,NULL,'SEED-CONT-220385-25066','2026-12-14 04:07:39'),
('contract','220385-25067','effective','state-sign-signed',3768000.00,'2025-06-02','HT-220385-25067',NULL,NULL,1,NULL,'SEED-CONT-220385-25067','2026-12-14 04:07:39'),
('contract','220385-25068','effective','state-sign-signed',108000.00,'2025-06-01','HT-220385-25068',NULL,NULL,1,NULL,'SEED-CONT-220385-25068','2026-12-14 04:07:39'),
('contract','220385-25069','effective','state-sign-signed',780000.00,'2025-07-01','HT-220385-25069',NULL,NULL,1,NULL,'SEED-CONT-220385-25069','2026-12-14 04:07:39'),
('contract','220385-25070','effective','state-sign-signed',432000.00,'2025-07-01','HT-220385-25070',NULL,NULL,1,NULL,'SEED-CONT-220385-25070','2026-12-14 04:07:39'),
('contract','220385-25071','effective','state-sign-signed',240000.00,'2025-07-01','HT-220385-25071',NULL,NULL,1,NULL,'SEED-CONT-220385-25071','2026-12-14 04:07:39'),
('contract','220385-25072','effective','state-sign-signed',648000.00,'2025-08-20','HT-220385-25072',NULL,NULL,1,NULL,'SEED-CONT-220385-25072','2026-12-14 04:07:39'),
('contract','220385-25073','effective','state-sign-signed',72000.00,'2025-09-01','HT-220385-25073',NULL,NULL,1,NULL,'SEED-CONT-220385-25073','2026-12-14 04:07:39'),
('contract','220385-25074','effective','state-sign-signed',144000.00,'2025-09-30','HT-220385-25074',NULL,NULL,1,NULL,'SEED-CONT-220385-25074','2026-12-14 04:07:39'),
('contract','220385-25075','effective','state-sign-signed',96000.00,'2025-11-01','HT-220385-25075',NULL,NULL,1,NULL,'SEED-CONT-220385-25075','2026-12-14 04:07:39'),
('contract','220385-25076','effective','state-sign-signed',60000.00,'2025-11-01','HT-220385-25076',NULL,NULL,1,NULL,'SEED-CONT-220385-25076','2026-12-14 04:07:39'),
('contract','220385-25077','effective','state-sign-signed',48000.00,'2025-11-01','HT-220385-25077',NULL,NULL,1,NULL,'SEED-CONT-220385-25077','2026-12-14 04:07:39'),
('contract','220385-25078','effective','state-sign-signed',72000.00,'2025-11-01','HT-220385-25078',NULL,NULL,1,NULL,'SEED-CONT-220385-25078','2026-12-14 04:07:39'),
('contract','220390','effective','state-sign-signed',487500.00,'2023-12-01','HT-220390',NULL,NULL,1,NULL,'SEED-CONT-220390','2026-12-14 04:07:39'),
('contract','260385-1','effective','state-sign-signed',518100.00,'2026-01-01','HT-260385-1',NULL,NULL,1,NULL,'SEED-CONT-260385-1','2026-12-14 04:07:39'),
('contract','260385-10','effective','state-sign-signed',836025.00,'2026-05-29','HT-260385-10',NULL,NULL,1,NULL,'SEED-CONT-260385-10','2026-12-14 04:07:39'),
('contract','260385-11','effective','state-sign-signed',188400.00,'2026-05-29','HT-260385-11',NULL,NULL,1,NULL,'SEED-CONT-260385-11','2026-12-14 04:07:39'),
('contract','260385-12','effective','state-sign-signed',82425.00,'2026-06-30','HT-260385-12',NULL,NULL,1,NULL,'SEED-CONT-260385-12','2026-12-14 04:07:39'),
('contract','260385-13','effective','state-sign-signed',376800.00,'2026-06-30','HT-260385-13',NULL,NULL,1,NULL,'SEED-CONT-260385-13','2026-12-14 04:07:39'),
('contract','260385-14','effective','state-sign-signed',812475.00,'2026-06-30','HT-260385-14',NULL,NULL,1,NULL,'SEED-CONT-260385-14','2026-12-14 04:07:39'),
('contract','260385-15','effective','state-sign-signed',82425.00,'2026-07-22','HT-260385-15',NULL,NULL,1,NULL,'SEED-CONT-260385-15','2026-12-14 04:07:39'),
('contract','260385-16','effective','state-sign-signed',47100.00,'2026-07-22','HT-260385-16',NULL,NULL,1,NULL,'SEED-CONT-260385-16','2026-12-14 04:07:39'),
('contract','260385-17','effective','state-sign-signed',989100.00,'2026-08-18','HT-260385-17',NULL,NULL,1,NULL,'SEED-CONT-260385-17','2026-12-14 04:07:39'),
('contract','260385-18','effective','state-sign-signed',58875.00,'2026-08-18','HT-260385-18',NULL,NULL,1,NULL,'SEED-CONT-260385-18','2026-12-14 04:07:39'),
('contract','260385-19','effective','state-sign-signed',400350.00,'2026-08-18','HT-260385-19',NULL,NULL,1,NULL,'SEED-CONT-260385-19','2026-12-14 04:07:39'),
('contract','260385-2','effective','state-sign-signed',235500.00,'2026-01-01','HT-260385-2',NULL,NULL,1,NULL,'SEED-CONT-260385-2','2026-12-14 04:07:39'),
('contract','260385-20','effective','state-sign-signed',82425.00,'2026-08-18','HT-260385-20',NULL,NULL,1,NULL,'SEED-CONT-260385-20','2026-12-14 04:07:39'),
('contract','260385-21','effective','state-sign-signed',82425.00,'2026-09-30','HT-260385-21',NULL,NULL,1,NULL,'SEED-CONT-260385-21','2026-12-14 04:07:39'),
('contract','260385-22','effective','state-sign-signed',94200.00,'2026-09-30','HT-260385-22',NULL,NULL,1,NULL,'SEED-CONT-260385-22','2026-12-14 04:07:39'),
('contract','260385-23','effective','state-sign-signed',47100.00,'2026-09-30','HT-260385-23',NULL,NULL,1,NULL,'SEED-CONT-260385-23','2026-12-14 04:07:39'),
('contract','260385-24','effective','state-sign-signed',200175.00,'2026-09-30','HT-260385-24',NULL,NULL,1,NULL,'SEED-CONT-260385-24','2026-12-14 04:07:39'),
('contract','260385-25','effective','state-sign-signed',164850.00,'2026-09-30','HT-260385-25',NULL,NULL,1,NULL,'SEED-CONT-260385-25','2026-12-14 04:07:39'),
('contract','260385-26','effective','state-sign-signed',604800.00,'2026-10-10','HT-260385-26',NULL,NULL,1,NULL,'SEED-CONT-260385-26','2026-12-14 04:07:39'),
('contract','260385-3','effective','state-sign-signed',94200.00,'2026-01-01','HT-260385-3',NULL,NULL,1,NULL,'SEED-CONT-260385-3','2026-12-14 04:07:39'),
('contract','260385-4','effective','state-sign-signed',141300.00,'2026-02-01','HT-260385-4',NULL,NULL,1,NULL,'SEED-CONT-260385-4','2026-12-14 04:07:39'),
('contract','260385-5','effective','state-sign-signed',105975.00,'2026-02-01','HT-260385-5',NULL,NULL,1,NULL,'SEED-CONT-260385-5','2026-12-14 04:07:39'),
('contract','260385-6','effective','state-sign-signed',3803325.00,'2026-03-01','HT-260385-6',NULL,NULL,1,NULL,'SEED-CONT-260385-6','2026-12-14 04:07:39'),
('contract','260385-7','effective','state-sign-signed',164850.00,'2026-04-01','HT-260385-7',NULL,NULL,1,NULL,'SEED-CONT-260385-7','2026-12-14 04:07:39'),
('contract','260385-8','effective','state-sign-signed',94200.00,'2026-04-01','HT-260385-8',NULL,NULL,1,NULL,'SEED-CONT-260385-8','2026-12-14 04:07:39'),
('contract','260385-9','effective','state-sign-signed',70650.00,'2026-05-03','HT-260385-9',NULL,NULL,1,NULL,'SEED-CONT-260385-9','2026-12-14 04:07:39'),
('contract','BIZ-2026-01','draft','state-sign-unsigned',353250.00,'2027-03-27','HT-BIZ-2026-01',NULL,NULL,1,NULL,'SEED-CONT-BIZ-2026-01','2026-12-14 04:07:39'),
('contract','BIZ-2026-02','draft','state-sign-unsigned',35325.00,'2026-12-25','HT-BIZ-2026-02',NULL,NULL,1,NULL,'SEED-CONT-BIZ-2026-02','2026-12-14 04:07:39'),
('contract','BIZ-2026-03','draft','state-sign-unsigned',388575.00,'2026-12-25','HT-BIZ-2026-03',NULL,NULL,1,NULL,'SEED-CONT-BIZ-2026-03','2026-12-14 04:07:39'),
('contract','T-9001','effective','state-sign-signed',100000.00,'2026-12-14','HT-T1',NULL,NULL,2,'s2','RCPT-CONT-20261215083613-37c08c','2026-12-15 00:36:14'),
('final','220385-24045','received','state-final-paid',72000.00,'2026-12-15','WK-DEMO-1215083405','BANK-WK-DEMO-1215083405',NULL,2,'220385-24045:final:complete','RCPT-FUND-20261215083417-6565fb','2026-12-15 00:34:17'),
('final','220385-24052','received','state-final-paid',369600.00,'2026-06-30','INV2-220385-24052','BR2-220385-24052',NULL,1,NULL,'SEED-FINA-220385-24052','2026-12-14 04:07:39'),
('final','220385-25062','received','state-final-paid',117600.00,'2026-06-30','INV2-220385-25062','BR2-220385-25062',NULL,1,NULL,'SEED-FINA-220385-25062','2026-12-14 04:07:39'),
('final','220385-25063','received','state-final-paid',42000.00,'2026-09-21','INV2-220385-25063','BR2-220385-25063',NULL,1,NULL,'SEED-FINA-220385-25063','2026-12-14 04:07:39'),
('final','220385-25064','received','state-final-paid',411600.00,'2026-06-30','INV2-220385-25064','BR2-220385-25064',NULL,1,NULL,'SEED-FINA-220385-25064','2026-12-14 04:07:39'),
('final','220385-25065','received','state-final-paid',100800.00,'2026-06-30','INV2-220385-25065','BR2-220385-25065',NULL,1,NULL,'SEED-FINA-220385-25065','2026-12-14 04:07:39'),
('final','220385-25066','received','state-final-paid',168000.00,'2026-11-09','INV2-220385-25066','BR2-220385-25066',NULL,1,NULL,'SEED-FINA-220385-25066','2026-12-14 04:07:39'),
('final','220385-25067','received','state-final-paid',72000.00,'2026-12-14','WK-DEMO-1214172955','BANK-WK-DEMO-1214172955',NULL,2,'220385-25067:final:complete','RCPT-FUND-20261214173004-7a79fb','2026-12-14 09:30:04'),
('final','220385-25068','received','state-final-paid',75600.00,'2026-11-25','INV2-220385-25068','BR2-220385-25068',NULL,1,NULL,'SEED-FINA-220385-25068','2026-12-14 04:07:39'),
('final','220385-25069','received','state-final-paid',546000.00,'2026-11-19','INV2-220385-25069','BR2-220385-25069',NULL,1,NULL,'SEED-FINA-220385-25069','2026-12-14 04:07:39'),
('final','220385-25070','expecting','state-final-unpaid',302400.00,'2027-01-10','INV2-220385-25070',NULL,NULL,1,NULL,'SEED-FINA-220385-25070','2026-12-14 04:07:39'),
('final','220385-25071','expecting','state-final-unpaid',168000.00,'2026-10-25','INV2-220385-25071',NULL,NULL,1,NULL,'SEED-FINA-220385-25071','2026-12-14 04:07:39'),
('final','220385-25072','expecting','state-final-unpaid',453600.00,'2026-12-15','INV2-220385-25072',NULL,NULL,1,NULL,'SEED-FINA-220385-25072','2026-12-14 04:07:39'),
('final','220385-25073','expecting','state-final-unpaid',50400.00,'2026-12-11','INV2-220385-25073',NULL,NULL,1,NULL,'SEED-FINA-220385-25073','2026-12-14 04:07:39'),
('final','220385-25074','expecting','state-final-unpaid',64800.00,'2026-09-28','INV2-220385-25074',NULL,NULL,1,NULL,'SEED-FINA-220385-25074','2026-12-14 04:07:39'),
('final','220385-25075','received','state-final-paid',72000.00,'2026-12-14','WK-DEMO-1214173123','BANK-WK-DEMO-1214173123',NULL,2,'220385-25075:final:complete','RCPT-FUND-20261214173134-46dc7d','2026-12-14 09:31:34'),
('final','220385-25076','received','state-final-paid',42000.00,'2026-11-19','INV2-220385-25076','BR2-220385-25076',NULL,1,NULL,'SEED-FINA-220385-25076','2026-12-14 04:07:39'),
('final','220385-25077','expecting','state-final-unpaid',33600.00,'2026-10-25','INV2-220385-25077',NULL,NULL,1,NULL,'SEED-FINA-220385-25077','2026-12-14 04:07:39'),
('final','220385-25078','received','state-final-paid',50400.00,'2026-11-03','INV2-220385-25078','BR2-220385-25078',NULL,1,NULL,'SEED-FINA-220385-25078','2026-12-14 04:07:39'),
('final','220390','received','state-final-paid',24375.00,'2026-06-30','INV2-220390','BR2-220390',NULL,1,NULL,'SEED-FINA-220390','2026-12-14 04:07:39'),
('final','260385-1','received','state-final-paid',362670.00,'2026-11-17','INV2-260385-1','BR2-260385-1',NULL,1,NULL,'SEED-FINA-260385-1','2026-12-14 04:07:39'),
('final','260385-15','received','state-final-paid',72000.00,'2026-12-15','WK-DEMO-1215083350','BANK-WK-DEMO-1215083350',NULL,2,'260385-15:final:complete','RCPT-FUND-20261215083358-545609','2026-12-15 00:33:59'),
('final','260385-18','received','state-final-paid',72000.00,'2026-12-15','WK-DEMO-1215083422','BANK-WK-DEMO-1215083422',NULL,2,'260385-18:final:complete','RCPT-FUND-20261215083430-466c42','2026-12-15 00:34:31'),
('final','260385-19','received','state-final-paid',72000.00,'2026-12-15','WK-DEMO-1215083432','BANK-WK-DEMO-1215083432',NULL,2,'260385-19:final:complete','RCPT-FUND-20261215083440-07399a','2026-12-15 00:34:41'),
('final','260385-2','received','state-final-paid',164850.00,'2026-11-19','INV2-260385-2','BR2-260385-2',NULL,1,NULL,'SEED-FINA-260385-2','2026-12-14 04:07:39'),
('final','260385-3','received','state-final-paid',65940.00,'2026-11-03','INV2-260385-3','BR2-260385-3',NULL,1,NULL,'SEED-FINA-260385-3','2026-12-14 04:07:39'),
('final','260385-4','received','state-final-paid',98910.00,'2026-11-19','INV2-260385-4','BR2-260385-4',NULL,1,NULL,'SEED-FINA-260385-4','2026-12-14 04:07:39'),
('final','260385-5','received','state-final-paid',74182.50,'2026-11-19','INV2-260385-5','BR2-260385-5',NULL,1,NULL,'SEED-FINA-260385-5','2026-12-14 04:07:39'),
('final','260385-7','expecting','state-final-unpaid',115395.00,'2026-12-23','INV2-260385-7',NULL,NULL,1,NULL,'SEED-FINA-260385-7','2026-12-14 04:07:39'),
('final','T-9001','received','state-final-paid',70000.00,'2026-12-15','INV2-T1','BR2-T1',NULL,2,'f2','RCPT-FUND-20261215083616-d1b0fd','2026-12-15 00:36:16'),
('first','220385-24045','received','state-first-paid',48000.00,'2026-12-15','SK-DEMO-1215083405','BANK-SK-DEMO-1215083405',NULL,2,'220385-24045:first:complete','RCPT-FUND-20261215083409-d789bf','2026-12-15 00:34:09'),
('first','220385-24052','expecting','state-first-unpaid',8000.00,'2026-12-14','INV-DEMO-001',NULL,NULL,1,'220385-24052:first','RCPT-FUND-20261214141124-9ef94c','2026-12-14 06:11:24'),
('first','220385-25062','expecting','state-first-unpaid',1200.00,'2026-12-14','INV-HOST-001',NULL,NULL,1,'220385-25062:first','RCPT-FUND-20261214143244-ea63b9','2026-12-14 06:32:44'),
('first','220385-25063','expecting','state-first-unpaid',8000.00,'2026-12-14','INV-DEMO-001',NULL,NULL,1,'220385-25063:first','RCPT-FUND-20261214170840-445e60','2026-12-14 09:08:40'),
('first','220385-25064','expecting','state-first-unpaid',1000.00,'2026-12-14','V-MCP',NULL,NULL,1,'220385-25064:first','RCPT-FUND-20261214172424-966812','2026-12-14 09:24:24'),
('first','220385-25065','expecting','state-first-unpaid',1000.00,'2026-12-15','V-MCP',NULL,NULL,1,'220385-25065:first','RCPT-FUND-20261215083532-15f509','2026-12-15 00:35:32'),
('first','220385-25066','expecting','state-first-unpaid',1000.00,'2026-12-15','V-MCP',NULL,NULL,1,'220385-25066:first','RCPT-FUND-20261215085032-bf7057','2026-12-15 00:50:32'),
('first','220385-25067','expecting','state-first-unpaid',48000.00,'2026-12-14','SK-DEMO-1214172955',NULL,NULL,1,'220385-25067:first','RCPT-FUND-20261214172957-0cb214','2026-12-14 09:29:57'),
('first','220385-25070','expecting','state-first-unpaid',5000.00,'2026-12-14','INV-2026-0001',NULL,NULL,1,'220385-25070:first','RCPT-FUND-20261214140557-2b0818','2026-12-14 06:05:57'),
('first','220385-25071','expecting','state-first-unpaid',5000.00,'2026-12-14','INV-E1-001',NULL,NULL,1,'220385-25071:first','RCPT-FUND-20261214140634-9b6317','2026-12-14 06:06:34'),
('first','220385-25072','expecting','state-first-unpaid',8000.00,'2026-12-15','INV-E3-001',NULL,NULL,1,'220385-25072:first','RCPT-FUND-20261214140706-7f2287','2026-12-14 06:07:06'),
('first','220385-25073','expecting','state-first-unpaid',21600.00,NULL,'INV1-220385-25073',NULL,NULL,1,NULL,'SEED-FIRS-220385-25073','2026-12-14 04:07:39'),
('first','220385-25074','expecting','state-first-unpaid',3000.00,'2026-12-14','INV-E8-001',NULL,NULL,1,'220385-25074:first','RCPT-FUND-20261214140710-a7b940','2026-12-14 06:07:10'),
('first','220385-25075','received','state-first-paid',48000.00,'2026-12-14','SK-DEMO-1214173123','BANK-SK-DEMO-1214173123',NULL,2,'220385-25075:first:complete','RCPT-FUND-20261214173128-9c1ab3','2026-12-14 09:31:28'),
('first','260385-1','received','state-first-paid',155430.00,'2026-03-02','INV1-260385-1','BR-260385-1',NULL,1,NULL,'SEED-FIRS-260385-1','2026-12-14 04:07:39'),
('first','260385-10','received','state-first-paid',250807.50,'2026-06-29','INV1-260385-10','BR-260385-10',NULL,1,NULL,'SEED-FIRS-260385-10','2026-12-14 04:07:39'),
('first','260385-11','received','state-first-paid',56520.00,'2026-06-29','INV1-260385-11','BR-260385-11',NULL,1,NULL,'SEED-FIRS-260385-11','2026-12-14 04:07:39'),
('first','260385-12','received','state-first-paid',24727.50,'2026-08-11','INV1-260385-12','BR-260385-12',NULL,1,NULL,'SEED-FIRS-260385-12','2026-12-14 04:07:39'),
('first','260385-13','received','state-first-paid',113040.00,'2026-08-11','INV1-260385-13','BR-260385-13',NULL,1,NULL,'SEED-FIRS-260385-13','2026-12-14 04:07:39'),
('first','260385-14','received','state-first-paid',243742.50,'2026-08-11','INV1-260385-14','BR-260385-14',NULL,1,NULL,'SEED-FIRS-260385-14','2026-12-14 04:07:39'),
('first','260385-15','received','state-first-paid',24727.50,'2026-09-17','INV1-260385-15','BR-260385-15',NULL,1,NULL,'SEED-FIRS-260385-15','2026-12-14 04:07:39'),
('first','260385-16','received','state-first-paid',14130.00,'2026-09-21','INV1-260385-16','BR-260385-16',NULL,1,NULL,'SEED-FIRS-260385-16','2026-12-14 04:07:39'),
('first','260385-17','received','state-first-paid',296730.00,'2026-09-21','INV1-260385-17','BR-260385-17',NULL,1,NULL,'SEED-FIRS-260385-17','2026-12-14 04:07:39'),
('first','260385-18','received','state-first-paid',17662.50,'2026-09-21','INV1-260385-18','BR-260385-18',NULL,1,NULL,'SEED-FIRS-260385-18','2026-12-14 04:07:39'),
('first','260385-19','received','state-first-paid',120105.00,'2026-09-21','INV1-260385-19','BR-260385-19',NULL,1,NULL,'SEED-FIRS-260385-19','2026-12-14 04:07:39'),
('first','260385-2','received','state-first-paid',70650.00,'2026-03-02','INV1-260385-2','BR-260385-2',NULL,1,NULL,'SEED-FIRS-260385-2','2026-12-14 04:07:39'),
('first','260385-20','received','state-first-paid',24727.50,'2026-10-09','INV1-260385-20','BR-260385-20',NULL,1,NULL,'SEED-FIRS-260385-20','2026-12-14 04:07:39'),
('first','260385-21','received','state-first-paid',24727.50,'2026-10-26','INV1-260385-21','BR-260385-21',NULL,1,NULL,'SEED-FIRS-260385-21','2026-12-14 04:07:39'),
('first','260385-22','received','state-first-paid',28260.00,'2026-10-26','INV1-260385-22','BR-260385-22',NULL,1,NULL,'SEED-FIRS-260385-22','2026-12-14 04:07:39'),
('first','260385-23','received','state-first-paid',14130.00,'2026-10-26','INV1-260385-23','BR-260385-23',NULL,1,NULL,'SEED-FIRS-260385-23','2026-12-14 04:07:39'),
('first','260385-24','received','state-first-paid',48000.00,'2026-12-15','SK-DEMO-1215083315','BANK-SK-DEMO-1215083315',NULL,2,'260385-24:first:complete','RCPT-FUND-20261215083317-abe27e','2026-12-15 00:33:17'),
('first','260385-25','received','state-first-paid',49455.00,'2026-10-26','INV1-260385-25','BR-260385-25',NULL,1,NULL,'SEED-FIRS-260385-25','2026-12-14 04:07:39'),
('first','260385-26','received','state-first-paid',181440.00,'2026-11-04','INV1-260385-26','BR-260385-26',NULL,1,NULL,'SEED-FIRS-260385-26','2026-12-14 04:07:39'),
('first','260385-3','received','state-first-paid',28260.00,'2026-03-02','INV1-260385-3','BR-260385-3',NULL,1,NULL,'SEED-FIRS-260385-3','2026-12-14 04:07:39'),
('first','260385-4','received','state-first-paid',42390.00,'2026-04-02','INV1-260385-4','BR-260385-4',NULL,1,NULL,'SEED-FIRS-260385-4','2026-12-14 04:07:39'),
('first','260385-5','received','state-first-paid',31792.50,'2026-04-02','INV1-260385-5','BR-260385-5',NULL,1,NULL,'SEED-FIRS-260385-5','2026-12-14 04:07:39'),
('first','260385-6','received','state-first-paid',1140997.50,'2026-04-30','INV1-260385-6','BR-260385-6',NULL,1,NULL,'SEED-FIRS-260385-6','2026-12-14 04:07:39'),
('first','260385-7','received','state-first-paid',49455.00,'2026-05-31','INV1-260385-7','BR-260385-7',NULL,1,NULL,'SEED-FIRS-260385-7','2026-12-14 04:07:39'),
('first','260385-8','received','state-first-paid',28260.00,'2026-05-31','INV1-260385-8','BR-260385-8',NULL,1,NULL,'SEED-FIRS-260385-8','2026-12-14 04:07:39'),
('first','260385-9','received','state-first-paid',21195.00,'2026-07-02','INV1-260385-9','BR-260385-9',NULL,1,NULL,'SEED-FIRS-260385-9','2026-12-14 04:07:39'),
('first','BIZ-2026-01','expecting','state-first-unpaid',176625.00,'2027-04-27','INV1-BIZ-2026-01',NULL,NULL,1,NULL,'SEED-FIRS-BIZ-2026-01','2026-12-14 04:07:39'),
('first','T-9001','received','state-first-paid',31000.00,'2026-12-16','INV-T2','BR-T1',NULL,3,'k5','RCPT-FUND-20261215083612-e2c948','2026-12-15 00:36:12');
/*!40000 ALTER TABLE `t_ext_fact` ENABLE KEYS */;
UNLOCK TABLES;
COMMIT;
SET AUTOCOMMIT=@OLD_AUTOCOMMIT;

--
-- Table structure for table `t_project`
--

DROP TABLE IF EXISTS `t_project`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_project` (
  `project_code` varchar(64) NOT NULL COMMENT 'pm:projectCode | 主键',
  `project_name` varchar(256) NOT NULL COMMENT 'pm:projectName',
  `demand_dept` varchar(64) DEFAULT NULL COMMENT 'pm:demandDept 源为需求分类复合枚举（来源-部门）',
  `workload` decimal(10,2) DEFAULT NULL COMMENT 'pm:workload 人月（源表口径）',
  `project_type` varchar(32) DEFAULT NULL COMMENT 'pm:projectType | ptype-entrust|ptype-general',
  `milestone` varchar(32) DEFAULT NULL COMMENT 'pm:milestone | ms-sign|ms-first|ms-accept|ms-final',
  `sign_state` varchar(32) DEFAULT NULL COMMENT 'pm:signingState | state-sign-*',
  `sign_amount` decimal(14,2) DEFAULT NULL COMMENT 'pm:signingAmount',
  `sign_date` date DEFAULT NULL COMMENT 'pm:signingDate',
  `sign_tracking` varchar(256) DEFAULT NULL COMMENT 'pm:signingTracking 快照',
  `first_state` varchar(32) DEFAULT NULL COMMENT 'pm:firstPaymentState | state-first-*',
  `first_amount` decimal(14,2) DEFAULT NULL COMMENT 'pm:firstPaymentAmount',
  `first_date` date DEFAULT NULL COMMENT 'pm:firstPaymentDate',
  `accept_state` varchar(32) DEFAULT NULL COMMENT 'pm:acceptanceState | state-accept-*',
  `accept_amount` decimal(14,2) DEFAULT NULL COMMENT 'pm:acceptanceAmount',
  `accept_date` date DEFAULT NULL COMMENT 'pm:acceptanceDate',
  `actual_meeting` date DEFAULT NULL COMMENT 'pm:actualMeeting 可空',
  `accept_tracking` varchar(256) DEFAULT NULL COMMENT 'pm:acceptanceTracking 快照',
  `final_state` varchar(32) DEFAULT NULL COMMENT 'pm:finalPaymentState | state-final-*',
  `final_amount` decimal(14,2) DEFAULT NULL COMMENT 'pm:finalPaymentAmount',
  `final_date` date DEFAULT NULL COMMENT 'pm:finalPaymentDate',
  PRIMARY KEY (`project_code`),
  KEY `idx_milestone` (`milestone`),
  KEY `idx_sign_date` (`sign_date`),
  CONSTRAINT `ck_project_type` CHECK (`project_type` is null or `project_type` in ('ptype-entrust','ptype-general')),
  CONSTRAINT `ck_milestone` CHECK (`milestone` is null or `milestone` in ('ms-sign','ms-first','ms-accept','ms-final')),
  CONSTRAINT `ck_sign_state` CHECK (`sign_state` is null or `sign_state` in ('state-sign-unsigned','state-sign-signed','state-sign-void')),
  CONSTRAINT `ck_first_state` CHECK (`first_state` is null or `first_state` in ('state-first-unpaid','state-first-paid')),
  CONSTRAINT `ck_accept_state` CHECK (`accept_state` is null or `accept_state` in ('state-accept-pending','state-accept-passed')),
  CONSTRAINT `ck_final_state` CHECK (`final_state` is null or `final_state` in ('state-final-unpaid','state-final-paid'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='事实层：项目（21 属性）';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `t_project`
--

SET @OLD_AUTOCOMMIT=@@AUTOCOMMIT, @@AUTOCOMMIT=0;
LOCK TABLES `t_project` WRITE;
/*!40000 ALTER TABLE `t_project` DISABLE KEYS */;
INSERT INTO `t_project` VALUES
('220385-24045','云平台技术支持服务项目2024年','技术服务-科技',27.00,'ptype-general','ms-final','state-sign-signed',648000.00,'2024-07-01',NULL,'state-first-paid',NULL,NULL,'state-accept-passed',NULL,NULL,'2025-09-01',NULL,'state-final-paid',NULL,NULL),
('220385-24052','户外生活项目二期','业务需求-商户',22.00,'ptype-general','ms-final','state-sign-signed',528000.00,'2024-09-01',NULL,NULL,NULL,NULL,'state-accept-passed',498113.21,'2025-11-01','2025-11-01',NULL,'state-final-paid',369600.00,'2026-06-30'),
('220385-25062','“恋爱记”线上发卡业务整合项目','业务需求-个金',7.00,'ptype-general','ms-final','state-sign-signed',168000.00,'2025-04-01',NULL,NULL,NULL,NULL,'state-accept-passed',158490.57,'2025-10-03','2025-10-03',NULL,'state-final-paid',117600.00,'2026-06-30'),
('220385-25063','个人贷款可视化数据看板及提示反馈功能项目','业务需求-机构',2.50,'ptype-general','ms-final','state-sign-signed',60000.00,'2025-04-01',NULL,NULL,NULL,NULL,'state-accept-passed',56603.77,'2025-12-03','2026-02-01',NULL,'state-final-paid',42000.00,'2026-09-21'),
('220385-25064','对公涉赌涉诈二期','业务需求-结算',24.50,'ptype-general','ms-final','state-sign-signed',588000.00,'2025-04-20',NULL,NULL,NULL,NULL,'state-accept-passed',554716.98,'2025-10-03','2025-10-03',NULL,'state-final-paid',411600.00,'2026-06-30'),
('220385-25065','高速ETC扩展应用改造','业务需求-公司',6.00,'ptype-general','ms-final','state-sign-signed',144000.00,'2025-05-20',NULL,NULL,NULL,NULL,'state-accept-passed',135849.06,'2025-11-03','2025-11-03',NULL,'state-final-paid',100800.00,'2026-06-30'),
('220385-25066','烟草商叶云贷二期项目','业务需求-普惠',10.00,'ptype-general','ms-final','state-sign-signed',240000.00,'2025-05-11',NULL,NULL,NULL,NULL,'state-accept-passed',226415.09,'2025-12-03','2026-05-14','2026.12月份已提交OA，项目经理赵娅倩上周出差了，未赶上4月份验收评审会，计划5.14上会','state-final-paid',168000.00,'2026-11-09'),
('220385-25067','2025年存量物理子系统云原生与信创改造','总行推分-科技',157.00,'ptype-general','ms-accept','state-sign-signed',3768000.00,'2025-06-02',NULL,NULL,NULL,NULL,'state-accept-passed',3554716.98,'2026-06-25','2026-06-26','6.25已上会，验收报告正在找业务签字，预计6月29日提交','state-final-unpaid',2637600.00,'2026-10-26'),
('220385-25068','烟草手机银行线上签约项目','业务需求-网金',4.50,'ptype-general','ms-final','state-sign-signed',108000.00,'2025-06-01',NULL,NULL,NULL,NULL,'state-accept-passed',101886.79,'2026-03-23','2026-05-14','oa3月提了，实际5月，PM出差了','state-final-paid',75600.00,'2026-11-25'),
('220385-25069','结算部风险预警控制','业务需求-结算',32.50,'ptype-general','ms-final','state-sign-signed',780000.00,'2025-07-01',NULL,NULL,NULL,NULL,'state-accept-passed',735849.06,'2026-06-25','2026-06-25','6.25已上会，验收报告正在找业务签字，预计6月29日提交','state-final-paid',546000.00,'2026-11-19'),
('220385-25070','数字对公长尾二期','业务需求-结算',18.00,'ptype-general','ms-accept','state-sign-signed',432000.00,'2025-07-01',NULL,NULL,NULL,NULL,'state-accept-passed',407547.17,'2026-09-11','2026-09-10','9月10号验收会已通过','state-final-unpaid',302400.00,'2027-01-10'),
('220385-25071','技术创新专项贷项目','业务需求-公司',10.00,'ptype-general','ms-accept','state-sign-signed',240000.00,'2025-07-01',NULL,NULL,NULL,NULL,'state-accept-passed',226415.09,'2026-06-25','2026-06-25','6.25已上会，验收报告正在找业务签字，预计6月29日提交','state-final-unpaid',168000.00,'2026-10-25'),
('220385-25072','云平台技术支持服务项目2025年','技术服务-科技',27.00,'ptype-general','ms-accept','state-sign-signed',648000.00,'2025-08-20',NULL,NULL,NULL,NULL,'state-accept-passed',0.00,'2026-10-15','2026-10-15','该项目25年8月11号办的入场，合同一年，因一年的打卡实际工作日相比金科要求的日期少十来天，预计8月底才能打完考勤','state-final-unpaid',453600.00,'2026-12-15'),
('220385-25073','宜昌公积金个贷合同线上面签项目','业务需求-公司',3.00,'ptype-general','ms-accept','state-sign-signed',72000.00,'2025-09-01',NULL,NULL,21600.00,NULL,'state-accept-passed',67924.53,'2026-09-11','2026-09-11','已上验收评审会0813,待911提','state-final-unpaid',50400.00,'2026-12-11'),
('220385-25074','黑灰产数据探测系统','业务需求-公司',6.00,'ptype-general','ms-accept','state-sign-signed',144000.00,'2025-09-30',NULL,NULL,NULL,NULL,'state-accept-passed',101887.00,'2026-05-28','2026-05-28','问题：欧冶验收未通过，意外影响导致迁延追溯关联项目审视，需扣1.5人月，客户给补在XX项目中体现（订单10人月，实际8.5，通过加班补回）','state-final-unpaid',64800.00,'2026-09-28'),
('220385-25075','两农信用价值贷项目','业务需求-网金',4.00,'ptype-general','ms-final','state-sign-signed',96000.00,'2025-11-01',NULL,'state-first-paid',NULL,NULL,'state-accept-passed',90566.04,'2026-09-17','2026-09-17','9月17号已上验收评审会','state-final-paid',67200.00,'2027-01-17'),
('220385-25076','个人贷款债项管理（优化升级）项目','业务需求-公司',2.50,'ptype-general','ms-final','state-sign-signed',60000.00,'2025-11-01',NULL,NULL,NULL,NULL,'state-accept-passed',56603.77,'2026-06-25','2026-06-25','6.25已上会，验收报告正在找业务签字，预计6月29日提交','state-final-paid',42000.00,'2026-11-19'),
('220385-25077','对公押品电子权证数据端口搭建项目','业务需求-公司',2.00,'ptype-general','ms-accept','state-sign-signed',48000.00,'2025-11-01',NULL,NULL,NULL,NULL,'state-accept-passed',45283.02,'2026-06-30','2026-06-25','6.25已上会，验收报告正在找业务签字，预计6月29日提交，oa4月提了','state-final-unpaid',33600.00,'2026-10-25'),
('220385-25078','建行到家社保卡发卡-社保卡集约化发卡','业务需求-公司',3.00,'ptype-general','ms-final','state-sign-signed',72000.00,'2025-11-01',NULL,NULL,NULL,NULL,'state-accept-passed',67924.53,'2026-03-23','2026-04-23',NULL,'state-final-paid',50400.00,'2026-11-03'),
('220390','新技术能力共享推广项目(穿山甲P5迁移项目)','总行推分-科技',20.31,'ptype-general','ms-final','state-sign-signed',487500.00,'2023-12-01',NULL,NULL,NULL,NULL,'state-accept-passed',459905.66,'2024-12-01','2024-12-01',NULL,'state-final-paid',24375.00,'2026-06-30'),
('260385-1','数字智慧网金二期','业务需求-网金',22.00,'ptype-general','ms-final','state-sign-signed',518100.00,'2026-01-01',NULL,'state-first-paid',155430.00,'2026-03-02','state-accept-passed',488773.58,'2026-05-14','2026-05-14','计划5.14上会','state-final-paid',362670.00,'2026-11-17'),
('260385-10','2026房金个贷管理类型项目','业务需求-房金',35.50,'ptype-general','ms-first','state-sign-signed',836025.00,'2026-05-29','合并到2026房金个贷管理类型项目里已下','state-first-paid',250807.50,'2026-06-29','state-accept-pending',788702.83,'2027-05-30',NULL,'集合项目实施周期较长',NULL,NULL,NULL),
('260385-11','数字食堂缴费','业务需求-网金',8.00,'ptype-general','ms-first','state-sign-signed',188400.00,'2026-05-29','订单已下','state-first-paid',56520.00,'2026-06-29','state-accept-pending',177735.85,'2026-12-31',NULL,'计划1224号上验收评审会',NULL,NULL,NULL),
('260385-12','湖北分行2026年反赌反诈更新项目','业务需求-安保',3.50,'ptype-general','ms-first','state-sign-signed',82425.00,'2026-06-30','6月26日订单龙集采上已提交','state-first-paid',24727.50,'2026-08-11','state-accept-pending',77759.43,'2027-05-31',NULL,'项目基线时间到期（5月）拟做工作留这个提前13和14两项目',NULL,NULL,NULL),
('260385-13','对公账户涉赌涉诈实时预警管控项目三期','业务需求-结算',16.00,'ptype-general','ms-first','state-sign-signed',376800.00,'2026-06-30','6月26日订单龙集采上已提交','state-first-paid',113040.00,'2026-08-11','state-accept-pending',355471.70,'2027-05-31','2027-03-31','该项目刚签约，曹维洋归纳行里验收流程有3个条件\n1-业务范围完成（12月）、2-考勤完成（明年初）、3-项目基线时间到期（5月），考虑业务上有张彦德确保范围，故拟公司提前确认收入',NULL,NULL,NULL),
('260385-14','风险预警平台项目二期','业务需求-结算',34.50,'ptype-general','ms-first','state-sign-signed',812475.00,'2026-06-30','6月26日订单龙集采上已提交','state-first-paid',243742.50,'2026-08-11','state-accept-pending',766485.85,'2026-12-31','2027-03-31','准备12月20日内部提前验收，该项目刚签约，曹维洋归纳行里验收流程有3个条件\n1-业务范围完成（12月）、2-考勤完成（明年初）、3-项目基线时间到期（5月），考虑业务上有张彦德确保范围，故拟公司提前确认收入',NULL,NULL,NULL),
('260385-15','三峡水运新通道监管银行项目','业务需求-公司',3.50,'ptype-general','ms-final','state-sign-signed',82425.00,'2026-07-22','订单已下','state-first-paid',24727.50,'2026-09-17','state-accept-passed',NULL,NULL,NULL,NULL,'state-final-paid',NULL,NULL),
('260385-16','裕农快贷（农担贷）优化项目','业务需求-乡金',2.00,'ptype-general','ms-accept','state-sign-signed',47100.00,'2026-07-22','订单已下','state-first-paid',14130.00,'2026-09-21','state-accept-passed',44433.96,'2026-12-11',NULL,'因12.10金科时间安排问题，改成12.11已上会',NULL,NULL,NULL),
('260385-17','数字网金三期(AI)','业务需求-网金',42.00,'ptype-general','ms-first','state-sign-signed',989100.00,'2026-08-18','订单已下','state-first-paid',296730.00,'2026-09-21','state-accept-pending',933113.21,'2027-04-30',NULL,NULL,NULL,NULL,NULL),
('260385-18','普惠金融利率白名单申报审核项目','业务需求-普惠',2.50,'ptype-general','ms-final','state-sign-signed',58875.00,'2026-08-18','订单已下','state-first-paid',17662.50,'2026-09-21','state-accept-passed',NULL,NULL,NULL,NULL,'state-final-paid',NULL,NULL),
('260385-19','“中小企业融资信用平台”直连项目','业务需求-普惠',17.00,'ptype-general','ms-final','state-sign-signed',400350.00,'2026-08-18','订单已下','state-first-paid',120105.00,'2026-09-21','state-accept-passed',NULL,NULL,NULL,NULL,'state-final-paid',NULL,NULL),
('260385-2','商业价值信用贷与知识价值信用贷项目','业务需求-公司',10.00,'ptype-general','ms-final','state-sign-signed',235500.00,'2026-01-01',NULL,'state-first-paid',70650.00,'2026-03-02','state-accept-passed',222169.81,'2026-06-11','2026-06-11','已6.11上会','state-final-paid',164850.00,'2026-11-19'),
('260385-20','湖北省房地市场外部数据接入项目','业务需求-房金',3.50,'ptype-general','ms-first','state-sign-signed',82425.00,'2026-08-18','订单已下','state-first-paid',24727.50,'2026-10-09',NULL,NULL,NULL,NULL,NULL,NULL,NULL,NULL),
('260385-21','湖北分行烟草商叶云贷优化项目','业务需求-普惠',3.50,'ptype-general','ms-first','state-sign-signed',82425.00,'2026-09-30','订单已下','state-first-paid',24727.50,'2026-10-26',NULL,NULL,NULL,NULL,'待总经理办公会申请，预计9月初下订单',NULL,NULL,NULL),
('260385-22','社保卡集约化发卡功能优化项目','业务需求-个金',4.00,'ptype-general','ms-first','state-sign-signed',94200.00,'2026-09-30','订单已下','state-first-paid',28260.00,'2026-10-26',NULL,NULL,NULL,NULL,NULL,NULL,NULL,NULL),
('260385-23','E校通数字账户银联业务系统改造项目','业务需求-网金',2.00,'ptype-general','ms-first','state-sign-signed',47100.00,'2026-09-30','订单已下','state-first-paid',14130.00,'2026-10-26',NULL,NULL,NULL,NULL,NULL,NULL,NULL,NULL),
('260385-24','湖北三资监管系统对接项目','业务需求-机构',8.50,'ptype-general','ms-first','state-sign-signed',200175.00,'2026-09-30','订单已下','state-first-paid',35325.00,'2026-10-30',NULL,NULL,NULL,NULL,NULL,NULL,NULL,NULL),
('260385-25','分行2026年智慧政务、招投标类客户特色业务迭代优化项目','业务需求-机构',7.00,'ptype-general','ms-first','state-sign-signed',164850.00,'2026-09-30','订单已下，与反洗钱穿透（机构部）合并成一个订单','state-first-paid',49455.00,'2026-10-26',NULL,NULL,NULL,NULL,NULL,NULL,NULL,NULL),
('260385-26','云平台技术支持服务项目2026年','技术服务-科技',25.48,'ptype-general','ms-first','state-sign-signed',604800.00,'2026-10-10','十月份下订单','state-first-paid',181440.00,'2026-11-04',NULL,NULL,NULL,NULL,NULL,NULL,NULL,NULL),
('260385-3','省公共资源交易中心商机直连项目','业务需求-机构',4.00,'ptype-general','ms-final','state-sign-signed',94200.00,'2026-01-01',NULL,'state-first-paid',28260.00,'2026-03-02','state-accept-passed',88867.92,'2026-05-21','2026-05-14','计划5.14上会','state-final-paid',65940.00,'2026-11-03'),
('260385-4','抖音信用卡、联名卡及互联网头部平台对账','业务需求-信用卡',6.00,'ptype-general','ms-final','state-sign-signed',141300.00,'2026-02-01',NULL,'state-first-paid',42390.00,'2026-04-02','state-accept-passed',133301.89,'2026-06-11','2026-06-25','计划6.11上验收会，项目经理在准备验收PPT，','state-final-paid',98910.00,'2026-11-19'),
('260385-5','电子评估报告','业务需求-房金',4.50,'ptype-general','ms-final','state-sign-signed',105975.00,'2026-02-01',NULL,'state-first-paid',31792.50,'2026-04-02','state-accept-passed',99976.42,'2026-06-25','2026-06-25','6.25已上会，验收报告正在找业务签字，预计6月29日提交','state-final-paid',74182.50,'2026-11-19'),
('260385-6','分行信创改造二期','总行推分-科技',161.50,'ptype-general','ms-first','state-sign-signed',3803325.00,'2026-03-01',NULL,'state-first-paid',1140997.50,'2026-04-30',NULL,NULL,NULL,NULL,'26年不验收',NULL,NULL,NULL),
('260385-7','市场采购贸易试点项目','业务需求-国结',7.00,'ptype-general','ms-accept','state-sign-signed',164850.00,'2026-04-01',NULL,'state-first-paid',49455.00,'2026-05-31','state-accept-passed',155518.87,'2026-09-23','2026-09-23','9月23号已上验收评审会','state-final-unpaid',115395.00,'2026-12-23'),
('260385-8','社保集约化发卡补换卡项目','业务需求-个金',4.00,'ptype-general','ms-accept','state-sign-signed',94200.00,'2026-04-01',NULL,'state-first-paid',28260.00,'2026-05-31','state-accept-passed',88867.92,'2026-09-23','2026-09-23','9月23号已上验收评审会',NULL,NULL,'2027-01-23'),
('260385-9','反洗钱穿透（网金部）','业务需求-网金',3.00,'ptype-general','ms-first','state-sign-signed',70650.00,'2026-05-03','订单已下','state-first-paid',21195.00,'2026-07-02','state-accept-pending',66650.94,'2027-01-29',NULL,'12月还有需求上线，拟延到明年',NULL,NULL,NULL),
('BIZ-2026-01','楚垣电子采购平台二期','业务需求-机构',15.00,'ptype-general',NULL,'state-sign-unsigned',353250.00,'2027-03-27','2-需求架构 省直贾博已将需求写完，但费用这块省直行还没跟三方沟通好，省直觉得钱太多了,ITM没启。','state-first-unpaid',176625.00,'2027-04-27',NULL,NULL,NULL,NULL,NULL,NULL,NULL,NULL),
('BIZ-2026-02','大额取现录像存储项目','业务需求-安保',1.50,'ptype-general',NULL,'state-sign-unsigned',35325.00,'2026-12-25','安保部签报中',NULL,NULL,'2027-01-25',NULL,33325.47,NULL,NULL,NULL,NULL,NULL,NULL),
('BIZ-2026-03','薪享通、智慧食堂平台联动和应用场景功能优化项目','业务需求-网金',16.50,'ptype-general',NULL,'state-sign-unsigned',388575.00,'2026-12-25','待上会',NULL,NULL,'2027-01-25',NULL,NULL,NULL,NULL,NULL,NULL,NULL,NULL);
/*!40000 ALTER TABLE `t_project` ENABLE KEYS */;
UNLOCK TABLES;
COMMIT;
SET AUTOCOMMIT=@OLD_AUTOCOMMIT;

--
-- Table structure for table `t_voucher`
--

DROP TABLE IF EXISTS `t_voucher`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_voucher` (
  `voucher_no` varchar(64) NOT NULL COMMENT 'pm:voucherNo | 主键，格式 {event_no}-{n:02d}',
  `project_code` varchar(64) NOT NULL COMMENT 'FK | 锚定 pm:projectHasDocument',
  `event_no` varchar(64) NOT NULL COMMENT 'FK | 锚定 pm:credentialOfEvent（本体必填）',
  `voucher_type` varchar(32) NOT NULL COMMENT 'pm:voucherType | vtype-contract|vtype-acceptance|vtype-first-invoice|vtype-final-invoice|vtype-report',
  `file_url` varchar(1024) DEFAULT NULL COMMENT 'pm:fileUrl',
  `mime_type` varchar(128) DEFAULT NULL COMMENT 'pm:mimeType',
  `file_name` varchar(256) DEFAULT NULL COMMENT 'pm:fileName',
  `uploader_id` varchar(64) DEFAULT NULL COMMENT 'pm:uploaderId',
  `belongs_stage` varchar(32) DEFAULT NULL COMMENT 'pm:belongsStage | stage-*',
  PRIMARY KEY (`voucher_no`),
  KEY `idx_project` (`project_code`),
  KEY `idx_event_project` (`event_no`,`project_code`),
  KEY `idx_stage` (`belongs_stage`),
  CONSTRAINT `fk_voucher_event_project` FOREIGN KEY (`event_no`, `project_code`) REFERENCES `t_event` (`event_no`, `project_code`) ON UPDATE CASCADE,
  CONSTRAINT `ck_voucher_type` CHECK (`voucher_type` in ('vtype-contract','vtype-acceptance','vtype-first-invoice','vtype-final-invoice','vtype-report')),
  CONSTRAINT `ck_belongs_stage` CHECK (`belongs_stage` is null or `belongs_stage` in ('stage-sign','stage-first','stage-accept','stage-final','stage-report'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='事实层：凭证（7 属性）';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `t_voucher`
--

SET @OLD_AUTOCOMMIT=@@AUTOCOMMIT, @@AUTOCOMMIT=0;
LOCK TABLES `t_voucher` WRITE;
/*!40000 ALTER TABLE `t_voucher` DISABLE KEYS */;
/*!40000 ALTER TABLE `t_voucher` ENABLE KEYS */;
UNLOCK TABLES;
COMMIT;
SET AUTOCOMMIT=@OLD_AUTOCOMMIT;
/*!40103 SET TIME_ZONE=@OLD_TIME_ZONE */;

/*!40101 SET SQL_MODE=@OLD_SQL_MODE */;
/*!40014 SET FOREIGN_KEY_CHECKS=@OLD_FOREIGN_KEY_CHECKS */;
/*!40014 SET UNIQUE_CHECKS=@OLD_UNIQUE_CHECKS */;
/*!40101 SET CHARACTER_SET_CLIENT=@OLD_CHARACTER_SET_CLIENT */;
/*!40101 SET CHARACTER_SET_RESULTS=@OLD_CHARACTER_SET_RESULTS */;
/*!40101 SET COLLATION_CONNECTION=@OLD_COLLATION_CONNECTION */;
/*M!100616 SET NOTE_VERBOSITY=@OLD_NOTE_VERBOSITY */;

-- Dump completed on 2026-12-15  1:46:59
