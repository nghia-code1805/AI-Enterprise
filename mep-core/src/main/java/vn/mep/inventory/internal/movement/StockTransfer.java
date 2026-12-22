package vn.mep.inventory.internal.movement;

import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import java.util.List;
import vn.mep.inventory.MoveDirection;
import vn.mep.platform.kernel.AuditTrail;

/** Phiếu chuyển kho ({@code STOCK_TRANSFER}, số {@code PCK-…}). */
@Entity
@DiscriminatorValue("TRANSFER")
@AuditTrail
public class StockTransfer extends StockMove {

    protected StockTransfer() {}

    StockTransfer(Header header, List<StockMoveLine.Content> lines) {
        super(header, lines);
    }

    @Override
    public MoveDirection direction() {
        return MoveDirection.TRANSFER;
    }
}
