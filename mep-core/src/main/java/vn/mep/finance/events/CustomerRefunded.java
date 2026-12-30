package vn.mep.finance.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>FIN-CUS-REF</b> (ADR 0069): phiếu chi trả tiền cho khách hàng được duyệt đủ cấp. Bộ hạch toán ghi Nợ 131 theo khách hàng, đóng từng khoản
 * được chỉ đích danh / Có tài khoản của quỹ. Mỗi loại chứng từ một danh sách vì dòng quy tắc chỉ định loại cố định. Tên thành phần của record
 * là hợp đồng với {@code acc.posting_rule}.
 *
 * @param documentType        {@link SupplierPaymentMade#DOCUMENT_TYPE}: cùng loại chứng từ phiếu chi
 * @param cashAccountCode     số hiệu tài khoản sổ cái của quỹ
 * @param receiptLines        phần dư của phiếu thu
 * @param salesReturnLines    hàng trả lại, giảm giá
 * @param journalVoucherLines phiếu kế toán
 * @param openingLines        luôn trống, giữ cho quy tắc hạch toán của doanh nghiệp còn đọc trường này; số dư đầu kỳ nằm ở {@code openItemLines}
 * @param openItemLines       các khoản công nợ mở được chỉ đích danh
 */
public record CustomerRefunded(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID customerId,
        UUID cashAccountId,
        String cashAccountCode,
        BigDecimal amount,
        List<SupplierPaymentMade.SettledLine> receiptLines,
        List<SupplierPaymentMade.SettledLine> salesReturnLines,
        List<SupplierPaymentMade.SettledLine> journalVoucherLines,
        List<SupplierPaymentMade.SettledLine> openingLines,
        List<SupplierPaymentMade.SettledLine> openItemLines)
        implements PostableEvent {

    public static final String EVENT_TYPE = "fin.CustomerRefunded";

    public static final String EVENT_CODE = "FIN-CUS-REF";

    public CustomerRefunded {
        receiptLines = List.copyOf(receiptLines);
        salesReturnLines = List.copyOf(salesReturnLines);
        journalVoucherLines = List.copyOf(journalVoucherLines);
        openingLines = List.copyOf(openingLines);
        openItemLines = List.copyOf(openItemLines);
    }
}
