package vn.mep.inventory.internal.placement;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.inventory.internal.stock.Lot;
import vn.mep.inventory.internal.stock.Lots;
import vn.mep.inventory.internal.stock.StockLedger;
import vn.mep.inventory.internal.stock.StockLedger.BalanceKey;
import vn.mep.inventory.internal.stock.StockLedger.Place;
import vn.mep.inventory.internal.stock.StockPlaces;
import vn.mep.inventory.internal.stock.StockPlaces.Claim;
import vn.mep.inventory.internal.stock.StockPlaces.SpotKey;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.LocationInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Chuyển ô trong cùng một kho (KN-5, ADR 0046 mục "Cập nhật 2026-12-26"): một người làm, có hiệu lực ngay, không đổi tồn, giá trị hay lớp
 * giá của kho nên không phải phiếu kho và không kiểm chốt ngày giá thành. "Chưa xếp ô" (vị trí trống) là nơi đi và nơi đến hợp lệ.
 */
@Service
public class BinTransferService {

    static final String TOPIC = "inv.bin_transfer";

    static final int MAX_LINES = 200;

    private static final String READ = "inventory.bin-transfer:read";
    private static final String CREATE = "inventory.bin-transfer:create";

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final BinTransferRepository transfers;
    private final StockLedger ledger;
    private final StockPlaces places;
    private final Lots lots;
    private final MasterDataApi masterData;
    private final DataScopes scopes;
    private final PlatformApi platform;
    private final JdbcClient jdbc;
    private final Clock clock;

    BinTransferService(
            BinTransferRepository transfers,
            StockLedger ledger,
            StockPlaces places,
            Lots lots,
            MasterDataApi masterData,
            DataScopes scopes,
            PlatformApi platform,
            JdbcClient jdbc,
            Clock clock) {
        this.transfers = transfers;
        this.ledger = ledger;
        this.places = places;
        this.lots = lots;
        this.masterData = masterData;
        this.scopes = scopes;
        this.platform = platform;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Một dòng.
     *
     * @param lotNo          số lô hoặc serial, bắt buộc khi mặt hàng theo dõi
     * @param fromLocationId ô đi; trống là hàng chưa xếp ô
     * @param toLocationId   ô đến; trống là đưa về chưa xếp ô
     * @param uomId          đơn vị tính; trống là đơn vị cơ sở
     */
    public record LineInput(
            UUID itemId,
            @Nullable String lotNo,
            @Nullable UUID fromLocationId,
            @Nullable UUID toLocationId,
            BigDecimal quantity,
            @Nullable UUID uomId) {}

    private record Resolved(ItemInfo item, @Nullable UUID lotId, LineInput input, BigDecimal baseQuantity) {

        SpotKey from() {
            return new SpotKey(item.id(), input.fromLocationId(), lotId);
        }

        SpotKey to() {
            return new SpotKey(item.id(), input.toLocationId(), lotId);
        }
    }

    @PreAuthorize("hasAuthority('inventory.bin-transfer:read')")
    @Transactional(readOnly = true)
    public Page<BinTransfer> page(
            @Nullable UUID warehouseId, @Nullable UUID itemId, @Nullable UUID locationId, Pageable pageable) {
        DataScope scope = scopes.of(READ);
        List<UUID> warehouses = scope.isAll()
                ? List.of()
                : masterData.warehousesWithin(scope).stream()
                        .map(WarehouseInfo::id)
                        .toList();
        return transfers.page(warehouseId, itemId, locationId, scope.isAll(), warehouses, pageable);
    }

    /** Số lô theo id của các lần chuyển, để hiển thị. */
    @PreAuthorize("hasAuthority('inventory.bin-transfer:read')")
    @Transactional(readOnly = true)
    public Map<UUID, String> lotNumbers(List<BinTransfer> shown) {
        Map<UUID, String> numbers = new HashMap<>();
        lots.byIds(shown.stream()
                        .map(BinTransfer::getLotId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList())
                .forEach((id, lot) -> numbers.put(id, lot.getLotNo()));
        return numbers;
    }

    /**
     * Chuyển mọi dòng hoặc không dòng nào, theo thứ tự gửi (dòng sau lấy được hàng dòng trước vừa đưa tới).
     *
     * @throws BusinessException {@code BIN_TRANSFER_INVALID}, {@code INSUFFICIENT_STOCK}, {@code BIN_TRANSFER_CONFLICT} (phiếu chờ duyệt
     *     đã nhắm tới phần hàng này), {@code FORBIDDEN} (kho ngoài phạm vi)
     */
    @PreAuthorize("hasAuthority('inventory.bin-transfer:create')")
    @Transactional
    public List<BinTransfer> transfer(UUID warehouseId, @Nullable String note, List<LineInput> lines) {
        WarehouseInfo warehouse = masterData.warehouse(warehouseId).orElse(null);
        if (warehouse == null || !warehouse.active()) {
            throw invalid(List.of(new FieldViolation("warehouseId", "Chọn kho đang dùng.")));
        }
        masterData.requireWriteScope(CREATE, warehouse.orgUnitId(), "kho " + warehouse.code());
        List<Resolved> resolved = resolve(warehouse, lines);
        Set<UUID> items = resolved.stream().map(line -> line.item().id()).collect(Collectors.toSet());
        ledger.lock(
                items.stream().map(item -> new BalanceKey(item, warehouseId)).toList());
        requireUnclaimed(warehouseId, items, resolved);
        UUID batch = Ids.newId();
        for (int i = 0; i < resolved.size(); i++) {
            Resolved line = resolved.get(i);
            ledger.moveWithin(
                    new Place(line.item().id(), warehouseId, line.input().fromLocationId(), line.lotId()),
                    line.input().toLocationId(),
                    line.item().tracking() == ItemTracking.SERIAL,
                    line.baseQuantity(),
                    "Dòng " + (i + 1) + " (" + line.item().code() + ")");
            insert(batch, warehouseId, line, note);
        }
        platform.notifyChange(TOPIC, batch);
        return transfers.findByBatchIdOrderById(batch);
    }

    private List<Resolved> resolve(WarehouseInfo warehouse, List<LineInput> lines) {
        List<FieldViolation> violations = new ArrayList<>();
        List<Resolved> resolved = new ArrayList<>();
        Map<UUID, LocationInfo> locations = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            LineInput line = lines.get(i);
            String path = "lines[" + i + "].";
            int before = violations.size();
            ItemInfo item = masterData.item(line.itemId()).orElse(null);
            if (item == null) {
                violations.add(new FieldViolation(path + "itemId", "Không có mặt hàng này."));
                continue;
            }
            if (Objects.equals(line.fromLocationId(), line.toLocationId())) {
                violations.add(new FieldViolation(path + "toLocationId", "Ô đến phải khác ô đi."));
            }
            checkLocation(path + "fromLocationId", line.fromLocationId(), warehouse, false, locations, violations);
            checkLocation(path + "toLocationId", line.toLocationId(), warehouse, true, locations, violations);
            UUID lotId = lot(path, item, line.lotNo(), violations);
            BigDecimal base = base(path, item, line, violations);
            if (violations.size() == before) {
                resolved.add(new Resolved(item, lotId, line, base));
            }
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        return resolved;
    }

    private void checkLocation(
            String field,
            @Nullable UUID locationId,
            WarehouseInfo warehouse,
            boolean mustBeActive,
            Map<UUID, LocationInfo> cache,
            List<FieldViolation> violations) {
        if (locationId == null) {
            return;
        }
        LocationInfo location = cache.get(locationId);
        if (location == null) {
            location = masterData.location(locationId).orElse(null);
            if (location != null) {
                cache.put(locationId, location);
            }
        }
        if (location == null || !location.warehouseId().equals(warehouse.id())) {
            violations.add(new FieldViolation(field, "Vị trí không thuộc kho " + warehouse.code() + "."));
        } else if (mustBeActive && !location.active()) {
            violations.add(new FieldViolation(field, "Vị trí " + location.code() + " đã ngừng dùng."));
        }
    }

    private @Nullable UUID lot(String path, ItemInfo item, @Nullable String lotNo, List<FieldViolation> violations) {
        boolean given = lotNo != null && !lotNo.isBlank();
        if (item.tracking() == ItemTracking.NONE) {
            if (given) {
                violations.add(new FieldViolation(path + "lotNo", "Mặt hàng " + item.code() + " không theo dõi lô."));
            }
            return null;
        }
        if (lotNo == null || !given) {
            violations.add(new FieldViolation(
                    path + "lotNo", item.tracking() == ItemTracking.SERIAL ? "Nhập số serial." : "Nhập số lô."));
            return null;
        }
        Lot lot = lots.find(item.id(), lotNo).orElse(null);
        if (lot == null) {
            violations.add(
                    new FieldViolation(path + "lotNo", "Không có lô " + lotNo.strip() + " của " + item.code() + "."));
            return null;
        }
        return lot.requireId();
    }

    private BigDecimal base(String path, ItemInfo item, LineInput line, List<FieldViolation> violations) {
        UUID uomId = line.uomId();
        BigDecimal factor = uomId == null
                ? BigDecimal.ONE
                : masterData.uomFactor(item.id(), uomId).orElse(null);
        if (factor == null) {
            violations.add(new FieldViolation(
                    path + "uomId", "Đơn vị tính không quy đổi được về đơn vị cơ sở của " + item.code() + "."));
            return BigDecimal.ZERO;
        }
        BigDecimal base = Amounts.quantity(line.quantity().multiply(factor));
        if (base.signum() <= 0) {
            violations.add(new FieldViolation(path + "quantity", "Số lượng quy đổi về đơn vị cơ sở phải lớn hơn 0."));
        }
        return base;
    }

    /**
     * Phần hàng phiếu chờ duyệt đã nhắm tới thì không chuyển được (TK-66): báo ngay ở đây thay vì để phiếu đó hỏng lúc duyệt. Thiếu hàng
     * thật thì để {@code StockLedger} báo.
     */
    private void requireUnclaimed(UUID warehouseId, Set<UUID> items, List<Resolved> lines) {
        Map<SpotKey, BigDecimal> onHand = new HashMap<>();
        places.spots(warehouseId, items).forEach(spot -> onHand.put(spot.key(), spot.quantity()));
        Map<SpotKey, BigDecimal> claimed = new HashMap<>();
        Map<SpotKey, Set<LocalDate>> claimedOn = new HashMap<>();
        for (Claim claim : places.claims(warehouseId, items, null)) {
            claimed.merge(claim.key(), claim.quantity(), BigDecimal::add);
            claimedOn.computeIfAbsent(claim.key(), key -> new TreeSet<>()).add(claim.docDate());
        }
        List<FieldViolation> violations = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Resolved line = lines.get(i);
            BigDecimal quantity = line.baseQuantity();
            BigDecimal here = onHand.getOrDefault(line.from(), BigDecimal.ZERO);
            BigDecimal held = claimed.getOrDefault(line.from(), BigDecimal.ZERO);
            if (quantity.compareTo(here) <= 0 && quantity.compareTo(here.subtract(held)) > 0) {
                String days = claimedOn.getOrDefault(line.from(), Set.of()).stream()
                        .map(DAY::format)
                        .collect(Collectors.joining(", "));
                violations.add(new FieldViolation(
                        "lines[" + i + "].quantity",
                        "Ô này còn " + plain(here) + ", phiếu chờ duyệt (ngày " + days + ") đã chọn " + plain(held)
                                + ": chỉ chuyển được "
                                + plain(here.subtract(held).max(BigDecimal.ZERO)) + "."));
            }
            onHand.merge(line.from(), quantity.negate(), BigDecimal::add);
            onHand.merge(line.to(), quantity, BigDecimal::add);
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    InventoryErrorCode.BIN_TRANSFER_CONFLICT,
                    "Duyệt hoặc trả phiếu đang chờ về nháp trước khi chuyển phần hàng này.",
                    violations);
        }
    }

    private void insert(UUID batch, UUID warehouseId, Resolved line, @Nullable String note) {
        jdbc.sql("""
                        insert into inv.bin_transfer (id, tenant_id, batch_id, warehouse_id, item_id, lot_id, from_location_id,
                            to_location_id, quantity, note, created_at, created_by)
                        values (:id, :tenant, :batch, :warehouse, :item, :lot, :from, :to, :quantity, :note, :now, :user)
                        """)
                .param("id", Ids.newId())
                .param("tenant", TenantContext.requireTenantId())
                .param("batch", batch)
                .param("warehouse", warehouseId)
                .param("item", line.item().id())
                .param("lot", line.lotId())
                .param("from", line.input().fromLocationId())
                .param("to", line.input().toLocationId())
                .param("quantity", line.baseQuantity())
                .param("note", note == null || note.isBlank() ? null : note.strip())
                .param("now", Timestamp.from(clock.instant()))
                .param("user", CurrentUser.require().userId())
                .update();
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(
                InventoryErrorCode.BIN_TRANSFER_INVALID, "Lần chuyển ô có " + violations.size() + " lỗi.", violations);
    }
}
