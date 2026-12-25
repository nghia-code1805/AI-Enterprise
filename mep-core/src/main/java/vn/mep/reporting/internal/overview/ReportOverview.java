package vn.mep.reporting.internal.overview;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * Các số của hôm nay và tháng này. Mỗi nhóm chỉ có khi người xem giữ quyền của nhóm đó.
 *
 * @param dataAsOf mốc cũ nhất trong các nhóm
 */
public record ReportOverview(
        Instant dataAsOf,
        LocalDate today,
        @Nullable SalesOverview sales,
        @Nullable InventoryOverview inventory,
        @Nullable ProductionOverview production,
        @Nullable CashOverview cash) {

    /**
     * @param grossProfitThisMonth trống khi không được xem giá vốn
     * @param uninvoicedDeliveries số dòng giao hàng còn phần chưa lên hóa đơn
     */
    public record SalesOverview(
            BigDecimal netRevenueToday,
            BigDecimal netRevenueThisMonth,
            @Nullable BigDecimal grossProfitThisMonth,
            long uninvoicedDeliveries) {}

    /**
     * @param stockValue      trống khi không được xem giá vốn
     * @param slowMovingItems số mặt hàng còn tồn mà 90 ngày gần nhất không xuất
     */
    public record InventoryOverview(@Nullable BigDecimal stockValue, long slowMovingItems) {}

    /** @param scrapPercentThisMonth trống khi tháng này chưa báo công đoạn nào */
    public record ProductionOverview(
            long openOrders, long overdueOrders, @Nullable BigDecimal scrapPercentThisMonth) {}

    public record CashOverview(BigDecimal cashBalance, BigDecimal overdueReceivable, BigDecimal overduePayable) {}
}
