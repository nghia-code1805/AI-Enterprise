package vn.mep.inventory.internal.stock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.InventoryApi;
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.MoveType;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.masterdata.WarehouseType;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.DocumentStatus;

/** Cài {@link InventoryApi}: giữ hàng và số có thể bán qua {@link StockLedger}, trong transaction của người gọi. */
@Service
class DefaultInventoryApi implements InventoryApi {

    private final StockLedger ledger;

    private final MasterDataApi masterData;

    private final JdbcClient jdbc;

    private final ProductionVariances productionVariances;

    DefaultInventoryApi(
            StockLedger ledger, MasterDataApi masterData, JdbcClient jdbc, ProductionVariances productionVariances) {
        this.ledger = ledger;
        this.masterData = masterData;
        this.jdbc = jdbc;
        this.productionVariances = productionVariances;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public StockOnHand onHand(UUID itemId, UUID warehouseId) {
        StockLedger.OnHand current = ledger.onHand(new StockLedger.BalanceKey(itemId, warehouseId));
        return new StockOnHand(current.quantity(), current.value());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<MoveLine> moveLine(UUID stockMoveLineId) {
        return jdbc.sql("""
                        select l.id, l.stock_move_id, m.direction, m.move_type, m.status, m.reversal_of_id is not null as reversal, l.item_id, l.uom_id,
                            l.quantity, coalesce(l.rejected_quantity, 0) as rejected,
                            l.base_quantity + coalesce(l.rejected_base_quantity, 0) as total_base, l.lot_id
                        from inv.stock_move_line l join inv.stock_move m on m.id = l.stock_move_id
                        where l.id = :id
                        """)
                .param("id", stockMoveLineId)
                .query((rs, row) -> new MoveLine(
                        rs.getObject("id", UUID.class),
                        rs.getObject("stock_move_id", UUID.class),
                        MoveType.of(MoveDirection.valueOf(rs.getString("direction")), rs.getString("move_type")),
                        DocumentStatus.valueOf(rs.getString("status")),
                        rs.getBoolean("reversal"),
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("uom_id", UUID.class),
                        rs.getBigDecimal("quantity"),
                        rs.getBigDecimal("rejected"),
                        rs.getBigDecimal("total_base"),
                        rs.getObject("lot_id", UUID.class)))
                .optional();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, BigDecimal> standardStock() {
        Map<UUID, Boolean> standard = new HashMap<>();
        Map<UUID, BigDecimal> stock = new HashMap<>();
        jdbc.sql("select item_id, warehouse_id, quantity from inv.stock_balance where quantity > 0")
                .query((rs, row) -> new WarehouseStock(
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("warehouse_id", UUID.class),
                        rs.getBigDecimal("quantity")))
                .list()
                .forEach(line -> {
                    if (standard.computeIfAbsent(line.warehouseId(), this::isStandard)) {
                        stock.merge(line.itemId(), line.quantity(), BigDecimal::add);
                    }
                });
        return stock;
    }

    private record WarehouseStock(UUID itemId, UUID warehouseId, BigDecimal quantity) {}

    private boolean isStandard(UUID warehouseId) {
        return masterData
                .warehouse(warehouseId)
                .filter(warehouse -> warehouse.type() == WarehouseType.STANDARD)
                .isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hasUnpostedMoves(String sourceDocType, UUID sourceDocId) {
        return jdbc.sql("""
                        select exists (select 1 from inv.stock_move
                            where source_doc_type = :type and source_doc_id = :id and status <> 'POSTED')
                        """)
                .param("type", sourceDocType)
                .param("id", sourceDocId)
                .query(Boolean.class)
                .single();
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

    private record ValueKey(AccountingGroup group, UUID orgUnitId, boolean consignment) {}

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<StockValue> valuation(LocalDate date) {
        List<StockLedger.ValueAt> values = ledger.valuesAt(date);
        Map<UUID, AccountingGroup> groups = masterData.accountingGroups(
                values.stream().map(value -> value.key().itemId()).distinct().toList());
        Map<UUID, WarehouseInfo> warehouses = new HashMap<>();
        Map<ValueKey, BigDecimal> totals = new LinkedHashMap<>();
        for (StockLedger.ValueAt value : values) {
            WarehouseInfo warehouse = warehouses.computeIfAbsent(
                    value.key().warehouseId(),
                    id -> masterData
                            .warehouse(id)
                            .orElseThrow(() -> new IllegalStateException("Không có kho " + id + ".")));
            AccountingGroup group =
                    Objects.requireNonNull(groups.get(value.key().itemId()), "accountingGroup");
            totals.merge(
                    new ValueKey(group, warehouse.orgUnitId(), warehouse.type() == WarehouseType.CONSIGNMENT),
                    value.value(),
                    BigDecimal::add);
        }
        return totals.entrySet().stream()
                .filter(total -> total.getValue().signum() != 0)
                .map(total -> new StockValue(
                        total.getKey().group(),
                        total.getKey().orgUnitId(),
                        total.getKey().consignment(),
                        total.getValue()))
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal openingValue(AccountingGroup group, LocalDate date) {
        Map<UUID, BigDecimal> values = ledger.openingValues(date);
        Map<UUID, AccountingGroup> groups = masterData.accountingGroups(values.keySet());
        return values.entrySet().stream()
                .filter(value -> groups.get(value.getKey()) == group)
                .map(Map.Entry::getValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<ProductionFlow> productionFlows(YearMonth month, Set<UUID> itemIds) {
        if (itemIds.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<ClosingStock>> closing = new HashMap<>();
        for (StockLedger.QuantityAt at : ledger.quantitiesAt(month.atEndOfMonth(), itemIds)) {
            UUID warehouseId = at.key().warehouseId();
            WarehouseInfo warehouse = masterData
                    .warehouse(warehouseId)
                    .orElseThrow(() -> new IllegalStateException("Không có kho " + warehouseId + "."));
            closing.computeIfAbsent(at.key().itemId(), item -> new ArrayList<>())
                    .add(new ClosingStock(
                            warehouseId,
                            warehouse.orgUnitId(),
                            warehouse.type() == WarehouseType.CONSIGNMENT,
                            at.quantity()));
        }
        Map<UUID, List<Issued>> issued = new HashMap<>();
        for (StockLedger.IssuedTo to : ledger.issuedBetween(month.atDay(1), month.atEndOfMonth(), itemIds)) {
            issued.computeIfAbsent(to.itemId(), item -> new ArrayList<>()).add(new Issued(to.orderId(), to.quantity()));
        }
        return itemIds.stream()
                .sorted()
                .map(item -> new ProductionFlow(
                        item,
                        List.copyOf(closing.getOrDefault(item, List.of())),
                        List.copyOf(issued.getOrDefault(item, List.of()))))
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<VarianceMoved> applyProductionVariance(
            String sourceDocType, UUID sourceDocId, LocalDate date, LocalDate today, List<ProductionVariance> parts) {
        return productionVariances.apply(sourceDocType, sourceDocId, date, today, parts);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<CostAdjusted> adjustCost(
            String sourceDocType, UUID sourceDocId, LocalDate date, List<CostAdjustment> lines) {
        List<StockLedger.ReceiptLine> receipts = new ArrayList<>();
        for (CostAdjustment line : lines) {
            receipts.add(ledger.postedReceiptLine(line.stockMoveLineId())
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Dòng " + line.stockMoveLineId() + " không phải dòng nhập của phiếu kho đã ghi sổ.")));
        }
        CostingMethod method = ledger.method();
        ledger.lock(receipts.stream().map(StockLedger.ReceiptLine::key).toList());
        List<CostAdjusted> result = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            CostAdjustment line = lines.get(i);
            StockLedger.ReceiptLine receipt = receipts.get(i);
            StockLedger.Split split = ledger.adjustValue(
                    receipt,
                    Amounts.vnd(line.delta()),
                    line.quantity(),
                    method,
                    sourceDocType,
                    sourceDocId,
                    line.sourceLineId(),
                    date);
            AccountingGroup group = masterData
                    .item(receipt.key().itemId())
                    .map(ItemInfo::accountingGroup)
                    .orElseThrow(() -> new IllegalStateException(
                            "Không có mặt hàng " + receipt.key().itemId() + "."));
            result.add(new CostAdjusted(
                    line.sourceLineId(),
                    receipt.key().itemId(),
                    group,
                    receipt.key().warehouseId(),
                    split.stockAmount(),
                    split.issuedAmount()));
        }
        return List.copyOf(result);
    }
}
