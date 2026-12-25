package vn.mep.finance.internal.bank;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Sao kê ngân hàng của một tài khoản ngân hàng của doanh nghiệp, ánh xạ {@code fin.bank_statement} (ADR 0037). Chỉ thêm: sai thì
 * nhập lại sao kê đúng, không sửa (cột không có quyền sửa, trigger {@code plt.append_only()}).
 */
@Entity
@Table(schema = "fin", name = "bank_statement")
public class BankStatement extends TenantEntity {

    @Column(name = "cash_account_id", nullable = false, updatable = false)
    private UUID cashAccountId;

    @Column(name = "statement_no", nullable = false, updatable = false, length = 50)
    private String statementNo;

    @Column(name = "period_from", nullable = false, updatable = false)
    private LocalDate periodFrom;

    @Column(name = "period_to", nullable = false, updatable = false)
    private LocalDate periodTo;

    @Column(name = "opening_balance", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal openingBalance;

    @Column(name = "closing_balance", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal closingBalance;

    /** SHA-256 của tệp đã nạp; trống khi sao kê gửi qua JSON. */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "file_sha256", updatable = false, length = 64)
    private @Nullable String fileSha256;

    /** Dành cho JPA. */
    protected BankStatement() {
        this.cashAccountId = new UUID(0L, 0L);
        this.statementNo = "";
        this.periodFrom = LocalDate.EPOCH;
        this.periodTo = LocalDate.EPOCH;
        this.openingBalance = BigDecimal.ZERO;
        this.closingBalance = BigDecimal.ZERO;
    }

    BankStatement(
            UUID cashAccountId,
            String statementNo,
            LocalDate periodFrom,
            LocalDate periodTo,
            BigDecimal openingBalance,
            BigDecimal closingBalance,
            @Nullable String fileSha256) {
        this.cashAccountId = Objects.requireNonNull(cashAccountId, "cashAccountId");
        this.statementNo = Objects.requireNonNull(statementNo, "statementNo");
        this.periodFrom = Objects.requireNonNull(periodFrom, "periodFrom");
        this.periodTo = Objects.requireNonNull(periodTo, "periodTo");
        this.openingBalance = Amounts.vnd(Objects.requireNonNull(openingBalance, "openingBalance"));
        this.closingBalance = Amounts.vnd(Objects.requireNonNull(closingBalance, "closingBalance"));
        this.fileSha256 = fileSha256;
    }

    public UUID getCashAccountId() {
        return cashAccountId;
    }

    public String getStatementNo() {
        return statementNo;
    }

    public LocalDate getPeriodFrom() {
        return periodFrom;
    }

    public LocalDate getPeriodTo() {
        return periodTo;
    }

    public BigDecimal getOpeningBalance() {
        return openingBalance;
    }

    public BigDecimal getClosingBalance() {
        return closingBalance;
    }
}
