package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import jakarta.validation.Valid;
import net.hwyz.iov.cloud.framework.common.bean.ApiResponse;
import net.hwyz.iov.cloud.framework.common.bean.PageResult;
import net.hwyz.iov.cloud.framework.security.annotation.RequiresPermissions;
import net.hwyz.iov.cloud.framework.web.context.SecurityContextHolder;
import net.hwyz.iov.cloud.framework.web.controller.BaseController;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mobile.vo.AvatarResultVo;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mobile.vo.AvatarUploadRequest;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mobile.vo.AvatarUploadVo;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo.CreateAccountRequest;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo.DeleteAccountRequest;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo.UpdateAccountRequest;
import net.hwyz.iov.cloud.sec.ciam.service.application.assembler.AvatarAssembler;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountBindingAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountLifecycleAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AdminAccountAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AvatarUploadAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountQueryAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.StatisticsAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.DeactivationRequestDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.*;
import net.hwyz.iov.cloud.sec.ciam.service.application.assembler.DeactivationRequestAssembler;
import net.hwyz.iov.cloud.sec.ciam.service.application.assembler.MergeRequestAssembler;
import net.hwyz.iov.cloud.sec.ciam.service.application.assembler.UserIdentityAssembler;
import net.hwyz.iov.cloud.sec.ciam.service.application.assembler.UserSearchAssembler;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.vo.DeactivationRequestVo;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.vo.MergeRequestVo;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.vo.UserIdentityVo;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.vo.UserSearchResponse;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.query.UserQuery;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 运营后台管理控制器
 */
@Slf4j
@RestController
@RequestMapping("/api/mpt/account/v1")
@RequiredArgsConstructor
public class MptAccountController extends BaseController {

    private final AccountQueryAppService adminQueryAppService;
    private final AccountLifecycleAppService accountLifecycleAppService;
    private final AccountBindingAppService accountBindingAppService;
    private final StatisticsAppService statisticsAppService;
    private final AdminAccountAppService adminAccountAppService;
    private final AvatarUploadAppService avatarUploadAppService;
    private final UserSearchAssembler userSearchAssembler;

    // ---- 账号写入（SEC-CIAM-DSN-CR-012 §17.2，恢复历史接口并加权限点）----

    /** 创建账号，返回 userId */
    @RequiresPermissions("user:account:create")
    @PostMapping("/accounts")
    public ApiResponse<String> createAccount(@RequestBody @Valid CreateAccountRequest request) {
        String identityValue = isMobileIdentity(request.getIdentityType())
                ? request.getMobile()
                : request.getEmail();
        String userId = adminAccountAppService.createAccount(
                request.getIdentityType(),
                identityValue,
                request.getPassword(),
                request.getNickname(),
                request.getGender(),
                request.getRegisterSource(),
                request.getEnabled(),
                request.getRemark(),
                SecurityContextHolder.getUserName());
        return ApiResponse.ok(userId);
    }

    /** 更新账号 */
    @RequiresPermissions("user:account:update")
    @PutMapping("/accounts")
    public ApiResponse<Void> updateAccount(@RequestBody @Valid UpdateAccountRequest request) {
        String identityValue = request.getIdentityType() != null && isMobileIdentity(request.getIdentityType())
                ? request.getMobile()
                : request.getEmail();
        adminAccountAppService.updateAccount(
                request.getUserId(),
                request.getIdentityType(),
                identityValue,
                request.getNickname(),
                request.getGender(),
                request.getEnabled(),
                request.getRemark(),
                SecurityContextHolder.getUserName());
        return ApiResponse.ok();
    }

    /** 删除账号（幂等，物理删除，同时清理推送端点） */
    @RequiresPermissions("user:account:delete")
    @DeleteMapping("/accounts")
    public ApiResponse<Void> deleteAccount(@RequestBody @Valid DeleteAccountRequest request) {
        adminAccountAppService.deleteAccounts(request.getUserId(), SecurityContextHolder.getUserName());
        return ApiResponse.ok();
    }

    // ---- 头像上传（SEC-CIAM-DSN-CR-012 §17.2，复用 CR-004 三段式）----

    /** 申请头像上传（目标账号必须已存在），返回预签名参数 */
    @RequiresPermissions("user:account:avatar:upload")
    @PostMapping("/accounts/{userId}/avatar/upload")
    public ApiResponse<AvatarUploadVo> requestAvatarUpload(@PathVariable("userId") String userId,
                                                           @RequestBody @Valid AvatarUploadRequest request) {
        adminAccountAppService.requireUserExists(userId);
        return ApiResponse.ok(AvatarAssembler.toVo(avatarUploadAppService.requestUpload(
                userId, request.getOriginalFilename(), request.getContentType(), request.getSize())));
    }

    /** 确认头像上传，成功后写回 avatar_url */
    @RequiresPermissions("user:account:avatar:upload")
    @PostMapping("/accounts/{userId}/avatar/{uploadId}/complete")
    public ApiResponse<AvatarResultVo> completeAvatarUpload(@PathVariable("userId") String userId,
                                                            @PathVariable("uploadId") String uploadId) {
        adminAccountAppService.requireUserExists(userId);
        return ApiResponse.ok(AvatarAssembler.toVo(avatarUploadAppService.completeUpload(userId, uploadId)));
    }

    /** 身份类型按域标签值（{@code mobile}/{@code email}）判定，大小写不敏感 */
    private static boolean isMobileIdentity(String identityType) {
        return "mobile".equalsIgnoreCase(identityType);
    }

    // ---- 用户查询 ----

    @GetMapping("/accounts")
    public ApiResponse<PageResult<UserSearchResponse>> searchUsers(
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String identityType,
            @RequestParam(required = false) String identityValue,
            @RequestParam(required = false) String nickname,
            @RequestParam(required = false) String registerSource,
            @RequestParam(required = false) Integer userStatus,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime startTime,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime endTime) {
        
        UserQuery query = UserQuery.builder().userId(userId).identityType(identityType).identityValue(identityValue).nickname(nickname).registerSource(registerSource).userStatus(userStatus).startTime(startTime).endTime(endTime).build();
        startPage();
        List<UserSearchDto> list = adminQueryAppService.queryUserList(query);
        return ApiResponse.ok(getPageResult(userSearchAssembler.toVoList(list)));
    }

    @GetMapping("/merge-requests")
    public ApiResponse<PageResult<MergeRequestVo>> listMergeRequests(@RequestParam(required = false, defaultValue = "0") int reviewStatus) {
        startPage();
        List<MergeRequestDto> list = adminQueryAppService.queryMergeRequests(reviewStatus);
        List<MergeRequestVo> voList = list.stream().map(MergeRequestAssembler.INSTANCE::toVo).collect(Collectors.toList());
        return ApiResponse.ok(getPageResult(voList));
    }

    @GetMapping("/deactivation-requests")
    public ApiResponse<PageResult<DeactivationRequestVo>> listDeactivationRequests(@RequestParam(required = false, defaultValue = "0") int reviewStatus) {
        startPage();
        List<DeactivationRequestDto> list = adminQueryAppService.queryDeactivationRequests(reviewStatus);
        List<DeactivationRequestVo> voList = list.stream().map(DeactivationRequestAssembler.INSTANCE::toVo).collect(Collectors.toList());
        return ApiResponse.ok(getPageResult(voList));
    }

    // 其他方法保持不变...

    @GetMapping("/accounts/detail")
    public ApiResponse<AccountQueryAppService.UserDetail> getUserDetail(@RequestParam String userId) {
        return ApiResponse.ok(adminQueryAppService.queryUser(userId));
    }

    @GetMapping("/accounts/bindings")
    public ApiResponse<List<UserIdentityVo>> getUserBindings(@RequestParam String userId) {
        List<UserIdentityVo> voList = adminQueryAppService.queryBindingRelations(userId).stream()
                .map(UserIdentityAssembler.INSTANCE::toVo)
                .collect(Collectors.toList());
        return ApiResponse.ok(voList);
    }
}
