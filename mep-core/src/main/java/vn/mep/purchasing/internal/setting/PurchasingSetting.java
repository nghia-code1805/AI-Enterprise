package vn.mep.purchasing.internal.setting;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Cài đặt mua hàng của tenant: một dòng mỗi tenant; thiếu dòng là dung sai 0 (thiết kế GĐ 2 mục 5.3). */
@Entity
@Table(schema = "pur", name = "purchasing_setting")
@AuditTrail
public class PurchasingSetting extends TenantEntity {

    @Column(name = "price_tolerance_percent", nullable = false, precision = 9, scale = 4)
    private BigDecimal priceTolerancePercent;

    protected PurchasingSetting() {
        this.priceTolerancePercent = BigDecimal.ZERO;
    }

    PurchasingSetting(BigDecimal priceTolerancePercent) {
        this.priceTolerancePercent = Amounts.quantity(priceTolerancePercent);
    }

    public BigDecimal getPriceTolerancePercent() {
        return priceTolerancePercent;
    }

    void change(BigDecimal priceTolerancePercent) {
        this.priceTolerancePercent = Amounts.quantity(priceTolerancePercent);
    }
}
