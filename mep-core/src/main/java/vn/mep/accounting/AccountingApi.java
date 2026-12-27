package vn.mep.accounting;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * API công khai của module <b>Kế toán</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}. Mọi hàm gọi trong transaction, không kiểm quyền: người gọi đã
 * kiểm quyền của mình.
 * <p>
 * <b>Lưu ý:</b> Accounting phụ thuộc {@code events} của sales, purchasing, inventory, manufacturing, hr, finance. Các module đó KHÔNG được
 * gọi interface này (sẽ tạo vòng phụ thuộc, ModularityTests báo lỗi); cách xử lý xem CLAUDE.md, mục "Bẫy đã biết". Module mà accounting
 * không phụ thuộc thì gọi được: hiện là {@code maintenance} (ADR 0063).
 */
public interface AccountingApi {

    /** Thẻ tài sản cố định của tenant hiện tại; trống khi không có. */
    Optional<FixedAssetInfo> fixedAsset(UUID fixedAssetId);

    /** Các thẻ tài sản cố định theo id, thiếu thì bỏ qua. */
    List<FixedAssetInfo> fixedAssets(Collection<UUID> fixedAssetIds);

    /** Id thẻ tài sản cố định đang dùng theo mã, không phân biệt hoa thường; cho mẫu nhập. */
    Optional<UUID> fixedAssetIdByCode(String code);

    /** Thẻ tài sản cố định. */
    record FixedAssetInfo(UUID id, String code, String name, FixedAssetState state) {}

    /** Trạng thái của thẻ tài sản cố định đối với module khác. */
    enum FixedAssetState {
        /** Đang dùng. */
        ACTIVE,
        /** Hóa đơn mua sinh ra thẻ đã bị đảo (ADR 0068). */
        CANCELLED,
        /** Đã thanh lý, nhượng bán hoặc mất (ADR 0070). */
        DISPOSED
    }
}
