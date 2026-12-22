package vn.mep.accounting.internal.closing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng của {@link ClosingRun}, ánh xạ {@code acc.closing_run_line}: một số hiệu tài khoản được kết chuyển ở một bước, số dư sổ cái lúc
 * tính, số chuyển và tài khoản nhận. Chỉ đổi qua {@link ClosingRun#replaceLines}.
 */
@Entity
@Table(schema = "acc", name = "closing_run_line")
@AuditTrail
public class ClosingRunLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng (số VND scale 0, Nợ trừ Có). */
    record Content(Closing.Step step, String accountCode, BigDecimal balance, BigDecimal amount, String targetAccount) {

        Content {
            Objects.requireNonNull(step, "step");
            Objects.requireNonNull(accountCode, "accountCode");
            Objects.requireNonNull(balance, "balance");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(targetAccount, "targetAccount");
        }

        /** Hai nội dung trùng nhau (so số bằng {@code compareTo}). */
        boolean sameAs(Content other) {
            return step == other.step
                    && accountCode.equals(other.accountCode)
                    && balance.compareTo(other.balance) == 0
                    && amount.compareTo(other.amount) == 0
                    && targetAccount.equals(other.targetAccount);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "closing_run_id", nullable = false, updatable = false)
    private ClosingRun closingRun;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "step", nullable = false)
    private Closing.Step step;

    @Column(name = "account_code", nullable = false, length = 20)
    private String accountCode;

    @Column(name = "balance", nullable = false, precision = 19, scale = 0)
    private BigDecimal balance;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "target_account", nullable = false, length = 20)
    private String targetAccount;

    /** Dành cho JPA: Hibernate gán {@code closingRun} từ cột {@code closing_run_id} khi nạp. */
    protected ClosingRunLine() {
        this.step = Closing.Step.RESULT;
        this.accountCode = "";
        this.balance = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
        this.targetAccount = "";
    }

    ClosingRunLine(ClosingRun closingRun, int lineNo, Content content) {
        this();
        this.closingRun = Objects.requireNonNull(closingRun, "closingRun");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return ClosingRun.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return closingRun.requireId();
    }

    void change(Content content) {
        this.step = content.step();
        this.accountCode = content.accountCode();
        this.balance = content.balance();
        this.amount = content.amount();
        this.targetAccount = content.targetAccount();
    }

    Content content() {
        return new Content(step, accountCode, balance, amount, targetAccount);
    }

    public int getLineNo() {
        return lineNo;
    }

    public Closing.Step getStep() {
        return step;
    }

    public String getAccountCode() {
        return accountCode;
    }

    public BigDecimal getBalance() {
        return balance;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getTargetAccount() {
        return targetAccount;
    }

    /** Nội dung của dòng trong mã băm của chứng từ. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("step", step.name());
        content.put("accountCode", accountCode);
        content.put("balance", balance);
        content.put("amount", amount);
        content.put("targetAccount", targetAccount);
        return content;
    }
}
