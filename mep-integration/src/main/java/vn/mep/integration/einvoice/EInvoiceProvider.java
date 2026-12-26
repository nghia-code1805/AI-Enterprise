package vn.mep.integration.einvoice;

import java.util.UUID;
import vn.mep.contracts.integration.EInvoiceAdjustRequest;
import vn.mep.contracts.integration.EInvoiceIssueRequest;
import vn.mep.contracts.integration.EInvoiceIssued;
import vn.mep.contracts.integration.EInvoiceReplaceRequest;

/**
 * Nhà cung cấp dịch vụ hóa đơn điện tử (ADR 0049, mục 3). Đúng một bean trong một bản gateway. Tài khoản dịch vụ và chứng thư số của từng
 * doanh nghiệp là cấu hình của bản cài.
 */
public interface EInvoiceProvider {

    /**
     * Phát hành một hóa đơn. {@code requestId} là khóa chống trùng: gọi lại cùng khóa phải trả đúng hóa đơn đã phát hành chứ không phát
     * hành tờ thứ hai. Gateway gọi lại sau mọi lỗi mập mờ (timeout, tiến trình chết giữa chừng), nên bản cài phải gửi khóa này cho nhà
     * cung cấp hoặc tra cứu trước khi phát hành.
     *
     * @return đã phát hành, hoặc bị từ chối <b>dứt khoát</b> (chắc chắn không có hóa đơn nào được phát hành)
     * @throws EInvoiceUnavailableException không biết chắc kết quả hoặc nhà cung cấp tạm thời không dùng được: gateway thử lại
     */
    Outcome issue(UUID requestId, UUID tenantId, EInvoiceIssueRequest request);

    /**
     * Phát hành hóa đơn điều chỉnh giảm cho một hóa đơn đã phát hành (hàng bán bị trả lại, giảm giá). Cùng quy tắc với {@link #issue}:
     * chống trùng theo {@code requestId}, chỉ từ chối khi chắc chắn chưa phát hành gì.
     */
    Outcome adjust(UUID requestId, UUID tenantId, EInvoiceAdjustRequest request);

    /**
     * Phát hành hóa đơn thay thế cho một hóa đơn đã phát hành có sai sót (Thông tư 91/2026 Điều 10): nội dung đầy đủ của hóa đơn mới, kèm
     * dòng "Thay thế cho hóa đơn…". Cùng quy tắc với {@link #issue}.
     */
    Outcome replace(UUID requestId, UUID tenantId, EInvoiceReplaceRequest request);

    /** Kết quả cuối của một lần phát hành. */
    sealed interface Outcome {

        /** Đã phát hành, kèm XML đúng từng byte. */
        record Issued(EInvoiceIssued invoice, byte[] document) implements Outcome {}

        /** Bị từ chối dứt khoát, ví dụ mã số thuế người mua sai. */
        record Rejected(String reason) implements Outcome {}
    }
}
