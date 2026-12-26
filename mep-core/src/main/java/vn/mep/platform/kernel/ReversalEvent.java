package vn.mep.platform.kernel;

import java.util.UUID;

/**
 * Sự kiện của một chứng từ đảo (ADR 0067). Bộ hạch toán không tra quy tắc: nó tìm bút toán của chứng từ gốc rồi ghi đúng ảnh đổi bên,
 * nên quy tắc đổi sau ngày ghi chứng từ gốc không làm lệch. {@link #documentType()} là loại chung của chứng từ đảo và chứng từ gốc.
 * <p>
 * Record có thêm thành phần {@code replacesOriginal = true} khi chứng từ nguồn không phải phiếu đảo mà là chứng từ <b>thay thế</b> chứng từ
 * gốc (ADR 0069): công nợ đã đóng của chứng từ gốc chuyển sang chứng từ thay thế, và bút toán này không đặt nó sang "Đã ghi sổ" (bút toán
 * của chính nó làm việc đó).
 */
public interface ReversalEvent extends PostableEvent {

    /** Id chứng từ gốc đã ghi sổ. */
    UUID reversedDocumentId();
}
