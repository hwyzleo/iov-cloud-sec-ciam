package net.hwyz.iov.cloud.sec.ciam.api.service;

import net.hwyz.iov.cloud.framework.common.bean.PageResult;
import net.hwyz.iov.cloud.framework.common.constant.ServiceNameConstants;
import net.hwyz.iov.cloud.sec.ciam.api.fallback.CiamUserServiceFallbackFactory;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserBasicInfo;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserInfoBatchRequest;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserSearchItem;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * CIAM 用户信息查询服务接口。
 * <p>
 * 外部服务引用 sec-ciam-api 依赖后，通过 OpenFeign 调用此接口查询用户基础信息。
 * 服务间接口不使用统一 {@code ApiResponse} 信封：单条返回对象，批量返回裸列表。
 */
@FeignClient(name = ServiceNameConstants.SEC_CIAM, contextId = "ciamUserService", path = "/api/service/user/v1",
        fallbackFactory = CiamUserServiceFallbackFactory.class)
public interface CiamUserService {

    /**
     * 根据用户 ID 查询基础信息。
     *
     * @param userId 用户业务唯一标识
     * @return 用户基础信息
     */
    @GetMapping("/user/info")
    UserBasicInfo getUserInfo(@RequestParam("userId") String userId);

    /**
     * 批量查询用户基础信息（SEC-CIAM-DSN-CR-011 §16.2）。
     * <p>语义：入参去重（忽略 null/空白元素，其余按 {@code trim()} 后值查询）；去重后上限 100，超出返回 {@code 701001}；
     * 空集合直接返回空列表；不存在的 userId 静默缺省（结果只含查到的），不报错、不返回占位对象；
     * 结果顺序为入参去重后的首次出现顺序；单次 IN 查询实现（用户/资料/标签各一条 SQL），禁止循环单查。
     * <p>降级：fallback 返回 {@code null} 表示 CIAM 不可用，调用方按空处理。
     *
     * @param request 批量查询请求体，请求体为 {@code null} 时返回 {@code 701001}
     * @return 用户基础信息列表；空入参或全部未命中返回空列表
     */
    @PostMapping("/user/infos")
    List<UserBasicInfo> getUserInfos(@RequestBody UserInfoBatchRequest request);

    /**
     * 按昵称模糊检索用户（SEC-CIAM-DSN-CR-013 §18.2、§18.4）。
     * <p>入参：{@code keyword} 必填，{@code trim()} 后长度 ∈ [1, 64]；{@code page} 从 1 开始；
     * {@code size} ∈ [1, 50]，服务端缺省 20。非法入参返回 {@code 701001}。
     * <p>出参：框架 {@link PageResult}（{@code items}/{@code total}/{@code page}/{@code size}），
     * 条目仅含 {@code userId}/{@code nickname}/{@code avatarUrl}；{@code total} 为符合过滤条件的总条数。
     * <p>过滤与排序：仅返回 {@code user_status = ACTIVE(1)} 的正常用户，不返回
     * {@code PENDING/LOCKED/DISABLED/DEACTIVATING/DEACTIVATED}；按 {@code u.id DESC} 稳定排序。
     * <p>空结果：合法关键词无匹配返回 {@code total=0}、{@code items=[]}，不报错（不返回 USER_NOT_FOUND）。
     * <p>实现口径：数据库 {@code LIKE '%kw%'} + 物理分页，平台未接入 ES；只读、无副作用、不写审计。
     * <p>降级：fallback 返回 {@code null} 表示 CIAM 不可用，调用方按空处理（非空列表）。
     * <p>鉴权：沿用 {@code /api/service/**} 既有内部服务边界，仅受信服务间调用，不开放匿名 C 端。
     *
     * @param keyword 昵称关键词，必填，{@code trim()} 后长度 ∈ [1, 64]
     * @param page    页码，从 1 开始
     * @param size    页大小，∈ [1, 50]，服务端缺省 20
     * @return 分页检索结果；无匹配返回 {@code total=0}、{@code items=[]}；降级返回 {@code null}
     */
    @GetMapping("/user/search")
    PageResult<UserSearchItem> searchUsersByNickname(@RequestParam("keyword") String keyword,
                                                     @RequestParam("page") int page,
                                                     @RequestParam("size") int size);
}
