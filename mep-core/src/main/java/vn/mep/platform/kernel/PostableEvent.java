package vn.mep.platform.kernel;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Phần chung của mọi sự kiện mà bộ hạch toán ghi thành bút toán (ADR 0003, ADR 0033). Record sự kiện trong
 * {@code vn.mep.<module>.events} cài interface này, nên JSON của sự kiện (tên trường = tên thành phần của record) luôn có các
 * trường {@code documentType}, {@code documentId}, {@code docNo}, {@code docDate}, {@code orgUnitId} mà bộ hạch toán đọc. Số
 * liệu riêng của từng loại (số tiền, đối tượng, dòng) là thành phần khác của record, được quy tắc hạch toán trỏ tới bằng đường dẫn
 * trường. Sự kiện sinh công nợ (hóa đơn) có thể thêm thành phần {@code dueDate} ({@code LocalDate}): hạn thanh toán của khoản công
 * nợ mở (ADR 0034).
 */
public interface PostableEvent {

    /** Loại chứng từ nguồn ({@code CASH_RECEIPT}…), trùng {@code DocumentEntity.documentType()}. */
    String documentType();

    /** Id chứng từ nguồn; cùng {@link #documentType()} chọn {@link DocumentPostingTarget} đặt {@code POSTED}. */
    UUID documentId();

    /** Số chứng từ nguồn (đã cấp khi duyệt), ghi vào bút toán để tra ngược. */
    @Nullable
    String docNo();

    /** Ngày chứng từ = ngày hạch toán: quyết định kỳ kế toán. */
    LocalDate docDate();

    /** Đơn vị (pháp nhân, chi nhánh) của chứng từ: đơn vị của bút toán. */
    UUID orgUnitId();
}
