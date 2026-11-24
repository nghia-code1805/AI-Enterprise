package vn.mep.platform.kernel;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Lớp lưu trữ của chứng từ (mục 12.1): quyết định hạn lưu {@code retention_until}. Giá trị là chuỗi lưu ở cột
 * {@code retention_class} (mặc định {@code R10}).
 * <p>
 * Hạn tính theo <b>năm dương lịch</b> chứa ngày chứng từ (năm tài chính mặc định của Thông tư 99): ngày 31/12 của
 * (năm của ngày chứng từ + số năm lưu). Năm tài chính riêng của từng tenant làm ở GĐ 0/1 (ADR 0017).
 */
public enum RetentionClass {

    /** Lưu 5 năm. */
    R5(5),

    /** Lưu 10 năm (mặc định của chứng từ kế toán). */
    R10(10),

    /** Lưu vĩnh viễn: không có hạn. */
    PERM(0);

    private final int years;

    RetentionClass(int years) {
        this.years = years;
    }

    /**
     * Ngày hết hạn lưu của chứng từ lập vào {@code docDate}: 31/12 của năm {@code docDate} cộng số năm lưu; rỗng với
     * {@link #PERM}.
     */
    public Optional<LocalDate> retentionUntil(LocalDate docDate) {
        if (this == PERM) {
            return Optional.empty();
        }
        return Optional.of(LocalDate.of(docDate.getYear() + years, 12, 31));
    }
}
