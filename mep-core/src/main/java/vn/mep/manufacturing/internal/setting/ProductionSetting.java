package vn.mep.manufacturing.internal.setting;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Cài đặt sản xuất của tenant: một dòng mỗi tenant; thiếu dòng là 0% (thiết kế GĐ 3 mục 5.1). */
@Entity
@Table(schema = "mfg", name = "production_setting")
@AuditTrail
public class ProductionSetting extends TenantEntity {

    @Column(name = "over_production_percent", nullable = false, precision = 9, scale = 4)
    private BigDecimal overProductionPercent;

    @Column(name = "over_issue_percent", nullable = false, precision = 9, scale = 4)
    private BigDecimal overIssuePercent;

    /** Dành cho JPA. */
    protected ProductionSetting() {
        this.overProductionPercent = BigDecimal.ZERO;
        this.overIssuePercent = BigDecimal.ZERO;
    }

    ProductionSetting(BigDecimal overProductionPercent, BigDecimal overIssuePercent) {
        this();
        change(overProductionPercent, overIssuePercent);
    }

    public BigDecimal getOverProductionPercent() {
        return overProductionPercent;
    }

    public BigDecimal getOverIssuePercent() {
        return overIssuePercent;
    }

    final void change(BigDecimal overProductionPercent, BigDecimal overIssuePercent) {
        this.overProductionPercent = Amounts.quantity(overProductionPercent);
        this.overIssuePercent = Amounts.quantity(overIssuePercent);
    }
}
