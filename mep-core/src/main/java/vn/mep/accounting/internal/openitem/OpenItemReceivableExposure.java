package vn.mep.accounting.internal.openitem;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.sales.ReceivableExposure;

/**
 * Cài cổng {@link ReceivableExposure} của {@code sales} (ADR 0047, đảo phụ thuộc): công nợ phải thu còn mở của khách hàng đọc từ
 * {@code acc.open_item} tài khoản cấp 1 131, Nợ trừ Có, mọi ngày phát sinh. Không khóa: khoản mở chỉ đổi khi ghi sổ, còn đơn bán
 * kiểm hạn mức dưới khóa advisory theo khách hàng nên hai đơn đồng thời không cùng lọt.
 */
@Component
class OpenItemReceivableExposure implements ReceivableExposure {

    private final JdbcClient jdbc;

    OpenItemReceivableExposure(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal openReceivable(UUID customerId) {
        return jdbc.sql("""
                        select coalesce(sum(case side when 'DEBIT' then open_amount else -open_amount end), 0)
                        from acc.open_item
                        where partner_type = 'CUSTOMER' and partner_id = :customer and system_code = '131'
                        """)
                .param("customer", customerId)
                .query(BigDecimal.class)
                .single();
    }
}
