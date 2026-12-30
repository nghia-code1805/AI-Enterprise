package vn.mep.finance.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>FIN-PAY</b> (mục 6 của đặc tả): phiếu chi trả tiền nhà cung cấp được duyệt đủ cấp. Bộ hạch toán ghi Nợ 331 theo
 * nhà cung cấp ({@link #supplierId}) / Có tài khoản của quỹ ({@link #cashAccountCode}), đóng khoản công nợ mở của từng chứng từ
 * nêu ở {@link #journalVoucherLines} và {@link #supplierInvoiceLines} và để phần chưa phân bổ ({@link #unallocatedAmount}, tiền ứng trước cho nhà cung cấp) nằm
 * lại làm khoản mở bên Nợ.
 * <p>
 * Số tiền (VND nguyên) ra JSON thành chuỗi. Quy tắc hạch toán trỏ tới các trường bằng đường dẫn tên trường, nên tên thành phần
 * của record là hợp đồng với {@code acc.posting_rule} (đổi tên là đổi hợp đồng). Chứng từ được đóng phân theo loại vì dòng quy tắc
 * chỉ định loại chứng từ cố định: phiếu kế toán ({@code JOURNAL_VOUCHER}) và hóa đơn mua ({@code SUPPLIER_INVOICE}, GĐ 2).
 *
 * @param documentType       luôn là {@value #DOCUMENT_TYPE}
 * @param documentId         id phiếu chi
 * @param docNo              số phiếu chi vừa cấp lúc duyệt
 * @param docDate            ngày phiếu chi = ngày hạch toán
 * @param orgUnitId          đơn vị lập phiếu = đơn vị của bút toán
 * @param supplierId         nhà cung cấp nhận tiền
 * @param cashAccountId      quỹ chi tiền
 * @param cashAccountCode    số hiệu tài khoản sổ cái của quỹ (111x/112x)
 * @param amount             tổng tiền chi
 * @param unallocatedAmount  phần chưa phân bổ vào chứng từ nào
 * @param journalVoucherLines các phiếu kế toán (công nợ nhập tay) được đóng
 * @param supplierInvoiceLines các hóa đơn mua được đóng
 * @param openItemLines   các khoản công nợ mở được chỉ đích danh (nợ đầu kỳ, ghi tăng tài sản, chi phí chờ phân bổ)
 */
public record SupplierPaymentMade(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID supplierId,
        UUID cashAccountId,
        String cashAccountCode,
        BigDecimal amount,
        BigDecimal unallocatedAmount,
        List<SettledLine> journalVoucherLines,
        List<SettledLine> supplierInvoiceLines,
        List<SettledLine> openItemLines)
        implements PostableEvent {

    /** Loại chứng từ nguồn của sự kiện (khóa của bộ cấp số, luồng duyệt và cổng {@code DocumentPostingTarget}). */
    public static final String DOCUMENT_TYPE = "PAYMENT";

    /** Loại sự kiện của outbox. */
    public static final String EVENT_TYPE = "fin.SupplierPaymentMade";

    /** Mã sự kiện của mục 6 (khóa chọn quy tắc hạch toán). */
    public static final String EVENT_CODE = "FIN-PAY";

    /** Một chứng từ công nợ được đóng và số tiền đóng. */
    public record SettledLine(UUID settleDocId, BigDecimal amount) {}
}
