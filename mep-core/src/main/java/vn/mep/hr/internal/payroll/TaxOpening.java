package vn.mep.hr.internal.payroll;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Số lũy kế của một nhân viên trong năm, phần trước khi dùng MEP, ánh xạ {@code hr.tax_opening}. */
@Entity
@Table(schema = "hr", name = "tax_opening")
@AuditTrail
class TaxOpening extends TenantEntity {

    /**
     * @param taxableIncome     thu nhập chịu thuế
     * @param employeeInsurance bảo hiểm người lao động đóng
     * @param dependentMonths   tổng số tháng của mọi người phụ thuộc
     */
    record Content(
            BigDecimal taxableIncome,
            BigDecimal employeeInsurance,
            BigDecimal taxWithheld,
            int dependentMonths,
            BigDecimal overtimeHours) {}

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "tax_year", nullable = false, updatable = false)
    private int taxYear;

    @AuditRedacted
    @Column(name = "taxable_income", nullable = false, precision = 19, scale = 0)
    private BigDecimal taxableIncome = BigDecimal.ZERO;

    @AuditRedacted
    @Column(name = "employee_insurance", nullable = false, precision = 19, scale = 0)
    private BigDecimal employeeInsurance = BigDecimal.ZERO;

    @AuditRedacted
    @Column(name = "tax_withheld", nullable = false, precision = 19, scale = 0)
    private BigDecimal taxWithheld = BigDecimal.ZERO;

    @Column(name = "dependent_months", nullable = false)
    private int dependentMonths;

    @Column(name = "overtime_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal overtimeHours = BigDecimal.ZERO;

    /** Dành cho JPA. */
    protected TaxOpening() {
        this.employeeId = new UUID(0L, 0L);
    }

    TaxOpening(UUID employeeId, int taxYear) {
        this.employeeId = employeeId;
        this.taxYear = taxYear;
    }

    void replace(Content content) {
        this.taxableIncome = content.taxableIncome();
        this.employeeInsurance = content.employeeInsurance();
        this.taxWithheld = content.taxWithheld();
        this.dependentMonths = content.dependentMonths();
        this.overtimeHours = Amounts.quantity(content.overtimeHours());
    }
}
