package vn.mep.maintenance.internal.order;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.inventory.CheckPhase;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.PostedLine;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.StockMoveSource;
import vn.mep.inventory.StockMoveView;
import vn.mep.maintenance.internal.MaintenanceErrorCode;
import vn.mep.maintenance.internal.MaintenanceLock;
import vn.mep.maintenance.internal.equipment.Equipment;
import vn.mep.maintenance.internal.equipment.EquipmentRepository;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Phiếu xuất dùng chung lập từ phiếu bảo trì (thiết kế GĐ 5 lát 4 mục 6.1): thủ kho chỉ xuất đúng danh sách phụ tùng và không vượt số còn
 * lại. Bút toán là INV-OH của phiếu kho, không phát thêm sự kiện nào ở đây.
 * <p>
 * {@link #check} giữ {@link MaintenanceLock} trước khi kho khóa dòng tồn, nên hai phiếu xuất cùng duyệt không cùng lọt giới hạn. Phiếu đảo
 * thì luôn được, kể cả khi phiếu bảo trì đã hoàn thành.
 */
@Component
class OrderPartStockSource implements StockMoveSource {

    /** Loại chứng từ nguồn của phiếu kho. */
    static final String DOCUMENT_TYPE = "MAINTENANCE_ORDER";

    private final MaintenanceOrderRepository orders;
    private final OrderPartLedger ledger;
    private final EquipmentRepository equipment;
    private final MaintenanceLock lock;
    private final MasterDataApi masterData;
    private final PlatformApi platform;

    OrderPartStockSource(
            MaintenanceOrderRepository orders,
            OrderPartLedger ledger,
            EquipmentRepository equipment,
            MaintenanceLock lock,
            MasterDataApi masterData,
            PlatformApi platform) {
        this.orders = orders;
        this.ledger = ledger;
        this.equipment = equipment;
        this.lock = lock;
        this.masterData = masterData;
        this.platform = platform;
    }

    @Override
    public String sourceDocType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public MoveType moveType() {
        return MoveType.OVERHEAD;
    }

    @Override
    public SourceDraft draft(UUID orderId) {
        MaintenanceOrder order = open(orderId);
        UUID warehouseId = order.getPartsWarehouseId();
        if (warehouseId == null) {
            throw new BusinessException(
                    MaintenanceErrorCode.PARTS_INVALID,
                    "Phiếu " + order.getCode() + " chưa có danh sách phụ tùng.",
                    List.of(new FieldViolation("sourceDocId", "Người bảo trì ghi phụ tùng cần và chọn kho trước.")));
        }
        UUID orgUnitId = equipment
                .findById(order.getEquipmentId())
                .map(Equipment::getOrgUnitId)
                .orElseThrow(() -> new IllegalStateException("Mất thiết bị " + order.getEquipmentId()));
        boolean workshop = masterData.workshopUsable(orgUnitId);
        List<SourceDraft.Line> lines = new ArrayList<>();
        for (OrderPartLedger.Remaining part : ledger.remaining(orderId)) {
            ItemInfo item = masterData
                    .item(part.itemId())
                    .orElseThrow(() -> new IllegalStateException("Không có mặt hàng " + part.itemId()));
            String account = part.expenseAccount().isEmpty()
                    ? suggestedAccount(workshop, item.accountingGroup())
                    : part.expenseAccount();
            lines.add(new SourceDraft.Line(
                    part.partId(), item.id(), item.baseUomId(), part.quantity(), null, account, orgUnitId));
        }
        return new SourceDraft(warehouseId, null, null, lines, new SourceDraft.Origin(order.getCode(), orgUnitId));
    }

    /** Máy ở phân xưởng: vật liệu vào 6272, công cụ vào 6273 (TK-56); đơn vị khác thì người lập tự chọn. */
    private static @Nullable String suggestedAccount(boolean workshop, AccountingGroup group) {
        if (!workshop) {
            return null;
        }
        return group == AccountingGroup.TOOLS ? "6273" : "6272";
    }

    @Override
    public void check(StockMoveView move, CheckPhase phase) {
        lock.acquire();
        if (phase == CheckPhase.REVERSE) {
            return;
        }
        MaintenanceOrder order = open(move.sourceDocId());
        List<FieldViolation> violations = new ArrayList<>();
        if (!move.warehouseId().equals(order.getPartsWarehouseId())) {
            violations.add(new FieldViolation("warehouseId", "Phiếu bảo trì lấy phụ tùng ở kho khác."));
        }
        Map<UUID, OrderPartLedger.Remaining> parts = new HashMap<>();
        ledger.remaining(order.requireId()).forEach(part -> parts.put(part.partId(), part));
        Map<UUID, BigDecimal> requested = new HashMap<>();
        for (int i = 0; i < move.lines().size(); i++) {
            StockMoveView.Line line = move.lines().get(i);
            OrderPartLedger.Remaining part = parts.get(line.sourceLineId());
            if (part == null || !part.itemId().equals(line.itemId())) {
                violations.add(new FieldViolation(
                        "lines[" + i + "].sourceLineId", "Mặt hàng không còn trong danh sách phụ tùng của phiếu."));
            } else {
                requested.merge(part.partId(), line.baseQuantity(), BigDecimal::add);
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    MaintenanceErrorCode.PARTS_INVALID,
                    "Phiếu xuất không khớp danh sách phụ tùng của " + order.getCode() + ".",
                    violations);
        }
        requested.forEach((partId, quantity) -> {
            BigDecimal remaining = Objects.requireNonNull(parts.get(partId)).quantity();
            if (quantity.compareTo(remaining) > 0) {
                throw new BusinessException(
                        MaintenanceErrorCode.PARTS_EXCEEDED,
                        "Phiếu " + order.getCode() + " chỉ còn được xuất " + plain(remaining) + ", phiếu kho xuất "
                                + plain(quantity) + ". Cần thêm thì người bảo trì sửa danh sách phụ tùng.");
            }
        });
    }

    @Override
    public void posted(StockMoveView move, List<PostedLine> lines) {
        record(move, lines, false);
    }

    @Override
    public void reversed(StockMoveView reversal, List<PostedLine> lines) {
        record(reversal, lines, true);
    }

    private void record(StockMoveView move, List<PostedLine> lines, boolean reversal) {
        for (PostedLine line : lines) {
            ledger.add(
                    move.sourceDocId(),
                    Objects.requireNonNull(line.sourceLineId(), "sourceLineId"),
                    move.id(),
                    line.lineId(),
                    move.docDate(),
                    reversal ? line.baseQuantity().negate() : line.baseQuantity(),
                    reversal ? line.amount().negate() : line.amount());
        }
        platform.notifyChange(MaintenanceOrderFactory.TOPIC, move.sourceDocId());
    }

    private MaintenanceOrder open(UUID orderId) {
        MaintenanceOrder order = orders.findById(orderId)
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy phiếu bảo trì " + orderId));
        if (order.getStatus() != MaintenanceOrderStatus.OPEN) {
            throw new BusinessException(
                    MaintenanceErrorCode.ORDER_CLOSED,
                    "Phiếu " + order.getCode() + " đã hoàn thành hoặc đã hủy, không xuất thêm phụ tùng.");
        }
        return order;
    }

    private static String plain(BigDecimal quantity) {
        return quantity.stripTrailingZeros().toPlainString();
    }
}
