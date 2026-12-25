package vn.mep.inventory.internal.stock;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.Shares;
import vn.mep.platform.kernel.TenantContext;

/**
 * Sổ tồn (ADR 0046, thiết kế GĐ 2 mục 4.3–4.4): nơi duy nhất ghi {@code inv.stock_balance}, {@code inv.stock_location_balance},
 * {@code inv.cost_layer} và {@code inv.reservation}, bằng JDBC trong transaction của người gọi ({@code MANDATORY}).
 * <p>
 * <b>Khóa:</b> dòng tồn theo (mặt hàng, kho) là dòng khóa của mọi biến động và giữ hàng. Người gọi khóa trước mọi dòng sẽ đụng
 * bằng {@link #lock} (một lần, theo thứ tự cố định: mặt hàng rồi kho) rồi mới gọi các thao tác. Mọi đường ghi khóa theo cùng thứ
 * tự nên hai phiếu đồng thời xếp hàng chứ không deadlock, và kiểm "không âm" dưới khóa là đúng; ràng buộc {@code check} của
 * database chỉ là chốt chặn cuối. Dòng theo vị trí, lô và lớp giá thuộc về một dòng tồn nên không cần khóa thứ tự riêng; serial
 * khóa thêm dòng lô ({@code FOR UPDATE}) vì cùng serial có thể ở nhiều kho.
 * <p>
 * Thao tác ném {@code BusinessException} khi từ chối; người gọi để lỗi hủy cả transaction.
 */
@Component
public class StockLedger {

    private static final Comparator<BalanceKey> KEY_ORDER =
            Comparator.comparing(BalanceKey::itemId).thenComparing(BalanceKey::warehouseId);

    private final JdbcClient jdbc;
    private final Clock clock;

    StockLedger(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Tồn và giá trị của một mặt hàng ở một kho. */
    public record OnHand(BigDecimal quantity, BigDecimal value) {

        /** Giá trị của {@code count} đơn vị theo giá bình quân; gọi khi còn tồn. */
        public BigDecimal averageValueOf(BigDecimal count) {
            return Amounts.divide(value.multiply(count), quantity, Amounts.VND_SCALE);
        }
    }

    /** Tồn hiện tại của {@code key}, 0 khi mặt hàng chưa từng ở kho này; muốn số không đổi tới hết transaction thì {@link #lock} trước. */
    @Transactional(propagation = Propagation.MANDATORY)
    public OnHand onHand(BalanceKey key) {
        return findBalance(key)
                .map(balance -> new OnHand(balance.quantity(), balance.value()))
                .orElseGet(() -> new OnHand(BigDecimal.ZERO, BigDecimal.ZERO));
    }

    /** Khóa của một dòng tồn. */
    public record BalanceKey(UUID itemId, UUID warehouseId) {

        public BalanceKey {
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(warehouseId, "warehouseId");
        }
    }

    /** Một phần hàng xuất ra, kèm ngày nhập của lớp giá (FIFO) để phiếu chuyển dựng lại lớp ở kho đến. */
    public record Chunk(LocalDate receivedAt, BigDecimal quantity, BigDecimal value) {}

    /** Kết quả một lần xuất: tổng giá trị và các phần theo lớp giá (bình quân: một phần). */
    public record Issued(BigDecimal value, List<Chunk> chunks) {}

    /** Chỗ của một biến động: mặt hàng, kho, vị trí và lô (vị trí, lô trống được). */
    public record Place(
            UUID itemId,
            UUID warehouseId,
            @Nullable UUID locationId,
            @Nullable UUID lotId) {

        public BalanceKey key() {
            return new BalanceKey(itemId, warehouseId);
        }
    }

    /** Phương pháp giá của tenant; đọc kèm khóa chia sẻ để đổi phương pháp chờ phiếu đang ghi sổ. Thiếu dòng là bình quân. */
    @Transactional(propagation = Propagation.MANDATORY)
    public CostingMethod method() {
        return jdbc.sql("select method from inv.costing_policy for share")
                .query(String.class)
                .optional()
                .map(CostingMethod::valueOf)
                .orElse(CostingMethod.MOVING_AVERAGE);
    }

    /** Tạo (nếu chưa có) và khóa {@code FOR UPDATE} các dòng tồn, theo thứ tự mặt hàng rồi kho. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(Collection<BalanceKey> keys) {
        TreeSet<BalanceKey> ordered = new TreeSet<>(KEY_ORDER);
        ordered.addAll(keys);
        Timestamp now = now();
        for (BalanceKey key : ordered) {
            jdbc.sql("""
                            insert into inv.stock_balance (id, tenant_id, item_id, warehouse_id, quantity, value,
                                reserved_quantity, version, created_at, created_by, updated_at, updated_by)
                            values (:id, :tenant, :item, :warehouse, 0, 0, 0, 0, :now, :actor, :now, :actor)
                            on conflict (tenant_id, item_id, warehouse_id) do nothing
                            """)
                    .param("id", Ids.newId())
                    .param("tenant", TenantContext.requireTenantId())
                    .param("item", key.itemId())
                    .param("warehouse", key.warehouseId())
                    .param("now", now)
                    .param("actor", actor())
                    .update();
            jdbc.sql("select id from inv.stock_balance where item_id = :item and warehouse_id = :warehouse for update")
                    .param("item", key.itemId())
                    .param("warehouse", key.warehouseId())
                    .query(UUID.class)
                    .single();
        }
    }

    /**
     * Xuất {@code quantity} (đơn vị cơ sở) khỏi một chỗ theo phương pháp {@code method}: kiểm không lấn hàng đang giữ, trừ tồn
     * theo vị trí và lô, tính giá trị (bình quân: phần tương ứng, xuất hết lấy hết giá trị; FIFO: lớp cũ nhất trước).
     *
     * @param what tên hàng và kho trong câu lỗi
     * @throws BusinessException {@code INSUFFICIENT_STOCK}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Issued issue(Place place, BigDecimal quantity, CostingMethod method, LocalDate date, String what) {
        Balance balance = balance(place.key());
        BigDecimal available = balance.quantity().subtract(balance.reserved());
        if (quantity.compareTo(available) > 0) {
            throw new BusinessException(
                    InventoryErrorCode.INSUFFICIENT_STOCK,
                    what + ": tồn " + plain(balance.quantity()) + ", đang giữ " + plain(balance.reserved()) + ", cần "
                            + plain(quantity) + ".");
        }
        takeFromPlace(place, quantity, InventoryErrorCode.INSUFFICIENT_STOCK, what);
        Issued issued;
        if (method == CostingMethod.FIFO) {
            issued = takeLayers(place.key(), quantity, what);
        } else {
            BigDecimal value = quantity.compareTo(balance.quantity()) == 0
                    ? balance.value()
                    : Amounts.divide(balance.value().multiply(quantity), balance.quantity(), Amounts.VND_SCALE);
            issued = new Issued(value, List.of(new Chunk(date, quantity, value)));
        }
        write(
                balance.id(),
                balance.quantity().subtract(quantity),
                balance.value().subtract(issued.value()),
                balance.reserved());
        return issued;
    }

    /**
     * Nhập {@code quantity} với giá trị {@code value} vào một chỗ. FIFO thêm lớp giá: một lớp mỗi phần {@code chunks} (phiếu
     * chuyển giữ ngày nhập của lớp ở kho đi), hoặc một lớp ngày {@code date} khi {@code chunks} rỗng. Serial: tồn của serial ở
     * mọi kho phải đang là 0.
     *
     * @param sourceLineId dòng phiếu kho tạo lớp giá
     * @throws BusinessException {@code LOT_INVALID} (serial đang có trong kho)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void receive(
            Place place,
            boolean serial,
            BigDecimal quantity,
            BigDecimal value,
            CostingMethod method,
            @Nullable UUID sourceLineId,
            LocalDate date,
            List<Chunk> chunks,
            String what) {
        if (serial) {
            requireSerialOutOfStock(Objects.requireNonNull(place.lotId(), "lotId"), what);
        }
        Balance balance = balance(place.key());
        putToPlace(place, serial, quantity);
        if (method == CostingMethod.FIFO) {
            List<Chunk> layers = chunks.isEmpty() ? List.of(new Chunk(date, quantity, value)) : chunks;
            for (Chunk chunk : layers) {
                insertLayer(place.key(), sourceLineId, chunk);
            }
        }
        write(balance.id(), balance.quantity().add(quantity), balance.value().add(value), balance.reserved());
    }

    /**
     * Đổi vị trí của {@code quantity} trong cùng kho (chuyển ô, ADR 0046): tồn, giá trị, lớp giá và phần đang giữ của kho không đổi.
     * Dòng tồn phải đã khóa ({@link #lock}), nên không xen giữa một phiếu đang ghi sổ.
     *
     * @throws BusinessException {@code INSUFFICIENT_STOCK}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void moveWithin(Place from, @Nullable UUID toLocationId, boolean serial, BigDecimal quantity, String what) {
        takeFromPlace(from, quantity, InventoryErrorCode.INSUFFICIENT_STOCK, what);
        putToPlace(new Place(from.itemId(), from.warehouseId(), toLocationId, from.lotId()), serial, quantity);
    }

    /**
     * Hoàn một lần nhập đã ghi sổ (ghi sổ phiếu đảo của dòng nhập, hoặc phía kho đến của phiếu chuyển): trừ đúng số lượng và
     * giá trị của dòng gốc. Không lấn hàng đang giữ; bình quân: tồn về 0 thì giá trị phải về đúng 0 và giá trị không âm; FIFO:
     * mọi lớp do dòng gốc tạo phải còn nguyên.
     *
     * @throws BusinessException {@code REVERSAL_NOT_POSSIBLE}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void undoReceive(
            Place place,
            BigDecimal quantity,
            BigDecimal value,
            CostingMethod method,
            UUID originalLineId,
            String what) {
        Balance balance = balance(place.key());
        BigDecimal available = balance.quantity().subtract(balance.reserved());
        if (quantity.compareTo(available) > 0) {
            throw new BusinessException(
                    InventoryErrorCode.REVERSAL_NOT_POSSIBLE,
                    what + ": hàng đã xuất hoặc đang giữ (tồn " + plain(balance.quantity()) + ", đang giữ "
                            + plain(balance.reserved()) + ", cần hoàn " + plain(quantity) + ").");
        }
        BigDecimal newQuantity = balance.quantity().subtract(quantity);
        BigDecimal newValue = balance.value().subtract(value);
        if (method == CostingMethod.FIFO) {
            closeOriginalLayers(place.key(), originalLineId, quantity, value, what);
        } else if (newValue.signum() < 0 || (newQuantity.signum() == 0 && newValue.signum() != 0)) {
            throw new BusinessException(
                    InventoryErrorCode.REVERSAL_NOT_POSSIBLE,
                    what + ": giá trị tồn đã đổi sau lần nhập; hoàn lại thì còn tồn " + plain(newQuantity)
                            + " với giá trị " + plain(newValue) + ".");
        }
        takeFromPlace(place, quantity, InventoryErrorCode.REVERSAL_NOT_POSSIBLE, what);
        write(balance.id(), newQuantity, newValue, balance.reserved());
    }

    /**
     * Nhả phần đang giữ của dòng nguồn khi chính dòng đó được xuất (giao hàng), tối đa {@code quantity}. Chỉ nhả khi phần giữ
     * cùng mặt hàng và kho với dòng xuất (dòng tồn đó đã khóa); khác kho thì chứng từ nguồn tự nhả.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void consumeReservation(String sourceDocType, UUID sourceLineId, BalanceKey key, BigDecimal quantity) {
        List<Reservation> found = jdbc.sql("""
                        select id, item_id, warehouse_id, quantity, released_quantity from inv.reservation
                        where source_doc_type = :type and source_line_id = :line and status = 'ACTIVE' for update
                        """)
                .param("type", sourceDocType)
                .param("line", sourceLineId)
                .query(StockLedger::reservation)
                .list();
        for (Reservation reservation : found) {
            if (!reservation.key().equals(key)) {
                continue;
            }
            BigDecimal release = reservation.held().min(quantity);
            if (release.signum() > 0) {
                releasePart(reservation, release);
            }
        }
    }

    /**
     * Đặt phần đang giữ của một dòng nguồn: phần giữ mới là số nhỏ hơn giữa số xin và số có thể bán cộng phần dòng này đang
     * giữ (GĐ 2 D-5). Dòng tồn phải đã khóa.
     *
     * @return phần đang giữ sau lần gọi
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal setReservation(
            String sourceDocType, UUID sourceDocId, UUID sourceLineId, BalanceKey key, BigDecimal requested) {
        Reservation existing = jdbc.sql("""
                        select id, item_id, warehouse_id, quantity, released_quantity from inv.reservation
                        where source_doc_type = :type and source_line_id = :line for update
                        """)
                .param("type", sourceDocType)
                .param("line", sourceLineId)
                .query(StockLedger::reservation)
                .optional()
                .orElse(null);
        if (existing != null && !existing.key().equals(key)) {
            throw new IllegalArgumentException("Dòng nguồn " + sourceLineId + " đã giữ hàng ở mặt hàng hoặc kho khác.");
        }
        BigDecimal held = existing == null ? BigDecimal.ZERO : existing.held();
        Balance balance = balance(key);
        BigDecimal available = balance.quantity().subtract(balance.reserved()).add(held);
        BigDecimal target = Amounts.quantity(requested.min(available).max(BigDecimal.ZERO));
        Timestamp now = now();
        if (existing == null) {
            jdbc.sql("""
                            insert into inv.reservation (id, tenant_id, item_id, warehouse_id, source_doc_type, source_doc_id,
                                source_line_id, quantity, released_quantity, status, version, created_at, created_by,
                                updated_at, updated_by)
                            values (:id, :tenant, :item, :warehouse, :type, :doc, :line, :quantity, 0, 'ACTIVE', 0, :now,
                                :actor, :now, :actor)
                            """)
                    .param("id", Ids.newId())
                    .param("tenant", TenantContext.requireTenantId())
                    .param("item", key.itemId())
                    .param("warehouse", key.warehouseId())
                    .param("type", sourceDocType)
                    .param("doc", sourceDocId)
                    .param("line", sourceLineId)
                    .param("quantity", target)
                    .param("now", now)
                    .param("actor", actor())
                    .update();
        } else {
            jdbc.sql("""
                            update inv.reservation
                            set quantity = released_quantity + :held, status = 'ACTIVE', version = version + 1,
                                updated_at = :now, updated_by = :actor
                            where id = :id
                            """)
                    .param("held", target)
                    .param("now", now)
                    .param("actor", actor())
                    .param("id", existing.id())
                    .update();
        }
        write(
                balance.id(),
                balance.quantity(),
                balance.value(),
                balance.reserved().subtract(held).add(target));
        return target;
    }

    /** Các dòng tồn có phần còn giữ của một chứng từ nguồn, để khóa trước khi nhả. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<BalanceKey> activeReservationKeys(String sourceDocType, UUID sourceDocId) {
        return jdbc.sql("""
                        select distinct item_id, warehouse_id from inv.reservation
                        where source_doc_type = :type and source_doc_id = :doc and status = 'ACTIVE'
                        """)
                .param("type", sourceDocType)
                .param("doc", sourceDocId)
                .query((rs, n) ->
                        new BalanceKey(rs.getObject("item_id", UUID.class), rs.getObject("warehouse_id", UUID.class)))
                .list();
    }

    /** Nhả mọi phần còn giữ của chứng từ nguồn; dòng tồn phải đã khóa ({@link #activeReservationKeys}). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseAll(String sourceDocType, UUID sourceDocId) {
        List<Reservation> found = jdbc.sql("""
                        select id, item_id, warehouse_id, quantity, released_quantity from inv.reservation
                        where source_doc_type = :type and source_doc_id = :doc and status = 'ACTIVE'
                        order by id for update
                        """)
                .param("type", sourceDocType)
                .param("doc", sourceDocId)
                .query(StockLedger::reservation)
                .list();
        for (Reservation reservation : found) {
            releasePart(reservation, reservation.held());
        }
    }

    /** Số có thể bán (tồn − đang giữ), không khóa; chưa có dòng tồn là 0. */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal atp(BalanceKey key) {
        return jdbc.sql("""
                        select quantity - reserved_quantity from inv.stock_balance
                        where item_id = :item and warehouse_id = :warehouse
                        """)
                .param("item", key.itemId())
                .param("warehouse", key.warehouseId())
                .query(BigDecimal.class)
                .optional()
                .orElse(BigDecimal.ZERO);
    }

    /**
     * Đổi phương pháp giá. Sang FIFO: đóng lớp cũ (nếu có) rồi dựng mỗi dòng tồn còn hàng một lớp ngày {@code date}, không có
     * dòng nguồn. Sang bình quân: đóng mọi lớp đang mở (giá trị tồn đã bằng tổng các lớp).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void switchMethod(CostingMethod to, LocalDate date) {
        jdbc.sql("""
                        update inv.cost_layer
                        set remaining_quantity = 0, remaining_value = 0, version = version + 1, updated_at = :now,
                            updated_by = :actor
                        where remaining_quantity > 0
                        """).param("now", now()).param("actor", actor()).update();
        if (to != CostingMethod.FIFO) {
            return;
        }
        List<BalanceKey> keys = jdbc.sql("select item_id, warehouse_id from inv.stock_balance where quantity > 0")
                .query((rs, n) ->
                        new BalanceKey(rs.getObject("item_id", UUID.class), rs.getObject("warehouse_id", UUID.class)))
                .list();
        lock(keys);
        for (BalanceKey key : keys) {
            Balance balance = balance(key);
            insertLayer(key, null, new Chunk(date, balance.quantity(), balance.value()));
        }
    }

    /**
     * Một dòng phiếu nhập đã ghi sổ, cho điều chỉnh giá trị: mặt hàng, kho và số lượng cơ sở. Rỗng khi dòng không phải dòng nhập
     * của phiếu đã ghi sổ (phiếu đảo, phiếu chưa duyệt, dòng xuất).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ReceiptLine> postedReceiptLine(UUID stockMoveLineId) {
        return jdbc.sql("""
                        select l.id, l.item_id, m.warehouse_id, l.base_quantity
                        from inv.stock_move_line l join inv.stock_move m on m.id = l.stock_move_id
                        where l.id = :id and m.status = 'POSTED' and m.direction = 'RECEIPT' and m.reversal_of_id is null
                        """)
                .param("id", stockMoveLineId)
                .query((rs, n) -> new ReceiptLine(
                        rs.getObject("id", UUID.class),
                        new BalanceKey(rs.getObject("item_id", UUID.class), rs.getObject("warehouse_id", UUID.class)),
                        rs.getBigDecimal("base_quantity")))
                .optional();
    }

    /** Dòng phiếu nhập đã ghi sổ ({@link #postedReceiptLine}). */
    public record ReceiptLine(UUID id, BalanceKey key, BigDecimal baseQuantity) {}

    /** Kết quả chia một chênh lệch giá: phần vào giá trị tồn và phần của hàng đã xuất. */
    public record Split(BigDecimal stockAmount, BigDecimal issuedAmount) {}

    /**
     * Điều chỉnh giá trị tồn theo chênh lệch {@code delta} của dòng phiếu nhập {@code line} (thiết kế GĐ 2 mục 4.3, D-4); dòng tồn
     * phải đã khóa ({@link #lock}). Phần còn tồn {@code s}: bình quân di động {@code delta × min(Q, qL) / qL} với {@code Q} là tồn
     * hiện tại; FIFO {@code delta × còn lại của lớp do dòng tạo / qL}, cộng cả vào lớp đó. Phần giảm không đưa giá trị (tồn hoặc
     * lớp) xuống dưới 0: phần thừa dồn sang hàng đã xuất. Ghi một dòng {@code inv.cost_adjustment} (mỗi dòng chứng từ nguồn một
     * lần).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Split adjustValue(
            ReceiptLine line,
            BigDecimal delta,
            CostingMethod method,
            String sourceDocType,
            UUID sourceDocId,
            UUID sourceLineId,
            LocalDate date) {
        Balance balance = balance(line.key());
        BigDecimal stockAmount = BigDecimal.ZERO;
        if (delta.signum() != 0 && line.baseQuantity().signum() > 0) {
            if (method == CostingMethod.FIFO) {
                List<Layer> layers = jdbc.sql("""
                                select id, received_at, quantity, value, remaining_quantity, remaining_value
                                from inv.cost_layer
                                where item_id = :item and warehouse_id = :warehouse and source_line_id = :line
                                  and remaining_quantity > 0
                                order by seq for update
                                """)
                        .param("item", line.key().itemId())
                        .param("warehouse", line.key().warehouseId())
                        .param("line", line.id())
                        .query(StockLedger::layer)
                        .list();
                if (!layers.isEmpty()) {
                    Layer layer = layers.get(0);
                    BigDecimal share = Amounts.divide(
                            delta.multiply(layer.remaining().min(line.baseQuantity())),
                            line.baseQuantity(),
                            Amounts.VND_SCALE);
                    stockAmount = share.max(layer.remainingValue().negate());
                    addToLayer(layer.id(), stockAmount);
                }
            } else {
                BigDecimal share = Amounts.divide(
                        delta.multiply(balance.quantity().min(line.baseQuantity())),
                        line.baseQuantity(),
                        Amounts.VND_SCALE);
                stockAmount = share.max(balance.value().negate());
            }
        }
        if (stockAmount.signum() != 0) {
            write(balance.id(), balance.quantity(), balance.value().add(stockAmount), balance.reserved());
        }
        BigDecimal issuedAmount = delta.subtract(stockAmount);
        insertAdjustment(
                line.key(),
                line.id(),
                sourceDocType,
                sourceDocId,
                sourceLineId,
                method,
                date,
                stockAmount,
                issuedAmount);
        return new Split(stockAmount, issuedAmount);
    }

    private void insertAdjustment(
            BalanceKey key,
            @Nullable UUID stockMoveLineId,
            String sourceDocType,
            UUID sourceDocId,
            @Nullable UUID sourceLineId,
            CostingMethod method,
            LocalDate date,
            BigDecimal stockAmount,
            BigDecimal issuedAmount) {
        Timestamp now = now();
        jdbc.sql("""
                        insert into inv.cost_adjustment (id, tenant_id, item_id, warehouse_id, stock_move_line_id,
                            source_doc_type, source_doc_id, source_line_id, costing_method, adjusted_on, delta, stock_amount,
                            issued_amount, version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenant, :item, :warehouse, :line, :docType, :docId, :sourceLine, :method, :date, :delta,
                            :stock, :issued, 0, :now, :actor, :now, :actor)
                        """)
                .param("id", Ids.newId())
                .param("tenant", TenantContext.requireTenantId())
                .param("item", key.itemId())
                .param("warehouse", key.warehouseId())
                .param("line", stockMoveLineId)
                .param("docType", sourceDocType)
                .param("docId", sourceDocId)
                .param("sourceLine", sourceLineId)
                .param("method", method.name())
                .param("date", date)
                .param("delta", stockAmount.add(issuedAmount))
                .param("stock", stockAmount)
                .param("issued", issuedAmount)
                .param("now", now)
                .param("actor", actor())
                .update();
    }

    /**
     * Số lượng nhập kho tới hết ngày {@code date} còn lại hiện nay ở một dòng tồn đã khóa. FIFO: phần còn lại của các lớp nhập tới ngày đó
     * (kể cả lớp chuyển từ kho khác sang, vẫn giữ ngày nhập gốc, và lớp dựng lúc đổi phương pháp giá). Bình quân di động không phân biệt
     * hàng cũ và mới nên là cả tồn hiện tại.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal remainingFrom(BalanceKey key, LocalDate date, CostingMethod method) {
        return method == CostingMethod.FIFO
                ? layersUpTo(key, date).stream().map(Layer::remaining).reduce(BigDecimal.ZERO, BigDecimal::add)
                : balance(key).quantity();
    }

    /**
     * Cộng {@code amount} vào giá trị tồn của một dòng đã khóa. FIFO chia cho {@code newest} đơn vị mới nhất trong các lớp của
     * {@link #remainingFrom} (kho còn ít hơn thì cả các lớp đó): lớp cũ hơn đã có giá đúng. Phần giảm không đưa tồn hay lớp nào xuống
     * dưới 0.
     *
     * @return số thật sự đã cộng
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal addValue(
            BalanceKey key, LocalDate date, CostingMethod method, BigDecimal newest, BigDecimal amount) {
        Balance balance = balance(key);
        BigDecimal added = BigDecimal.ZERO;
        if (method == CostingMethod.FIFO) {
            List<Layer> layers = layersUpTo(key, date).reversed();
            if (!layers.isEmpty()) {
                List<BigDecimal> bearing = new ArrayList<>(layers.size());
                BigDecimal left = newest;
                for (Layer layer : layers) {
                    BigDecimal units = layer.remaining().min(left);
                    bearing.add(units);
                    left = left.subtract(units);
                }
                List<BigDecimal> shares = Shares.split(amount, bearing);
                for (int i = 0; i < layers.size(); i++) {
                    Layer layer = layers.get(i);
                    BigDecimal share = shares.get(i).max(layer.remainingValue().negate());
                    if (share.signum() != 0) {
                        addToLayer(layer.id(), share);
                    }
                    added = added.add(share);
                }
            }
        } else if (balance.quantity().signum() > 0) {
            added = amount.max(balance.value().negate());
        }
        if (added.signum() != 0) {
            write(balance.id(), balance.quantity(), balance.value().add(added), balance.reserved());
        }
        return added;
    }

    /** Dấu vết phần chênh lệch giá thành vào giá trị tồn của một dòng ở ngày {@code date}; không gắn dòng phiếu kho nào. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordProductionVariance(
            BalanceKey key,
            String sourceDocType,
            UUID sourceDocId,
            CostingMethod method,
            LocalDate date,
            BigDecimal amount) {
        insertAdjustment(key, null, sourceDocType, sourceDocId, null, method, date, amount, BigDecimal.ZERO);
    }

    private List<Layer> layersUpTo(BalanceKey key, LocalDate date) {
        return jdbc.sql("""
                        select id, received_at, quantity, value, remaining_quantity, remaining_value from inv.cost_layer
                        where item_id = :item and warehouse_id = :warehouse and remaining_quantity > 0
                          and (received_at <= :date or source_line_id is null)
                        order by seq for update
                        """)
                .param("item", key.itemId())
                .param("warehouse", key.warehouseId())
                .param("date", date)
                .query(StockLedger::layer)
                .list();
    }

    private void addToLayer(UUID layerId, BigDecimal amount) {
        jdbc.sql("""
                        update inv.cost_layer
                        set value = value + :amount, remaining_value = remaining_value + :amount,
                            version = version + 1, updated_at = :now, updated_by = :actor
                        where id = :id
                        """)
                .param("amount", amount)
                .param("now", now())
                .param("actor", actor())
                .param("id", layerId)
                .update();
    }

    private void releasePart(Reservation reservation, BigDecimal release) {
        jdbc.sql("""
                        update inv.reservation
                        set released_quantity = released_quantity + :release,
                            status = case when released_quantity + :release = quantity then 'CLOSED' else 'ACTIVE' end,
                            version = version + 1, updated_at = :now, updated_by = :actor
                        where id = :id
                        """)
                .param("release", release)
                .param("now", now())
                .param("actor", actor())
                .param("id", reservation.id())
                .update();
        Balance balance = balance(reservation.key());
        write(
                balance.id(),
                balance.quantity(),
                balance.value(),
                balance.reserved().subtract(release));
    }

    private void requireSerialOutOfStock(UUID lotId, String what) {
        jdbc.sql("select id from inv.lot where id = :lot for update")
                .param("lot", lotId)
                .query(UUID.class)
                .single();
        BigDecimal onHand = jdbc.sql(
                        "select coalesce(sum(quantity), 0) from inv.stock_location_balance where lot_id = :lot")
                .param("lot", lotId)
                .query(BigDecimal.class)
                .single();
        if (onHand.signum() != 0) {
            throw new BusinessException(InventoryErrorCode.LOT_INVALID, what + ": serial này đang có trong kho.");
        }
    }

    private void putToPlace(Place place, boolean serial, BigDecimal quantity) {
        Timestamp now = now();
        jdbc.sql("""
                        insert into inv.stock_location_balance (id, tenant_id, item_id, warehouse_id, location_id, lot_id,
                            serial, quantity, version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenant, :item, :warehouse, :location, :lot, :serial, :quantity, 0, :now, :actor, :now,
                            :actor)
                        on conflict (tenant_id, item_id, warehouse_id, location_id, lot_id) do update
                        set quantity = inv.stock_location_balance.quantity + excluded.quantity,
                            version = inv.stock_location_balance.version + 1,
                            updated_at = excluded.updated_at, updated_by = excluded.updated_by
                        """)
                .param("id", Ids.newId())
                .param("tenant", TenantContext.requireTenantId())
                .param("item", place.itemId())
                .param("warehouse", place.warehouseId())
                .param("location", place.locationId())
                .param("lot", place.lotId())
                .param("serial", serial)
                .param("quantity", quantity)
                .param("now", now)
                .param("actor", actor())
                .update();
    }

    private void takeFromPlace(Place place, BigDecimal quantity, ErrorCode shortage, String what) {
        int updated = jdbc.sql("""
                        update inv.stock_location_balance
                        set quantity = quantity - :quantity, version = version + 1, updated_at = :now, updated_by = :actor
                        where item_id = :item and warehouse_id = :warehouse
                          and location_id is not distinct from cast(:location as uuid)
                          and lot_id is not distinct from cast(:lot as uuid)
                          and quantity >= :quantity
                        """)
                .param("quantity", quantity)
                .param("now", now())
                .param("actor", actor())
                .param("item", place.itemId())
                .param("warehouse", place.warehouseId())
                .param("location", place.locationId())
                .param("lot", place.lotId())
                .update();
        if (updated == 0) {
            throw new BusinessException(shortage, what + ": không đủ " + plain(quantity) + " ở vị trí và lô đã chọn.");
        }
    }

    private Issued takeLayers(BalanceKey key, BigDecimal quantity, String what) {
        List<Layer> layers = jdbc.sql("""
                        select id, received_at, quantity, value, remaining_quantity, remaining_value from inv.cost_layer
                        where item_id = :item and warehouse_id = :warehouse and remaining_quantity > 0
                        order by seq for update
                        """)
                .param("item", key.itemId())
                .param("warehouse", key.warehouseId())
                .query(StockLedger::layer)
                .list();
        BigDecimal left = quantity;
        BigDecimal total = BigDecimal.ZERO;
        List<Chunk> chunks = new ArrayList<>();
        for (Layer layer : layers) {
            if (left.signum() == 0) {
                break;
            }
            BigDecimal take = layer.remaining().min(left);
            BigDecimal value = take.compareTo(layer.remaining()) == 0
                    ? layer.remainingValue()
                    : Amounts.divide(layer.remainingValue().multiply(take), layer.remaining(), Amounts.VND_SCALE);
            jdbc.sql("""
                            update inv.cost_layer
                            set remaining_quantity = remaining_quantity - :take, remaining_value = remaining_value - :value,
                                version = version + 1, updated_at = :now, updated_by = :actor
                            where id = :id
                            """)
                    .param("take", take)
                    .param("value", value)
                    .param("now", now())
                    .param("actor", actor())
                    .param("id", layer.id())
                    .update();
            chunks.add(new Chunk(layer.receivedAt(), take, value));
            total = total.add(value);
            left = left.subtract(take);
        }
        if (left.signum() != 0) {
            // Tồn đủ mà lớp giá thiếu: sổ tồn và lớp giá lệch nhau, không phải lỗi của người dùng.
            throw new IllegalStateException("Lớp giá FIFO thiếu " + plain(left) + " so với tồn của " + what + ".");
        }
        return new Issued(total, List.copyOf(chunks));
    }

    private void closeOriginalLayers(
            BalanceKey key, UUID originalLineId, BigDecimal quantity, BigDecimal value, String what) {
        List<Layer> layers = jdbc.sql("""
                        select id, received_at, quantity, value, remaining_quantity, remaining_value from inv.cost_layer
                        where item_id = :item and warehouse_id = :warehouse and source_line_id = :line
                        order by seq for update
                        """)
                .param("item", key.itemId())
                .param("warehouse", key.warehouseId())
                .param("line", originalLineId)
                .query(StockLedger::layer)
                .list();
        BigDecimal sumQuantity = BigDecimal.ZERO;
        BigDecimal sumValue = BigDecimal.ZERO;
        for (Layer layer : layers) {
            if (!layer.intact()) {
                throw new BusinessException(
                        InventoryErrorCode.REVERSAL_NOT_POSSIBLE, what + ": lớp giá của lần nhập này đã được xuất.");
            }
            sumQuantity = sumQuantity.add(layer.remaining());
            sumValue = sumValue.add(layer.remainingValue());
        }
        if (sumQuantity.compareTo(quantity) != 0 || sumValue.compareTo(value) != 0) {
            throw new BusinessException(
                    InventoryErrorCode.REVERSAL_NOT_POSSIBLE,
                    what + ": không còn lớp giá của lần nhập này (phương pháp giá đã đổi sau lần nhập).");
        }
        jdbc.sql("""
                        update inv.cost_layer
                        set remaining_quantity = 0, remaining_value = 0, version = version + 1, updated_at = :now,
                            updated_by = :actor
                        where item_id = :item and warehouse_id = :warehouse and source_line_id = :line
                        """)
                .param("now", now())
                .param("actor", actor())
                .param("item", key.itemId())
                .param("warehouse", key.warehouseId())
                .param("line", originalLineId)
                .update();
    }

    private void insertLayer(BalanceKey key, @Nullable UUID sourceLineId, Chunk chunk) {
        Timestamp now = now();
        jdbc.sql("""
                        insert into inv.cost_layer (id, tenant_id, item_id, warehouse_id, source_line_id, received_at, quantity,
                            remaining_quantity, value, remaining_value, version, created_at, created_by, updated_at,
                            updated_by)
                        values (:id, :tenant, :item, :warehouse, :line, :receivedAt, :quantity, :quantity, :value, :value, 0,
                            :now, :actor, :now, :actor)
                        """)
                .param("id", Ids.newId())
                .param("tenant", TenantContext.requireTenantId())
                .param("item", key.itemId())
                .param("warehouse", key.warehouseId())
                .param("line", sourceLineId)
                .param("receivedAt", chunk.receivedAt())
                .param("quantity", chunk.quantity())
                .param("value", chunk.value())
                .param("now", now)
                .param("actor", actor())
                .update();
    }

    private Balance balance(BalanceKey key) {
        return findBalance(key)
                .orElseThrow(() -> new IllegalStateException("Dòng tồn " + key + " chưa được khóa trước khi ghi."));
    }

    private Optional<Balance> findBalance(BalanceKey key) {
        return jdbc.sql("""
                        select id, quantity, value, reserved_quantity from inv.stock_balance
                        where item_id = :item and warehouse_id = :warehouse
                        """)
                .param("item", key.itemId())
                .param("warehouse", key.warehouseId())
                .query((rs, n) -> new Balance(
                        rs.getObject("id", UUID.class),
                        rs.getBigDecimal("quantity"),
                        rs.getBigDecimal("value"),
                        rs.getBigDecimal("reserved_quantity")))
                .optional();
    }

    private void write(UUID id, BigDecimal quantity, BigDecimal value, BigDecimal reserved) {
        Timestamp now = now();
        jdbc.sql("""
                        update inv.stock_balance
                        set quantity = :quantity, value = :value, reserved_quantity = :reserved, last_move_at = :now,
                            version = version + 1, updated_at = :now, updated_by = :actor
                        where id = :id
                        """)
                .param("quantity", quantity)
                .param("value", value)
                .param("reserved", reserved)
                .param("now", now)
                .param("actor", actor())
                .param("id", id)
                .update();
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    private static UUID actor() {
        return TenantContext.currentUserId().orElse(TenantContext.SYSTEM_USER_ID);
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static Reservation reservation(ResultSet rs, int n) throws SQLException {
        return new Reservation(
                rs.getObject("id", UUID.class),
                new BalanceKey(rs.getObject("item_id", UUID.class), rs.getObject("warehouse_id", UUID.class)),
                rs.getBigDecimal("quantity"),
                rs.getBigDecimal("released_quantity"));
    }

    private static Layer layer(ResultSet rs, int n) throws SQLException {
        BigDecimal remaining = rs.getBigDecimal("remaining_quantity");
        BigDecimal remainingValue = rs.getBigDecimal("remaining_value");
        boolean intact = remaining.compareTo(rs.getBigDecimal("quantity")) == 0
                && remainingValue.compareTo(rs.getBigDecimal("value")) == 0;
        return new Layer(
                rs.getObject("id", UUID.class),
                rs.getObject("received_at", LocalDate.class),
                remaining,
                remainingValue,
                intact);
    }

    private record Balance(UUID id, BigDecimal quantity, BigDecimal value, BigDecimal reserved) {}

    private record Layer(
            UUID id, LocalDate receivedAt, BigDecimal remaining, BigDecimal remainingValue, boolean intact) {}

    private record Reservation(UUID id, BalanceKey key, BigDecimal quantity, BigDecimal released) {

        BigDecimal held() {
            return quantity.subtract(released);
        }
    }

    /** Giá trị tồn của một mặt hàng ở một kho tại một ngày. */
    public record ValueAt(BalanceKey key, BigDecimal value) {}

    /**
     * Giá trị tồn cuối ngày {@code date} của từng (mặt hàng, kho), khác 0: tồn hiện tại trừ phần đổi của chứng từ đã ghi sổ có ngày sau
     * đó. Một câu lệnh nên tồn và chứng từ cùng một ảnh chụp dữ liệu.
     */
    public List<ValueAt> valuesAt(LocalDate date) {
        return jdbc.sql("""
                        with later as (
                            select l.item_id, m.warehouse_id,
                                case when (m.direction = 'RECEIPT') = (m.reversal_of_id is null) then l.amount
                                    else -l.amount end as value
                            from inv.stock_move m join inv.stock_move_line l on l.stock_move_id = m.id
                            where m.status = 'POSTED' and m.doc_date > :date
                            union all
                            select l.item_id, m.to_warehouse_id,
                                case when m.reversal_of_id is null then l.amount else -l.amount end
                            from inv.stock_move m join inv.stock_move_line l on l.stock_move_id = m.id
                            where m.status = 'POSTED' and m.doc_date > :date and m.direction = 'TRANSFER'
                            union all
                            select a.item_id, a.warehouse_id, a.stock_amount
                            from inv.cost_adjustment a where a.adjusted_on > :date
                            union all
                            select l.item_id, c.warehouse_id,
                                case when l.counted_quantity > l.system_quantity then l.amount else -l.amount end
                            from inv.stock_count c join inv.stock_count_line l on l.stock_count_id = c.id
                            where c.status = 'POSTED' and c.doc_date > :date and l.amount is not null
                        )
                        select item_id, warehouse_id, sum(value) as value
                        from (
                            select item_id, warehouse_id, value from inv.stock_balance
                            union all
                            select item_id, warehouse_id, -value from later
                        ) t
                        group by item_id, warehouse_id
                        having sum(value) <> 0
                        order by item_id, warehouse_id
                        """)
                .param("date", date)
                .query((rs, n) -> new ValueAt(
                        new BalanceKey(rs.getObject("item_id", UUID.class), rs.getObject("warehouse_id", UUID.class)),
                        rs.getBigDecimal("value")))
                .list();
    }

    /** Giá trị phiếu nhập tồn đầu kỳ ngày {@code date} đã ghi sổ, chưa bị đảo, theo mặt hàng. */
    public Map<UUID, BigDecimal> openingValues(LocalDate date) {
        Map<UUID, BigDecimal> values = new HashMap<>();
        jdbc.sql("""
                        select l.item_id, sum(l.amount) as value
                        from inv.stock_move m join inv.stock_move_line l on l.stock_move_id = m.id
                        where m.status = 'POSTED' and m.move_type = 'OPENING' and m.doc_date = :date
                            and m.reversal_of_id is null
                            and not exists (select 1 from inv.stock_move r
                                where r.tenant_id = m.tenant_id and r.reversal_of_id = m.id and r.status = 'POSTED')
                        group by l.item_id
                        """).param("date", date).query(rs -> {
            values.put(rs.getObject("item_id", UUID.class), rs.getBigDecimal("value"));
        });
        return values;
    }

    /** Số lượng tồn của một mặt hàng ở một kho tại một ngày. */
    public record QuantityAt(BalanceKey key, BigDecimal quantity) {}

    /** Số lượng tồn cuối ngày {@code date} của các mặt hàng theo từng kho, khác 0; cùng cách trừ lùi với {@link #valuesAt}. */
    public List<QuantityAt> quantitiesAt(LocalDate date, Set<UUID> itemIds) {
        return jdbc.sql("""
                        select item_id, warehouse_id, sum(quantity) as quantity
                        from (
                            select item_id, warehouse_id, quantity from inv.stock_balance where item_id in (:items)
                            union all
                            select l.item_id, m.warehouse_id,
                                case when (m.direction = 'RECEIPT') = (m.reversal_of_id is null) then -l.base_quantity
                                    else l.base_quantity end
                            from inv.stock_move m join inv.stock_move_line l on l.stock_move_id = m.id
                            where m.status = 'POSTED' and m.doc_date > :date and l.item_id in (:items)
                            union all
                            select l.item_id, m.to_warehouse_id,
                                case when m.reversal_of_id is null then -l.base_quantity else l.base_quantity end
                            from inv.stock_move m join inv.stock_move_line l on l.stock_move_id = m.id
                            where m.status = 'POSTED' and m.doc_date > :date and m.direction = 'TRANSFER'
                                and l.item_id in (:items)
                            union all
                            select l.item_id, c.warehouse_id, l.system_quantity - l.counted_quantity
                            from inv.stock_count c join inv.stock_count_line l on l.stock_count_id = c.id
                            where c.status = 'POSTED' and c.doc_date > :date and l.counted_quantity is not null
                                and l.item_id in (:items)
                        ) t
                        group by item_id, warehouse_id
                        having sum(quantity) <> 0
                        order by item_id, warehouse_id
                        """)
                .param("date", date)
                .param("items", itemIds)
                .query((rs, n) -> new QuantityAt(
                        new BalanceKey(rs.getObject("item_id", UUID.class), rs.getObject("warehouse_id", UUID.class)),
                        rs.getBigDecimal("quantity")))
                .list();
    }

    /** Số xuất ròng của một mặt hàng tới một lệnh sản xuất, hoặc tới bán, dùng chung và hao hụt khi {@code orderId} trống. */
    public record IssuedTo(UUID itemId, @Nullable UUID orderId, BigDecimal quantity) {}

    /** Số xuất ròng khác 0 trong khoảng ngày theo nơi đi; phiếu đảo, trả nguyên vật liệu và hàng bán bị trả lại trừ đi. */
    public List<IssuedTo> issuedBetween(LocalDate from, LocalDate to, Set<UUID> itemIds) {
        return jdbc.sql("""
                        select item_id, order_id, sum(quantity) as quantity
                        from (
                            select l.item_id,
                                case when m.move_type in ('PRODUCTION', 'MATERIAL_RETURN') then m.source_doc_id end as order_id,
                                case when (m.direction = 'ISSUE') = (m.reversal_of_id is null) then l.base_quantity
                                    else -l.base_quantity end as quantity
                            from inv.stock_move m join inv.stock_move_line l on l.stock_move_id = m.id
                            where m.status = 'POSTED' and m.doc_date between :from and :to and l.item_id in (:items)
                                and (m.direction = 'ISSUE' or m.move_type in ('MATERIAL_RETURN', 'SALES_RETURN'))
                            union all
                            select l.item_id, null, l.system_quantity - l.counted_quantity
                            from inv.stock_count c join inv.stock_count_line l on l.stock_count_id = c.id
                            where c.status = 'POSTED' and c.doc_date between :from and :to
                                and l.counted_quantity < l.system_quantity and l.item_id in (:items)
                        ) t
                        group by item_id, order_id
                        having sum(quantity) <> 0
                        order by item_id, order_id nulls last
                        """)
                .param("from", from)
                .param("to", to)
                .param("items", itemIds)
                .query((rs, n) -> new IssuedTo(
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("order_id", UUID.class),
                        rs.getBigDecimal("quantity")))
                .list();
    }

    /** Số nhận ròng qua chuyển kho của một dòng tồn (âm là chuyển đi). */
    public record Transferred(BalanceKey key, BigDecimal quantity) {}

    /** Số nhận ròng khác 0 qua phiếu chuyển kho có ngày sau {@code date}, theo từng kho. */
    public List<Transferred> transferredAfter(LocalDate date, Set<UUID> itemIds) {
        return jdbc.sql("""
                        select item_id, warehouse_id, sum(quantity) as quantity
                        from (
                            select l.item_id, m.to_warehouse_id as warehouse_id,
                                case when m.reversal_of_id is null then l.base_quantity else -l.base_quantity end as quantity
                            from inv.stock_move m join inv.stock_move_line l on l.stock_move_id = m.id
                            where m.status = 'POSTED' and m.direction = 'TRANSFER' and m.doc_date > :date
                                and l.item_id in (:items)
                            union all
                            select l.item_id, m.warehouse_id,
                                case when m.reversal_of_id is null then -l.base_quantity else l.base_quantity end
                            from inv.stock_move m join inv.stock_move_line l on l.stock_move_id = m.id
                            where m.status = 'POSTED' and m.direction = 'TRANSFER' and m.doc_date > :date
                                and l.item_id in (:items)
                        ) t
                        group by item_id, warehouse_id
                        having sum(quantity) <> 0
                        order by item_id, warehouse_id
                        """)
                .param("date", date)
                .param("items", itemIds)
                .query((rs, n) -> new Transferred(
                        new BalanceKey(rs.getObject("item_id", UUID.class), rs.getObject("warehouse_id", UUID.class)),
                        rs.getBigDecimal("quantity")))
                .list();
    }
}
