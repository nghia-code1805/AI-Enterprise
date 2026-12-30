package vn.mep.finance.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>FIN-RCV</b> (mục 6 của đặc tả): phiếu thu tiền khách hàng được duyệt đủ cấp. Bộ hạch toán ghi Nợ tài khoản của quỹ
 * ({@link #cashAccountCode}) / Có 131 theo khách hàng ({@link #customerId}), đóng khoản công nợ mở của từng chứng từ nêu ở
 * {@link #journalVoucherLines} và {@link #salesInvoiceLines} và để phần chưa phân bổ ({@link #unallocatedAmount}, tiền ứng trước) nằm lại làm khoản mở bên Có.
 * <p>
 * Số tiền (VND nguyên) ra JSON thành chuỗi. Quy tắc hạch toán trỏ tới các trường bằng đường dẫn tên trường, nên tên thành phần
 * của record là hợp đồng với {@code acc.posting_rule} (đổi tên là đổi hợp đồng). Chứng từ được đóng phân theo loại vì dòng quy tắc
 * chỉ định loại chứng từ cố định: phiếu kế toán ({@code JOURNAL_VOUCHER}) và hóa đơn bán ({@code SALES_INVOICE}, GĐ 2).
 *
 * @param documentType      luôn là {@value #DOCUMENT_TYPE}
 * @param documentId        id phiếu thu
 * @param docNo             số phiếu thu vừa cấp lúc duyệt
 * @param docDate           ngày phiếu thu = ngày hạch toán
 * @param orgUnitId         đơn vị lập phiếu = đơn vị của bút toán
 * @param customerId        khách hàng nộp tiền
 * @param cashAccountId     quỹ nhận tiền
 * @param cashAccountCode   số hiệu tài khoản sổ cái của quỹ (111x/112x)
 * @param amount            tổng tiền thu
 * @param unallocatedAmount phần chưa phân bổ vào chứng từ nào
 * @param journalVoucherLines các phiếu kế toán (công nợ nhập tay) được đóng
 * @param salesInvoiceLines các hóa đơn bán được đóng
 * @param openItemLines   các khoản công nợ mở được chỉ đích danh (nợ đầu kỳ, ghi tăng tài sản, chi phí chờ phân bổ)
 */
public record CustomerPaymentReceived(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID customerId,
        UUID cashAccountId,
        String cashAccountCode,
        BigDecimal amount,
        BigDecimal unallocatedAmount,
        List<SettledLine> journalVoucherLines,
        List<SettledLine> salesInvoiceLines,
        List<SettledLine> openItemLines)
        implements PostableEvent {

    /** Loại chứng từ nguồn của sự kiện (khóa của bộ cấp số, luồng duyệt và cổng {@code DocumentPostingTarget}). */
    public static final String DOCUMENT_TYPE = "RECEIPT";

    /** Loại sự kiện của outbox. */
    public static final String EVENT_TYPE = "fin.CustomerPaymentReceived";

    /** Mã sự kiện của mục 6 (khóa chọn quy tắc hạch toán). */
    public static final String EVENT_CODE = "FIN-RCV";

    /** Một chứng từ công nợ được đóng và số tiền đóng. */
    public record SettledLine(UUID settleDocId, BigDecimal amount) {}
}
