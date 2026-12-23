package vn.mep.contracts.integration;

import org.jspecify.annotations.Nullable;

/**
 * Thân của {@code POST /api/integration/jobs/{id}/result} mà gateway gửi về lõi (ADR 0049).
 *
 * @param outcome        kết quả cuối
 * @param error          lý do từ chối (tiếng Việt, tối đa 500 ký tự), chỉ khi {@code FAILED}
 * @param einvoice       số liệu hóa đơn điện tử, chỉ khi phát hành thành công ({@link IntegrationJobTypes#EINVOICE_ISSUE})
 * @param documentBase64 tệp kèm theo (XML hóa đơn) mã hóa base64, tối đa 2 MiB trước khi mã hóa
 * @param documentSha256 SHA-256 của tệp (64 chữ số hex thường), bắt buộc khi có tệp: lõi tính lại và so
 */
public record IntegrationResultRequest(
        IntegrationOutcome outcome,
        @Nullable String error,
        @Nullable EInvoiceIssued einvoice,
        @Nullable String documentBase64,
        @Nullable String documentSha256) {}
