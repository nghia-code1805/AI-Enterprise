package vn.mep.reporting.internal;

import vn.mep.platform.kernel.ErrorCode;

/** Mã lỗi của báo cáo (nhóm {@code MEP-BI-*}); mỗi mã một dòng ở {@code docs/api/ma-loi.md}. */
public enum ReportingErrorCode implements ErrorCode {
    /** Nguồn số liệu báo cáo (bản sao đọc) không với tới, câu lệnh quá hạn hoặc bị hủy; phần khác của hệ thống vẫn chạy. */
    UNAVAILABLE("MEP-BI-UNAVAILABLE", 503, "Báo cáo tạm thời không xem được"),

    /** Báo cáo có quá nhiều dòng nhóm; người dùng phải thu hẹp điều kiện. */
    TOO_LARGE("MEP-BI-TOO-LARGE", 422, "Báo cáo quá lớn");

    private final String code;
    private final int httpStatus;
    private final String title;

    ReportingErrorCode(String code, int httpStatus, String title) {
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
