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
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ReversalRequest;

/** Luật chung của việc đảo phiếu thu và phiếu chi (ADR 0067). */
@Component
public class Reversals {

    private final ManualClearings clearings;
    private final Clock clock;

    Reversals(ManualClearings clearings, Clock clock) {
        this.clearings = clearings;
        this.clock = clock;
    }

    /** @see ReversalRequest#of */
    public ReversalRequest checked(DocumentEntity original, @Nullable LocalDate docDate, @Nullable String reason) {
        return ReversalRequest.of(original, docDate, reason, clock);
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
}
