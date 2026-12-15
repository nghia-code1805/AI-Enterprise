package vn.mep.finance.internal.receipt;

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
import vn.mep.finance.events.CustomerPaymentReceived;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng phân bổ của {@link Receipt}, ánh xạ {@code fin.receipt_line}: chứng từ công nợ mà phiếu đóng (loại và id) và số tiền
 * đóng. Chỉ đổi qua {@link Receipt#replaceLines}.
 */
@Entity
@Table(schema = "fin", name = "receipt_line")
@AuditTrail
public class ReceiptLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng. */
    record Content(String settleDocType, UUID settleDocId, BigDecimal amount) {

        Content {
            Objects.requireNonNull(settleDocType, "settleDocType");
            Objects.requireNonNull(settleDocId, "settleDocId");
            Objects.requireNonNull(amount, "amount");
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "receipt_id", nullable = false, updatable = false)
    private Receipt receipt;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "settle_doc_type", nullable = false, length = 30)
    private String settleDocType;

    @Column(name = "settle_doc_id", nullable = false)
    private UUID settleDocId;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    /** Dành cho JPA: Hibernate gán {@code receipt} từ cột {@code receipt_id} khi nạp. */
    protected ReceiptLine() {
        this.settleDocType = "";
        this.settleDocId = new UUID(0, 0);
        this.amount = BigDecimal.ZERO;
    }

    ReceiptLine(Receipt receipt, int lineNo, Content content) {
        this.receipt = Objects.requireNonNull(receipt, "receipt");
        this.lineNo = lineNo;
        this.settleDocType = content.settleDocType();
        this.settleDocId = content.settleDocId();
        this.amount = Amounts.vnd(content.amount());
    }

    @Override
    public String documentType() {
        return CustomerPaymentReceived.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return receipt.requireId();
    }

    void change(Content content) {
        this.settleDocType = content.settleDocType();
        this.settleDocId = content.settleDocId();
        this.amount = Amounts.vnd(content.amount());
    }

    public int getLineNo() {
        return lineNo;
    }

    public String getSettleDocType() {
        return settleDocType;
    }

    public UUID getSettleDocId() {
        return settleDocId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    /** Nội dung của dòng trong mã băm của phiếu. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("settleDocType", settleDocType);
        content.put("settleDocId", settleDocId);
        content.put("amount", amount);
        return content;
    }
}
