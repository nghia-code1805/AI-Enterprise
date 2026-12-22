package vn.mep.accounting.internal.opening;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng số dư tài khoản của {@link OpeningBalance}, ánh xạ {@code acc.opening_balance_account_line}. Không gắn {@code @AuditTrail}
 * (một lô nhập tới 2000 dòng); lịch sử sửa của chứng từ vẫn ghi qua {@link DocumentLine} (ADR 0045).
 */
@Entity
@Table(schema = "acc", name = "opening_balance_account_line")
public class OpeningAccountLine extends TenantEntity implements DocumentLine {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "opening_balance_id", nullable = false, updatable = false)
    private OpeningBalance openingBalance;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "account_code", nullable = false, updatable = false, length = 20)
    private String accountCode;

    @Column(name = "debit", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal debit;

    @Column(name = "credit", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal credit;

    @Column(name = "description", updatable = false)
    private @Nullable String description;

    /** Dành cho JPA. */
    protected OpeningAccountLine() {
        this.accountCode = "";
        this.debit = BigDecimal.ZERO;
        this.credit = BigDecimal.ZERO;
    }

    OpeningAccountLine(OpeningBalance openingBalance, int lineNo, OpeningBalance.AccountBalance content) {
        this.openingBalance = Objects.requireNonNull(openingBalance, "openingBalance");
        this.lineNo = lineNo;
        this.accountCode = content.accountCode();
        this.debit = Amounts.vnd(content.debit());
        this.credit = Amounts.vnd(content.credit());
        this.description = content.description();
    }

    @Override
    public String documentType() {
        return OpeningBalance.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return openingBalance.requireId();
    }

    public int getLineNo() {
        return lineNo;
    }

    OpeningBalance.AccountBalance content() {
        return new OpeningBalance.AccountBalance(accountCode, debit, credit, description);
    }
}
