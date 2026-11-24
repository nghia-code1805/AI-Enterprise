package vn.mep.testsupport.sample;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Bản ghi mẫu có nhật ký thay đổi, ánh xạ {@code tst.sample_audited}: một thực thể {@link AuditTrail} với đủ kiểu giá trị
 * nhật ký phải ghi (chuỗi, số tiền {@code numeric(19,0)}, boolean, ngày có thể {@code null}). Chỉ dùng trong test.
 */
@Entity
@Table(schema = "tst", name = "sample_audited")
@AuditTrail
public class SampleAudited extends TenantEntity {

    @Column(name = "name", nullable = false, length = 50)
    private String name;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "valid_from")
    private @Nullable LocalDate validFrom;

    /** Dành cho JPA. */
    protected SampleAudited() {
        this.name = "";
        this.amount = BigDecimal.ZERO;
    }

    public SampleAudited(String name, BigDecimal amount) {
        this.name = Objects.requireNonNull(name, "name");
        this.amount = Objects.requireNonNull(amount, "amount");
        this.active = true;
    }

    public String getName() {
        return name;
    }

    public void rename(String newName) {
        this.name = Objects.requireNonNull(newName, "newName");
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void changeAmount(BigDecimal newAmount) {
        this.amount = Objects.requireNonNull(newAmount, "newAmount");
    }

    public boolean isActive() {
        return active;
    }

    public void deactivate() {
        this.active = false;
    }

    public @Nullable LocalDate getValidFrom() {
        return validFrom;
    }

    public void validFrom(@Nullable LocalDate date) {
        this.validFrom = date;
    }
}
