package vn.mep.manufacturing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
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

    /** Trung tâm công việc ở mọi trạng thái; trống khi tenant không có. */
    Optional<WorkCenterInfo> workCenter(UUID workCenterId);

    /** Id trung tâm công việc theo mã, không phân biệt hoa thường, ở mọi trạng thái; cho mẫu nhập. */
    Optional<UUID> workCenterIdByCode(String code);

    /** Trung tâm công việc; {@code orgUnitId} là phân xưởng của nó. */
    record WorkCenterInfo(UUID id, String code, String name, UUID orgUnitId, boolean active) {}

    /** Giờ máy của trung tâm trên các phiếu báo công đoạn đã ghi sổ có ngày sau {@code after}; phiếu đảo trừ lại. */
    BigDecimal machineHours(UUID workCenterId, LocalDate after);

    /**
     * Giờ mở cửa của trung tâm nằm trong khoảng {@code [from, to)}, cho một máy, theo lịch đang khai; trống khi trung tâm chưa khai năng
     * lực (GĐ 5 lát 6a).
     */
    Optional<BigDecimal> workingHours(UUID workCenterId, LocalDateTime from, LocalDateTime to);
}
