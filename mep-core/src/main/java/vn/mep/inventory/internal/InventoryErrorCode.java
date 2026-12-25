package vn.mep.inventory.internal;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của module Kho (nhóm {@code MEP-INV-*}, ADR 0014, ADR 0046). Mỗi mã có một dòng ở {@code docs/api/ma-loi.md}
 * ({@code ErrorCodeCatalogTest} chặn lệch) và một dòng ở {@code ERROR_POLICY} của giao diện.
 */
public enum InventoryErrorCode implements ErrorCode {
    /** Phiếu kho sai dạng hoặc tham chiếu (mặt hàng, kho, vị trí, đơn vị tính, loại phiếu); chi tiết ở {@code errors[]}. */
    STOCK_MOVE_INVALID("MEP-INV-STOCK-MOVE-INVALID", 422, "Phiếu kho không hợp lệ"),

    /** Lô hoặc serial sai: thiếu số lô, lô không có, serial đã có trong kho, hạn dùng lệch. */
    LOT_INVALID("MEP-INV-LOT-INVALID", 422, "Lô hoặc serial không hợp lệ"),

    /** Xuất hoặc chuyển nhiều hơn tồn (theo kho, vị trí, lô), hoặc lấn vào hàng đã giữ cho chứng từ khác. */
    INSUFFICIENT_STOCK("MEP-INV-INSUFFICIENT-STOCK", 409, "Không đủ tồn kho"),

    /** Ghi sổ phiếu đảo làm tồn âm, lấn hàng đã giữ, để giá trị lệch khi tồn về 0, hoặc lớp giá FIFO đã dùng. */
    REVERSAL_NOT_POSSIBLE("MEP-INV-REVERSAL-NOT-POSSIBLE", 409, "Không đảo được phiếu kho"),

    /** Đảo phiếu chưa ghi sổ hoặc đảo phiếu đảo. */
    NOT_REVERSIBLE("MEP-INV-NOT-REVERSIBLE", 422, "Phiếu kho không đảo được"),

    /** Phiếu đã có phiếu đảo. */
    ALREADY_REVERSED("MEP-INV-ALREADY-REVERSED", 409, "Phiếu kho đã được đảo"),

    /** Chứng từ nguồn chưa có bean {@code StockMoveSource} cho loại của nó. */
    SOURCE_UNAVAILABLE("MEP-INV-SOURCE-UNAVAILABLE", 422, "Chứng từ nguồn không dùng được"),

    /** Đổi phương pháp giá xuất kho khi năm hiện tại đã có phiếu kho ghi sổ. */
    COSTING_POLICY_LOCKED("MEP-INV-COSTING-POLICY-LOCKED", 409, "Không đổi được phương pháp giá xuất kho"),

    /** Biên bản kiểm kê sai dạng: kho, dòng, số đếm, thiếu giá của hàng thừa. */
    STOCK_COUNT_INVALID("MEP-INV-STOCK-COUNT-INVALID", 422, "Biên bản kiểm kê không hợp lệ"),

    /** Tồn hệ thống đã đổi sau khi chép vào biên bản kiểm kê. */
    STOCK_COUNT_STALE("MEP-INV-STOCK-COUNT-STALE", 409, "Số hệ thống của biên bản kiểm kê đã cũ"),

    /** Lần chuyển ô sai: vị trí không thuộc kho, hai đầu trùng nhau, thiếu lô, số lượng quy đổi bằng 0. */
    BIN_TRANSFER_INVALID("MEP-INV-BIN-TRANSFER-INVALID", 422, "Lần chuyển ô không hợp lệ"),

    /** Phần hàng muốn chuyển đã được phiếu chờ duyệt chọn ở đúng ô và lô đó. */
    BIN_TRANSFER_CONFLICT("MEP-INV-BIN-TRANSFER-CONFLICT", 409, "Hàng ở ô này đang chờ xuất"),

    /** Cấu hình mặt hàng theo kho sai: ô cố định không dùng được, báo trước hạn dùng cho mặt hàng không có hạn. */
    ITEM_SETTING_INVALID("MEP-INV-ITEM-SETTING-INVALID", 422, "Cấu hình mặt hàng theo kho không hợp lệ");

    private final String code;
    private final int httpStatus;
    private final String title;

    InventoryErrorCode(String code, int httpStatus, String title) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.title = title;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public int httpStatus() {
        return httpStatus;
    }

    @Override
    public String title() {
        return title;
    }
}
