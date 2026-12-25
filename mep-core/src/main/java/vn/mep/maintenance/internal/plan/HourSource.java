package vn.mep.maintenance.internal.plan;

/** Nguồn giờ máy của kế hoạch tính theo giờ (thiết kế GĐ 5 lát 4 mục 4). */
public enum HourSource {
    /** Chỉ số đồng hồ do người nhập. */
    METER,
    /** Giờ máy trên phiếu báo công đoạn của trung tâm công việc; chỉ khi trung tâm có đúng một thiết bị. */
    WORK_CENTER
}
