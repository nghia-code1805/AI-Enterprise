package vn.mep.inventory.internal.stock;

/** Phương pháp giá xuất kho của tenant (ADR 0046, Q-1). */
public enum CostingMethod {
    /** Bình quân gia quyền di động: giá xuất = giá trị tồn / số tồn lúc xuất; xuất hết thì lấy hết giá trị. */
    MOVING_AVERAGE,
    /** Nhập trước xuất trước: xuất lấy lớp giá cũ nhất ({@code inv.cost_layer}). */
    FIFO
}
