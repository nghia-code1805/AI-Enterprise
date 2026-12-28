package vn.mep.platform.kernel;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Suy phạm vi đơn vị từ các lần giao quyền của người dùng hiện tại (ADR 0074): quyền giao ở một đơn vị có hiệu lực ở đơn vị đó và mọi
 * cấp dưới, giao không kèm đơn vị thì có hiệu lực ở cả doanh nghiệp. Gọi trong transaction của tenant.
 */
public interface DataScopes {

    /** Phạm vi của một quyền; không giữ quyền thì phạm vi rỗng. */
    DataScope of(String permission);

    /** Phạm vi của nhiều quyền trong một lần đọc cây đơn vị; mỗi quyền hỏi có đúng một khóa. */
    Map<String, DataScope> of(Collection<String> permissions);

    /**
     * Bảo đảm người dùng hiện tại giữ {@code permission} ở một phạm vi chứa đơn vị của dữ liệu sắp ghi. {@code @PreAuthorize} chỉ biết
     * người đó có quyền, không biết quyền có hiệu lực ở đâu.
     *
     * @param what dữ liệu đang ghi, để viết câu báo lỗi: "đơn bán", "kho A"
     * @throws BusinessException {@code MEP-API-FORBIDDEN} khi mọi lần giao quyền đều ở đơn vị khác
     */
    default void requireWriteScope(String permission, UUID orgUnitId, String what) {
        if (!of(permission).contains(orgUnitId)) {
            throw new BusinessException(
                    CommonErrorCode.FORBIDDEN, "Bạn không được giao quyền này ở đơn vị của " + what);
        }
    }
}
