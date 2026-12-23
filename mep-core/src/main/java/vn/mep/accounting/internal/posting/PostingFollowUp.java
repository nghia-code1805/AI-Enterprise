package vn.mep.accounting.internal.posting;

import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import vn.mep.platform.kernel.BusinessException;

/**
 * Việc kế toán làm thêm sau khi ghi bút toán của một loại sự kiện, <b>cùng transaction</b> (thiết kế GĐ 2 D-17): tạo thẻ chi phí chờ phân
 * bổ, thẻ tài sản cố định. Bút toán và thẻ cùng có hoặc cùng không. Mỗi mã sự kiện tối đa một bean (hai bean cùng mã thì lõi không khởi
 * động).
 */
public interface PostingFollowUp {

    /** Mã sự kiện, ví dụ {@code INV-OH}. */
    String eventCode();

    /**
     * Kiểm trước khi ghi bút toán, chỉ đọc. <b>Trả</b> lỗi nghiệp vụ chứ không ném (như {@code GeneralLedger.problemsOf}): ngoại lệ đi qua
     * proxy {@code @Transactional} đánh dấu cả transaction rollback, sự kiện sẽ không vào được hàng đợi lỗi.
     */
    Optional<BusinessException> problemsOf(PostingEnvelope envelope, JsonNode payload);

    /** Làm việc, sau khi bút toán đã ghi. Lỗi ở đây là lỗi kỹ thuật: cả lần hạch toán rollback và outbox thử lại. */
    void apply(PostingEnvelope envelope, JsonNode payload, UUID entryId);
}
