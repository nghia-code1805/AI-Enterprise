package vn.mep.purchasing.internal.rfq;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Một nhà cung cấp được hỏi giá và giá họ báo, ánh xạ {@code pur.rfq_supplier}. */
@Entity
@Table(schema = "pur", name = "rfq_supplier")
@AuditTrail
public class RfqSupplier extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rfq_id", nullable = false, updatable = false)
    private Rfq rfq;

    @Column(name = "seq_no", nullable = false, updatable = false)
    private int seqNo;

    @Column(name = "supplier_id", nullable = false, updatable = false)
    private UUID supplierId;

    @Column(name = "note", length = 500)
    private @Nullable String note;

    @OneToMany(mappedBy = "supplier", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RfqQuoteLine> quotes = new ArrayList<>();

    /** Dành cho JPA. */
    protected RfqSupplier() {
        this.supplierId = new UUID(0, 0);
    }

    RfqSupplier(Rfq rfq, int seqNo, UUID supplierId) {
        this.rfq = Objects.requireNonNull(rfq, "rfq");
        this.seqNo = seqNo;
        this.supplierId = Objects.requireNonNull(supplierId, "supplierId");
    }

    /** Thay cả báo giá: dòng không có trong {@code prices} là nhà cung cấp không báo. */
    void quote(@Nullable String newNote, Map<UUID, BigDecimal> prices) {
        this.note = newNote;
        quotes.removeIf(quote -> !prices.containsKey(quote.getRfqLineId()));
        Map<UUID, BigDecimal> added = new HashMap<>(prices);
        for (RfqQuoteLine quote : quotes) {
            quote.changePrice(Objects.requireNonNull(added.remove(quote.getRfqLineId()), "price"));
        }
        added.forEach((line, price) -> quotes.add(new RfqQuoteLine(this, line, price)));
    }

    public int getSeqNo() {
        return seqNo;
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public @Nullable String getNote() {
        return note;
    }

    /** Đơn giá theo id dòng hỏi giá. */
    public Map<UUID, BigDecimal> prices() {
        Map<UUID, BigDecimal> prices = new HashMap<>();
        quotes.forEach(quote -> prices.put(quote.getRfqLineId(), quote.getUnitPrice()));
        return prices;
    }
}
