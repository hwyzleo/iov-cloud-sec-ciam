package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt;

import lombok.RequiredArgsConstructor;
import net.hwyz.iov.cloud.framework.common.bean.ApiResponse;
import net.hwyz.iov.cloud.framework.common.bean.PageResult;
import net.hwyz.iov.cloud.framework.security.annotation.RequiresPermissions;
import net.hwyz.iov.cloud.framework.web.controller.BaseController;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo.MptDevicePushStatusVo;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo.MptDeviceVo;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.vo.DeviceVo;
import net.hwyz.iov.cloud.sec.ciam.service.application.assembler.DeviceAssembler;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DeviceQueryAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.query.DeviceQuery;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 运营后台管理控制器 — 设备查询。
 */
@RestController
@RequestMapping("/api/mpt/device/v1")
@RequiredArgsConstructor
public class MptDeviceController extends BaseController {

    private final DeviceQueryAppService deviceQueryAppService;

    private final DevicePushAppService devicePushAppService;

    private final DeviceAssembler deviceMapper = DeviceAssembler.INSTANCE;

    /**
     * 检索设备列表
     */
    @GetMapping("/devices")
    public ApiResponse<PageResult<DeviceQueryAppService.DeviceSearchResult>> searchDevices(
            @RequestParam(required = false) String deviceId,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String clientType,
            @RequestParam(required = false) String clientId,
            @RequestParam(required = false) String deviceName,
            @RequestParam(required = false) String deviceOs,
            @RequestParam(required = false) Integer deviceStatus,
            @RequestParam(required = false) Boolean trustedFlag,
            @RequestParam(required = false) String language,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime startTime,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime endTime) {

        DeviceQuery query = DeviceQuery.builder().deviceId(deviceId).userId(userId).clientType(clientType).clientId(clientId).deviceName(deviceName).deviceOs(deviceOs).deviceStatus(deviceStatus).trustedFlag(trustedFlag).language(language).startTime(startTime).endTime(endTime).build();
        startPage();
        List<DeviceQueryAppService.DeviceSearchResult> list = deviceQueryAppService.queryDeviceList(query);
        return ApiResponse.ok(getPageResult(list));
    }

    @GetMapping("/devices/detail")
    public ApiResponse<MptDeviceVo> getDeviceDetail(@RequestParam String deviceId) {
        return ApiResponse.ok(deviceMapper.toMptVo(deviceQueryAppService.queryDevice(deviceId)));
    }

    @GetMapping("/devices/user")
    public ApiResponse<List<MptDeviceVo>> getUserDevices(@RequestParam String userId) {
        List<MptDeviceVo> voList = deviceQueryAppService.queryUserDevices(userId).stream()
                .map(deviceMapper::toMptVo)
                .collect(Collectors.toList());
        return ApiResponse.ok(voList);
    }

    /**
     * 查询账号全部设备的推送状态（只读，SEC-CIAM-DSN-CR-008 D008-09）。
     * <p>
     * 必须按 userId 限定，不提供无条件全表查询；返回该用户全部设备（含未配置 token 的设备），
     * 与 UMR“仅返回有效目标”的语义隔离。完整 token 不解密返回，仅返回受控计算的脱敏后缀。
     */
    @RequiresPermissions("user:account:device:push:view")
    @GetMapping("/devices/push-targets")
    public ApiResponse<List<MptDevicePushStatusVo>> getDevicePushStatus(@RequestParam String userId) {
        return ApiResponse.ok(toVoList(devicePushAppService.listPushStatus(userId)));
    }

    /**
     * 查询指定设备的当前账号及推送状态（只读，SEC-CIAM-DSN-CR-009 设备维度）。
     * <p>
     * 设备表一行仅一个当前归属账号（方案 B），当前最多返回一条；保留列表形状以便后续多账号模型演进。
     * 完整 token 不解密返回，仅返回脱敏后缀；复用既有 MPT 推送状态权限点。
     */
    @RequiresPermissions("user:account:device:push:view")
    @GetMapping("/devices/push-status")
    public ApiResponse<List<MptDevicePushStatusVo>> getDevicePushStatusByDevice(@RequestParam String deviceId) {
        return ApiResponse.ok(toVoList(devicePushAppService.listPushStatusByDevice(deviceId)));
    }

    private List<MptDevicePushStatusVo> toVoList(List<DevicePushAppService.DevicePushStatusView> views) {
        return views.stream()
                .map(view -> MptDevicePushStatusVo.builder()
                        .deviceId(view.deviceId())
                        .userId(view.userId())
                        .clientId(view.clientId())
                        .clientType(view.clientType())
                        .deviceOs(view.deviceOs())
                        .deviceStatus(view.deviceStatus())
                        .pushConfigured(view.pushConfigured())
                        .pushTokenSuffix(view.pushTokenSuffix())
                        .channel(view.channel())
                        .appId(view.appId())
                        .pushUpdatedTime(view.pushUpdatedTime())
                        .lastLoginTime(view.lastLoginTime())
                        .build())
                .collect(Collectors.toList());
    }
}
