-- V12__alter_refresh_token_add_device_binding.sql
-- SEC-CIAM-DSN-CR-006 §3 D006-08：车机（binding-ticket）用户令牌的设备维度绑定列
--
-- 背景：
--   车机持 IVI 设备令牌 + TSP 一次性票据换取用户令牌后，refresh_token 必须与
--   {accountId, device_session_id, vehicle_id, client_id} 强绑定，以支持设备维度的
--   旋转、复用检测与撤销联动（D006-03/D006-05）。
--
-- 约束：
--   1) 不修改已应用的 V1～V11（Flyway 历史不可变）；
--   2) 存量行新列为 NULL，语义不变（按“未绑定设备的历史令牌”处理），不回填；
--   3) 不修改既有唯一键与令牌状态机；
--   4) ciam_refresh_token 增 3 列 + 1 复合索引 idx_device_vehicle；
--   5) ciam_session 增 device_session_id / binding_relation_id 两列 + 1 索引，
--      承载车机用户会话与设备会话、绑定关系的关联快照（实现修订，见 CR-006 结果记录）；
--      手机链路不写这两列，存量行保持 NULL；
--   6) 应用回滚时保留新增列（旧版本忽略未知列），不在常规回滚中 DROP COLUMN。

ALTER TABLE `ciam_refresh_token`
    ADD COLUMN `device_session_id` VARCHAR(64) DEFAULT NULL
        COMMENT '关联 IVI 设备会话（ciam_device_session.session_id）' AFTER `client_id`,
    ADD COLUMN `vehicle_id` VARCHAR(32) DEFAULT NULL
        COMMENT '车辆 VIN（票据与设备令牌一致性校验后冻结）' AFTER `device_session_id`,
    ADD COLUMN `client_type` VARCHAR(32) DEFAULT NULL
        COMMENT '客户端类型：车机为 IVI；历史行为 NULL' AFTER `vehicle_id`,
    ADD KEY `idx_device_vehicle` (`device_session_id`, `vehicle_id`, `token_status`);

ALTER TABLE `ciam_session`
    ADD COLUMN `device_session_id` VARCHAR(64) DEFAULT NULL
        COMMENT '关联 IVI 设备会话（SEC-CIAM-DSN-CR-006），手机链路为 NULL' AFTER `client_id`,
    ADD COLUMN `binding_relation_id` VARCHAR(64) DEFAULT NULL
        COMMENT '车辆绑定关系标识（票据事实，SEC-CIAM-DSN-CR-006），手机链路为 NULL'
        AFTER `device_session_id`,
    ADD KEY `idx_device_session_id` (`device_session_id`);
