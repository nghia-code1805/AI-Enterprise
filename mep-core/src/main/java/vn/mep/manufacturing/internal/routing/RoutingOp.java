package vn.mep.manufacturing.internal.routing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Công đoạn của quy trình, ánh xạ {@code mfg.routing_op}: giờ chuẩn và đơn giá khoán cho một sản phẩm (đơn vị cơ sở). */
@Entity
@Table(schema = "mfg", name = "routing_op")
@AuditTrail
public class RoutingOp extends TenantEntity {

    /** Nội dung một công đoạn. */
    record Content(
            String name, UUID workCenterId, BigDecimal machineHours, BigDecimal laborHours, BigDecimal pieceRate) {}

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "routing_id", nullable = false, updatable = false)
    private Routing routing;

    @Column(name = "op_no", nullable = false, updatable = false)
    private int opNo;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "work_center_id", nullable = false)
    private UUID workCenterId;

    @Column(name = "machine_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal machineHours;

    @Column(name = "labor_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal laborHours;

    @Column(name = "piece_rate", nullable = false, precision = 19, scale = 4)
    private BigDecimal pieceRate;

    /** Dành cho JPA. */
    protected RoutingOp() {
        this.name = "";
        this.workCenterId = new UUID(0L, 0L);
        this.machineHours = BigDecimal.ZERO;
        this.laborHours = BigDecimal.ZERO;
        this.pieceRate = BigDecimal.ZERO;
    }

    RoutingOp(Routing routing, int opNo, Content content) {
        this();
        this.routing = Objects.requireNonNull(routing, "routing");
        this.opNo = opNo;
        change(content);
    }

    void change(Content content) {
        this.name = content.name();
        this.workCenterId = content.workCenterId();
        this.machineHours = content.machineHours();
        this.laborHours = content.laborHours();
        this.pieceRate = content.pieceRate();
    }

    public int getOpNo() {
        return opNo;
    }

    public String getName() {
        return name;
    }

    public UUID getWorkCenterId() {
        return workCenterId;
    }

    public BigDecimal getMachineHours() {
        return machineHours;
    }

    public BigDecimal getLaborHours() {
        return laborHours;
    }

    public BigDecimal getPieceRate() {
        return pieceRate;
    }
}
