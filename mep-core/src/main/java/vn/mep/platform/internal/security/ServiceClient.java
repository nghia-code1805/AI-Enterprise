package vn.mep.platform.internal.security;

import java.util.Objects;
import java.util.Set;

/**
 * Principal của token dịch vụ (client credentials, ví dụ {@code mep-integration}): không có người dùng và không có
 * tenant. Lõi không đặt được {@code app.tenant_id} cho nó, nên truy cập bảng có RLS thấy 0 dòng và ghi bị từ chối
 * (đóng mặc định, ADR 0013).
 *
 * @param clientId    {@code azp} của token, đã khai ở {@code mep.security.service-clients}
 * @param permissions các quyền của client dịch vụ, khai ở cùng chỗ
 */
public record ServiceClient(String clientId, Set<String> permissions) {

    public ServiceClient {
        Objects.requireNonNull(clientId, "clientId");
        permissions = Set.copyOf(permissions);
    }
}
