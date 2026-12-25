package vn.mep.reporting.internal.cash;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.reporting.internal.support.ReportScope;

/**
 * Dự kiến thu, chi từ công nợ đang mở, tính ở ngày {@code asOf}.
 *
 * @param notes            phần chưa có trong dự kiến, hiện cùng báo cáo
 * @param customerAdvances tiền khách ứng trước (131 bên Có), không trừ vào phần phải thu
 * @param supplierAdvances tiền ứng trước cho nhà cung cấp (331 bên Nợ), không trừ vào phần phải trả
 */
public record CashForecast(
        Instant dataAsOf,
        LocalDate asOf,
        List<String> notes,
        List<CashForecastLine> lines,
        BigDecimal totalReceivable,
        BigDecimal totalPayable,
        BigDecimal customerAdvances,
        BigDecimal supplierAdvances) {

    static final List<String> NOTES =
            List.of("Chưa gồm lương, bảo hiểm và thuế.", "Tiền ứng trước hiện riêng, chưa trừ vào phải thu, phải trả.");

    /** Nhóm hạn thanh toán, theo thứ tự hiển thị. */
    public enum CashForecastBucket {
        OVERDUE("Quá hạn"),
        WITHIN_7_DAYS("Trong 7 ngày tới"),
        WITHIN_30_DAYS("Từ 8 đến 30 ngày"),
        LATER("Sau 30 ngày"),
        NO_DUE_DATE("Không có hạn");

        private final String label;

        CashForecastBucket(String label) {
            this.label = label;
        }

        String label() {
            return label;
        }
    }

    public record CashForecastLine(CashForecastBucket bucket, BigDecimal receivable, BigDecimal payable) {}

    /** Số đọc được, chưa gắn mốc số liệu. */
    record Figures(List<CashForecastLine> lines, BigDecimal customerAdvances, BigDecimal supplierAdvances) {

        static Figures read(JdbcClient jdbc, LocalDate asOf, ReportScope scope) {
            Map<CashForecastBucket, CashForecastLine> found = new EnumMap<>(CashForecastBucket.class);
            BigDecimal[] advances = {BigDecimal.ZERO, BigDecimal.ZERO};
            scope.bind(jdbc.sql("""
                            select case when due_date is null then 'NO_DUE_DATE' when due_date < :asOf then 'OVERDUE'
                                    when due_date <= :week then 'WITHIN_7_DAYS' when due_date <= :month then 'WITHIN_30_DAYS'
                                    else 'LATER' end as bucket,
                                coalesce(sum(open_amount) filter (where system_code = '131' and side = 'DEBIT'), 0) as receivable,
                                coalesce(sum(open_amount) filter (where system_code = '331' and side = 'CREDIT'), 0) as payable,
                                coalesce(sum(open_amount) filter (where system_code = '131' and side = 'CREDIT'), 0) as customer_advances,
                                coalesce(sum(open_amount) filter (where system_code = '331' and side = 'DEBIT'), 0) as supplier_advances
                            from bi.open_item where true %s group by 1
                            """.formatted(scope.filter("org_unit_id"))))
                    .param("asOf", asOf)
                    .param("week", asOf.plusDays(7))
                    .param("month", asOf.plusDays(30))
                    .query(rs -> {
                        CashForecastBucket bucket = CashForecastBucket.valueOf(rs.getString("bucket"));
                        found.put(
                                bucket,
                                new CashForecastLine(
                                        bucket, rs.getBigDecimal("receivable"), rs.getBigDecimal("payable")));
                        advances[0] = advances[0].add(rs.getBigDecimal("customer_advances"));
                        advances[1] = advances[1].add(rs.getBigDecimal("supplier_advances"));
                    });
            List<CashForecastLine> lines = new ArrayList<>();
            for (CashForecastBucket bucket : CashForecastBucket.values()) {
                lines.add(found.getOrDefault(bucket, new CashForecastLine(bucket, BigDecimal.ZERO, BigDecimal.ZERO)));
            }
            return new Figures(List.copyOf(lines), advances[0], advances[1]);
        }
    }

    static CashForecast of(Figures figures, Instant dataAsOf, LocalDate asOf) {
        return new CashForecast(
                dataAsOf,
                asOf,
                NOTES,
                figures.lines(),
                figures.lines().stream().map(CashForecastLine::receivable).reduce(BigDecimal.ZERO, BigDecimal::add),
                figures.lines().stream().map(CashForecastLine::payable).reduce(BigDecimal.ZERO, BigDecimal::add),
                figures.customerAdvances(),
                figures.supplierAdvances());
    }
}
