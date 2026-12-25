package vn.mep.finance.internal.transfer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Một phiếu chi trong lệnh, ánh xạ {@code fin.transfer_order_line}. */
@Entity
@Table(schema = "fin", name = "transfer_order_line")
@AuditTrail
public class TransferOrderLine extends TenantEntity {

    @Column(name = "transfer_order_id", nullable = false, updatable = false)
    private UUID transferOrderId = new UUID(0, 0);

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "payment_id", nullable = false, updatable = false)
    private UUID paymentId = new UUID(0, 0);

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal amount = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private TransferLineStatus status = TransferLineStatus.ACTIVE;

    @Column(name = "fail_reason", length = 500)
    private @Nullable String failReason;

    public enum TransferLineStatus {
        ACTIVE,
        /** Ngân hàng chưa trả: phiếu vào được lệnh khác. */
        FAILED,
        CANCELLED
    }

    /** Dành cho JPA. */
    protected TransferOrderLine() {}

    TransferOrderLine(UUID transferOrderId, int lineNo, UUID paymentId, BigDecimal amount) {
        this.transferOrderId = transferOrderId;
        this.lineNo = lineNo;
        this.paymentId = paymentId;
        this.amount = amount;
    }

    public UUID getTransferOrderId() {
        return transferOrderId;
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getPaymentId() {
        return paymentId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public TransferLineStatus getStatus() {
        return status;
    }

    public @Nullable String getFailReason() {
        return failReason;
    }

    boolean isActive() {
        return status == TransferLineStatus.ACTIVE;
    }

    void fail(String reason) {
        this.status = TransferLineStatus.FAILED;
        this.failReason = reason;
    }

    void cancel() {
        this.status = TransferLineStatus.CANCELLED;
    }
}
