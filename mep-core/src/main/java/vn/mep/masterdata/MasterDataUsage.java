package vn.mep.masterdata;

import java.util.List;
import java.util.UUID;

/**
 * Cổng để module nghiệp vụ báo một bản ghi dữ liệu chủ đang được dùng (GĐ 2, thiết kế mục 2.6 và 2.7; ADR 0028). {@code masterdata}
 * khai, {@code inventory}, {@code purchasing}, {@code sales} cài (còn tồn, còn giữ hàng, còn đơn chưa đóng, còn phiếu nháp…), nên
 * chiều phụ thuộc vẫn là module nghiệp vụ → {@code masterdata}. Mỗi module một bean; không có bean nào thì không có lý do nào.
 * <p>
 * {@code masterdata} gọi mọi bean trong transaction của thao tác, sau khi đã khóa dòng dữ liệu chủ {@code FOR UPDATE}. Chứng từ chọn
 * dữ liệu chủ giữ khóa chia sẻ trên dòng đó (như chọn quỹ hay đơn vị tính), nên không có phiếu nào lọt vào giữa lúc kiểm và lúc
 * ngừng dùng. Cài đặt chỉ đọc, không khóa thêm và không ném lỗi nghiệp vụ.
 */
public interface MasterDataUsage {

    /**
     * Lý do bản ghi {@code id} loại {@code kind} không được làm thao tác {@code check}: mỗi lý do một câu tiếng Việt ngắn cho người
     * dùng (ví dụ "Còn tồn kho ở 2 kho"). Rỗng khi không có lý do.
     */
    List<String> usages(MasterDataKind kind, UUID id, UsageCheck check);

    /** Thao tác cần biết bản ghi có đang được dùng không. */
    enum UsageCheck {

        /** Ngừng dùng bản ghi ({@code INACTIVE}): chặn khi còn việc dở (tồn, giữ hàng, đơn chưa đóng, phiếu chưa ghi sổ). */
        DEACTIVATE,

        /**
         * Đổi nhóm hạch toán của mặt hàng: chặn khi mặt hàng đã có tồn hoặc đã có phiếu kho, vì giá trị tồn đã nằm ở tài khoản
         * của nhóm cũ (thiết kế mục 2.7).
         */
        CHANGE_ACCOUNTING_GROUP
    }
}
