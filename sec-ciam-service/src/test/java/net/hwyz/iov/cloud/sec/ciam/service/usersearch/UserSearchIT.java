package net.hwyz.iov.cloud.sec.ciam.service.usersearch;

import net.hwyz.iov.cloud.framework.common.bean.PageResult;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserSearchItem;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountQueryAppService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.UserStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 按昵称检索真实 MySQL 集成测试（SEC-CIAM-DSN-CR-013 §18.8 TC013-09～TC013-12）。
 * <p>
 * 覆盖：前后缀/中缀模糊匹配与 total 准确、物理分页不重不漏且排序稳定（{@code id DESC}）、
 * 仅返回 {@code ACTIVE} 用户（排除 PENDING/LOCKED/DISABLED/DEACTIVATING/DEACTIVATED）、
 * SQL 真实带 {@code LIMIT}（非全量拉取后内存分页）。基线 {@code ciam_cr013_it}（Flyway V1→V17）。
 */
@SpringBootTest(classes = UserSearchItTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class UserSearchIT extends UserSearchItBase {

    private static final String ID_PREFIX = "cr013-";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AccountQueryAppService accountQueryAppService;

    private final List<String> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        UserSearchItTestApplication.SqlCaptureInterceptor.reset();
    }

    @AfterEach
    void cleanUp() {
        String pattern = ID_PREFIX + "%-" + RUN_SUFFIX;
        jdbcTemplate.update("DELETE FROM ciam_user_profile WHERE user_id LIKE ?", pattern);
        jdbcTemplate.update("DELETE FROM ciam_user WHERE user_id LIKE ?", pattern);
        createdUserIds.clear();
    }

    // ---- 数据准备 ----

    private String createUser(String label, int status, String nickname) {
        String userId = ID_PREFIX + label + "-" + RUN_SUFFIX;
        jdbcTemplate.update(
                "INSERT INTO ciam_user (user_id, user_status, brand_code, row_valid) VALUES (?, ?, 'OPENIOV', 1)",
                userId, status);
        jdbcTemplate.update(
                "INSERT INTO ciam_user_profile (profile_id, user_id, nickname, avatar_url, gender, row_valid) "
                        + "VALUES (?, ?, ?, ?, 0, 1)",
                "p-" + userId, userId, nickname, "https://cdn/" + label + ".png");
        createdUserIds.add(userId);
        return userId;
    }

    private static List<String> userIds(PageResult<UserSearchItem> page) {
        return page.getItems().stream().map(UserSearchItem::getUserId).toList();
    }

    // ---- 用例 ----

    @Test
    @DisplayName("TC013-09 模糊匹配：关键词出现在前缀/中缀/后缀均命中，无关昵称不命中，total 准确")
    void fuzzyMatchCoversPrefixInfixSuffix() {
        String keyword = "K" + RUN_SUFFIX;
        String suffixOnly = createUser("prefix", UserStatus.ACTIVE.getCode(), keyword + "-前缀");
        String infix = createUser("infix", UserStatus.ACTIVE.getCode(), "前缀" + keyword + "后缀");
        String prefixOnly = createUser("suffix", UserStatus.ACTIVE.getCode(), "后缀" + keyword);
        String noMatch = createUser("none", UserStatus.ACTIVE.getCode(), "无关-" + RUN_SUFFIX);

        PageResult<UserSearchItem> page = accountQueryAppService.searchUsersByNickname(keyword, 1, 20);

        assertEquals(3, page.getTotal(), "total 应为符合条件总数，不含无关昵称");
        assertEquals(List.of(prefixOnly, infix, suffixOnly), userIds(page), "排序应为 u.id DESC（后插入在前）");
        assertFalse(userIds(page).contains(noMatch));

        UserSearchItem first = page.getItems().get(0);
        assertEquals(prefixOnly, first.getUserId());
        assertEquals("后缀" + keyword, first.getNickname());
        assertEquals("https://cdn/suffix.png", first.getAvatarUrl());
    }

    @Test
    @DisplayName("TC013-10 物理分页：页间不重不漏、total 一致、按 id DESC 稳定排序")
    void physicalPaginationIsStableAndComplete() {
        String keyword = "P" + RUN_SUFFIX;
        List<String> created = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            created.add(createUser("p" + i, UserStatus.ACTIVE.getCode(), keyword + "-" + i));
        }
        List<String> expectedDesc = new ArrayList<>(created);
        Collections.reverse(expectedDesc);

        PageResult<UserSearchItem> firstPage = accountQueryAppService.searchUsersByNickname(keyword, 1, 2);
        PageResult<UserSearchItem> secondPage = accountQueryAppService.searchUsersByNickname(keyword, 2, 2);
        PageResult<UserSearchItem> thirdPage = accountQueryAppService.searchUsersByNickname(keyword, 3, 2);

        assertEquals(5, firstPage.getTotal());
        assertEquals(5, secondPage.getTotal());
        assertEquals(5, thirdPage.getTotal());
        assertEquals(1, firstPage.getPage());
        assertEquals(2, firstPage.getSize());

        assertEquals(expectedDesc.subList(0, 2), userIds(firstPage));
        assertEquals(expectedDesc.subList(2, 4), userIds(secondPage));
        assertEquals(expectedDesc.subList(4, 5), userIds(thirdPage));

        Set<String> seen = new LinkedHashSet<>();
        for (PageResult<UserSearchItem> page : List.of(firstPage, secondPage, thirdPage)) {
            for (String userId : userIds(page)) {
                assertTrue(seen.add(userId), "分页结果不得重复: " + userId);
            }
        }
        assertEquals(expectedDesc, new ArrayList<>(seen), "三页合并后应与 id DESC 全序一致（无重复/无遗漏）");
    }

    @Test
    @DisplayName("TC013-11 过滤：仅返回 ACTIVE，PENDING/LOCKED/DISABLED/DEACTIVATING/DEACTIVATED 均被排除")
    void onlyActiveUsersReturned() {
        String keyword = "F" + RUN_SUFFIX;
        String active = createUser("active", UserStatus.ACTIVE.getCode(), keyword + "-active");
        createUser("pending", UserStatus.PENDING.getCode(), keyword + "-pending");
        createUser("locked", UserStatus.LOCKED.getCode(), keyword + "-locked");
        createUser("disabled", UserStatus.DISABLED.getCode(), keyword + "-disabled");
        createUser("deactivating", UserStatus.DEACTIVATING.getCode(), keyword + "-deactivating");
        createUser("deactivated", UserStatus.DEACTIVATED.getCode(), keyword + "-deactivated");

        PageResult<UserSearchItem> page = accountQueryAppService.searchUsersByNickname(keyword, 1, 50);

        assertEquals(1, page.getTotal());
        assertEquals(List.of(active), userIds(page));
    }

    @Test
    @DisplayName("TC013-12 SQL 断言：真实执行 count + 带 LIMIT 的数据语句（物理分页，非全量拉取）")
    void sqlIsPhysicallyPaginated() {
        String keyword = "L" + RUN_SUFFIX;
        for (int i = 1; i <= 3; i++) {
            createUser("l" + i, UserStatus.ACTIVE.getCode(), keyword + "-" + i);
        }

        UserSearchItTestApplication.SqlCaptureInterceptor.reset();
        PageResult<UserSearchItem> page = accountQueryAppService.searchUsersByNickname(keyword, 1, 2);

        List<String> sqls = UserSearchItTestApplication.SqlCaptureInterceptor.sqls();
        assertFalse(sqls.isEmpty(), "应至少执行 count 与数据两条语句");

        List<String> limitedSqls = sqls.stream()
                .filter(sql -> sql.toLowerCase(Locale.ROOT).contains("nickname like"))
                .filter(sql -> sql.toUpperCase(Locale.ROOT).contains("LIMIT"))
                .toList();
        assertFalse(limitedSqls.isEmpty(), "未捕获到带 LIMIT 的按昵称检索数据语句，实际: " + sqls);
        String dataSql = limitedSqls.get(0);
        assertTrue(dataSql.toUpperCase(Locale.ROOT).contains("USER_STATUS = 1"),
                "数据语句必须带 user_status=ACTIVE 过滤，实际: " + dataSql);
        assertTrue(dataSql.toUpperCase(Locale.ROOT).contains("ORDER BY"),
                "数据语句必须保留稳定排序，实际: " + dataSql);

        boolean hasCount = sqls.stream()
                .filter(sql -> !sql.equals(dataSql))
                .anyMatch(sql -> sql.toLowerCase(Locale.ROOT).contains("count("));
        assertTrue(hasCount, "应存在分页 count 语句，实际: " + sqls);

        assertTrue(sqls.stream().noneMatch(Objects::isNull), "捕获的 SQL 不应为 null");
        assertEquals(3, page.getTotal());
        assertEquals(2, page.getItems().size(), "页大小 2 必须真实生效");
    }
}
