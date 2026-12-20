package vn.mep.masterdata.internal.currency;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Ngoại tệ, ánh xạ {@code md.currency} (ADR 0041). Mã ISO 4217 và số chữ số lẻ không đổi sau khi tạo: số tiền ngoại tệ đã ghi
 * sổ theo số lẻ đó. VND là đồng tiền ghi sổ cố định nên không có dòng ở đây.
 */
@Entity
@Table(schema = "md", name = "currency")
@AuditTrail
public class Currency extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 3)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "minor_units", nullable = false, updatable = false)
    private short minorUnits;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private MasterStatus status;

    /** Dành cho JPA. */
    protected Currency() {
        this.code = "";
        this.name = "";
        this.status = MasterStatus.ACTIVE;
    }

    public Currency(String code, String name, int minorUnits) {
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.minorUnits = (short) minorUnits;
        this.status = MasterStatus.ACTIVE;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public int getMinorUnits() {
        return minorUnits;
    }

    public MasterStatus getStatus() {
        return status;
    }

    public void update(String newName, MasterStatus newStatus) {
        this.name = Objects.requireNonNull(newName, "newName");
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
