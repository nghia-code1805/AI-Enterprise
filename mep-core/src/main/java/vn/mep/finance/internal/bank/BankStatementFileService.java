package vn.mep.finance.internal.bank;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.finance.internal.bank.StatementFileReader.Balances;
import vn.mep.finance.internal.bank.StatementFileReader.Problem;
import vn.mep.finance.internal.bank.StatementFileReader.Result;
import vn.mep.finance.internal.cash.CashScopes;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.SheetReader;

/**
 * Nạp sao kê từ tệp ngân hàng xuất ra: đọc theo mẫu của quỹ rồi đi qua đúng {@link BankStatementService#importStatement}, nên mọi luật của
 * sao kê nhập tay vẫn áp dụng.
 */
@Service
public class BankStatementFileService {

    private static final String CREATE = "finance.bank-statement:create";

    private final StatementLayoutRepository layouts;
    private final BankStatementService statements;
    private final CashScopes scopes;

    BankStatementFileService(StatementLayoutRepository layouts, BankStatementService statements, CashScopes scopes) {
        this.layouts = layouts;
        this.statements = statements;
        this.scopes = scopes;
    }

    /** Tệp người dùng tải lên. */
    public record StatementFile(byte[] body, SheetReader.Format format) {}

    /** Thông tin của sao kê không nằm trong tệp; số dư để trống khi tệp có cột số dư. */
    public record FileHeader(
            UUID cashAccountId,
            String statementNo,
            LocalDate periodFrom,
            LocalDate periodTo,
            @Nullable BigDecimal openingBalance,
            @Nullable BigDecimal closingBalance) {}

    /** Sao kê vừa nhập và số giao dịch của nó. */
    public record Imported(BankStatement statement, int lineCount) {}

    /** Đọc thử, không ghi gì. */
    @PreAuthorize("hasAuthority('finance.bank-statement:create')")
    @Transactional(readOnly = true)
    public Result preview(UUID cashAccountId, StatementFile file) {
        scopes.requireWrite(CREATE, cashAccountId);
        return StatementFileReader.read(file.body(), file.format(), columnsOf(cashAccountId));
    }

    /**
     * Đọc tệp rồi nhập thành sao kê.
     *
     * @throws BusinessException {@code STATEMENT_INVALID} kèm mọi chỗ sai của tệp, và các lỗi của {@code importStatement}
     */
    @PreAuthorize("hasAuthority('finance.bank-statement:create')")
    @Transactional
    public Imported importFile(FileHeader header, StatementFile file) {
        scopes.requireWrite(CREATE, header.cashAccountId());
        Result result = StatementFileReader.read(file.body(), file.format(), columnsOf(header.cashAccountId()));
        List<Problem> problems = new ArrayList<>(result.problems());
        for (StatementFileReader.Transaction transaction : result.transactions()) {
            LocalDate date = transaction.line().txDate();
            if (problems.size() < 50 && (date.isBefore(header.periodFrom()) || date.isAfter(header.periodTo()))) {
                problems.add(new Problem(transaction.row(), "ngày giao dịch " + date + " ngoài kỳ của sao kê."));
            }
        }
        if (!problems.isEmpty()) {
            throw new BusinessException(
                    FinanceErrorCode.STATEMENT_INVALID,
                    "Tệp sao kê có " + problems.size() + " chỗ sai; chưa nhập dòng nào.",
                    problems.stream().map(BankStatementFileService::violation).toList());
        }
        Balances balances = balances(header, result);
        BankStatement statement = statements.importStatement(new BankStatementImport(
                header.cashAccountId(),
                header.statementNo(),
                header.periodFrom(),
                header.periodTo(),
                balances.opening(),
                balances.closing(),
                result.transactions().stream()
                        .map(StatementFileReader.Transaction::line)
                        .toList(),
                sha256(file.body()),
                BankStatementImport.Source.FILE));
        return new Imported(statement, result.transactions().size());
    }

    private StatementColumns columnsOf(UUID cashAccountId) {
        return layouts.findByCashAccountId(cashAccountId)
                .map(StatementLayout::columns)
                .orElseThrow(() -> new BusinessException(
                        FinanceErrorCode.REFERENCE_INVALID,
                        "Tài khoản ngân hàng này chưa khai mẫu tệp sao kê; khai ở phần quỹ trước khi nạp tệp"));
    }

    /** Số dư lấy từ tệp nếu có, và số người dùng gửi kèm phải trùng; tệp không có cột số dư thì người dùng phải nhập. */
    private static Balances balances(FileHeader header, Result result) {
        BigDecimal opening = header.openingBalance();
        BigDecimal closing = header.closingBalance();
        if (result.balances().isEmpty()) {
            if (opening == null || closing == null) {
                throw new BusinessException(
                        CommonErrorCode.VALIDATION,
                        "Tệp không có cột số dư nên phải nhập số dư đầu và cuối kỳ.",
                        List.of(new FieldViolation(
                                opening == null ? "openingBalance" : "closingBalance",
                                "Bắt buộc khi mẫu tệp không có cột số dư.")));
            }
            return new Balances(opening, closing);
        }
        return result.balances().stream()
                .filter(found -> (opening == null || opening.compareTo(found.opening()) == 0)
                        && (closing == null || closing.compareTo(found.closing()) == 0))
                .findFirst()
                .orElseThrow(() -> {
                    Balances found = result.balances().get(0);
                    return new BusinessException(
                            FinanceErrorCode.STATEMENT_INVALID,
                            "Số dư nhập kèm khác số dư trên tệp (đầu kỳ "
                                    + found.opening().toPlainString() + ", cuối kỳ "
                                    + found.closing().toPlainString() + ")");
                });
    }

    static FieldViolation violation(Problem problem) {
        return problem.row() == 0
                ? new FieldViolation("file", problem.message())
                : new FieldViolation("rows[" + problem.row() + "]", "Dòng " + problem.row() + ": " + problem.message());
    }

    private static String sha256(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM không có SHA-256", e);
        }
    }
}
