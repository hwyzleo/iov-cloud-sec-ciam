package net.hwyz.iov.cloud.sec.ciam.service.common.audit;

import lombok.Getter;

/**
 * 审计事件类型枚举。
 * <p>
 * 覆盖注册、登录、验证码、绑定、合并、锁定、注销、同意撤回等关键行为，
 * 与 design.md 模块 12 审计日志范围对齐。
 */
@Getter
public enum AuditEventType {

    // ---- 注册与登录 ----
    REGISTER_SUCCESS("REGISTER", "注册成功"),
    REGISTER_FAIL("REGISTER", "注册失败"),
    LOGIN_SUCCESS("LOGIN", "登录成功"),
    LOGIN_FAIL("LOGIN", "登录失败"),
    LOGOUT("LOGOUT", "退出登录"),

    // ---- 验证码 ----
    VERIFICATION_CODE_SEND("VERIFICATION_CODE", "验证码发送"),
    VERIFICATION_CODE_VERIFY("VERIFICATION_CODE", "验证码校验"),

    // ---- 密码 ----
    PASSWORD_RESET("PASSWORD", "密码找回"),
    PASSWORD_CHANGE("PASSWORD", "密码修改"),

    // ---- MFA ----
    MFA_TRIGGER("MFA", "MFA触发"),
    MFA_VERIFY("MFA", "MFA校验"),

    // ---- 绑定与解绑 ----
    BIND("BIND", "绑定"),
    UNBIND("UNBIND", "解绑"),

    // ---- 合并 ----
    MERGE_APPLY("MERGE", "合并申请"),
    MERGE_REVIEW("MERGE", "合并审核"),
    MERGE_COMPLETE("MERGE", "合并完成"),

    // ---- 账号状态 ----
    ACCOUNT_LOCK("ACCOUNT", "账号锁定"),
    ACCOUNT_UNLOCK("ACCOUNT", "账号解锁"),
    ACCOUNT_DISABLE("ACCOUNT", "账号禁用"),
    ACCOUNT_ENABLE("ACCOUNT", "账号启用"),

    // ---- 注销 ----
    DEACTIVATION_APPLY("DEACTIVATION", "注销申请"),
    DEACTIVATION_REVIEW("DEACTIVATION", "注销审核"),
    DEACTIVATION_COMPLETE("DEACTIVATION", "注销完成"),

    // ---- 同意与合规 ----
    CONSENT_GRANT("CONSENT", "同意授予"),
    CONSENT_WITHDRAW("CONSENT", "同意撤回"),
    DATA_EXPORT_REQUEST("CONSENT", "数据导出请求"),
    DATA_DELETION_REQUEST("CONSENT", "数据删除请求"),

    // ---- 用户资料 ----
    PROFILE_UPDATE("PROFILE", "资料更新"),
    PROFILE_SENSITIVE_UPDATE("PROFILE", "敏感字段更新"),

    // ---- 头像上传（SEC-CIAM-DSN-CR-004）----
    AVATAR_UPLOAD_REQUESTED("AVATAR", "头像上传申请"),
    AVATAR_UPLOAD_COMPLETED("AVATAR", "头像上传完成"),

    // ---- IVI 设备身份令牌（SEC-CIAM-DSN-CR-005）----
    DEVICE_TOKEN_ISSUED("DEVICE_TOKEN", "设备令牌签发"),
    DEVICE_TOKEN_FAILED("DEVICE_TOKEN", "设备令牌签发失败"),
    DEVICE_TOKEN_REVOKED("DEVICE_TOKEN", "设备令牌会话撤销"),

    // ---- 车机绑定即登录（SEC-CIAM-DSN-CR-006 D006-07）----
    BINDING_LOGIN_ISSUED("BINDING_LOGIN", "绑定票据换令牌成功"),
    BINDING_LOGIN_REFRESHED("BINDING_LOGIN", "车机会话续期成功"),
    BINDING_LOGIN_REJECTED("BINDING_LOGIN", "绑定票据换令牌失败"),

    // ---- 绑定关系解除后的凭证撤销（SEC-CIAM-DSN-CR-007 D007-07）----
    BINDING_RELATION_REVOKED("BINDING_RELATION", "绑定关系解除撤销"),
    BINDING_RELATION_REVOKE_FAILED("BINDING_RELATION", "绑定关系解除撤销失败"),

    // ---- 设备推送端点（SEC-CIAM-DSN-CR-008 D008-08）----
    DEVICE_PUSH_ENDPOINT_UPDATED("DEVICE_PUSH", "设备推送端点上报"),
    DEVICE_PUSH_ENDPOINT_CLEARED("DEVICE_PUSH", "设备推送端点清除"),
    DEVICE_PUSH_ENDPOINT_INVALIDATED("DEVICE_PUSH", "设备推送端点失效回写"),

    // ---- APP 请求签名 AppKey（SEC-CIAM-DSN-CR-010 §15.4/§15.5）----
    APP_KEY_ISSUED("APP_KEY", "AppKey 签发"),
    APP_KEY_ISSUE_REJECTED("APP_KEY", "AppKey 签发被拒"),
    APP_KEY_ROTATED("APP_KEY", "AppKey 轮换"),
    APP_KEY_ROTATE_REJECTED("APP_KEY", "AppKey 轮换被拒"),
    APP_KEY_REVOKED("APP_KEY", "AppKey 吊销"),
    APP_KEY_SECRET_QUERIED("APP_KEY", "AppKey Secret 查询"),

    // ---- 车主认证 ----
    OWNER_CERT_CALLBACK("OWNER_CERT", "车主认证回调"),
    OWNER_CERT_QUERY("OWNER_CERT", "车主认证查询"),
    OWNER_CERT_COMPENSATE("OWNER_CERT", "车主认证补偿"),

    // ---- 邀请关系 ----
    INVITATION_RECORD("INVITATION", "邀请关系记录"),

    // ---- 风险与安全 ----
    RISK_DETECT("RISK", "风险识别"),
    FORCE_LOGOUT("RISK", "强制下线"),
    FORCE_RE_AUTH("RISK", "强制重认证");

    private final String category;
    private final String description;

    AuditEventType(String category, String description) {
        this.category = category;
        this.description = description;
    }
}
