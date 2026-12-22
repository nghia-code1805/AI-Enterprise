package vn.mep.inventory.internal.stock;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.InventoryApi;
import vn.mep.platform.kernel.Amounts;

/** Cài {@link InventoryApi}: giữ hàng và số có thể bán qua {@link StockLedger}, trong transaction của người gọi. */
@Service
class DefaultInventoryApi implements InventoryApi {

    private final StockLedger ledger;

    DefaultInventoryApi(StockLedger ledger) {
        this.ledger = ledger;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal atp(UUID itemId, UUID warehouseId) {
        return ledger.atp(new StockLedger.BalanceKey(itemId, warehouseId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Reserved> reserve(String sourceDocType, UUID sourceDocId, List<ReserveLine> lines) {
        for (ReserveLine line : lines) {
            if (line.quantity().signum() < 0) {
                throw new IllegalArgumentException("Số xin giữ không được âm: " + line.sourceLineId());
            }
        }
        ledger.lock(lines.stream()
                .map(line -> new StockLedger.BalanceKey(line.itemId(), line.warehouseId()))
                .toList());
        List<Reserved> result = new ArrayList<>();
        for (ReserveLine line : lines) {
            BigDecimal held = ledger.setReservation(
                    sourceDocType,
                    sourceDocId,
                    line.sourceLineId(),
                    new StockLedger.BalanceKey(line.itemId(), line.warehouseId()),
                    Amounts.quantity(line.quantity()));
            result.add(new Reserved(line.sourceLineId(), held));
        }
        return List.copyOf(result);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseReservation(String sourceDocType, UUID sourceDocId) {
        List<StockLedger.BalanceKey> keys = ledger.activeReservationKeys(sourceDocType, sourceDocId);
        if (keys.isEmpty()) {
            return;
        }
        ledger.lock(keys);
        ledger.releaseAll(sourceDocType, sourceDocId);
    }
}
