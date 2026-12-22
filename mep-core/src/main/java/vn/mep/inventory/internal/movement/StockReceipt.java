package vn.mep.inventory.internal.movement;

import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import java.util.List;
import vn.mep.inventory.MoveDirection;
import vn.mep.platform.kernel.AuditTrail;

/** Phiếu nhập kho ({@code STOCK_RECEIPT}, số {@code PNK-…}). */
@Entity
@DiscriminatorValue("RECEIPT")
@AuditTrail
public class StockReceipt extends StockMove {

    protected StockReceipt() {}

    StockReceipt(Header header, List<StockMoveLine.Content> lines) {
        super(header, lines);
    }

    @Override
    public MoveDirection direction() {
        return MoveDirection.RECEIPT;
    }
}
