package vn.mep.reporting.internal.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.kernel.Amounts;
import vn.mep.reporting.internal.support.ReportPeriod;

/**
 * Đối chiếu báo cáo doanh thu với sổ cái, trên cả doanh nghiệp. Sổ cái lấy phát sinh thuần, bỏ bút toán kết chuyển và số dư đầu kỳ.
 *
 * @param cost        trống khi người xem không được xem giá vốn
 * @param uninvoiced  phần đã giao mà chưa lên hóa đơn tính tới {@code to}
 */
public record SalesReconciliation(
        Instant dataAsOf,
        LocalDate from,
        LocalDate to,
        SalesRevenueReconciliation revenue,
        @Nullable SalesCostReconciliation cost,
        UninvoicedDeliveries uninvoiced) {

    /**
     * @param report     doanh thu thuần trên báo cáo
     * @param ledger     511 trừ 521 trên sổ cái
     * @param difference sổ cái trừ báo cáo; khác 0 là có phiếu kế toán ghi tay hoặc sự kiện chưa hạch toán
     */
    public record SalesRevenueReconciliation(BigDecimal report, BigDecimal ledger, BigDecimal difference) {}

    /**
     * @param report           giá vốn trên báo cáo, theo ngày hóa đơn
     * @param timingDifference giá vốn theo ngày hàng ra, vào kho trừ giá vốn theo ngày hóa đơn
     * @param excessCost       chi phí sản xuất vượt mức loại khỏi giá thành
     * @param ledger           632 trên sổ cái
     * @param difference       phần sổ cái chưa giải thích được
     */
    public record SalesCostReconciliation(
            BigDecimal report,
            BigDecimal timingDifference,
            BigDecimal excessCost,
            BigDecimal ledger,
            BigDecimal difference) {}

    /**
     * @param lines số dòng giao hàng còn phần chưa lên hóa đơn
     * @param cost  giá vốn của phần đó; trống khi người xem không được xem giá vốn
     */
    public record UninvoicedDeliveries(long lines, @Nullable BigDecimal cost) {}

    /** Số thô, chưa làm tròn. */
    record Figures(
            BigDecimal netRevenue,
            BigDecimal cost,
            BigDecimal costByInvoice,
            BigDecimal costByStock,
            BigDecimal excess,
            BigDecimal ledgerRevenue,
            BigDecimal ledgerCost,
            long uninvoicedLines,
            BigDecimal uninvoicedCost) {

        static Figures read(JdbcClient jdbc, ReportPeriod period) {
            return jdbc.sql("""
                            select r.*, m.*, x.*, g.*, u.*
                            from (select coalesce(sum(revenue - reduction), 0) as net_revenue, coalesce(sum(cost), 0) as cost,
                                      coalesce(sum(cost) filter (where source in ('INVOICE', 'RETURN', 'ALLOWANCE')), 0) as cost_by_invoice
                                  from bi.sales_line where entry_date between :from and :to) r
                                cross join (select coalesce(sum(cost), 0) as cost_by_stock
                                  from bi.cost_movement where entry_date between :from and :to) m
                                cross join (select coalesce(sum(amount), 0) as excess
                                  from bi.costing_excess where entry_date between :from and :to) x
                                cross join (select coalesce(sum(credit - debit) filter (where system_code in ('511', '521')), 0) as ledger_revenue,
                                      coalesce(sum(debit - credit) filter (where system_code = '632'), 0) as ledger_cost
                                  from bi.ledger_movement
                                  where entry_date between :from and :to and system_code in ('511', '521', '632')
                                    and source_type not in ('CLOSING', 'OPENING')) g
                                cross join (select count(*) as uninvoiced_lines, coalesce(sum(cost), 0) as uninvoiced_cost
                                  from (select sum(cost) as cost from bi.delivery_invoicing where entry_date <= :to
                                        group by delivery_line_id having sum(quantity) <> 0) open) u
                            """)
                    .param("from", period.from())
                    .param("to", period.to())
                    .query((rs, n) -> new Figures(
                            rs.getBigDecimal("net_revenue"),
                            rs.getBigDecimal("cost"),
                            rs.getBigDecimal("cost_by_invoice"),
                            rs.getBigDecimal("cost_by_stock"),
                            rs.getBigDecimal("excess"),
                            rs.getBigDecimal("ledger_revenue"),
                            rs.getBigDecimal("ledger_cost"),
                            rs.getLong("uninvoiced_lines"),
                            rs.getBigDecimal("uninvoiced_cost")))
                    .single();
        }
    }

    static SalesReconciliation of(Figures figures, Instant dataAsOf, ReportPeriod period, boolean costVisible) {
        BigDecimal timing = figures.costByStock().subtract(figures.costByInvoice());
        BigDecimal explained = figures.cost().add(timing).add(figures.excess());
        return new SalesReconciliation(
                dataAsOf,
                period.from(),
                period.to(),
                new SalesRevenueReconciliation(
                        Amounts.vnd(figures.netRevenue()),
                        Amounts.vnd(figures.ledgerRevenue()),
                        Amounts.vnd(figures.ledgerRevenue().subtract(figures.netRevenue()))),
                costVisible
                        ? new SalesCostReconciliation(
                                Amounts.vnd(figures.cost()),
                                Amounts.vnd(timing),
                                Amounts.vnd(figures.excess()),
                                Amounts.vnd(figures.ledgerCost()),
                                Amounts.vnd(figures.ledgerCost().subtract(explained)))
                        : null,
                new UninvoicedDeliveries(
                        figures.uninvoicedLines(), costVisible ? Amounts.vnd(figures.uninvoicedCost()) : null));
    }
}
