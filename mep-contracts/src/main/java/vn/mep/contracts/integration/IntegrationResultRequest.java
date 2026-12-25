package vn.mep.contracts.integration;

import org.jspecify.annotations.Nullable;

/**
 * Thân của {@code POST /api/integration/jobs/{id}/result} mà gateway gửi về lõi (ADR 0049).
 *
 * @param outcome        kết quả cuối
 * @param error          lý do từ chối (tiếng Việt, tối đa 500 ký tự), chỉ khi {@code FAILED}
 * @param einvoice       số liệu hóa đơn điện tử, chỉ khi phát hành thành công (hóa đơn hoặc hóa đơn điều chỉnh)
 * @param documentBase64 tệp kèm theo (XML hóa đơn) mã hóa base64, tối đa 2 MiB trước khi mã hóa
 * @param documentSha256 SHA-256 của tệp (64 chữ số hex thường), bắt buộc khi có tệp: lõi tính lại và so
 * @param bankStatement  sao kê ngân hàng, chỉ khi lấy sao kê thành công
 */
public record IntegrationResultRequest(
        IntegrationOutcome outcome,
        @Nullable String error,
        @Nullable EInvoiceIssued einvoice,
        @Nullable String documentBase64,
        @Nullable String documentSha256,
        @Nullable BankStatementFetched bankStatement) {

    /** Bị từ chối, hoặc việc chỉ đọc không làm được. */
    public static IntegrationResultRequest failed(String error) {
        return new IntegrationResultRequest(IntegrationOutcome.FAILED, error, null, null, null, null);
    }

    /** Đã lấy được sao kê. */
    public static IntegrationResultRequest fetched(BankStatementFetched statement) {
        return new IntegrationResultRequest(IntegrationOutcome.SUCCEEDED, null, null, null, null, statement);
    }
}
