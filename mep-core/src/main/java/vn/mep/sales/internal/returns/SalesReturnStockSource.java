package vn.mep.sales.internal.returns;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.inventory.CheckPhase;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.PendingSource;
import vn.mep.inventory.PostedLine;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.StockMoveSource;
import vn.mep.inventory.StockMoveView;
import vn.mep.inventory.StockPartnerType;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.sales.events.SalesReturnReceived;
import vn.mep.sales.events.SalesReturned;
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.sales.internal.returns.ReturnBalances.ReceivableLine;

/**
 * Chứng từ trả lại hàng là nguồn {@code SALES_RETURN} của phiếu nhập kho (thiết kế GĐ 2 mục 6.6): nhập vào kho của chứng từ, theo đơn vị
 * cơ sở, giá nhập là giá vốn của lần giao gốc, tổng nhập không vượt số trả. Nhập được từ khi chứng từ duyệt đủ cấp, trước hay sau khi hóa
 * đơn điều chỉnh phát hành. Thứ tự khóa: chứng từ trả lại rồi tồn kho.
 */
@Component
class SalesReturnStockSource implements StockMoveSource {

    private final SalesReturnRepository returns;
    private final ReturnBalances balances;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final JdbcClient jdbc;
    private final Clock clock;

    SalesReturnStockSource(
            SalesReturnRepository returns,
            ReturnBalances balances,
            MasterDataApi masterData,
            PlatformApi platform,
            JdbcClient jdbc,
            Clock clock) {
        this.returns = returns;
        this.balances = balances;
        this.masterData = masterData;
        this.platform = platform;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public String sourceDocType() {
        return SalesReturned.DOCUMENT_TYPE;
    }

    @Override
    public MoveType moveType() {
        return MoveType.SALES_RETURN;
    }

    @Override
    public SourceDraft draft(UUID sourceDocId) {
        SalesReturn salesReturn = open(returns.findById(sourceDocId).orElseThrow(() -> notFound(sourceDocId)));
        List<SourceDraft.Line> lines = new ArrayList<>();
        for (ReceivableLine line : balances.receivableLines(sourceDocId)) {
            ItemInfo item = masterData.item(line.itemId()).orElseThrow();
            lines.add(new SourceDraft.Line(
                    line.id(), line.itemId(), item.baseUomId(), line.remaining(), line.unitCost()));
        }
        return new SourceDraft(
                Objects.requireNonNull(salesReturn.getWarehouseId(), "warehouseId"),
                StockPartnerType.CUSTOMER,
                salesReturn.getCustomerId(),
                lines,
                new SourceDraft.Origin(
                        Objects.requireNonNull(salesReturn.getDocNo(), "docNo"), salesReturn.getOrgUnitId()));
    }

    @Override
    public List<PendingSource> pending(Collection<UUID> warehouseIds, int limit) {
        return jdbc.sql("""
                        select h.id, h.doc_no, h.warehouse_id, h.customer_id, count(*) as open_lines
                        from sal.sales_return h join sal.sales_return_line l on l.sales_return_id = h.id
                        where h.kind = 'RETURN' and h.status in ('APPROVED', 'POSTED') and h.cancelled_at is null
                          and h.reversal_of_id is null and h.warehouse_id in (:warehouses)
                          and l.quantity > coalesce((select sum(g.base_quantity) from sal.return_receipt_line g
                                                     where g.sales_return_line_id = l.id and not g.reversed), 0)
                        group by h.id order by h.doc_date, h.doc_no limit :limit
                        """)
                .param("warehouses", warehouseIds)
                .param("limit", limit)
                .query((rs, row) -> new PendingSource(
                        rs.getObject("id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getObject("warehouse_id", UUID.class),
                        StockPartnerType.CUSTOMER,
                        rs.getObject("customer_id", UUID.class),
                        null,
                        rs.getInt("open_lines")))
                .list();
    }

    @Override
    public void check(StockMoveView move, CheckPhase phase) {
        SalesReturn salesReturn = open(locked(move.sourceDocId()));
        if (move.reversalOfId() != null) {
            return;
        }
        List<FieldViolation> violations = new ArrayList<>();
        if (!move.warehouseId().equals(salesReturn.getWarehouseId())) {
            violations.add(new FieldViolation("warehouseId", "Kho nhận phải là kho của chứng từ trả lại."));
        }
        Map<UUID, ReceivableLine> lines = new HashMap<>();
        for (ReceivableLine line : balances.receivableLines(move.sourceDocId())) {
            lines.put(line.id(), line);
        }
        Map<UUID, BigDecimal> requested = new HashMap<>();
        for (int i = 0; i < move.lines().size(); i++) {
            StockMoveView.Line line = move.lines().get(i);
            ReceivableLine source = lines.get(line.sourceLineId());
            if (source == null || !source.itemId().equals(line.itemId())) {
                violations.add(new FieldViolation(
                        "lines[" + i + "].sourceLineId", "Dòng phiếu không trỏ đúng dòng của chứng từ trả lại."));
                continue;
            }
            requested.merge(source.id(), line.baseQuantity().add(line.rejectedBaseQuantity()), BigDecimal::add);
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    SalesErrorCode.REFERENCE_INVALID, "Phiếu nhập không khớp chứng từ trả lại.", violations);
        }
        requested.forEach((id, quantity) -> {
            ReceivableLine source = Objects.requireNonNull(lines.get(id), "line");
            if (quantity.compareTo(source.remaining()) > 0) {
                violations.add(new FieldViolation(
                        "lines",
                        "Dòng " + source.lineNo() + " của chứng từ trả lại chỉ còn "
                                + source.remaining().stripTrailingZeros().toPlainString()
                                + " (đơn vị cơ sở) chưa về kho."));
            }
        });
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    SalesErrorCode.RETURN_RECEIPT_EXCEEDS, "Số nhập vượt số trả lại chưa về kho.", violations);
        }
    }

    @Override
    public void posted(StockMoveView move, List<PostedLine> lines) {
        SalesReturn salesReturn = locked(move.sourceDocId());
        for (PostedLine posted : lines) {
            jdbc.sql("""
                            insert into sal.return_receipt_line
                                (id, tenant_id, sales_return_id, sales_return_line_id, stock_move_id, stock_move_line_id,
                                 base_quantity, cost_amount, reversed, created_at, created_by)
                            values (:id, :tenant, :return, :line, :move, :moveLine, :quantity, :cost, false, :now, :user)
                            """)
                    .param("id", Ids.newId())
                    .param("tenant", TenantContext.requireTenantId())
                    .param("return", salesReturn.requireId())
                    .param("line", Objects.requireNonNull(posted.sourceLineId(), "sourceLineId"))
                    .param("move", move.id())
                    .param("moveLine", posted.lineId())
                    .param("quantity", posted.baseQuantity())
                    .param("cost", posted.amount())
                    .param("now", Timestamp.from(clock.instant()))
                    .param("user", TenantContext.currentUserId().orElse(TenantContext.SYSTEM_USER_ID))
                    .update();
        }
        publish(SalesReturnReceived.EVENT_TYPE, move, salesReturn, lines);
    }

    @Override
    public void reversed(StockMoveView reversal, List<PostedLine> lines) {
        SalesReturn salesReturn = locked(reversal.sourceDocId());
        jdbc.sql("update sal.return_receipt_line set reversed = true where stock_move_id = :move")
                .param("move", Objects.requireNonNull(reversal.reversalOfId(), "reversalOfId"))
                .update();
        publish(SalesReturnReceived.EVENT_TYPE_REVERSAL, reversal, salesReturn, lines);
    }

    private void publish(String eventType, StockMoveView move, SalesReturn salesReturn, List<PostedLine> lines) {
        Map<String, BigDecimal> byGroup = new HashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        for (PostedLine posted : lines) {
            byGroup.merge(posted.accountingGroup().name(), posted.amount(), BigDecimal::add);
            total = total.add(posted.amount());
        }
        UUID id = salesReturn.requireId();
        platform.publish(
                eventType,
                SalesReturnService.TOPIC,
                id,
                new SalesReturnReceived(
                        move.documentType(),
                        move.id(),
                        move.docNo(),
                        move.docDate(),
                        masterData
                                .warehouse(move.warehouseId())
                                .orElseThrow(() -> new IllegalStateException("Không có kho " + move.warehouseId()))
                                .orgUnitId(),
                        salesReturn.getCustomerId(),
                        id,
                        GroupAmounts.of(byGroup),
                        Amounts.vnd(total)));
        platform.notifyChange(SalesReturnService.TOPIC, id);
    }

    private SalesReturn locked(UUID id) {
        return returns.findForUpdate(id).orElseThrow(() -> notFound(id));
    }

    private static SalesReturn open(SalesReturn salesReturn) {
        if (salesReturn.getKind() != SalesReturnKind.RETURN
                || salesReturn.getCancelledAt() != null
                || (salesReturn.getStatus() != DocumentStatus.APPROVED
                        && salesReturn.getStatus() != DocumentStatus.POSTED)) {
            throw new BusinessException(
                    SalesErrorCode.RETURN_NOT_OPEN,
                    "Chỉ nhập kho được từ chứng từ trả lại hàng đã duyệt, chưa hủy (giảm giá không có hàng về).");
        }
        return salesReturn;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ trả lại " + id);
    }
}
