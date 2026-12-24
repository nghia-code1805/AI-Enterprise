package vn.mep.hr.internal.paycomponent;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Khoản lương do doanh nghiệp tự khai, ánh xạ {@code hr.pay_component}. Mã, loại và cách áp dụng không đổi sau khi tạo; công thức nằm ở {@link
 * PayComponentVersion}.
 */
@Entity
@Table(schema = "hr", name = "pay_component")
@AuditTrail
public class PayComponent extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 40)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private PayComponentKind kind;

    @Enumerated(EnumType.STRING)
    @Column(name = "applies_to", nullable = false, updatable = false)
    private PayAppliesTo appliesTo;

    @Column(name = "print_order", nullable = false)
    private int printOrder;

    /** Dành cho JPA. */
    protected PayComponent() {
        this.code = "";
        this.name = "";
        this.kind = PayComponentKind.EARNING;
        this.appliesTo = PayAppliesTo.ALL;
    }

    PayComponent(String code, String name, PayComponentKind kind, PayAppliesTo appliesTo, int printOrder) {
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.appliesTo = Objects.requireNonNull(appliesTo, "appliesTo");
        this.printOrder = printOrder;
    }

    void change(String newName, int newPrintOrder) {
        this.name = Objects.requireNonNull(newName, "newName");
        this.printOrder = newPrintOrder;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public PayComponentKind getKind() {
        return kind;
    }

    public PayAppliesTo getAppliesTo() {
        return appliesTo;
    }

    public int getPrintOrder() {
        return printOrder;
    }
}
