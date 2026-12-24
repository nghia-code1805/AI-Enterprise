package vn.mep.hr.internal.contract;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/** Phụ cấp cố định của {@link Contract}, ánh xạ {@code hr.contract_component}: khoản lương loại {@code CONTRACT} và số tiền mỗi tháng. */
@Entity
@Table(schema = "hr", name = "contract_component")
@AuditTrail
public class ContractComponent extends TenantEntity implements DocumentLine {

    /** Một khoản và số tiền của nó. */
    public record Allowance(UUID componentId, BigDecimal amount) {}

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "contract_id", nullable = false, updatable = false)
    private Contract contract;

    @Column(name = "component_id", nullable = false, updatable = false)
    private UUID componentId;

    @AuditRedacted
    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    /** Dành cho JPA. */
    protected ContractComponent() {
        this.componentId = new UUID(0L, 0L);
        this.amount = BigDecimal.ONE;
    }

    ContractComponent(Contract contract, Allowance allowance) {
        this();
        this.contract = Objects.requireNonNull(contract, "contract");
        this.componentId = allowance.componentId();
        change(allowance.amount());
    }

    final void change(BigDecimal newAmount) {
        this.amount = Amounts.vnd(newAmount);
    }

    @Override
    public String documentType() {
        return Contract.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return contract.requireId();
    }

    public UUID getComponentId() {
        return componentId;
    }

    Allowance allowance() {
        return new Allowance(componentId, amount);
    }
}
