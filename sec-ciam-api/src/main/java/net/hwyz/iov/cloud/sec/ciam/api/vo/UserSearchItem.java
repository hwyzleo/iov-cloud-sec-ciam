package net.hwyz.iov.cloud.sec.ciam.api.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 按昵称检索的用户条目（SEC-CIAM-DSN-CR-013 §18.2）。
 * <p>
 * 仅承载探索页「用户」维度聚合所需的最小字段集合，
 * <b>不返回</b>手机号、邮箱、真实姓名、证件号等敏感个人信息。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserSearchItem {

    /** 用户业务唯一标识 */
    private String userId;

    /** 昵称 */
    private String nickname;

    /** 头像地址 */
    private String avatarUrl;
}
