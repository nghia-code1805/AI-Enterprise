package vn.mep.purchasing.internal.supplierinvoice;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.InventoryApi;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.purchasing.events.SupplierInvoiceRecorded;
import vn.mep.purchasing.internal.ValueChange;

/**
 * Chênh lệch giá của hóa đơn hàng hóa: chia vào tồn và hàng đã xuất qua {@code InventoryApi.adjustCost}, ghi phần chia vào dòng hóa đơn bằng
 * JDBC (không thành "sửa dòng" trong lịch sử). Phiếu đảo chia ngược theo số còn tồn lúc đảo (ADR 0068).
 */
@Component
class InvoiceCosts {

    private final InventoryApi inventory;
    private final MasterDataApi masterData;
    private final JdbcClient jdbc;

    InvoiceCosts(InventoryApi inventory, MasterDataApi masterData, JdbcClient jdbc) {
        this.inventory = inventory;
        this.masterData = masterData;
        this.jdbc = jdbc;
    }

    /** Chia chênh lệch của {@code invoice} vừa duyệt đủ cấp; phiếu đảo thì đổi dấu. Người gọi nạp lại hóa đơn sau đó. */
    @Transactional(propagation = Propagation.MANDATORY)
    ValueChange adjust(SupplierInvoice invoice) {
        boolean reversal = invoice.getReversalOfId() != null;
        List<InventoryApi.CostAdjustment> adjustments = new ArrayList<>();
        for (SupplierInvoiceLine line : invoice.sortedLines()) {
            BigDecimal delta = line.content().delta();
            if (delta.signum() != 0) {
                adjustments.add(new InventoryApi.CostAdjustment(
                        line.requireId(), line.getStockMoveLineId(), reversal ? delta.negate() : delta));
            }
        }
        List<InventoryApi.CostAdjusted> adjusted = adjustments.isEmpty()
                ? List.of()
                : inventory.adjustCost(
                        SupplierInvoiceRecorded.DOCUMENT_TYPE, invoice.requireId(), invoice.getDocDate(), adjustments);
        Map<UUID, InventoryApi.CostAdjusted> byLine = new HashMap<>();
        adjusted.forEach(result -> byLine.put(result.sourceLineId(), result));
        for (SupplierInvoiceLine line : invoice.sortedLines()) {
            InventoryApi.CostAdjusted result = byLine.get(line.requireId());
            jdbc.sql("""
                            update pur.supplier_invoice_line set stock_adjustment = :stock, issued_adjustment = :issued
                            where id = :id
                            """)
                    .param("stock", result == null ? BigDecimal.ZERO : result.stockAmount())
                    .param("issued", result == null ? BigDecimal.ZERO : result.issuedAmount())
                    .param("id", line.requireId())
                    .update();
        }
        return ValueChange.of(adjusted);
    }

    /** Phần chia đã ghi của một hóa đơn đã ghi sổ. */
    @Transactional(propagation = Propagation.MANDATORY)
    ValueChange recorded(SupplierInvoice invoice) {
        ValueChange total = ValueChange.NONE;
        for (SupplierInvoiceLine line : invoice.sortedLines()) {
            BigDecimal stock = line.getStockAdjustment();
            BigDecimal issued = line.getIssuedAdjustment();
            if (stock == null || issued == null || (stock.signum() == 0 && issued.signum() == 0)) {
                continue;
            }
            String group = masterData
                    .item(line.getItemId())
                    .orElseThrow(() -> new IllegalStateException("Không có mặt hàng " + line.getItemId() + "."))
                    .accountingGroup()
                    .name();
            total = total.plus(ValueChange.of(group, stock, issued));
        }
        return total;
    }
}
