package vn.mep.finance.internal.transfer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Lệnh chuyển tiền, ánh xạ {@code fin.transfer_order} (ADR 0061). */
@Entity
@Table(schema = "fin", name = "transfer_order")
@AuditTrail
public class TransferOrder extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code = "";

    @Column(name = "cash_account_id", nullable = false, updatable = false)
    private UUID cashAccountId = new UUID(0, 0);

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private TransferKind kind = TransferKind.SUPPLIER;

    @Column(name = "order_date", nullable = false, updatable = false)
    private LocalDate orderDate = LocalDate.EPOCH;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private TransferStatus status = TransferStatus.OPEN;

    @Column(name = "cancel_reason", length = 500)
    private @Nullable String cancelReason;

    /** Lệnh trả ai; quyết định ai xem và ai xuất được. */
    public enum TransferKind {
        SUPPLIER,
        /** Đúng một phiếu chi lương hoặc tạm ứng. */
        PAYROLL
    }

    public enum TransferStatus {
        /** Chưa xuất tệp lần nào. */
        OPEN,
        /** Đã có người cầm tệp: coi như tiền có thể đã đi. */
        EXPORTED,
        CANCELLED
    }

    /** Dành cho JPA. */
    protected TransferOrder() {}

    TransferOrder(String code, UUID cashAccountId, TransferKind kind, LocalDate orderDate) {
        this.code = Objects.requireNonNull(code, "code");
        this.cashAccountId = Objects.requireNonNull(cashAccountId, "cashAccountId");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.orderDate = Objects.requireNonNull(orderDate, "orderDate");
    }

    public String getCode() {
        return code;
    }

    public UUID getCashAccountId() {
        return cashAccountId;
    }

    public TransferKind getKind() {
        return kind;
    }

    public LocalDate getOrderDate() {
        return orderDate;
    }

    public TransferStatus getStatus() {
        return status;
    }

    public @Nullable String getCancelReason() {
        return cancelReason;
    }

    void markExported() {
        this.status = TransferStatus.EXPORTED;
    }

    void cancel(@Nullable String reason) {
        this.status = TransferStatus.CANCELLED;
        this.cancelReason = reason;
    }
}
