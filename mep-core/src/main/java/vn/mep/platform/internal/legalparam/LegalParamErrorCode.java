package vn.mep.platform.internal.legalparam;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của tham số pháp lý (nhóm {@code PLT}, ADR 0027). Danh mục đầy đủ ở {@code docs/api/ma-loi.md};
 * {@code ErrorCodeCatalogTest} chặn lệch giữa enum và tài liệu theo cả hai chiều.
 */
public enum LegalParamErrorCode implements ErrorCode {

    /** Khóa (và vùng) không có tham số hiệu lực ở ngày tra: dữ liệu cấu hình thiếu, không phải lỗi của người gọi. */
    LEGAL_PARAM_NOT_FOUND("MEP-PLT-LEGAL-PARAM-NOT-FOUND", 422, "Chưa có tham số pháp lý có hiệu lực ở ngày này"),

    /** Dòng mới đổi đơn vị so với các dòng đã có của khóa (dễ nhập nhầm từ phần trăm sang đồng). */
    LEGAL_PARAM_UNIT_MISMATCH("MEP-PLT-LEGAL-PARAM-UNIT-MISMATCH", 409, "Đơn vị khác với các dòng đã có của khóa này");

    private final String code;
    private final int httpStatus;
    private final String title;

    LegalParamErrorCode(String code, int httpStatus, String title) {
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
