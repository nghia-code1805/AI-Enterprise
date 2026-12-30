package vn.mep.finance.internal.bank;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.contracts.integration.BankStatementFetchRequest;
import vn.mep.contracts.integration.IntegrationJobTypes;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.finance.internal.cash.CashAccount;
import vn.mep.finance.internal.cash.CashAccountRepository;
import vn.mep.finance.internal.cash.CashAccountStatus;
import vn.mep.finance.internal.cash.CashKind;
import vn.mep.finance.internal.cash.CashScopes;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.IntegrationJobs;
import vn.mep.platform.kernel.TextSearch;

/**
 * Yêu cầu lấy sao kê từ ngân hàng (thiết kế GĐ 5 lát 2 mục 6): ghi yêu cầu và một việc tích hợp cùng transaction, core-worker gửi sang cổng
 * tích hợp, {@link BankStatementFetchHandler} nhập kết quả. Chỉ đọc ở phía ngân hàng nên yêu cầu lại bao nhiêu lần cũng được; sao kê trùng
 * bị chặn lúc nhập.
 */
@Service
public class BankStatementRequestService {

    static final String TOPIC = "fin.bank_statement_request";

    static final String SOURCE_TYPE = "BANK_STATEMENT_REQUEST";

    /** Số ngày tối đa của một lần lấy. */
    static final int MAX_DAYS = 31;

    private static final String READ = "finance.bank-statement:read";
    private static final String CASH_ACCOUNT = "cashAccountId";

    private final BankStatementRequestRepository requests;
    private final CashAccountRepository cashAccounts;
    private final CashScopes scopes;
    private final IntegrationJobs jobs;
    private final PlatformApi platform;
    private final Clock clock;

    BankStatementRequestService(
            BankStatementRequestRepository requests,
            CashAccountRepository cashAccounts,
            CashScopes scopes,
            IntegrationJobs jobs,
            PlatformApi platform,
            Clock clock) {
        this.requests = requests;
        this.cashAccounts = cashAccounts;
        this.scopes = scopes;
        this.jobs = jobs;
        this.platform = platform;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('finance.bank-statement:read')")
    @Transactional(readOnly = true)
    public Page<BankStatementRequest> page(@Nullable UUID cashAccountId, Pageable pageable) {
        return requests.findAll(
                scopes.<BankStatementRequest>in(READ, CASH_ACCOUNT).and(TextSearch.equal(CASH_ACCOUNT, cashAccountId)),
                pageable);
    }

    @PreAuthorize("hasAuthority('finance.bank-statement:read')")
    @Transactional(readOnly = true)
    public BankStatementRequest get(UUID id) {
        return requests.findById(id)
                .filter(request ->
                        scopes.visible(READ, request.getCashAccountId()).isPresent())
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy yêu cầu lấy sao kê " + id));
    }

    /**
     * Yêu cầu lấy sao kê của một quỹ ngân hàng. Khoảng ngày phải đã qua hết: sao kê của ngày đang chạy còn thiếu giao dịch.
     *
     * @throws BusinessException {@code VALIDATION}, {@code REFERENCE_INVALID}
     */
    @PreAuthorize("hasAuthority('finance.bank-statement:create')")
    @Transactional
    public BankStatementRequest request(UUID cashAccountId, LocalDate from, LocalDate to) {
        scopes.requireWrite("finance.bank-statement:create", cashAccountId);
        requirePeriod(from, to);
        CashAccount cash = cashAccounts
                .findForShare(cashAccountId)
                .orElseThrow(() -> new BusinessException(
                        FinanceErrorCode.REFERENCE_INVALID, "Tài khoản ngân hàng không có trong doanh nghiệp"));
        if (cash.getKind() != CashKind.BANK || cash.getStatus() != CashAccountStatus.ACTIVE) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID,
                    "Chỉ lấy sao kê của tài khoản ngân hàng đang dùng (quỹ \"" + cash.getName() + "\" không phải)");
        }
        String accountNo = cash.getBankAccountNo();
        if (accountNo == null || accountNo.isBlank()) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID,
                    "Quỹ \"" + cash.getName() + "\" chưa khai số tài khoản ngân hàng");
        }
        BankStatementRequest request = requests.saveAndFlush(new BankStatementRequest(cashAccountId, from, to));
        jobs.create(
                IntegrationJobTypes.BANK_STATEMENT_FETCH,
                SOURCE_TYPE,
                request.requireId(),
                new BankStatementFetchRequest(cashAccountId, cash.getBankName(), accountNo, from, to));
        platform.notifyChange(TOPIC, request.requireId());
        return request;
    }

    private void requirePeriod(LocalDate from, LocalDate to) {
        List<FieldViolation> violations = new ArrayList<>();
        if (from.isAfter(to)) {
            violations.add(new FieldViolation("periodTo", "Ngày cuối phải không trước ngày đầu."));
        } else if (ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
            violations.add(new FieldViolation("periodTo", "Mỗi lần lấy tối đa " + MAX_DAYS + " ngày."));
        }
        if (!to.isBefore(LocalDate.now(clock))) {
            violations.add(new FieldViolation("periodTo", "Chỉ lấy được tới hết ngày hôm qua."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Khoảng ngày không hợp lệ.", violations);
        }
    }
}
