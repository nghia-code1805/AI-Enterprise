package vn.mep.masterdata.internal.partner;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;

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

    public Customer(
            String code,
            String name,
            @Nullable String taxCode,
            @Nullable String address,
            int paymentTermDays,
            BigDecimal creditLimit) {
        super(code, name, taxCode, address, paymentTermDays);
        this.creditLimit = Objects.requireNonNull(creditLimit, "creditLimit");
    }

    public BigDecimal getCreditLimit() {
        return creditLimit;
    }

    public void update(
            UUID editor,
            String newName,
            @Nullable String newTaxCode,
            @Nullable String newAddress,
            int newPaymentTermDays,
            BigDecimal newCreditLimit) {
        editCommon(editor, newName, newTaxCode, newAddress, newPaymentTermDays);
        this.creditLimit = Objects.requireNonNull(newCreditLimit, "newCreditLimit");
    }
}
