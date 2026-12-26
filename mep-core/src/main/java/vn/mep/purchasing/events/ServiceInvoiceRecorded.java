package vn.mep.purchasing.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>PUR-SVC</b> (thiết kế GĐ 2 mục 5.3, M-9): hóa đơn mua dịch vụ được duyệt đủ cấp. Bộ hạch toán ghi Nợ tài khoản chi phí của từng
 * dòng ở đơn vị chịu chi phí, Nợ 1331 {@link #vatAmount} / Có 331 theo nhà cung cấp {@link #payable} kèm hạn {@link #dueDate}; không qua
 * 3388 vì không có phiếu nhập (ADR 0048). Tên thành phần là hợp đồng với {@code acc.posting_rule}.
 *
 * @param documentType  luôn là {@link SupplierInvoiceRecorded#DOCUMENT_TYPE}
 * @param documentId    id hóa đơn mua
 * @param docNo         số chứng từ {@code HDMV-…}
 * @param docDate       ngày hạch toán
 * @param orgUnitId     đơn vị của hóa đơn
 * @param supplierId    nhà cung cấp
 * @param invoiceSeries ký hiệu hóa đơn của nhà cung cấp
 * @param invoiceNo     số hóa đơn của nhà cung cấp
 * @param invoiceDate   ngày hóa đơn
 * @param dueDate       hạn thanh toán của khoản công nợ mở
 * @param expenseLines  các dòng chi phí
 * @param landedCostByGroup chi phí mua hàng của phần còn tồn, vào tài khoản của nhóm hàng (ADR 0068)
 * @param cogsIncrease  chi phí mua hàng của phần đã xuất (Nợ 632)
 * @param vatAmount     thuế GTGT đầu vào (Nợ 1331)
 * @param payable       phải trả (Có 331)
 */
public record ServiceInvoiceRecorded(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID supplierId,
        @Nullable String invoiceSeries,
        String invoiceNo,
        LocalDate invoiceDate,
        LocalDate dueDate,
        List<Line> expenseLines,
        GroupAmounts landedCostByGroup,
        BigDecimal cogsIncrease,
        BigDecimal vatAmount,
        BigDecimal payable)
        implements PostableEvent {

    public ServiceInvoiceRecorded {
        expenseLines = List.copyOf(expenseLines);
        BigDecimal expected = expenseLines.stream()
                .map(Line::amount)
                .reduce(vatAmount, BigDecimal::add)
                .add(landedCostByGroup.total())
                .add(cogsIncrease);
        if (payable.compareTo(expected) != 0) {
            throw new IllegalArgumentException("PUR-SVC không cân: phải trả " + payable + " khác " + expected + ".");
        }
    }

    /** Một dòng dịch vụ: tài khoản chi phí, đơn vị chịu chi phí, tiền trước thuế. */
    public record Line(
            int lineNo, String description, String expenseAccountCode, UUID expenseOrgUnitId, BigDecimal amount) {}

    /** Loại sự kiện của outbox. */
    public static final String EVENT_TYPE = "pur.ServiceInvoiceRecorded";

    /** Mã sự kiện của mục 6. */
    public static final String EVENT_CODE = "PUR-SVC";
}
