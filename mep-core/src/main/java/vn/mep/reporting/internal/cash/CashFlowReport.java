package vn.mep.reporting.internal.cash;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.PageResult;

/** Dòng tiền theo sổ cái (tài khoản 111, 112, 113). */
public record CashFlowReport(
        Instant dataAsOf,
        LocalDate from,
        LocalDate to,
        CashFlowGrouping groupBy,
        CashFlowAmounts total,
        PageResult<CashFlowRow> rows) {

    /**
     * Số VND nguyên; đầu kỳ + thu + chuyển vào − chi − chuyển ra = cuối kỳ. Đánh giá lại ngoại tệ nằm trong thu và chi.
     *
     * @param internalIn  chuyển từ tài khoản tiền khác trong cùng một bút toán
     * @param internalOut chuyển sang tài khoản tiền khác trong cùng một bút toán
     */
    public record CashFlowAmounts(
            BigDecimal opening,
            BigDecimal receipts,
            BigDecimal payments,
            BigDecimal internalIn,
            BigDecimal internalOut,
            BigDecimal closing) {

        static CashFlowAmounts of(CashFlowFigures.Flow flow) {
            return new CashFlowAmounts(
                    Amounts.vnd(flow.opening()),
                    Amounts.vnd(flow.receipts()),
                    Amounts.vnd(flow.payments()),
                    Amounts.vnd(flow.internalIn()),
                    Amounts.vnd(flow.internalOut()),
                    Amounts.vnd(flow.closing()));
        }
    }

    /**
     * @param key  ngày {@code yyyy-MM-dd}, tháng {@code yyyy-MM}, hoặc id của quỹ; trống là phần không biết quỹ nào của số hiệu {@code code}
     * @param code mã quỹ, hoặc số hiệu tài khoản khi {@code key} trống
     */
    public record CashFlowRow(@Nullable String key, String code, String name, CashFlowAmounts amounts) {}
}
