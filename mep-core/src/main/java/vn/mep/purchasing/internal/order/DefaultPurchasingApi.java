package vn.mep.purchasing.internal.order;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.purchasing.PurchasingApi;
import vn.mep.purchasing.internal.requisition.RequisitionService;

/** Cài đặt {@link PurchasingApi}. */
@Service
class DefaultPurchasingApi implements PurchasingApi {

    private final JdbcClient jdbc;
    private final MasterDataApi masterData;
    private final RequisitionService requisitions;

    DefaultPurchasingApi(JdbcClient jdbc, MasterDataApi masterData, RequisitionService requisitions) {
        this.jdbc = jdbc;
        this.masterData = masterData;
        this.requisitions = requisitions;
    }

    private record RequestedLine(UUID itemId, UUID uomId, LocalDate needDate, BigDecimal quantity) {}

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<IncomingSupply> incomingSupply(LocalDate today) {
        List<IncomingSupply> supplies = new ArrayList<>(jdbc.sql("""
                        select l.item_id, l.expected_date,
                            sum(l.base_quantity - l.received_quantity - l.rejected_quantity) as quantity
                        from pur.purchase_order_line l join pur.purchase_order o on o.id = l.purchase_order_id
                        where o.closed_at is null and l.base_quantity > l.received_quantity + l.rejected_quantity
                        group by l.item_id, l.expected_date
                        """)
                .query((rs, row) -> new IncomingSupply(
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("expected_date", LocalDate.class),
                        rs.getBigDecimal("quantity")))
                .list());
        List<RequestedLine> requested = jdbc.sql("""
                        select l.item_id, l.uom_id, l.need_date, sum(l.quantity) as quantity
                        from pur.requisition_line l
                        where l.need_date >= :today
                            and not exists (select 1 from pur.purchase_order o where o.requisition_id = l.requisition_id)
                        group by l.item_id, l.uom_id, l.need_date
                        """)
                .param("today", today)
                .query((rs, row) -> new RequestedLine(
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("uom_id", UUID.class),
                        rs.getObject("need_date", LocalDate.class),
                        rs.getBigDecimal("quantity")))
                .list();
        for (RequestedLine line : requested) {
            masterData
                    .uomFactor(line.itemId(), line.uomId())
                    .ifPresent(factor -> supplies.add(new IncomingSupply(
                            line.itemId(),
                            line.needDate(),
                            Amounts.quantity(line.quantity().multiply(factor)))));
        }
        return supplies;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ServiceInvoiceLine> serviceInvoiceLine(String docNo, int lineNo) {
        // Khóa bằng câu lệnh riêng: câu đọc sau đó mới thấy phiếu đảo vừa được duyệt trong lúc chờ khóa.
        jdbc.sql("select 1 from pur.supplier_invoice where doc_no = :docNo for share")
                .param("docNo", docNo)
                .query(Integer.class)
                .optional();
        return jdbc.sql("""
                        select l.id, i.doc_no, l.line_no, i.doc_date, l.description, l.expense_account, l.amount, i.status = 'POSTED' as posted,
                            exists (select 1 from pur.supplier_invoice r where r.reversal_of_id = i.id
                                and r.status in ('APPROVED', 'POSTED')) as reversed
                        from pur.supplier_invoice i join pur.supplier_invoice_service_line l on l.supplier_invoice_id = i.id
                        where i.doc_no = :docNo and l.line_no = :lineNo and l.purpose = 'EXPENSE' and i.reversal_of_id is null
                        """)
                .param("docNo", docNo)
                .param("lineNo", lineNo)
                .query((rs, row) -> new ServiceInvoiceLine(
                        rs.getObject("id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getInt("line_no"),
                        rs.getObject("doc_date", LocalDate.class),
                        rs.getString("description"),
                        rs.getString("expense_account"),
                        rs.getBigDecimal("amount"),
                        rs.getBoolean("posted"),
                        rs.getBoolean("reversed")))
                .optional();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID createRequisition(
            UUID orgUnitId, LocalDate docDate, String description, List<RequisitionLineDraft> lines) {
        return requisitions
                .create(new RequisitionService.RequisitionContent(
                        orgUnitId,
                        docDate,
                        description,
                        lines.stream()
                                .map(line -> new RequisitionService.LineInput(
                                        line.itemId(), line.uomId(), line.quantity(), line.needDate(), line.note()))
                                .toList()))
                .requireId();
    }
}
