package vn.mep.hr.internal.personnel;

/** Nhóm chi phí tiền lương của nhân viên: quyết định tài khoản chi phí khi hạch toán lương (thiết kế GĐ 4 mục 3). */
public enum CostGroup {
    /** Công nhân trực tiếp sản xuất (622). */
    DIRECT_LABOR,
    /** Quản lý và phục vụ phân xưởng (6271). */
    WORKSHOP,
    /** Bán hàng (6411). */
    SALES,
    /** Quản lý doanh nghiệp (6421). */
    ADMIN
}
