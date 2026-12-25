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
    ORDER_CLOSED("MEP-MNT-ORDER-CLOSED", 409, "Phiếu bảo trì đã đóng"),

    /** Đóng phiếu khi còn phiếu xuất chưa ghi sổ; hủy phiếu đã xuất phụ tùng hoặc đã gắn dịch vụ. */
    ORDER_IN_USE("MEP-MNT-ORDER-IN-USE", 409, "Phiếu bảo trì còn việc dở"),

    /** Danh sách phụ tùng sai kho, mặt hàng, tài khoản, hoặc phiếu xuất không khớp danh sách. */
    PARTS_INVALID("MEP-MNT-PARTS-INVALID", 422, "Phụ tùng không hợp lệ"),

    /** Phiếu xuất vượt số phụ tùng còn được xuất. */
    PARTS_EXCEEDED("MEP-MNT-PARTS-EXCEEDED", 409, "Xuất vượt danh sách phụ tùng"),

    /** Dòng hóa đơn dịch vụ không có, chưa ghi sổ, hoặc đã gỡ. */
    SERVICE_INVALID("MEP-MNT-SERVICE-INVALID", 422, "Dịch vụ không hợp lệ"),

    /** Dòng hóa đơn đã gắn vào một phiếu bảo trì. */
    SERVICE_TAKEN("MEP-MNT-SERVICE-TAKEN", 409, "Dịch vụ đã gắn vào phiếu khác"),

    /** Lần dừng máy sai giờ, giờ mất, thiết bị, thiếu ghi chú. */
    DOWNTIME_INVALID("MEP-MNT-DOWNTIME-INVALID", 422, "Giờ dừng máy không hợp lệ"),

    /** Hai lần dừng của một thiết bị chồng giờ nhau. */
    DOWNTIME_OVERLAP("MEP-MNT-DOWNTIME-OVERLAP", 409, "Giờ dừng máy bị chồng"),

    /** Sửa hoặc hủy lần dừng đã hủy. */
    DOWNTIME_CANCELLED("MEP-MNT-DOWNTIME-CANCELLED", 409, "Lần dừng máy đã hủy");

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
