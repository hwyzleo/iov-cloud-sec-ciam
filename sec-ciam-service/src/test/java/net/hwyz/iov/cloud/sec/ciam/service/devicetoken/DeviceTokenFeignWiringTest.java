package net.hwyz.iov.cloud.sec.ciam.service.devicetoken;

import net.hwyz.iov.cloud.edd.vmd.api.service.VmdVehiclePartBindingService;
import net.hwyz.iov.cloud.sec.viam.api.service.ViamDeviceProofService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 外部契约 Feign 装配测试（SEC-CIAM-DSN-CR-005 §10.7）。
 * <p>
 * 只验证 CIAM 能按 sec-viam-api / edd-vmd-api 契约创建 Feign 客户端，
 * 不发起真实调用（真实联调见 §16.4 未执行项）。
 */
@SpringBootTest(classes = DeviceTokenFeignWiringTest.FeignOnlyApplication.class,
        properties = {"spring.cloud.bootstrap.enabled=false",
                "spring.cloud.nacos.config.enabled=false",
                "spring.cloud.nacos.discovery.enabled=false",
                "spring.flyway.enabled=false",
                "iov.web.jackson.date-format=epoch-millis",
                "iov.web.jackson.zone-id=UTC",
                "spring.cloud.openfeign.client.config.default.connect-timeout=500",
                "spring.cloud.openfeign.client.config.default.read-timeout=1000",
                "spring.autoconfigure.exclude="
                        + "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration,"
                        + "com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure,"
                        + "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration,"
                        + "org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration,"
                        + "com.github.pagehelper.autoconfigure.PageHelperAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration,"
                        + "net.hwyz.iov.cloud.framework.audit.service.AsyncLogService,"
                        + "net.hwyz.iov.cloud.framework.audit.aspect.LogAspect,"
                        + "net.hwyz.iov.cloud.framework.security.config.WebMvcConfig,"
                        + "net.hwyz.iov.cloud.framework.security.service.TokenService,"
                        + "net.hwyz.iov.cloud.framework.security.aspect.PreAuthorizeAspect,"
                        + "net.hwyz.iov.cloud.framework.security.aspect.InnerAuthAspect,"
                        + "net.hwyz.iov.cloud.framework.security.handler.GlobalExceptionHandler,"
                        + "net.hwyz.iov.cloud.framework.datascope.aspect.DataScopeAspect,"
                        + "net.hwyz.iov.cloud.framework.redis.config.RedisConfig,"
                        + "net.hwyz.iov.cloud.framework.redis.config.LoadBalancerCacheConfig,"
                        + "net.hwyz.iov.cloud.framework.redis.service.RedisService,"
                        + "net.hwyz.iov.cloud.framework.security.crypto.config.CryptoAutoConfiguration,"
                        + "net.hwyz.iov.cloud.framework.security.crypto.revocation.config.PkiRevocationAutoConfiguration,"
                        + "net.hwyz.iov.cloud.framework.kafka.autoconfigure.KafkaAutoConfiguration,"
                        + "net.hwyz.iov.cloud.framework.kafka.autoconfigure.KafkaAdminOperationsAutoConfiguration,"
                        + "net.hwyz.iov.cloud.framework.kafka.autoconfigure.KafkaTopicProvisioningAutoConfiguration"})
class DeviceTokenFeignWiringTest {

    @Autowired
    private ViamDeviceProofService viamDeviceProofService;
    @Autowired
    private VmdVehiclePartBindingService vmdVehiclePartBindingService;

    @Test
    @DisplayName("TC005-01：VIAM 证明校验与 VMD 绑定查询契约可装配")
    void feignClientsWired() {
        assertNotNull(viamDeviceProofService);
        assertNotNull(vmdVehiclePartBindingService);
    }

    @Configuration
    @EnableAutoConfiguration
    @EnableFeignClients(clients = {ViamDeviceProofService.class, VmdVehiclePartBindingService.class})
    static class FeignOnlyApplication {
    }
}
