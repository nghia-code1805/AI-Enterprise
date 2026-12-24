package vn.mep.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * API công khai của module <b>Bán hàng</b>: module khác chỉ được dùng interface này, cổng {@link ReceivableExposure} (để cài,
 * ADR 0047) và các kiểu trong gói {@code events}, không chạm vào {@code internal}. {@code manufacturing} dùng nó để gợi ý kế hoạch sản xuất
 * và nối lệnh sản xuất với đơn bán (ADR 0053). Gọi trong transaction của người gọi; không kiểm quyền, người gọi đã kiểm quyền của mình.
 */
public interface SalesApi {

    /** Phần chưa giao của các đơn bán đã duyệt và chưa đóng, cộng theo mặt hàng và ngày giao, đơn vị cơ sở. */
    List<OpenDemand> openDemand();

    /** Dòng đơn bán {@code orderLineId} của tenant hiện tại; rỗng khi không có. */
    Optional<SalesOrderLineInfo> orderLine(UUID orderLineId);

    /** @param deliveryDate ngày giao dự kiến của đơn; trống khi đơn không nêu */
    record OpenDemand(UUID itemId, @Nullable LocalDate deliveryDate, BigDecimal quantity) {}

    /** @param open đơn bán đã duyệt và chưa đóng */
    record SalesOrderLineInfo(UUID id, UUID itemId, boolean open) {}
}
