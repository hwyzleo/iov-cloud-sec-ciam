package net.hwyz.iov.cloud.sec.ciam.service.adapter.web;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import net.hwyz.iov.cloud.framework.common.bean.PageResult;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.web.handler.GlobalExceptionHandler;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserBasicInfo;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserSearchItem;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.ServiceUserController;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountQueryAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 服务接口 — 用户基础信息测试（SEC-CIAM-DSN-CR-011 §16.8 TC011-08/TC011-09）。
 * <p>
 * 覆盖：批量返回裸列表（无信封）、字段集恰为 5 个、请求体为 null 报 701001、
 * 既有单条接口路径与响应结构不变（回归）。
 */
class ServiceUserControllerTest {

    private AccountQueryAppService accountQueryAppService;
    private MockMvc mockMvc;
    private ServiceUserController controller;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        accountQueryAppService = mock(AccountQueryAppService.class);
        controller = new ServiceUserController(accountQueryAppService);

        objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        objectMapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private UserBasicInfo stubInfo() {
        return UserBasicInfo.builder()
                .userId("U-1")
                .userStatus(1)
                .nickname("昵称")
                .avatarUrl("https://cdn/avatar-1.png")
                .tags(List.of("owner_verified"))
                .build();
    }

    @Test
    @DisplayName("TC011-08 批量返回裸 List JSON（无 code/data 信封），字段集恰为 5 个")
    void batchReturnsRawList() throws Exception {
        when(accountQueryAppService.getUserBasicInfos(List.of("U-1", "U-2")))
                .thenReturn(List.of(stubInfo()));

        String content = mockMvc.perform(post("/api/service/user/v1/user/infos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userIds\":[\"U-1\",\"U-2\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$.code").doesNotExist())
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$[0].userId").value("U-1"))
                .andExpect(jsonPath("$[0].nickname").value("昵称"))
                .andExpect(jsonPath("$[0].avatarUrl").value("https://cdn/avatar-1.png"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        List<Map<String, Object>> body = objectMapper.readValue(content,
                objectMapper.getTypeFactory().constructCollectionType(List.class, Map.class));
        assertEquals(Set.of("userId", "userStatus", "nickname", "avatarUrl", "tags"), body.get(0).keySet());
        verify(accountQueryAppService).getUserBasicInfos(List.of("U-1", "U-2"));
    }

    @Test
    @DisplayName("TC011-08 空结果返回空数组而非 null")
    void batchEmptyResultReturnsEmptyArray() throws Exception {
        when(accountQueryAppService.getUserBasicInfos(any())).thenReturn(List.of());

        mockMvc.perform(post("/api/service/user/v1/user/infos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userIds\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("TC011-08 请求体为 null 属非法入参（701001），不进入应用层")
    void nullRequestBodyRejected() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> controller.getUserInfos(null));

        assertEquals(CiamErrorCode.INVALID_PARAM.getCode(), exception.getErrorCode().getCode());
        verifyNoInteractions(accountQueryAppService);
    }

    @Test
    @DisplayName("TC011-09 既有 GET /user/info 路径与响应结构不变（含增量 nickname/avatarUrl）")
    void singleQueryRegression() throws Exception {
        when(accountQueryAppService.getUserBasicInfo("U-1")).thenReturn(stubInfo());

        mockMvc.perform(get("/api/service/user/v1/user/info").param("userId", "U-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("U-1"))
                .andExpect(jsonPath("$.userStatus").value(1))
                .andExpect(jsonPath("$.nickname").value("昵称"))
                .andExpect(jsonPath("$.avatarUrl").value("https://cdn/avatar-1.png"))
                .andExpect(jsonPath("$.tags[0]").value("owner_verified"))
                .andExpect(jsonPath("$.code").doesNotExist());
    }

    @Test
    @DisplayName("TC011-09 单条未命中仍返回 USER_NOT_FOUND（错误语义不变）")
    void singleQueryNotFoundUnchanged() throws Exception {
        when(accountQueryAppService.getUserBasicInfo("ghost"))
                .thenThrow(new BusinessException(CiamErrorCode.USER_NOT_FOUND));

        mockMvc.perform(get("/api/service/user/v1/user/info").param("userId", "ghost"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(CiamErrorCode.USER_NOT_FOUND.getCode()));
    }

    @Test
    @DisplayName("TC013-06 GET /user/search 返回裸 PageResult，字段集为 items/total/page/size，条目字段恰为三个")
    void searchReturnsPagedResultWithMinimalFields() throws Exception {
        UserSearchItem item = UserSearchItem.builder()
                .userId("U-1")
                .nickname("张三")
                .avatarUrl("https://cdn/a.png")
                .build();
        when(accountQueryAppService.searchUsersByNickname("张", 1, 20))
                .thenReturn(new PageResult<>(List.of(item), 1, 1, 20));

        String content = mockMvc.perform(get("/api/service/user/v1/user/search")
                        .param("keyword", "张")
                        .param("page", "1")
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].userId").value("U-1"))
                .andExpect(jsonPath("$.items[0].nickname").value("张三"))
                .andExpect(jsonPath("$.items[0].avatarUrl").value("https://cdn/a.png"))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.code").doesNotExist())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        Map<String, Object> body = objectMapper.readValue(content,
                objectMapper.getTypeFactory().constructMapType(Map.class, String.class, Object.class));
        assertEquals(Set.of("items", "total", "page", "size"), body.keySet());

        @SuppressWarnings("unchecked")
        Map<String, Object> first = ((List<Map<String, Object>>) body.get("items")).get(0);
        assertEquals(Set.of("userId", "nickname", "avatarUrl"), first.keySet());
    }

    @Test
    @DisplayName("TC013-06 关键词缺失不抛 400，交由应用层返回 701001")
    void searchMissingKeywordDelegatesWithNull() throws Exception {
        when(accountQueryAppService.searchUsersByNickname(null, 1, 20))
                .thenThrow(new BusinessException(CiamErrorCode.INVALID_PARAM));

        mockMvc.perform(get("/api/service/user/v1/user/search"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(CiamErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("TC013-06 page/size 缺省为 1/20，全部委派给应用层")
    void searchUsesDefaultPaging() throws Exception {
        when(accountQueryAppService.searchUsersByNickname("张", 1, 20))
                .thenReturn(new PageResult<>(List.of(), 0, 1, 20));

        mockMvc.perform(get("/api/service/user/v1/user/search").param("keyword", "张"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }
}
