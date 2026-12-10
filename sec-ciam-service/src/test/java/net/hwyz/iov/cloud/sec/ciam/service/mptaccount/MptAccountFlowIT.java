package net.hwyz.iov.cloud.sec.ciam.service.mptaccount;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.AvatarResultDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.AvatarUploadDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.UserSearchDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.query.UserQuery;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountQueryAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AdminAccountAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AvatarUploadAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.UserProfile;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserProfileRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MPT 账号写入、昵称唯一与头像上传真实 MySQL 集成测试（SEC-CIAM-DSN-CR-012 §17.9 TC012-13～TC012-15）。
 *
 * <p>基线 {@code ciam_cr012_it}（Flyway V1→V17）。覆盖：V17 唯一索引迁移结果与并发兜底拒绝、
 * 新增→详情→改昵称→头像申请/完成闭环（含列表/详情 avatarUrl）、软删除与物理删除后昵称可复用。
 */
@SpringBootTest(classes = MptAccountItTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class MptAccountFlowIT extends MptAccountItBase {

    private static final String ID_PREFIX = "cr012-";
    private static final String ADMIN_ID = "admin-it";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AdminAccountAppService adminAccountAppService;

    @Autowired
    private AccountQueryAppService accountQueryAppService;

    @Autowired
    private AvatarUploadAppService avatarUploadAppService;

    @Autowired
    private UserProfileRepository userProfileRepository;

    /** 应用服务生成的 userId 为随机值，需单独回收避免残留数据污染唯一索引 */
    private final List<String> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        String pattern = ID_PREFIX + "%";
        jdbcTemplate.update("DELETE FROM ciam_user_identity WHERE user_id LIKE ?", pattern);
        jdbcTemplate.update("DELETE FROM ciam_user_profile WHERE user_id LIKE ?", pattern);
        jdbcTemplate.update("DELETE FROM ciam_user_credential WHERE user_id LIKE ?", pattern);
        jdbcTemplate.update("DELETE FROM ciam_user WHERE user_id LIKE ?", pattern);
        for (String userId : createdUserIds) {
            jdbcTemplate.update("DELETE FROM ciam_user_identity WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM ciam_user_profile WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM ciam_user_credential WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM ciam_user WHERE user_id = ?", userId);
        }
        createdUserIds.clear();
    }

    private String createAccount(String mobile, String nickname) {
        String createdUserId = adminAccountAppService.createAccount("mobile", mobile, "Pwd@12345",
                nickname, 1, null, true, "集成测试", ADMIN_ID);
        createdUserIds.add(createdUserId);
        return createdUserId;
    }

    private String userId(String label) {
        return ID_PREFIX + label + "-" + RUN_SUFFIX;
    }

    private void insertProfile(String userId, String nickname, int rowValid) {
        jdbcTemplate.update("INSERT INTO ciam_user_profile (profile_id, user_id, nickname, gender, row_valid) "
                + "VALUES (?, ?, ?, 0, ?)", "p-" + userId, userId, nickname, rowValid);
    }

    // ---- TC012-13：V17 迁移与 DB 兜底 ----

    @Test
    @DisplayName("TC012-13 V17 迁移成功：uk_nickname_valid(nickname, row_valid) 存在且唯一")
    void v17MigrationApplied() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT non_unique, seq_in_index, column_name FROM information_schema.statistics "
                        + "WHERE table_schema = DATABASE() AND table_name = 'ciam_user_profile' "
                        + "AND index_name = 'uk_nickname_valid' ORDER BY seq_in_index");

        assertEquals(2, rows.size(), "uk_nickname_valid 应为两列组合索引");
        assertEquals(0, ((Number) rows.get(0).get("non_unique")).intValue(), "必须为唯一索引");
        assertEquals("nickname", rows.get(0).get("column_name"));
        assertEquals("row_valid", rows.get(1).get("column_name"));

        Integer success = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = '17'", Integer.class);
        assertEquals(1, success, "V17 迁移未成功落地");
    }

    @Test
    @DisplayName("TC012-13 重复昵称写入由唯一索引兜底拒绝")
    void duplicateNicknameRejectedByIndex() {
        String nickname = "重名-" + RUN_SUFFIX;
        insertProfile(userId("dup-a"), nickname, 1);

        assertThrows(DataIntegrityViolationException.class,
                () -> insertProfile(userId("dup-b"), nickname, 1),
                "并发/绕过应用层的重复昵称必须由 DB 唯一索引拒绝");
    }

    // ---- TC012-14：新增→详情→改昵称→头像闭环 ----

    @Test
    @DisplayName("TC012-14 新增→查详情（含 avatarUrl）→改昵称→头像申请/完成闭环")
    void createDetailUpdateAndAvatarFlow() {
        String mobile = "138" + RUN_SUFFIX;
        String nickname = "闭环昵称-" + RUN_SUFFIX;

        String createdUserId = createAccount(mobile, nickname);
        assertNotNull(createdUserId);

        AccountQueryAppService.UserDetail created = accountQueryAppService.queryUser(createdUserId);
        assertEquals(nickname, created.nickname());
        assertNull(created.avatarUrl(), "新增账号尚无头像");
        assertEquals(mobile, created.identityValue());
        assertEquals(createdUserId, userProfileRepository.findByNickname(nickname)
                .map(UserProfile::getUserId).orElse(null));

        String updatedNickname = "改后昵称-" + RUN_SUFFIX;
        adminAccountAppService.updateAccount(createdUserId, null, null, updatedNickname, 2,
                null, null, ADMIN_ID);

        AccountQueryAppService.UserDetail updated = accountQueryAppService.queryUser(createdUserId);
        assertEquals(updatedNickname, updated.nickname());
        assertEquals(2, updated.gender());
        assertTrue(userProfileRepository.findByNickname(nickname).isEmpty(), "旧昵称应释放");
        assertEquals(createdUserId, userProfileRepository.findByNickname(updatedNickname)
                .map(UserProfile::getUserId).orElse(null));

        AvatarUploadDto upload = avatarUploadAppService.requestUpload(createdUserId,
                "photo.png", "image/png", 204_800L);
        AvatarResultDto result = avatarUploadAppService.completeUpload(createdUserId, upload.getUploadId());
        assertEquals(result.getAvatarUrl(), accountQueryAppService.queryUser(createdUserId).avatarUrl());

        List<UserSearchDto> listed = accountQueryAppService.queryUserList(
                UserQuery.builder().userId(createdUserId).build());
        assertEquals(1, listed.size());
        assertEquals(updatedNickname, listed.get(0).getNickname());
        assertEquals(result.getAvatarUrl(), listed.get(0).getAvatarUrl(), "列表需补齐 avatarUrl");
    }

    @Test
    @DisplayName("缺陷修复：MPT 传大写 MOBILE 归一入库，列表/详情不再抛未知标识类型")
    void createWithUppercaseIdentityTypeIsNormalized() {
        String nickname = "大写类型-" + RUN_SUFFIX;
        String createdUserId = adminAccountAppService.createAccount("MOBILE", "136" + RUN_SUFFIX,
                "Pwd@12345", nickname, 1, null, true, null, ADMIN_ID);
        createdUserIds.add(createdUserId);

        assertEquals("mobile", accountQueryAppService.queryUser(createdUserId).identityType());
        List<UserSearchDto> listed = accountQueryAppService.queryUserList(
                UserQuery.builder().userId(createdUserId).build());
        assertEquals(1, listed.size());
        assertEquals("mobile", listed.get(0).getIdentityType());
    }

    @Test
    @DisplayName("TC012-14 头像上传目标账号不存在 → 701101")
    void avatarUploadRequiresExistingAccount() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> adminAccountAppService.requireUserExists(userId("missing")));
        assertEquals(CiamErrorCode.USER_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    @DisplayName("TC012-14 新增时昵称被其他账号占用 → 701344，且账号不落库")
    void createWithOccupiedNicknameRejected() {
        String nickname = "占用昵称-" + RUN_SUFFIX;
        insertProfile(userId("occupied"), nickname, 1);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> adminAccountAppService.createAccount("mobile", "139" + RUN_SUFFIX, "Pwd@12345",
                        nickname, 1, null, true, null, ADMIN_ID));
        assertEquals(CiamErrorCode.NICKNAME_DUPLICATED, ex.getErrorCode());

        Integer users = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_user WHERE user_id LIKE ?",
                Integer.class, ID_PREFIX + "occupied-%");
        assertEquals(0, users, "被占用昵称的新增账号不得落库");
    }

    // ---- TC012-15：软删除/物理删除后昵称可复用 ----

    @Test
    @DisplayName("TC012-15 软删除（row_valid=0）后昵称可复用，且 findByNickname 忽略软删除行")
    void nicknameReusableAfterSoftDelete() {
        String nickname = "软删昵称-" + RUN_SUFFIX;
        String softDeleted = userId("soft-a");
        insertProfile(softDeleted, nickname, 1);
        jdbcTemplate.update("UPDATE ciam_user_profile SET row_valid = 0 WHERE user_id = ?", softDeleted);

        Optional<UserProfile> afterSoftDelete = userProfileRepository.findByNickname(nickname);
        assertTrue(afterSoftDelete.isEmpty(), "findByNickname 必须忽略 row_valid=0 的历史行");

        String reused = userId("soft-b");
        insertProfile(reused, nickname, 1);
        assertEquals(reused, userProfileRepository.findByNickname(nickname)
                .map(UserProfile::getUserId).orElse(null));
    }

    @Test
    @DisplayName("TC012-15 物理删除后昵称可复用")
    void nicknameReusableAfterPhysicalDelete() {
        String nickname = "物理删昵称-" + RUN_SUFFIX;
        String first = userId("hard-a");
        insertProfile(first, nickname, 1);

        jdbcTemplate.update("DELETE FROM ciam_user_profile WHERE user_id = ?", first);

        String second = createAccount("137" + RUN_SUFFIX, nickname);
        assertEquals(second, userProfileRepository.findByNickname(nickname)
                .map(UserProfile::getUserId).orElse(null));
    }
}
