package net.hwyz.iov.cloud.sec.ciam.api.service;

import net.hwyz.iov.cloud.framework.common.constant.ServiceNameConstants;
import net.hwyz.iov.cloud.sec.ciam.api.fallback.CiamUserServiceFallbackFactory;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserBasicInfo;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserInfoBatchRequest;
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
}
