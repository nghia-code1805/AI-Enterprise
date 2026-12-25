package vn.mep.finance.internal.bank;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng sao kê, ánh xạ {@code fin.bank_statement_line} (ADR 0037). Dữ kiện của ngân hàng không đổi; chỉ phần đối chiếu sửa được.
 * Không gắn {@code @AuditTrail}: mỗi lần nhập sao kê sẽ ghi một dòng nhật ký cho từng dòng sao kê (hàng nghìn dòng); người khớp và
 * lúc khớp nằm ngay trên dòng ({@code matched_by}, {@code matched_at}). {@code @DynamicUpdate} để câu {@code UPDATE} chỉ có cột đã đổi: {@code mep_app} chỉ được quyền sửa các cột đối chiếu.
 */
@Entity
@Table(schema = "fin", name = "bank_statement_line")
@DynamicUpdate
public class BankStatementLine extends TenantEntity {

    @Column(name = "statement_id", nullable = false, updatable = false)
    private UUID statementId;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "tx_date", nullable = false, updatable = false)
    private LocalDate txDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "direction", nullable = false, updatable = false)
    private BankDirection direction;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "description", nullable = false, updatable = false)
    private String description;

    @Column(name = "bank_ref", updatable = false, length = 100)
    private @Nullable String bankRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "match_status", nullable = false)
    private BankMatchStatus matchStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "matched_doc_type")
    private @Nullable BankMatchDocType matchedDocType;

    @Column(name = "matched_doc_id")
    private @Nullable UUID matchedDocId;

    @Column(name = "matched_at")
    private @Nullable Instant matchedAt;

    @Column(name = "matched_by")
    private @Nullable UUID matchedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "match_method")
    private @Nullable BankMatchMethod matchMethod;

    /** Phiếu được khớp nhận nhiều dòng (phiếu chi lương); chỉ mục "một phiếu một dòng" bỏ qua các dòng này. */
    @Column(name = "match_shared", nullable = false)
    private boolean matchShared;

    @Column(name = "ignore_reason", length = 500)
    private @Nullable String ignoreReason;

    /** Dành cho JPA. */
    protected BankStatementLine() {
        this.statementId = new UUID(0L, 0L);
        this.txDate = LocalDate.EPOCH;
        this.direction = BankDirection.IN;
        this.amount = BigDecimal.ZERO;
        this.description = "";
        this.matchStatus = BankMatchStatus.UNMATCHED;
    }

    BankStatementLine(
            UUID statementId,
            int lineNo,
            LocalDate txDate,
            BankDirection direction,
            BigDecimal amount,
            String description,
            @Nullable String bankRef) {
        this.statementId = Objects.requireNonNull(statementId, "statementId");
        this.lineNo = lineNo;
        this.txDate = Objects.requireNonNull(txDate, "txDate");
        this.direction = Objects.requireNonNull(direction, "direction");
        this.amount = Amounts.vnd(Objects.requireNonNull(amount, "amount"));
        this.description = Objects.requireNonNull(description, "description");
        this.bankRef = bankRef;
        this.matchStatus = BankMatchStatus.UNMATCHED;
    }

    public UUID getStatementId() {
        return statementId;
    }

    public int getLineNo() {
        return lineNo;
    }

    public LocalDate getTxDate() {
        return txDate;
    }

    public BankDirection getDirection() {
        return direction;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getDescription() {
        return description;
    }

    public @Nullable String getBankRef() {
        return bankRef;
    }

    public BankMatchStatus getMatchStatus() {
        return matchStatus;
    }

    public @Nullable BankMatchDocType getMatchedDocType() {
        return matchedDocType;
    }

    public @Nullable UUID getMatchedDocId() {
        return matchedDocId;
    }

    public @Nullable Instant getMatchedAt() {
        return matchedAt;
    }

    public @Nullable UUID getMatchedBy() {
        return matchedBy;
    }

    /** Trống khi dòng chưa khớp; dòng khớp trước khi có cột này là khớp tay. */
    public @Nullable BankMatchMethod getMatchMethod() {
        return matchStatus == BankMatchStatus.MATCHED && matchMethod == null ? BankMatchMethod.MANUAL : matchMethod;
    }

    public @Nullable String getIgnoreReason() {
        return ignoreReason;
    }

    /** Khớp với một chứng từ; người gọi đã kiểm dòng còn {@code UNMATCHED} và chứng từ hợp lệ. */
    void match(BankMatchDocType docType, UUID docId, boolean shared, BankMatchMethod method, UUID by, Instant at) {
        this.matchStatus = BankMatchStatus.MATCHED;
        this.matchMethod = Objects.requireNonNull(method, "method");
        this.matchShared = shared;
        this.matchedDocType = Objects.requireNonNull(docType, "docType");
        this.matchedDocId = Objects.requireNonNull(docId, "docId");
        this.matchedBy = Objects.requireNonNull(by, "by");
        this.matchedAt = Objects.requireNonNull(at, "at");
        this.ignoreReason = null;
    }

    /** Bỏ qua kèm lý do; người gọi đã kiểm dòng còn {@code UNMATCHED}. */
    void ignore(String reason, UUID by, Instant at) {
        this.matchStatus = BankMatchStatus.IGNORED;
        this.matchedDocType = null;
        this.matchedDocId = null;
        this.matchedBy = Objects.requireNonNull(by, "by");
        this.matchedAt = Objects.requireNonNull(at, "at");
        this.ignoreReason = Objects.requireNonNull(reason, "reason");
    }

    /** Đưa về chưa xử lý (bỏ khớp hoặc bỏ việc bỏ qua). */
    void reset() {
        this.matchStatus = BankMatchStatus.UNMATCHED;
        this.matchMethod = null;
        this.matchShared = false;
        this.matchedDocType = null;
        this.matchedDocId = null;
        this.matchedBy = null;
        this.matchedAt = null;
        this.ignoreReason = null;
    }
}
