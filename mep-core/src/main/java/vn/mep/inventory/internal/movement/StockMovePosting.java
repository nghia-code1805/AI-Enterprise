package vn.mep.inventory.internal.movement;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.PostedLine;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.inventory.events.OverheadMaterialIssued;
import vn.mep.inventory.events.StockTransferred;
import vn.mep.inventory.internal.stock.CostingMethod;
import vn.mep.inventory.internal.stock.Lot;
import vn.mep.inventory.internal.stock.LotAge;
import vn.mep.inventory.internal.stock.Lots;
import vn.mep.inventory.internal.stock.StockLedger;
import vn.mep.inventory.internal.stock.StockLedger.BalanceKey;
import vn.mep.inventory.internal.stock.StockLedger.Issued;
import vn.mep.inventory.internal.stock.StockLedger.Place;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.masterdata.WarehouseType;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.StockDateGuard;

/**
 * Ghi sổ tồn của một phiếu kho vừa duyệt đủ cấp (ADR 0046, thiết kế GĐ 2 mục 4.5), trong transaction duyệt: khóa mọi dòng tồn
 * sẽ đụng theo thứ tự, rồi từng dòng phiếu theo số dòng. Phiếu thường: nhập cộng tồn và giá trị (FIFO thêm lớp giá), xuất trừ
 * tồn và tính giá trị theo phương pháp của tenant (nhả trước phần giữ của chính dòng nguồn), chuyển xuất ở kho đi rồi nhập đúng
 * giá trị đó ở kho đến. Phiếu đảo hoàn đúng số lượng và giá trị của dòng gốc theo chiều ngược lại. Phiếu chuyển giữa hai đơn vị
 * hoặc qua kho hàng gửi bán phát sự kiện hạch toán ({@link StockTransferred}). Ngày phiếu phải chưa bị chốt giá thành
 * ({@link StockDateGuard}).
 */
@Component
class StockMovePosting {

    private final StockLedger ledger;
    private final MasterDataApi masterData;
    private final Lots lots;
    private final LotChecks lotChecks;
    private final PlatformApi platform;
    private final StockDateGuard dates;

    StockMovePosting(
            StockLedger ledger,
            MasterDataApi masterData,
            Lots lots,
            LotChecks lotChecks,
            PlatformApi platform,
            StockDateGuard dates) {
        this.ledger = ledger;
        this.masterData = masterData;
        this.lots = lots;
        this.lotChecks = lotChecks;
        this.platform = platform;
        this.dates = dates;
    }

    /** Ghi sổ tồn; dòng xuất và chuyển nhận giá trị ({@link StockMoveLine#valuate}). Trả các dòng đã ghi sổ cho chứng từ nguồn. */
    List<PostedLine> post(StockMove move) {
        dates.requireOpen(move.getDocDate());
        CostingMethod method = ledger.method();
        WarehouseInfo from = warehouse(move.getWarehouseId());
        WarehouseInfo to = move.getToWarehouseId() == null ? null : warehouse(move.getToWarehouseId());
        List<StockMoveLine> lines = move.sortedLines();
        Set<BalanceKey> keys = new LinkedHashSet<>();
        for (StockMoveLine line : lines) {
            keys.add(new BalanceKey(line.getItemId(), from.id()));
            if (to != null) {
                keys.add(new BalanceKey(line.getItemId(), to.id()));
            }
        }
        ledger.lock(keys);
        Map<UUID, ItemInfo> items = new HashMap<>();
        List<PostedLine> posted = new ArrayList<>();
        for (StockMoveLine line : lines) {
            ItemInfo item = items.computeIfAbsent(line.getItemId(), this::item);
            boolean serial = line.getLotId() != null
                    && lots.byId(line.getLotId()).map(Lot::isSerial).orElse(false);
            Place here = new Place(item.id(), from.id(), line.getLocationId(), line.getLotId());
            String what = "Dòng " + line.getLineNo() + " (" + item.code() + ", kho " + from.code() + ")";
            UUID lineId = line.requireId();
            BigDecimal quantity = line.getBaseQuantity();
            if (!move.isReversal()) {
                switch (move.direction()) {
                    case RECEIPT ->
                        ledger.receive(
                                here,
                                serial,
                                quantity,
                                amountOf(line),
                                method,
                                lineId,
                                move.getDocDate(),
                                List.of(),
                                what);
                    case ISSUE -> {
                        String sourceDocType = move.getSourceDocType();
                        UUID sourceLineId = line.getSourceLineId();
                        if (sourceDocType != null && sourceLineId != null) {
                            ledger.consumeReservation(sourceDocType, sourceLineId, here.key(), quantity);
                        }
                        Issued issued = ledger.issue(here, quantity, method, move.getDocDate(), what);
                        line.valuate(issued.value());
                    }
                    case TRANSFER -> {
                        WarehouseInfo target = Objects.requireNonNull(to, "to");
                        Issued issued = ledger.issue(here, quantity, method, move.getDocDate(), what);
                        Place there = new Place(item.id(), target.id(), line.getToLocationId(), line.getLotId());
                        ledger.receive(
                                there,
                                serial,
                                quantity,
                                issued.value(),
                                method,
                                lineId,
                                move.getDocDate(),
                                issued.chunks(),
                                "Dòng " + line.getLineNo() + " (" + item.code() + ", kho " + target.code() + ")");
                        line.valuate(issued.value());
                    }
                }
            } else {
                UUID originalLineId = Objects.requireNonNull(line.getOriginalLineId(), "originalLineId");
                BigDecimal amount = amountOf(line);
                switch (move.direction()) {
                    case RECEIPT -> ledger.undoReceive(here, quantity, amount, method, originalLineId, what);
                    case ISSUE ->
                        ledger.receive(
                                here, serial, quantity, amount, method, lineId, move.getDocDate(), List.of(), what);
                    case TRANSFER -> {
                        WarehouseInfo target = Objects.requireNonNull(to, "to");
                        Place there = new Place(item.id(), target.id(), line.getToLocationId(), line.getLotId());
                        ledger.undoReceive(
                                there,
                                quantity,
                                amount,
                                method,
                                originalLineId,
                                "Dòng " + line.getLineNo() + " (" + item.code() + ", kho " + target.code() + ")");
                        ledger.receive(
                                here, serial, quantity, amount, method, lineId, move.getDocDate(), List.of(), what);
                    }
                }
            }
            posted.add(new PostedLine(
                    lineId,
                    line.getSourceLineId(),
                    item.id(),
                    item.accountingGroup(),
                    quantity,
                    amountOf(line),
                    from.id(),
                    from.type() == WarehouseType.CONSIGNMENT));
        }
        for (LotChecks.Finding finding : lotChecks.of(move, true)) {
            LotAge skipped = finding.skipped();
            finding.line().recordLotIssue(finding.issue(), skipped == null ? null : skipped.lotId());
        }
        if (move.direction() == MoveDirection.TRANSFER) {
            publishTransfer(move, from, Objects.requireNonNull(to, "to"), lines, items);
        }
        if (move.getMoveType() == MoveType.OVERHEAD) {
            publishOverhead(move, lines, items);
        }
        return List.copyOf(posted);
    }

    /**
     * Phát INV-TRF, INV-CSG-OUT hoặc INV-CSG-IN theo chiều thực của hàng (phiếu đảo đi ngược phiếu gốc); chuyển giữa hai kho
     * thường cùng đơn vị, hoặc giá trị bằng 0, không có bút toán.
     */
    private void publishTransfer(
            StockMove move,
            WarehouseInfo from,
            WarehouseInfo to,
            List<StockMoveLine> lines,
            Map<UUID, ItemInfo> items) {
        WarehouseInfo source = move.isReversal() ? to : from;
        WarehouseInfo target = move.isReversal() ? from : to;
        boolean sourceConsignment = source.type() == WarehouseType.CONSIGNMENT;
        boolean targetConsignment = target.type() == WarehouseType.CONSIGNMENT;
        String eventType;
        if (!sourceConsignment && targetConsignment) {
            eventType = StockTransferred.EVENT_TYPE_CONSIGNMENT_OUT;
        } else if (sourceConsignment && !targetConsignment) {
            eventType = StockTransferred.EVENT_TYPE_CONSIGNMENT_IN;
        } else if (!source.orgUnitId().equals(target.orgUnitId())) {
            eventType = StockTransferred.EVENT_TYPE_TRANSFER;
        } else {
            return;
        }
        Map<String, BigDecimal> byGroup = new TreeMap<>();
        for (StockMoveLine line : lines) {
            String group = Objects.requireNonNull(items.get(line.getItemId()), "item")
                    .accountingGroup()
                    .name();
            byGroup.merge(group, amountOf(line), BigDecimal::add);
        }
        GroupAmounts amounts = GroupAmounts.of(byGroup);
        if (amounts.total().signum() == 0) {
            return;
        }
        StockTransferred event = new StockTransferred(
                StockTransferred.DOCUMENT_TYPE,
                move.requireId(),
                move.getDocNo(),
                move.getDocDate(),
                move.getOrgUnitId(),
                source.id(),
                target.id(),
                source.orgUnitId(),
                target.orgUnitId(),
                amounts,
                amounts.total(),
                move.isReversal());
        platform.publish(eventType, StockMoveService.TOPIC, move.requireId(), event);
    }

    /** Phát INV-OH (phiếu đảo: INV-OH-REV); phiếu giá trị 0 không có bút toán. */
    private void publishOverhead(StockMove move, List<StockMoveLine> lines, Map<UUID, ItemInfo> items) {
        Map<String, BigDecimal> byGroup = new TreeMap<>();
        List<OverheadMaterialIssued.Line> eventLines = new ArrayList<>();
        for (StockMoveLine line : lines) {
            ItemInfo item = Objects.requireNonNull(items.get(line.getItemId()), "item");
            OverheadUse use = Objects.requireNonNull(line.getOverhead(), "overhead");
            byGroup.merge(item.accountingGroup().name(), amountOf(line), BigDecimal::add);
            eventLines.add(new OverheadMaterialIssued.Line(
                    line.getLineNo(),
                    item.name(),
                    use.expenseAccount(),
                    use.orgUnitId(),
                    amountOf(line),
                    use.allocationMonths(),
                    use.allocationStart(),
                    use.allocationExpenseAccount()));
        }
        GroupAmounts amounts = GroupAmounts.of(byGroup);
        if (amounts.total().signum() == 0) {
            return;
        }
        platform.publish(
                move.isReversal() ? OverheadMaterialIssued.EVENT_TYPE_REVERSAL : OverheadMaterialIssued.EVENT_TYPE,
                StockMoveService.TOPIC,
                move.requireId(),
                new OverheadMaterialIssued(
                        move.documentType(),
                        move.requireId(),
                        move.getDocNo(),
                        move.getDocDate(),
                        move.getOrgUnitId(),
                        amounts,
                        amounts.total(),
                        eventLines));
    }

    private ItemInfo item(UUID itemId) {
        return masterData
                .item(itemId)
                .orElseThrow(() -> new IllegalStateException("Không có mặt hàng " + itemId + "."));
    }

    private WarehouseInfo warehouse(UUID warehouseId) {
        return masterData
                .warehouse(warehouseId)
                .orElseThrow(() -> new IllegalStateException("Không có kho " + warehouseId + "."));
    }

    private static BigDecimal amountOf(StockMoveLine line) {
        @Nullable BigDecimal amount = line.getAmount();
        return amount == null ? BigDecimal.ZERO : amount;
    }
}
