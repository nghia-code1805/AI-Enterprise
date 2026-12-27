package vn.mep.accounting.internal.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.account.AccountReportTag;
import vn.mep.accounting.internal.disposal.DisposalLedger;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Lập báo cáo tài chính B01, B02, B03 từ sổ cái lúc xem (ADR 0043). Không ghi gì; mọi đọc nằm trong một transaction chỉ đọc nên
 * hai cột cùng thấy một ảnh sổ cái.
 */
@Service
public class FinancialStatementService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final int MAX_ENTRY_IDS = 50;
    private static final List<String> RESULT_CLASSES = List.of("5", "6", "7", "8", "9");

    private final FinancialStatementReader reader;
    private final PlatformApi platform;
    private final DisposalLedger disposals;

    FinancialStatementService(FinancialStatementReader reader, PlatformApi platform, DisposalLedger disposals) {
        this.reader = reader;
        this.platform = platform;
        this.disposals = disposals;
    }

    /**
     * Báo cáo cho các tháng từ {@code from} (ngày đầu tháng) đến {@code to} (ngày cuối tháng) của cùng một năm.
     *
     * @throws BusinessException {@code VALIDATION} khi khoảng ngày không đúng dạng
     */
    @PreAuthorize("hasAuthority('accounting.financial-statement:read')")
    @Transactional(readOnly = true)
    public FinancialStatement read(FinancialStatementForm form, LocalDate from, LocalDate to) {
        return build(form, from, to);
    }

    /** Như {@link #read}, cho việc xuất PDF hoặc Excel. */
    @PreAuthorize("hasAuthority('accounting.financial-statement:export')")
    @Transactional(readOnly = true)
    public FinancialStatement readForExport(FinancialStatementForm form, LocalDate from, LocalDate to) {
        return build(form, from, to);
    }

    private FinancialStatement build(FinancialStatementForm form, LocalDate from, LocalDate to) {
        requireRange(from, to);
        ReportTags tags = reader.tags();
        List<StatementLine> lines = StatementTemplates.of(form);
        List<FinancialStatement.FinancialStatementWarning> warnings = new ArrayList<>();
        Map<String, BigDecimal> current;
        Map<String, BigDecimal> previous;
        String currentLabel;
        String previousLabel;
        switch (form) {
            case B01 -> {
                LocalDate yearOpening = LocalDate.of(from.getYear() - 1, 12, 31);
                current = StatementCalculator.evaluate(lines, balanceColumn(to, tags, warnings));
                previous = StatementCalculator.evaluate(lines, balanceColumn(yearOpening, tags, new ArrayList<>()));
                for (Map<String, BigDecimal> column : List.of(current, previous)) {
                    if (StatementCalculator.require(column, "270").compareTo(StatementCalculator.require(column, "440"))
                            != 0) {
                        warnings.add(new FinancialStatement.FinancialStatementWarning(
                                "UNBALANCED",
                                "Tổng tài sản khác tổng nguồn vốn: có số hiệu chưa được mẫu báo cáo nhận; báo lỗi cho đội phát triển",
                                List.of()));
                        break;
                    }
                }
                currentLabel = form.currentLabel() + " (" + DAY.format(to) + ")";
                previousLabel = form.previousLabel() + " (" + DAY.format(yearOpening.plusDays(1)) + ")";
            }
            case B02 -> {
                current = StatementCalculator.evaluate(lines, turnoverColumn(from, to, tags));
                previous = StatementCalculator.evaluate(
                        lines, turnoverColumn(from.minusYears(1), lastOfPreviousYear(to), tags));
                if (StatementCalculator.require(current, "22").signum() != 0
                        && !tags.anyTagged("635", AccountReportTag.INTEREST)) {
                    warnings.add(new FinancialStatement.FinancialStatementWarning(
                            "INTEREST_UNTAGGED",
                            "Chi phí tài chính có phát sinh nhưng không tài khoản chi tiết nào dưới 635 mang nhãn lãi vay, nên"
                                    + " chỉ tiêu 23 bằng 0",
                            List.of()));
                }
                if (to.getMonthValue() % 3 == 0
                        && StatementCalculator.require(current, "50").signum() > 0
                        && !reader.hasIncomeTaxRun(to)) {
                    warnings.add(new FinancialStatement.FinancialStatementWarning(
                            "INCOME_TAX_MISSING",
                            "Quý có lãi mà chưa có chứng từ thuế thu nhập doanh nghiệp đã ghi sổ, nên lợi nhuận sau thuế có thể"
                                    + " chưa trừ thuế",
                            List.of()));
                }
                currentLabel = form.currentLabel();
                previousLabel = form.previousLabel();
            }
            case B03 -> {
                List<UUID> unclassified = new ArrayList<>();
                current = StatementCalculator.evaluate(lines, cashColumn(from, to, tags, unclassified));
                previous = StatementCalculator.evaluate(
                        lines, cashColumn(from.minusYears(1), lastOfPreviousYear(to), tags, new ArrayList<>()));
                if (!unclassified.isEmpty()) {
                    warnings.add(new FinancialStatement.FinancialStatementWarning(
                            "UNCLASSIFIED_CASH_FLOW",
                            unclassified.size()
                                    + " bút toán có dòng tiền đối ứng tài khoản không có trong bảng phân loại; số của chúng nằm"
                                    + " ở chỉ tiêu 06 hoặc 07",
                            unclassified.subList(0, Math.min(MAX_ENTRY_IDS, unclassified.size()))));
                }
                currentLabel = form.currentLabel();
                previousLabel = form.previousLabel();
            }
            default -> throw new IllegalStateException(form.name());
        }
        List<FinancialStatement.FinancialStatementLine> result = new ArrayList<>();
        for (StatementLine line : lines) {
            result.add(new FinancialStatement.FinancialStatementLine(
                    line.code(),
                    line.name(),
                    line.level(),
                    line.isHeading() ? null : current.get(line.code()),
                    line.isHeading() ? null : previous.get(line.code())));
        }
        return new FinancialStatement(
                form,
                form.formCode(),
                form.title(),
                platform.tenantName(),
                from,
                to,
                currentLabel,
                previousLabel,
                reader.allPeriodsClosed(from.getYear(), from.getMonthValue(), to.getMonthValue()),
                result,
                warnings);
    }

    /** Cột số dư đến {@code asOf}, kèm 421a, 421b theo ADR 0043, mục 5. */
    private StatementCalculator.Column balanceColumn(
            LocalDate asOf, ReportTags tags, List<FinancialStatement.FinancialStatementWarning> warnings) {
        List<LedgerRows.Balance> balances = reader.balances(asOf);
        LocalDate yearStart = LocalDate.of(asOf.getYear(), 1, 1);
        List<LedgerRows.Balance> priorYearEnd = reader.balances(yearStart.minusDays(1));
        BigDecimal carried = StatementCalculator.creditNet(priorYearEnd, List.of("4212"));
        BigDecimal transferred = reader.retainedTransfer(yearStart, asOf);
        BigDecimal unclosed = StatementCalculator.creditNet(balances, RESULT_CLASSES);
        // Phần chưa kết chuyển còn từ năm trước là lợi nhuận năm trước nên thuộc 421a (ADR 0043, mục 5).
        BigDecimal unclosedPrior = StatementCalculator.creditNet(priorYearEnd, RESULT_CLASSES);
        if (unclosed.signum() != 0) {
            warnings.add(new FinancialStatement.FinancialStatementWarning(
                    "UNCLOSED_RESULT",
                    "Còn số dư ở tài khoản doanh thu, chi phí hoặc 911 chưa kết chuyển (" + unclosed.toPlainString()
                            + "); số này được tính vào chỉ tiêu 421a, 421b",
                    List.of()));
        }
        Map<StatementFormula.SpecialKind, BigDecimal> specials = new EnumMap<>(StatementFormula.SpecialKind.class);
        specials.put(
                StatementFormula.SpecialKind.RETAINED_PRIOR,
                StatementCalculator.creditNet(balances, List.of("4211"))
                        .add(carried)
                        .subtract(transferred)
                        .add(unclosedPrior));
        specials.put(
                StatementFormula.SpecialKind.RETAINED_CURRENT,
                StatementCalculator.creditNet(balances, List.of("4212"))
                        .subtract(carried)
                        .add(transferred)
                        .add(unclosed)
                        .subtract(unclosedPrior));
        return new StatementCalculator.Column(balances, List.of(), Map.of(), specials, tags);
    }

    private StatementCalculator.Column turnoverColumn(LocalDate from, LocalDate to, ReportTags tags) {
        List<LedgerRows.Turnover> turnover = new ArrayList<>(reader.turnover(from, to));
        // Lãi hoặc lỗ thanh lý tài sản trình bày theo số thuần: bớt cùng một số ở 711 và 811 (ADR 0070).
        BigDecimal netted = disposals.nettedOtherResult(from, to);
        if (netted.signum() != 0) {
            turnover.add(new LedgerRows.Turnover("711", netted));
            turnover.add(new LedgerRows.Turnover("811", netted.negate()));
        }
        return new StatementCalculator.Column(List.of(), turnover, Map.of(), Map.of(), tags);
    }

    private StatementCalculator.Column cashColumn(
            LocalDate from, LocalDate to, ReportTags tags, List<UUID> unclassified) {
        CashFlowClassifier.Result flows =
                CashFlowClassifier.classify(reader.cashEntryLines(from, to, tags, disposals.cashLines(from, to)), tags);
        unclassified.addAll(flows.unclassifiedEntries());
        BigDecimal opening = StatementCalculator.cash(reader.balances(from.minusDays(1)), tags)
                .add(reader.openingCashMovement(from, to, tags));
        return new StatementCalculator.Column(
                List.of(), List.of(), flows.flows(), Map.of(StatementFormula.SpecialKind.CASH_OPENING, opening), tags);
    }

    /** Cùng ngày năm trước; cuối tháng 2 năm nhuận lùi về 28/02. */
    private static LocalDate lastOfPreviousYear(LocalDate to) {
        LocalDate previous = to.minusYears(1);
        return previous.withDayOfMonth(previous.lengthOfMonth());
    }

    private static void requireRange(LocalDate from, LocalDate to) {
        List<FieldViolation> violations = new ArrayList<>();
        if (from.getDayOfMonth() != 1) {
            violations.add(new FieldViolation("from", "Phải là ngày đầu tháng"));
        }
        if (to.getDayOfMonth() != to.lengthOfMonth()) {
            violations.add(new FieldViolation("to", "Phải là ngày cuối tháng"));
        }
        if (from.getYear() != to.getYear()) {
            violations.add(new FieldViolation("to", "Phải cùng năm tài chính với from"));
        } else if (from.isAfter(to)) {
            violations.add(new FieldViolation("to", "Không được trước from"));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Kỳ báo cáo phải là các tháng liền nhau trong một năm, từ ngày đầu tháng đến ngày cuối tháng",
                    violations);
        }
    }
}
