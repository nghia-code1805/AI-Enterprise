package vn.mep.manufacturing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Lệnh sản xuất đã duyệt như module khác cần biết.
 *
 * @param orgUnitId phân xưởng thực hiện
 * @param itemId    bán thành phẩm hoặc sản phẩm làm ra
 * @param quantity  số lượng lệnh, đơn vị cơ sở
 * @param routed    lệnh có quy trình công đoạn
 * @param closedOn  ngày đóng lệnh; trống khi còn mở
 */
public record ProductionOrderInfo(
        UUID id,
        String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID itemId,
        BigDecimal quantity,
        boolean routed,
        @Nullable LocalDate closedOn) {}
