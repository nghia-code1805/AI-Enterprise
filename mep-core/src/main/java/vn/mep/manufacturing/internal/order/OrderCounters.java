package vn.mep.manufacturing.internal.order;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.MoveType;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Đọc và ghi số theo dõi của lệnh sản xuất bằng JDBC (thiết kế GĐ 3 mục 2.5): đã nhập, đã xuất, đã trả và {@code mfg.order_stock_line}.
 * Không qua thực thể để lệnh đã duyệt không có dòng {@code EDIT} trong lịch sử. Mọi lần ghi cần khóa {@code FOR UPDATE} dòng đầu lệnh
 * trước ({@link #lock}); khóa này đứng trước khóa tồn kho.
 */
@Component
class OrderCounters {

    private final JdbcClient jdbc;
    private final Clock clock;

    OrderCounters(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Đầu lệnh đọc mới. */
    record OrderRow(
            UUID id,
            @Nullable String docNo,
            String status,
            boolean closed,
            UUID orgUnitId,
            UUID itemId,
            BigDecimal quantity,
            boolean routed,
            UUID materialWarehouseId,
            UUID receiptWarehouseId,
            BigDecimal receivedQuantity,
            BigDecimal rejectedQuantity,
            boolean opening) {}

    /** Dòng định mức đọc mới, số lượng theo đơn vị cơ sở. */
    record MaterialRow(
            UUID id,
            int lineNo,
            BomLineKind kind,
            UUID itemId,
            BigDecimal requiredQuantity,
            @Nullable BigDecimal estimatedUnitValue,
            BigDecimal issuedQuantity,
            BigDecimal issuedAmount,
            BigDecimal returnedQuantity,
            BigDecimal returnedAmount) {

        /** Số đang ở xưởng: đã xuất trừ đã trả. */
        BigDecimal netQuantity() {
            return issuedQuantity.subtract(returnedQuantity);
        }

        /** Giá trị đang ở 621 của dòng này. */
        BigDecimal netAmount() {
            return issuedAmount.subtract(returnedAmount);
        }
    }

    /** Công đoạn đọc mới. */
    record OperationRow(UUID id, BigDecimal pieceRate, BigDecimal goodQuantity, BigDecimal rejectedQuantity) {}

    /** Một dòng phiếu kho đã ghi sổ của lệnh. */
    record StockLine(
            @Nullable UUID materialLineId,
            MoveType moveType,
            UUID stockMoveId,
            UUID stockMoveLineId,
            UUID itemId,
            LocalDate movedOn,
            BigDecimal baseQuantity,
            BigDecimal rejectedBaseQuantity,
            BigDecimal amount) {}

    @Transactional(propagation = Propagation.MANDATORY)
    OrderRow order(UUID orderId) {
        return order(orderId, "");
    }

    /** Khóa đầu lệnh {@code FOR UPDATE} rồi đọc. */
    @Transactional(propagation = Propagation.MANDATORY)
    OrderRow lock(UUID orderId) {
        return order(orderId, " for update");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    List<MaterialRow> materials(UUID orderId) {
        return jdbc.sql("""
                        select id, line_no, kind, item_id, required_quantity, estimated_unit_value,
                            issued_quantity, issued_amount, returned_quantity, returned_amount
                        from mfg.production_order_material where production_order_id = :order order by line_no
                        """)
                .param("order", orderId)
                .query((rs, row) -> new MaterialRow(
                        rs.getObject("id", UUID.class),
                        rs.getInt("line_no"),
                        BomLineKind.valueOf(rs.getString("kind")),
                        rs.getObject("item_id", UUID.class),
                        rs.getBigDecimal("required_quantity"),
                        rs.getBigDecimal("estimated_unit_value"),
                        rs.getBigDecimal("issued_quantity"),
                        rs.getBigDecimal("issued_amount"),
                        rs.getBigDecimal("returned_quantity"),
                        rs.getBigDecimal("returned_amount")))
                .list();
    }

    /** Công đoạn theo thứ tự làm. */
    @Transactional(propagation = Propagation.MANDATORY)
    List<OperationRow> operations(UUID orderId) {
        return jdbc.sql("""
                        select id, piece_rate, good_quantity, rejected_quantity
                        from mfg.production_order_operation where production_order_id = :order order by op_no
                        """)
                .param("order", orderId)
                .query((rs, row) -> new OperationRow(
                        rs.getObject("id", UUID.class),
                        rs.getBigDecimal("piece_rate"),
                        rs.getBigDecimal("good_quantity"),
                        rs.getBigDecimal("rejected_quantity")))
                .list();
    }

    /** Ngày của phiếu kho hoặc phiếu báo công đoạn đã ghi sổ muộn nhất, kể cả phiếu đảo. */
    @Transactional(propagation = Propagation.MANDATORY)
    Optional<LocalDate> lastActivityOn(UUID orderId) {
        return Optional.ofNullable(jdbc.sql("""
                        select greatest(
                            (select max(greatest(moved_on, reversed_on)) from mfg.order_stock_line where production_order_id = :order),
                            (select max(r.doc_date) from mfg.operation_report r
                                join mfg.operation_report_line l on l.operation_report_id = r.id
                                where l.production_order_id = :order and r.status = 'POSTED'))
                        """)
                .param("order", orderId)
                .query((rs, row) -> rs.getObject(1, LocalDate.class))
                .list()
                .getFirst());
    }

    /** Còn phiếu báo công đoạn (kể cả phiếu đảo) của lệnh chưa ghi sổ. */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean hasUnpostedReports(UUID orderId) {
        return Boolean.TRUE.equals(
                jdbc.sql("""
                        select exists (
                            select 1 from mfg.operation_report_line l join mfg.operation_report r on r.id = l.operation_report_id
                            where l.production_order_id = :order and r.status <> 'POSTED')
                        """).param("order", orderId).query(Boolean.class).single());
    }

    /** Còn dòng việc ở trạm chưa vào phiếu báo đã ghi sổ (TK-113): đóng lệnh thì công nhân mất tiền khoán của phần đó. */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean hasPendingStationWork(UUID orderId) {
        return Boolean.TRUE.equals(
                jdbc.sql("""
                        select exists (
                            select 1 from mfg.station_entry e
                                join mfg.production_order_operation op on op.id = e.production_order_operation_id
                                left join mfg.operation_report r on r.id = e.operation_report_id
                            where op.production_order_id = :order and e.voided_at is null and r.status is distinct from 'POSTED')
                        """).param("order", orderId).query(Boolean.class).single());
    }

    /** Ghi một dòng phiếu kho vừa ghi sổ và cộng vào số theo dõi của lệnh. */
    @Transactional(propagation = Propagation.MANDATORY)
    void add(UUID orderId, StockLine line) {
        jdbc.sql("""
                        insert into mfg.order_stock_line (id, tenant_id, production_order_id, production_order_material_id, move_type,
                            stock_move_id, stock_move_line_id, item_id, moved_on, base_quantity, rejected_base_quantity, amount,
                            created_at, created_by)
                        values (:id, :tenant, :order, :material, :type, :move, :moveLine, :item, :movedOn, :quantity, :rejected,
                            :amount, :now, :by)
                        """)
                .param("id", Ids.newId())
                .param("tenant", TenantContext.requireTenantId())
                .param("order", orderId)
                .param("material", line.materialLineId())
                .param("type", line.moveType().name())
                .param("move", line.stockMoveId())
                .param("moveLine", line.stockMoveLineId())
                .param("item", line.itemId())
                .param("movedOn", line.movedOn())
                .param("quantity", line.baseQuantity())
                .param("rejected", line.rejectedBaseQuantity())
                .param("amount", line.amount())
                .param("now", Timestamp.from(clock.instant()))
                .param("by", TenantContext.currentUserId().orElse(TenantContext.SYSTEM_USER_ID))
                .update();
        apply(orderId, line, 1);
    }

    /** Các dòng còn hiệu lực của phiếu kho {@code stockMoveId}, theo thứ tự ghi. */
    @Transactional(propagation = Propagation.MANDATORY)
    List<StockLine> stockLines(UUID stockMoveId) {
        return jdbc.sql("""
                        select production_order_material_id, move_type, stock_move_id, stock_move_line_id, item_id, moved_on,
                            base_quantity, rejected_base_quantity, amount
                        from mfg.order_stock_line where stock_move_id = :move and reversed_on is null order by id
                        """)
                .param("move", stockMoveId)
                .query((rs, row) -> new StockLine(
                        rs.getObject("production_order_material_id", UUID.class),
                        MoveType.valueOf(rs.getString("move_type")),
                        rs.getObject("stock_move_id", UUID.class),
                        rs.getObject("stock_move_line_id", UUID.class),
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("moved_on", LocalDate.class),
                        rs.getBigDecimal("base_quantity"),
                        rs.getBigDecimal("rejected_base_quantity"),
                        rs.getBigDecimal("amount")))
                .list();
    }

    /** Ghi ngày đảo vào các dòng của phiếu kho gốc và trừ lại số theo dõi của lệnh. */
    @Transactional(propagation = Propagation.MANDATORY)
    void reverse(UUID orderId, UUID originalMoveId, LocalDate reversedOn) {
        List<StockLine> lines = stockLines(originalMoveId);
        if (lines.isEmpty()) {
            throw new IllegalStateException("Phiếu kho " + originalMoveId + " không có dòng nào của lệnh " + orderId);
        }
        jdbc.sql(
                        "update mfg.order_stock_line set reversed_on = :on where stock_move_id = :move and reversed_on is null")
                .param("on", reversedOn)
                .param("move", originalMoveId)
                .update();
        for (StockLine line : lines) {
            apply(orderId, line, -1);
        }
    }

    private void apply(UUID orderId, StockLine line, int sign) {
        BigDecimal factor = BigDecimal.valueOf(sign);
        BigDecimal quantity = line.baseQuantity().multiply(factor);
        if (line.moveType() == MoveType.PRODUCTION_RECEIPT) {
            jdbc.sql("""
                            update mfg.production_order set received_quantity = received_quantity + :quantity,
                                rejected_quantity = rejected_quantity + :rejected where id = :order
                            """)
                    .param("quantity", quantity)
                    .param("rejected", line.rejectedBaseQuantity().multiply(factor))
                    .param("order", orderId)
                    .update();
            return;
        }
        String column = line.moveType() == MoveType.PRODUCTION_ISSUE ? "issued" : "returned";
        int updated = jdbc.sql("update mfg.production_order_material set " + column + "_quantity = " + column
                        + "_quantity + :quantity, " + column + "_amount = " + column
                        + "_amount + :amount where id = :id")
                .param("quantity", quantity)
                .param("amount", line.amount().multiply(factor))
                .param("id", line.materialLineId())
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Không có dòng định mức " + line.materialLineId());
        }
    }

    private OrderRow order(UUID orderId, String lockClause) {
        return jdbc.sql("""
                        select id, doc_no, status, closed_on is not null as closed, org_unit_id, item_id, quantity,
                            routing_id is not null as routed, material_warehouse_id, receipt_warehouse_id, received_quantity,
                            rejected_quantity, opening_ref is not null as opening
                        from mfg.production_order where id = :id""" + lockClause)
                .param("id", orderId)
                .query((rs, row) -> new OrderRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getString("status"),
                        rs.getBoolean("closed"),
                        rs.getObject("org_unit_id", UUID.class),
                        rs.getObject("item_id", UUID.class),
                        rs.getBigDecimal("quantity"),
                        rs.getBoolean("routed"),
                        rs.getObject("material_warehouse_id", UUID.class),
                        rs.getObject("receipt_warehouse_id", UUID.class),
                        rs.getBigDecimal("received_quantity"),
                        rs.getBigDecimal("rejected_quantity"),
                        rs.getBoolean("opening")))
                .optional()
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy lệnh sản xuất " + orderId));
    }
}
