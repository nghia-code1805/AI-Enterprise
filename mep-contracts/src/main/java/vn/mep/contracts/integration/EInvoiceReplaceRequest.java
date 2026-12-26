package vn.mep.contracts.integration;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * Nội dung việc {@link IntegrationJobTypes#EINVOICE_REPLACE}: hóa đơn mới thay cho một hóa đơn đã phát hành có sai sót (Thông tư 91/2026
 * Điều 10, ADR 0069).
 *
 * @param invoice       nội dung đầy đủ của hóa đơn mới
 * @param original      hóa đơn bị thay thế
 * @param reason        hóa đơn cũ sai gì
 * @param agreementNo   số văn bản thỏa thuận với người mua; trống khi người mua không có mã số thuế
 * @param agreementDate ngày văn bản đó
 */
public record EInvoiceReplaceRequest(
        EInvoiceIssueRequest invoice,
        EInvoiceIssued original,
        String reason,
        @Nullable String agreementNo,
        @Nullable LocalDate agreementDate) {}
