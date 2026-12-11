package vn.mep.masterdata.internal.importing;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Nhớ khóa (mã, mã số thuế) đã gặp ở dòng trước của cùng tệp để báo trùng trong tệp; không phân biệt hoa thường. */
final class SeenKeys {

    private final Map<String, Integer> firstRow = new HashMap<>();

    /** Ghi nhận khóa ở dòng {@code rowNo}; trả số dòng đã dùng khóa này trước đó, hoặc {@code null} nếu là lần đầu. */
    @Nullable
    Integer record(String key, int rowNo) {
        return firstRow.putIfAbsent(key.toLowerCase(Locale.ROOT), rowNo);
    }
}
