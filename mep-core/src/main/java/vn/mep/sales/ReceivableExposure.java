package vn.mep.sales;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Cổng đọc công nợ phải thu để kiểm hạn mức công nợ của đơn bán (ADR 0047, đảo phụ thuộc): {@code sales} khai, {@code accounting}
 * cài (đọc {@code acc.open_item}), vì {@code accounting} đã phụ thuộc {@code sales :: events} nên {@code sales} không gọi
 * {@code AccountingApi} được. Đúng một bean.
 */
public interface ReceivableExposure {

    /**
     * Tổng số còn mở của các khoản mở tài khoản cấp 1 131 của khách hàng (Nợ trừ Có, VND; âm khi khách trả trước nhiều hơn số
     * nợ), trong transaction của người gọi, không khóa: khoản mở chỉ đổi theo bút toán, kiểm hạn mức đọc số đã commit.
     */
    BigDecimal openReceivable(UUID customerId);
}
