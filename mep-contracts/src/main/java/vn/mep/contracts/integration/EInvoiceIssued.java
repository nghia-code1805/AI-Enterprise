package vn.mep.contracts.integration;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * Hóa đơn điện tử đã phát hành.
 *
 * @param series     ký hiệu hóa đơn, ví dụ {@code 1C26TAA} (tối đa 9 ký tự, để {@code <ký hiệu>-<số>} vừa số chứng từ 30 ký tự)
 * @param number     số hóa đơn (tối đa 20 ký tự)
 * @param issuedOn   ngày hóa đơn = ngày hạch toán
 * @param lookupCode mã tra cứu của nhà cung cấp, nếu có
 */
public record EInvoiceIssued(
        String series,
        String number,
        LocalDate issuedOn,
        @Nullable String lookupCode) {}
