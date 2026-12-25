-- 单库 onto — 运行依赖 2 表（t_user_token / t_gate_config）
-- 由现网 SHOW CREATE 自动改写（T1-2）：去库名前缀 / 排序规则统一 general_ci（保留 utf8mb4_bin）
-- DEFINER 统一 root@localhost；N2 起导入不再带 USE：
--   onto_admin db-run --file <本文件> --database onto（连接默认库即目标库）


-- ---------- 运行依赖 2 表（t_user_token / t_gate_config） ----------

-- ---------- 运行依赖 2 表 ----------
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


CREATE TABLE `t_gate_config` (
  `cfg_key` varchar(32) NOT NULL,
  `cfg_value` varchar(64) NOT NULL,
  PRIMARY KEY (`cfg_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='闸门运行参数';

