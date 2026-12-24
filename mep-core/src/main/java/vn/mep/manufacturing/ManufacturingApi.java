package vn.mep.manufacturing;

import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * API công khai của module <b>Kế hoạch &amp; Sản xuất</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}. Mọi hàm gọi trong transaction, không kiểm quyền: người gọi đã kiểm
 * quyền của mình.
 */
public interface ManufacturingApi {

    /** Lệnh sản xuất có trong tenant hiện tại, đã duyệt (kể cả đã đóng): chi phí ghi sổ được cho nó. */
    boolean orderExists(UUID productionOrderId);

    /** Các lệnh đã duyệt (kể cả đã đóng) theo id, xếp theo id; id không có hoặc chưa duyệt thì không có trong kết quả. */
    List<ProductionOrderInfo> orders(Set<UUID> productionOrderIds);

    /** Lệnh đang làm đầu kỳ đã duyệt có số {@code openingRef} ở sổ cũ, không phân biệt hoa thường. */
    Optional<UUID> orderIdByOpeningRef(String openingRef);

    /** Một công đoạn của lệnh đã duyệt (kể cả đã đóng); trống khi không có hoặc lệnh chưa duyệt. */
    Optional<OrderOperation> operation(UUID operationId);

    /** Công đoạn của lệnh. */
    record OrderOperation(UUID id, int opNo, String name, ProductionOrderInfo order) {}

    /**
     * Hoạt động tới cuối {@code month} của mọi lệnh đã duyệt mà tháng đó còn mở hoặc đóng trong tháng, xếp theo id. Lệnh có ngày lệnh sau
     * {@code month} và chưa có phiếu kho nào tới cuối tháng thì không có.
     */
    List<ProductionActivity> activity(YearMonth month);
}
