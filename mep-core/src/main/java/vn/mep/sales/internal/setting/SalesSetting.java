package vn.mep.sales.internal.setting;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Cài đặt bán hàng của tenant: một dòng mỗi tenant; thiếu dòng là chiết khấu tối đa 0% (thiết kế GĐ 2 mục 6.3). */
@Entity
@Table(schema = "sal", name = "sales_setting")
@AuditTrail
public class SalesSetting extends TenantEntity {

    @Column(name = "max_discount_percent", nullable = false, precision = 9, scale = 4)
    private BigDecimal maxDiscountPercent;

    protected SalesSetting() {
        this.maxDiscountPercent = BigDecimal.ZERO;
    }

    SalesSetting(BigDecimal maxDiscountPercent) {
        this.maxDiscountPercent = Amounts.quantity(maxDiscountPercent);
    }

    public BigDecimal getMaxDiscountPercent() {
        return maxDiscountPercent;
    }

    void change(BigDecimal maxDiscountPercent) {
        this.maxDiscountPercent = Amounts.quantity(maxDiscountPercent);
    }
}
