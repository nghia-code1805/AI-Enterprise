package vn.mep.inventory.internal.placement;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;

/**
 * Cảnh báo của kho (KN-6), tính lúc xem, không lưu và không gửi (TK-78): mặt hàng dưới tồn tối thiểu của kho, và lô đã hoặc sắp hết hạn.
 */
@Service
public class StockAlertService {

    /** Số ngày báo trước hạn dùng khi mặt hàng chưa khai ở kho. */
    static final int DEFAULT_WARNING_DAYS = 30;

    private static final String EXPIRING = """
            from inv.stock_location_balance b
            join inv.lot lot on lot.id = b.lot_id
            left join inv.item_warehouse_setting s on s.item_id = b.item_id and s.warehouse_id = b.warehouse_id
            where b.quantity > 0
              and lot.expiry_date <= cast(:today as date) + coalesce(s.expiry_warning_days, :days)
              and (cast(:warehouse as uuid) is null or b.warehouse_id = cast(:warehouse as uuid))
            group by b.item_id, b.warehouse_id, lot.id
            """;

    private final JdbcClient jdbc;
    private final MasterDataApi masterData;
    private final Clock clock;

    StockAlertService(JdbcClient jdbc, MasterDataApi masterData, Clock clock) {
        this.jdbc = jdbc;
        this.masterData = masterData;
        this.clock = clock;
    }

    /**
     * Mặt hàng có tồn khả dụng dưới mức của kho; mọi số theo đơn vị cơ sở.
     *
     * @param available       tồn trừ đang giữ; gồm cả hàng ở lô đã hết hạn
     * @param shortage        tồn tối thiểu trừ khả dụng
     * @param expiredQuantity phần tồn nằm ở lô đã hết hạn
     */
    public record LowStockItem(
            UUID itemId,
            String itemCode,
            String itemName,
            UUID warehouseId,
            String warehouseCode,
            UUID uomId,
            BigDecimal onHand,
            BigDecimal reserved,
            BigDecimal available,
            BigDecimal minQuantity,
            BigDecimal shortage,
            BigDecimal expiredQuantity) {}

    /** Lô còn tồn đã hết hạn ({@code daysLeft} âm) hoặc sắp hết hạn; hàng còn dùng được tới hết ngày hạn dùng. */
    public record ExpiringLot(
            UUID itemId,
            String itemCode,
            String itemName,
            UUID warehouseId,
            String warehouseCode,
            UUID lotId,
            String lotNo,
            LocalDate expiryDate,
            long daysLeft,
            UUID uomId,
            BigDecimal quantity) {}

    private record Low(
            UUID itemId,
            UUID warehouseId,
            BigDecimal onHand,
            BigDecimal reserved,
            BigDecimal minimum,
            BigDecimal expired) {}

    private record Expiring(
            UUID itemId, UUID warehouseId, UUID lotId, String lotNo, LocalDate expiryDate, BigDecimal quantity) {}

    /**
     * Theo mã mặt hàng rồi mã kho. Mặt hàng chưa từng nhập cũng được xét; mặt hàng hoặc kho đã ngừng dùng thì không. Số dòng không vượt số
     * cấu hình đã khai nên lập cả danh sách rồi mới cắt trang.
     */
    @PreAuthorize("hasAuthority('inventory.stock-balance:read')")
    @Transactional
    public PageResult<LowStockItem> lowStock(@Nullable UUID warehouseId, PageQuery page) {
        List<Low> rows = jdbc.sql("""
                        select s.item_id, s.warehouse_id, s.min_quantity,
                            coalesce(b.quantity, 0) as on_hand, coalesce(b.reserved_quantity, 0) as reserved,
                            coalesce((
                                select sum(place.quantity)
                                from inv.stock_location_balance place join inv.lot lot on lot.id = place.lot_id
                                where place.item_id = s.item_id and place.warehouse_id = s.warehouse_id
                                  and lot.expiry_date < cast(:today as date)), 0) as expired
                        from inv.item_warehouse_setting s
                        left join inv.stock_balance b on b.item_id = s.item_id and b.warehouse_id = s.warehouse_id
                        where s.min_quantity > coalesce(b.quantity - b.reserved_quantity, 0)
                          and (cast(:warehouse as uuid) is null or s.warehouse_id = cast(:warehouse as uuid))
                        """)
                .param("today", LocalDate.now(clock))
                .param("warehouse", warehouseId)
                .query((rs, n) -> new Low(
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("warehouse_id", UUID.class),
                        rs.getBigDecimal("on_hand"),
                        rs.getBigDecimal("reserved"),
                        rs.getBigDecimal("min_quantity"),
                        rs.getBigDecimal("expired")))
                .list();
        Set<UUID> itemIds = new HashSet<>();
        rows.forEach(row -> itemIds.add(row.itemId()));
        Map<UUID, ItemInfo> items = masterData.items(itemIds);
        Map<UUID, Optional<WarehouseInfo>> warehouses = new HashMap<>();
        List<LowStockItem> low = new ArrayList<>();
        for (Low row : rows) {
            ItemInfo item = items.get(row.itemId());
            WarehouseInfo warehouse = warehouses
                    .computeIfAbsent(row.warehouseId(), masterData::warehouse)
                    .orElse(null);
            if (item == null || !item.active() || warehouse == null || !warehouse.active()) {
                continue;
            }
            BigDecimal available = row.onHand().subtract(row.reserved());
            low.add(new LowStockItem(
                    item.id(),
                    item.code(),
                    item.name(),
                    warehouse.id(),
                    warehouse.code(),
                    item.baseUomId(),
                    row.onHand(),
                    row.reserved(),
                    available,
                    row.minimum(),
                    row.minimum().subtract(available),
                    row.expired()));
        }
        low.sort(Comparator.comparing(LowStockItem::itemCode).thenComparing(LowStockItem::warehouseCode));
        long from = Math.min((long) page.page() * page.size(), low.size());
        long to = Math.min(from + page.size(), low.size());
        return result(low.subList((int) from, (int) to), page, low.size());
    }

    /** Hạn gần nhất trước, lô đã hết hạn đứng đầu. */
    @PreAuthorize("hasAuthority('inventory.stock-balance:read')")
    @Transactional
    public PageResult<ExpiringLot> expiringLots(@Nullable UUID warehouseId, PageQuery page) {
        LocalDate today = LocalDate.now(clock);
        List<Expiring> rows = jdbc.sql("""
                        select b.item_id, b.warehouse_id, lot.id as lot_id, lot.lot_no, lot.expiry_date,
                            sum(b.quantity) as quantity
                        """ + EXPIRING + """
                        order by lot.expiry_date, lot.lot_no, lot.id, b.warehouse_id
                        offset :offset limit :size
                        """)
                .param("today", today)
                .param("days", DEFAULT_WARNING_DAYS)
                .param("warehouse", warehouseId)
                .param("offset", (long) page.page() * page.size())
                .param("size", page.size())
                .query((rs, n) -> new Expiring(
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("warehouse_id", UUID.class),
                        rs.getObject("lot_id", UUID.class),
                        rs.getString("lot_no"),
                        rs.getObject("expiry_date", LocalDate.class),
                        rs.getBigDecimal("quantity")))
                .list();
        long total = jdbc.sql("select count(*) from (select 1 " + EXPIRING + ") lots")
                .param("today", today)
                .param("days", DEFAULT_WARNING_DAYS)
                .param("warehouse", warehouseId)
                .query(Long.class)
                .single();
        Set<UUID> itemIds = new HashSet<>();
        rows.forEach(row -> itemIds.add(row.itemId()));
        Map<UUID, ItemInfo> items = masterData.items(itemIds);
        Map<UUID, String> warehouses = new HashMap<>();
        List<ExpiringLot> lots = new ArrayList<>();
        for (Expiring row : rows) {
            ItemInfo item = Objects.requireNonNull(items.get(row.itemId()), "item");
            lots.add(new ExpiringLot(
                    item.id(),
                    item.code(),
                    item.name(),
                    row.warehouseId(),
                    warehouses.computeIfAbsent(
                            row.warehouseId(),
                            id -> masterData
                                    .warehouse(id)
                                    .map(WarehouseInfo::code)
                                    .orElse("")),
                    row.lotId(),
                    row.lotNo(),
                    row.expiryDate(),
                    ChronoUnit.DAYS.between(today, row.expiryDate()),
                    item.baseUomId(),
                    row.quantity()));
        }
        return result(lots, page, total);
    }

    private static <T> PageResult<T> result(List<T> rows, PageQuery page, long total) {
        return new PageResult<>(
                rows, page.page(), page.size(), total, Math.toIntExact(Math.ceilDiv(total, page.size())));
    }
}
