package vn.mep.accounting;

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

    /** Id thẻ tài sản cố định đang dùng theo mã, không phân biệt hoa thường; cho mẫu nhập. */
    Optional<UUID> fixedAssetIdByCode(String code);

    /** Thẻ tài sản cố định; {@code cancelled} khi hóa đơn mua sinh ra thẻ đã bị đảo (ADR 0068). */
    record FixedAssetInfo(UUID id, String code, String name, boolean cancelled) {}
}
