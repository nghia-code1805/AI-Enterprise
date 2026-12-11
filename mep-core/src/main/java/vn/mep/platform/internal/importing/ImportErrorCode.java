package vn.mep.platform.internal.importing;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của nhập danh mục hàng loạt (nhóm {@code PLT}, ADR 0030). Danh mục đầy đủ ở {@code docs/api/ma-loi.md};
 * {@code ErrorCodeCatalogTest} chặn lệch giữa enum và tài liệu theo cả hai chiều.
 */
public enum ImportErrorCode implements ErrorCode {

    /** Loại danh mục không có trong danh sách nhập được. */
    IMPORT_UNKNOWN_KIND("MEP-PLT-IMPORT-UNKNOWN-KIND", 400, "Loại danh mục không nhập hàng loạt được"),

    /** Tệp không đọc được hoặc sai cấu trúc (định dạng, mã hóa, tiêu đề, quá nhiều dòng). */
    IMPORT_FILE_INVALID("MEP-PLT-IMPORT-FILE-INVALID", 400, "Tệp nhập không hợp lệ"),

    /** Tệp này (cùng nội dung) đã được nạp và còn hiệu lực. */
    IMPORT_DUPLICATE_FILE("MEP-PLT-IMPORT-DUPLICATE-FILE", 409, "Tệp này đã được nạp trước đó"),

    /** Lô còn dòng lỗi nên chưa ghi chính thức được. */
    IMPORT_HAS_ERRORS("MEP-PLT-IMPORT-HAS-ERRORS", 409, "Lô nhập còn dòng lỗi"),

    /** Lô không còn ở vùng tạm (đã ghi hoặc đã hủy). */
    IMPORT_NOT_STAGED("MEP-PLT-IMPORT-NOT-STAGED", 409, "Lô nhập không còn ở vùng tạm"),

    /** Doanh nghiệp đang có quá nhiều lô chưa ghi hoặc hủy. */
    IMPORT_TOO_MANY_OPEN("MEP-PLT-IMPORT-TOO-MANY-OPEN", 422, "Quá nhiều lô nhập đang chờ ghi");

    private final String code;
    private final int httpStatus;
    private final String title;

    ImportErrorCode(String code, int httpStatus, String title) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.title = title;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public int httpStatus() {
        return httpStatus;
    }

    @Override
    public String title() {
        return title;
    }
}
