-- V17__alter_user_profile_add_nickname_unique.sql
-- 昵称全局唯一索引（SEC-CIAM-DSN-CR-012 §17.3）
--
-- 背景：
--   MPT 后台恢复账号新增/修改后需支持批量维护，ciam_user_profile.nickname 无唯一约束，
--   易产生重复昵称。应用层做第一道校验（新增/更新排除自身），DB 唯一索引作为并发兜底。
--
-- 约束：
--   1) 仅新增索引，不新增列/表，不修改已应用的 V1～V16（Flyway 历史不可变）；
--   2) nickname 可空，MySQL 唯一索引对 NULL 不参与冲突，多个无昵称账号不受影响；
--   3) 组合语义：row_valid=1 的活跃昵称全局唯一；软删除（row_valid=0）后昵称可复用
--      （MySQL 唯一索引对 (nickname, 0) 仍最多一条，属 SEC-CIAM-REQ-CR-012 R-012-02 已知边界；
--       本 CR 的删除为物理删除，昵称随之释放）；
--   4) 迁移前置：存量 row_valid=1 的 nickname 不得重复，重复则本迁移失败，
--      须人工核对/去重后再执行（不自动清理历史重复昵称）；
--   5) 应用回滚保留本索引与既有昵称事实，不常规 DROP INDEX。
ALTER TABLE `ciam_user_profile`
  ADD UNIQUE KEY `uk_nickname_valid` (`nickname`, `row_valid`);
