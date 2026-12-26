package vn.mep.sales;

import java.util.List;
import java.util.UUID;

/**
 * Cổng hỏi "hóa đơn bán này thay thế được chưa" (ADR 0069, đảo phụ thuộc): {@code sales} khai, module nào giữ dữ liệu sinh ra từ hóa đơn
 * thì cài một bean ({@code accounting}: công nợ đang khớp tay hoặc bù trừ). Người dùng thấy lý do của mọi bean cùng một lần.
 */
public interface SalesInvoiceReplacementCheck {

    /**
     * Lý do chưa thay thế được, mỗi lý do một câu hoàn chỉnh nêu việc phải làm trước; rỗng là được. Gọi trong transaction của người gọi,
     * không khóa: bộ hạch toán kiểm lại dưới khóa lúc ghi sổ.
     */
    List<String> problemsOf(UUID invoiceId);
}
