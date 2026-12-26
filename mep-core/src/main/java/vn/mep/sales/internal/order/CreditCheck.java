package vn.mep.sales.internal.order;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.sales.ReceivableExposure;

/**
 * Mức dùng hạn mức công nợ của khách hàng khi kiểm một đơn bán (ADR 0047, thiết kế GĐ 2 mục 6.3):
 *
 * <pre>dư nợ phải thu (khoản mở 131) + hóa đơn bán đã duyệt chưa hạch toán, chưa hủy
 * + phần chưa lập hóa đơn của các đơn bán khác đã duyệt + tổng sau thuế của chính đơn</pre>
 *
 * Phần chưa lập hóa đơn của một dòng = (thành tiền + thuế) × (số cam kết − số đã lập hóa đơn) / số lượng cơ sở, số cam kết là số
 * lượng cơ sở của dòng, hoặc số đã giao khi đơn đã đóng (phần đóng không giao nữa, phần đã giao vẫn chờ hóa đơn). Người gọi giữ
 * khóa {@code SalesLocks.customer} trước khi gọi, trong transaction đang chạy; đọc số đã commit nên đơn vừa duyệt ở transaction
 * trước (cùng khóa) đã được tính.
 */
@Component
class CreditCheck {

    private final JdbcClient jdbc;
    private final ReceivableExposure receivables;
    private final MasterDataApi masterData;

    CreditCheck(JdbcClient jdbc, ReceivableExposure receivables, MasterDataApi masterData) {
        this.jdbc = jdbc;
        this.receivables = receivables;
        this.masterData = masterData;
    }

    /** Hạn mức, mức dùng (gồm đơn đang kiểm) và có vượt không. */
    record Result(BigDecimal limit, BigDecimal exposure) {

        boolean exceeded() {
            return exposure.compareTo(limit) > 0;
        }
    }

    private record OpenLine(
            BigDecimal amount,
            BigDecimal vatAmount,
            BigDecimal baseQuantity,
            BigDecimal deliveredQuantity,
            BigDecimal invoicedQuantity,
            boolean closed) {}

    Result evaluate(UUID customerId, UUID orderId, BigDecimal orderTotal) {
        BigDecimal limit = masterData.customerCreditLimit(customerId).orElse(BigDecimal.ZERO);
        List<OpenLine> others = jdbc.sql("""
                        select l.amount, l.vat_amount, l.base_quantity, l.delivered_quantity, l.invoiced_quantity,
                               o.closed_at is not null as closed
                        from sal.sales_order_line l
                        join sal.sales_order o on o.id = l.sales_order_id
                        where o.customer_id = :customer and o.status = 'APPROVED' and o.id <> :self
                        """)
                .param("customer", customerId)
                .param("self", orderId)
                .query((rs, row) -> new OpenLine(
                        rs.getBigDecimal("amount"),
                        rs.getBigDecimal("vat_amount"),
                        rs.getBigDecimal("base_quantity"),
                        rs.getBigDecimal("delivered_quantity"),
                        rs.getBigDecimal("invoiced_quantity"),
                        rs.getBoolean("closed")))
                .list();
        BigDecimal uninvoiced = BigDecimal.ZERO;
        for (OpenLine line : others) {
            BigDecimal committed = line.closed() ? line.deliveredQuantity() : line.baseQuantity();
            BigDecimal open = committed.subtract(line.invoicedQuantity());
            if (open.signum() <= 0) {
                continue;
            }
            uninvoiced = uninvoiced.add(Amounts.divide(
                    line.amount().add(line.vatAmount()).multiply(open), line.baseQuantity(), Amounts.VND_SCALE));
        }
        // Hóa đơn đã duyệt mà chưa hạch toán (chờ phát hành hóa đơn điện tử, ADR 0049) đã rời phần chưa lập hóa đơn của
        // đơn nhưng
        // chưa thành khoản mở 131. Đọc theo đúng chiều nợ di chuyển (đơn → hóa đơn → 131), nên khoản đang chuyển giữa
        // hai câu
        // truy vấn có thể bị tính hai lần chứ không bao giờ bị sót.
        // Hóa đơn thay thế chỉ thêm phần lớn hơn hóa đơn cũ, vì hóa đơn cũ còn nguyên ở 131 cho tới lúc đó (ADR 0069).
        BigDecimal unposted = jdbc.sql("""
                        select coalesce(sum(greatest(i.total_amount - coalesce(o.total_amount, 0), 0)), 0)
                        from sal.invoice i left join sal.invoice o on o.id = i.replaces_id
                        where i.customer_id = :customer and i.status = 'APPROVED' and i.cancelled_at is null
                        """)
                .param("customer", customerId)
                .query(BigDecimal.class)
                .single();
        BigDecimal exposure = Amounts.vnd(receivables
                .openReceivable(customerId)
                .add(unposted)
                .add(uninvoiced)
                .add(orderTotal));
        return new Result(Amounts.vnd(limit), exposure);
    }
}
