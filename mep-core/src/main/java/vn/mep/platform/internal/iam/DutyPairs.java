package vn.mep.platform.internal.iam;

import java.util.List;
import java.util.Set;

/**
 * Các cặp việc phải tách nhiệm kiểm lúc giao vai trò (mục 10.3, ADR 0020). Cặp đầu của mục, "lập chứng từ và duyệt chính
 * chứng từ đó", không nằm ở đây: nó bị khung chứng từ chặn cứng lúc duyệt (ADR 0017), không phải cảnh báo lúc giao vai
 * trò.
 * <p>
 * <b>Mã quyền ở đây là mã dự kiến</b> của các chức năng chưa làm (thanh toán, kho, bút toán, lương, quỹ): module cài đặt
 * chức năng phải dùng đúng mã này cho quyền tương ứng, hoặc sửa bảng này cùng migration thêm quyền. Quyền chưa có trong
 * danh mục thì không ai giữ được nên cặp chưa có tác dụng.
 */
public final class DutyPairs {

    private DutyPairs() {}

    /** Sửa tài khoản ngân hàng nhà cung cấp và duyệt thanh toán (thanh toán trong 7 ngày sau đổi còn phải duyệt thêm một cấp). */
    public static final DutyPair SUPPLIER_BANK_PAYMENT = new DutyPair(
            "SOD-SUPPLIER-BANK-PAYMENT",
            "Sửa tài khoản ngân hàng nhà cung cấp và duyệt thanh toán",
            List.of("masterdata.supplier-bank-account:update"),
            List.of("finance.payment:approve"));

    /** Sửa tài khoản ngân hàng khách hàng và duyệt thanh toán: từ ADR 0069 tiền cũng đi tới tài khoản đó. */
    public static final DutyPair CUSTOMER_BANK_PAYMENT = new DutyPair(
            "SOD-CUSTOMER-BANK-PAYMENT",
            "Sửa tài khoản ngân hàng khách hàng và duyệt thanh toán",
            List.of("masterdata.customer-bank-account:update"),
            List.of("finance.payment:approve"));

    /** Lập đơn mua và xác nhận nhập kho. */
    public static final DutyPair PURCHASE_RECEIPT = new DutyPair(
            "SOD-PURCHASE-RECEIPT",
            "Lập đơn mua và xác nhận nhập kho",
            List.of("purchasing.order:create"),
            List.of("inventory.stock-move:approve"));

    /** Xuất trả hàng và giảm công nợ là hai bước đối chiếu lẫn nhau, một người làm cả hai thì hàng mất mà sổ vẫn khớp (ADR 0068). */
    public static final DutyPair PURCHASE_RETURN = new DutyPair(
            "SOD-PURCHASE-RETURN",
            "Duyệt phiếu kho và lập chứng từ giảm công nợ nhà cung cấp",
            List.of("inventory.stock-move:approve"),
            List.of("purchasing.supplier-credit-note:create"));

    /** Giữ kho (số lượng) và ghi sổ kế toán (giá trị). */
    public static final DutyPair STOCK_LEDGER = new DutyPair(
            "SOD-STOCK-LEDGER",
            "Giữ kho và ghi sổ kế toán",
            List.of(
                    "inventory.stock-move:create",
                    "inventory.stock-move:update",
                    "inventory.stock-move:approve",
                    "inventory.stock-move:post"),
            List.of("accounting.journal:create", "accounting.journal:approve", "accounting.journal:post"));

    /** Tính lương và duyệt chi lương: duyệt bảng lương, hoặc duyệt phiếu chi trả lương ở {@code finance} (ADR 0059). */
    public static final DutyPair PAYROLL = new DutyPair(
            "SOD-PAYROLL",
            "Tính lương và duyệt chi lương",
            List.of("hr.payroll:create", "hr.payroll:update"),
            List.of("hr.payroll:approve", "finance.payment:approve"));

    /** Sửa tài khoản nhận lương của nhân viên và duyệt phiếu chi: một người không đổi nơi nhận tiền rồi tự duyệt chi (ADR 0059). */
    public static final DutyPair EMPLOYEE_BANK_PAYMENT = new DutyPair(
            "SOD-EMPLOYEE-BANK-PAYMENT",
            "Sửa tài khoản nhận lương của nhân viên và duyệt chi",
            List.of("hr.employee-bank-account:update"),
            List.of("finance.payment:approve"));

    /**
     * Giữ quỹ (lập phiếu thu tiền mặt) và lập đề nghị chi. Phiếu chi là đề nghị chi lúc còn nháp (ADR 0035, 0036) nên "lập đề
     * nghị chi" là {@code finance.payment:create}; "giữ quỹ" là {@code finance.receipt:create}. Không có hành động {@code post}:
     * ghi sổ do bộ hạch toán làm, không phải người.
     */
    public static final DutyPair CASH_REQUEST = new DutyPair(
            "SOD-CASH-REQUEST",
            "Giữ quỹ tiền mặt và lập đề nghị chi",
            List.of("finance.receipt:create"),
            List.of("finance.payment:create"));

    /** Cấp khóa cho máy chấm công và làm bảng công: ai cấp được khóa thì gửi được lượt quẹt mang tên máy (ADR 0062). */
    public static final DutyPair TIME_CLOCK = new DutyPair(
            "SOD-TIME-CLOCK",
            "Quản lý máy chấm công và lập hoặc duyệt bảng công",
            List.of("hr.time-clock:update"),
            List.of("hr.timesheet:create", "hr.timesheet:approve"));

    /** Tài khoản trạm nhiều người cùng dùng nên không lập hay duyệt phiếu báo công đoạn (ADR 0066). */
    public static final DutyPair STATION = new DutyPair(
            "SOD-STATION",
            "Tài khoản trạm xưởng và lập hoặc duyệt phiếu báo công đoạn",
            List.of("manufacturing.station-work:create"),
            List.of("manufacturing.operation-report:create", "manufacturing.operation-report:approve"));

    /** Người cấp PIN ghi được sản lượng mang tên người khác nên không lập hay duyệt phiếu báo công đoạn (ADR 0066). */
    public static final DutyPair STATION_PIN = new DutyPair(
            "SOD-STATION-PIN",
            "Cấp PIN của công nhân và lập hoặc duyệt phiếu báo công đoạn",
            List.of("hr.employee-pin:update"),
            List.of("manufacturing.operation-report:create", "manufacturing.operation-report:approve"));

    /** Mọi cặp kiểm lúc giao vai trò. */
    public static final List<DutyPair> ALL = List.of(
            SUPPLIER_BANK_PAYMENT,
            CUSTOMER_BANK_PAYMENT,
            PURCHASE_RECEIPT,
            PURCHASE_RETURN,
            STOCK_LEDGER,
            PAYROLL,
            EMPLOYEE_BANK_PAYMENT,
            CASH_REQUEST,
            TIME_CLOCK,
            STATION,
            STATION_PIN);

    /** Các cặp mà tập quyền {@code codes} làm xung đột, theo thứ tự của {@link #ALL}. */
    public static List<DutyPair> conflictsOf(Set<String> codes) {
        return ALL.stream().filter(pair -> pair.conflictsWith(codes)).toList();
    }
}
