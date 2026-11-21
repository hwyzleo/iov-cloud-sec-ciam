package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import lombok.RequiredArgsConstructor;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.PasswordEncoder;
import net.hwyz.iov.cloud.framework.common.util.DateTimeUtil;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.ClientStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.OAuthClientType;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.OAuthClient;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.OAuthClientRepository;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * OAuth 客户端领域服务 — 封装客户端注册、查询、校验、更新与状态管理逻辑。
 * <p>
 * 支持 public、confidential、internal 三种客户端类型。
 * 机密/内部客户端注册时生成随机密钥并以 BCrypt 哈希存储，原始密钥仅在注册时返回一次。
 */
@Service
@RequiredArgsConstructor
public class OAuthClientDomainService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int SECRET_LENGTH = 32;

    private final OAuthClientRepository clientRepository;
    private final PasswordEncoder passwordEncoder;

    /**
     * 注册新的 OAuth 客户端。
     * <p>
     * 生成唯一 client_id（UUID 格式）。对于 confidential/internal 类型，
     * 生成随机 client_secret 并以 BCrypt 哈希存储；public 类型不生成密钥。
     *
     * @param clientName      客户端名称
     * @param clientType      客户端类型
     * @param redirectUris    回调地址（逗号分隔）
     * @param grantTypes      授权类型（逗号分隔）
     * @param scopes          授权范围（逗号分隔）
     * @param pkceRequired    是否强制 PKCE
     * @param accessTokenTtl  Access Token 有效期（秒）
     * @param refreshTokenTtl Refresh Token 有效期（秒）
     * @return 注册结果，包含 clientId 和原始 clientSecret（仅此一次）
     */
    public ClientRegistrationResult registerClient(String clientName,
                                                   OAuthClientType clientType,
                                                   String redirectUris,
                                                   String grantTypes,
                                                   String scopes,
                                                   boolean pkceRequired,
                                                   int accessTokenTtl,
                                                   int refreshTokenTtl) {
        String clientId = UUID.randomUUID().toString();
        String rawSecret = null;
        String secretHash = null;

        if (clientType != OAuthClientType.PUBLIC) {
            rawSecret = generateSecret();
            secretHash = passwordEncoder.encode(rawSecret);
        }

        OAuthClient entity = OAuthClient.builder()
                .clientId(clientId)
                .clientName(clientName)
                .clientSecretHash(secretHash)
                .clientType(clientType.getCode())
                .redirectUris(redirectUris)
                .grantTypes(grantTypes)
                .scopes(scopes)
                .pkceRequired(pkceRequired ? 1 : 0)
                .accessTokenTtl(accessTokenTtl)
                .refreshTokenTtl(refreshTokenTtl)
                .clientStatus(ClientStatus.ENABLED.getCode())
                .build();
        clientRepository.insert(entity);

        return new ClientRegistrationResult(clientId, rawSecret, clientName);
    }

    /**
     * 根据客户端标识查询客户端。
     *
     * @param clientId 客户端标识
     * @return 客户端记录（如存在）
     */
    public Optional<OAuthClient> findByClientId(String clientId) {
        return clientRepository.findByClientId(clientId);
    }

    /**
     * 校验客户端凭据（适用于 confidential/internal 客户端）。
     *
     * @param clientId     客户端标识
     * @param clientSecret 客户端密钥
     * @return 校验通过返回 true
     * @throws BusinessException 客户端不存在时抛出 CLIENT_NOT_FOUND；客户端已停用时抛出 CLIENT_DISABLED
     */
    public boolean validateClient(String clientId, String clientSecret) {
        OAuthClient client = clientRepository.findByClientId(clientId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.CLIENT_NOT_FOUND));

        if (client.getClientStatus() != ClientStatus.ENABLED.getCode()) {
            throw new BusinessException(CiamErrorCode.CLIENT_DISABLED);
        }

        if (client.getClientSecretHash() == null) {
            // public 客户端无密钥，无法通过密钥校验
            return false;
        }

        return passwordEncoder.matches(clientSecret, client.getClientSecretHash());
    }

    /**
     * 校验回调地址是否已注册。
     *
     * @param clientId    客户端标识
     * @param redirectUri 待校验的回调地址
     * @return 已注册返回 true
     * @throws BusinessException 客户端不存在时抛出 CLIENT_NOT_FOUND
     */
    public boolean validateRedirectUri(String clientId, String redirectUri) {
        OAuthClient client = clientRepository.findByClientId(clientId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.CLIENT_NOT_FOUND));

        if (client.getRedirectUris() == null || client.getRedirectUris().isBlank()) {
            return false;
        }

        return Arrays.stream(client.getRedirectUris().split(","))
                .map(String::trim)
                .anyMatch(uri -> uri.equals(redirectUri));
    }

    /**
     * 更新客户端配置。
     *
     * @param clientId        客户端标识
     * @param clientName      客户端名称（null 则不更新）
     * @param redirectUris    回调地址（null 则不更新）
     * @param grantTypes      授权类型（null 则不更新）
     * @param scopes          授权范围（null 则不更新）
     * @param pkceRequired    是否强制 PKCE（null 则不更新）
     * @param accessTokenTtl  Access Token 有效期（null 则不更新）
     * @param refreshTokenTtl Refresh Token 有效期（null 则不更新）
     * @throws BusinessException 客户端不存在时抛出 CLIENT_NOT_FOUND
     */
    public void updateClient(String clientId,
                             String clientName,
                             String redirectUris,
                             String grantTypes,
                             String scopes,
                             Boolean pkceRequired,
                             Integer accessTokenTtl,
                             Integer refreshTokenTtl) {
        OAuthClient client = clientRepository.findByClientId(clientId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.CLIENT_NOT_FOUND));

        if (clientName != null) {
            client.setClientName(clientName);
        }
        if (redirectUris != null) {
            client.setRedirectUris(redirectUris);
        }
        if (grantTypes != null) {
            client.setGrantTypes(grantTypes);
        }
        if (scopes != null) {
            client.setScopes(scopes);
        }
        if (pkceRequired != null) {
            client.setPkceRequired(pkceRequired ? 1 : 0);
        }
        if (accessTokenTtl != null) {
            client.setAccessTokenTtl(accessTokenTtl);
        }
        if (refreshTokenTtl != null) {
            client.setRefreshTokenTtl(refreshTokenTtl);
        }
        clientRepository.updateByClientId(client);
    }

    /**
     * 停用客户端。
     *
     * @param clientId 客户端标识
     * @throws BusinessException 客户端不存在时抛出 CLIENT_NOT_FOUND
     */
    public void disableClient(String clientId) {
        OAuthClient client = clientRepository.findByClientId(clientId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.CLIENT_NOT_FOUND));

        client.setClientStatus(ClientStatus.DISABLED.getCode());
        clientRepository.updateByClientId(client);
    }

    /**
     * 启用客户端。
     *
     * @param clientId 客户端标识
     * @throws BusinessException 客户端不存在时抛出 CLIENT_NOT_FOUND
     */
    public void enableClient(String clientId) {
        OAuthClient client = clientRepository.findByClientId(clientId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.CLIENT_NOT_FOUND));

        client.setClientStatus(ClientStatus.ENABLED.getCode());
        clientRepository.updateByClientId(client);
    }

    // ---- 内部方法 ----

    /**
     * 手机认证客户端准入校验（SEC-CIAM-DSN-CR-003 §5.1，RD-003-4）。
     * <p>
     * 双重校验：配置允许清单 + 数据库客户端状态。
     * 允许清单不信任任意 {@code X-Client-Id}；客户端表中 {@code client_type} 仍表示
     * public/confidential，不用于终端类型判定。
     *
     * @param clientId         请求声明的客户端标识
     * @param allowedClientIds 配置的允许清单
     * @return 已启用且为 public 的客户端
     * @throws BusinessException CLIENT_TYPE_NOT_SUPPORTED（不在允许清单或非 public）、
     *                           CLIENT_NOT_FOUND（不存在）、CLIENT_DISABLED（已停用）
     */
    public OAuthClient requireMobileClient(String clientId, Collection<String> allowedClientIds) {
        if (clientId == null || clientId.isBlank()
                || allowedClientIds == null || allowedClientIds.isEmpty()
                || !allowedClientIds.contains(clientId)) {
            throw new BusinessException(CiamErrorCode.CLIENT_TYPE_NOT_SUPPORTED,
                    "客户端未获准用于手机认证");
        }

        OAuthClient client = clientRepository.findByClientId(clientId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.CLIENT_NOT_FOUND));

        if (client.getClientStatus() == null
                || client.getClientStatus() != ClientStatus.ENABLED.getCode()) {
            throw new BusinessException(CiamErrorCode.CLIENT_DISABLED);
        }

        if (!OAuthClientType.PUBLIC.getCode().equals(client.getClientType())) {
            throw new BusinessException(CiamErrorCode.CLIENT_TYPE_NOT_SUPPORTED,
                    "手机认证仅支持 public 客户端");
        }

        return client;
    }

    /**
     * 设备身份令牌客户端准入校验（SEC-CIAM-DSN-CR-005 §10.4 步骤 1）。
     * <p>
     * 三重校验：配置允许清单 + 数据库客户端状态/类型 + 客户端登记的 grant_types。
     * 终端类型不取本表 {@code client_type}（其语义为 public/confidential），
     * 由服务端配置 {@code ciam.device-token.client-type} 固定。
     *
     * @param clientId         请求声明的客户端标识
     * @param allowedClientIds 配置的允许清单
     * @param grantType        设备身份 grant 类型
     * @return 已启用且登记了该 grant 的客户端
     * @throws BusinessException DEVICE_GRANT_NOT_ALLOWED（不在允许清单/未登记 grant/非 public）、
     *                           CLIENT_NOT_FOUND（不存在）、CLIENT_DISABLED（已停用）
     */
    public OAuthClient requireDeviceTokenClient(String clientId,
                                                Collection<String> allowedClientIds,
                                                String grantType) {
        if (clientId == null || clientId.isBlank()
                || allowedClientIds == null || allowedClientIds.isEmpty()
                || !allowedClientIds.contains(clientId)) {
            throw new BusinessException(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED,
                    "客户端未获准使用设备身份令牌");
        }

        OAuthClient client = clientRepository.findByClientId(clientId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.CLIENT_NOT_FOUND));

        if (client.getClientStatus() == null
                || client.getClientStatus() != ClientStatus.ENABLED.getCode()) {
            throw new BusinessException(CiamErrorCode.CLIENT_DISABLED);
        }

        if (!OAuthClientType.PUBLIC.getCode().equals(client.getClientType())) {
            throw new BusinessException(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED,
                    "设备身份令牌仅支持无内置密钥的 public 客户端");
        }

        List<String> registeredGrants = client.getGrantTypes() == null
                ? List.of()
                : Arrays.stream(client.getGrantTypes().split(","))
                .map(String::trim)
                .filter(entry -> !entry.isEmpty())
                .toList();
        if (!registeredGrants.contains(grantType)) {
            throw new BusinessException(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED,
                    "客户端未登记设备身份授权类型");
        }

        return client;
    }

    private String generateSecret() {
        byte[] bytes = new byte[SECRET_LENGTH];
        SECURE_RANDOM.nextBytes(bytes);
        StringBuilder sb = new StringBuilder(SECRET_LENGTH * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
