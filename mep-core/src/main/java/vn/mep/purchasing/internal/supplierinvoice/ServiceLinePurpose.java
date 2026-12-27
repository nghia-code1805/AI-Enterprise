package vn.mep.purchasing.internal.supplierinvoice;

/** Dòng dịch vụ là chi phí của một đơn vị, hay là chi phí mua hàng chia vào giá trị các lần nhận (ADR 0068). */
public enum ServiceLinePurpose {
    /** Chi phí: tài khoản 627, 641, 642, 811 và đơn vị chịu chi phí. */
    EXPENSE,
    /** Chi phí mua hàng (vận chuyển, bốc xếp…): vào giá trị tồn của lần nhận, phần của hàng đã xuất vào 632. */
    LANDED_COST
}
