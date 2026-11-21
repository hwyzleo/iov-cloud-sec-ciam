-- V10__create_ciam_device_session.sql
-- SEC-CIAM-DSN-CR-005 §10.3：新增 IVI 设备会话表（无用户上下文，不复用 ciam_session）
--
-- 约束：
--   1) 不修改已应用的 V1～V9（Flyway 历史不可变）；
--   2) ciam_session.user_id 为 NOT NULL，不能承载“无用户”的设备会话，故独立建表；
--   3) 不存证书原文、签名原文与访问令牌；proof_digest 仅用于幂等识别与冲突排障；
--   4) 同一 device_id 仅允许 1 条 session_status=1 的活跃会话：应用层条件更新为主，
--      生成列 active_device_key + 唯一索引 uk_active_device 为并发兜底，
--      并发冲突（DuplicateKey）返回 701329 并可重试；
--   5) 会话保存签发时的 VIN 快照（vehicle_id），换件/解绑按续期重新查询，不做长期映射缓存；
--   6) 时间为 UTC 绝对时刻（DATETIME(3)），与 SEC-CIAM-DSN-CR-002 的 UTC 口径一致；
--   7) 应用回滚时保留本表（旧版本模型忽略未知表），不在常规回滚中 DROP TABLE。

CREATE TABLE IF NOT EXISTS `ciam_device_session` (
  `id`               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  `session_id`       VARCHAR(64)   NOT NULL                COMMENT '会话业务唯一标识（JWT session_id）',
  `device_id`        VARCHAR(64)   NOT NULL                COMMENT '设备标识（服务端规范化，取 VIAM deviceSn）',
  `device_principal` VARCHAR(128)  NOT NULL                COMMENT 'VIAM 安全主体ID',
  `client_id`        VARCHAR(64)   NOT NULL                COMMENT 'OAuth 客户端标识',
  `client_type`      VARCHAR(32)   NOT NULL                COMMENT '终端类型：固定 IVI',
  `scope`            VARCHAR(1024) NOT NULL                COMMENT '冻结的授权范围（空格分隔）',
  `vehicle_id`       VARCHAR(32)   NOT NULL                COMMENT 'VIN（服务端查 VMD 得到的绑定快照）',
  `session_status`   TINYINT       NOT NULL DEFAULT 1      COMMENT '会话状态：1-有效，0-已撤销，2-已过期/被替换',
  `proof_type`       VARCHAR(24)   NOT NULL                COMMENT '证明类型：MTLS_CERT / KEY_SIGNATURE',
  `proof_digest`     VARCHAR(64)   NOT NULL                COMMENT '证明不可逆摘要（SHA-256，不存原文）',
  `issued_at`        DATETIME(3)   NOT NULL                COMMENT '签发时刻（UTC）',
  `last_renewed_at`  DATETIME(3)   DEFAULT NULL            COMMENT '最近续期时刻（UTC）',
  `expire_time`      DATETIME(3)   NOT NULL                COMMENT '到期绝对时刻（UTC）',
  `revoked_at`       DATETIME(3)   DEFAULT NULL            COMMENT '撤销时刻（UTC）',
  `revoke_reason`    VARCHAR(64)   DEFAULT NULL            COMMENT '撤销/替换原因码',
  `description`      VARCHAR(255)  DEFAULT NULL            COMMENT '备注',
  `create_time`      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `create_by`        VARCHAR(64)   DEFAULT NULL            COMMENT '创建者',
  `modify_time`      DATETIME(3)   DEFAULT NULL            COMMENT '修改时间（UTC）',
  `modify_by`        VARCHAR(64)   DEFAULT NULL            COMMENT '修改者',
  `row_version`      INT           NOT NULL DEFAULT 1      COMMENT '记录版本',
  `row_valid`        TINYINT       NOT NULL DEFAULT 1      COMMENT '记录是否有效：1-有效，0-无效',
  `active_device_key` VARCHAR(64)  GENERATED ALWAYS AS (
      CASE WHEN `session_status` = 1 AND `row_valid` = 1 THEN `device_id` ELSE NULL END
  ) STORED COMMENT '活跃设备唯一键（生成列，仅用于唯一约束）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_device_session_id` (`session_id`),
  UNIQUE KEY `uk_active_device` (`active_device_key`),
  KEY `idx_device_status` (`device_id`, `session_status`),
  KEY `idx_device_expire` (`expire_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='IVI 设备会话（SEC-CIAM-DSN-CR-005）';
