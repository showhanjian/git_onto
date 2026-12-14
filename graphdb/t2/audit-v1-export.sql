/*M!999999\- enable the sandbox mode */ 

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
DROP TABLE IF EXISTS `t_audit_anchor`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_audit_anchor` (
  `anchor_day` date NOT NULL,
  `last_seq` bigint(20) unsigned NOT NULL,
  `last_hash` char(64) NOT NULL,
  `anchored_at` datetime(3) NOT NULL,
  PRIMARY KEY (`anchor_day`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='每日链尾锚定';
/*!40101 SET character_set_client = @saved_cs_client */;

SET @OLD_AUTOCOMMIT=@@AUTOCOMMIT, @@AUTOCOMMIT=0;
LOCK TABLES `t_audit_anchor` WRITE;
/*!40000 ALTER TABLE `t_audit_anchor` DISABLE KEYS */;
INSERT INTO `t_audit_anchor` VALUES
('2026-12-13',40,'3c61b689b0b84227903769cabd4ec164b9ee322f5b45d1c8bff5da9520b39326','2026-12-13 06:41:17.244');
/*!40000 ALTER TABLE `t_audit_anchor` ENABLE KEYS */;
UNLOCK TABLES;
COMMIT;
SET AUTOCOMMIT=@OLD_AUTOCOMMIT;
DROP TABLE IF EXISTS `t_audit_head`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_audit_head` (
  `id` tinyint(3) unsigned NOT NULL,
  `last_seq` bigint(20) unsigned NOT NULL,
  `last_hash` char(64) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='哈希链链头（唯一可变对象，仅过程内改）';
/*!40101 SET character_set_client = @saved_cs_client */;

SET @OLD_AUTOCOMMIT=@@AUTOCOMMIT, @@AUTOCOMMIT=0;
LOCK TABLES `t_audit_head` WRITE;
/*!40000 ALTER TABLE `t_audit_head` DISABLE KEYS */;
INSERT INTO `t_audit_head` VALUES
(1,40,'3c61b689b0b84227903769cabd4ec164b9ee322f5b45d1c8bff5da9520b39326');
/*!40000 ALTER TABLE `t_audit_head` ENABLE KEYS */;
UNLOCK TABLES;
COMMIT;
SET AUTOCOMMIT=@OLD_AUTOCOMMIT;
DROP TABLE IF EXISTS `t_query_log`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_query_log` (
  `seq` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `event_type` enum('attempt','result') NOT NULL COMMENT '先记意图，再记结果；两次都追加',
  `request_id` char(26) NOT NULL,
  `user_id` varchar(64) NOT NULL,
  `role` varchar(32) NOT NULL,
  `template_id` varchar(32) DEFAULT NULL,
  `slots_json` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL CHECK (json_valid(`slots_json`)),
  `scope_json` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '当次解析出的授权域摘要' CHECK (json_valid(`scope_json`)),
  `intent_text` varchar(512) DEFAULT NULL,
  `sparql_final` mediumtext DEFAULT NULL COMMENT '实际执行串（含注入，唯一可复核依据）',
  `decision` enum('allow','deny') DEFAULT NULL,
  `deny_reason` varchar(128) DEFAULT NULL,
  `http_status` smallint(6) DEFAULT NULL,
  `row_count` int(11) DEFAULT NULL,
  `result_digest` char(64) DEFAULT NULL COMMENT '结果集摘要，不落结果数据',
  `elapsed_ms` int(11) DEFAULT NULL,
  `mapping_version` varchar(32) DEFAULT NULL,
  `onto_version` varchar(32) DEFAULT NULL,
  `client_ip` varchar(45) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `prev_hash` char(64) NOT NULL,
  `row_hash` char(64) NOT NULL,
  PRIMARY KEY (`seq`),
  KEY `idx_request` (`request_id`),
  KEY `idx_user_time` (`user_id`,`created_at`),
  KEY `idx_decision` (`decision`,`created_at`)
) ENGINE=InnoDB AUTO_INCREMENT=41 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='T2 查询留痕：只追加，禁 UPDATE/DELETE';
/*!40101 SET character_set_client = @saved_cs_client */;

SET @OLD_AUTOCOMMIT=@@AUTOCOMMIT, @@AUTOCOMMIT=0;
LOCK TABLES `t_query_log` WRITE;
/*!40000 ALTER TABLE `t_query_log` DISABLE KEYS */;
INSERT INTO `t_query_log` VALUES
(1,'attempt','B7567BE139524C28BFB0802010','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}',NULL,'我负责的项目里签约金额超过100万的有哪些',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:38:35.741','0000000000000000000000000000000000000000000000000000000000000000','207d694b05acf002189ce89306d537aa5447623b32210025e6287c530e97afca'),
(2,'result','B7567BE139524C28BFB0802010','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}','[\"220390\", \"260385-1\", \"260385-6\"]','我负责的项目里签约金额超过100万的有哪些','PREFIX : <http://example.org/pmg#>\nSELECT ?code ?name ?amt ?st ?ms WHERE {\n  VALUES ?code { \"220390\" \"260385-1\" \"260385-6\" }\n  ?p a :Project ; :projectCode ?code ; :projectName ?name ; :signingAmount ?amt ; :signingState ?st .\n  OPTIONAL { ?p :milestone ?ms }\n  FILTER(?amt > 1000000)\n} ORDER BY DESC(?amt)','allow',NULL,200,1,'950d7367183aaef835e76b4bfea050976d51938345e4c23ab2b74d75f5e39d1e',953,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:38:36.531','207d694b05acf002189ce89306d537aa5447623b32210025e6287c530e97afca','8993b8be4a1aa20b44dd3f66f415046d4138a39ca633e1cd95c563021bc09d00'),
(3,'attempt','6DC03199E1B14A84957CC4C6F6','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}',NULL,'我负责的项目里签约金额超100万的有哪些',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:00.355','8993b8be4a1aa20b44dd3f66f415046d4138a39ca633e1cd95c563021bc09d00','8ae070f7b299892ee75dd3c18d21f350cde82188f7623108dc7fb31620d3c6f2'),
(4,'result','6DC03199E1B14A84957CC4C6F6','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}','[\"220390\", \"260385-1\", \"260385-6\"]','我负责的项目里签约金额超100万的有哪些','PREFIX : <http://example.org/pmg#>\nSELECT ?code ?name ?amt ?st ?ms WHERE {\n  VALUES ?code { \"220390\" \"260385-1\" \"260385-6\" }\n  ?p a :Project ; :projectCode ?code ; :projectName ?name ; :signingAmount ?amt ; :signingState ?st .\n  OPTIONAL { ?p :milestone ?ms }\n  FILTER(?amt > 1000000)\n} ORDER BY DESC(?amt)','allow',NULL,200,1,'950d7367183aaef835e76b4bfea050976d51938345e4c23ab2b74d75f5e39d1e',822,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:01.019','8ae070f7b299892ee75dd3c18d21f350cde82188f7623108dc7fb31620d3c6f2','dab096c712ee7bb8e52e046e19c25c0cc626237a9702259be5218c6e4e360311'),
(5,'attempt','9B825070C4F64BEB8AA0875815','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:01.316','dab096c712ee7bb8e52e046e19c25c0cc626237a9702259be5218c6e4e360311','86176e4bfadea068442bf149af80ce3fcb9f2a658b9ad77075e13ff15313649f'),
(6,'result','9B825070C4F64BEB8AA0875815','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,'deny','template_not_permitted:role-cashier',403,0,NULL,650,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:01.840','86176e4bfadea068442bf149af80ce3fcb9f2a658b9ad77075e13ff15313649f','f130b7f2dffdfbe39b01203d0dd1de98984e61ab1d20dfff33e67c8b25ac25af'),
(7,'attempt','FE07E84B03DF486C86678086A3','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}',NULL,'看看 260385-17 的签约情况',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:02.122','f130b7f2dffdfbe39b01203d0dd1de98984e61ab1d20dfff33e67c8b25ac25af','ab8614400a39728b93b7bf32b441c598de175ca8fe6d0fb6189be46611e377ad'),
(8,'result','FE07E84B03DF486C86678086A3','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}','[]','看看 260385-17 的签约情况',NULL,'allow','scope_miss',200,0,NULL,733,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:02.738','ab8614400a39728b93b7bf32b441c598de175ca8fe6d0fb6189be46611e377ad','d1e1c0eac379b2591f88d9eb1d89c393f7e27196dc9e40b3c6c8aa88e550ff2c'),
(9,'attempt','9BD8A23F531C41C3A971B5B087','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:03.020','d1e1c0eac379b2591f88d9eb1d89c393f7e27196dc9e40b3c6c8aa88e550ff2c','e24f1e14294437fdd5d6124e895bea4807cbb0b5aa1bf66013870ede362ea4f4'),
(10,'result','9BD8A23F531C41C3A971B5B087','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,'deny','auth:token_invalid',401,0,NULL,1,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:03.177','e24f1e14294437fdd5d6124e895bea4807cbb0b5aa1bf66013870ede362ea4f4','6c9521f33a011b5977949183999388f79caa8c9a0a3a1778e026ae240aec61f3'),
(11,'attempt','4B596140DC134541BCFF094F96','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}',NULL,'我负责的项目里签约金额超100万的有哪些',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:52.719','6c9521f33a011b5977949183999388f79caa8c9a0a3a1778e026ae240aec61f3','aed0625e8ad1cf6380803f64a2b91b186a6334557b1d83ecd7a9c8518d0469f8'),
(12,'result','4B596140DC134541BCFF094F96','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}','[\"220390\", \"260385-1\", \"260385-6\"]','我负责的项目里签约金额超100万的有哪些','PREFIX : <http://example.org/pmg#>\nSELECT ?code ?name ?amt ?st ?ms WHERE {\n  VALUES ?code { \"220390\" \"260385-1\" \"260385-6\" }\n  ?p a :Project ; :projectCode ?code ; :projectName ?name ; :signingAmount ?amt ; :signingState ?st .\n  OPTIONAL { ?p :milestone ?ms }\n  FILTER(?amt > 1000000)\n} ORDER BY DESC(?amt)','allow',NULL,200,1,'950d7367183aaef835e76b4bfea050976d51938345e4c23ab2b74d75f5e39d1e',860,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:53.375','aed0625e8ad1cf6380803f64a2b91b186a6334557b1d83ecd7a9c8518d0469f8','ca71acc60fde239e11676309cd3247178fafe9123fb149d8f7dcb4ee0d2eef07'),
(13,'attempt','00D371EA11CE48BAB24BF4A438','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:53.661','ca71acc60fde239e11676309cd3247178fafe9123fb149d8f7dcb4ee0d2eef07','bfae24d477eb3621f47989a1ab50733308ef35a75e55bd73f20a378223ea3ab8'),
(14,'result','00D371EA11CE48BAB24BF4A438','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,'deny','template_not_permitted:role-cashier',403,0,NULL,584,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:54.106','bfae24d477eb3621f47989a1ab50733308ef35a75e55bd73f20a378223ea3ab8','8dbabbb847122effcf24de27f1662850ac2969f1dbd9eb6faeae6fe80e10ff54'),
(15,'attempt','3625BED1DD274EB8B8C5172BD3','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:54.562','8dbabbb847122effcf24de27f1662850ac2969f1dbd9eb6faeae6fe80e10ff54','607a1de28b7898cdc085bec99498583202b65b75b3020c59465d6fa97e7c597f'),
(16,'result','3625BED1DD274EB8B8C5172BD3','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,'deny','attr_group_missing:G4',403,0,NULL,600,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:55.014','607a1de28b7898cdc085bec99498583202b65b75b3020c59465d6fa97e7c597f','c259edae4409efe5b498edc18eed45177567f25f3a9f7d4cbe32eb035c2c845e'),
(17,'attempt','5279B2FCCA8C4723BC3BA0B9B7','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}',NULL,'看看 260385-17 的签约情况',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:55.462','c259edae4409efe5b498edc18eed45177567f25f3a9f7d4cbe32eb035c2c845e','7bdad42a3a00068c0a4621088f886fb5c10e204708f32c8a40879c2feadaf5c0'),
(18,'result','5279B2FCCA8C4723BC3BA0B9B7','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}','[]','看看 260385-17 的签约情况',NULL,'allow','scope_miss',200,0,NULL,731,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:56.046','7bdad42a3a00068c0a4621088f886fb5c10e204708f32c8a40879c2feadaf5c0','1f6616c9464437d8885ce9ac77903379785cc1e2645f219531fe2c8e4edce1bf'),
(19,'attempt','8E444F3AA48B4A1FB5793457A6','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:56.346','1f6616c9464437d8885ce9ac77903379785cc1e2645f219531fe2c8e4edce1bf','e012cceb0a75642a2be2bda048fa3db23ca8fcaef28ff80dba73eadb1028157f'),
(20,'result','8E444F3AA48B4A1FB5793457A6','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,'deny','auth:token_invalid',401,0,NULL,1,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:56.498','e012cceb0a75642a2be2bda048fa3db23ca8fcaef28ff80dba73eadb1028157f','813038adbefb48ac91f12e06e915d2a2b8c9fc87a343f964b049f59a1745c3d1'),
(21,'attempt','7CE1F6798EA14E8999D317647B','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}',NULL,'我负责的项目里签约金额超100万的有哪些',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:30.460','813038adbefb48ac91f12e06e915d2a2b8c9fc87a343f964b049f59a1745c3d1','c1770fe5498574075ba86a6dbad3688812bef13444c010f88726ff7e8d5b9e8f'),
(22,'result','7CE1F6798EA14E8999D317647B','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}','[\"220390\", \"260385-1\", \"260385-6\"]','我负责的项目里签约金额超100万的有哪些','PREFIX : <http://example.org/pmg#>\nSELECT ?code ?name ?amt ?st ?ms WHERE {\n  VALUES ?code { \"220390\" \"260385-1\" \"260385-6\" }\n  ?p a :Project ; :projectCode ?code ; :projectName ?name ; :signingAmount ?amt ; :signingState ?st .\n  OPTIONAL { ?p :milestone ?ms }\n  FILTER(?amt > 1000000)\n} ORDER BY DESC(?amt)','allow',NULL,200,1,'950d7367183aaef835e76b4bfea050976d51938345e4c23ab2b74d75f5e39d1e',776,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:31.080','c1770fe5498574075ba86a6dbad3688812bef13444c010f88726ff7e8d5b9e8f','2ce44e171af77dc2fa55941c8a130f98a89e1d151adfa186bc0d072097757e05'),
(23,'attempt','F1E43EF2EEF440129B369EACD6','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:31.364','2ce44e171af77dc2fa55941c8a130f98a89e1d151adfa186bc0d072097757e05','6de77e0bd1fb0506358e345ec28585c3b1a40d70405dd63580a3305003d08901'),
(24,'result','F1E43EF2EEF440129B369EACD6','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,'deny','template_not_permitted:role-cashier',403,0,NULL,626,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:31.849','6de77e0bd1fb0506358e345ec28585c3b1a40d70405dd63580a3305003d08901','f26fc9ff792bbf956d766ac596c0a37c2d413e559a90543d9c9f92c129f78765'),
(25,'attempt','DB8C2F662A4C448FB6A8194C5A','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:32.290','f26fc9ff792bbf956d766ac596c0a37c2d413e559a90543d9c9f92c129f78765','080d29c7d18aee4282128b813d27e767304f537c04aa660c5954af4f0f95f53e'),
(26,'result','DB8C2F662A4C448FB6A8194C5A','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,'deny','attr_group_missing:G3,G5',403,0,NULL,581,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:32.729','080d29c7d18aee4282128b813d27e767304f537c04aa660c5954af4f0f95f53e','5eaf709cc56aee6d6f1a864052d5f2335fde81224a711e2cc708f919d635707a'),
(27,'attempt','2B82C2C542714266AA5E372BC0','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}',NULL,'看看 260385-17 的签约情况',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:33.170','5eaf709cc56aee6d6f1a864052d5f2335fde81224a711e2cc708f919d635707a','6ea21dfab9f801f1396e2a30bc3f17ba764d85670e6a976818a4a7845a7c4103'),
(28,'result','2B82C2C542714266AA5E372BC0','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}','[]','看看 260385-17 的签约情况',NULL,'allow','scope_miss',200,0,NULL,722,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:33.746','6ea21dfab9f801f1396e2a30bc3f17ba764d85670e6a976818a4a7845a7c4103','ce219c9e9dc371e3c0c10deb08e516777be1c936c6dd697267cfbaf7331b9394'),
(29,'attempt','8E11F36EAD4241548CB429A4E4','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:34.048','ce219c9e9dc371e3c0c10deb08e516777be1c936c6dd697267cfbaf7331b9394','2cb96756d4bceb4f489243e9d30cc0299492cb0d3ecc13be3f93141ea5b395b8'),
(30,'result','8E11F36EAD4241548CB429A4E4','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,'deny','auth:token_invalid',401,0,NULL,1,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:34.204','2cb96756d4bceb4f489243e9d30cc0299492cb0d3ecc13be3f93141ea5b395b8','2918601099f294e3a322e88dfd4a07fb9e7dc181f6327120e3c49d14dba3fa52'),
(31,'attempt','BD58CC06CFFD41A9ACF464F706','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}',NULL,'我负责的项目里签约金额超100万的有哪些',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:01.248','2918601099f294e3a322e88dfd4a07fb9e7dc181f6327120e3c49d14dba3fa52','cfbe197aaf46f15f92bc9d829c00788359f4e32648b1c8a29502a62ff0ba1af3'),
(32,'result','BD58CC06CFFD41A9ACF464F706','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}','[\"220390\", \"260385-1\", \"260385-6\"]','我负责的项目里签约金额超100万的有哪些','PREFIX : <http://example.org/pmg#>\nSELECT ?code ?name ?amt ?st ?ms WHERE {\n  VALUES ?code { \"220390\" \"260385-1\" \"260385-6\" }\n  ?p a :Project ; :projectCode ?code ; :projectName ?name ; :signingAmount ?amt ; :signingState ?st .\n  OPTIONAL { ?p :milestone ?ms }\n  FILTER(?amt > 1000000)\n} ORDER BY DESC(?amt)','allow',NULL,200,1,'950d7367183aaef835e76b4bfea050976d51938345e4c23ab2b74d75f5e39d1e',837,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:01.919','cfbe197aaf46f15f92bc9d829c00788359f4e32648b1c8a29502a62ff0ba1af3','b75bff054808a8ba3edb75d3bb1bb6f06e0bceed3a71071a3c15628f9d735800'),
(33,'attempt','0C2760BA6E88468CB56D8D4179','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:02.214','b75bff054808a8ba3edb75d3bb1bb6f06e0bceed3a71071a3c15628f9d735800','9b02d442c023a66e58564e760720cc81878fc95793fa2213a18bb2c3503b10c3'),
(34,'result','0C2760BA6E88468CB56D8D4179','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}','[\"260385-1\", \"260385-10\", \"260385-11\", \"260385-12\", \"260385-13\", \"260385-14\", \"260385-15\", \"260385-16\"]','把这个项目的验收和跟踪都给我',NULL,'deny','template_not_permitted:role-cashier',403,0,NULL,724,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:02.800','9b02d442c023a66e58564e760720cc81878fc95793fa2213a18bb2c3503b10c3','0d4b523ca7a63cbec7db0c04d75b542dfbb54afb9248a4de186aff4ed2dad208'),
(35,'attempt','572C9CBEF3884E558E773CC986','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:03.242','0d4b523ca7a63cbec7db0c04d75b542dfbb54afb9248a4de186aff4ed2dad208','632d546af8a85112b40faf951506db7b58930ab53212bfef8072fdaad640dd9f'),
(36,'result','572C9CBEF3884E558E773CC986','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}','[\"260385-1\", \"260385-10\", \"260385-11\", \"260385-12\", \"260385-13\", \"260385-14\", \"260385-15\", \"260385-16\"]','把这个项目的验收和跟踪都给我',NULL,'deny','attr_group_missing:G3,G5',403,0,NULL,718,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:03.818','632d546af8a85112b40faf951506db7b58930ab53212bfef8072fdaad640dd9f','9ac285f988587ead3e62077557fcafe6bc972ffed9a22143bb5152205faf5fcf'),
(37,'attempt','B01E7A4400754624AE5DAA3816','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}',NULL,'看看 260385-17 的签约情况',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:04.283','9ac285f988587ead3e62077557fcafe6bc972ffed9a22143bb5152205faf5fcf','e7869e90186707578ebee90b71efb38ce154b326c546d04b6e3ed03a69f20206'),
(38,'result','B01E7A4400754624AE5DAA3816','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}','[]','看看 260385-17 的签约情况',NULL,'allow','scope_miss',200,0,NULL,761,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:04.899','e7869e90186707578ebee90b71efb38ce154b326c546d04b6e3ed03a69f20206','c30c3e323059f8e6935d59494a2dcf9690b5eed900fe3a44c52057e62e333f8f'),
(39,'attempt','32D6438EF02645188681013048','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:05.205','c30c3e323059f8e6935d59494a2dcf9690b5eed900fe3a44c52057e62e333f8f','6a478e62734ffa62ca25aba2e33b800182d5e98aa3b8b78757f9f2b4f07af26e'),
(40,'result','32D6438EF02645188681013048','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,'deny','auth:token_invalid',401,0,NULL,1,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:05.357','6a478e62734ffa62ca25aba2e33b800182d5e98aa3b8b78757f9f2b4f07af26e','3c61b689b0b84227903769cabd4ec164b9ee322f5b45d1c8bff5da9520b39326');
/*!40000 ALTER TABLE `t_query_log` ENABLE KEYS */;
UNLOCK TABLES;
COMMIT;
SET AUTOCOMMIT=@OLD_AUTOCOMMIT;
/*!50003 SET @saved_cs_client      = @@character_set_client */ ;
/*!50003 SET @saved_cs_results     = @@character_set_results */ ;
/*!50003 SET @saved_col_connection = @@collation_connection */ ;
/*!50003 SET character_set_client  = utf8mb4 */ ;
/*!50003 SET character_set_results = utf8mb4 */ ;
/*!50003 SET collation_connection  = utf8mb4_uca1400_ai_ci */ ;
/*!50003 SET @saved_sql_mode       = @@sql_mode */ ;
/*!50003 SET sql_mode              = 'STRICT_TRANS_TABLES,ERROR_FOR_DIVISION_BY_ZERO,NO_AUTO_CREATE_USER,NO_ENGINE_SUBSTITUTION' */ ;
DELIMITER ;;
/*!50003 CREATE*/ /*!50017 DEFINER=`root`@`localhost`*/ /*!50003 TRIGGER trg_query_log_no_update BEFORE UPDATE ON t_query_log
FOR EACH ROW
BEGIN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUDIT_APPEND_ONLY: t_query_log forbids UPDATE';
END 
*/;;
DELIMITER ;
/*!50003 SET sql_mode              = @saved_sql_mode */ ;
/*!50003 SET character_set_client  = @saved_cs_client */ ;
/*!50003 SET character_set_results = @saved_cs_results */ ;
/*!50003 SET collation_connection  = @saved_col_connection */ ;
/*!50003 SET @saved_cs_client      = @@character_set_client */ ;
/*!50003 SET @saved_cs_results     = @@character_set_results */ ;
/*!50003 SET @saved_col_connection = @@collation_connection */ ;
/*!50003 SET character_set_client  = utf8mb4 */ ;
/*!50003 SET character_set_results = utf8mb4 */ ;
/*!50003 SET collation_connection  = utf8mb4_uca1400_ai_ci */ ;
/*!50003 SET @saved_sql_mode       = @@sql_mode */ ;
/*!50003 SET sql_mode              = 'STRICT_TRANS_TABLES,ERROR_FOR_DIVISION_BY_ZERO,NO_AUTO_CREATE_USER,NO_ENGINE_SUBSTITUTION' */ ;
DELIMITER ;;
/*!50003 CREATE*/ /*!50017 DEFINER=`root`@`localhost`*/ /*!50003 TRIGGER trg_query_log_no_delete BEFORE DELETE ON t_query_log
FOR EACH ROW
BEGIN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUDIT_APPEND_ONLY: t_query_log forbids DELETE';
END 
*/;;
DELIMITER ;
/*!50003 SET sql_mode              = @saved_sql_mode */ ;
/*!50003 SET character_set_client  = @saved_cs_client */ ;
/*!50003 SET character_set_results = @saved_cs_results */ ;
/*!50003 SET collation_connection  = @saved_col_connection */ ;
DROP TABLE IF EXISTS `t_query_log_demo`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_query_log_demo` (
  `seq` bigint(20) unsigned NOT NULL DEFAULT 0,
  `event_type` enum('attempt','result') NOT NULL COMMENT '先记意图，再记结果；两次都追加',
  `request_id` char(26) NOT NULL,
  `user_id` varchar(64) NOT NULL,
  `role` varchar(32) NOT NULL,
  `template_id` varchar(32) DEFAULT NULL,
  `slots_json` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `scope_json` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '当次解析出的授权域摘要',
  `intent_text` varchar(512) DEFAULT NULL,
  `sparql_final` mediumtext DEFAULT NULL COMMENT '实际执行串（含注入，唯一可复核依据）',
  `decision` enum('allow','deny') DEFAULT NULL,
  `deny_reason` varchar(128) DEFAULT NULL,
  `http_status` smallint(6) DEFAULT NULL,
  `row_count` int(11) DEFAULT NULL,
  `result_digest` char(64) DEFAULT NULL COMMENT '结果集摘要，不落结果数据',
  `elapsed_ms` int(11) DEFAULT NULL,
  `mapping_version` varchar(32) DEFAULT NULL,
  `onto_version` varchar(32) DEFAULT NULL,
  `client_ip` varchar(45) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `prev_hash` char(64) NOT NULL,
  `row_hash` char(64) NOT NULL,
  PRIMARY KEY (`seq`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
/*!40101 SET character_set_client = @saved_cs_client */;

SET @OLD_AUTOCOMMIT=@@AUTOCOMMIT, @@AUTOCOMMIT=0;
LOCK TABLES `t_query_log_demo` WRITE;
/*!40000 ALTER TABLE `t_query_log_demo` DISABLE KEYS */;
INSERT INTO `t_query_log_demo` VALUES
(1,'attempt','B7567BE139524C28BFB0802010','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}',NULL,'我负责的项目里签约金额超过100万的有哪些',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:38:35.741','0000000000000000000000000000000000000000000000000000000000000000','207d694b05acf002189ce89306d537aa5447623b32210025e6287c530e97afca'),
(2,'result','B7567BE139524C28BFB0802010','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}','[\"220390\", \"260385-1\", \"260385-6\"]','我负责的项目里签约金额超过100万的有哪些','PREFIX : <x> SELECT * WHERE {?s ?p ?o}','allow',NULL,200,1,'950d7367183aaef835e76b4bfea050976d51938345e4c23ab2b74d75f5e39d1e',953,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:38:36.531','207d694b05acf002189ce89306d537aa5447623b32210025e6287c530e97afca','8993b8be4a1aa20b44dd3f66f415046d4138a39ca633e1cd95c563021bc09d00'),
(3,'attempt','6DC03199E1B14A84957CC4C6F6','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}',NULL,'我负责的项目里签约金额超100万的有哪些',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:00.355','8993b8be4a1aa20b44dd3f66f415046d4138a39ca633e1cd95c563021bc09d00','8ae070f7b299892ee75dd3c18d21f350cde82188f7623108dc7fb31620d3c6f2'),
(4,'result','6DC03199E1B14A84957CC4C6F6','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}','[\"220390\", \"260385-1\", \"260385-6\"]','我负责的项目里签约金额超100万的有哪些','PREFIX : <http://example.org/pmg#>\nSELECT ?code ?name ?amt ?st ?ms WHERE {\n  VALUES ?code { \"220390\" \"260385-1\" \"260385-6\" }\n  ?p a :Project ; :projectCode ?code ; :projectName ?name ; :signingAmount ?amt ; :signingState ?st .\n  OPTIONAL { ?p :milestone ?ms }\n  FILTER(?amt > 1000000)\n} ORDER BY DESC(?amt)','allow',NULL,200,1,'950d7367183aaef835e76b4bfea050976d51938345e4c23ab2b74d75f5e39d1e',822,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:01.019','8ae070f7b299892ee75dd3c18d21f350cde82188f7623108dc7fb31620d3c6f2','dab096c712ee7bb8e52e046e19c25c0cc626237a9702259be5218c6e4e360311'),
(5,'attempt','9B825070C4F64BEB8AA0875815','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:01.316','dab096c712ee7bb8e52e046e19c25c0cc626237a9702259be5218c6e4e360311','86176e4bfadea068442bf149af80ce3fcb9f2a658b9ad77075e13ff15313649f'),
(6,'result','9B825070C4F64BEB8AA0875815','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,'deny','template_not_permitted:role-cashier',403,0,NULL,650,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:01.840','86176e4bfadea068442bf149af80ce3fcb9f2a658b9ad77075e13ff15313649f','f130b7f2dffdfbe39b01203d0dd1de98984e61ab1d20dfff33e67c8b25ac25af'),
(7,'attempt','FE07E84B03DF486C86678086A3','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}',NULL,'看看 260385-17 的签约情况',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:02.122','f130b7f2dffdfbe39b01203d0dd1de98984e61ab1d20dfff33e67c8b25ac25af','ab8614400a39728b93b7bf32b441c598de175ca8fe6d0fb6189be46611e377ad'),
(8,'result','FE07E84B03DF486C86678086A3','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}','[]','看看 260385-17 的签约情况',NULL,'allow','scope_miss',200,0,NULL,733,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:02.738','ab8614400a39728b93b7bf32b441c598de175ca8fe6d0fb6189be46611e377ad','d1e1c0eac379b2591f88d9eb1d89c393f7e27196dc9e40b3c6c8aa88e550ff2c'),
(9,'attempt','9BD8A23F531C41C3A971B5B087','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:03.020','d1e1c0eac379b2591f88d9eb1d89c393f7e27196dc9e40b3c6c8aa88e550ff2c','e24f1e14294437fdd5d6124e895bea4807cbb0b5aa1bf66013870ede362ea4f4'),
(10,'result','9BD8A23F531C41C3A971B5B087','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,'deny','auth:token_invalid',401,0,NULL,1,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:03.177','e24f1e14294437fdd5d6124e895bea4807cbb0b5aa1bf66013870ede362ea4f4','6c9521f33a011b5977949183999388f79caa8c9a0a3a1778e026ae240aec61f3'),
(11,'attempt','4B596140DC134541BCFF094F96','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}',NULL,'我负责的项目里签约金额超100万的有哪些',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:52.719','6c9521f33a011b5977949183999388f79caa8c9a0a3a1778e026ae240aec61f3','aed0625e8ad1cf6380803f64a2b91b186a6334557b1d83ecd7a9c8518d0469f8'),
(12,'result','4B596140DC134541BCFF094F96','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}','[\"220390\", \"260385-1\", \"260385-6\"]','我负责的项目里签约金额超100万的有哪些','PREFIX : <http://example.org/pmg#>\nSELECT ?code ?name ?amt ?st ?ms WHERE {\n  VALUES ?code { \"220390\" \"260385-1\" \"260385-6\" }\n  ?p a :Project ; :projectCode ?code ; :projectName ?name ; :signingAmount ?amt ; :signingState ?st .\n  OPTIONAL { ?p :milestone ?ms }\n  FILTER(?amt > 1000000)\n} ORDER BY DESC(?amt)','allow',NULL,200,1,'950d7367183aaef835e76b4bfea050976d51938345e4c23ab2b74d75f5e39d1e',860,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:53.375','aed0625e8ad1cf6380803f64a2b91b186a6334557b1d83ecd7a9c8518d0469f8','ca71acc60fde239e11676309cd3247178fafe9123fb149d8f7dcb4ee0d2eef07'),
(13,'attempt','00D371EA11CE48BAB24BF4A438','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:53.661','ca71acc60fde239e11676309cd3247178fafe9123fb149d8f7dcb4ee0d2eef07','bfae24d477eb3621f47989a1ab50733308ef35a75e55bd73f20a378223ea3ab8'),
(14,'result','00D371EA11CE48BAB24BF4A438','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,'deny','template_not_permitted:role-cashier',403,0,NULL,584,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:54.106','bfae24d477eb3621f47989a1ab50733308ef35a75e55bd73f20a378223ea3ab8','8dbabbb847122effcf24de27f1662850ac2969f1dbd9eb6faeae6fe80e10ff54'),
(15,'attempt','3625BED1DD274EB8B8C5172BD3','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:54.562','8dbabbb847122effcf24de27f1662850ac2969f1dbd9eb6faeae6fe80e10ff54','607a1de28b7898cdc085bec99498583202b65b75b3020c59465d6fa97e7c597f'),
(16,'result','3625BED1DD274EB8B8C5172BD3','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,'deny','attr_group_missing:G4',403,0,NULL,600,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:55.014','607a1de28b7898cdc085bec99498583202b65b75b3020c59465d6fa97e7c597f','c259edae4409efe5b498edc18eed45177567f25f3a9f7d4cbe32eb035c2c845e'),
(17,'attempt','5279B2FCCA8C4723BC3BA0B9B7','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}',NULL,'看看 260385-17 的签约情况',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:55.462','c259edae4409efe5b498edc18eed45177567f25f3a9f7d4cbe32eb035c2c845e','7bdad42a3a00068c0a4621088f886fb5c10e204708f32c8a40879c2feadaf5c0'),
(18,'result','5279B2FCCA8C4723BC3BA0B9B7','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}','[]','看看 260385-17 的签约情况',NULL,'allow','scope_miss',200,0,NULL,731,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:56.046','7bdad42a3a00068c0a4621088f886fb5c10e204708f32c8a40879c2feadaf5c0','1f6616c9464437d8885ce9ac77903379785cc1e2645f219531fe2c8e4edce1bf'),
(19,'attempt','8E444F3AA48B4A1FB5793457A6','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:56.346','1f6616c9464437d8885ce9ac77903379785cc1e2645f219531fe2c8e4edce1bf','e012cceb0a75642a2be2bda048fa3db23ca8fcaef28ff80dba73eadb1028157f'),
(20,'result','8E444F3AA48B4A1FB5793457A6','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,'deny','auth:token_invalid',401,0,NULL,1,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:39:56.498','e012cceb0a75642a2be2bda048fa3db23ca8fcaef28ff80dba73eadb1028157f','813038adbefb48ac91f12e06e915d2a2b8c9fc87a343f964b049f59a1745c3d1'),
(21,'attempt','7CE1F6798EA14E8999D317647B','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}',NULL,'我负责的项目里签约金额超100万的有哪些',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:30.460','813038adbefb48ac91f12e06e915d2a2b8c9fc87a343f964b049f59a1745c3d1','c1770fe5498574075ba86a6dbad3688812bef13444c010f88726ff7e8d5b9e8f'),
(22,'result','7CE1F6798EA14E8999D317647B','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}','[\"220390\", \"260385-1\", \"260385-6\"]','我负责的项目里签约金额超100万的有哪些','PREFIX : <http://example.org/pmg#>\nSELECT ?code ?name ?amt ?st ?ms WHERE {\n  VALUES ?code { \"220390\" \"260385-1\" \"260385-6\" }\n  ?p a :Project ; :projectCode ?code ; :projectName ?name ; :signingAmount ?amt ; :signingState ?st .\n  OPTIONAL { ?p :milestone ?ms }\n  FILTER(?amt > 1000000)\n} ORDER BY DESC(?amt)','allow',NULL,200,1,'950d7367183aaef835e76b4bfea050976d51938345e4c23ab2b74d75f5e39d1e',776,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:31.080','c1770fe5498574075ba86a6dbad3688812bef13444c010f88726ff7e8d5b9e8f','2ce44e171af77dc2fa55941c8a130f98a89e1d151adfa186bc0d072097757e05'),
(23,'attempt','F1E43EF2EEF440129B369EACD6','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:31.364','2ce44e171af77dc2fa55941c8a130f98a89e1d151adfa186bc0d072097757e05','6de77e0bd1fb0506358e345ec28585c3b1a40d70405dd63580a3305003d08901'),
(24,'result','F1E43EF2EEF440129B369EACD6','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,'deny','template_not_permitted:role-cashier',403,0,NULL,626,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:31.849','6de77e0bd1fb0506358e345ec28585c3b1a40d70405dd63580a3305003d08901','f26fc9ff792bbf956d766ac596c0a37c2d413e559a90543d9c9f92c129f78765'),
(25,'attempt','DB8C2F662A4C448FB6A8194C5A','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:32.290','f26fc9ff792bbf956d766ac596c0a37c2d413e559a90543d9c9f92c129f78765','080d29c7d18aee4282128b813d27e767304f537c04aa660c5954af4f0f95f53e'),
(26,'result','DB8C2F662A4C448FB6A8194C5A','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,'deny','attr_group_missing:G3,G5',403,0,NULL,581,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:32.729','080d29c7d18aee4282128b813d27e767304f537c04aa660c5954af4f0f95f53e','5eaf709cc56aee6d6f1a864052d5f2335fde81224a711e2cc708f919d635707a'),
(27,'attempt','2B82C2C542714266AA5E372BC0','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}',NULL,'看看 260385-17 的签约情况',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:33.170','5eaf709cc56aee6d6f1a864052d5f2335fde81224a711e2cc708f919d635707a','6ea21dfab9f801f1396e2a30bc3f17ba764d85670e6a976818a4a7845a7c4103'),
(28,'result','2B82C2C542714266AA5E372BC0','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}','[]','看看 260385-17 的签约情况',NULL,'allow','scope_miss',200,0,NULL,722,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:33.746','6ea21dfab9f801f1396e2a30bc3f17ba764d85670e6a976818a4a7845a7c4103','ce219c9e9dc371e3c0c10deb08e516777be1c936c6dd697267cfbaf7331b9394'),
(29,'attempt','8E11F36EAD4241548CB429A4E4','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:34.048','ce219c9e9dc371e3c0c10deb08e516777be1c936c6dd697267cfbaf7331b9394','2cb96756d4bceb4f489243e9d30cc0299492cb0d3ecc13be3f93141ea5b395b8'),
(30,'result','8E11F36EAD4241548CB429A4E4','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,'deny','auth:token_invalid',401,0,NULL,1,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:40:34.204','2cb96756d4bceb4f489243e9d30cc0299492cb0d3ecc13be3f93141ea5b395b8','2918601099f294e3a322e88dfd4a07fb9e7dc181f6327120e3c49d14dba3fa52'),
(31,'attempt','BD58CC06CFFD41A9ACF464F706','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}',NULL,'我负责的项目里签约金额超100万的有哪些',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:01.248','2918601099f294e3a322e88dfd4a07fb9e7dc181f6327120e3c49d14dba3fa52','cfbe197aaf46f15f92bc9d829c00788359f4e32648b1c8a29502a62ff0ba1af3'),
(32,'result','BD58CC06CFFD41A9ACF464F706','u-owner01','role-owner','T01_amount_threshold','{\"threshold\": 1000000}','[\"220390\", \"260385-1\", \"260385-6\"]','我负责的项目里签约金额超100万的有哪些','PREFIX : <http://example.org/pmg#>\nSELECT ?code ?name ?amt ?st ?ms WHERE {\n  VALUES ?code { \"220390\" \"260385-1\" \"260385-6\" }\n  ?p a :Project ; :projectCode ?code ; :projectName ?name ; :signingAmount ?amt ; :signingState ?st .\n  OPTIONAL { ?p :milestone ?ms }\n  FILTER(?amt > 1000000)\n} ORDER BY DESC(?amt)','allow',NULL,200,1,'950d7367183aaef835e76b4bfea050976d51938345e4c23ab2b74d75f5e39d1e',837,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:01.919','cfbe197aaf46f15f92bc9d829c00788359f4e32648b1c8a29502a62ff0ba1af3','b75bff054808a8ba3edb75d3bb1bb6f06e0bceed3a71071a3c15628f9d735800'),
(33,'attempt','0C2760BA6E88468CB56D8D4179','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:02.214','b75bff054808a8ba3edb75d3bb1bb6f06e0bceed3a71071a3c15628f9d735800','9b02d442c023a66e58564e760720cc81878fc95793fa2213a18bb2c3503b10c3'),
(34,'result','0C2760BA6E88468CB56D8D4179','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}','[\"260385-1\", \"260385-10\", \"260385-11\", \"260385-12\", \"260385-13\", \"260385-14\", \"260385-15\", \"260385-16\"]','把这个项目的验收和跟踪都给我',NULL,'deny','template_not_permitted:role-cashier',403,0,NULL,724,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:02.800','9b02d442c023a66e58564e760720cc81878fc95793fa2213a18bb2c3503b10c3','0d4b523ca7a63cbec7db0c04d75b542dfbb54afb9248a4de186aff4ed2dad208'),
(35,'attempt','572C9CBEF3884E558E773CC986','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}',NULL,'把这个项目的验收和跟踪都给我',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:03.242','0d4b523ca7a63cbec7db0c04d75b542dfbb54afb9248a4de186aff4ed2dad208','632d546af8a85112b40faf951506db7b58930ab53212bfef8072fdaad640dd9f'),
(36,'result','572C9CBEF3884E558E773CC986','u-cashier01','role-cashier','T04_detail_full','{\"project_code\": \"260385-1\"}','[\"260385-1\", \"260385-10\", \"260385-11\", \"260385-12\", \"260385-13\", \"260385-14\", \"260385-15\", \"260385-16\"]','把这个项目的验收和跟踪都给我',NULL,'deny','attr_group_missing:G3,G5',403,0,NULL,718,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:03.818','632d546af8a85112b40faf951506db7b58930ab53212bfef8072fdaad640dd9f','9ac285f988587ead3e62077557fcafe6bc972ffed9a22143bb5152205faf5fcf'),
(37,'attempt','B01E7A4400754624AE5DAA3816','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}',NULL,'看看 260385-17 的签约情况',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:04.283','9ac285f988587ead3e62077557fcafe6bc972ffed9a22143bb5152205faf5fcf','e7869e90186707578ebee90b71efb38ce154b326c546d04b6e3ed03a69f20206'),
(38,'result','B01E7A4400754624AE5DAA3816','u-owner01','role-owner','T03_detail_basic','{\"project_code\": \"260385-17\"}','[]','看看 260385-17 的签约情况',NULL,'allow','scope_miss',200,0,NULL,761,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:04.899','e7869e90186707578ebee90b71efb38ce154b326c546d04b6e3ed03a69f20206','c30c3e323059f8e6935d59494a2dcf9690b5eed900fe3a44c52057e62e333f8f'),
(39,'attempt','32D6438EF02645188681013048','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,NULL,NULL,0,NULL,NULL,0,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:05.205','c30c3e323059f8e6935d59494a2dcf9690b5eed900fe3a44c52057e62e333f8f','6a478e62734ffa62ca25aba2e33b800182d5e98aa3b8b78757f9f2b4f07af26e'),
(40,'result','32D6438EF02645188681013048','u-owner01','unknown','T01_amount_threshold','{\"threshold\": 0}',NULL,'越权尝试',NULL,'deny','auth:token_invalid',401,0,NULL,1,'vkg.obda@1.0.0','pmg-ontology-v4.ttl@4.0.0','127.0.0.1','2026-12-13 06:41:05.357','6a478e62734ffa62ca25aba2e33b800182d5e98aa3b8b78757f9f2b4f07af26e','3c61b689b0b84227903769cabd4ec164b9ee322f5b45d1c8bff5da9520b39326');
/*!40000 ALTER TABLE `t_query_log_demo` ENABLE KEYS */;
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

