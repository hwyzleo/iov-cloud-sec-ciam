-- V15__alter_ciam_device_add_last_seen_time.sql
-- 设备最近活跃事实（SEC-CIAM-DSN-CR-009 D009-01）
--
-- 背景：
--   ciam_device 只有 last_login_time（仅登录更新），无法区分“最后登录”与“最近一次持有效凭证交互”。
--   本迁移新增 last_seen_time，由登录成功、手机 Refresh Token 轮换成功、推送端点上报/清除成功
--   三个低频事件定向写入；普通业务请求与 SGW 本地验签不写 CIAM 数据库。
--
-- 约束：
--   1) 仅新增可空列，不修改已应用的 V1～V14（Flyway checksum 与升级链保持稳定）；
--   2) 使用 DATETIME(3) 存 UTC 墙钟并映射 Instant，遵循 SEC-CIAM-DSN-CR-002，
--      不使用 TIMESTAMP（避免会话时区依赖与 2038 限制）；
--   3) 历史行保持 NULL：最近活跃没有历史证据，不回填 last_login_time 或迁移时刻；
--   4) 不新增索引：本期只按 device_id 定向更新、按 user_id 查询，无按时间扫描需求；
--   5) 应用回滚保留本列与已记录事实，不得常规 DROP COLUMN 或把历史事实清零。
ALTER TABLE `ciam_device`
  ADD COLUMN `last_seen_time` DATETIME(3) DEFAULT NULL
  COMMENT '最近活跃时间：最近一次登录/刷新/推送上报成功时刻（UTC，SEC-CIAM-DSN-CR-009）'
  AFTER `last_login_time`;
