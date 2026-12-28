package vn.mep.masterdata.internal.org;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Đơn vị tổ chức, ánh xạ {@code md.org_unit}. Mã và loại không đổi sau khi tạo; tên, cha, mã số thuế, địa chỉ, điện thoại và trạng
 * thái sửa được.
 * Loại cha–con và chu trình do {@link OrgUnitService} kiểm.
 */
@Entity
@Table(schema = "md", name = "org_unit")
@AuditTrail
public class OrgUnit extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "unit_type", nullable = false, updatable = false)
    private OrgUnitType unitType;

    @Column(name = "parent_id")
    private @Nullable UUID parentId;

    @Column(name = "tax_code", length = 20)
    private @Nullable String taxCode;

    @Column(name = "address", length = 500)
    private @Nullable String address;

    @Column(name = "phone", length = 50)
    private @Nullable String phone;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private MasterStatus status;

    /** Chữ để tìm (mã, tên đã bỏ dấu), do database sinh; chỉ dùng trong điều kiện truy vấn (ADR 0072). */
    @Column(name = "search_text", insertable = false, updatable = false)
    private @Nullable String searchText;

    /** Dành cho JPA. */
    protected OrgUnit() {
        this.code = "";
        this.name = "";
        this.unitType = OrgUnitType.LEGAL_ENTITY;
        this.status = MasterStatus.ACTIVE;
    }

    public OrgUnit(
            String code,
            String name,
            OrgUnitType unitType,
            @Nullable UUID parentId,
            @Nullable String taxCode,
            @Nullable String address,
            @Nullable String phone) {
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.unitType = Objects.requireNonNull(unitType, "unitType");
        this.parentId = parentId;
        this.taxCode = taxCode;
        this.address = address;
        this.phone = phone;
        this.status = MasterStatus.ACTIVE;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public OrgUnitType getUnitType() {
        return unitType;
    }

    public @Nullable UUID getParentId() {
        return parentId;
    }

    public @Nullable String getTaxCode() {
        return taxCode;
    }

    public @Nullable String getAddress() {
        return address;
    }

    public @Nullable String getPhone() {
        return phone;
    }

    public MasterStatus getStatus() {
        return status;
    }

    public void update(
            String newName,
            @Nullable UUID newParentId,
            @Nullable String newTaxCode,
            @Nullable String newAddress,
            @Nullable String newPhone,
            MasterStatus newStatus) {
        this.name = Objects.requireNonNull(newName, "newName");
        this.parentId = newParentId;
        this.taxCode = newTaxCode;
        this.address = newAddress;
        this.phone = newPhone;
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
