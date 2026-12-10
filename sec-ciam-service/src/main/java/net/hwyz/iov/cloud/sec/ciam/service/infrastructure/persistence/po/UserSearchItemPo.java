package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po;

import lombok.Data;

/**
 * 按昵称检索用户的查询投影（SEC-CIAM-DSN-CR-013 §18.3）。
 * <p>
 * 非实体表映射：仅承载联表查询出的最小字段集合，不落库、不参与写路径。
 */
@Data
public class UserSearchItemPo {

    /** 用户业务唯一标识（{@code ciam_user.user_id}） */
    private String userId;

    /** 昵称（{@code ciam_user_profile.nickname}） */
    private String nickname;

    /** 头像地址（{@code ciam_user_profile.avatar_url}） */
    private String avatarUrl;
}
