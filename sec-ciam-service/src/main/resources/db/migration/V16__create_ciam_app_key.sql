-- V16__create_ciam_app_key.sql
-- APP 请求签名验签配套：AppKey（AppId/Secret）事实源（SEC-CIAM-DSN-CR-010 / SPEC §15.2）
--
-- 背景：
--   EDD-SGW 已按 EDD-SGW-DSN-CR-005 §12.3 锁定外部契约——按 AppId 查询当前单一活跃 Secret，
--   本地缓存后用于 HMAC-SHA256 验签。CIAM 作为 AppKey 事实源，负责 AppId 签发、Secret 托管
--   （OpenBao Transit 密文落库）、轮换、吊销与受信查询。
--
-- 约束：
--   1) 仅新增表，不修改已应用的 V1～V15（Flyway checksum 与升级链保持稳定）；
--   2) 时间列使用 DATETIME(3) 存 UTC 墙钟并映射 Instant（SEC-CIAM-DSN-CR-002），不用 TIMESTAMP；
--   3) 单活跃 Secret 为上游契约前提（签名串无密钥版本标识）：
--      uk_active_app(user_id, client_id, device_id) 兜底“一用户一客户端一设备一行”，
--      uk_app_id 保证 AppId 全局唯一；同一 AppId 仅保留当前 Secret 版本（轮换原地替换并递增
--      secret_version），不建多版本并存行表；
--   4) app_secret_ciphertext 仅存 OpenBao Transit 密文（形如 vault:v1:<base64>），
--      不存明文、不做本地 FieldEncryptor 兜底；
--   5) 应用回滚保留本表与已签发状态（不回滚清空密文、不恢复已吊销/已轮换 Secret）。
CREATE TABLE `ciam_app_key`
(
    `id`                     BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `app_id`                 VARCHAR(64)  NOT NULL COMMENT 'AppId，全局唯一（app_ + 32 位十六进制）',
    `user_id`                VARCHAR(64)  NOT NULL COMMENT '属主用户',
    `client_id`              VARCHAR(64)  NOT NULL COMMENT '签发客户端',
    `device_id`              VARCHAR(64)  NOT NULL COMMENT '签发设备（认证会话事实）',
    `device_fingerprint`     VARCHAR(128) DEFAULT NULL COMMENT 'SDK 上报设备指纹（审计补充，不覆盖会话 device_id）',
    `secret_version`         INT          NOT NULL DEFAULT 1 COMMENT 'Secret 单调版本（轮换递增）',
    `app_secret_ciphertext`  VARCHAR(512) NOT NULL COMMENT 'OpenBao Transit 密文，仅存密文',
    `status`                 VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/ROTATED/REVOKED/EXPIRED',
    `issued_at`              DATETIME(3)  NOT NULL COMMENT '签发时刻（UTC）',
    `expires_at`             DATETIME(3)  NOT NULL COMMENT 'Secret 到期绝对时刻（UTC，签发/轮换按 TTL 计算）',
    `revoked_at`             DATETIME(3)  DEFAULT NULL COMMENT '吊销时刻（UTC）',
    `revoke_reason`          VARCHAR(64)  DEFAULT NULL COMMENT '吊销原因码（长度受限）',
    `description`            VARCHAR(255) DEFAULT NULL COMMENT '备注',
    `create_time`            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    `create_by`              VARCHAR(64)  DEFAULT NULL COMMENT '创建者',
    `modify_time`            DATETIME(3)  DEFAULT NULL COMMENT '修改时间（UTC，供查询响应 updatedAt）',
    `modify_by`              VARCHAR(64)  DEFAULT NULL COMMENT '修改者',
    `row_version`            INT          NOT NULL DEFAULT 1 COMMENT '记录版本（并发轮换条件更新）',
    `row_valid`              TINYINT      NOT NULL DEFAULT 1 COMMENT '记录是否有效：1-有效，0-无效',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_app_id` (`app_id`),
    UNIQUE KEY `uk_active_app` (`user_id`, `client_id`, `device_id`),
    KEY `idx_status_expire` (`status`, `expires_at`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_general_ci COMMENT ='APP 请求签名 AppKey（AppId/Secret，SEC-CIAM-DSN-CR-010）';
