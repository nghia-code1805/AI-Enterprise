package vn.mep.manufacturing.internal.planning;

/** Cách có được mặt hàng khi MRP thấy thiếu: tự làm (lệnh sản xuất) hoặc mua (đề nghị mua). */
public enum ProcurementType {
    MAKE,
    BUY
}
