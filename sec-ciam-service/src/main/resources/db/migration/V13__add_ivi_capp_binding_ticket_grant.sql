-- V13__add_ivi_capp_binding_ticket_grant.sql
-- IVI 车机绑定票据换令牌：ivi-capp 客户端能力登记（SEC-CIAM-DSN-CR-006 D006-02/D006-03）
--
-- 背景：
--   车机在“绑定即登录”场景下，以 IVI 设备令牌 + TSP 一次性票据换用户令牌，
--   使用 grant：urn:openiov:params:oauth:grant-type:binding-ticket。
--   该 grant 与 device-identity 复用同一端点，但需要登记客户端 grant 与车机最小用户 scope。
--
-- 约束：
--   1) 不修改已应用的 V1～V12（Flyway 历史不可变）；
--   2) 幂等：重复执行/已存在记录时不报错，并把本 grant 依赖的字段修回合法值；
--   3) 保留既有 device-identity grant 与设备 scope（设备令牌链路不受影响）；
--   4) 新增车机用户最小 scope ivi.user.session（不含账号级敏感 scope）；
--   5) 应用回滚时保留本行（旧版本按 enabled/grant_types 判定，不会误签发）。

INSERT INTO `ciam_oauth_client` (
  `client_id`, `client_name`, `client_secret_hash`, `client_type`,
  `redirect_uris`, `grant_types`, `scopes`,
  `pkce_required`, `access_token_ttl`, `refresh_token_ttl`,
  `client_status`, `description`, `create_by`
) VALUES (
  'ivi-capp', 'IVI 车机', NULL, 'public',
  NULL,
  'urn:openiov:params:oauth:grant-type:device-identity,urn:openiov:params:oauth:grant-type:binding-ticket',
  'vehicle.activation vehicle.privacy.report ivi.user.session',
  0, 900, 0,
  1, 'IVI 车机客户端（设备令牌 + 绑定票据换用户令牌，SEC-CIAM-DSN-CR-006）', 'system'
) ON DUPLICATE KEY UPDATE
  `row_valid` = 1,
  `client_type` = 'public',
  `client_status` = 1,
  `grant_types` = VALUES(`grant_types`),
  `scopes` = VALUES(`scopes`),
  `modify_time` = CURRENT_TIMESTAMP;
