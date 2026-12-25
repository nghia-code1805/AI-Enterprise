package vn.mep.maintenance.internal;

import vn.mep.platform.kernel.ErrorCode;

/** Mã lỗi của module bảo trì (nhóm {@code MEP-MNT-*}), khớp {@code docs/api/ma-loi.md}. */
public enum MaintenanceErrorCode implements ErrorCode {

    /** Mã thiết bị hoặc mã kế hoạch đã có trong tenant (không phân biệt hoa thường). */
    CODE_TAKEN("MEP-MNT-CODE-TAKEN", 409, "Mã đã được dùng"),

    /** Thiết bị sai đơn vị, trung tâm công việc, thẻ tài sản. */
    EQUIPMENT_INVALID("MEP-MNT-EQUIPMENT-INVALID", 422, "Thiết bị không hợp lệ"),

    /** Ngừng dùng thiết bị còn phiếu bảo trì đang mở. */
    EQUIPMENT_IN_USE("MEP-MNT-EQUIPMENT-IN-USE", 409, "Thiết bị còn việc dở"),

    /** Chỉ số đồng hồ giảm, sai ngày, hoặc loại chỉ số đang được dùng. */
    METER_READING_INVALID("MEP-MNT-METER-READING-INVALID", 422, "Chỉ số giờ máy không hợp lệ"),

    /** Kế hoạch sai chu kỳ, nguồn giờ, mốc tính kỳ. */
    PLAN_INVALID("MEP-MNT-PLAN-INVALID", 422, "Kế hoạch bảo trì không hợp lệ"),

    /** Phiếu bảo trì sai thiết bị, ngày làm xong, chỉ số. */
    ORDER_INVALID("MEP-MNT-ORDER-INVALID", 422, "Phiếu bảo trì không hợp lệ"),

    /** Kế hoạch đã có phiếu đang mở. */
    ORDER_ALREADY_OPEN("MEP-MNT-ORDER-ALREADY-OPEN", 409, "Kế hoạch đã có phiếu đang mở"),

    /** Sửa, hoàn thành hoặc hủy phiếu đã đóng. */
    ORDER_CLOSED("MEP-MNT-ORDER-CLOSED", 409, "Phiếu bảo trì đã đóng");

    private final String code;
    private final int httpStatus;
    private final String title;

    MaintenanceErrorCode(String code, int httpStatus, String title) {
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
