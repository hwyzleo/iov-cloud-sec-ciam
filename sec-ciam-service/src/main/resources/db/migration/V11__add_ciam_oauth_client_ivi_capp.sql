-- V11__add_ciam_oauth_client_ivi_capp.sql
-- IVI 车机设备身份令牌客户端：ivi-capp（SEC-CIAM-DSN-CR-005 §10.2/§10.6）
--
-- 背景：
--   车机在用户登录前通过设备证明（mTLS 证书 / 设备私钥签名）换取短时设备令牌，
--   使用专用 grant：urn:openiov:params:oauth:grant-type:device-identity。
--   车机不内置长期 client_secret，故登记为 public 客户端（无 client_secret_hash）。
--
-- 约束：
--   1) 不修改已应用的 V1～V10（Flyway 历史不可变）；
--   2) 幂等：重复执行/已存在记录时不报错，并把设备令牌依赖的字段修回合法值
--      （row_valid=1、client_status=1、client_type=public、grant_types、scopes、access_token_ttl）；
--   3) 不覆盖既有记录的展示类字段（client_name/redirect_uris/description），
--      避免迁移覆盖运营已维护的配置；
--   4) 设备令牌无 refresh_token，refresh_token_ttl 保留库默认值以便兼容读取；
--   5) 设备令牌 scope 目录仅 vehicle.activation / vehicle.privacy.report，
--      不含账号级 scope（由应用层 ciam.device-token.device-scopes 再校验一次）；
--   6) 应用回滚时保留本行（旧版本按 enabled/grant_types 判定，不会误签发），
--      如需清理请手工 DELETE。

INSERT INTO `ciam_oauth_client` (
  `client_id`, `client_name`, `client_secret_hash`, `client_type`,
  `redirect_uris`, `grant_types`, `scopes`,
  `pkce_required`, `access_token_ttl`, `refresh_token_ttl`,
  `client_status`, `description`, `create_by`
) VALUES (
  'ivi-capp', 'IVI 车机', NULL, 'public',
  NULL,
  'urn:openiov:params:oauth:grant-type:device-identity',
  'vehicle.activation vehicle.privacy.report',
  0, 900, 0,
  1, 'IVI 车机设备身份令牌客户端（设备证明换取短时令牌，无 refresh_token）', 'system'
) ON DUPLICATE KEY UPDATE
  `row_valid` = 1,
  `client_type` = 'public',
  `client_status` = 1,
  `grant_types` = VALUES(`grant_types`),
  `scopes` = VALUES(`scopes`),
  `access_token_ttl` = VALUES(`access_token_ttl`),
  `modify_time` = CURRENT_TIMESTAMP;

