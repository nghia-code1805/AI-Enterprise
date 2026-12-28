package vn.mep.hr.internal.contract;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.BatchSize;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Hợp đồng lao động hoặc phụ lục, chứng từ {@code EMPLOYMENT_CONTRACT} ánh xạ {@code hr.contract} (ADR 0056). Đơn vị của chứng từ là pháp
 * nhân ký. Dừng ở {@code APPROVED}, không sinh bút toán, không có phiếu đảo: sai hoặc đổi điều khoản thì lập phụ lục mang đủ điều
 * khoản. Điều khoản ở một ngày là bản đã duyệt có {@code effectiveFrom} lớn nhất không sau ngày đó.
 */
@Entity
@Table(schema = "hr", name = "contract")
@AuditTrail
public class Contract extends DocumentEntity {

    /** Loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "EMPLOYMENT_CONTRACT";

    /** Điều khoản đầy đủ của một hợp đồng hoặc phụ lục. */
    public record Terms(
            ContractType contractType,
            LocalDate effectiveFrom,
            @Nullable LocalDate endDate,
            WageType wageType,
            BigDecimal wage,
            TaxMethod taxMethod,
            boolean socialInsurance,
            boolean healthInsurance,
            boolean unemploymentInsurance) {}

    @Column(name = "employee_id", nullable = false)
    private UUID employeeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false)
    private ContractKind kind;

    @Column(name = "base_contract_id")
    private @Nullable UUID baseContractId;

    @Enumerated(EnumType.STRING)
    @Column(name = "contract_type", nullable = false)
    private ContractType contractType;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Column(name = "end_date")
    private @Nullable LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "wage_type", nullable = false)
    private WageType wageType;

    @AuditRedacted
    @Column(name = "wage", nullable = false, precision = 19, scale = 0)
    private BigDecimal wage;

    @Enumerated(EnumType.STRING)
    @Column(name = "tax_method", nullable = false)
    private TaxMethod taxMethod;

    @Column(name = "social_insurance", nullable = false)
    private boolean socialInsurance;

    @Column(name = "health_insurance", nullable = false)
    private boolean healthInsurance;

    @Column(name = "unemployment_insurance", nullable = false)
    private boolean unemploymentInsurance;

    @OneToMany(mappedBy = "contract", cascade = CascadeType.ALL, orphanRemoval = true)
    @BatchSize(size = 200)
    private List<ContractComponent> components = new ArrayList<>();

    /** Dành cho JPA. */
    protected Contract() {
        this.employeeId = new UUID(0L, 0L);
        this.kind = ContractKind.NEW;
        this.contractType = ContractType.INDEFINITE;
        this.effectiveFrom = LocalDate.EPOCH;
        this.wageType = WageType.TIME;
        this.wage = BigDecimal.ONE;
        this.taxMethod = TaxMethod.PROGRESSIVE;
    }

    /** @param baseContractId hợp đồng gốc khi đây là phụ lục, trống khi là hợp đồng mới */
    Contract(
            UUID orgUnitId,
            LocalDate docDate,
            UUID employeeId,
            @Nullable UUID baseContractId,
            Terms terms,
            List<ContractComponent.Allowance> allowances) {
        super(orgUnitId, docDate, RetentionClass.R10);
        this.employeeId = employeeId;
        this.kind = baseContractId == null ? ContractKind.NEW : ContractKind.AMENDMENT;
        this.baseContractId = baseContractId;
        this.contractType = terms.contractType();
        this.effectiveFrom = terms.effectiveFrom();
        this.endDate = terms.endDate();
        this.wageType = terms.wageType();
        this.wage = Amounts.vnd(terms.wage());
        this.taxMethod = terms.taxMethod();
        this.socialInsurance = terms.socialInsurance();
        this.healthInsurance = terms.healthInsurance();
        this.unemploymentInsurance = terms.unemploymentInsurance();
        replaceAllowances(allowances);
    }

    void change(
            UUID orgUnitId,
            LocalDate docDate,
            UUID newEmployeeId,
            @Nullable UUID newBaseContractId,
            Terms terms,
            List<ContractComponent.Allowance> allowances) {
        requireDraft();
        changeOrgUnit(orgUnitId);
        changeDocDate(docDate);
        this.employeeId = newEmployeeId;
        this.kind = newBaseContractId == null ? ContractKind.NEW : ContractKind.AMENDMENT;
        this.baseContractId = newBaseContractId;
        this.contractType = terms.contractType();
        this.effectiveFrom = terms.effectiveFrom();
        this.endDate = terms.endDate();
        this.wageType = terms.wageType();
        this.wage = Amounts.vnd(terms.wage());
        this.taxMethod = terms.taxMethod();
        this.socialInsurance = terms.socialInsurance();
        this.healthInsurance = terms.healthInsurance();
        this.unemploymentInsurance = terms.unemploymentInsurance();
        replaceAllowances(allowances);
    }

    /** Khoản đã có thì sửa tại chỗ, để nhật ký chỉ ghi khoản thật sự đổi. */
    private void replaceAllowances(List<ContractComponent.Allowance> allowances) {
        Map<UUID, ContractComponent> old = new HashMap<>();
        components.forEach(component -> old.put(component.getComponentId(), component));
        for (ContractComponent.Allowance allowance : allowances) {
            ContractComponent component = old.remove(allowance.componentId());
            if (component == null) {
                components.add(new ContractComponent(this, allowance));
            } else {
                component.change(allowance.amount());
            }
        }
        components.removeAll(old.values());
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "HDLD";
    }

    @Override
    public String permissionBase() {
        return "hr.contract";
    }

    @Override
    public DocumentParty documentParty() {
        return new DocumentParty(DocumentParty.EMPLOYEE, employeeId);
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("employeeId", employeeId);
        content.put("kind", kind.name());
        content.put("baseContractId", baseContractId);
        content.put("contractType", contractType.name());
        content.put("effectiveFrom", effectiveFrom);
        content.put("endDate", endDate);
        content.put("wageType", wageType.name());
        content.put("wage", wage);
        content.put("taxMethod", taxMethod.name());
        content.put("socialInsurance", socialInsurance);
        content.put("healthInsurance", healthInsurance);
        content.put("unemploymentInsurance", unemploymentInsurance);
        content.put(
                "allowances",
                allowances().stream()
                        .map(allowance -> allowance.componentId() + "="
                                + allowance.amount().toPlainString())
                        .toList());
        return content;
    }

    /** Còn hiệu lực ở {@code date} nếu không có bản nào sau nó thay. */
    boolean covers(LocalDate date) {
        return !effectiveFrom.isAfter(date) && (endDate == null || !endDate.isBefore(date));
    }

    /** Id của hợp đồng gốc: chính nó khi là hợp đồng mới. */
    UUID rootId() {
        return baseContractId == null ? requireId() : baseContractId;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public ContractKind getKind() {
        return kind;
    }

    public @Nullable UUID getBaseContractId() {
        return baseContractId;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    public @Nullable LocalDate getEndDate() {
        return endDate;
    }

    /** Phụ cấp cố định, xếp theo khoản để thứ tự ổn định. */
    public List<ContractComponent.Allowance> allowances() {
        return components.stream()
                .map(ContractComponent::allowance)
                .sorted(Comparator.comparing(ContractComponent.Allowance::componentId))
                .toList();
    }

    public Terms terms() {
        return new Terms(
                contractType,
                effectiveFrom,
                endDate,
                wageType,
                wage,
                taxMethod,
                socialInsurance,
                healthInsurance,
                unemploymentInsurance);
    }
}
