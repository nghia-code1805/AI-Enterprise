package vn.mep.finance.internal.payment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.events.SalaryPaid;
import vn.mep.finance.events.SupplierPaymentMade;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.finance.internal.Reversals;
import vn.mep.finance.internal.cash.CashAccount;
import vn.mep.finance.internal.cash.CashAccountRepository;
import vn.mep.finance.internal.cash.CashAccountStatus;
import vn.mep.finance.internal.cash.CashKind;
import vn.mep.finance.internal.payment.PaymentPayroll.Contribution;
import vn.mep.finance.internal.payment.PaymentService.PaymentContent;
import vn.mep.hr.ContributionAmounts;
import vn.mep.hr.HrApi;
import vn.mep.hr.PayMethod;
import vn.mep.hr.PayableKind;
import vn.mep.hr.SalaryPayable;
import vn.mep.masterdata.LegalEntityInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;

/**
 * Luật của phiếu chi trả lương, tạm ứng, bảo hiểm, thuế (ADR 0059). {@code hr} giữ số phải trả và mọi phép kiểm "không chi hai lần"; ở đây chỉ có quỹ,
 * số tiền và ngày.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class PayrollPaymentRules {

    private static final int MIN_REASON = 10;

    private final HrApi hr;
    private final CashAccountRepository cashAccounts;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;

    PayrollPaymentRules(
            HrApi hr, CashAccountRepository cashAccounts, MasterDataApi masterData, OrgUnitDirectory orgUnits) {
        this.hr = hr;
        this.cashAccounts = cashAccounts;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
    }

    /** Kiểm nội dung phiếu nháp và trả phần riêng của nó. */
    PaymentPayroll checked(PaymentContent content) {
        requireShape(content);
        requireReferences(content.orgUnitId(), content.cashAccountId());
        PayableKind payableKind = content.kind().payable();
        Contribution contribution = content.contribution();
        if (payableKind != null) {
            UUID payableId = Objects.requireNonNull(content.payableId(), "payableId");
            SalaryPayable payable = hr.salaryPayable(payableKind, payableId)
                    .filter(found -> !found.paid())
                    .orElseThrow(() -> invalid("payableId", "Không có khoản phải trả đang chờ chi này."));
            requireMatches(
                    payable,
                    content.orgUnitId(),
                    content.cashAccountId(),
                    content.amount(),
                    content.docDate(),
                    content.lateReason());
        } else if (contribution != null) {
            requireDue(content.orgUnitId(), contribution);
        }
        return new PaymentPayroll(content.payableId(), content.lateReason(), contribution);
    }

    /** Lúc trình và mỗi lần duyệt: giữ khoản phải trả rồi kiểm lại phiếu với số hiện tại của {@code hr}. */
    void claim(Payment payment) {
        requireReferences(payment.getOrgUnitId(), payment.getCashAccountId());
        PayableKind payableKind = payment.getKind().payable();
        PaymentPayroll payroll = payment.payroll();
        Contribution contribution = payroll.contribution();
        if (payableKind != null) {
            SalaryPayable payable = hr.claimPayable(payableKind, payableId(payroll), payment.requireId());
            requireMatches(
                    payable,
                    payment.getOrgUnitId(),
                    payment.getCashAccountId(),
                    payment.getAmount(),
                    payment.getDocDate(),
                    payroll.lateReason());
        } else if (contribution != null) {
            requireDue(payment.getOrgUnitId(), contribution);
        }
    }

    /** Duyệt đủ cấp. */
    void settle(Payment payment) {
        PayableKind payableKind = payment.getKind().payable();
        PaymentPayroll payroll = payment.payroll();
        Contribution contribution = payroll.contribution();
        if (payableKind != null) {
            hr.settlePayable(payableKind, payableId(payroll), payment.requireId(), payment.getDocDate());
        } else if (contribution != null) {
            hr.settleContributions(
                    legalEntity(payment.getOrgUnitId()),
                    contribution.month(),
                    contribution.amounts(),
                    payment.requireId(),
                    payment.getDocDate());
        }
    }

    /** Phiếu trở về nháp. */
    void release(Payment payment) {
        PayableKind payableKind = payment.getKind().payable();
        if (payableKind != null) {
            hr.releasePayable(payableKind, payableId(payment.payroll()), payment.requireId());
        }
    }

    /** @throws BusinessException {@code NOT_REVERSIBLE} khi {@code hr} đã dùng tới lần chi này */
    void requireReversible(Payment original) {
        hr.paymentReversalProblem(original.requireId()).ifPresent(problem -> {
            throw Reversals.notReversible(problem);
        });
    }

    /** Phiếu đảo {@code reversal} duyệt đủ cấp: {@code hr} ghi việc hoàn lại ở ngày của nó. */
    void reverse(Payment reversal, UUID originalId) {
        hr.reversePayment(
                originalId,
                reversal.requireId(),
                reversal.getDocDate(),
                "Phiếu chi bị đảo bằng phiếu " + reversal.getDocNo());
    }

    SalaryPaid event(Payment payment, CashAccount cashAccount) {
        Contribution contribution = payment.payroll().contribution();
        ContributionAmounts amounts = contribution == null ? ContributionAmounts.ZERO : contribution.amounts();
        return new SalaryPaid(
                SupplierPaymentMade.DOCUMENT_TYPE,
                payment.requireId(),
                payment.getDocNo(),
                payment.getDocDate(),
                payment.getOrgUnitId(),
                payment.getKind().name(),
                payment.getCashAccountId(),
                cashAccount.getLedgerAccountCode(),
                contribution == null ? payment.getAmount() : BigDecimal.ZERO,
                amounts.socialInsurance(),
                amounts.healthInsurance(),
                amounts.unemploymentInsurance(),
                amounts.unionFee(),
                amounts.incomeTax(),
                payment.getAmount());
    }

    /** Trường nào có mặt với loại nào, và năm số nộp cộng đúng số tiền chi. */
    private static void requireShape(PaymentContent content) {
        PaymentKind kind = content.kind();
        List<FieldViolation> violations = new ArrayList<>();
        if (content.supplierId() != null || content.supplierBankAccountId() != null) {
            violations.add(new FieldViolation("supplierId", "Loại phiếu chi này không có nhà cung cấp."));
        }
        if (!content.lines().isEmpty()) {
            violations.add(new FieldViolation("lines", "Loại phiếu chi này không phân bổ vào chứng từ công nợ."));
        }
        if ((kind.payable() != null) != (content.payableId() != null)) {
            violations.add(new FieldViolation("payableId", "Chọn đợt chi lương hoặc tạm ứng đúng với loại phiếu chi."));
        }
        String lateReason = content.lateReason();
        if (lateReason != null && (kind != PaymentKind.SALARY || lateReason.length() < MIN_REASON)) {
            violations.add(new FieldViolation(
                    "lateReason", "Lý do chi muộn chỉ dùng cho phiếu chi lương, ít nhất " + MIN_REASON + " ký tự."));
        }
        Contribution contribution = content.contribution();
        if (kind.isContribution() != (contribution != null)) {
            violations.add(new FieldViolation("contribution", "Tháng và số nộp chỉ có ở phiếu nộp bảo hiểm, thuế."));
        }
        if (contribution != null) {
            ContributionAmounts amounts = contribution.amounts();
            BigDecimal tax = amounts.incomeTax();
            boolean wrongPart = kind == PaymentKind.INSURANCE
                    ? tax.signum() != 0
                    : amounts.total().compareTo(tax) != 0;
            if (wrongPart) {
                violations.add(
                        new FieldViolation("contribution", "Thuế TNCN và bảo hiểm nộp bằng hai phiếu chi khác loại."));
            }
            if (amounts.hasNegative() || !isWhole(amounts)) {
                violations.add(new FieldViolation("contribution", "Số nộp là số VND nguyên không âm."));
            }
            if (amounts.total().compareTo(content.amount()) != 0) {
                violations.add(new FieldViolation("amount", "Số tiền chi phải bằng tổng các số nộp."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Phiếu chi không hợp lệ.", violations);
        }
    }

    private static boolean isWhole(ContributionAmounts amounts) {
        return List.of(
                        amounts.socialInsurance(),
                        amounts.healthInsurance(),
                        amounts.unemploymentInsurance(),
                        amounts.unionFee(),
                        amounts.incomeTax())
                .stream()
                .allMatch(amount -> amount.stripTrailingZeros().scale() <= 0);
    }

    private void requireMatches(
            SalaryPayable payable,
            UUID orgUnitId,
            UUID cashAccountId,
            BigDecimal amount,
            LocalDate docDate,
            @Nullable String lateReason) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!payable.orgUnitId().equals(legalEntity(orgUnitId))) {
            violations.add(new FieldViolation("orgUnitId", "Khoản phải trả thuộc pháp nhân khác."));
        }
        CashKind needed = payable.method() == PayMethod.BANK ? CashKind.BANK : CashKind.CASH;
        if (cashAccounts.findById(cashAccountId).map(CashAccount::getKind).orElse(null) != needed) {
            violations.add(new FieldViolation(
                    "cashAccountId",
                    needed == CashKind.BANK
                            ? "Khoản trả chuyển khoản phải chi từ tài khoản ngân hàng."
                            : "Khoản trả tiền mặt phải chi từ quỹ tiền mặt."));
        }
        if (payable.total().compareTo(amount) != 0) {
            violations.add(new FieldViolation(
                    "amount",
                    "Số tiền chi phải bằng tổng của " + payable.reference() + ": "
                            + payable.total().toPlainString() + "."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    FinanceErrorCode.PAYMENT_INVALID, "Phiếu chi không khớp khoản phải trả.", violations);
        }
        LocalDate payDate = payable.payDate();
        if (payDate != null) {
            requirePayMonth(YearMonth.from(payDate), YearMonth.from(docDate), payable.partlyPaid(), lateReason);
        }
    }

    /** Thuế đã tính theo tháng trả dự kiến; chỉ khi đã chi một phần trong tháng đó thì phần còn lại mới được chi muộn. */
    private static void requirePayMonth(
            YearMonth expected, YearMonth actual, boolean partlyPaid, @Nullable String lateReason) {
        if (actual.equals(expected)) {
            return;
        }
        if (!partlyPaid || actual.isBefore(expected)) {
            throw new BusinessException(
                    FinanceErrorCode.PAYROLL_DATE,
                    "Ngày chi phải trong tháng trả dự kiến " + expected
                            + " của bảng lương, vì thuế đã tính theo tháng đó.",
                    List.of(new FieldViolation("docDate", "Chọn ngày trong tháng " + expected + ".")));
        }
        if (lateReason == null) {
            throw new BusinessException(
                    FinanceErrorCode.PAYROLL_DATE,
                    "Chi phần còn lại sau tháng trả dự kiến " + expected + " cần nêu lý do.",
                    List.of(new FieldViolation("lateReason", "Nêu lý do chi muộn.")));
        }
    }

    private void requireDue(UUID orgUnitId, Contribution contribution) {
        ContributionAmounts due = hr.contributionsDue(legalEntity(orgUnitId), contribution.month());
        if (due.minus(contribution.amounts()).hasNegative()) {
            throw invalid(
                    "contribution",
                    "Vượt số còn phải nộp của tháng " + contribution.month() + " (chỉ tính bảng lương đã ghi sổ).");
        }
    }

    /** Đơn vị và quỹ đang dùng, quỹ cùng đơn vị với phiếu; giữ khóa chia sẻ trên quỹ tới hết transaction. */
    private void requireReferences(UUID orgUnitId, UUID cashAccountId) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(orgUnitId)) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        CashAccount cashAccount = cashAccounts.findForShare(cashAccountId).orElse(null);
        if (cashAccount == null || cashAccount.getStatus() != CashAccountStatus.ACTIVE) {
            violations.add(new FieldViolation("cashAccountId", "Quỹ đã ngừng dùng hoặc không có trong doanh nghiệp."));
        } else if (!cashAccount.getOrgUnitId().equals(orgUnitId)) {
            violations.add(new FieldViolation("cashAccountId", "Quỹ thuộc đơn vị khác với đơn vị lập phiếu."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID, "Phiếu chi có tham chiếu không dùng được.", violations);
        }
    }

    private UUID legalEntity(UUID orgUnitId) {
        return masterData
                .legalEntityOf(orgUnitId)
                .map(LegalEntityInfo::orgUnitId)
                .orElseThrow(() -> new BusinessException(
                        FinanceErrorCode.REFERENCE_INVALID, "Đơn vị lập phiếu không thuộc pháp nhân nào."));
    }

    private static UUID payableId(PaymentPayroll payroll) {
        return Objects.requireNonNull(payroll.payableId(), "payableId");
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                FinanceErrorCode.PAYMENT_INVALID,
                "Phiếu chi không hợp lệ.",
                List.of(new FieldViolation(field, message)));
    }
}
