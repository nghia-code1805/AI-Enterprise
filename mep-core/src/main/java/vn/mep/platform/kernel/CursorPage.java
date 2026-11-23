package vn.mep.platform.kernel;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Một trang của phân trang keyset (ADR 0014): các dòng và {@code nextCursor} để lấy trang sau, {@code null} khi hết
 * dữ liệu. Giao diện coi {@code nextCursor} là chuỗi mờ đục và gửi lại nguyên văn qua tham số {@code cursor}.
 *
 * @param items      các dòng của trang này, theo {@code id} tăng dần
 * @param nextCursor cursor của trang sau, null ở trang cuối
 * @param <T>        kiểu phần tử, thường là DTO chứ không phải thực thể JPA
 */
public record CursorPage<T>(List<T> items, @Nullable String nextCursor) {

    public CursorPage {
        items = List.copyOf(items);
    }

    /**
     * Dựng trang từ kết quả truy vấn lấy {@link CursorQuery#limitPlusOne()} dòng: nếu có nhiều hơn {@code size} dòng thì
     * còn trang sau, cắt còn {@code size} dòng và mã hóa {@code id} của dòng cuối thành {@code nextCursor}.
     *
     * @param rows  các dòng truy vấn trả về, đã theo {@code id} tăng dần
     * @param size  {@link CursorQuery#size()}
     * @param idOf  lấy {@code id} của một dòng
     */
    public static <T> CursorPage<T> of(List<T> rows, int size, Function<? super T, UUID> idOf) {
        if (rows.size() <= size) {
            return new CursorPage<>(rows, null);
        }
        List<T> items = rows.subList(0, size);
        return new CursorPage<>(items, PagingSupport.encodeCursor(idOf.apply(items.get(size - 1))));
    }
}
