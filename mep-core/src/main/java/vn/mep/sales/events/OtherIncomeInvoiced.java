package vn.mep.sales.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>SAL-OTH</b> (mục 6, ADR 0069): hóa đơn thu nhập khác đã phát hành hóa đơn điện tử. Bộ hạch toán ghi Nợ 131 theo khách hàng
 * ({@link #receivable}, một khoản mở mang {@link #dueDate}) / Có 711 theo từng dòng, Có 33311, rồi đặt hóa đơn {@code POSTED}.
 *
 * @param documentType luôn là {@code SALES_INVOICE}: cùng loại chứng từ với hóa đơn bán hàng, nên phiếu thu đóng nó như hóa đơn bán
 * @param documentId   id hóa đơn
 * @param docNo        số hóa đơn điện tử {@code <ký hiệu>-<số>}
 * @param docDate      ngày hóa đơn điện tử = ngày hạch toán
 * @param orgUnitId    đơn vị bán
 * @param customerId   khách hàng
 * @param internalNo   số chứng từ nội bộ {@code HDB-…}
 * @param dueDate      hạn thu
 * @param receivable   tổng thanh toán
 * @param incomeLines  tiền trước thuế theo tài khoản
 * @param vatAmount    thuế GTGT đầu ra
 */
public record OtherIncomeInvoiced(
        String documentType,
        UUID documentId,
        String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID customerId,
        String internalNo,
        LocalDate dueDate,
        BigDecimal receivable,
        List<Line> incomeLines,
        BigDecimal vatAmount)
        implements PostableEvent {

    public OtherIncomeInvoiced {
        incomeLines = List.copyOf(incomeLines);
    }

    /** Một dòng: tài khoản 711 hoặc chi tiết của nó, tiền trước thuế. */
    public record Line(int lineNo, String description, String accountCode, BigDecimal amount) {}

    /** Loại sự kiện của outbox. */
    public static final String EVENT_TYPE = "sal.OtherIncomeInvoiced";

    /** Mã sự kiện của mục 6. */
    public static final String EVENT_CODE = "SAL-OTH";
}
