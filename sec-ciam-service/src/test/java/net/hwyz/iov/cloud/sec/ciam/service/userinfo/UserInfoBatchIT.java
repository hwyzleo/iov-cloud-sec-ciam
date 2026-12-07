package net.hwyz.iov.cloud.sec.ciam.service.userinfo;

import com.fasterxml.jackson.databind.ObjectMapper;
import net.hwyz.iov.cloud.framework.web.handler.GlobalExceptionHandler;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserBasicInfo;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.ServiceUserController;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountQueryAppService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 批量用户基础信息真实 MySQL 集成测试（SEC-CIAM-DSN-CR-011 §16.8 TC011-12～TC011-16）。
 * <p>
 * 覆盖：一次调用返回多条、含不存在 id 静默缺省、单条与批量逐字段一致、去重与空集合短路、
 * 批量路径 SQL 计数固定为 3（与批量规模无关）。基线 {@code ciam_cr011_it}（Flyway V1→V16）。
 */
@SpringBootTest(classes = UserInfoBatchItTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class UserInfoBatchIT extends UserInfoBatchItBase {

    private static final String ID_PREFIX = "cr011-";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AccountQueryAppService accountQueryAppService;

    @Autowired
    private ServiceUserController serviceUserController;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final List<String> createdUserIds = new ArrayList<>();

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(serviceUserController)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserInfoBatchItTestApplication.SqlCountInterceptor.reset();
    }

    @AfterEach
    void cleanUp() {
        String pattern = ID_PREFIX + "%-" + RUN_SUFFIX;
        jdbcTemplate.update("DELETE FROM ciam_user_tag WHERE user_id LIKE ?", pattern);
        jdbcTemplate.update("DELETE FROM ciam_user_profile WHERE user_id LIKE ?", pattern);
        jdbcTemplate.update("DELETE FROM ciam_user WHERE user_id LIKE ?", pattern);
        createdUserIds.clear();
    }

    // ---- 数据准备 ----

    private String createUser(String label, Integer status, String nickname, String avatarUrl) {
        String userId = ID_PREFIX + label + "-" + RUN_SUFFIX;
        jdbcTemplate.update(
                "INSERT INTO ciam_user (user_id, user_status, brand_code, row_valid) VALUES (?, ?, 'OPENIOV', 1)",
                userId, status);
        if (nickname != null || avatarUrl != null) {
            jdbcTemplate.update(
                    "INSERT INTO ciam_user_profile (profile_id, user_id, nickname, avatar_url, gender, row_valid) "
                            + "VALUES (?, ?, ?, ?, 0, 1)",
                    "p-" + userId, userId, nickname, avatarUrl);
        }
        createdUserIds.add(userId);
        return userId;
    }

    private void createTag(String userId, String tagCode, int tagStatus) {
        jdbcTemplate.update(
                "INSERT INTO ciam_user_tag (tag_id, user_id, tag_code, tag_name, tag_status, row_valid) "
                        + "VALUES (?, ?, ?, ?, ?, 1)",
                "t-" + userId + "-" + tagCode, userId, tagCode, tagCode, tagStatus);
    }

    private UserBasicInfo find(List<UserBasicInfo> infos, String userId) {
        return infos.stream().filter(i -> userId.equals(i.getUserId())).findFirst()
                .orElseThrow(() -> new AssertionError("结果缺少 userId=" + userId));
    }

    // ---- 用例 ----

    @Test
    @DisplayName("TC011-12 一次调用返回多条：字段与库一致且按入参去重后首次出现顺序")
    void batchReturnsMultipleRowsInInputOrder() {
        String u1 = createUser("a", 1, "昵称A", "https://cdn/a.png");
        String u2 = createUser("b", 1, "昵称B", "https://cdn/b.png");
        String u3 = createUser("c", 5, null, null);
        createTag(u1, "owner_verified", 1);
        createTag(u1, "real_name_verified", 0);
        createTag(u2, "real_name_verified", 1);

        List<UserBasicInfo> result = accountQueryAppService.getUserBasicInfos(List.of(u3, u1, u2));

        assertEquals(List.of(u3, u1, u2), result.stream().map(UserBasicInfo::getUserId).toList());

        UserBasicInfo first = find(result, u1);
        assertEquals(1, first.getUserStatus());
        assertEquals("昵称A", first.getNickname());
        assertEquals("https://cdn/a.png", first.getAvatarUrl());
        assertEquals(List.of("owner_verified"), first.getTags(), "tag_status=0 必须被排除");

        UserBasicInfo second = find(result, u2);
        assertEquals("昵称B", second.getNickname());
        assertEquals(List.of("real_name_verified"), second.getTags());

        UserBasicInfo noProfile = find(result, u3);
        assertEquals(5, noProfile.getUserStatus());
        assertNull(noProfile.getNickname());
        assertNull(noProfile.getAvatarUrl());
        assertTrue(noProfile.getTags().isEmpty());
    }

    @Test
    @DisplayName("TC011-13 含不存在 id：静默缺省且不抛异常")
    void batchOmitsMissingUser() {
        String u1 = createUser("d", 1, "昵称D", "https://cdn/d.png");
        String u2 = createUser("e", 1, "昵称E", "https://cdn/e.png");

        List<UserBasicInfo> result = accountQueryAppService.getUserBasicInfos(
                List.of(u1, "cr011-ghost-" + RUN_SUFFIX, u2));

        assertEquals(2, result.size());
        assertEquals(u1, result.get(0).getUserId());
        assertEquals(u2, result.get(1).getUserId());
    }

    @Test
    @DisplayName("TC011-14 与单条一致：同一 userId 经 /user/info 与 /user/infos 逐字段相等")
    void singleAndBatchAgreeOverHttp() throws Exception {
        String userId = createUser("f", 1, "昵称F", "https://cdn/f.png");
        createTag(userId, "owner_verified", 1);

        String singleJson = mockMvc.perform(get("/api/service/user/v1/user/info").param("userId", userId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String batchJson = mockMvc.perform(post("/api/service/user/v1/user/infos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userIds\":[\"" + userId + "\"]}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        @SuppressWarnings("unchecked")
        Map<String, Object> single = objectMapper.readValue(singleJson, Map.class);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> batch = objectMapper.readValue(batchJson, List.class);

        assertEquals(1, batch.size());
        assertEquals(single, batch.get(0));
        assertEquals("昵称F", single.get("nickname"));
        assertEquals("https://cdn/f.png", single.get("avatarUrl"));
        assertEquals(List.of("owner_verified"), single.get("tags"));
    }

    @Test
    @DisplayName("TC011-15 去重与空集合走真实 DB：重复入参只返回 1 条，空集合不进库")
    void dedupAndEmptyShortCircuitAgainstRealDb() {
        String userId = createUser("g", 1, "昵称G", "https://cdn/g.png");

        List<UserBasicInfo> deduped = accountQueryAppService.getUserBasicInfos(
                List.of(userId, " " + userId + " ", userId));
        assertEquals(1, deduped.size());
        assertEquals(userId, deduped.get(0).getUserId());

        UserInfoBatchItTestApplication.SqlCountInterceptor.reset();
        List<UserBasicInfo> empty = accountQueryAppService.getUserBasicInfos(List.of());
        assertTrue(empty.isEmpty());
        assertEquals(0, UserInfoBatchItTestApplication.SqlCountInterceptor.count(),
                "空集合必须短路，不产生任何 SQL");
    }

    @Test
    @DisplayName("TC011-16 SQL 计数：批量路径恰 3 条 SQL，与批量规模无关")
    void batchIssuesExactlyThreeSqlStatements() {
        List<String> small = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            small.add(createUser("s" + i, 1, "昵称S" + i, "https://cdn/s" + i + ".png"));
        }
        UserInfoBatchItTestApplication.SqlCountInterceptor.reset();
        assertEquals(3, accountQueryAppService.getUserBasicInfos(small).size());
        assertEquals(3, UserInfoBatchItTestApplication.SqlCountInterceptor.count(),
                "3 个 id 的批量路径应恰为 3 条 SQL（用户/资料/标签各 1）");

        List<String> large = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            large.add(createUser("l" + i, 1, "昵称L" + i, "https://cdn/l" + i + ".png"));
        }
        UserInfoBatchItTestApplication.SqlCountInterceptor.reset();
        assertEquals(50, accountQueryAppService.getUserBasicInfos(large).size());
        assertEquals(3, UserInfoBatchItTestApplication.SqlCountInterceptor.count(),
                "50 个 id 的批量路径仍应恰为 3 条 SQL（无 N+1）");
    }
}
