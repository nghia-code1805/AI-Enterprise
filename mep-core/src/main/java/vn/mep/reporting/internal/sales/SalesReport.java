package vn.mep.reporting.internal.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.PageResult;

/**
 * Báo cáo doanh thu và lãi gộp.
 *
 * @param dataAsOf    số liệu có đủ tới lúc này
 * @param costVisible {@code false}: người xem không có quyền giá vốn trên toàn bộ phạm vi, nên giá vốn và lãi gộp để trống
 * @param total       tổng của mọi nhóm, không phải của trang đang xem
 */
public record SalesReport(
        Instant dataAsOf,
        LocalDate from,
        LocalDate to,
        SalesGrouping groupBy,
        boolean costVisible,
        SalesReportAmounts total,
        PageResult<SalesReportRow> rows) {

    /**
     * Số của một nhóm, VND nguyên.
     *
     * @param revenue            doanh thu hóa đơn, chưa thuế
     * @param reduction          hàng trả lại và giảm giá
     * @param netRevenue         doanh thu thuần
     * @param cost               giá vốn; trống khi không được xem
     * @param grossProfit        lãi gộp; trống khi không được xem giá vốn
     * @param grossMarginPercent lãi gộp trên doanh thu thuần, phần trăm, hai số lẻ; trống khi doanh thu thuần không dương
     */
    public record SalesReportAmounts(
            BigDecimal revenue,
            BigDecimal reduction,
            BigDecimal netRevenue,
            @Nullable BigDecimal cost,
            @Nullable BigDecimal grossProfit,
            @Nullable BigDecimal grossMarginPercent) {

        static SalesReportAmounts of(SalesFigures.Sums sums, boolean costVisible) {
            BigDecimal net = sums.revenue().subtract(sums.reduction());
            BigDecimal profit = net.subtract(sums.cost());
            return new SalesReportAmounts(
                    Amounts.vnd(sums.revenue()),
                    Amounts.vnd(sums.reduction()),
                    Amounts.vnd(net),
                    costVisible ? Amounts.vnd(sums.cost()) : null,
                    costVisible ? Amounts.vnd(profit) : null,
                    costVisible && net.signum() > 0 ? Amounts.divide(profit.movePointRight(2), net, 2) : null);
        }
    }

    /**
     * Một nhóm.
     *
     * @param key      tháng {@code yyyy-MM}, hoặc id của khách hàng, mặt hàng, đơn vị; trống là phần "Chưa phân bổ"
     * @param quantity số lượng thuần theo đơn vị cơ sở, chỉ khi nhóm theo mặt hàng
     */
    public record SalesReportRow(
            @Nullable String key,
            @Nullable String code,
            String name,
            @Nullable BigDecimal quantity,
            @Nullable String uomCode,
            SalesReportAmounts amounts) {

        private static final String UNALLOCATED = "Chưa phân bổ";

        static SalesReportRow of(SalesFigures.Group group, SalesGrouping grouping, boolean costVisible) {
            String name = group.name() != null ? group.name() : group.key() == null ? UNALLOCATED : group.key();
            return new SalesReportRow(
                    group.key(),
                    group.code(),
                    name,
                    grouping == SalesGrouping.ITEM
                            ? Amounts.quantity(group.sums().quantity())
                            : null,
                    group.uom(),
                    SalesReportAmounts.of(group.sums(), costVisible));
        }
    }
}
