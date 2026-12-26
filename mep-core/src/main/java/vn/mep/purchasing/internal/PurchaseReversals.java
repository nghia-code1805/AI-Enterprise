package vn.mep.purchasing.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.FieldViolation;

/** Luật chung khi đảo chứng từ mua (ADR 0067, 0068). */
public final class PurchaseReversals {

    private PurchaseReversals() {}

    /** Lý do nằm ở chính chứng từ gốc: chưa ghi sổ, hoặc là phiếu đảo. */
    public static List<String> problemsOf(DocumentEntity original) {
        List<String> problems = new ArrayList<>();
        if (original.getReversalOfId() != null) {
            problems.add("Chứng từ này là phiếu đảo; không đảo phiếu đảo.");
        } else if (original.getStatus() != DocumentStatus.POSTED) {
            problems.add("Chỉ đảo được chứng từ đã ghi sổ.");
        }
        return problems;
    }

    /** @throws BusinessException {@code NOT_REVERSIBLE}, mỗi lý do một dòng {@code errors[]} */
    public static void requireNone(List<String> problems) {
        if (!problems.isEmpty()) {
            throw new BusinessException(
                    PurchasingErrorCode.NOT_REVERSIBLE,
                    String.join(" ", problems),
                    problems.stream()
                            .map(problem -> new FieldViolation("reversal", problem))
                            .toList());
        }
    }

    public static BusinessException alreadyReversed(DocumentEntity original, UUID reversalId) {
        return new BusinessException(
                PurchasingErrorCode.ALREADY_REVERSED,
                "Chứng từ " + original.getDocNo() + " đã có phiếu đảo " + reversalId + ".");
    }
}
