-- V14__alter_ciam_device_add_push_endpoint.sql
-- 设备推送端点（SEC-CIAM-DSN-CR-008 D008-02）
--
-- 背景：
--   EDD-UMR 需要按账号取得手机端推送 token，原 TSP-ACCOUNT 查询与 APP 上报接口已无提供方。
--   CIAM 基于既有 ciam_device 成为“账号—设备—推送端点”的唯一事实源（SoT），
--   提供 APP 上报、UMR 查询/条件失效与 MPT 只读状态。
--
-- 约束：
--   1) 仅新增可空列，不修改已应用的 V1～V13（Flyway 历史不可变）；
--   2) push_token 保存 AES-256-GCM 密文的 Base64（12 字节 IV + ciphertext + GCM tag），
--      明文 token 最大 128 字符，VARCHAR(256) 覆盖其密文；实现侧另做长度校验，禁止截断；
--   3) push_updated_time 使用 DATETIME(3) 存 UTC 墙钟，遵循 SEC-CIAM-DSN-CR-002 时间约束，
--      不使用 TIMESTAMP（避免 2038 与会话时区依赖）；
--   4) 保留 uk_device_id，不新增 userId 唯一约束、不新增 token 索引：
--      失效比对按唯一 deviceId 定位后解密比较，不做 token 扫描或反查；
--   5) 应用回滚保留本列与密文，旧版本不读取这些列，不得常规 DROP COLUMN。
ALTER TABLE `ciam_device`
  ADD COLUMN `push_token` VARCHAR(256) DEFAULT NULL COMMENT '推送 token（AES-256-GCM 密文 Base64，SEC-CIAM-DSN-CR-008）' AFTER `language`,
  ADD COLUMN `push_channel` VARCHAR(32) DEFAULT NULL COMMENT '推送通道：JPUSH/APNS/FCM/HMS/XIAOMI/OPPO/VIVO/HONOR' AFTER `push_token`,
  ADD COLUMN `push_app_id` VARCHAR(64) DEFAULT NULL COMMENT '推送应用标识（与认证客户端一致）' AFTER `push_channel`,
  ADD COLUMN `push_updated_time` DATETIME(3) DEFAULT NULL COMMENT '最后推送端点上报时间（UTC）' AFTER `push_app_id`;
