package vn.mep.purchasing.internal.supplierinvoice;

/** Cách chia chi phí mua hàng cho các lần nhận. */
public enum LandedCostBasis {
    /** Theo giá tạm của phần hàng còn giữ. */
    VALUE,
    /** Theo số lượng còn giữ; mọi mặt hàng phải cùng đơn vị cơ sở. */
    QUANTITY
}
