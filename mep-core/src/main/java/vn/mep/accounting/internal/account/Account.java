package vn.mep.accounting.internal.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Tài khoản kế toán chi tiết của tenant, ánh xạ {@code acc.account}. Số hiệu, nút danh mục, tài khoản cấp 1 và tài khoản cha không đổi
 * sau khi tạo (bút toán tham chiếu theo số hiệu); chỉ tên và trạng thái sửa được.
 */
@Entity
@Table(schema = "acc", name = "account")
@AuditTrail
public class Account extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "catalog_code", nullable = false, updatable = false, length = 10)
    private String catalogCode;

    @Column(name = "system_code", nullable = false, updatable = false, length = 10)
    private String systemCode;

    @Column(name = "parent_id", updatable = false)
    private @Nullable UUID parentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private AccountStatus status;

    /** Dành cho JPA. */
    protected Account() {
        this.code = "";
        this.name = "";
        this.catalogCode = "";
        this.systemCode = "";
        this.status = AccountStatus.ACTIVE;
    }

    public Account(String code, String name, String catalogCode, String systemCode, @Nullable UUID parentId) {
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.catalogCode = Objects.requireNonNull(catalogCode, "catalogCode");
        this.systemCode = Objects.requireNonNull(systemCode, "systemCode");
        this.parentId = parentId;
        this.status = AccountStatus.ACTIVE;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public String getCatalogCode() {
        return catalogCode;
    }

    public String getSystemCode() {
        return systemCode;
    }

    public @Nullable UUID getParentId() {
        return parentId;
    }

    public AccountStatus getStatus() {
        return status;
    }

    public void update(String newName, AccountStatus newStatus) {
        this.name = Objects.requireNonNull(newName, "newName");
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
