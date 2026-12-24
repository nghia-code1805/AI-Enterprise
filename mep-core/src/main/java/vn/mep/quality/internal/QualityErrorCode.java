package vn.mep.quality.internal;

import vn.mep.platform.kernel.ErrorCode;

/** Mã lỗi của chất lượng (nhóm {@code MEP-QMS-*}); mỗi mã một dòng ở {@code docs/api/ma-loi.md}. */
public enum QualityErrorCode implements ErrorCode {
    /** Tiêu chuẩn kiểm tra sai dạng hoặc tham chiếu (mặt hàng, cỡ mẫu, chỉ tiêu). */
    PLAN_INVALID("MEP-QMS-PLAN-INVALID", 422, "Tiêu chuẩn kiểm tra không hợp lệ"),

    /** Thao tác không hợp với trạng thái tiêu chuẩn: sửa bản đã đưa vào dùng, ngừng dùng bản nháp. */
    PLAN_INVALID_STATE("MEP-QMS-PLAN-INVALID-STATE", 409, "Trạng thái tiêu chuẩn không cho phép"),

    /** Phiếu kiểm tra sai nguồn, thiếu tiêu chuẩn, thiếu kết quả hoặc số không khớp dòng phiếu nhập. */
    INSPECTION_INVALID("MEP-QMS-INSPECTION-INVALID", 422, "Phiếu kiểm tra không hợp lệ"),

    /** Sửa, xóa hoặc kết luận lại phiếu kiểm tra đã kết luận. */
    INSPECTION_CONCLUDED("MEP-QMS-INSPECTION-CONCLUDED", 409, "Phiếu kiểm tra đã kết luận"),

    /** Phiếu nhập có mặt hàng cần kiểm tra mà chưa có kết luận khớp số. */
    INSPECTION_REQUIRED("MEP-QMS-INSPECTION-REQUIRED", 409, "Hàng chưa qua kiểm tra chất lượng"),

    /** NCR sai dạng, sai nguồn hoặc vượt số không đạt của phiếu kiểm tra. */
    NCR_INVALID("MEP-QMS-NCR-INVALID", 422, "Phiếu xử lý lỗi không hợp lệ");

    private final String code;
    private final int httpStatus;
    private final String title;

    QualityErrorCode(String code, int httpStatus, String title) {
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
