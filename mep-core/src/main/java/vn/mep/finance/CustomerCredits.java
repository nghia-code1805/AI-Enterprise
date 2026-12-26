package vn.mep.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Cổng đọc số doanh nghiệp đang nợ khách hàng để lập phiếu chi trả lại tiền (ADR 0069, đảo phụ thuộc): {@code finance} khai, {@code accounting} cài từ
 * công nợ mở. Gọi trong transaction của người gọi, không khóa. Đúng một bean.
 */
public interface CustomerCredits {

    /** Các chứng từ còn số dư bên Có 131 của khách hàng, cũ trước. */
    List<Credit> creditsOf(UUID customerId);

    /** Tổng các khoản khách hàng còn nợ doanh nghiệp (bên Nợ 131), không trừ số dư bên Có. */
    BigDecimal debtOf(UUID customerId);

    /**
     * Một chứng từ còn số dư phải trả khách.
     *
     * @param docNo số chứng từ; trống khi chứng từ gồm nhiều khoản khác số (số dư đầu kỳ)
     */
    record Credit(String docType, UUID docId, @Nullable String docNo, LocalDate docDate, BigDecimal openAmount) {}
}
