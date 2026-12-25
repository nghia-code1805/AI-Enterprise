package vn.mep.hr.internal.payroll;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/** Kết quả của lần tính gần nhất trên đầu bảng lương; {@link PayrollRunner} ghi, ở đây chỉ đọc. */
@Embeddable
public class PayrollTotals {

    @Column(name = "calculated_no", insertable = false, updatable = false)
    private int calculatedNo;

    @Column(name = "calculated_at", insertable = false, updatable = false)
    private @Nullable Instant calculatedAt;

    @Column(name = "source_hash", length = 64, insertable = false, updatable = false)
    @JdbcTypeCode(SqlTypes.CHAR)
    private @Nullable String sourceHash;

    @Column(name = "headcount", insertable = false, updatable = false)
    private int headcount;

    @Column(name = "error_count", insertable = false, updatable = false)
    private int errorCount;

    @Column(name = "gross", insertable = false, updatable = false)
    private BigDecimal gross = BigDecimal.ZERO;

    @Column(name = "employee_insurance", insertable = false, updatable = false)
    private BigDecimal employeeInsurance = BigDecimal.ZERO;

    @Column(name = "income_tax", insertable = false, updatable = false)
    private BigDecimal incomeTax = BigDecimal.ZERO;

    @Column(name = "other_deductions", insertable = false, updatable = false)
    private BigDecimal otherDeductions = BigDecimal.ZERO;

    @Column(name = "net", insertable = false, updatable = false)
    private BigDecimal net = BigDecimal.ZERO;

    @Column(name = "employer_cost", insertable = false, updatable = false)
    private BigDecimal employerCost = BigDecimal.ZERO;

    /** Dành cho JPA và bảng lương mới. */
    protected PayrollTotals() {}

    public int getCalculatedNo() {
        return calculatedNo;
    }

    public @Nullable Instant getCalculatedAt() {
        return calculatedAt;
    }

    public @Nullable String getSourceHash() {
        return sourceHash;
    }

    public int getHeadcount() {
        return headcount;
    }

    public int getErrorCount() {
        return errorCount;
    }

    public BigDecimal getGross() {
        return gross;
    }

    public BigDecimal getEmployeeInsurance() {
        return employeeInsurance;
    }

    public BigDecimal getIncomeTax() {
        return incomeTax;
    }

    public BigDecimal getOtherDeductions() {
        return otherDeductions;
    }

    public BigDecimal getNet() {
        return net;
    }

    public BigDecimal getEmployerCost() {
        return employerCost;
    }
}
