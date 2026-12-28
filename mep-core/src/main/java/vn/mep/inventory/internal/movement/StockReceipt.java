package vn.mep.inventory.internal.movement;

import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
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

    /**
     * Giá trị chọn luồng duyệt: tổng giá trị dòng (đơn giá lấy từ nguồn). Phiếu xuất và chuyển chưa có giá trị trước khi ghi sổ nên không
     * có.
     */
    @Override
    public BigDecimal approvalAmount() {
        return sortedLines().stream()
                .map(StockMoveLine::getAmount)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
