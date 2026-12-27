package vn.mep.finance.internal.payment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.TaxBalances;
import vn.mep.finance.events.SupplierPaymentMade;
import vn.mep.finance.events.TaxPaid;
import vn.mep.finance.internal.cash.CashAccount;
import vn.mep.finance.internal.payment.PaymentService.PaymentContent;
import vn.mep.finance.internal.payment.PaymentService.TaxAllocation;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Luật riêng của phiếu chi nộp thuế (ADR 0071): mỗi dòng một tài khoản thuế và một kỳ, tổng các dòng bằng số chi. Nộp nhiều hơn số còn phải nộp chỉ
 * cảnh báo, vì sổ cái có thể chưa ghi kịp số thuế của kỳ.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class TaxPaymentRules {

    static final int MAX_LINES = 20;

    private static final int MAX_ACCOUNT_LENGTH = 20;

    private final PaymentReferences references;
    private final TaxBalances balances;
    private final JdbcClient jdbc;

    TaxPaymentRules(PaymentReferences references, TaxBalances balances, JdbcClient jdbc) {
        this.references = references;
        this.balances = balances;
        this.jdbc = jdbc;
    }

    /**
     * Số còn phải nộp của một tài khoản thuế tới hết kỳ.
     *
     * @param heldAmount      phần phiếu nộp thuế khác đang chờ duyệt hoặc chờ ghi sổ
     * @param availableAmount số còn nộp được mà không thừa
     */
    record Due(
            TaxType taxType,
            String accountCode,
            BigDecimal dueAmount,
            BigDecimal heldAmount,
            BigDecimal availableAmount) {}

    record Dues(TaxPeriod period, List<Due> dues, BigDecimal undeductedVat) {}

    /**
     * Kiểm dạng và tham chiếu của phiếu nháp; trả các dòng đã chuẩn hóa.
     *
     * @throws BusinessException {@code VALIDATION}, {@code REFERENCE_INVALID}
     */
    List<PaymentTaxLine.Content> checked(PaymentContent content) {
        List<FieldViolation> violations = new ArrayList<>();
        if (content.supplierId() != null || content.supplierBankAccountId() != null) {
            violations.add(new FieldViolation("supplierId", "Phiếu nộp thuế không có nhà cung cấp."));
        }
        if (!content.lines().isEmpty()) {
            violations.add(new FieldViolation("lines", "Phiếu nộp thuế không phân bổ vào chứng từ công nợ."));
        }
        if (content.payableId() != null || content.lateReason() != null || content.contribution() != null) {
            violations.add(new FieldViolation("kind", "Phiếu nộp thuế không mang khoản lương hay khoản nộp bảo hiểm."));
        }
        List<TaxAllocation> given = content.taxLines();
        if (given.isEmpty() || given.size() > MAX_LINES) {
            violations.add(new FieldViolation("taxLines", "Phiếu nộp thuế có từ 1 đến " + MAX_LINES + " dòng."));
        }
        List<PaymentTaxLine.Content> lines = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < given.size(); i++) {
            TaxAllocation line = given.get(i);
            String field = "taxLines[" + i + "]";
            String account = accountOf(line);
            if (!account.startsWith(line.taxType().account()) || account.length() > MAX_ACCOUNT_LENGTH) {
                violations.add(new FieldViolation(
                        field + ".accountCode",
                        "Tài khoản của loại thuế này phải bắt đầu bằng "
                                + line.taxType().account() + "."));
            }
            if (TaxPeriod.parse(line.period()).isEmpty()) {
                violations.add(new FieldViolation(
                        field + ".period", "Kỳ thuế ghi dạng 2026-06 (tháng), 2026-Q2 (quý) hoặc 2026 (năm)."));
            }
            if (!seen.add(account + ":" + line.period())) {
                violations.add(new FieldViolation(field + ".period", "Tài khoản và kỳ này đã có ở dòng khác."));
            }
            if (!PaymentService.isPositiveVnd(line.amount())) {
                violations.add(new FieldViolation(field + ".amount", "Số nộp là số VND nguyên dương."));
            }
            lines.add(new PaymentTaxLine.Content(line.taxType(), account, line.period(), line.amount()));
        }
        BigDecimal total = given.stream().map(TaxAllocation::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(content.amount()) != 0) {
            violations.add(new FieldViolation("amount", "Số tiền chi phải bằng tổng các dòng thuế."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Phiếu chi không hợp lệ.", violations);
        }
        references.require(content.orgUnitId(), content.cashAccountId());
        return lines;
    }

    /** Lúc trình và mỗi lần duyệt. */
    void requireUsable(Payment payment) {
        references.require(payment.getOrgUnitId(), payment.getCashAccountId());
    }

    /**
     * Số còn phải nộp của một kỳ, để chọn khi lập phiếu.
     *
     * @throws BusinessException {@code INVALID_PARAMETER}
     */
    Dues dues(String periodCode) {
        TaxPeriod period = TaxPeriod.parse(periodCode)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.INVALID_PARAMETER,
                        "Kỳ thuế không hợp lệ.",
                        List.of(new FieldViolation(
                                "period", "Kỳ thuế ghi dạng 2026-06 (tháng), 2026-Q2 (quý) hoặc 2026 (năm)."))));
        Map<String, BigDecimal> held = heldByOthers(null);
        List<Due> dues = new ArrayList<>();
        for (TaxBalances.Due due : balances.duesAt(period.end())) {
            TaxType.ofAccount(due.accountCode()).ifPresent(type -> {
                BigDecimal amount = due.amount().max(BigDecimal.ZERO);
                BigDecimal waiting = held.getOrDefault(due.accountCode(), BigDecimal.ZERO);
                dues.add(new Due(
                        type,
                        due.accountCode(),
                        amount,
                        waiting,
                        amount.subtract(waiting).max(BigDecimal.ZERO)));
            });
        }
        return new Dues(period, dues, balances.undeductedVat(period.end()));
    }

    /** Dòng nộp thừa, và kỳ thuế GTGT chưa khấu trừ đầu vào. */
    List<String> warningsOf(Payment payment) {
        List<PaymentTaxLine> lines = payment.sortedTaxLines();
        Map<String, BigDecimal> held = heldByOthers(payment.requireId());
        Map<LocalDate, Map<String, BigDecimal>> duesByEnd = new HashMap<>();
        List<String> warnings = new ArrayList<>();
        Set<LocalDate> vatPeriods = new HashSet<>();
        for (PaymentTaxLine line : lines) {
            String account = line.getAccountCode();
            LocalDate end = TaxPeriod.of(line.getPeriod()).end();
            BigDecimal due = duesByEnd
                    .computeIfAbsent(end, this::duesAt)
                    .getOrDefault(account, BigDecimal.ZERO)
                    .max(BigDecimal.ZERO);
            BigDecimal left =
                    due.subtract(held.getOrDefault(account, BigDecimal.ZERO)).max(BigDecimal.ZERO);
            // Số còn phải nộp là lũy kế nên cộng cả dòng của kỳ trước trên cùng phiếu.
            BigDecimal excess = paidUpTo(lines, account, end).subtract(left);
            if (excess.signum() > 0) {
                warnings.add(
                        "Dòng " + line.getLineNo() + ": nộp thừa " + excess.toPlainString() + " đồng so với số còn "
                                + left.toPlainString() + " đồng phải nộp của tài khoản " + account + " tới hết kỳ "
                                + line.getPeriod() + ".");
            }
            if (line.getTaxType() == TaxType.VAT && vatPeriods.add(end)) {
                BigDecimal undeducted = balances.undeductedVat(end);
                if (undeducted.signum() > 0) {
                    warnings.add(
                            "Cuối kỳ " + line.getPeriod() + " còn " + undeducted.toPlainString()
                                    + " đồng thuế GTGT đầu vào chưa khấu trừ. Chạy chứng từ khấu trừ thuế của tháng trước khi nộp.");
                }
            }
        }
        return warnings;
    }

    TaxPaid event(Payment payment, CashAccount cashAccount) {
        return new TaxPaid(
                SupplierPaymentMade.DOCUMENT_TYPE,
                payment.requireId(),
                payment.getDocNo(),
                payment.getDocDate(),
                payment.getOrgUnitId(),
                payment.getCashAccountId(),
                cashAccount.getLedgerAccountCode(),
                payment.getAmount(),
                payment.sortedTaxLines().stream()
                        .map(line -> new TaxPaid.TaxLine(
                                line.getTaxType().name(), line.getAccountCode(), line.getPeriod(), line.getAmount()))
                        .toList());
    }

    private Map<String, BigDecimal> duesAt(LocalDate end) {
        Map<String, BigDecimal> dues = new HashMap<>();
        balances.duesAt(end).forEach(due -> dues.put(due.accountCode(), due.amount()));
        return dues;
    }

    private static BigDecimal paidUpTo(List<PaymentTaxLine> lines, String account, LocalDate end) {
        return lines.stream()
                .filter(line -> line.getAccountCode().equals(account)
                        && !TaxPeriod.of(line.getPeriod()).end().isAfter(end))
                .map(PaymentTaxLine::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String accountOf(TaxAllocation line) {
        String account = line.accountCode();
        return account == null || account.isBlank()
                ? line.taxType().account()
                : account.strip().toUpperCase(Locale.ROOT);
    }

    /** Phần các phiếu nộp thuế khác đang chờ duyệt, hoặc đã duyệt mà chưa ghi sổ, theo tài khoản. */
    private Map<String, BigDecimal> heldByOthers(@Nullable UUID exceptPayment) {
        record Held(String accountCode, BigDecimal amount) {}
        Map<String, BigDecimal> held = new HashMap<>();
        jdbc.sql("""
                        select l.account_code, sum(l.amount) as amount
                        from fin.payment p join fin.payment_tax_line l on l.payment_id = p.id
                        where p.reversal_of_id is null and p.status in ('PENDING_APPROVAL', 'APPROVED')
                          and p.id is distinct from cast(:self as uuid)
                        group by l.account_code
                        """)
                .param("self", exceptPayment)
                .query((rs, n) -> new Held(rs.getString(1), rs.getBigDecimal(2)))
                .list()
                .forEach(row -> held.put(row.accountCode(), row.amount()));
        return held;
    }
}
