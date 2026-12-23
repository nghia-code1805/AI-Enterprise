package vn.mep.purchasing.internal.rfq;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Yêu cầu báo giá, ánh xạ {@code pur.rfq} (D-14): mã người lập đặt, dòng hỏi giá cố định, danh sách nhà cung cấp và giá họ báo. Đổi nhà
 * cung cấp hay giá phải nạp bằng khóa tăng phiên bản để {@code ETag} đổi theo.
 */
@Entity
@Table(schema = "pur", name = "rfq")
@AuditTrail
public class Rfq extends TenantEntity {

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private UUID orgUnitId;

    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;

    @Column(name = "description", nullable = false)
    private String description;

    @Column(name = "response_due")
    private @Nullable LocalDate responseDue;

    @Column(name = "requisition_id", updatable = false)
    private @Nullable UUID requisitionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private RfqStatus status;

    @Column(name = "selected_supplier_id")
    private @Nullable UUID selectedSupplierId;

    @Column(name = "cancel_reason")
    private @Nullable String cancelReason;

    @OneToMany(mappedBy = "rfq", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RfqLine> lines = new ArrayList<>();

    @OneToMany(mappedBy = "rfq", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RfqSupplier> suppliers = new ArrayList<>();

    /** Dành cho JPA. */
    protected Rfq() {
        this.orgUnitId = new UUID(0, 0);
        this.code = "";
        this.description = "";
        this.status = RfqStatus.OPEN;
    }

    Rfq(
            String code,
            UUID orgUnitId,
            String description,
            @Nullable LocalDate responseDue,
            @Nullable UUID requisitionId,
            List<RfqLine.Content> lines,
            Collection<UUID> supplierIds) {
        this.code = Objects.requireNonNull(code, "code");
        this.orgUnitId = Objects.requireNonNull(orgUnitId, "orgUnitId");
        this.description = Objects.requireNonNull(description, "description");
        this.responseDue = responseDue;
        this.requisitionId = requisitionId;
        this.status = RfqStatus.OPEN;
        for (RfqLine.Content line : lines) {
            this.lines.add(new RfqLine(this, this.lines.size() + 1, line));
        }
        replaceSuppliers(supplierIds);
    }

    void change(String newDescription, @Nullable LocalDate newResponseDue, Collection<UUID> supplierIds) {
        this.description = Objects.requireNonNull(newDescription, "description");
        this.responseDue = newResponseDue;
        replaceSuppliers(supplierIds);
    }

    /** Giữ nhà cung cấp đã có (kèm giá), bỏ nơi không còn trong danh sách, thêm nơi mới ở cuối. */
    private void replaceSuppliers(Collection<UUID> supplierIds) {
        suppliers.removeIf(supplier -> !supplierIds.contains(supplier.getSupplierId()));
        int last = suppliers.stream().mapToInt(RfqSupplier::getSeqNo).max().orElse(0);
        for (UUID supplierId : supplierIds) {
            if (supplier(supplierId).isEmpty()) {
                last++;
                suppliers.add(new RfqSupplier(this, last, supplierId));
            }
        }
    }

    void close(UUID supplierId) {
        this.status = RfqStatus.CLOSED;
        this.selectedSupplierId = Objects.requireNonNull(supplierId, "supplierId");
    }

    void cancel(String reason) {
        this.status = RfqStatus.CANCELLED;
        this.cancelReason = Objects.requireNonNull(reason, "reason");
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public String getCode() {
        return code;
    }

    public String getDescription() {
        return description;
    }

    public @Nullable LocalDate getResponseDue() {
        return responseDue;
    }

    public @Nullable UUID getRequisitionId() {
        return requisitionId;
    }

    public RfqStatus getStatus() {
        return status;
    }

    public @Nullable UUID getSelectedSupplierId() {
        return selectedSupplierId;
    }

    public @Nullable String getCancelReason() {
        return cancelReason;
    }

    public List<RfqLine> sortedLines() {
        List<RfqLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(RfqLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    public List<RfqSupplier> sortedSuppliers() {
        List<RfqSupplier> sorted = new ArrayList<>(suppliers);
        sorted.sort(Comparator.comparingInt(RfqSupplier::getSeqNo));
        return Collections.unmodifiableList(sorted);
    }

    Optional<RfqSupplier> supplier(UUID supplierId) {
        return suppliers.stream()
                .filter(supplier -> supplier.getSupplierId().equals(supplierId))
                .findFirst();
    }
}
