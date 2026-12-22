package vn.mep.accounting.internal.fx;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng của {@link FxRevaluationRun}, ánh xạ {@code acc.fx_revaluation_run_line}: một cặp (tài khoản, ngoại tệ) có chênh lệch, số dư
 * ngoại tệ và VND sổ sách lúc tính, dòng tỷ giá đã dùng ({@code seq}, ngày, giá mua, giá bán) và chênh lệch. Chỉ đổi qua
 * {@link FxRevaluationRun#replaceLines}.
 */
@Entity
@Table(schema = "acc", name = "fx_revaluation_run_line")
@AuditTrail
public class FxRevaluationRunLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng (số đã chuẩn hóa scale như cột). */
    record Content(
            String accountCode,
            String currency,
            BigDecimal fxBalance,
            BigDecimal bookAmount,
            long rateSeq,
            LocalDate rateDate,
            BigDecimal buyRate,
            BigDecimal sellRate,
            BigDecimal appliedRate,
            BigDecimal revaluedAmount,
            BigDecimal difference) {

        Content {
            Objects.requireNonNull(accountCode, "accountCode");
            Objects.requireNonNull(currency, "currency");
            Objects.requireNonNull(fxBalance, "fxBalance");
            Objects.requireNonNull(bookAmount, "bookAmount");
            Objects.requireNonNull(rateDate, "rateDate");
            Objects.requireNonNull(buyRate, "buyRate");
            Objects.requireNonNull(sellRate, "sellRate");
            Objects.requireNonNull(appliedRate, "appliedRate");
            Objects.requireNonNull(revaluedAmount, "revaluedAmount");
            Objects.requireNonNull(difference, "difference");
        }

        /** Hai nội dung trùng nhau (so số bằng {@code compareTo}). */
        boolean sameAs(Content other) {
            return accountCode.equals(other.accountCode)
                    && currency.equals(other.currency)
                    && fxBalance.compareTo(other.fxBalance) == 0
                    && bookAmount.compareTo(other.bookAmount) == 0
                    && rateSeq == other.rateSeq
                    && rateDate.equals(other.rateDate)
                    && buyRate.compareTo(other.buyRate) == 0
                    && sellRate.compareTo(other.sellRate) == 0
                    && appliedRate.compareTo(other.appliedRate) == 0
                    && revaluedAmount.compareTo(other.revaluedAmount) == 0
                    && difference.compareTo(other.difference) == 0;
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "fx_revaluation_run_id", nullable = false, updatable = false)
    private FxRevaluationRun fxRevaluationRun;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "account_code", nullable = false, length = 20)
    private String accountCode;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "fx_balance", nullable = false, precision = 19, scale = 3)
    private BigDecimal fxBalance;

    @Column(name = "book_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal bookAmount;

    @Column(name = "rate_seq", nullable = false)
    private long rateSeq;

    @Column(name = "rate_date", nullable = false)
    private LocalDate rateDate;

    @Column(name = "buy_rate", nullable = false, precision = 19, scale = 4)
    private BigDecimal buyRate;

    @Column(name = "sell_rate", nullable = false, precision = 19, scale = 4)
    private BigDecimal sellRate;

    @Column(name = "applied_rate", nullable = false, precision = 19, scale = 4)
    private BigDecimal appliedRate;

    @Column(name = "revalued_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal revaluedAmount;

    @Column(name = "difference", nullable = false, precision = 19, scale = 0)
    private BigDecimal difference;

    /** Dành cho JPA: Hibernate gán {@code fxRevaluationRun} từ cột {@code fx_revaluation_run_id} khi nạp. */
    protected FxRevaluationRunLine() {
        this.accountCode = "";
        this.currency = "";
        this.fxBalance = BigDecimal.ZERO;
        this.bookAmount = BigDecimal.ZERO;
        this.rateDate = LocalDate.EPOCH;
        this.buyRate = BigDecimal.ZERO;
        this.sellRate = BigDecimal.ZERO;
        this.appliedRate = BigDecimal.ZERO;
        this.revaluedAmount = BigDecimal.ZERO;
        this.difference = BigDecimal.ZERO;
    }

    FxRevaluationRunLine(FxRevaluationRun fxRevaluationRun, int lineNo, Content content) {
        this();
        this.fxRevaluationRun = Objects.requireNonNull(fxRevaluationRun, "fxRevaluationRun");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return FxRevaluationRun.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return fxRevaluationRun.requireId();
    }

    void change(Content content) {
        this.accountCode = content.accountCode();
        this.currency = content.currency();
        this.fxBalance = content.fxBalance();
        this.bookAmount = content.bookAmount();
        this.rateSeq = content.rateSeq();
        this.rateDate = content.rateDate();
        this.buyRate = content.buyRate();
        this.sellRate = content.sellRate();
        this.appliedRate = content.appliedRate();
        this.revaluedAmount = content.revaluedAmount();
        this.difference = content.difference();
    }

    Content content() {
        return new Content(
                accountCode,
                currency,
                fxBalance,
                bookAmount,
                rateSeq,
                rateDate,
                buyRate,
                sellRate,
                appliedRate,
                revaluedAmount,
                difference);
    }

    public int getLineNo() {
        return lineNo;
    }

    public String getAccountCode() {
        return accountCode;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getFxBalance() {
        return fxBalance;
    }

    public BigDecimal getBookAmount() {
        return bookAmount;
    }

    public long getRateSeq() {
        return rateSeq;
    }

    public LocalDate getRateDate() {
        return rateDate;
    }

    public BigDecimal getBuyRate() {
        return buyRate;
    }

    public BigDecimal getSellRate() {
        return sellRate;
    }

    public BigDecimal getAppliedRate() {
        return appliedRate;
    }

    public BigDecimal getRevaluedAmount() {
        return revaluedAmount;
    }

    public BigDecimal getDifference() {
        return difference;
    }

    /** Nội dung của dòng trong mã băm của chứng từ. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("accountCode", accountCode);
        content.put("currency", currency);
        content.put("fxBalance", fxBalance);
        content.put("bookAmount", bookAmount);
        content.put("rateSeq", rateSeq);
        content.put("rateDate", rateDate);
        content.put("buyRate", buyRate);
        content.put("sellRate", sellRate);
        content.put("appliedRate", appliedRate);
        content.put("revaluedAmount", revaluedAmount);
        content.put("difference", difference);
        return content;
    }
}
