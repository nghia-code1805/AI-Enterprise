package vn.mep.accounting.internal.costing;

/** Tiêu thức chia chi phí nhân công và chi phí chung của một đơn vị cho các lệnh (Q-10). */
public enum AllocationBasis {
    /** Giờ công đã báo trong tháng; dùng khi đơn vị chưa chọn tiêu thức (TK-16). */
    LABOR_HOURS,
    /** Giờ máy đã báo trong tháng. */
    MACHINE_HOURS,
    /** Tiền khoán đã báo trong tháng. */
    PIECEWORK,
    /** Nguyên vật liệu trực tiếp (621) của lệnh trên sổ cái. */
    MATERIAL_COST
}
