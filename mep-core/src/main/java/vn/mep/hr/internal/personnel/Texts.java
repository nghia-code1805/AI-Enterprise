package vn.mep.hr.internal.personnel;

import org.jspecify.annotations.Nullable;

/** Chuẩn hóa chuỗi tùy chọn của thân request. */
final class Texts {

    private Texts() {}

    static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
