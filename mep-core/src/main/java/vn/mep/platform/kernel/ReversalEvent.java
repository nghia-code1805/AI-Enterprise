package vn.mep.platform.kernel;

import java.util.UUID;

/**
 * Sự kiện của một chứng từ đảo (ADR 0067). Bộ hạch toán không tra quy tắc: nó tìm bút toán của chứng từ gốc rồi ghi đúng ảnh đổi bên,
 * nên quy tắc đổi sau ngày ghi chứng từ gốc không làm lệch. {@link #documentType()} là loại chung của chứng từ đảo và chứng từ gốc.
 */
public interface ReversalEvent extends PostableEvent {

    /** Id chứng từ gốc đã ghi sổ. */
    UUID reversedDocumentId();
}
