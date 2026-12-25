package vn.mep.reporting.internal.inventory;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.PageResult;
import vn.mep.reporting.internal.support.ReportPeriod;

/**
 * Vòng quay tồn kho của các tháng tròn. Tháng chưa hết thì giá trị xuất chưa trọn, nên số ngày tồn cao hơn thực tế.
 *
 * @param from       ngày đầu tháng đầu
 * @param to         ngày cuối tháng cuối
 * @param total      tổng của mọi nhóm, không phải của trang đang xem
 */
public record InventoryTurnover(
        Instant dataAsOf,
        LocalDate from,
        LocalDate to,
        TurnoverGrouping groupBy,
        boolean costVisible,
        TurnoverAmounts total,
        PageResult<TurnoverRow> rows) {

    /**
     * Giá trị là VND nguyên, trống khi người xem không được xem giá vốn. Hai tỷ lệ không để lộ giá trị nên luôn hiện.
     *
     * @param averageValue trung bình của giá trị tồn đầu kỳ và cuối từng tháng
     * @param issuedValue  xuất bán, sản xuất, dùng chung, trừ hàng trả lại, cộng điều chỉnh giá của hàng đã xuất
     * @param turnover     giá trị xuất / tồn bình quân, hai số lẻ; trống khi tồn bình quân không dương
     * @param daysOnHand   số ngày của kỳ / vòng quay, một số lẻ; trống khi không có xuất
     */
    public record TurnoverAmounts(
            @Nullable BigDecimal openingValue,
            @Nullable BigDecimal closingValue,
            @Nullable BigDecimal averageValue,
            @Nullable BigDecimal issuedValue,
            @Nullable BigDecimal turnover,
            @Nullable BigDecimal daysOnHand) {

        static TurnoverAmounts of(TurnoverFigures.Sums sums, ReportPeriod period, boolean costVisible) {
            BigDecimal points = BigDecimal.valueOf(period.months() + 1L);
            BigDecimal issued = sums.issued();
            boolean hasStock = sums.checkpoints().signum() > 0;
            return new TurnoverAmounts(
                    costVisible ? Amounts.vnd(sums.opening()) : null,
                    costVisible ? Amounts.vnd(sums.closing()) : null,
                    costVisible ? Amounts.divide(sums.checkpoints(), points, Amounts.VND_SCALE) : null,
                    costVisible ? Amounts.vnd(issued) : null,
                    hasStock ? Amounts.divide(issued.multiply(points), sums.checkpoints(), 2) : null,
                    hasStock && issued.signum() > 0
                            ? Amounts.divide(
                                    BigDecimal.valueOf(period.days()).multiply(sums.checkpoints()),
                                    issued.multiply(points),
                                    1)
                            : null);
        }
    }

    /** @param key id của mặt hàng, kho, hoặc mã loại; trống là phần "Chưa phân bổ" (chênh lệch giá thành không biết kho) */
    public record TurnoverRow(
            @Nullable String key, @Nullable String code, String name, TurnoverAmounts amounts) {}
}
