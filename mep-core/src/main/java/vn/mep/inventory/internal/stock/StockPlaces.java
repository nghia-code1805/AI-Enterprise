package vn.mep.inventory.internal.stock;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hàng đang nằm ở đâu trong một kho và phần nào đã có phiếu chờ duyệt nhắm tới (thiết kế GĐ 5 lát 5). Chỉ đọc, không kiểm quyền: service
 * của người gọi đã kiểm.
 */
@Component
public class StockPlaces {

    private final JdbcClient jdbc;
    private final Clock clock;

    StockPlaces(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Một chỗ còn hàng.
     *
     * @param locationId vị trí; trống là chưa xếp ô
     * @param lot        lô; trống với mặt hàng không theo dõi
     * @param quantity   tồn (đơn vị cơ sở), lớn hơn 0
     */
    public record Spot(
            UUID itemId,
            @Nullable UUID locationId,
            @Nullable LotAge lot,
            BigDecimal quantity) {

        public SpotKey key() {
            return new SpotKey(itemId, locationId, lot == null ? null : lot.lotId());
        }
    }

    /** Khóa của một chỗ trong một kho. */
    public record SpotKey(
            UUID itemId,
            @Nullable UUID locationId,
            @Nullable UUID lotId) {}

    /** Phần hàng một phiếu chờ duyệt sẽ lấy ở một chỗ. */
    public record Claim(SpotKey key, UUID stockMoveId, LocalDate docDate, BigDecimal quantity) {}

    /** Các chỗ còn hàng của những mặt hàng này trong kho. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Spot> spots(UUID warehouseId, Collection<UUID> itemIds) {
        if (itemIds.isEmpty()) {
            return List.of();
        }
        record Row(
                UUID itemId,
                @Nullable UUID locationId,
                @Nullable UUID lotId,
                BigDecimal quantity) {}
        List<Row> rows = jdbc.sql("""
                        select item_id, location_id, lot_id, quantity from inv.stock_location_balance
                        where warehouse_id = :warehouse and item_id = any(:items) and quantity > 0
                        """)
                .param("warehouse", warehouseId)
                .param("items", itemIds.toArray(UUID[]::new))
                .query((rs, n) -> new Row(
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("location_id", UUID.class),
                        rs.getObject("lot_id", UUID.class),
                        rs.getBigDecimal("quantity")))
                .list();
        Set<UUID> lotIds = new HashSet<>();
        for (Row row : rows) {
            if (row.lotId() != null) {
                lotIds.add(row.lotId());
            }
        }
        Map<UUID, LotAge> ages = ages(lotIds);
        List<Spot> spots = new ArrayList<>(rows.size());
        for (Row row : rows) {
            LotAge lot = row.lotId() == null ? null : Objects.requireNonNull(ages.get(row.lotId()), "lot");
            spots.add(new Spot(row.itemId(), row.locationId(), lot, row.quantity()));
        }
        return spots;
    }

    /** Tuổi của các lô. Phiếu nhập đã bị đảo không tính là lần nhập. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, LotAge> ages(Collection<UUID> lotIds) {
        Map<UUID, LotAge> ages = new HashMap<>();
        if (lotIds.isEmpty()) {
            return ages;
        }
        jdbc.sql("""
                        select lot.id, lot.lot_no, lot.kind, lot.expiry_date,
                            coalesce((
                                select min(m.doc_date)
                                from inv.stock_move_line l join inv.stock_move m on m.id = l.stock_move_id
                                where l.lot_id = lot.id and m.direction = 'RECEIPT' and m.status = 'POSTED'
                                  and m.reversal_of_id is null
                                  and not exists (
                                      select 1 from inv.stock_move r
                                      where r.reversal_of_id = m.id and r.status = 'POSTED')),
                                (lot.created_at at time zone :zone)::date) as received_on
                        from inv.lot lot where lot.id = any(:lots)
                        """)
                .param("lots", lotIds.toArray(UUID[]::new))
                .param("zone", clock.getZone().getId())
                .query(rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    ages.put(
                            id,
                            new LotAge(
                                    id,
                                    rs.getString("lot_no"),
                                    "SERIAL".equals(rs.getString("kind")),
                                    rs.getObject("expiry_date", LocalDate.class),
                                    rs.getObject("received_on", LocalDate.class)));
                });
        return ages;
    }

    /**
     * Phần hàng các phiếu <b>chờ duyệt</b> sẽ lấy khỏi kho: phiếu xuất, phiếu chuyển đi, và phiếu đảo của phiếu nhập hay của phiếu chuyển
     * đến. Phiếu nháp không tính, vì nháp bỏ quên sẽ giấu hàng mãi (TK-69).
     *
     * @param excludeMoveId phiếu đang xét, không tự trừ mình
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Claim> claims(UUID warehouseId, Collection<UUID> itemIds, @Nullable UUID excludeMoveId) {
        if (itemIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select l.item_id, l.location_id, l.lot_id, m.id as move_id, m.doc_date, l.base_quantity
                        from inv.stock_move m join inv.stock_move_line l on l.stock_move_id = m.id
                        where m.warehouse_id = :warehouse and m.status = 'PENDING_APPROVAL' and l.item_id = any(:items)
                          and case when m.reversal_of_id is null then m.direction in ('ISSUE', 'TRANSFER')
                                   else m.direction = 'RECEIPT' end
                          and m.id is distinct from cast(:exclude as uuid)
                        union all
                        select l.item_id, l.to_location_id, l.lot_id, m.id, m.doc_date, l.base_quantity
                        from inv.stock_move m join inv.stock_move_line l on l.stock_move_id = m.id
                        where m.to_warehouse_id = :warehouse and m.status = 'PENDING_APPROVAL' and l.item_id = any(:items)
                          and m.direction = 'TRANSFER' and m.reversal_of_id is not null
                          and m.id is distinct from cast(:exclude as uuid)
                        """)
                .param("warehouse", warehouseId)
                .param("items", itemIds.toArray(UUID[]::new))
                .param("exclude", excludeMoveId)
                .query((rs, n) -> new Claim(
                        new SpotKey(
                                rs.getObject("item_id", UUID.class),
                                rs.getObject("location_id", UUID.class),
                                rs.getObject("lot_id", UUID.class)),
                        rs.getObject("move_id", UUID.class),
                        rs.getObject("doc_date", LocalDate.class),
                        rs.getBigDecimal("base_quantity")))
                .list();
    }

    /** Vị trí của kho đang có hàng, bất kể mặt hàng nào. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<UUID> occupied(UUID warehouseId) {
        return new HashSet<>(
                jdbc.sql("""
                        select distinct location_id from inv.stock_location_balance
                        where warehouse_id = :warehouse and quantity > 0 and location_id is not null
                        """).param("warehouse", warehouseId).query(UUID.class).list());
    }

    /** Vị trí mà một phiếu chưa ghi sổ (kể cả nháp) sẽ đưa hàng vào. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<UUID> targeted(UUID warehouseId) {
        return new HashSet<>(
                jdbc.sql("""
                        select l.location_id
                        from inv.stock_move m join inv.stock_move_line l on l.stock_move_id = m.id
                        where m.warehouse_id = :warehouse and m.status <> 'POSTED' and l.location_id is not null
                          and case when m.reversal_of_id is null then m.direction = 'RECEIPT'
                                   else m.direction in ('ISSUE', 'TRANSFER') end
                        union
                        select l.to_location_id
                        from inv.stock_move m join inv.stock_move_line l on l.stock_move_id = m.id
                        where m.to_warehouse_id = :warehouse and m.status <> 'POSTED' and l.to_location_id is not null
                          and m.reversal_of_id is null
                        """).param("warehouse", warehouseId).query(UUID.class).list());
    }

    /** Tồn còn lấy được ở từng chỗ sau khi trừ phần đã có phiếu nhắm tới; không âm. */
    public static Map<SpotKey, BigDecimal> free(List<Spot> spots, List<Claim> claims) {
        Map<SpotKey, BigDecimal> free = new HashMap<>();
        spots.forEach(spot -> free.put(spot.key(), spot.quantity()));
        for (Claim claim : claims) {
            free.computeIfPresent(
                    claim.key(),
                    (key, quantity) -> quantity.subtract(claim.quantity()).max(BigDecimal.ZERO));
        }
        return free;
    }
}
