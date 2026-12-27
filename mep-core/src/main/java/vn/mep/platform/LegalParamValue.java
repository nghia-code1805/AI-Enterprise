package vn.mep.platform;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * Một tham số pháp lý đang có hiệu lực ở một ngày ({@code plt.legal_param}, ADR 0006 và 0027), do
 * {@link PlatformApi#legalParam} trả về. Module nghiệp vụ dùng giá trị này, không viết số của luật vào code; phiếu lương và
 * chứng từ cần tính lại đúng số cũ thì lưu bản chụp của chính record này ({@code key}, {@code region}, {@code value},
 * {@code effectiveFrom}, {@code sourceDoc}).
 *
 * @param key           khóa tham số, ví dụ {@code pit.deduction.self}
 * @param region        vùng áp dụng (lương tối thiểu vùng {@code I}–{@code IV}), {@code null} khi không phân theo vùng
 * @param value         giá trị theo {@code unit}; đã bỏ chữ số 0 thừa ở cuối phần thập phân
 * @param unit          đơn vị của {@code value}
 * @param effectiveFrom ngày bắt đầu hiệu lực của dòng này (gồm cả ngày này)
 * @param effectiveTo   ngày cuối còn hiệu lực, {@code null} khi chưa có hạn
 * @param sourceDoc     văn bản pháp luật làm căn cứ
 */
public record LegalParamValue(
        String key,
        @Nullable String region,
        BigDecimal value,
        Unit unit,
        LocalDate effectiveFrom,
        @Nullable LocalDate effectiveTo,
        String sourceDoc) {

    /** Đơn vị của giá trị tham số. */
    @Schema(name = "LegalParamUnit")
    public enum Unit {

        /** Phần trăm: {@code 8} nghĩa là 8% (đưa thẳng vào {@code Amounts.vndPercentOf} làm {@code ratePercent}). */
        PERCENT,

        /** Số tiền đồng (VND). */
        VND,

        /** Số lần (ví dụ trần lương đóng bảo hiểm là 20 lần mức tham chiếu). */
        MULTIPLE,

        /** Số giờ (ví dụ giới hạn làm thêm mỗi tháng). */
        HOURS,

        /** Số ngày (ví dụ số ngày không hưởng lương làm tháng đó không đóng bảo hiểm). */
        DAYS,

        /** Số năm (ví dụ số năm được chuyển lỗ). */
        YEARS
    }
}
