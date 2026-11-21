package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.converter;

import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DeviceSession;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.DeviceSessionPo;
import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;
import org.mapstruct.factory.Mappers;

/**
 * IVI 设备会话 PO ↔ 领域模型转换器（SEC-CIAM-DSN-CR-005）。
 */
@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface DeviceSessionPoConverter {

    DeviceSessionPoConverter INSTANCE = Mappers.getMapper(DeviceSessionPoConverter.class);

    DeviceSession toDomain(DeviceSessionPo po);

    DeviceSessionPo toPo(DeviceSession domain);
}
