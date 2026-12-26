package vn.mep.platform.kernel;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Ngày và lý do của một phiếu đảo, đã kiểm (ADR 0067). */
public record ReversalRequest(LocalDate docDate, String reason) {

    private static final int MIN_REASON = 10;
    private static final int MAX_REASON = 500;

    /**
     * Kiểm thân yêu cầu đảo {@code original}; ngày trống là hôm nay.
     *
     * @throws BusinessException {@code VALIDATION} khi lý do ngoài 10–500 ký tự hoặc ngày trước ngày chứng từ gốc
     */
    public static ReversalRequest of(
            DocumentEntity original, @Nullable LocalDate docDate, @Nullable String reason, Clock clock) {
        LocalDate date = docDate == null ? LocalDate.now(clock) : docDate;
        String text = reason == null ? "" : reason.strip();
        if (text.length() < MIN_REASON || text.length() > MAX_REASON) {
            throw invalid("reason", "Lý do đảo dài từ " + MIN_REASON + " đến " + MAX_REASON + " ký tự.");
        }
        if (date.isBefore(original.getDocDate())) {
            throw invalid("docDate", "Ngày phiếu đảo không trước ngày phiếu gốc " + original.getDocDate() + ".");
        }
        return new ReversalRequest(date, text);
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                CommonErrorCode.VALIDATION,
                "Yêu cầu đảo phiếu không hợp lệ.",
                List.of(new FieldViolation(field, message)));
    }
}
