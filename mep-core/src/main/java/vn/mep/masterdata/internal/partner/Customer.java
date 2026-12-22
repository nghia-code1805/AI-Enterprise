package vn.mep.masterdata.internal.partner;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.BusinessException;

/** Khách hàng, ánh xạ {@code md.customer}: thêm hạn mức công nợ phải thu vào phần chung của {@link Partner}. */
@Entity
@Table(schema = "md", name = "customer")
@AuditTrail
public class Customer extends Partner {

    @Column(name = "credit_limit", nullable = false, precision = 19, scale = 0)
    private BigDecimal creditLimit;

    /** Dành cho JPA. */
    protected Customer() {
        this.creditLimit = BigDecimal.ZERO;
    }

    public Customer(String code, String name, @Nullable String taxCode, @Nullable String address, int paymentTermDays) {
        super(code, name, taxCode, address, paymentTermDays);
        this.creditLimit = BigDecimal.ZERO;
    }

    public BigDecimal getCreditLimit() {
        return creditLimit;
    }

    public void update(
            UUID editor,
            String newName,
            @Nullable String newTaxCode,
            @Nullable String newAddress,
            int newPaymentTermDays) {
        editCommon(editor, newName, newTaxCode, newAddress, newPaymentTermDays);
    }

    /**
     * Đặt hạn mức công nợ: quyền riêng ({@code masterdata.customer-credit-limit:update}), tách khỏi sửa thông tin thường. Đặt
     * được khi còn nháp hoặc đang dùng. Service chỉ gọi thẳng khi giảm (hoặc giữ) hạn mức; tăng hạn mức là đề nghị chờ người
     * khác duyệt và chỉ đặt lúc duyệt ({@code CustomerCreditLimitChange}, ADR 0050).
     */
    public void changeCreditLimit(BigDecimal newCreditLimit) {
        requireCreditLimitSettable();
        this.creditLimit = Objects.requireNonNull(newCreditLimit, "newCreditLimit");
    }

    /** Hạn mức chỉ đặt cho khách hàng còn nháp hoặc đang dùng. */
    public void requireCreditLimitSettable() {
        PartnerStatus current = getStatus();
        if (current != PartnerStatus.DRAFT && current != PartnerStatus.ACTIVE) {
            throw new BusinessException(
                    MasterDataErrorCode.INVALID_STATE,
                    "Chỉ đặt hạn mức cho khách hàng chờ duyệt hoặc đang dùng (" + getCode() + ")");
        }
    }
}
