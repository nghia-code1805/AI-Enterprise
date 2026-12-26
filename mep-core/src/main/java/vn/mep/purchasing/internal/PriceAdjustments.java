package vn.mep.purchasing.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.InventoryApi;
import vn.mep.masterdata.MasterDataApi;

/**
 * Chênh lệch giá của một chứng từ mua: chia vào tồn và hàng đã xuất qua {@code InventoryApi.adjustCost}, ghi phần chia vào dòng chứng từ
 * bằng JDBC (không thành "sửa dòng" trong lịch sử). Phiếu đảo chia ngược theo số còn tồn lúc đảo (ADR 0068).
 */
@Component
public class PriceAdjustments {

    private final InventoryApi inventory;
    private final MasterDataApi masterData;
    private final JdbcClient jdbc;

    PriceAdjustments(InventoryApi inventory, MasterDataApi masterData, JdbcClient jdbc) {
        this.inventory = inventory;
        this.masterData = masterData;
        this.jdbc = jdbc;
    }

    /** Bảng dòng chứng từ giữ phần chia. */
    public enum LineTable {
        SUPPLIER_INVOICE("pur.supplier_invoice_line"),
        SUPPLIER_CREDIT_NOTE("pur.supplier_credit_note_line"),
        LANDED_COST("pur.landed_cost_allocation");

        private final String table;

        LineTable(String table) {
            this.table = table;
        }
    }

    /**
     * Chênh lệch của một dòng chứng từ.
     *
     * @param lineId          dòng chứng từ
     * @param stockMoveLineId dòng phiếu nhập
     * @param delta           chênh lệch có dấu (VND)
     * @param quantity        số lượng gánh chênh lệch ({@code GoodsReceiptLine.adjustmentBase})
     */
    public record Part(UUID lineId, UUID stockMoveLineId, BigDecimal delta, BigDecimal quantity) {}

    /** Phần chia đã ghi trên một dòng của chứng từ đã ghi sổ; trống khi dòng không chia. */
    public record Recorded(
            UUID itemId,
            @Nullable BigDecimal stock,
            @Nullable BigDecimal issued) {}

    /** Chia chênh lệch của chứng từ vừa duyệt đủ cấp. Người gọi nạp lại chứng từ sau đó. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ValueChange apply(LineTable table, String documentType, UUID documentId, LocalDate date, List<Part> parts) {
        List<InventoryApi.CostAdjustment> adjustments = parts.stream()
                .filter(part -> part.delta().signum() != 0)
                .map(part -> new InventoryApi.CostAdjustment(
                        part.lineId(), part.stockMoveLineId(), part.delta(), part.quantity()))
                .toList();
        List<InventoryApi.CostAdjusted> adjusted =
                adjustments.isEmpty() ? List.of() : inventory.adjustCost(documentType, documentId, date, adjustments);
        Map<UUID, InventoryApi.CostAdjusted> byLine = new HashMap<>();
        adjusted.forEach(result -> byLine.put(result.sourceLineId(), result));
        for (Part part : parts) {
            InventoryApi.CostAdjusted result = byLine.get(part.lineId());
            jdbc.sql("update " + table.table
                            + " set stock_adjustment = :stock, issued_adjustment = :issued where id = :id")
                    .param("stock", result == null ? BigDecimal.ZERO : result.stockAmount())
                    .param("issued", result == null ? BigDecimal.ZERO : result.issuedAmount())
                    .param("id", part.lineId())
                    .update();
        }
        return ValueChange.of(adjusted);
    }

    /** Tổng phần chia đã ghi. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ValueChange recorded(List<Recorded> lines) {
        ValueChange total = ValueChange.NONE;
        for (Recorded line : lines) {
            BigDecimal stock = line.stock();
            BigDecimal issued = line.issued();
            if (stock == null || issued == null || (stock.signum() == 0 && issued.signum() == 0)) {
                continue;
            }
            String group = masterData
                    .item(line.itemId())
                    .orElseThrow(() -> new IllegalStateException("Không có mặt hàng " + line.itemId() + "."))
                    .accountingGroup()
                    .name();
            total = total.plus(ValueChange.of(group, stock, issued));
        }
        return total;
    }
}
