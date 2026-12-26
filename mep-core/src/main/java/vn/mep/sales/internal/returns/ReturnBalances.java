package vn.mep.sales.internal.returns;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.Amounts;

/**
 * Phần còn lại của từng dòng hóa đơn sau các chứng từ trả lại, giảm giá đã duyệt, và phần đã về kho của từng dòng trả lại. Đọc mới bằng
 * JDBC; người gọi giữ khóa của hóa đơn (lúc duyệt) hoặc của chứng từ trả lại (lúc nhập kho).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class ReturnBalances {

    private final JdbcClient jdbc;

    ReturnBalances(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Một dòng hóa đơn và phần còn trả lại hoặc giảm được. */
    record InvoiceLine(
            UUID id,
            int lineNo,
            UUID itemId,
            String vatCategory,
            BigDecimal vatRate,
            BigDecimal remainingQuantity,
            BigDecimal remainingAmount,
            BigDecimal remainingVat) {

        /** Trả {@code quantity}: chia phần còn lại theo số lượng, nên lần trả hết nhận đúng phần còn lại. */
        SalesReturnLine.Content returned(BigDecimal quantity) {
            return new SalesReturnLine.Content(
                    id, itemId, quantity, share(remainingAmount, quantity), vatRate, share(remainingVat, quantity));
        }

        /** Giảm {@code amount}: thuế theo thuế suất gốc, không quá phần thuế còn lại; giảm hết thì hết thuế. */
        SalesReturnLine.Content reduced(BigDecimal amount) {
            BigDecimal vat = amount.compareTo(remainingAmount) == 0
                    ? remainingVat
                    : Amounts.vndPercentOf(amount, vatRate).min(remainingVat);
            return new SalesReturnLine.Content(id, itemId, null, amount, vatRate, vat);
        }

        private BigDecimal share(BigDecimal remaining, BigDecimal quantity) {
            return Amounts.divide(remaining.multiply(quantity), remainingQuantity, Amounts.VND_SCALE);
        }
    }

    /** Một dòng trả lại, giá vốn của lần giao gốc và phần đã về kho. */
    record ReceivableLine(
            UUID id,
            int lineNo,
            UUID itemId,
            BigDecimal quantity,
            BigDecimal received,
            BigDecimal deliveredQuantity,
            BigDecimal deliveredCost) {

        BigDecimal remaining() {
            return quantity.subtract(received);
        }

        /** Giá vốn một đơn vị cơ sở của lần giao gốc. */
        BigDecimal unitCost() {
            return Amounts.divide(deliveredCost, deliveredQuantity, Amounts.UNIT_PRICE_SCALE);
        }
    }

    /** @param self chứng từ đang xét, không tính vào phần đã trả */
    List<InvoiceLine> invoiceLines(UUID invoiceId, @Nullable UUID self) {
        return jdbc.sql("""
                        select l.id, l.line_no, l.item_id, l.vat_category, l.vat_rate,
                               l.quantity - coalesce(r.quantity, 0) as quantity,
                               l.amount - coalesce(r.amount, 0) as amount,
                               l.vat_amount - coalesce(r.vat_amount, 0) as vat_amount
                        from sal.invoice_line l
                        left join (
                            select rl.invoice_line_id, sum(rl.quantity) as quantity, sum(rl.amount) as amount,
                                   sum(rl.vat_amount) as vat_amount
                            from sal.sales_return_line rl join sal.sales_return h on h.id = rl.sales_return_id
                            where h.invoice_id = :invoice and h.status in ('APPROVED', 'POSTED')
                              and h.cancelled_at is null
                              and (cast(:self as uuid) is null or h.id <> cast(:self as uuid))
                            group by rl.invoice_line_id) r on r.invoice_line_id = l.id
                        where l.invoice_id = :invoice order by l.line_no
                        """)
                .param("invoice", invoiceId)
                .param("self", self)
                .query((rs, row) -> new InvoiceLine(
                        rs.getObject("id", UUID.class),
                        rs.getInt("line_no"),
                        rs.getObject("item_id", UUID.class),
                        rs.getString("vat_category"),
                        rs.getBigDecimal("vat_rate"),
                        rs.getBigDecimal("quantity"),
                        rs.getBigDecimal("amount"),
                        rs.getBigDecimal("vat_amount")))
                .list();
    }

    /** Còn hàng của chứng từ này đã về kho mà phiếu nhập chưa đảo. */
    boolean hasReceipts(UUID salesReturnId) {
        return jdbc.sql(
                        "select exists (select 1 from sal.return_receipt_line where sales_return_id = :id and not reversed)")
                .param("id", salesReturnId)
                .query(Boolean.class)
                .single();
    }

    List<ReceivableLine> receivableLines(UUID salesReturnId) {
        return jdbc.sql("""
                        select l.id, l.line_no, l.item_id, l.quantity, d.base_quantity, d.cost_amount,
                               coalesce((select sum(g.base_quantity) from sal.return_receipt_line g
                                          where g.sales_return_line_id = l.id and not g.reversed), 0) as received
                        from sal.sales_return_line l
                        join sal.invoice_line i on i.id = l.invoice_line_id
                        join sal.delivery_line d on d.id = i.delivery_line_id
                        where l.sales_return_id = :id and l.quantity is not null order by l.line_no
                        """)
                .param("id", salesReturnId)
                .query((rs, row) -> new ReceivableLine(
                        rs.getObject("id", UUID.class),
                        rs.getInt("line_no"),
                        rs.getObject("item_id", UUID.class),
                        rs.getBigDecimal("quantity"),
                        rs.getBigDecimal("received"),
                        rs.getBigDecimal("base_quantity"),
                        rs.getBigDecimal("cost_amount")))
                .list();
    }
}
