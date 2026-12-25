package vn.mep.reporting.internal.production;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.PageResult;

/**
 * Tỷ lệ phế phẩm.
 *
 * @param total tổng của mọi nhóm; một sản phẩm qua ba công đoạn được đếm ba lần
 */
public record ScrapReport(
        Instant dataAsOf,
        LocalDate from,
        LocalDate to,
        ScrapGrouping groupBy,
        ScrapAmounts total,
        PageResult<ScrapRow> rows) {

    /** @param scrapPercent số hỏng / (số đạt + số hỏng), phần trăm, hai số lẻ; trống khi chưa báo số nào */
    public record ScrapAmounts(
            BigDecimal goodQuantity,
            BigDecimal rejectedQuantity,
            @Nullable BigDecimal scrapPercent) {

        static ScrapAmounts of(ScrapFigures.Output output) {
            return new ScrapAmounts(output.good(), output.rejected(), percent(output.rejected(), output));
        }

        static @Nullable BigDecimal percent(BigDecimal part, ScrapFigures.Output output) {
            BigDecimal all = output.good().add(output.rejected());
            return all.signum() > 0 ? Amounts.divide(part.movePointRight(2), all, 2) : null;
        }
    }

    public record ScrapRow(String key, @Nullable String code, String name, ScrapAmounts amounts) {}
}
