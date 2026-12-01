package net.hwyz.iov.cloud.sec.ciam.service.adapter.web;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import net.hwyz.iov.cloud.framework.common.constant.SecurityConstants;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.web.context.SecurityContextHolder;
import net.hwyz.iov.cloud.framework.web.handler.GlobalExceptionHandler;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mobile.MobileAccountController;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.*;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.JwtAuthenticationFilter;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DevicePushReportCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * APP 上报推送端点接口契约测试（SEC-CIAM-DSN-CR-008 D008-03 / AC008-01～03）。
 * <p>
 * 使用独立 MockMvc 装配：不启动 JWT 过滤器，MOBILE 会话校验由 SEC-CIAM-DSN-CR-003
 * 的过滤器测试覆盖；本测试只验证路由、请求体契约与会话上下文取值（不信任请求体 userId）。
 */
class MobileAccountDevicePushControllerTest {

    private static final String USER_ID = "U-008-CTRL";
    private static final String CLIENT_ID = "android-capp";

    private DevicePushAppService devicePushAppService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        devicePushAppService = mock(DevicePushAppService.class);
        MobileAccountController controller = new MobileAccountController(
                mock(UserProfileAppService.class),
                mock(AvatarUploadAppService.class),
                mock(AccountBindingAppService.class),
                mock(SessionAppService.class),
                mock(PasswordChangeAppService.class),
                mock(PasswordResetAppService.class),
                mock(AccountLifecycleAppService.class),
                mock(ConsentAppService.class),
                mock(OwnerCertificationAppService.class),
                devicePushAppService);

        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        objectMapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        SecurityContextHolder.set(SecurityConstants.USER_ID, USER_ID);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.getLocalMap().clear();
    }

    private MockHttpServletRequestBuilder pushRequest(String body) {
        return post("/api/mobile/account/v1/devices/push")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .requestAttr(JwtAuthenticationFilter.ATTR_CLIENT_ID, CLIENT_ID)
                .requestAttr(JwtAuthenticationFilter.ATTR_CLIENT_TYPE, "MOBILE");
    }

    @Test
    @DisplayName("上报成功返回统一信封，userId 取认证上下文而非请求体")
    void reportSuccess() throws Exception {
        mockMvc.perform(pushRequest("{\"deviceId\":\"DEV-1\",\"pushToken\":\"tkn-1234\","
                        + "\"channel\":\"JPUSH\",\"appId\":\"android-capp\",\"os\":\"Android 15\","
                        + "\"userId\":\"ATTACKER\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("000000"));

        ArgumentCaptor<DevicePushReportCommand> captor = ArgumentCaptor.forClass(DevicePushReportCommand.class);
        verify(devicePushAppService).reportEndpoint(captor.capture());
        DevicePushReportCommand command = captor.getValue();
        assertEquals(USER_ID, command.getUserId());
        assertEquals(CLIENT_ID, command.getAuthenticatedClientId());
        assertEquals("MOBILE", command.getAuthenticatedClientType());
        assertEquals("DEV-1", command.getDeviceId());
        assertEquals("tkn-1234", command.getPushToken());
        assertEquals("JPUSH", command.getChannel());
        assertEquals("android-capp", command.getAppId());
        assertEquals("Android 15", command.getOs());
    }

    @Test
    @DisplayName("显式空白 token 原样下传，由应用层按清除语义处理")
    void blankTokenPassedThrough() throws Exception {
        mockMvc.perform(pushRequest("{\"deviceId\":\"DEV-1\",\"pushToken\":\"  \","
                        + "\"channel\":\"JPUSH\",\"appId\":\"android-capp\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("000000"));

        ArgumentCaptor<DevicePushReportCommand> captor = ArgumentCaptor.forClass(DevicePushReportCommand.class);
        verify(devicePushAppService).reportEndpoint(captor.capture());
        assertEquals("  ", captor.getValue().getPushToken());
    }

    @Test
    @DisplayName("缺少认证上下文属性按未认证拒绝（701302）")
    void missingAuthContextRejected() throws Exception {
        mockMvc.perform(post("/api/mobile/account/v1/devices/push")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deviceId\":\"DEV-1\",\"pushToken\":\"t\",\"channel\":\"JPUSH\","
                                + "\"appId\":\"android-capp\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CiamErrorCode.UNAUTHORIZED.getCode()));

        verify(devicePushAppService, never()).reportEndpoint(any());
    }

    @Test
    @DisplayName("参数错误由应用层返回统一信封（701001）且不静默成功")
    void invalidParamEnvelope() throws Exception {
        doThrow(new BusinessException(CiamErrorCode.INVALID_PARAM, "pushToken 字段必须存在"))
                .when(devicePushAppService).reportEndpoint(any());

        mockMvc.perform(pushRequest("{\"deviceId\":\"DEV-1\",\"channel\":\"JPUSH\","
                        + "\"appId\":\"android-capp\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CiamErrorCode.INVALID_PARAM.getCode()));
    }
}
