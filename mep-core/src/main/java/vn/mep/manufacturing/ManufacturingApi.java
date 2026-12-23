package vn.mep.manufacturing;

import java.util.UUID;

/**
 * API công khai của module <b>Kế hoạch &amp; Sản xuất</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Các lát sau của GĐ 3 thêm sản lượng báo công đoạn của tháng (dùng chung cho lương khoán và giá thành).
 */
public interface ManufacturingApi {

    /** Lệnh sản xuất có trong tenant hiện tại, đã duyệt (kể cả đã đóng): chi phí ghi sổ được cho nó. Gọi trong transaction. */
    boolean orderExists(UUID productionOrderId);
}
