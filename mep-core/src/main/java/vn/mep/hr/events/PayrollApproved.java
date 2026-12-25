package vn.mep.hr.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Lương phải trả của một bảng lương đã duyệt đủ cấp (mục 6, ADR 0058). Một record cho hai mã, phân biệt bằng loại sự kiện của outbox:
 * <ul>
 *   <li><b>HR-PAY</b> ({@link #EVENT_TYPE}): Nợ tài khoản chi phí của từng dòng / Có 334;</li>
 *   <li><b>HR-PAY-REV</b> ({@link #EVENT_TYPE_REVERSAL}): phiếu đảo, đổi bên.</li>
 * </ul>
 * Dòng theo lệnh và dòng không theo lệnh nằm ở hai danh sách vì quy tắc hạch toán coi trường lệnh để trống là lỗi. Chi phí âm (phiếu báo công
 * đoạn bị đảo ở tháng sau) nằm ở danh sách {@code …Reductions}, hạch toán ở bên kia.
 *
 * @param documentType        luôn là {@value #DOCUMENT_TYPE}
 * @param documentId          bảng lương, hoặc phiếu đảo của nó
 * @param docDate             ngày cuối tháng lương = ngày hạch toán
 * @param orgUnitId           pháp nhân
 * @param total               tổng thu nhập phải trả, bên 334
 */
public record PayrollApproved(
        String documentType,
        UUID documentId,
        String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        List<PayrollCostLine> costLines,
        List<PayrollCostLine> orderCostLines,
        List<PayrollCostLine> costReductions,
        List<PayrollCostLine> orderCostReductions,
        BigDecimal total)
        implements PostableEvent {

    public static final String DOCUMENT_TYPE = "PAYROLL";

    public static final String EVENT_TYPE = "hr.PayrollApproved";

    public static final String EVENT_CODE = "HR-PAY";

    public static final String EVENT_TYPE_REVERSAL = "hr.PayrollReversed";

    public static final String EVENT_CODE_REVERSAL = "HR-PAY-REV";

    public PayrollApproved {
        costLines = List.copyOf(costLines);
        orderCostLines = List.copyOf(orderCostLines);
        costReductions = List.copyOf(costReductions);
        orderCostReductions = List.copyOf(orderCostReductions);
    }
}
