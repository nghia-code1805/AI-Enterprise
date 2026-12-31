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

    /**
     * Bảo đảm {@code permission} có hiệu lực ở cả doanh nghiệp, cho số liệu không chia được theo đơn vị. Quyền chỉ dùng cho số liệu loại này
     * thì đặt {@code whole_tenant} ở danh mục quyền, không cần gọi hàm này.
     *
     * @param what dữ liệu đang xem hoặc ghi: "sổ cái"
     * @throws BusinessException {@code MEP-API-FORBIDDEN} khi quyền chỉ được giao ở một số đơn vị
     */
    default void requireWholeTenant(String permission, String what) {
        if (!of(permission).isAll()) {
            throw new BusinessException(
                    CommonErrorCode.FORBIDDEN,
                    "Số liệu của " + what
                            + " tính trên cả doanh nghiệp, còn quyền của bạn chỉ được giao ở một số đơn vị.");
        }
    }
}
