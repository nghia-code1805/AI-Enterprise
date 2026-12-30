package vn.mep.platform;

import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.PrintedDocument;
import vn.mep.platform.kernel.PrintedFile;

/**
 * Dựng bản in PDF của chứng từ lúc bấm in, không lưu bản (ADR 0075). Module làm chủ chứng từ kiểm quyền xem, bỏ các cột người xem không được
 * thấy, rồi đưa nội dung vào đây.
 */
public interface DocumentPrinter {

    /**
     * Thêm vào nội dung số và ngày chứng từ, dòng báo bản nháp ở đầu mỗi trang khi chứng từ chưa được duyệt đủ cấp, và dòng ghi ai lập, ai duyệt
     * lúc nào khi đã duyệt. Gọi trong transaction đang đọc chứng từ.
     */
    PrintedFile print(DocumentEntity document, PrintedDocument content);
}
