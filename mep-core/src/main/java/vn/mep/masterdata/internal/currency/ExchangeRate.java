package vn.mep.masterdata.internal.currency;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Tỷ giá của một ngoại tệ, ánh xạ {@code md.exchange_rate} (ADR 0041): VND cho một đơn vị ngoại tệ, scale 4. Chỉ thêm, không
 * sửa (database chặn); nhập sai thì thêm dòng mới cùng ngày, dòng ghi sau thay dòng trước.
 */
@Entity
@Table(schema = "md", name = "exchange_rate")
@AuditTrail
public class ExchangeRate extends TenantEntity {

    /** Thứ tự ghi do database cấp (identity); không bao giờ ghi từ ứng dụng. */
    @Column(name = "seq", insertable = false, updatable = false)
    private @Nullable Long seq;

    @Column(name = "currency_id", nullable = false, updatable = false)
    private UUID currencyId;

    @Column(name = "rate_date", nullable = false, updatable = false)
    private LocalDate rateDate;

    @Column(name = "buy_rate", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal buyRate;

    @Column(name = "sell_rate", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal sellRate;

    /** Dành cho JPA. */
    protected ExchangeRate() {
        this.currencyId = new UUID(0L, 0L);
        this.rateDate = LocalDate.EPOCH;
        this.buyRate = BigDecimal.ZERO;
        this.sellRate = BigDecimal.ZERO;
    }

    public ExchangeRate(UUID currencyId, LocalDate rateDate, BigDecimal buyRate, BigDecimal sellRate) {
        this.currencyId = Objects.requireNonNull(currencyId, "currencyId");
        this.rateDate = Objects.requireNonNull(rateDate, "rateDate");
        this.buyRate = Objects.requireNonNull(buyRate, "buyRate");
        this.sellRate = Objects.requireNonNull(sellRate, "sellRate");
    }

    public @Nullable Long getSeq() {
        return seq;
    }

    public UUID getCurrencyId() {
        return currencyId;
    }

    public LocalDate getRateDate() {
        return rateDate;
    }

    public BigDecimal getBuyRate() {
        return buyRate;
    }

    public BigDecimal getSellRate() {
        return sellRate;
    }
}
