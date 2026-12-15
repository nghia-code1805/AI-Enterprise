package vn.mep.accounting.internal.posting;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import vn.mep.accounting.internal.AccountingErrorCode;

/**
 * Các trường chung của sự kiện hạch toán ({@link vn.mep.platform.kernel.PostableEvent}) đọc từ JSON của sự kiện.
 *
 * @param documentType loại chứng từ nguồn
 * @param documentId   id chứng từ nguồn
 * @param docNo        số chứng từ nguồn
 * @param docDate      ngày chứng từ (quyết định kỳ)
 * @param orgUnitId    đơn vị của bút toán
 * @param description  diễn giải của sự kiện, nếu có
 */
record PostingEnvelope(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        @Nullable String description) {

    /**
     * Đọc các trường chung.
     *
     * @throws PostingFailure {@code POSTING_FIELD_INVALID} khi thiếu hay sai một trường bắt buộc
     */
    static PostingEnvelope parse(JsonNode payload) {
        String documentType = requiredText(payload, "documentType", 30);
        UUID documentId = uuid(payload, "documentId");
        String docNo = optionalText(payload, "docNo", 30);
        String date = requiredText(payload, "docDate", 10);
        LocalDate docDate;
        try {
            docDate = LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            throw invalid("Trường docDate không phải ngày dạng yyyy-MM-dd: " + date + ".");
        }
        UUID orgUnitId = uuid(payload, "orgUnitId");
        String description = optionalText(payload, "description", 500);
        return new PostingEnvelope(documentType, documentId, docNo, docDate, orgUnitId, description);
    }

    static UUID uuid(JsonNode payload, String field) {
        String text = requiredText(payload, field, 36);
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            throw invalid("Trường " + field + " không phải UUID: " + text + ".");
        }
    }

    private static String requiredText(JsonNode payload, String field, int maxLength) {
        String text = optionalText(payload, field, maxLength);
        if (text == null) {
            throw invalid("Nội dung sự kiện thiếu trường " + field + ".");
        }
        return text;
    }

    private static @Nullable String optionalText(JsonNode payload, String field, int maxLength) {
        JsonNode node = payload.get(field);
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (!node.isString() || node.stringValue().isBlank()) {
            throw invalid("Trường " + field + " phải là chuỗi khác rỗng.");
        }
        String text = node.stringValue().strip();
        if (text.length() > maxLength) {
            throw invalid("Trường " + field + " dài quá " + maxLength + " ký tự.");
        }
        return text;
    }

    private static PostingFailure invalid(String detail) {
        return new PostingFailure(AccountingErrorCode.POSTING_FIELD_INVALID, detail);
    }
}
