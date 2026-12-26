package vn.mep.purchasing;

import java.util.List;
import java.util.UUID;

/**
 * Cổng hỏi "hóa đơn mua này đảo được chưa" (ADR 0068, đảo phụ thuộc): {@code purchasing} khai, module nào giữ dữ liệu sinh ra từ hóa đơn thì
 * cài một bean ({@code accounting}: đã thanh toán, đã khấu hao; {@code maintenance}: dịch vụ gắn phiếu bảo trì). Người dùng thấy lý do của
 * mọi bean cùng một lần.
 */
public interface SupplierInvoiceReversalCheck {

    /**
     * Lý do chưa đảo được, mỗi lý do một câu hoàn chỉnh nêu việc phải làm trước; rỗng là được. Gọi trong transaction của người gọi, lúc
     * duyệt thì dòng hóa đơn đang bị khóa. Không nêu số tiền: người xem có thể thiếu quyền xem giá mua.
     */
    List<String> problemsOf(Invoice invoice);

    /** Hóa đơn gốc đã ghi sổ. */
    record Invoice(UUID id, String docNo) {}
}
