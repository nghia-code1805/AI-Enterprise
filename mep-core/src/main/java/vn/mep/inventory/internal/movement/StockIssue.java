package vn.mep.inventory.internal.movement;

import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import java.util.List;
import vn.mep.inventory.MoveDirection;
import vn.mep.platform.kernel.AuditTrail;

/** Phiếu xuất kho ({@code STOCK_ISSUE}, số {@code PXK-…}). */
@Entity
@DiscriminatorValue("ISSUE")
@AuditTrail
public class StockIssue extends StockMove {

    protected StockIssue() {}

    StockIssue(Header header, List<StockMoveLine.Content> lines) {
        super(header, lines);
    }

    @Override
    public MoveDirection direction() {
        return MoveDirection.ISSUE;
    }

    @Override
    public List<String> exceptionFlowTypes() {
        return List.of(OVER_NORM_FLOW_TYPE);
    }
}
