package vn.mep.sales.internal.pricelist;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tra giá gợi ý cho một dòng (thiết kế GĐ 2 mục 6.1): bảng giá {@code ACTIVE} của khách hàng còn hiệu lực ở ngày chứng từ, không
 * có thì bảng chung; nhiều bảng cùng loại chồng ngày thì bảng có {@code valid_from} lớn nhất (cùng ngày thì bảng tạo sau). Không
 * kiểm quyền: service báo giá và đơn bán gọi sau khi đã kiểm quyền của nó; API xem giá gợi ý ở {@link PriceListService}.
 */
@Component
public class PriceLookup {

    private final JdbcClient jdbc;

    PriceLookup(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Giá gợi ý và bảng giá cho ra giá đó. */
    public record SuggestedPrice(UUID priceListId, String priceListCode, BigDecimal unitPrice) {}

    @Transactional(readOnly = true)
    public Optional<SuggestedPrice> suggested(@Nullable UUID customerId, UUID itemId, UUID uomId, LocalDate date) {
        String customerFilter =
                customerId == null ? "p.customer_id is null" : "(p.customer_id = :customer or p.customer_id is null)";
        JdbcClient.StatementSpec spec = jdbc.sql("""
                        select p.id, p.code, l.unit_price
                        from sal.price_list_line l
                        join sal.price_list p on p.id = l.price_list_id
                        where p.status = 'ACTIVE' and l.item_id = :item and l.uom_id = :uom
                          and p.valid_from <= :date and (p.valid_to is null or p.valid_to >= :date)
                          and %s
                        order by (p.customer_id is null), p.valid_from desc, p.id desc
                        limit 1
                        """.formatted(customerFilter))
                .param("item", itemId)
                .param("uom", uomId)
                .param("date", date);
        if (customerId != null) {
            spec = spec.param("customer", customerId);
        }
        return spec.query((rs, row) -> new SuggestedPrice(
                        rs.getObject("id", UUID.class), rs.getString("code"), rs.getBigDecimal("unit_price")))
                .optional();
    }
}
