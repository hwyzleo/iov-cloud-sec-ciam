package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.DeviceSessionPo;
import org.apache.ibatis.annotations.Mapper;

/**
 * IVI 设备会话表 Mapper（SEC-CIAM-DSN-CR-005，V10）。
 */
@Mapper
public interface CiamDeviceSessionMapper extends BaseMapper<DeviceSessionPo> {
}
