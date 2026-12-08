package vn.mep.platform.internal.iam;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Vai trò do doanh nghiệp tự cấu hình, ánh xạ {@code plt.role}: một tập quyền (mục 10.1); tên không trùng trong tenant. */
@Entity
@Table(schema = "plt", name = "role")
@AuditTrail
public class Role extends TenantEntity {

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "description")
    private @Nullable String description;

    /** Dành cho JPA. */
    protected Role() {
        this.name = "";
    }

    public Role(String name, @Nullable String description) {
        this.name = Objects.requireNonNull(name, "name");
        this.description = description;
    }

    public String getName() {
        return name;
    }

    public @Nullable String getDescription() {
        return description;
    }

    public void update(String newName, @Nullable String newDescription) {
        this.name = Objects.requireNonNull(newName, "newName");
        this.description = newDescription;
    }
}
