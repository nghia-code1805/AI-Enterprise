package vn.mep.inventory.internal.stock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.inventory.InventoryApi.ProductionVariance;
import vn.mep.inventory.InventoryApi.VarianceMoved;
import vn.mep.inventory.internal.stock.StockLedger.BalanceKey;
import vn.mep.inventory.internal.stock.StockLedger.IssuedTo;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.Shares;

/**
 * Đưa chênh lệch giá thành của một tháng vào giá trị tồn (thiết kế GĐ 3 mục 9.5). Với mỗi kho, phần của số hàng còn lại từ cuối tháng ở
 * lại kho; phần còn lại đi theo hàng: chia theo số lượng cho các kho đã nhận chuyển mà nay còn nhiều hơn cuối tháng, các lệnh đã nhận và
 * giá vốn. Không tìm thấy nơi đi thì vào giá vốn.
 */
@Component
class ProductionVariances {

    /** Mốc "tới nay" của câu đọc theo khoảng ngày: phiếu kho có thể mang ngày sau hôm nay. */
    private static final LocalDate FAR = LocalDate.of(9999, 12, 31);

    private final StockLedger ledger;

    ProductionVariances(StockLedger ledger) {
        this.ledger = ledger;
    }

    /** Một nơi hàng đã tới: kho, lệnh, hoặc giá vốn khi cả hai trống. */
    private record Place(
            @Nullable UUID warehouseId, @Nullable UUID orderId) {

        static final Place COGS = new Place(null, null);
    }

    private record Destination(Place place, BigDecimal quantity) {}

    List<VarianceMoved> apply(
            String sourceDocType, UUID sourceDocId, LocalDate date, LocalDate today, List<ProductionVariance> parts) {
        if (parts.isEmpty()) {
            return List.of();
        }
        if (!today.isAfter(date)) {
            throw new IllegalArgumentException("Ngày " + today + " phải sau ngày cuối tháng " + date + ".");
        }
        Map<UUID, List<ProductionVariance>> byItem = parts.stream()
                .collect(Collectors.groupingBy(ProductionVariance::itemId, TreeMap::new, Collectors.toList()));
        Set<UUID> items = byItem.keySet();
        CostingMethod method = ledger.method();
        Map<BalanceKey, BigDecimal> transferred = new HashMap<>();
        ledger.transferredAfter(date, items).stream()
                .filter(to -> to.quantity().signum() > 0)
                .forEach(to -> transferred.put(to.key(), to.quantity()));
        Set<BalanceKey> keys = new LinkedHashSet<>(transferred.keySet());
        parts.forEach(part -> keys.add(key(part)));
        ledger.lock(keys);
        Map<UUID, List<IssuedTo>> issued = ledger.issuedBetween(date.plusDays(1), FAR, items).stream()
                .collect(Collectors.groupingBy(IssuedTo::itemId));

        List<VarianceMoved> moved = new ArrayList<>();
        byItem.forEach((item, own) -> {
            Map<UUID, BigDecimal> closing = new HashMap<>();
            Map<UUID, BigDecimal> recorded = new HashMap<>();
            Map<UUID, BigDecimal> target = new TreeMap<>();
            BigDecimal gone = BigDecimal.ZERO;
            for (ProductionVariance part : own) {
                // FIFO xuất hàng cũ trước: chênh lệch thuộc về số hàng làm trong tháng nên rời kho sau cùng.
                BigDecimal bearing =
                        method == CostingMethod.FIFO ? part.quantity().min(part.produced()) : part.quantity();
                BigDecimal kept = ledger.remainingFrom(key(part), date, method).min(bearing);
                BigDecimal stays = kept.compareTo(bearing) == 0
                        ? part.amount()
                        : Amounts.divide(part.amount().multiply(kept), bearing, Amounts.VND_SCALE);
                closing.put(part.warehouseId(), part.quantity());
                recorded.put(part.warehouseId(), part.amount());
                target.put(part.warehouseId(), stays);
                gone = gone.add(part.amount().subtract(stays));
            }
            BigDecimal produced = own.get(0).produced();
            Map<Place, BigDecimal> away = new HashMap<>();
            if (gone.signum() != 0) {
                List<Destination> destinations =
                        destinations(item, date, method, closing, transferred, issued.getOrDefault(item, List.of()));
                List<BigDecimal> shares = Shares.split(
                        gone, destinations.stream().map(Destination::quantity).toList());
                for (int i = 0; i < destinations.size(); i++) {
                    Place place = destinations.get(i).place();
                    UUID warehouse = place.warehouseId();
                    if (warehouse != null) {
                        target.merge(warehouse, shares.get(i), BigDecimal::add);
                    } else {
                        away.merge(place, shares.get(i), BigDecimal::add);
                    }
                }
            }
            target.forEach((warehouse, amount) -> {
                BalanceKey key = new BalanceKey(item, warehouse);
                BigDecimal added = ledger.addValue(key, date, method, produced, amount);
                away.merge(Place.COGS, amount.subtract(added), BigDecimal::add);
                BigDecimal atMonthEnd = recorded.getOrDefault(warehouse, BigDecimal.ZERO);
                BigDecimal later = added.subtract(atMonthEnd);
                if (atMonthEnd.signum() != 0) {
                    ledger.recordProductionVariance(key, sourceDocType, sourceDocId, method, date, atMonthEnd);
                }
                if (later.signum() != 0) {
                    ledger.recordProductionVariance(key, sourceDocType, sourceDocId, method, today, later);
                    moved.add(new VarianceMoved(item, warehouse, null, later));
                }
            });
            away.entrySet().stream()
                    .filter(entry -> entry.getValue().signum() != 0)
                    .sorted(Comparator.comparing(
                            entry -> entry.getKey().orderId(), Comparator.nullsLast(Comparator.naturalOrder())))
                    .forEach(entry -> moved.add(
                            new VarianceMoved(item, null, entry.getKey().orderId(), entry.getValue())));
        });
        return List.copyOf(moved);
    }

    private List<Destination> destinations(
            UUID item,
            LocalDate date,
            CostingMethod method,
            Map<UUID, BigDecimal> closing,
            Map<BalanceKey, BigDecimal> transferred,
            List<IssuedTo> issued) {
        List<Destination> result = new ArrayList<>();
        transferred.entrySet().stream()
                .filter(entry -> entry.getKey().itemId().equals(item))
                .sorted(Comparator.comparing(entry -> entry.getKey().warehouseId()))
                .forEach(entry -> {
                    BalanceKey key = entry.getKey();
                    // Hàng chuyển tới rồi lại xuất tiếp đã nằm trong số xuất: chỉ tính phần kho còn nhiều hơn cuối
                    // tháng.
                    BigDecimal gained = ledger.remainingFrom(key, date, method)
                            .subtract(closing.getOrDefault(key.warehouseId(), BigDecimal.ZERO))
                            .min(entry.getValue());
                    if (gained.signum() > 0) {
                        result.add(new Destination(new Place(key.warehouseId(), null), gained));
                    }
                });
        issued.stream()
                .filter(to -> to.quantity().signum() > 0)
                .forEach(to -> result.add(new Destination(new Place(null, to.orderId()), to.quantity())));
        return result.isEmpty() ? List.of(new Destination(Place.COGS, BigDecimal.ONE)) : result;
    }

    private static BalanceKey key(ProductionVariance part) {
        return new BalanceKey(part.itemId(), part.warehouseId());
    }
}
