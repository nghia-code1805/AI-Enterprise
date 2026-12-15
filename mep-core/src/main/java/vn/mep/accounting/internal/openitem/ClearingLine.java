package vn.mep.accounting.internal.openitem;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/** Dòng của lần khớp, ánh xạ <b>chỉ đọc</b> {@code acc.clearing_line} (ADR 0034); trỏ về lần khớp và khoản mở bằng id. */
@Entity
@Immutable
@Table(schema = "acc", name = "clearing_line")
public class ClearingLine {

    @Id
    @Column(name = "id")
    private UUID id;

    @Column(name = "clearing_id")
    private UUID clearingId;

    @Column(name = "open_item_id")
    private UUID openItemId;

    @Column(name = "amount", precision = 19, scale = 0)
    private BigDecimal amount;

    /** Dành cho JPA: Hibernate ghi đè các giá trị tạm này khi nạp. */
    protected ClearingLine() {
        UUID none = new UUID(0L, 0L);
        this.id = none;
        this.clearingId = none;
        this.openItemId = none;
        this.amount = BigDecimal.ZERO;
    }

    public UUID getId() {
        return id;
    }

    public UUID getClearingId() {
        return clearingId;
    }

    public UUID getOpenItemId() {
        return openItemId;
    }

    public BigDecimal getAmount() {
        return amount;
    }
}
