package vn.mep.accounting.internal;

import java.util.List;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/** Lý do một chứng từ chưa đảo được, nêu hết một lần ({@code NOT_REVERSIBLE}). */
public final class ReversalProblems {

    private ReversalProblems() {}

    /** @throws BusinessException {@code NOT_REVERSIBLE} khi có ít nhất một lý do */
    public static void requireNone(List<String> problems) {
        if (!problems.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.NOT_REVERSIBLE,
                    String.join(" ", problems),
                    problems.stream()
                            .map(problem -> new FieldViolation("reversal", problem))
                            .toList());
        }
    }
}
