package vn.mep.inventory.internal.count;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.inventory.events.StockCountAdjusted;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.inventory.internal.stock.CostingMethod;
import vn.mep.inventory.internal.stock.Lot;
import vn.mep.inventory.internal.stock.Lots;
import vn.mep.inventory.internal.stock.StockLedger;
import vn.mep.inventory.internal.stock.StockLedger.BalanceKey;
import vn.mep.inventory.internal.stock.StockLedger.OnHand;
import vn.mep.inventory.internal.stock.StockLedger.Place;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.LocationInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.masterdata.WarehouseType;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.StockDateGuard;
import vn.mep.platform.kernel.TextSearch;

/**
 * Kiểm kê kho (thiết kế GĐ 2 mục 4.6, D-16, K-10): lập, nhập số đếm, trình ({@code inventory.stock-count:create}, theo phạm vi kho),
 * duyệt hai cấp và trả về ({@code :approve}), xem ({@code :read}).
 * <ul>
 *   <li>Lập: hệ thống chép mọi chỗ còn tồn của kho (hoặc của các mặt hàng chọn) kèm số hệ thống; người đếm nhập số thực tế, thêm được dòng
 *       cho hàng thấy ở chỗ hệ thống không có.</li>
 *   <li>Mỗi lần duyệt so số hệ thống trên biên bản với tồn hiện tại: đã có phiếu kho ghi sổ sau lúc chép thì {@code STOCK_COUNT_STALE};
 *       trả về nháp rồi {@link #recalculate} chép lại.</li>
 *   <li>Duyệt cấp cuối điều chỉnh tồn trong cùng transaction (hàng thiếu xuất theo phương pháp giá, hàng thừa nhập theo giá bình quân
 *       hiện tại, mặt hàng đã hết tồn thì theo giá người lập nhập), phát INV-ADJ rồi {@code POSTED}. Không có phiếu đảo: kiểm sai thì
 *       kiểm kê lại.</li>
 * </ul>
 */
@Service
public class StockCountService {

    static final String TOPIC = "inv.stock_count";

    private static final String READ = "inventory.stock-count:read";
    static final int MAX_LINES = 5000;

    private final StockCountRepository counts;
    private final StockLedger ledger;
    private final Lots lots;
    private final MasterDataApi masterData;
    private final DataScopes scopes;
    private final DocumentLifecycle lifecycle;
    private final PlatformApi platform;
    private final JdbcClient jdbc;
    private final StockDateGuard dates;

    StockCountService(
            StockCountRepository counts,
            StockLedger ledger,
            Lots lots,
            MasterDataApi masterData,
            DataScopes scopes,
            DocumentLifecycle lifecycle,
            PlatformApi platform,
            JdbcClient jdbc,
            StockDateGuard dates) {
        this.counts = counts;
        this.ledger = ledger;
        this.lots = lots;
        this.masterData = masterData;
        this.scopes = scopes;
        this.lifecycle = lifecycle;
        this.platform = platform;
        this.jdbc = jdbc;
        this.dates = dates;
    }

    /**
     * Một dòng người đếm gửi; số hệ thống do hệ thống điền.
     *
     * @param lotNo    số lô hoặc serial; hàng thừa của lô chưa có thì tạo lô mới (trừ mặt hàng có hạn dùng)
     * @param counted  số đếm theo đơn vị cơ sở; trống là chưa đếm
     * @param unitCost giá nhập của hàng thừa khi mặt hàng không còn tồn ở kho
     */
    public record LineInput(
            UUID itemId,
            @Nullable UUID locationId,
            @Nullable String lotNo,
            @Nullable BigDecimal counted,
            @Nullable BigDecimal unitCost,
            @Nullable String note) {

        public LineInput {
            Objects.requireNonNull(itemId, "itemId");
        }
    }

    /** Chỗ để hàng trong một kho. */
    private record Spot(
            UUID itemId,
            @Nullable UUID locationId,
            @Nullable UUID lotId) {}

    @PreAuthorize("hasAuthority('inventory.stock-count:read')")
    @Transactional(readOnly = true)
    public Page<StockCount> page(
            LocalDate from,
            LocalDate to,
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable UUID warehouseId,
            Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        Specification<StockCount> inRange = (root, query, cb) -> cb.between(root.get("docDate"), from, to);
        return counts.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", status))
                        .and(TextSearch.equal("warehouseId", warehouseId))
                        .and(TextSearch.of(q).in("docNo", "note")),
                pageable);
    }

    @PreAuthorize("hasAuthority('inventory.stock-count:read')")
    @Transactional(readOnly = true)
    public StockCount get(UUID id) {
        return loaded(readable(id));
    }

    /** Số lô theo id của các dòng, cho phản hồi. */
    @PreAuthorize("hasAuthority('inventory.stock-count:read')")
    @Transactional(readOnly = true)
    public Map<UUID, String> lotNumbers(StockCount count) {
        Map<UUID, String> numbers = new HashMap<>();
        for (StockCountLine line : count.sortedLines()) {
            UUID lotId = line.getLotId();
            if (lotId != null && !numbers.containsKey(lotId)) {
                lots.byId(lotId).ifPresent(lot -> numbers.put(lotId, lot.getLotNo()));
            }
        }
        return numbers;
    }

    /**
     * Lập biên bản: chép mọi chỗ còn tồn của kho, hoặc chỉ của {@code itemIds}; dòng xếp theo đường đi trong kho.
     *
     * @throws BusinessException {@code STOCK_COUNT_INVALID}, {@code FORBIDDEN} (kho ngoài phạm vi)
     */
    @PreAuthorize("hasAuthority('inventory.stock-count:create')")
    @Transactional
    public StockCount create(UUID warehouseId, LocalDate docDate, @Nullable String note, List<UUID> itemIds) {
        WarehouseInfo warehouse = countable(warehouseId);
        requireScope("inventory.stock-count:create", warehouse);
        Set<UUID> chosen = new HashSet<>(itemIds);
        List<StockCountLine.Content> lines = new ArrayList<>();
        systemQuantities(warehouseId).forEach((spot, quantity) -> {
            if (quantity.signum() > 0 && (chosen.isEmpty() || chosen.contains(spot.itemId()))) {
                lines.add(new StockCountLine.Content(
                        spot.itemId(), spot.locationId(), spot.lotId(), quantity, null, null, null));
            }
        });
        if (lines.size() > MAX_LINES) {
            throw invalid(List.of(new FieldViolation(
                    "itemIds", "Kho có " + lines.size() + " chỗ để hàng, quá " + MAX_LINES + ": chia theo mặt hàng.")));
        }
        sortByPlace(warehouseId, lines);
        StockCount saved =
                counts.saveAndFlush(new StockCount(warehouse.orgUnitId(), docDate, warehouseId, note, lines));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Nhập số đếm: thay ngày, ghi chú và cả bộ dòng; số hệ thống của mọi dòng chép lại theo tồn hiện tại.
     *
     * @throws BusinessException {@code STOCK_COUNT_INVALID}, {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('inventory.stock-count:create')")
    @Transactional
    public StockCount update(
            UUID id, long expectedVersion, LocalDate docDate, @Nullable String note, List<LineInput> inputs) {
        StockCount count = editable(id, expectedVersion);
        List<StockCountLine.Content> lines = resolve(count.getWarehouseId(), inputs);
        count.changeHeader(docDate, note);
        count.replaceLines(lines);
        return saved(count);
    }

    /** Chép lại số hệ thống theo tồn hiện tại, giữ số đếm. */
    @PreAuthorize("hasAuthority('inventory.stock-count:create')")
    @Transactional
    public StockCount recalculate(UUID id, long expectedVersion) {
        StockCount count = editable(id, expectedVersion);
        Map<Spot, BigDecimal> system = systemQuantities(count.getWarehouseId());
        count.replaceLines(count.sortedLines().stream()
                .map(line -> new StockCountLine.Content(
                        line.getItemId(),
                        line.getLocationId(),
                        line.getLotId(),
                        system.getOrDefault(spot(line), BigDecimal.ZERO),
                        line.getCountedQuantity(),
                        line.getUnitCost(),
                        line.getNote()))
                .toList());
        return saved(count);
    }

    @PreAuthorize("hasAuthority('inventory.stock-count:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        StockCount count = find(id);
        ETags.requireVersion(count, expectedVersion);
        requireDraft(count);
        requireScope("inventory.stock-count:create", warehouse(count.getWarehouseId()));
        counts.delete(count);
        counts.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** @throws BusinessException {@code STOCK_COUNT_INVALID}, {@code STOCK_COUNT_STALE}, {@code APPROVAL_FLOW_MISSING} */
    @PreAuthorize("hasAuthority('inventory.stock-count:create')")
    @Transactional
    public StockCount submit(UUID id, @Nullable String comment) {
        StockCount count = loaded(find(id));
        requireScope("inventory.stock-count:create", warehouse(count.getWarehouseId()));
        countable(count.getWarehouseId());
        requireCounted(count);
        requireCurrent(count);
        lifecycle.submit(count, comment);
        return saved(count);
    }

    /**
     * Duyệt một cấp; duyệt đủ cấp thì điều chỉnh tồn và phát INV-ADJ.
     *
     * @throws BusinessException {@code CONFLICT}, {@code STOCK_COUNT_STALE}, {@code STOCK_COUNT_INVALID}, {@code INSUFFICIENT_STOCK}
     *     (hàng thiếu lấn vào phần đang giữ cho đơn bán), lỗi của khung chứng từ
     */
    @PreAuthorize("hasAuthority('inventory.stock-count:approve')")
    @Transactional
    public StockCount approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        StockCount count = loaded(find(id));
        ETags.requireVersion(count, expectedVersion);
        requireScope("inventory.stock-count:approve", warehouse(count.getWarehouseId()));
        requireCurrent(count);
        DocumentStatus status = lifecycle.approve(count, comment, exceptionReason);
        counts.saveAndFlush(count);
        if (status == DocumentStatus.APPROVED) {
            post(count);
            counts.saveAndFlush(count);
            lifecycle.markPosted(count);
        }
        return saved(count);
    }

    @PreAuthorize("hasAuthority('inventory.stock-count:approve')")
    @Transactional
    public StockCount returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        StockCount count = loaded(find(id));
        ETags.requireVersion(count, expectedVersion);
        requireScope("inventory.stock-count:approve", warehouse(count.getWarehouseId()));
        lifecycle.returnToDraft(count, comment);
        return saved(count);
    }

    @PreAuthorize("hasAuthority('inventory.stock-count:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    /** Điều chỉnh tồn dưới khóa, hàng thiếu trước hàng thừa sau: serial để nhầm vị trí thì rời chỗ cũ rồi mới vào chỗ mới. */
    private void post(StockCount count) {
        dates.requireOpen(count.getDocDate());
        UUID warehouseId = count.getWarehouseId();
        Set<BalanceKey> keys = new LinkedHashSet<>();
        count.sortedLines().forEach(line -> keys.add(new BalanceKey(line.getItemId(), warehouseId)));
        ledger.lock(keys);
        requireCurrent(count);
        Map<BalanceKey, OnHand> before = new HashMap<>();
        keys.forEach(key -> before.put(key, ledger.onHand(key)));
        CostingMethod method = ledger.method();
        Map<String, BigDecimal> shortage = new HashMap<>();
        Map<String, BigDecimal> surplus = new HashMap<>();
        BigDecimal shortageTotal = BigDecimal.ZERO;
        BigDecimal surplusTotal = BigDecimal.ZERO;
        for (StockCountLine line : count.sortedLines()) {
            if (line.difference().signum() < 0) {
                ItemInfo item = item(line.getItemId());
                BigDecimal value = ledger.issue(
                                place(line, warehouseId),
                                line.difference().negate(),
                                method,
                                count.getDocDate(),
                                "Dòng " + line.getLineNo() + " (" + item.code() + ", thiếu khi kiểm kê)")
                        .value();
                line.valuate(value);
                shortage.merge(item.accountingGroup().name(), value, BigDecimal::add);
                shortageTotal = shortageTotal.add(value);
            }
        }
        for (StockCountLine line : count.sortedLines()) {
            if (line.difference().signum() > 0) {
                ItemInfo item = item(line.getItemId());
                OnHand onHand = Objects.requireNonNull(before.get(new BalanceKey(item.id(), warehouseId)), "onHand");
                BigDecimal value = surplusValue(line, onHand);
                ledger.receive(
                        place(line, warehouseId),
                        item.tracking() == ItemTracking.SERIAL,
                        line.difference(),
                        value,
                        method,
                        null,
                        count.getDocDate(),
                        List.of(),
                        "Dòng " + line.getLineNo() + " (" + item.code() + ", thừa khi kiểm kê)");
                line.valuate(value);
                surplus.merge(item.accountingGroup().name(), value, BigDecimal::add);
                surplusTotal = surplusTotal.add(value);
            }
        }
        count.totals(shortageTotal, surplusTotal);
        if (shortageTotal.signum() != 0 || surplusTotal.signum() != 0) {
            platform.publish(
                    StockCountAdjusted.EVENT_TYPE,
                    TOPIC,
                    count.requireId(),
                    new StockCountAdjusted(
                            StockCountAdjusted.DOCUMENT_TYPE,
                            count.requireId(),
                            count.getDocNo(),
                            count.getDocDate(),
                            count.getOrgUnitId(),
                            warehouseId,
                            GroupAmounts.of(shortage),
                            shortageTotal,
                            GroupAmounts.of(surplus),
                            surplusTotal));
        }
    }

    private static BigDecimal surplusValue(StockCountLine line, OnHand before) {
        if (before.quantity().signum() > 0) {
            return before.averageValueOf(line.difference());
        }
        return Amounts.lineAmount(
                line.difference(), Objects.requireNonNull(line.getUnitCost(), "unitCost của hàng thừa hết tồn"));
    }

    /** Kiểm và dựng các dòng người đếm gửi. */
    private List<StockCountLine.Content> resolve(UUID warehouseId, List<LineInput> inputs) {
        List<FieldViolation> violations = new ArrayList<>();
        if (inputs.isEmpty() || inputs.size() > MAX_LINES) {
            throw invalid(List.of(new FieldViolation("lines", "Biên bản có từ 1 đến " + MAX_LINES + " dòng.")));
        }
        Map<Spot, BigDecimal> system = systemQuantities(warehouseId);
        Set<Spot> seen = new HashSet<>();
        List<StockCountLine.Content> lines = new ArrayList<>();
        for (int i = 0; i < inputs.size(); i++) {
            LineInput input = inputs.get(i);
            String path = "lines[" + i + "].";
            int before = violations.size();
            ItemInfo item = masterData.item(input.itemId()).orElse(null);
            if (item == null || !item.stocked()) {
                violations.add(new FieldViolation(path + "itemId", "Không có mặt hàng lưu kho này."));
                continue;
            }
            UUID locationId = input.locationId();
            if (locationId != null
                    && masterData
                            .location(locationId)
                            .map(LocationInfo::warehouseId)
                            .filter(warehouseId::equals)
                            .isEmpty()) {
                violations.add(new FieldViolation(path + "locationId", "Vị trí không thuộc kho kiểm kê."));
            }
            BigDecimal counted = input.counted();
            if (counted != null
                    && (counted.signum() < 0 || counted.stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE)) {
                violations.add(new FieldViolation(path + "countedQuantity", "Số đếm không âm, tối đa bốn chữ số lẻ."));
            }
            if (item.tracking() == ItemTracking.SERIAL && counted != null && counted.compareTo(BigDecimal.ONE) > 0) {
                violations.add(new FieldViolation(path + "countedQuantity", "Mỗi serial đếm 0 hoặc 1."));
            }
            BigDecimal unitCost = input.unitCost();
            if (unitCost != null
                    && (unitCost.signum() < 0 || unitCost.stripTrailingZeros().scale() > Amounts.UNIT_PRICE_SCALE)) {
                violations.add(new FieldViolation(path + "unitCost", "Đơn giá không âm, tối đa bốn chữ số lẻ."));
            }
            UUID lotId = lot(item, input.lotNo(), path, violations);
            if (violations.size() > before) {
                continue;
            }
            Spot spot = new Spot(item.id(), locationId, lotId);
            if (!seen.add(spot)) {
                violations.add(new FieldViolation(path + "itemId", "Chỗ để hàng này đã có ở dòng khác."));
                continue;
            }
            lines.add(new StockCountLine.Content(
                    item.id(),
                    locationId,
                    lotId,
                    system.getOrDefault(spot, BigDecimal.ZERO),
                    counted,
                    unitCost,
                    input.note()));
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        return lines;
    }

    private @Nullable UUID lot(ItemInfo item, @Nullable String lotNo, String path, List<FieldViolation> violations) {
        boolean given = lotNo != null && !lotNo.isBlank();
        if (item.tracking() == ItemTracking.NONE) {
            if (given) {
                violations.add(new FieldViolation(path + "lotNo", "Mặt hàng " + item.code() + " không theo dõi lô."));
            }
            return null;
        }
        if (lotNo == null || lotNo.isBlank()) {
            violations.add(new FieldViolation(path + "lotNo", "Nhập số lô hoặc serial."));
            return null;
        }
        Optional<Lot> existing = lots.find(item.id(), lotNo);
        if (existing.isEmpty() && item.hasExpiry()) {
            violations.add(new FieldViolation(
                    path + "lotNo", "Không có lô này; lô mới của mặt hàng có hạn dùng phải nhập bằng phiếu nhập kho."));
            return null;
        }
        return lots.findOrCreate(item.id(), item.tracking(), lotNo, null, null).requireId();
    }

    /** Mọi dòng đã đếm; hàng thừa của mặt hàng không còn tồn ở kho phải có đơn giá. */
    private void requireCounted(StockCount count) {
        List<FieldViolation> violations = new ArrayList<>();
        List<StockCountLine> lines = count.sortedLines();
        if (lines.isEmpty()) {
            violations.add(new FieldViolation("lines", "Biên bản kiểm kê chưa có dòng nào."));
        }
        for (int i = 0; i < lines.size(); i++) {
            StockCountLine line = lines.get(i);
            if (line.getCountedQuantity() == null) {
                violations.add(new FieldViolation("lines[" + i + "].countedQuantity", "Chưa nhập số đếm."));
            } else if (line.difference().signum() > 0
                    && line.getUnitCost() == null
                    && ledger.onHand(new BalanceKey(line.getItemId(), count.getWarehouseId()))
                                    .quantity()
                                    .signum()
                            == 0) {
                violations.add(new FieldViolation(
                        "lines[" + i + "].unitCost",
                        "Mặt hàng không còn tồn ở kho nên không có giá bình quân: nhập đơn giá của hàng thừa."));
            }
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
    }

    /** Số hệ thống của mọi dòng còn đúng bằng tồn hiện tại. */
    private void requireCurrent(StockCount count) {
        Map<Spot, BigDecimal> system = systemQuantities(count.getWarehouseId());
        List<StockCountLine> lines = count.sortedLines();
        List<FieldViolation> changed = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            StockCountLine line = lines.get(i);
            BigDecimal current = system.getOrDefault(spot(line), BigDecimal.ZERO);
            if (current.compareTo(line.getSystemQuantity()) != 0) {
                changed.add(new FieldViolation(
                        "lines[" + i + "].systemQuantity",
                        "Tồn hiện tại " + plain(current) + ", biên bản ghi " + plain(line.getSystemQuantity()) + "."));
            }
        }
        if (!changed.isEmpty()) {
            throw new BusinessException(
                    InventoryErrorCode.STOCK_COUNT_STALE,
                    "Tồn đã đổi sau khi lập biên bản. Trả biên bản về nháp, chép lại số hệ thống và đếm lại các dòng này.",
                    changed);
        }
    }

    /** Theo thứ tự đi trong kho rồi mã hàng, để người đếm đi một vòng là xong; hàng chưa xếp ô đứng cuối. */
    private void sortByPlace(UUID warehouseId, List<StockCountLine.Content> lines) {
        Map<UUID, Integer> walk = new HashMap<>();
        masterData.storageLocations(warehouseId).forEach(place -> walk.put(place.id(), walk.size()));
        Map<UUID, ItemInfo> items = masterData.items(
                lines.stream().map(StockCountLine.Content::itemId).distinct().toList());
        lines.sort(Comparator.<StockCountLine.Content>comparingInt(line -> {
                    UUID place = line.locationId();
                    return place == null ? Integer.MAX_VALUE : walk.getOrDefault(place, Integer.MAX_VALUE - 1);
                })
                .thenComparing(line -> {
                    ItemInfo item = items.get(line.itemId());
                    return item == null ? "" : item.code();
                }));
    }

    /** Tồn theo chỗ để hàng của kho, thứ tự mặt hàng, vị trí, lô. */
    private Map<Spot, BigDecimal> systemQuantities(UUID warehouseId) {
        Map<Spot, BigDecimal> quantities = new java.util.LinkedHashMap<>();
        jdbc.sql("""
                        select item_id, location_id, lot_id, quantity from inv.stock_location_balance
                        where warehouse_id = :warehouse order by item_id, location_id nulls first, lot_id nulls first
                        """).param("warehouse", warehouseId).query(rs -> {
            quantities.put(
                    new Spot(
                            rs.getObject("item_id", UUID.class),
                            rs.getObject("location_id", UUID.class),
                            rs.getObject("lot_id", UUID.class)),
                    rs.getBigDecimal("quantity"));
        });
        return quantities;
    }

    private StockCount editable(UUID id, long expectedVersion) {
        StockCount count = counts.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(count, expectedVersion + 1);
        requireDraft(count);
        requireScope("inventory.stock-count:create", warehouse(count.getWarehouseId()));
        return count;
    }

    private StockCount saved(StockCount count) {
        StockCount saved = counts.saveAndFlush(count);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** Kho đang dùng và không phải kho hàng gửi bán (tồn ở 157, đối chiếu với đại lý). */
    private WarehouseInfo countable(UUID warehouseId) {
        WarehouseInfo warehouse = masterData.warehouse(warehouseId).orElse(null);
        if (warehouse == null || !warehouse.active() || warehouse.type() == WarehouseType.CONSIGNMENT) {
            throw invalid(
                    List.of(new FieldViolation("warehouseId", "Chọn kho đang dùng, không phải kho hàng gửi bán.")));
        }
        return warehouse;
    }

    /** Để xem: ngoài phạm vi thì như không có (ADR 0074). */
    private StockCount readable(UUID id) {
        StockCount count = find(id);
        if (!scopes.of(READ).contains(count.getOrgUnitId())) {
            throw notFound(id);
        }
        return count;
    }

    private void requireScope(String permission, WarehouseInfo warehouse) {
        scopes.requireWriteScope(permission, warehouse.orgUnitId(), "kho " + warehouse.code());
    }

    private WarehouseInfo warehouse(UUID warehouseId) {
        return masterData
                .warehouse(warehouseId)
                .orElseThrow(() -> new IllegalStateException("Không có kho " + warehouseId));
    }

    private ItemInfo item(UUID itemId) {
        return masterData.item(itemId).orElseThrow(() -> new IllegalStateException("Không có mặt hàng " + itemId));
    }

    private static Place place(StockCountLine line, UUID warehouseId) {
        return new Place(line.getItemId(), warehouseId, line.getLocationId(), line.getLotId());
    }

    private static Spot spot(StockCountLine line) {
        return new Spot(line.getItemId(), line.getLocationId(), line.getLotId());
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static void requireDraft(StockCount count) {
        if (count.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được biên bản kiểm kê còn nháp.");
        }
    }

    private StockCount find(UUID id) {
        return counts.findById(id).orElseThrow(() -> notFound(id));
    }

    private static StockCount loaded(StockCount count) {
        count.sortedLines();
        return count;
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(
                InventoryErrorCode.STOCK_COUNT_INVALID, "Biên bản kiểm kê không hợp lệ.", violations);
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy biên bản kiểm kê " + id);
    }
}
