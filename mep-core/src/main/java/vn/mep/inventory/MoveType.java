package vn.mep.inventory;

/** Loại nghiệp vụ của phiếu kho (cột {@code move_type}); mỗi loại thuộc đúng một hướng. */
public enum MoveType {
    /** Nhập mua theo đơn mua (PUR-GR). */
    PURCHASE(MoveDirection.RECEIPT),
    /** Nhập hàng bán bị trả lại (SAL-RET-GR). */
    SALES_RETURN(MoveDirection.RECEIPT),
    /** Nhập tồn đầu kỳ (không có sự kiện hạch toán). */
    OPENING(MoveDirection.RECEIPT),
    /** Nhập sản phẩm từ lệnh sản xuất, giá tạm tính (MFG-RCV). */
    PRODUCTION_RECEIPT(MoveDirection.RECEIPT, "PRODUCTION"),
    /** Trả nguyên vật liệu thừa của lệnh sản xuất về kho (MFG-RET). */
    MATERIAL_RETURN(MoveDirection.RECEIPT),
    /** Nhập phế liệu thu hồi của lệnh sản xuất (MFG-SCR). */
    PRODUCTION_SCRAP(MoveDirection.RECEIPT),
    /** Xuất bán theo đơn bán (SAL-DLV). */
    SALES(MoveDirection.ISSUE),
    /** Xuất dùng chung (INV-OH). */
    OVERHEAD(MoveDirection.ISSUE),
    /** Xuất nguyên vật liệu cho lệnh sản xuất (MFG-ISS). */
    PRODUCTION_ISSUE(MoveDirection.ISSUE, "PRODUCTION"),
    /** Xuất trả hàng cho nhà cung cấp theo lần nhận (PUR-RET, ADR 0068). */
    PURCHASE_RETURN(MoveDirection.ISSUE),
    /** Chuyển kho (INV-TRF, INV-CSG-OUT, INV-CSG-IN hoặc không có bút toán). */
    TRANSFER(MoveDirection.TRANSFER);

    private final MoveDirection direction;
    private final String column;

    MoveType(MoveDirection direction) {
        this.direction = direction;
        this.column = name();
    }

    MoveType(MoveDirection direction, String column) {
        this.direction = direction;
        this.column = column;
    }

    public MoveDirection direction() {
        return direction;
    }

    /** Giá trị ở cột {@code move_type} (nhập và xuất cho sản xuất cùng là {@code PRODUCTION}). */
    public String column() {
        return column;
    }

    /** Loại có giá trị cột {@code column} ở hướng {@code direction}. */
    public static MoveType of(MoveDirection direction, String column) {
        for (MoveType type : values()) {
            if (type.direction == direction && type.column.equals(column)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Không có loại phiếu kho " + column + " ở hướng " + direction + ".");
    }
}
