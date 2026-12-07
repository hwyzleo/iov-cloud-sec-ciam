package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.converter;

import net.hwyz.iov.cloud.sec.ciam.service.domain.model.AppKey;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.AppKeyPo;
import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;
import org.mapstruct.factory.Mappers;

/**
 * AppKey PO ↔ 领域模型转换器（SEC-CIAM-DSN-CR-010）。
 */
@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface AppKeyPoConverter {

    AppKeyPoConverter INSTANCE = Mappers.getMapper(AppKeyPoConverter.class);

    AppKey toDomain(AppKeyPo po);

    AppKeyPo toPo(AppKey domain);
}
