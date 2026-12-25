package vn.mep.accounting.internal.costing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.posting.PostingAccounts;
import vn.mep.inventory.InventoryApi.VarianceMoved;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.manufacturing.ProductionOrderInfo;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.masterdata.WarehouseType;

/**
 * Dòng bút toán của chứng từ giá thành (MFG-CLOSE, thiết kế GĐ 3 mục 9.5 và 9.6). Sau bút toán, 621, 622, 627 bằng 0 và 154 của mỗi lệnh
 * bằng dở dang cuối trên bảng giá thành. Dòng cùng tài khoản, đơn vị, lệnh và bên được gộp làm một.
 */
@Component
class CostingJournal {

    private final PostingAccounts accounts;
    private final MasterDataApi masterData;
    private final ManufacturingApi manufacturing;

    CostingJournal(PostingAccounts accounts, MasterDataApi masterData, ManufacturingApi manufacturing) {
        this.accounts = accounts;
        this.masterData = masterData;
        this.manufacturing = manufacturing;
    }

    /** Gộp dòng; số âm đổi sang bên kia. */
    private static final class Lines {

        private record Key(
                String accountCode,
                @Nullable UUID orgUnitId,
                @Nullable UUID orderId,
                boolean debit) {}

        private final Map<Key, BigDecimal> amounts = new LinkedHashMap<>();

        void debit(String accountCode, @Nullable UUID orgUnitId, @Nullable UUID orderId, BigDecimal amount) {
            if (amount.signum() != 0) {
                amounts.merge(
                        new Key(accountCode, orgUnitId, orderId, amount.signum() > 0), amount.abs(), BigDecimal::add);
            }
        }

        void credit(String accountCode, @Nullable UUID orgUnitId, @Nullable UUID orderId, BigDecimal amount) {
            debit(accountCode, orgUnitId, orderId, amount.negate());
        }

        List<LedgerLine> toLedger(String description) {
            List<LedgerLine> lines = new ArrayList<>();
            amounts.forEach((key, amount) -> lines.add(new LedgerLine(
                    key.accountCode(),
                    key.debit() ? amount : BigDecimal.ZERO,
                    key.debit() ? BigDecimal.ZERO : amount,
                    description,
                    null,
                    null,
                    key.orgUnitId(),
                    null,
                    null,
                    key.orderId())));
            return lines;
        }
    }

    /** Bút toán của tháng, ngày {@code date} là ngày cuối tháng; rỗng khi không có số nào phải ghi. */
    List<LedgerLine> monthEnd(Costing.Input input, Costing.Result result, LocalDate date, String description) {
        Map<UUID, Costing.OrderInput> orders = new HashMap<>();
        input.orders().forEach(order -> orders.put(order.orderId(), order));
        String costOfSales = accounts.costOfSales(date);
        Lines lines = new Lines();
        for (Costing.Settlement part : result.settlements()) {
            UUID to = part.toOrderId();
            if (to == null) {
                lines.debit(costOfSales, part.orgUnitId(), null, part.amount());
            } else {
                Costing.OrderInput order = order(orders, to);
                lines.debit(order.wipAccount(), order.workshopId(), to, part.amount());
            }
            lines.credit(part.accountCode(), part.orgUnitId(), part.orderId(), part.amount());
        }
        for (Costing.Sheet sheet : result.sheets()) {
            Costing.OrderInput order = order(orders, sheet.orderId());
            lines.credit(order.wipAccount(), order.workshopId(), order.orderId(), sheet.variance());
        }
        for (Costing.Variance part : result.variances()) {
            switch (part.target()) {
                case STOCK ->
                    debitStock(
                            lines,
                            part.itemId(),
                            Objects.requireNonNull(part.warehouseId(), "warehouseId"),
                            date,
                            part.amount());
                case ORDER -> {
                    Costing.OrderInput user = order(orders, Objects.requireNonNull(part.orderId(), "orderId"));
                    lines.debit(input.materialAccount(), user.workshopId(), user.orderId(), part.amount());
                }
                case COGS -> lines.debit(costOfSales, null, null, part.amount());
            }
        }
        return lines.toLedger(description);
    }

    /**
     * Nơi nhận một phần chênh lệch của hàng đã rời kho sau cuối tháng: kho, lệnh còn tính giá thành, hoặc (cả hai trống) giá vốn.
     */
    record LateVariance(
            UUID itemId,
            @Nullable UUID warehouseId,
            @Nullable ProductionOrderInfo order,
            BigDecimal amount) {}

    /**
     * Quyết nơi nhận của từng phần ở ngày {@code date}. Lệnh đã đóng từ trước tháng của {@code date} không còn tính giá thành nữa nên phần
     * của nó vào giá vốn: để ở 621 thì không tháng nào nhận được số đó.
     */
    List<LateVariance> lateVariances(List<VarianceMoved> moved, LocalDate date) {
        Set<UUID> ids = new TreeSet<>();
        moved.stream()
                .map(VarianceMoved::productionOrderId)
                .filter(Objects::nonNull)
                .forEach(ids::add);
        Map<UUID, ProductionOrderInfo> open = new HashMap<>();
        for (ProductionOrderInfo order : ids.isEmpty() ? List.<ProductionOrderInfo>of() : manufacturing.orders(ids)) {
            LocalDate closedOn = order.closedOn();
            if (closedOn == null || !closedOn.isBefore(date.withDayOfMonth(1))) {
                open.put(order.id(), order);
            }
        }
        return moved.stream()
                .map(part -> new LateVariance(
                        part.itemId(),
                        part.warehouseId(),
                        part.productionOrderId() == null ? null : open.get(part.productionOrderId()),
                        part.amount()))
                .toList();
    }

    /** Bút toán chuyển tiếp phần của hàng đã rời kho sau cuối tháng, ghi ngày {@code date}. */
    List<LedgerLine> late(List<LateVariance> variances, LocalDate date, String description) {
        Lines lines = new Lines();
        for (LateVariance part : variances) {
            UUID warehouse = part.warehouseId();
            ProductionOrderInfo order = part.order();
            if (warehouse != null) {
                debitStock(lines, part.itemId(), warehouse, date, part.amount());
            } else if (order != null) {
                lines.debit(accounts.material(date), order.orgUnitId(), order.id(), part.amount());
            } else {
                lines.debit(accounts.costOfSales(date), null, null, part.amount());
            }
        }
        return lines.toLedger(description);
    }

    private void debitStock(Lines lines, UUID itemId, UUID warehouseId, LocalDate date, BigDecimal amount) {
        WarehouseInfo warehouse = masterData
                .warehouse(warehouseId)
                .orElseThrow(() -> new IllegalStateException("Không có kho " + warehouseId + "."));
        ItemInfo item = masterData
                .item(itemId)
                .orElseThrow(() -> new IllegalStateException("Không có mặt hàng " + itemId + "."));
        String account = warehouse.type() == WarehouseType.CONSIGNMENT
                ? accounts.consignment(date)
                : accounts.stock(item.accountingGroup(), date);
        lines.debit(account, warehouse.orgUnitId(), null, amount);
    }

    private static Costing.OrderInput order(Map<UUID, Costing.OrderInput> orders, UUID id) {
        return Objects.requireNonNull(orders.get(id), "lệnh của bảng giá thành");
    }
}
