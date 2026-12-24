package vn.mep.accounting.internal.costing;

/** Cách đánh giá sản phẩm dở dang cuối tháng (Q-12). */
public enum WipMethod {
    /** Theo nguyên vật liệu trực tiếp: dở dang chỉ mang nguyên vật liệu, nhân công và chi phí chung vào hết hàng đã nhập. */
    MATERIAL,
    /** Theo sản lượng tương đương: dở dang mang thêm nhân công và chi phí chung theo mức độ hoàn thành. */
    EQUIVALENT_UNITS
}
