package vn.mep.finance.internal.receipt;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.finance.internal.cash.CashAccount;
import vn.mep.finance.internal.cash.CashAccountRepository;
import vn.mep.finance.internal.cash.CashAccountStatus;
import vn.mep.finance.internal.cash.CashKind;
import vn.mep.finance.internal.receipt.ReceiptService.ReceiptContent;
import vn.mep.hr.HrApi;
import vn.mep.hr.SalaryReturn;
import vn.mep.masterdata.LegalEntityInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;

/** Luật của phiếu thu hoàn lương (ADR 0067). {@code hr} giữ các khoản bị trả lại và việc "không thu hai lần"; ở đây chỉ có quỹ, số tiền và ngày. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class SalaryReturnRules {

    private final HrApi hr;
    private final CashAccountRepository cashAccounts;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;

    SalaryReturnRules(
            HrApi hr, CashAccountRepository cashAccounts, MasterDataApi masterData, OrgUnitDirectory orgUnits) {
        this.hr = hr;
        this.cashAccounts = cashAccounts;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
    }

    /**
     * Kiểm nội dung phiếu nháp và chép các khoản theo thứ tự người lập chọn.
     *
     * @throws BusinessException {@code VALIDATION}, {@code REFERENCE_INVALID}, {@code RECEIPT_INVALID}
     */
    List<ReceiptSalaryLine.Content> checked(ReceiptContent content) {
        List<FieldViolation> violations = new ArrayList<>();
        if (content.customerId() != null) {
            violations.add(new FieldViolation("customerId", "Phiếu thu hoàn lương không có khách hàng."));
        }
        if (!content.lines().isEmpty()) {
            violations.add(new FieldViolation("lines", "Phiếu thu hoàn lương không phân bổ vào chứng từ công nợ."));
        }
        List<UUID> ids = content.salaryReturnIds();
        if (ids.isEmpty() || new HashSet<>(ids).size() != ids.size()) {
            violations.add(
                    new FieldViolation("salaryReturnIds", "Chọn ít nhất một khoản bị trả lại, mỗi khoản một lần."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Phiếu thu không hợp lệ.", violations);
        }
        Map<UUID, SalaryReturn> found = new HashMap<>();
        hr.salaryReturns(ids).forEach(item -> found.put(item.payoutLineId(), item));
        for (int i = 0; i < ids.size(); i++) {
            SalaryReturn item = found.get(ids.get(i));
            if (item == null || item.receiptId() != null) {
                violations.add(new FieldViolation(
                        "salaryReturnIds[" + i + "]", "Không có khoản trả lại đang chờ phiếu thu này."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    FinanceErrorCode.RECEIPT_INVALID, "Phiếu thu chọn khoản không còn chờ thu.", violations);
        }
        requireMatches(
                List.copyOf(found.values()),
                content.orgUnitId(),
                content.cashAccountId(),
                content.amount(),
                content.docDate());
        return ids.stream()
                .map(id -> {
                    SalaryReturn item = Objects.requireNonNull(found.get(id));
                    return new ReceiptSalaryLine.Content(id, item.payrollNo(), item.accountSuffix(), item.amount());
                })
                .toList();
    }

    /** Lúc trình và mỗi lần duyệt: giữ các khoản rồi kiểm lại phiếu với số hiện tại của {@code hr}. */
    void claim(Receipt receipt) {
        List<UUID> ids = receipt.sortedSalaryLines().stream()
                .map(ReceiptSalaryLine::getPayoutLineId)
                .toList();
        requireMatches(
                hr.claimSalaryReturns(ids, receipt.requireId()),
                receipt.getOrgUnitId(),
                receipt.getCashAccountId(),
                receipt.getAmount(),
                receipt.getDocDate());
    }

    /** Phiếu {@code receiptId} về nháp hoặc vừa bị đảo. */
    void release(UUID receiptId) {
        hr.releaseSalaryReturns(receiptId);
    }

    private void requireMatches(
            List<SalaryReturn> items, UUID orgUnitId, UUID cashAccountId, BigDecimal amount, LocalDate docDate) {
        List<FieldViolation> references = new ArrayList<>();
        if (!orgUnits.existsActive(orgUnitId)) {
            references.add(new FieldViolation("orgUnitId", "Đơn vị đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        CashAccount cashAccount = cashAccounts.findForShare(cashAccountId).orElse(null);
        if (cashAccount == null || cashAccount.getStatus() != CashAccountStatus.ACTIVE) {
            references.add(new FieldViolation("cashAccountId", "Quỹ đã ngừng dùng hoặc không có trong doanh nghiệp."));
        } else if (!cashAccount.getOrgUnitId().equals(orgUnitId)) {
            references.add(new FieldViolation("cashAccountId", "Quỹ thuộc đơn vị khác với đơn vị lập phiếu."));
        } else if (cashAccount.getKind() != CashKind.BANK) {
            references.add(new FieldViolation("cashAccountId", "Tiền ngân hàng trả lại phải vào tài khoản ngân hàng."));
        }
        if (!references.isEmpty()) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID, "Phiếu thu có tham chiếu không dùng được.", references);
        }
        List<FieldViolation> violations = new ArrayList<>();
        UUID legalEntity = masterData
                .legalEntityOf(orgUnitId)
                .map(LegalEntityInfo::orgUnitId)
                .orElse(null);
        if (items.stream().anyMatch(item -> !item.orgUnitId().equals(legalEntity))) {
            violations.add(new FieldViolation("orgUnitId", "Có khoản lương thuộc pháp nhân khác."));
        }
        BigDecimal total = items.stream().map(SalaryReturn::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(amount) != 0) {
            violations.add(new FieldViolation(
                    "amount", "Số tiền thu phải bằng tổng các khoản đã chọn: " + total.toPlainString() + "."));
        }
        if (items.stream().anyMatch(item -> item.returnedOn().isAfter(docDate))) {
            violations.add(new FieldViolation("docDate", "Ngày phiếu thu không trước ngày ngân hàng trả lại."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    FinanceErrorCode.RECEIPT_INVALID, "Phiếu thu không khớp các khoản lương bị trả lại.", violations);
        }
    }
}
