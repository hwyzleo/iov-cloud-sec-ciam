package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.UserPo;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.UserSearchItemPo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 用户主表 Mapper。
 */
@Mapper
public interface CiamUserMapper extends BaseMapper<UserPo> {

    /**
     * 联表搜索用户（带分页支持）
     */
    @Select("<script>" +
            "SELECT DISTINCT u.* FROM ciam_user u " +
            "LEFT JOIN ciam_user_identity ui ON u.user_id = ui.user_id AND ui.row_valid = 1 " +
            "LEFT JOIN ciam_user_profile up ON u.user_id = up.user_id AND up.row_valid = 1 " +
            "WHERE u.row_valid = 1 " +
            "<if test='userId != null and userId != \"\"'> AND u.user_id = #{userId} </if> " +
            "<if test='identityType != null and identityType != \"\"'> AND ui.identity_type = #{identityType} </if> " +
            "<if test='identityValue != null and identityValue != \"\"'> AND ui.identity_value LIKE CONCAT('%', #{identityValue}, '%') </if> " +
            "<if test='nickname != null and nickname != \"\"'> AND up.nickname LIKE CONCAT('%', #{nickname}, '%') </if> " +
            "<if test='registerSource != null and registerSource != \"\"'> AND u.register_source = #{registerSource} </if> " +
            "<if test='userStatus != null'> AND u.user_status = #{userStatus} </if> " +
            "<if test='startTime != null'> AND u.create_time &gt;= #{startTime} </if> " +
            "<if test='endTime != null'> AND u.create_time &lt;= #{endTime} </if> " +
            "ORDER BY id DESC" +
            "</script>")
    List<UserPo> searchUsers(@Param("userId") String userId,
                                 @Param("identityType") String identityType,
                                 @Param("identityValue") String identityValue,
                                 @Param("nickname") String nickname,
                                 @Param("registerSource") String registerSource,
                                 @Param("userStatus") Integer userStatus,
                                 @Param("startTime") OffsetDateTime startTime,
                                 @Param("endTime") OffsetDateTime endTime);

    /**
     * 按昵称模糊检索正常状态用户（SEC-CIAM-DSN-CR-013 §18.3）。
     * <p>仅联用户主表与资料表取出 {@code userId}/{@code nickname}/{@code avatarUrl} 最小集合；
     * 过滤 {@code row_valid=1} 且 {@code user_status=ACTIVE(1)}；按 {@code u.id DESC} 稳定排序。
     * <p>分页由 PageHelper 织入（真实 {@code LIMIT}），本方法不得自行拼接分页或全量拉取后内存分页。
     * <p>性能：{@code LIKE '%kw%'} 前导通配无法走 B+ 树索引（{@code uk_nickname_valid} 仅支持等值/前缀），
     * 平台未接入 ES，依赖关键词长度上限、{@code size} 上限、DB 超时与限流兜底。
     */
    @Select("SELECT u.user_id AS userId, up.nickname AS nickname, up.avatar_url AS avatarUrl "
            + "FROM ciam_user u "
            + "JOIN ciam_user_profile up ON u.user_id = up.user_id AND up.row_valid = 1 "
            + "WHERE u.row_valid = 1 "
            + "AND u.user_status = 1 "
            + "AND up.nickname LIKE CONCAT('%', #{keyword}, '%') "
            + "ORDER BY u.id DESC")
    List<UserSearchItemPo> searchByNickname(@Param("keyword") String keyword);
}
