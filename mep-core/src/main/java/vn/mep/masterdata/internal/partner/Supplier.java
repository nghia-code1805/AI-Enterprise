package vn.mep.masterdata.internal.partner;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;

/** Nhà cung cấp, ánh xạ {@code md.supplier}: thêm đánh giá 1–5 vào phần chung của {@link Partner}. */
@Entity
@Table(schema = "md", name = "supplier")
@AuditTrail
public class Supplier extends Partner {

    /** Cột {@code smallint}: kiểu {@code Short} để Hibernate khớp lúc kiểm schema; ngoài lớp này dùng {@code Integer}. */
    @Column(name = "rating")
    private @Nullable Short rating;

    /** Dành cho JPA. */
    protected Supplier() {}

    public Supplier(
            String code,
            String name,
            @Nullable String taxCode,
            @Nullable String address,
            int paymentTermDays,
            @Nullable Integer rating) {
        super(code, name, taxCode, address, paymentTermDays);
        this.rating = toShort(rating);
    }

    public @Nullable Integer getRating() {
        return rating == null ? null : Integer.valueOf(rating);
    }

    public void update(
            UUID editor,
            String newName,
            @Nullable String newTaxCode,
            @Nullable String newAddress,
            int newPaymentTermDays,
            @Nullable Integer newRating) {
        editCommon(editor, newName, newTaxCode, newAddress, newPaymentTermDays);
        this.rating = toShort(newRating);
    }

    private static @Nullable Short toShort(@Nullable Integer value) {
        return value == null ? null : Short.valueOf(value.shortValue());
    }
}
