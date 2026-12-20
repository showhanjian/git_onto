-- 单库 onto — 治理 4 表
-- 由现网 SHOW CREATE 自动改写（T1-2）：去库名前缀 / 排序规则统一 general_ci（保留 utf8mb4_bin）
-- DEFINER 统一 root@localhost；N2 起导入不再带 USE：
--   onto-admin db-run --file <本文件> --database <onto|onto_test>（连接默认库即目标库）


-- ---------- 治理 4 表 ----------
CREATE TABLE `t_user_token` (
  `user_id` varchar(64) NOT NULL COMMENT '业务用户工号',
  `display_name` varchar(64) NOT NULL,
  `role` varchar(32) NOT NULL COMMENT 'pm:role-* 个体本地名',
  `org_code` varchar(32) NOT NULL COMMENT '所属机构',
  `token_jti` varchar(64) NOT NULL COMMENT '令牌唯一标识，等值检索',
  `status` enum('active','disabled') NOT NULL DEFAULT 'active',
  PRIMARY KEY (`user_id`),
  UNIQUE KEY `uk_jti` (`token_jti`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='T2 主体：登录态映射';

CREATE TABLE `t_query_role` (
  `role` varchar(32) NOT NULL,
  `onto_local` varchar(32) NOT NULL COMMENT '本体个体本地名（v4: role-owner / role-manager）',
  `label` varchar(32) NOT NULL,
  `can_query` tinyint(1) NOT NULL DEFAULT 0,
  `can_audit` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`role`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='已降级：查询许可权威改为本体 A-14 的 odrl:permission，本表仅留历史对照';

CREATE TABLE `t_gate_config` (
  `cfg_key` varchar(32) NOT NULL,
  `cfg_value` varchar(64) NOT NULL,
  PRIMARY KEY (`cfg_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='闸门运行参数';

CREATE TABLE `t_authz_scope` (
  `principal_type` enum('user','role') NOT NULL,
  `principal_id` varchar(64) NOT NULL,
  `project_code` varchar(32) NOT NULL,
  `granted_by` varchar(64) NOT NULL,
  `granted_at` datetime NOT NULL,
  PRIMARY KEY (`principal_type`,`principal_id`,`project_code`),
  KEY `idx_code` (`project_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='T2 数据范围（行级授权域）';

