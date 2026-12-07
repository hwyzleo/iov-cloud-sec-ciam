package net.hwyz.iov.cloud.sec.ciam.api.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 批量用户基础信息查询请求（SEC-CIAM-DSN-CR-011 §16.2）。
 * <p>
 * 服务端语义：忽略 {@code null} 与空白元素，其余按 {@code trim()} 后值查询；
 * 去重后按首次出现顺序返回；去重后上限 100，超出返回 {@code 701001}（不截断）；
 * {@code null} / 空 / 全空白返回空列表且不查库。
 * 请求体整体为 {@code null} 视为非法入参，返回 {@code 701001}。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserInfoBatchRequest {

    /** 待查询用户业务唯一标识集合（服务端去重、忽略 null/空白元素，去重后上限 100） */
    private List<String> userIds;
}
