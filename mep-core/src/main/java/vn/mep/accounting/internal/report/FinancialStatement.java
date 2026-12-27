package vn.mep.accounting.internal.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một báo cáo tài chính đã tính (ADR 0043): hai cột số (kỳ này và cột so sánh), nhãn chính thức hay số liệu tạm, và cảnh báo.
 *
 * @param official mọi kỳ trong khoảng báo cáo đã khóa
 */
public record FinancialStatement(
        FinancialStatementForm form,
        String formCode,
        String title,
        @Nullable String companyName,
        LocalDate from,
        LocalDate to,
        String currentLabel,
        String previousLabel,
        boolean official,
        List<FinancialStatementLine> lines,
        List<FinancialStatementWarning> warnings) {

    public FinancialStatement {
        lines = List.copyOf(lines);
        warnings = List.copyOf(warnings);
    }

    /**
     * Một chỉ tiêu. Dòng tiêu đề có {@code code} rỗng và không có số.
     *
     * @param level cấp lùi đầu dòng: 0 phần, 1 nhóm, 2 chỉ tiêu, 3 chỉ tiêu con
     */
    public record FinancialStatementLine(
            String code,
            String name,
            int level,
            @Nullable BigDecimal current,
            @Nullable BigDecimal previous) {}

    /**
     * Cảnh báo không chặn việc lập báo cáo.
     *
     * @param code {@code UNCLOSED_RESULT}, {@code UNBALANCED}, {@code INTEREST_UNTAGGED}, {@code INCOME_TAX_MISSING} hoặc
     *     {@code UNCLASSIFIED_CASH_FLOW}
     * @param entryIds bút toán liên quan (tối đa 50), rỗng khi không áp dụng
     */
    public record FinancialStatementWarning(String code, String message, List<UUID> entryIds) {
        public FinancialStatementWarning {
            entryIds = List.copyOf(entryIds);
        }
    }
}
