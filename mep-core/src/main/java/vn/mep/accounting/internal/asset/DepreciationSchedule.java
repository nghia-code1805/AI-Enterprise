package vn.mep.accounting.internal.asset;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import vn.mep.platform.kernel.Amounts;

/**
 * Lịch khấu hao đường thẳng theo tháng (ADR 0038). Mức hằng tháng là {@code nguyên giá / số tháng} làm tròn VND
 * ({@link Amounts#divide}); hao mòn lũy kế theo lịch sau {@code k} tháng là {@code mức × k}, tháng cuối của thời gian sử dụng
 * lấy đủ phần còn lại để tổng bằng đúng nguyên giá. Khấu hao của một tháng là chênh giữa hao mòn lũy kế theo lịch tới hết tháng đó
 * và hao mòn đã ghi sổ, nên tháng nào bị bỏ qua sẽ được bù ở lần chạy sau, và thẻ nhập số dư đầu kỳ khớp lịch thì không bị tính lại.
 * Lớp thuần, không truy cập dữ liệu. Phân bổ chi phí chờ phân bổ (ADR 0039) dùng lại chính công thức này với tháng bắt đầu do người dùng chọn.
 */
public final class DepreciationSchedule {

    private DepreciationSchedule() {}

    /** Ngày đầu tháng bắt đầu khấu hao: tháng sau tháng đưa vào sử dụng. */
    static LocalDate startOf(LocalDate inServiceDate) {
        Objects.requireNonNull(inServiceDate, "inServiceDate");
        return YearMonth.from(inServiceDate).plusMonths(1).atDay(1);
    }

    /** Mức khấu hao hằng tháng (chưa tính điều chỉnh tháng cuối). */
    static BigDecimal monthly(BigDecimal originalCost, int usefulLifeMonths) {
        return Amounts.divide(originalCost, BigDecimal.valueOf(usefulLifeMonths), Amounts.VND_SCALE);
    }

    /** Hao mòn lũy kế theo lịch sau {@code months} tháng khấu hao (không âm, không vượt nguyên giá). */
    static BigDecimal accumulatedAfter(BigDecimal originalCost, int usefulLifeMonths, long months) {
        if (months <= 0) {
            return BigDecimal.ZERO;
        }
        if (months >= usefulLifeMonths) {
            return originalCost;
        }
        return monthly(originalCost, usefulLifeMonths)
                .multiply(BigDecimal.valueOf(months))
                .min(originalCost);
    }

    /**
     * Khấu hao của tháng {@code period}: hao mòn theo lịch tới hết tháng đó trừ hao mòn đã ghi sổ ({@code accumulated}), không
     * âm. Bằng 0 khi chưa tới tháng bắt đầu khấu hao hoặc đã khấu hao đủ.
     */
    public static BigDecimal amountFor(
            BigDecimal originalCost,
            BigDecimal accumulated,
            int usefulLifeMonths,
            LocalDate depreciationStart,
            YearMonth period) {
        long months = YearMonth.from(depreciationStart).until(period, ChronoUnit.MONTHS) + 1;
        BigDecimal due =
                accumulatedAfter(originalCost, usefulLifeMonths, months).subtract(accumulated);
        return due.signum() > 0 ? due : BigDecimal.ZERO;
    }
}
