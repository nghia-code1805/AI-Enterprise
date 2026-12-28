package vn.mep.masterdata.internal.uom;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Đơn vị tính, ánh xạ {@code md.uom}. Mã không đổi sau khi tạo; {@code decimals} là số chữ số lẻ tối đa của số lượng (0–4). */
@Entity
@Table(schema = "md", name = "uom")
@AuditTrail
public class Uom extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "decimals", nullable = false)
    private short decimals;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private MasterStatus status;

    /** Chữ để tìm (mã, tên đã bỏ dấu), do database sinh; chỉ dùng trong điều kiện truy vấn (ADR 0072). */
    @Column(name = "search_text", insertable = false, updatable = false)
    private @Nullable String searchText;

    /** Dành cho JPA. */
    protected Uom() {
        this.code = "";
        this.name = "";
        this.status = MasterStatus.ACTIVE;
    }

    public Uom(String code, String name, int decimals) {
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.decimals = (short) decimals;
        this.status = MasterStatus.ACTIVE;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public int getDecimals() {
        return decimals;
    }

    public MasterStatus getStatus() {
        return status;
    }

    public void update(String newName, int newDecimals, MasterStatus newStatus) {
        this.name = Objects.requireNonNull(newName, "newName");
        this.decimals = (short) newDecimals;
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
