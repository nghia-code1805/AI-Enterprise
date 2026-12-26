package vn.mep.manufacturing.internal.schedule;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.UUID;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Thứ tự ưu tiên của một lệnh khi xếp lịch (LX-4), ánh xạ {@code mfg.schedule_priority}: số nhỏ xếp trước, trước mọi lệnh không có số. */
@Entity
@Table(schema = "mfg", name = "schedule_priority")
@AuditTrail
public class SchedulePriority extends TenantEntity {

    @Column(name = "production_order_id", nullable = false, updatable = false)
    private UUID productionOrderId = new UUID(0, 0);

    @Column(name = "priority", nullable = false)
    private int priority;

    /** Dành cho JPA. */
    protected SchedulePriority() {}

    SchedulePriority(UUID productionOrderId) {
        this.productionOrderId = productionOrderId;
    }

    void change(int newValue) {
        this.priority = newValue;
    }

    public UUID getProductionOrderId() {
        return productionOrderId;
    }

    public int getPriority() {
        return priority;
    }

    /** Số lần đặt ({@code ETag}): 1 là lần đầu, 0 dành cho nơi chưa đặt. */
    long revision() {
        Long version = getVersion();
        return version == null ? 1 : version + 1;
    }
}
