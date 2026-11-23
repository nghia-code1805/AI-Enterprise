package vn.mep.platform.kernel;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;

/**
 * Tham số phân trang keyset (ADR 0014) cho bảng lớn, nơi offset chậm dần theo số trang: {@code cursor} là
 * {@code nextCursor} của trang trước (mờ đục với client; thực chất là {@code id} của dòng cuối trang đó), {@code size}
 * như phân trang offset. Truy vấn lấy các dòng có {@code id} lớn hơn {@link #after()}, theo {@code id} tăng dần, với
 * {@link #limitPlusOne()} dòng để biết còn trang sau hay không ({@link CursorPage#of}).
 * <p>
 * <b>Thứ tự UUID.</b> Thứ tự "tăng theo thời gian" của UUID v7 chỉ đúng khi so sánh trong PostgreSQL ({@code uuid}
 * so từng byte không dấu): truy vấn phải để database sắp xếp và so {@code id > :after}. Không sắp xếp hay so sánh UUID
 * bằng {@link UUID#compareTo} của Java: nó so hai nửa 64 bit <i>có dấu</i> nên cho thứ tự khác khi bit cao của nửa nào
 * đó bằng 1.
 * <p>
 * <b>Giới hạn.</b> Keyset hiện chỉ theo {@code id}; danh sách cần thứ tự khác (theo mã, ngày, số tiền) thì dùng phân
 * trang offset ({@link PageQuery}).
 *
 * @param after {@code id} của dòng cuối trang trước; null cho trang đầu
 * @param size  số dòng mỗi trang, từ 1 đến {@link PageQuery#MAX_SIZE}
 */
public record CursorQuery(@Nullable UUID after, int size) {

    public CursorQuery {
        if (size < 1 || size > PageQuery.MAX_SIZE) {
            throw new IllegalArgumentException("size phải từ 1 đến " + PageQuery.MAX_SIZE + ", nhận " + size);
        }
    }

    /**
     * Phân tích tham số thô của request; cursor hoặc size sai thì gom lỗi và ném một lần.
     *
     * @param cursor giá trị {@code cursor}; vắng hoặc rỗng là trang đầu
     * @param size   giá trị {@code size}; vắng hoặc rỗng là {@link PageQuery#DEFAULT_SIZE}
     * @throws BusinessException {@code INVALID_PARAMETER} với {@code errors[]} theo field {@code cursor}, {@code size}
     */
    public static CursorQuery parse(@Nullable String cursor, @Nullable String size) {
        List<FieldViolation> violations = new ArrayList<>();
        UUID after = null;
        if (cursor != null && !cursor.isBlank()) {
            after = PagingSupport.decodeCursor(cursor.strip());
            if (after == null) {
                violations.add(
                        new FieldViolation("cursor", "Con trỏ trang không hợp lệ; dùng nextCursor của trang trước"));
            }
        }
        int pageSize = PagingSupport.parseSize(size, violations);
        PagingSupport.failIfAny(violations);
        return new CursorQuery(after, pageSize);
    }

    /** Giới hạn cho truy vấn: một dòng nhiều hơn {@link #size()}, dòng thừa cho biết còn trang sau. */
    public Limit limitPlusOne() {
        return Limit.of(size + 1);
    }
}
