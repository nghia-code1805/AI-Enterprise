package vn.mep.purchasing.internal.purchasereturn;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.inventory.CheckPhase;
import vn.mep.inventory.InventoryApi;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.PostedLine;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.StockMoveSource;
import vn.mep.inventory.StockMoveView;
import vn.mep.inventory.StockPartnerType;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.purchasing.events.GoodsReturnReversed;
import vn.mep.purchasing.events.GoodsReturned;
import vn.mep.purchasing.internal.PurchasingErrorCode;
import vn.mep.purchasing.internal.order.PurchaseOrder;
import vn.mep.purchasing.internal.order.PurchaseOrderRepository;
import vn.mep.purchasing.internal.order.PurchaseOrderService;
import vn.mep.purchasing.internal.order.ReceiptLocks;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLine;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLineRepository;

/**
 * Nguồn phiếu xuất trả nhà cung cấp lập từ đơn mua (ADR 0068, cổng {@link StockMoveSource}). Dòng nguồn là <b>lần nhận hàng</b>, theo đơn vị cơ
 * sở và đúng lô đã nhận; đơn đã đóng vẫn trả được. Trả hàng không cần hóa đơn hay chứng từ giảm công nợ trước, và không đổi số đã nhận của
 * đơn mua.
 */
@Component
class PurchaseReturnStockSource implements StockMoveSource {

    private final PurchaseReturnLineRepository returnLines;
    private final GoodsReceiptLineRepository receiptLines;
    private final PurchaseOrderRepository orders;
    private final ReceiptLocks locks;
    private final InventoryApi inventory;
    private final MasterDataApi masterData;
    private final PlatformApi platform;

    PurchaseReturnStockSource(
            PurchaseReturnLineRepository returnLines,
            GoodsReceiptLineRepository receiptLines,
            PurchaseOrderRepository orders,
            ReceiptLocks locks,
            InventoryApi inventory,
            MasterDataApi masterData,
            PlatformApi platform) {
        this.returnLines = returnLines;
        this.receiptLines = receiptLines;
        this.orders = orders;
        this.locks = locks;
        this.inventory = inventory;
        this.masterData = masterData;
        this.platform = platform;
    }

    @Override
    public String sourceDocType() {
        return PurchaseOrder.DOCUMENT_TYPE;
    }

    @Override
    public MoveType moveType() {
        return MoveType.PURCHASE_RETURN;
    }

    @Override
    public SourceDraft draft(UUID sourceDocId) {
        PurchaseOrder order = order(sourceDocId);
        List<SourceDraft.Line> lines = new ArrayList<>();
        for (GoodsReceiptLine receipt : receiptLines.findActiveByOrder(sourceDocId)) {
            BigDecimal quantity = receipt.returnableQuantity();
            if (quantity.signum() <= 0) {
                continue;
            }
            UUID baseUom = masterData
                    .item(receipt.getItemId())
                    .orElseThrow(() -> new IllegalStateException("Không có mặt hàng " + receipt.getItemId() + "."))
                    .baseUomId();
            lines.add(new SourceDraft.Line(
                    receipt.requireId(),
                    receipt.getItemId(),
                    baseUom,
                    quantity,
                    null,
                    null,
                    null,
                    quantity,
                    lotOf(receipt)));
        }
        return new SourceDraft(
                order.getWarehouseId(),
                StockPartnerType.SUPPLIER,
                order.getSupplierId(),
                lines,
                new SourceDraft.Origin(Objects.requireNonNull(order.getDocNo(), "docNo"), order.getOrgUnitId()));
    }

    @Override
    public void check(StockMoveView move, CheckPhase phase) {
        if (move.reversalOfId() != null) {
            return;
        }
        PurchaseOrder order = order(move.sourceDocId());
        if (!order.getWarehouseId().equals(move.warehouseId())) {
            throw new BusinessException(
                    PurchasingErrorCode.REFERENCE_INVALID,
                    "Phiếu xuất trả không cùng kho với đơn mua.",
                    List.of(new FieldViolation("warehouseId", "Kho xuất phải là kho đã nhận hàng.")));
        }
        Map<UUID, GoodsReceiptLine> locked = locks.lock(move.lines().stream()
                .map(StockMoveView.Line::sourceLineId)
                .distinct()
                .toList());
        Map<UUID, BigDecimal> requested = new LinkedHashMap<>();
        List<FieldViolation> violations = new ArrayList<>();
        for (int i = 0; i < move.lines().size(); i++) {
            StockMoveView.Line line = move.lines().get(i);
            GoodsReceiptLine receipt = locked.get(line.sourceLineId());
            if (receipt == null
                    || !receipt.getPurchaseOrderId().equals(move.sourceDocId())
                    || !receipt.getItemId().equals(line.itemId())) {
                violations.add(new FieldViolation(
                        "lines[" + i + "].sourceLineId", "Dòng phiếu không trỏ đúng lần nhận hàng của đơn mua."));
            } else if (receipt.isReversed()) {
                violations.add(
                        new FieldViolation("lines[" + i + "].sourceLineId", "Phiếu nhập của lần nhận này đã bị đảo."));
            } else if (!Objects.equals(lotOf(receipt), line.lotId())) {
                violations.add(new FieldViolation("lines[" + i + "].lotNo", "Phải trả đúng lô hoặc serial đã nhận."));
            } else {
                requested.merge(line.sourceLineId(), line.baseQuantity(), BigDecimal::add);
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    PurchasingErrorCode.REFERENCE_INVALID, "Phiếu xuất trả không khớp hàng đã nhận.", violations);
        }
        requested.forEach((receiptId, quantity) -> {
            BigDecimal returnable =
                    Objects.requireNonNull(locked.get(receiptId), "receipt").returnableQuantity();
            if (quantity.compareTo(returnable) > 0) {
                violations.add(new FieldViolation(
                        "lines",
                        "Lần nhận chỉ còn " + returnable.stripTrailingZeros().toPlainString()
                                + " (đơn vị cơ sở) trả được, phiếu xuất "
                                + quantity.stripTrailingZeros().toPlainString() + "."));
            }
        });
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    PurchasingErrorCode.RETURN_EXCEEDS_RECEIPT, "Số trả vượt phần đã nhận chưa trả.", violations);
        }
    }

    @Override
    public void posted(StockMoveView move, List<PostedLine> lines) {
        PurchaseOrder order = order(move.sourceDocId());
        Map<UUID, GoodsReceiptLine> locked = locks.lock(lines.stream()
                .map(PurchaseReturnStockSource::receiptId)
                .distinct()
                .toList());
        Map<String, BigDecimal> byGroup = new HashMap<>();
        BigDecimal provisionalTotal = BigDecimal.ZERO;
        List<GoodsReturned.Line> eventLines = new ArrayList<>();
        UUID orgUnitId = null;
        for (PostedLine posted : lines) {
            GoodsReceiptLine receipt = Objects.requireNonNull(locked.get(receiptId(posted)), "receipt");
            orgUnitId = receipt.getOrgUnitId();
            BigDecimal provisional = receipt.provisionalFor(posted.baseQuantity());
            receipt.giveBack(posted.baseQuantity(), provisional);
            returnLines.save(new PurchaseReturnLine(
                    receipt,
                    move.id(),
                    posted.lineId(),
                    move.docDate(),
                    posted.baseQuantity(),
                    provisional,
                    posted.amount()));
            byGroup.merge(posted.accountingGroup().name(), posted.amount(), BigDecimal::add);
            provisionalTotal = provisionalTotal.add(provisional);
            eventLines.add(new GoodsReturned.Line(
                    posted.lineId(),
                    receipt.requireId(),
                    posted.itemId(),
                    posted.baseQuantity(),
                    provisional,
                    posted.amount()));
        }
        returnLines.flush();
        GroupAmounts cost = GroupAmounts.of(byGroup);
        BigDecimal gap = cost.total().subtract(provisionalTotal);
        platform.publish(
                GoodsReturned.EVENT_TYPE,
                PurchaseOrderService.TOPIC,
                order.requireId(),
                new GoodsReturned(
                        GoodsReturned.DOCUMENT_TYPE,
                        move.id(),
                        move.docNo(),
                        move.docDate(),
                        Objects.requireNonNull(orgUnitId, "orgUnitId"),
                        order.getSupplierId(),
                        order.requireId(),
                        cost,
                        provisionalTotal,
                        gap.max(BigDecimal.ZERO),
                        gap.negate().max(BigDecimal.ZERO),
                        eventLines));
        platform.notifyChange(PurchaseOrderService.TOPIC, order.requireId());
    }

    @Override
    public void reversed(StockMoveView reversal, List<PostedLine> lines) {
        UUID originalId = Objects.requireNonNull(reversal.reversalOfId(), "reversalOfId");
        List<PurchaseReturnLine> returned = returnLines.findByStockMoveId(originalId);
        Map<UUID, GoodsReceiptLine> locked = locks.lock(
                returned.stream().map(PurchaseReturnLine::getReceiptLineId).collect(Collectors.toSet()));
        UUID orgUnitId = null;
        for (PurchaseReturnLine line : returned) {
            GoodsReceiptLine receipt = Objects.requireNonNull(locked.get(line.getReceiptLineId()), "receipt");
            orgUnitId = receipt.getOrgUnitId();
            receipt.takeBack(line.getBaseQuantity(), line.getProvisionalAmount());
            line.markReversed();
        }
        returnLines.flush();
        platform.publish(
                GoodsReturnReversed.EVENT_TYPE,
                PurchaseOrderService.TOPIC,
                reversal.sourceDocId(),
                new GoodsReturnReversed(
                        GoodsReturned.DOCUMENT_TYPE,
                        reversal.id(),
                        reversal.docNo(),
                        reversal.docDate(),
                        Objects.requireNonNull(orgUnitId, "orgUnitId"),
                        originalId));
        platform.notifyChange(PurchaseOrderService.TOPIC, reversal.sourceDocId());
    }

    private static UUID receiptId(PostedLine line) {
        return Objects.requireNonNull(line.sourceLineId(), "sourceLineId");
    }

    private @Nullable UUID lotOf(GoodsReceiptLine receipt) {
        return inventory
                .moveLine(receipt.getStockMoveLineId())
                .orElseThrow(() ->
                        new IllegalStateException("Không có dòng phiếu nhập " + receipt.getStockMoveLineId() + "."))
                .lotId();
    }

    private PurchaseOrder order(UUID orderId) {
        PurchaseOrder order = orders.findById(orderId)
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy đơn mua " + orderId));
        if (order.getStatus() != DocumentStatus.APPROVED) {
            throw new BusinessException(PurchasingErrorCode.ORDER_NOT_OPEN, "Đơn mua chưa duyệt: chưa nhận hàng nào.");
        }
        return order;
    }
}
