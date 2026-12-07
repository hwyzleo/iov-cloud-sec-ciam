package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.kms;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.AppSecretKms;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.AppSecretKmsException;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamAppKeyProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * OpenBao Transit 版 AppSecret 托管实现（SEC-CIAM-DSN-CR-010 §15.3/§15.1）。
 * <p>
 * 端点（Vault 兼容 Transit 引擎）：
 * <pre>
 * POST {address}/v1/{transitMount}/encrypt/{transitKey}  {"plaintext": "&lt;base64&gt;"}
 * POST {address}/v1/{transitMount}/decrypt/{transitKey}  {"ciphertext": "vault:v1:&lt;base64&gt;"}
 * </pre>
 * 安全边界：
 * <ul>
 *   <li>令牌只经 {@code X-Vault-Token} 请求头注入，不进入日志/异常/指标；</li>
 *   <li>本类<strong>不记录</strong>请求体、响应体、Secret 明文、密文与原始错误体；</li>
 *   <li>任何不可用（未配置、超时、连接失败、非 2xx、响应非法、解密失败）一律抛出
 *       {@link AppSecretKmsException}，由调用方映射为 701342（fail-closed，不降级、不本地兜底）；</li>
 *   <li>密文前缀必须为 {@code vault:v1:}，未知版本 fail-closed。</li>
 * </ul>
 */
@Slf4j
@Component
public class OpenBaoTransitAppSecretKms implements AppSecretKms {

    private static final String CIPHERTEXT_VERSION_PREFIX = "vault:v1:";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final CiamAppKeyProperties properties;
    private final HttpClient httpClient;

    public OpenBaoTransitAppSecretKms(CiamAppKeyProperties properties) {
        this.properties = properties;
        Duration connectTimeout = properties.getOpenbao() == null
                ? Duration.ofMillis(500) : properties.getOpenbao().getConnectTimeout();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout == null ? Duration.ofMillis(500) : connectTimeout)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @Override
    public String encrypt(byte[] plaintext) {
        if (plaintext == null || plaintext.length == 0) {
            throw new AppSecretKmsException("待加密明文为空");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("plaintext", Base64.getEncoder().encodeToString(plaintext));

        JsonNode data = post(transitUri("encrypt"), body, "encrypt");
        String ciphertext = text(data, "ciphertext");
        if (ciphertext == null || !ciphertext.startsWith(CIPHERTEXT_VERSION_PREFIX)) {
            // 不返回响应内容，避免任何密文/密钥材料进入异常链
            throw new AppSecretKmsException("OpenBao 返回的密文格式不符合 vault:v1 约定");
        }
        return ciphertext;
    }

    @Override
    public byte[] decrypt(String ciphertext) {
        if (ciphertext == null || ciphertext.isBlank()) {
            throw new AppSecretKmsException("待解密密文为空");
        }
        if (!ciphertext.startsWith(CIPHERTEXT_VERSION_PREFIX)) {
            throw new AppSecretKmsException("密文版本不受支持（仅接受 vault:v1）");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ciphertext", ciphertext);

        JsonNode data = post(transitUri("decrypt"), body, "decrypt");
        String plaintext = text(data, "plaintext");
        if (plaintext == null || plaintext.isBlank()) {
            throw new AppSecretKmsException("OpenBao 解密结果为空");
        }
        try {
            return Base64.getDecoder().decode(plaintext);
        } catch (IllegalArgumentException e) {
            throw new AppSecretKmsException("OpenBao 解密结果非法", e);
        }
    }

    // ---- 内部方法 ----

    private URI transitUri(String operation) {
        CiamAppKeyProperties.OpenBao config = properties.getOpenbao();
        if (config == null || config.getAddress() == null || config.getAddress().isBlank()
                || config.getTransitKey() == null || config.getTransitKey().isBlank()) {
            throw new AppSecretKmsException("OpenBao Transit 未配置");
        }
        String base = trimTrailingSlash(config.getAddress().trim());
        String mount = trimSlashes(config.getTransitMount() == null || config.getTransitMount().isBlank()
                ? "transit" : config.getTransitMount());
        return URI.create(base + "/v1/" + mount + "/" + operation + "/" + config.getTransitKey().trim());
    }

    private JsonNode post(URI uri, Map<String, Object> body, String operation) {
        CiamAppKeyProperties.OpenBao config = properties.getOpenbao();
        if (!properties.isOpenBaoConfigured()) {
            throw new AppSecretKmsException("OpenBao Transit 未配置（address/token/transit-key）");
        }
        Duration readTimeout = config.getReadTimeout() == null
                ? Duration.ofSeconds(1) : config.getReadTimeout();
        try {
            String payload = MAPPER.writeValueAsString(body);
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(readTimeout)
                    .header("Content-Type", "application/json")
                    .header("X-Vault-Token", config.getToken().trim())
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                // 只记录操作类别与状态码，不记录响应体（可能回显密文/路径细节）
                log.warn("[app-key] OpenBao {} 失败 status={}", operation, status);
                throw new AppSecretKmsException("OpenBao " + operation + " 失败 status=" + status);
            }
            JsonNode root = MAPPER.readTree(response.body());
            JsonNode data = root == null ? null : root.get("data");
            if (data == null || data.isNull()) {
                throw new AppSecretKmsException("OpenBao " + operation + " 响应缺少 data");
            }
            return data;
        } catch (HttpConnectTimeoutException | ConnectException | UnknownHostException e) {
            log.warn("[app-key] OpenBao {} 连接失败 err={}", operation, e.getClass().getSimpleName());
            throw new AppSecretKmsException("OpenBao " + operation + " 连接不可用", e);
        } catch (HttpTimeoutException e) {
            log.warn("[app-key] OpenBao {} 读取超时", operation);
            throw new AppSecretKmsException("OpenBao " + operation + " 读取超时", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AppSecretKmsException("OpenBao " + operation + " 被中断", e);
        } catch (IOException e) {
            log.warn("[app-key] OpenBao {} 传输失败 err={}", operation, e.getClass().getSimpleName());
            throw new AppSecretKmsException("OpenBao " + operation + " 传输失败", e);
        }
    }

    private static String text(JsonNode data, String field) {
        JsonNode node = data.get(field);
        return node == null || node.isNull() ? null : node.asText();
    }

    private static String trimTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private static String trimSlashes(String value) {
        String trimmed = value.trim();
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
