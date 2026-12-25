package vn.mep.finance.internal.bank;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.finance.internal.FinanceLocks;
import vn.mep.finance.internal.cash.CashAccount;
import vn.mep.finance.internal.cash.CashAccountRepository;
import vn.mep.finance.internal.cash.CashAccountStatus;
import vn.mep.finance.internal.cash.CashKind;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Nhập một sao kê, dùng chung cho sao kê gõ tay, nạp từ tệp và lấy từ ngân hàng. Không kiểm quyền và không mở transaction: bên gọi đã làm.
 * <p>
 * Cố ý <b>không</b> có {@code @Transactional}, và mọi {@link BusinessException} ném ra trước lệnh ghi đầu tiên: {@link BankStatementFetchHandler}
 * bắt lỗi để ghi vào yêu cầu trong cùng transaction, mà lỗi đi qua proxy {@code @Transactional} thì đánh dấu cả transaction phải rollback.
 */
@Component
class BankStatementImporter {

    static final String LOCK = "fin.bank_statement";

    /** Số dòng tối đa của một sao kê (thân yêu cầu tối đa 1 MiB, ADR 0014). */
    static final int MAX_LINES = 2000;

    private final BankStatementRepository statements;
    private final BankStatementLineRepository lines;
    private final CashAccountRepository cashAccounts;
    private final FinanceLocks locks;
    private final PlatformApi platform;
    private final JdbcClient jdbc;

    BankStatementImporter(
            BankStatementRepository statements,
            BankStatementLineRepository lines,
            CashAccountRepository cashAccounts,
            FinanceLocks locks,
            PlatformApi platform,
            JdbcClient jdbc) {
        this.statements = statements;
        this.lines = lines;
        this.cashAccounts = cashAccounts;
        this.locks = locks;
        this.platform = platform;
        this.jdbc = jdbc;
    }

    /**
     * @throws BusinessException {@code REFERENCE_INVALID}, {@code VALIDATION}, {@code STATEMENT_INVALID}, {@code STATEMENT_DUPLICATE}
     */
    BankStatement importStatement(BankStatementImport request) {
        locks.lock(LOCK);
        CashAccount cash = cashAccounts
                .findForShare(request.cashAccountId())
                .orElseThrow(() -> new BusinessException(
                        FinanceErrorCode.REFERENCE_INVALID, "Tài khoản ngân hàng không có trong doanh nghiệp"));
        if (cash.getKind() != CashKind.BANK || cash.getStatus() != CashAccountStatus.ACTIVE) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID,
                    "Sao kê chỉ nhập cho tài khoản ngân hàng đang dùng (quỹ \"" + cash.getName() + "\" không phải)");
        }
        validateShape(request);
        BigDecimal net = BigDecimal.ZERO;
        Set<String> refs = new HashSet<>();
        for (BankStatementImport.Line line : request.lines()) {
            net = line.direction() == BankDirection.IN ? net.add(line.amount()) : net.subtract(line.amount());
            String ref = line.bankRef();
            if (ref != null && !refs.add(ref)) {
                throw new BusinessException(
                        FinanceErrorCode.STATEMENT_INVALID,
                        "Số tham chiếu ngân hàng \"" + ref + "\" xuất hiện hai lần trong sao kê");
            }
        }
        BigDecimal expected = request.openingBalance().add(net);
        if (expected.compareTo(request.closingBalance()) != 0) {
            throw new BusinessException(
                    FinanceErrorCode.STATEMENT_INVALID,
                    "Số dư cuối kỳ " + request.closingBalance().toPlainString()
                            + " không khớp số dư đầu kỳ cộng tiền vào trừ tiền ra (" + expected.toPlainString() + ")");
        }
        String fileSha256 = request.fileSha256();
        if (fileSha256 != null && statements.existsByCashAccountIdAndFileSha256(request.cashAccountId(), fileSha256)) {
            throw new BusinessException(
                    FinanceErrorCode.STATEMENT_DUPLICATE, "Tệp này đã được nạp cho tài khoản ngân hàng này");
        }
        if (request.source() != BankStatementImport.Source.TYPED) {
            requireClearPeriod(request);
        }
        if (statements.existsByCashAccountIdAndStatementNoIgnoreCase(request.cashAccountId(), request.statementNo())) {
            throw new BusinessException(
                    FinanceErrorCode.STATEMENT_DUPLICATE,
                    "Sao kê số \"" + request.statementNo() + "\" của tài khoản này đã được nhập");
        }
        if (!refs.isEmpty()) {
            List<String> known = jdbc.sql("""
                            select distinct l.bank_ref from fin.bank_statement_line l
                            join fin.bank_statement s on s.tenant_id = l.tenant_id and s.id = l.statement_id
                            where s.cash_account_id = :cash and l.bank_ref in (:refs)
                            order by l.bank_ref limit 5
                            """)
                    .param("cash", request.cashAccountId())
                    .param("refs", List.copyOf(refs))
                    .query(String.class)
                    .list();
            if (!known.isEmpty()) {
                throw new BusinessException(
                        FinanceErrorCode.STATEMENT_DUPLICATE,
                        "Giao dịch có số tham chiếu " + String.join(", ", known)
                                + " đã có ở sao kê đã nhập của tài khoản này");
            }
        }
        BankStatement statement = statements.saveAndFlush(new BankStatement(
                request.cashAccountId(),
                request.statementNo(),
                request.periodFrom(),
                request.periodTo(),
                request.openingBalance(),
                request.closingBalance(),
                request.fileSha256()));
        List<BankStatementLine> saved = new ArrayList<>(request.lines().size());
        int lineNo = 1;
        for (BankStatementImport.Line line : request.lines()) {
            saved.add(new BankStatementLine(
                    statement.requireId(),
                    lineNo++,
                    line.txDate(),
                    line.direction(),
                    line.amount(),
                    line.description(),
                    line.bankRef()));
        }
        lines.saveAllAndFlush(saved);
        platform.notifyChange(BankStatementService.TOPIC, statement.requireId());
        return statement;
    }

    /** Có giao dịch thiếu số tham chiếu thì kỳ không được chồng lên sao kê đã nhập: không biết giao dịch nào đã có. */
    private void requireClearPeriod(BankStatementImport request) {
        boolean missingRef = request.lines().stream().anyMatch(line -> line.bankRef() == null);
        jdbc.sql("""
                        select s.statement_no from fin.bank_statement s
                        where s.cash_account_id = :cash and s.period_from <= :to and s.period_to >= :from
                          and (:missingRef or exists (select 1 from fin.bank_statement_line l
                               where l.tenant_id = s.tenant_id and l.statement_id = s.id and l.bank_ref is null))
                        order by s.period_from limit 1
                        """)
                .param("cash", request.cashAccountId())
                .param("from", request.periodFrom())
                .param("to", request.periodTo())
                .param("missingRef", missingRef)
                .query(String.class)
                .optional()
                .ifPresent(overlapping -> {
                    throw new BusinessException(
                            FinanceErrorCode.STATEMENT_DUPLICATE,
                            "Kỳ này chồng lên sao kê \"" + overlapping
                                    + "\" mà có giao dịch thiếu số tham chiếu nên không biết giao dịch nào đã nhập. Chọn kỳ"
                                    + " nối tiếp.");
                });
    }

    private static void validateShape(BankStatementImport request) {
        List<FieldViolation> violations = new ArrayList<>();
        if (request.periodFrom().isAfter(request.periodTo())) {
            violations.add(new FieldViolation("periodTo", "Ngày kết thúc kỳ phải không trước ngày bắt đầu."));
        }
        requireWhole("openingBalance", request.openingBalance(), violations);
        requireWhole("closingBalance", request.closingBalance(), violations);
        if (request.lines().isEmpty() || request.lines().size() > MAX_LINES) {
            violations.add(new FieldViolation("lines", "Sao kê phải có từ 1 đến " + MAX_LINES + " dòng."));
        }
        int index = 0;
        for (BankStatementImport.Line line : request.lines()) {
            String prefix = "lines[" + index++ + "].";
            if (line.amount().signum() <= 0) {
                violations.add(new FieldViolation(prefix + "amount", "Số tiền phải lớn hơn 0."));
            }
            requireWhole(prefix + "amount", line.amount(), violations);
            if (line.txDate().isBefore(request.periodFrom()) || line.txDate().isAfter(request.periodTo())) {
                violations.add(new FieldViolation(prefix + "txDate", "Ngày giao dịch nằm ngoài kỳ của sao kê."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Sao kê không hợp lệ.", violations);
        }
    }

    private static void requireWhole(String field, BigDecimal value, List<FieldViolation> violations) {
        if (value.stripTrailingZeros().scale() > 0) {
            violations.add(new FieldViolation(field, "Số tiền VND phải là số nguyên."));
        }
    }
}
