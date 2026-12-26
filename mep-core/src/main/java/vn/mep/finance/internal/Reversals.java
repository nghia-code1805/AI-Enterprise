package vn.mep.finance.internal;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.finance.ManualClearings;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.FieldViolation;

/** Luật chung của việc đảo phiếu thu và phiếu chi (ADR 0067). */
@Component
public class Reversals {

    private static final int MIN_REASON = 10;
    private static final int MAX_REASON = 500;

    private final ManualClearings clearings;
    private final Clock clock;

    Reversals(ManualClearings clearings, Clock clock) {
        this.clearings = clearings;
        this.clock = clock;
    }

    /** Ngày và lý do của phiếu đảo đã chuẩn hóa. */
    public record Request(LocalDate docDate, String reason) {}

    /**
     * Kiểm thân yêu cầu; ngày trống là hôm nay.
     *
     * @throws BusinessException {@code VALIDATION} khi lý do ngoài 10–500 ký tự hoặc ngày trước ngày phiếu gốc
     */
    public Request checked(DocumentEntity original, @Nullable LocalDate docDate, @Nullable String reason) {
        LocalDate date = docDate == null ? LocalDate.now(clock) : docDate;
        String text = reason == null ? "" : reason.strip();
        if (text.length() < MIN_REASON || text.length() > MAX_REASON) {
            throw invalid("reason", "Lý do đảo dài từ " + MIN_REASON + " đến " + MAX_REASON + " ký tự.");
        }
        if (date.isBefore(original.getDocDate())) {
            throw invalid("docDate", "Ngày phiếu đảo không trước ngày phiếu gốc " + original.getDocDate() + ".");
        }
        return new Request(date, text);
    }

    /**
     * Phiếu gốc đã ghi sổ, không phải phiếu đảo và công nợ của nó không bị khớp tay. Gọi lúc lập, lúc trình và mỗi lần duyệt phiếu đảo;
     * bộ hạch toán còn kiểm lần cuối dưới khóa.
     *
     * @throws BusinessException {@code NOT_REVERSIBLE}
     */
    public void requireReversible(DocumentEntity original) {
        if (original.getStatus() != DocumentStatus.POSTED) {
            throw notReversible("Chỉ đảo được phiếu đã ghi sổ.");
        }
        if (original.getReversalOfId() != null) {
            throw notReversible("Phiếu " + original.getDocNo() + " là phiếu đảo; không đảo phiếu đảo.");
        }
        List<UUID> manual = clearings.activeOf(original.documentType(), original.requireId());
        if (!manual.isEmpty()) {
            throw notReversible(
                    "Tiền của phiếu " + original.getDocNo() + " đang được khớp tay hoặc bù trừ với công nợ khác ("
                            + manual.stream().map(UUID::toString).collect(Collectors.joining(", "))
                            + "). Hủy lần khớp đó trước.");
        }
    }

    public static BusinessException notReversible(String detail) {
        return new BusinessException(FinanceErrorCode.NOT_REVERSIBLE, detail);
    }

    public static BusinessException alreadyReversed(DocumentEntity original, UUID reversalId) {
        return new BusinessException(
                FinanceErrorCode.ALREADY_REVERSED,
                "Phiếu " + original.getDocNo() + " đã có phiếu đảo " + reversalId + ".");
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                CommonErrorCode.VALIDATION,
                "Yêu cầu đảo phiếu không hợp lệ.",
                List.of(new FieldViolation(field, message)));
    }
}
