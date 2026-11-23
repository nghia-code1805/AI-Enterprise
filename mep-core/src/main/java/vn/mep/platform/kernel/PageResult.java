package vn.mep.platform.kernel;

import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Page;

/**
 * Kết quả phân trang offset trả cho client (ADR 0014): các dòng của trang cùng số liệu để giao diện vẽ bộ chuyển trang.
 * Dạng JSON phẳng, không lộ cấu trúc nội bộ của Spring Data ({@code pageable}, {@code sort}, {@code numberOfElements}…).
 *
 * @param items      các dòng của trang này
 * @param page       số trang (từ 0)
 * @param size       kích thước trang đã yêu cầu (không phải số dòng thực có ở trang cuối)
 * @param totalItems tổng số dòng thỏa điều kiện, trên mọi trang
 * @param totalPages tổng số trang
 * @param <T>        kiểu phần tử, thường là DTO chứ không phải thực thể JPA
 */
public record PageResult<T>(List<T> items, int page, int size, long totalItems, int totalPages) {

    public PageResult {
        items = List.copyOf(items);
    }

    /** Đổi một {@link Page} của Spring Data thành kết quả trả cho client. */
    public static <T> PageResult<T> of(Page<T> page) {
        return new PageResult<>(
                page.getContent(), page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    /** Đổi kiểu từng phần tử (thực thể sang DTO), giữ nguyên số liệu phân trang. */
    public <R> PageResult<R> map(Function<? super T, ? extends R> mapper) {
        List<R> mapped = items.stream().<R>map(mapper).toList();
        return new PageResult<>(mapped, page, size, totalItems, totalPages);
    }
}
