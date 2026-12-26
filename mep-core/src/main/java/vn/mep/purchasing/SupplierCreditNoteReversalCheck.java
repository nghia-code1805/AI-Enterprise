package vn.mep.purchasing;

import java.util.List;
import java.util.UUID;

/**
 * Cổng hỏi "chứng từ giảm công nợ này đảo được chưa" (ADR 0068, đảo phụ thuộc), cùng cách với {@link SupplierInvoiceReversalCheck}:
 * {@code accounting} trả lời khoản nợ âm do nó sinh ra đã được khớp tay, bù trừ hay hoàn tiền chưa.
 */
public interface SupplierCreditNoteReversalCheck {

    /** Lý do chưa đảo được, mỗi lý do một câu nêu việc phải làm trước; rỗng là được. Gọi trong transaction của người gọi. */
    List<String> problemsOf(UUID creditNoteId);
}
