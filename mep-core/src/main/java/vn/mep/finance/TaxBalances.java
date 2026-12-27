package vn.mep.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Cổng đọc số thuế còn phải nộp để lập phiếu chi nộp thuế (ADR 0071, đảo phụ thuộc): {@code finance} khai, {@code accounting} cài từ sổ cái. Tính cho
 * cả doanh nghiệp, gọi trong transaction của người gọi, không khóa. Đúng một bean.
 */
public interface TaxBalances {

    /**
     * Từng tài khoản thuế (333) theo số hiệu: số dư Có tới hết {@code periodEnd} trừ số các phiếu chi đã ghi sổ nộp sau ngày đó. Số âm là đã nộp
     * thừa; tài khoản không còn gì thì không có trong danh sách.
     */
    List<Due> duesAt(LocalDate periodEnd);

    /** Thuế GTGT đầu vào chưa khấu trừ tới hết {@code periodEnd} trong khi kỳ còn thuế đầu ra; 0 khi không có. */
    BigDecimal undeductedVat(LocalDate periodEnd);

    record Due(String accountCode, BigDecimal amount) {}
}
