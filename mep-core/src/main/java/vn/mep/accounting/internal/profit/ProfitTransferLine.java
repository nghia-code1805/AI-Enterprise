package vn.mep.accounting.internal.profit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

/** Dòng của {@link ProfitTransfer}, ánh xạ {@code acc.profit_transfer_line}. Chỉ đổi qua {@link ProfitTransfer#replaceLines}. */
@Entity
@Table(schema = "acc", name = "profit_transfer_line")
@AuditTrail
public class ProfitTransferLine extends TenantEntity implements DocumentLine {

    /**
     * Số của một tài khoản 4212, đều là Nợ trừ Có.
     *
     * @param balance     số dư cuối năm trước
     * @param transferred phát sinh trong năm của các bút toán chuyển đã ghi
     */
    record Content(String accountCode, BigDecimal balance, BigDecimal transferred) {

        Content {
            Objects.requireNonNull(accountCode, "accountCode");
            Objects.requireNonNull(balance, "balance");
            Objects.requireNonNull(transferred, "transferred");
        }

        /** Số còn phải chuyển: âm (dư Có) là lãi, dương (dư Nợ) là lỗ. */
        BigDecimal amount() {
            return balance.add(transferred);
        }

        boolean sameAs(Content other) {
            return accountCode.equals(other.accountCode)
                    && balance.compareTo(other.balance) == 0
                    && transferred.compareTo(other.transferred) == 0;
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "profit_transfer_id", nullable = false, updatable = false)
    private ProfitTransfer profitTransfer;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "account_code", nullable = false, length = 20)
    private String accountCode;

    @Column(name = "balance", nullable = false, precision = 19, scale = 0)
    private BigDecimal balance;

    @Column(name = "transferred", nullable = false, precision = 19, scale = 0)
    private BigDecimal transferred;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    /** Dành cho JPA: Hibernate gán {@code profitTransfer} từ cột {@code profit_transfer_id} khi nạp. */
    protected ProfitTransferLine() {
        this.accountCode = "";
        this.balance = BigDecimal.ZERO;
        this.transferred = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
    }

    ProfitTransferLine(ProfitTransfer profitTransfer, int lineNo, Content content) {
        this();
        this.profitTransfer = Objects.requireNonNull(profitTransfer, "profitTransfer");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return ProfitTransfer.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return profitTransfer.requireId();
    }

    void change(Content content) {
        this.accountCode = content.accountCode();
        this.balance = content.balance();
        this.transferred = content.transferred();
        this.amount = content.amount();
    }

    Content content() {
        return new Content(accountCode, balance, transferred);
    }

    public int getLineNo() {
        return lineNo;
    }

    public String getAccountCode() {
        return accountCode;
    }

    public BigDecimal getBalance() {
        return balance;
    }

    public BigDecimal getTransferred() {
        return transferred;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    /** Nội dung của dòng trong mã băm của chứng từ. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("accountCode", accountCode);
        content.put("balance", balance);
        content.put("transferred", transferred);
        content.put("amount", amount);
        return content;
    }
}
