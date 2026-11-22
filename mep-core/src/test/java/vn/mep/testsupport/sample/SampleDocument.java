package vn.mep.testsupport.sample;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Chứng từ mẫu của test, ánh xạ bảng {@code tst.sample_document}: mô phỏng một thực thể nghiệp vụ có tenant,
 * trạng thái, số tiền {@code numeric(19,0)} và nhật ký tạo/sửa, để kiểm {@code BaseEntity}/{@code TenantEntity} và
 * cách ly tenant qua JPA trước khi có thực thể thật ở GĐ 0.
 */
@Entity
@Table(schema = "tst", name = "sample_document")
public class SampleDocument extends TenantEntity {

    @Column(name = "code", nullable = false, length = 30)
    private String code;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private SampleStatus status;

    /** Dành cho JPA. */
    protected SampleDocument() {
        this.code = "";
        this.amount = BigDecimal.ZERO;
        this.status = SampleStatus.DRAFT;
    }

    public SampleDocument(String code, BigDecimal amount) {
        this.code = Objects.requireNonNull(code, "code");
        this.amount = Objects.requireNonNull(amount, "amount");
        this.status = SampleStatus.DRAFT;
    }

    public String getCode() {
        return code;
    }

    public void rename(String newCode) {
        this.code = Objects.requireNonNull(newCode, "newCode");
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public SampleStatus getStatus() {
        return status;
    }

    public void changeStatus(SampleStatus newStatus) {
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
