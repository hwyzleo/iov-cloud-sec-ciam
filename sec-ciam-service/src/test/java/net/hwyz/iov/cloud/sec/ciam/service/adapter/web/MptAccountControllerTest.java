package net.hwyz.iov.cloud.sec.ciam.service.adapter.web;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.security.annotation.RequiresPermissions;
import net.hwyz.iov.cloud.framework.web.context.SecurityContextHolder;
import net.hwyz.iov.cloud.framework.web.handler.GlobalExceptionHandler;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mobile.vo.AvatarUploadRequest;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.MptAccountController;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo.CreateAccountRequest;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo.DeleteAccountRequest;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo.UpdateAccountRequest;
import net.hwyz.iov.cloud.sec.ciam.service.application.assembler.UserSearchAssembler;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.AvatarResultDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.AvatarUploadDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountBindingAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountLifecycleAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountQueryAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AdminAccountAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AvatarUploadAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.StatisticsAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MPT 账号写入与头像上传接口契约测试（SEC-CIAM-DSN-CR-012 §17.9 TC012-08～TC012-11）。
 *
 * <p>权限点以注解断言锁定（与 MPT 既有口径一致）：服务端授权是最终边界，前端隐藏不能替代；
 * 权限点入库属 EDD-MPT 跨项目事项。
 */
class MptAccountControllerTest {

    private static final String ADMIN_NAME = "admin-01";
    private static final String CREATE_PERMISSION = "user:account:create";
    private static final String UPDATE_PERMISSION = "user:account:update";
    private static final String DELETE_PERMISSION = "user:account:delete";
    private static final String AVATAR_PERMISSION = "user:account:avatar:upload";

    private AccountQueryAppService adminQueryAppService;
    private AdminAccountAppService adminAccountAppService;
    private AvatarUploadAppService avatarUploadAppService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        adminQueryAppService = mock(AccountQueryAppService.class);
        adminAccountAppService = mock(AdminAccountAppService.class);
        avatarUploadAppService = mock(AvatarUploadAppService.class);

        MptAccountController controller = new MptAccountController(
                adminQueryAppService,
                mock(AccountLifecycleAppService.class),
                mock(AccountBindingAppService.class),
                mock(StatisticsAppService.class),
                adminAccountAppService,
                avatarUploadAppService,
                new UserSearchAssembler());

        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        objectMapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        SecurityContextHolder.setUserName(ADMIN_NAME);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.getLocalMap().clear();
    }

    // ---- TC012-08/09：写接口恢复与权限点 ----

    @Test
    @DisplayName("TC012-08 POST /accounts 恢复：返回 userId，请求体字段齐全并透传操作者")
    void createAccountRestored() throws Exception {
        when(adminAccountAppService.createAccount(eq("mobile"), eq("13800000000"), eq("Pwd@12345"),
                eq("张三"), eq(1), eq("mobile"), eq(true), eq("备注"), eq(ADMIN_NAME)))
                .thenReturn("U-012");

        mockMvc.perform(post("/api/mpt/account/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identityType\":\"mobile\",\"mobile\":\"13800000000\","
                                + "\"password\":\"Pwd@12345\",\"nickname\":\"张三\",\"gender\":1,"
                                + "\"registerSource\":\"mobile\",\"enabled\":true,\"remark\":\"备注\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("000000"))
                .andExpect(jsonPath("$.data").value("U-012"));

        verify(adminAccountAppService).createAccount("mobile", "13800000000", "Pwd@12345",
                "张三", 1, "mobile", true, "备注", ADMIN_NAME);
    }

    @Test
    @DisplayName("TC012-09 POST/PUT/DELETE /accounts 权限点齐全且互不复用")
    void writePermissionsDeclared() throws Exception {
        Method create = MptAccountController.class.getDeclaredMethod("createAccount", CreateAccountRequest.class);
        assertEquals(List.of(CREATE_PERMISSION), List.of(permissionOf(create).value()));
        assertTrue(List.of(create.getAnnotation(PostMapping.class).value()).contains("/accounts"));

        Method update = MptAccountController.class.getDeclaredMethod("updateAccount", UpdateAccountRequest.class);
        assertEquals(List.of(UPDATE_PERMISSION), List.of(permissionOf(update).value()));
        assertTrue(List.of(update.getAnnotation(PutMapping.class).value()).contains("/accounts"));

        Method delete = MptAccountController.class.getDeclaredMethod("deleteAccount", DeleteAccountRequest.class);
        assertEquals(List.of(DELETE_PERMISSION), List.of(permissionOf(delete).value()));
        assertTrue(List.of(delete.getAnnotation(DeleteMapping.class).value()).contains("/accounts"));
    }

    @Test
    @DisplayName("TC012-09 PUT /accounts 恢复：修改委派应用服务，邮箱账号取 email")
    void updateAccountRestored() throws Exception {
        mockMvc.perform(put("/api/mpt/account/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"U-012\",\"identityType\":\"email\","
                                + "\"email\":\"a@b.com\",\"nickname\":\"李四\",\"gender\":2,\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("000000"));

        verify(adminAccountAppService).updateAccount("U-012", "email", "a@b.com",
                "李四", 2, false, null, ADMIN_NAME);
    }

    @Test
    @DisplayName("TC012-09 DELETE /accounts 恢复：批量物理删除委派应用服务")
    void deleteAccountRestored() throws Exception {
        mockMvc.perform(delete("/api/mpt/account/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":[\"U-012\",\"U-013\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("000000"));

        verify(adminAccountAppService).deleteAccounts(List.of("U-012", "U-013"), ADMIN_NAME);
    }

    // ---- TC012-10/11：头像上传端点 ----

    @Test
    @DisplayName("TC012-10 POST /accounts/{userId}/avatar/upload：路径/权限点/委派正确")
    void requestAvatarUploadRestored() throws Exception {
        when(avatarUploadAppService.requestUpload("U-012", "photo.png", "image/png", 204_800L))
                .thenReturn(AvatarUploadDto.builder()
                        .uploadId("obj-1")
                        .uploadUrl("https://cos.example.com/presigned")
                        .httpMethod("PUT")
                        .contentType("image/png")
                        .expiresAt(1_762_900_000_000L)
                        .build());

        mockMvc.perform(post("/api/mpt/account/v1/accounts/U-012/avatar/upload")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalFilename\":\"photo.png\",\"contentType\":\"image/png\","
                                + "\"size\":204800}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("000000"))
                .andExpect(jsonPath("$.data.uploadId").value("obj-1"))
                .andExpect(jsonPath("$.data.uploadUrl").value("https://cos.example.com/presigned"));

        InOrder order = inOrder(adminAccountAppService, avatarUploadAppService);
        order.verify(adminAccountAppService).requireUserExists("U-012");
        order.verify(avatarUploadAppService).requestUpload("U-012", "photo.png", "image/png", 204_800L);

        Method method = MptAccountController.class.getDeclaredMethod("requestAvatarUpload",
                String.class, AvatarUploadRequest.class);
        assertEquals(List.of(AVATAR_PERMISSION), List.of(permissionOf(method).value()));
        assertTrue(List.of(method.getAnnotation(PostMapping.class).value())
                .contains("/accounts/{userId}/avatar/upload"));
    }

    @Test
    @DisplayName("TC012-10 POST /accounts/{userId}/avatar/{uploadId}/complete：写回头像并复用 CR-004 VO")
    void completeAvatarUploadRestored() throws Exception {
        when(avatarUploadAppService.completeUpload("U-012", "obj-1"))
                .thenReturn(AvatarResultDto.builder()
                        .avatarUrl("https://bucket.cos.example.com/images/sec-ciam/obj-1.png")
                        .objectId("obj-1")
                        .contentType("image/png")
                        .size(204_800L)
                        .build());

        mockMvc.perform(post("/api/mpt/account/v1/accounts/U-012/avatar/obj-1/complete"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("000000"))
                .andExpect(jsonPath("$.data.avatarUrl")
                        .value("https://bucket.cos.example.com/images/sec-ciam/obj-1.png"))
                .andExpect(jsonPath("$.data.objectId").value("obj-1"));

        InOrder order = inOrder(adminAccountAppService, avatarUploadAppService);
        order.verify(adminAccountAppService).requireUserExists("U-012");
        order.verify(avatarUploadAppService).completeUpload("U-012", "obj-1");

        Method method = MptAccountController.class.getDeclaredMethod("completeAvatarUpload",
                String.class, String.class);
        assertEquals(List.of(AVATAR_PERMISSION), List.of(permissionOf(method).value()));
        assertTrue(List.of(method.getAnnotation(PostMapping.class).value())
                .contains("/accounts/{userId}/avatar/{uploadId}/complete"));
    }

    @Test
    @DisplayName("TC012-10 目标 userId 不存在 → 701101，且不调用头像应用服务")
    void avatarUploadRejectsMissingTargetUser() throws Exception {
        doThrow(new BusinessException(CiamErrorCode.USER_NOT_FOUND))
                .when(adminAccountAppService).requireUserExists("U-MISSING");

        mockMvc.perform(post("/api/mpt/account/v1/accounts/U-MISSING/avatar/upload")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalFilename\":\"photo.png\",\"contentType\":\"image/png\","
                                + "\"size\":204800}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("701101"));

        verify(avatarUploadAppService, never()).requestUpload(anyString(), anyString(), anyString(), anyLong());
    }

    @Test
    @DisplayName("TC012-11 无 user:account:avatar:upload 权限的调用在注解层被拒绝（不得复用写/查询权限）")
    void avatarPermissionIsIndependent() throws Exception {
        Method request = MptAccountController.class.getDeclaredMethod("requestAvatarUpload",
                String.class, AvatarUploadRequest.class);
        Method complete = MptAccountController.class.getDeclaredMethod("completeAvatarUpload",
                String.class, String.class);

        for (Method method : List.of(request, complete)) {
            RequiresPermissions permission = permissionOf(method);
            assertEquals(List.of(AVATAR_PERMISSION), List.of(permission.value()),
                    method.getName() + " 权限点不匹配");
            assertFalse(List.of(permission.value()).contains(CREATE_PERMISSION));
        }
    }

    private static RequiresPermissions permissionOf(Method method) {
        RequiresPermissions permission = method.getAnnotation(RequiresPermissions.class);
        assertNotNull(permission, method.getName() + " 缺少权限点（服务端授权是最终边界）");
        return permission;
    }
}
