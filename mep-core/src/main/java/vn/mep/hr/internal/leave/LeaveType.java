package vn.mep.hr.internal.leave;

/** Loại nghỉ trên bảng công; mọi loại trừ ngày lễ phải có đơn nghỉ đã duyệt. */
public enum LeaveType {
    /** Phép năm, hưởng lương, trừ vào số ngày phép. */
    ANNUAL,
    /** Việc riêng có hưởng lương (kết hôn, tang). */
    PERSONAL,
    /** Không hưởng lương. */
    UNPAID,
    /** Hưởng chế độ BHXH (ốm, thai sản), doanh nghiệp không trả lương. */
    SOCIAL_INSURANCE,
    /** Ngày lễ hưởng nguyên lương; suy từ lịch, không có đơn. */
    HOLIDAY
}
