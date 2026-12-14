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
-- Table structure for table `t_project`
--

DROP TABLE IF EXISTS `t_project`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_project` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `project_code` varchar(64) NOT NULL COMMENT 'pm:projectCode 唯一键',
  `project_name` varchar(256) DEFAULT NULL COMMENT 'pm:projectName',
  `demand_dept` varchar(64) DEFAULT NULL COMMENT 'pm:demandDept 需求部门',
  `workload` decimal(10,2) DEFAULT NULL COMMENT 'pm:workload',
  `project_type` varchar(32) DEFAULT NULL COMMENT 'pm:projectType → ptype-entrust/ptype-general',
  `milestone` varchar(32) DEFAULT NULL COMMENT 'pm:milestone → ms-sign/ms-first/ms-accept/ms-final',
  `sign_state` varchar(32) DEFAULT NULL COMMENT 'pm:signingState → state-sign-unsigned/signed/void',
  `sign_amount` decimal(14,2) DEFAULT NULL COMMENT 'pm:signingAmount',
  `sign_date` date DEFAULT NULL COMMENT 'pm:signingDate',
  `sign_tracking` varchar(256) DEFAULT NULL COMMENT 'pm:signingTracking',
  `first_state` varchar(32) DEFAULT NULL COMMENT 'pm:firstPaymentState → state-first-unpaid/paid',
  `first_amount` decimal(14,2) DEFAULT NULL COMMENT 'pm:firstPaymentAmount',
  `first_date` date DEFAULT NULL COMMENT 'pm:firstPaymentDate',
  `accept_state` varchar(32) DEFAULT NULL COMMENT 'pm:acceptanceState → state-accept-pending/passed',
  `accept_amount` decimal(14,2) DEFAULT NULL COMMENT 'pm:acceptanceAmount',
  `accept_date` date DEFAULT NULL COMMENT 'pm:acceptanceDate',
  `actual_meeting` date DEFAULT NULL COMMENT 'pm:actualMeeting 实际上会',
  `accept_tracking` varchar(256) DEFAULT NULL COMMENT 'pm:acceptanceTracking',
  `final_state` varchar(32) DEFAULT NULL COMMENT 'pm:finalPaymentState → state-final-unpaid/paid',
  `final_amount` decimal(14,2) DEFAULT NULL COMMENT 'pm:finalPaymentAmount',
  `final_date` date DEFAULT NULL COMMENT 'pm:finalPaymentDate',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_project_code` (`project_code`)
) ENGINE=InnoDB AUTO_INCREMENT=16 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='事实层：项目（21 个本体属性）';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `t_project`
--

SET @OLD_AUTOCOMMIT=@@AUTOCOMMIT, @@AUTOCOMMIT=0;
LOCK TABLES `t_project` WRITE;
/*!40000 ALTER TABLE `t_project` DISABLE KEYS */;
INSERT INTO `t_project` VALUES
(1,'PRJ-2026-001','核心系统升级改造',NULL,260.00,'委托','验收','已签约',2800000.00,'2026-01-15','已完成合同签署','已收款',840000.00,'2026-02-10','已验收',2800000.00,'2026-06-20','2026-06-10','验收一次通过','未收款',1960000.00,NULL),
(2,'PRJ-2026-002','数据中台建设',NULL,180.00,'委托','尾款','已签约',1500000.00,'2026-02-01','正常履约','已收款',450000.00,'2026-02-20','已验收',1500000.00,'2026-05-15','2026-05-08','客户确认通过','已收款',1050000.00,'2026-06-01'),
(3,'PRJ-2026-003','渠道整合优化',NULL,95.00,'一般','首付','已签约',980000.00,'2026-03-01','待验收推进','已收款',294000.00,'2026-03-20','待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL),
(4,'PRJ-2026-004','客户画像平台',NULL,140.00,'一般','签约','已签约',1200000.00,'2026-03-10','需求变更一次','未收款',NULL,NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL),
(5,'PRJ-2026-005','反欺诈建模服务',NULL,420.00,'委托','尾款','已签约',3500000.00,'2026-01-20','已交付模型','已收款',1050000.00,'2026-02-15','已验收',3500000.00,'2026-08-10','2026-08-01','模型效果达标','已收款',2450000.00,'2026-09-01'),
(6,'PRJ-2026-006','报表平台迁移',NULL,60.00,'一般','签约','已签约',450000.00,'2026-04-01','小规模交付','未收款',NULL,NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL),
(7,'PRJ-2026-007','移动端渠道改造',NULL,NULL,'一般',NULL,'未签约',NULL,NULL,'客户预算待批','未收款',NULL,NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL),
(8,'PRJ-2026-008','风控引擎升级',NULL,300.00,'委托','尾款','已签约',2200000.00,'2026-02-10','已上线','已收款',660000.00,'2026-03-01','已验收',2200000.00,'2026-07-15','2026-07-05','运行稳定','已收款',1540000.00,'2026-08-01'),
(9,'PRJ-2026-009','监管报送系统',NULL,110.00,'一般','尾款','已签约',1000000.00,'2026-04-10','金额恰为百万','已收款',300000.00,'2026-05-01','已验收',1000000.00,'2026-09-20','2026-09-12','监管口径通过','已收款',700000.00,'2026-10-01'),
(10,'PRJ-2026-010','积分权益系统',NULL,115.00,'一般','首付','已签约',1000001.00,'2026-04-15','金额略超百万','已收款',300000.30,'2026-05-10','待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL),
(11,'PRJ-2026-011','信用评级模型',NULL,200.00,'委托','签约','已作废',800000.00,'2026-05-01','客户取消立项','未收款',NULL,NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL),
(12,'PRJ-2026-012','供应链金融平台',NULL,520.00,'委托','尾款','已签约',5600000.00,'2026-01-05','联合交付','已收款',1680000.00,'2026-01-25','已验收',5600000.00,'2026-07-28','2026-07-18','联合验收通过','已收款',3920000.00,'2026-08-20'),
(13,'PRJ-2026-013','网点智能排队',NULL,45.00,'一般','验收','已签约',380000.00,'2026-06-01','小额快速交付','已收款',114000.00,'2026-06-20','已验收',380000.00,'2026-11-10','2026-11-02','现场验收通过','未收款',266000.00,NULL),
(14,'PRJ-2026-014','统一支付网关',NULL,350.00,'委托','尾款','已签约',4200000.00,'2026-02-20','核心系统','已收款',1260000.00,'2026-03-15','已验收',4200000.00,'2026-08-30','2026-08-22','全链路压测通过','已收款',2940000.00,'2026-09-15'),
(15,'PRJ-2026-015','数据治理咨询',NULL,80.00,'一般',NULL,'未签约',NULL,NULL,'方案已提交','未收款',NULL,NULL,'待验收',NULL,NULL,NULL,NULL,'未收款',NULL,NULL);
/*!40000 ALTER TABLE `t_project` ENABLE KEYS */;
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
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `project_code` varchar(64) NOT NULL COMMENT '实现层外键：支撑 pm:projectHasEvent（本体无 notation）',
  `event_no` varchar(64) NOT NULL COMMENT 'pm:eventNo 项目号+序号',
  `event_type` varchar(32) DEFAULT NULL COMMENT 'pm:eventType → evt-sign/accept/first/final/report',
  `action_type` varchar(32) DEFAULT NULL COMMENT 'pm:actionType → act-register/modify/complete/void',
  `occurred_at` datetime DEFAULT NULL COMMENT 'pm:occurredAt',
  `operator_id` varchar(64) DEFAULT NULL COMMENT 'pm:operatorId',
  `before_value` varchar(256) DEFAULT NULL COMMENT 'pm:beforeValue',
  `after_value` varchar(256) DEFAULT NULL COMMENT 'pm:afterValue',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_event` (`project_code`,`event_no`),
  KEY `idx_project` (`project_code`)
) ENGINE=InnoDB AUTO_INCREMENT=53 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='事实层：事件';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `t_event`
--

SET @OLD_AUTOCOMMIT=@@AUTOCOMMIT, @@AUTOCOMMIT=0;
LOCK TABLES `t_event` WRITE;
/*!40000 ALTER TABLE `t_event` DISABLE KEYS */;
INSERT INTO `t_event` VALUES
(1,'PRJ-2026-001','PRJ-2026-001-E01','evt-sign','act-complete','2026-01-15 10:00:00','张伟','未签约','已签约'),
(2,'PRJ-2026-002','PRJ-2026-002-E01','evt-sign','act-complete','2026-02-01 10:00:00','张伟','未签约','已签约'),
(3,'PRJ-2026-003','PRJ-2026-003-E01','evt-sign','act-complete','2026-03-01 10:00:00','张伟','未签约','已签约'),
(4,'PRJ-2026-004','PRJ-2026-004-E01','evt-sign','act-complete','2026-03-10 10:00:00','张伟','未签约','已签约'),
(5,'PRJ-2026-005','PRJ-2026-005-E01','evt-sign','act-complete','2026-01-20 10:00:00','张伟','未签约','已签约'),
(6,'PRJ-2026-006','PRJ-2026-006-E01','evt-sign','act-complete','2026-04-01 10:00:00','张伟','未签约','已签约'),
(7,'PRJ-2026-008','PRJ-2026-008-E01','evt-sign','act-complete','2026-02-10 10:00:00','张伟','未签约','已签约'),
(8,'PRJ-2026-009','PRJ-2026-009-E01','evt-sign','act-complete','2026-04-10 10:00:00','张伟','未签约','已签约'),
(9,'PRJ-2026-010','PRJ-2026-010-E01','evt-sign','act-complete','2026-04-15 10:00:00','张伟','未签约','已签约'),
(10,'PRJ-2026-011','PRJ-2026-011-E01','evt-sign','act-void','2026-05-01 10:00:00','张伟','未签约','已作废'),
(11,'PRJ-2026-012','PRJ-2026-012-E01','evt-sign','act-complete','2026-01-05 10:00:00','张伟','未签约','已签约'),
(12,'PRJ-2026-013','PRJ-2026-013-E01','evt-sign','act-complete','2026-06-01 10:00:00','张伟','未签约','已签约'),
(13,'PRJ-2026-014','PRJ-2026-014-E01','evt-sign','act-complete','2026-02-20 10:00:00','张伟','未签约','已签约'),
(16,'PRJ-2026-001','PRJ-2026-001-E02','evt-first','act-complete','2026-02-10 14:30:00','李娜','未收款','已收款'),
(17,'PRJ-2026-002','PRJ-2026-002-E02','evt-first','act-complete','2026-02-20 14:30:00','李娜','未收款','已收款'),
(18,'PRJ-2026-003','PRJ-2026-003-E02','evt-first','act-complete','2026-03-20 14:30:00','李娜','未收款','已收款'),
(19,'PRJ-2026-005','PRJ-2026-005-E02','evt-first','act-complete','2026-02-15 14:30:00','李娜','未收款','已收款'),
(20,'PRJ-2026-008','PRJ-2026-008-E02','evt-first','act-complete','2026-03-01 14:30:00','李娜','未收款','已收款'),
(21,'PRJ-2026-009','PRJ-2026-009-E02','evt-first','act-complete','2026-05-01 14:30:00','李娜','未收款','已收款'),
(22,'PRJ-2026-010','PRJ-2026-010-E02','evt-first','act-complete','2026-05-10 14:30:00','李娜','未收款','已收款'),
(23,'PRJ-2026-012','PRJ-2026-012-E02','evt-first','act-complete','2026-01-25 14:30:00','李娜','未收款','已收款'),
(24,'PRJ-2026-013','PRJ-2026-013-E02','evt-first','act-complete','2026-06-20 14:30:00','李娜','未收款','已收款'),
(25,'PRJ-2026-014','PRJ-2026-014-E02','evt-first','act-complete','2026-03-15 14:30:00','李娜','未收款','已收款'),
(31,'PRJ-2026-001','PRJ-2026-001-E03','evt-accept','act-complete','2026-06-20 16:00:00','王强','待验收','已验收'),
(32,'PRJ-2026-002','PRJ-2026-002-E03','evt-accept','act-complete','2026-05-15 16:00:00','王强','待验收','已验收'),
(33,'PRJ-2026-005','PRJ-2026-005-E03','evt-accept','act-complete','2026-08-10 16:00:00','王强','待验收','已验收'),
(34,'PRJ-2026-008','PRJ-2026-008-E03','evt-accept','act-complete','2026-07-15 16:00:00','王强','待验收','已验收'),
(35,'PRJ-2026-009','PRJ-2026-009-E03','evt-accept','act-complete','2026-09-20 16:00:00','王强','待验收','已验收'),
(36,'PRJ-2026-012','PRJ-2026-012-E03','evt-accept','act-complete','2026-07-28 16:00:00','王强','待验收','已验收'),
(37,'PRJ-2026-013','PRJ-2026-013-E03','evt-accept','act-complete','2026-11-10 16:00:00','王强','待验收','已验收'),
(38,'PRJ-2026-014','PRJ-2026-014-E03','evt-accept','act-complete','2026-08-30 16:00:00','王强','待验收','已验收'),
(46,'PRJ-2026-002','PRJ-2026-002-E04','evt-final','act-complete','2026-06-01 09:15:00','赵敏','未收款','已收款'),
(47,'PRJ-2026-005','PRJ-2026-005-E04','evt-final','act-complete','2026-09-01 09:15:00','赵敏','未收款','已收款'),
(48,'PRJ-2026-008','PRJ-2026-008-E04','evt-final','act-complete','2026-08-01 09:15:00','赵敏','未收款','已收款'),
(49,'PRJ-2026-009','PRJ-2026-009-E04','evt-final','act-complete','2026-10-01 09:15:00','赵敏','未收款','已收款'),
(50,'PRJ-2026-012','PRJ-2026-012-E04','evt-final','act-complete','2026-08-20 09:15:00','赵敏','未收款','已收款'),
(51,'PRJ-2026-014','PRJ-2026-014-E04','evt-final','act-complete','2026-09-15 09:15:00','赵敏','未收款','已收款');
/*!40000 ALTER TABLE `t_event` ENABLE KEYS */;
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
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `project_code` varchar(64) NOT NULL COMMENT '实现层外键：支撑 pm:projectHasDocument',
  `event_no` varchar(64) DEFAULT NULL COMMENT '实现层外键：支撑 pm:credentialOfEvent',
  `voucher_no` varchar(64) NOT NULL COMMENT 'pm:voucherNo 唯一键',
  `voucher_type` varchar(32) DEFAULT NULL COMMENT 'pm:voucherType → vtype-contract/acceptance/first-invoice/final-invoice/report',
  `file_url` varchar(512) DEFAULT NULL COMMENT 'pm:fileUrl',
  `mime_type` varchar(128) DEFAULT NULL COMMENT 'pm:mimeType',
  `file_name` varchar(256) DEFAULT NULL COMMENT 'pm:fileName',
  `uploader_id` varchar(64) DEFAULT NULL COMMENT 'pm:uploaderId',
  `belongs_stage` varchar(32) DEFAULT NULL COMMENT 'pm:belongsStage → stage-sign/first/accept/final/report',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_voucher` (`voucher_no`),
  KEY `idx_project` (`project_code`),
  KEY `idx_event` (`event_no`)
) ENGINE=InnoDB AUTO_INCREMENT=53 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='事实层：凭证';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `t_voucher`
--

SET @OLD_AUTOCOMMIT=@@AUTOCOMMIT, @@AUTOCOMMIT=0;
LOCK TABLES `t_voucher` WRITE;
/*!40000 ALTER TABLE `t_voucher` DISABLE KEYS */;
INSERT INTO `t_voucher` VALUES
(1,'PRJ-2026-001','PRJ-2026-001-E01','PRJ-2026-001-V01-CT','vtype-contract','oss://pmg/contract/PRJ-2026-001.pdf','application/pdf','核心系统升级改造-合同订单.pdf','张伟','stage-sign'),
(2,'PRJ-2026-002','PRJ-2026-002-E01','PRJ-2026-002-V01-CT','vtype-contract','oss://pmg/contract/PRJ-2026-002.pdf','application/pdf','数据中台建设-合同订单.pdf','张伟','stage-sign'),
(3,'PRJ-2026-003','PRJ-2026-003-E01','PRJ-2026-003-V01-CT','vtype-contract','oss://pmg/contract/PRJ-2026-003.pdf','application/pdf','渠道整合优化-合同订单.pdf','张伟','stage-sign'),
(4,'PRJ-2026-004','PRJ-2026-004-E01','PRJ-2026-004-V01-CT','vtype-contract','oss://pmg/contract/PRJ-2026-004.pdf','application/pdf','客户画像平台-合同订单.pdf','张伟','stage-sign'),
(5,'PRJ-2026-005','PRJ-2026-005-E01','PRJ-2026-005-V01-CT','vtype-contract','oss://pmg/contract/PRJ-2026-005.pdf','application/pdf','反欺诈建模服务-合同订单.pdf','张伟','stage-sign'),
(6,'PRJ-2026-006','PRJ-2026-006-E01','PRJ-2026-006-V01-CT','vtype-contract','oss://pmg/contract/PRJ-2026-006.pdf','application/pdf','报表平台迁移-合同订单.pdf','张伟','stage-sign'),
(7,'PRJ-2026-008','PRJ-2026-008-E01','PRJ-2026-008-V01-CT','vtype-contract','oss://pmg/contract/PRJ-2026-008.pdf','application/pdf','风控引擎升级-合同订单.pdf','张伟','stage-sign'),
(8,'PRJ-2026-009','PRJ-2026-009-E01','PRJ-2026-009-V01-CT','vtype-contract','oss://pmg/contract/PRJ-2026-009.pdf','application/pdf','监管报送系统-合同订单.pdf','张伟','stage-sign'),
(9,'PRJ-2026-010','PRJ-2026-010-E01','PRJ-2026-010-V01-CT','vtype-contract','oss://pmg/contract/PRJ-2026-010.pdf','application/pdf','积分权益系统-合同订单.pdf','张伟','stage-sign'),
(10,'PRJ-2026-011','PRJ-2026-011-E01','PRJ-2026-011-V01-CT','vtype-contract','oss://pmg/contract/PRJ-2026-011.pdf','application/pdf','信用评级模型-合同订单.pdf','张伟','stage-sign'),
(11,'PRJ-2026-012','PRJ-2026-012-E01','PRJ-2026-012-V01-CT','vtype-contract','oss://pmg/contract/PRJ-2026-012.pdf','application/pdf','供应链金融平台-合同订单.pdf','张伟','stage-sign'),
(12,'PRJ-2026-013','PRJ-2026-013-E01','PRJ-2026-013-V01-CT','vtype-contract','oss://pmg/contract/PRJ-2026-013.pdf','application/pdf','网点智能排队-合同订单.pdf','张伟','stage-sign'),
(13,'PRJ-2026-014','PRJ-2026-014-E01','PRJ-2026-014-V01-CT','vtype-contract','oss://pmg/contract/PRJ-2026-014.pdf','application/pdf','统一支付网关-合同订单.pdf','张伟','stage-sign'),
(16,'PRJ-2026-001','PRJ-2026-001-E03','PRJ-2026-001-V03-AC','vtype-acceptance','oss://pmg/accept/PRJ-2026-001.pdf','application/pdf','核心系统升级改造-验收单.pdf','王强','stage-accept'),
(17,'PRJ-2026-002','PRJ-2026-002-E03','PRJ-2026-002-V03-AC','vtype-acceptance','oss://pmg/accept/PRJ-2026-002.pdf','application/pdf','数据中台建设-验收单.pdf','王强','stage-accept'),
(18,'PRJ-2026-005','PRJ-2026-005-E03','PRJ-2026-005-V03-AC','vtype-acceptance','oss://pmg/accept/PRJ-2026-005.pdf','application/pdf','反欺诈建模服务-验收单.pdf','王强','stage-accept'),
(19,'PRJ-2026-008','PRJ-2026-008-E03','PRJ-2026-008-V03-AC','vtype-acceptance','oss://pmg/accept/PRJ-2026-008.pdf','application/pdf','风控引擎升级-验收单.pdf','王强','stage-accept'),
(20,'PRJ-2026-009','PRJ-2026-009-E03','PRJ-2026-009-V03-AC','vtype-acceptance','oss://pmg/accept/PRJ-2026-009.pdf','application/pdf','监管报送系统-验收单.pdf','王强','stage-accept'),
(21,'PRJ-2026-012','PRJ-2026-012-E03','PRJ-2026-012-V03-AC','vtype-acceptance','oss://pmg/accept/PRJ-2026-012.pdf','application/pdf','供应链金融平台-验收单.pdf','王强','stage-accept'),
(22,'PRJ-2026-013','PRJ-2026-013-E03','PRJ-2026-013-V03-AC','vtype-acceptance','oss://pmg/accept/PRJ-2026-013.pdf','application/pdf','网点智能排队-验收单.pdf','王强','stage-accept'),
(23,'PRJ-2026-014','PRJ-2026-014-E03','PRJ-2026-014-V03-AC','vtype-acceptance','oss://pmg/accept/PRJ-2026-014.pdf','application/pdf','统一支付网关-验收单.pdf','王强','stage-accept'),
(31,'PRJ-2026-001','PRJ-2026-001-E02','PRJ-2026-001-V02-IV','vtype-first-invoice','oss://pmg/invoice/PRJ-2026-001-first.pdf','application/pdf','核心系统升级改造-首付发票.pdf','李娜','stage-first'),
(32,'PRJ-2026-002','PRJ-2026-002-E02','PRJ-2026-002-V02-IV','vtype-first-invoice','oss://pmg/invoice/PRJ-2026-002-first.pdf','application/pdf','数据中台建设-首付发票.pdf','李娜','stage-first'),
(33,'PRJ-2026-003','PRJ-2026-003-E02','PRJ-2026-003-V02-IV','vtype-first-invoice','oss://pmg/invoice/PRJ-2026-003-first.pdf','application/pdf','渠道整合优化-首付发票.pdf','李娜','stage-first'),
(34,'PRJ-2026-005','PRJ-2026-005-E02','PRJ-2026-005-V02-IV','vtype-first-invoice','oss://pmg/invoice/PRJ-2026-005-first.pdf','application/pdf','反欺诈建模服务-首付发票.pdf','李娜','stage-first'),
(35,'PRJ-2026-008','PRJ-2026-008-E02','PRJ-2026-008-V02-IV','vtype-first-invoice','oss://pmg/invoice/PRJ-2026-008-first.pdf','application/pdf','风控引擎升级-首付发票.pdf','李娜','stage-first'),
(36,'PRJ-2026-009','PRJ-2026-009-E02','PRJ-2026-009-V02-IV','vtype-first-invoice','oss://pmg/invoice/PRJ-2026-009-first.pdf','application/pdf','监管报送系统-首付发票.pdf','李娜','stage-first'),
(37,'PRJ-2026-010','PRJ-2026-010-E02','PRJ-2026-010-V02-IV','vtype-first-invoice','oss://pmg/invoice/PRJ-2026-010-first.pdf','application/pdf','积分权益系统-首付发票.pdf','李娜','stage-first'),
(38,'PRJ-2026-012','PRJ-2026-012-E02','PRJ-2026-012-V02-IV','vtype-first-invoice','oss://pmg/invoice/PRJ-2026-012-first.pdf','application/pdf','供应链金融平台-首付发票.pdf','李娜','stage-first'),
(39,'PRJ-2026-013','PRJ-2026-013-E02','PRJ-2026-013-V02-IV','vtype-first-invoice','oss://pmg/invoice/PRJ-2026-013-first.pdf','application/pdf','网点智能排队-首付发票.pdf','李娜','stage-first'),
(40,'PRJ-2026-014','PRJ-2026-014-E02','PRJ-2026-014-V02-IV','vtype-first-invoice','oss://pmg/invoice/PRJ-2026-014-first.pdf','application/pdf','统一支付网关-首付发票.pdf','李娜','stage-first'),
(46,'PRJ-2026-002','PRJ-2026-002-E04','PRJ-2026-002-V04-IV','vtype-final-invoice','oss://pmg/invoice/PRJ-2026-002-final.pdf','application/pdf','数据中台建设-尾款发票.pdf','赵敏','stage-final'),
(47,'PRJ-2026-005','PRJ-2026-005-E04','PRJ-2026-005-V04-IV','vtype-final-invoice','oss://pmg/invoice/PRJ-2026-005-final.pdf','application/pdf','反欺诈建模服务-尾款发票.pdf','赵敏','stage-final'),
(48,'PRJ-2026-008','PRJ-2026-008-E04','PRJ-2026-008-V04-IV','vtype-final-invoice','oss://pmg/invoice/PRJ-2026-008-final.pdf','application/pdf','风控引擎升级-尾款发票.pdf','赵敏','stage-final'),
(49,'PRJ-2026-009','PRJ-2026-009-E04','PRJ-2026-009-V04-IV','vtype-final-invoice','oss://pmg/invoice/PRJ-2026-009-final.pdf','application/pdf','监管报送系统-尾款发票.pdf','赵敏','stage-final'),
(50,'PRJ-2026-012','PRJ-2026-012-E04','PRJ-2026-012-V04-IV','vtype-final-invoice','oss://pmg/invoice/PRJ-2026-012-final.pdf','application/pdf','供应链金融平台-尾款发票.pdf','赵敏','stage-final'),
(51,'PRJ-2026-014','PRJ-2026-014-E04','PRJ-2026-014-V04-IV','vtype-final-invoice','oss://pmg/invoice/PRJ-2026-014-final.pdf','application/pdf','统一支付网关-尾款发票.pdf','赵敏','stage-final');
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

-- Dump completed on 2026-12-13  5:45:00
