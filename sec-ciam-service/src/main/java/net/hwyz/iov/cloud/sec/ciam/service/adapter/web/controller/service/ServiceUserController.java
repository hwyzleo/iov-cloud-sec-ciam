package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service;

import lombok.RequiredArgsConstructor;
import net.hwyz.iov.cloud.framework.common.bean.PageResult;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.web.controller.BaseController;
import net.hwyz.iov.cloud.sec.ciam.api.service.CiamUserService;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserBasicInfo;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserInfoBatchRequest;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserSearchItem;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountQueryAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 服务接口 — 用户信息查询。
 * <p>
 * SEC-CIAM-DSN-CR-011：单条与批量只做请求体拆解与委派，规范化与装配集中在应用层；
 * SEC-CIAM-DSN-CR-013：按昵称检索同样只做委派，参数校验集中在应用层；
 * 服务间接口返回裸对象/裸列表/裸分页，不使用 {@code ApiResponse} 信封。
 */
@RestController
@RequestMapping("/api/service/user/v1")
@RequiredArgsConstructor
public class ServiceUserController extends BaseController implements CiamUserService {

    private final AccountQueryAppService accountQueryAppService;

    @Override
    public UserBasicInfo getUserInfo(@RequestParam("userId") String userId) {
        return accountQueryAppService.getUserBasicInfo(userId);
    }

    /**
     * 批量查询用户基础信息（SEC-CIAM-DSN-CR-011 §16.7）。
     * <p>请求体为 {@code null} 属非法入参（{@code 701001}）；{@code userIds} 为 null/空由应用层返回空列表。
     */
    @Override
    public List<UserBasicInfo> getUserInfos(@RequestBody UserInfoBatchRequest request) {
        if (request == null) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM);
        }
        return accountQueryAppService.getUserBasicInfos(request.getUserIds());
    }

    /**
     * 按昵称模糊检索用户（SEC-CIAM-DSN-CR-013 §18.5）。
     * <p>仅做委派：参数规范化/校验与分页装配均在应用层；{@code keyword} 缺失不抛 400，
     * 交由应用层按非法参数返回 {@code 701001}；{@code page}/{@code size} 在服务端缺省为 1/20（§18.4）。
     */
    @Override
    public PageResult<UserSearchItem> searchUsersByNickname(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return accountQueryAppService.searchUsersByNickname(keyword, page, size);
    }
}
