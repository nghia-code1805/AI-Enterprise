package vn.mep.reporting.internal.inventory;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PageResult;

/**
 * Hàng chậm luân chuyển.
 *
 * @param days       số ngày gần nhất không có lần xuất nào
 * @param totalValue giá trị tồn của mọi mặt hàng trong danh sách; trống khi không được xem giá vốn
 */
public record SlowMovingStock(
        Instant dataAsOf,
        int days,
        boolean costVisible,
        @Nullable BigDecimal totalValue,
        PageResult<SlowMovingRow> rows) {

    /**
     * @param quantity       số tồn, đơn vị cơ sở
     * @param lastIssuedOn   lần xuất cuối; trống là chưa xuất lần nào
     * @param lastReceivedOn lần nhập cuối, để phân biệt hàng mới về với hàng ứ đọng
     */
    public record SlowMovingRow(
            UUID itemId,
            String code,
            String name,
            BigDecimal quantity,
            String uomCode,
            @Nullable BigDecimal value,
            @Nullable LocalDate lastIssuedOn,
            @Nullable LocalDate lastReceivedOn) {}
}
