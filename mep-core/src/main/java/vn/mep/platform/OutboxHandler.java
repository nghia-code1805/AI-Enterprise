package vn.mep.platform;

import java.util.Set;

/**
 * Bên xử lý một loại sự kiện outbox (ADR 0002, ADR 0017). Module khai báo handler là một bean Spring cài interface này;
 * worker tự tìm tất cả và gọi theo {@link #eventType()}.
 * <p>
 * <b>Mỗi cặp (sự kiện, handler) chạy trong một transaction riêng</b>, dưới đúng tenant của sự kiện và một danh tính hệ
 * thống mang các {@link #permissions()} đã khai báo: {@code @PreAuthorize} ở service mà handler gọi vẫn chạy và đòi đúng
 * những quyền đó. Handler thành công thì cặp được ghi nhận và không chạy lại; handler ném ngoại lệ thì transaction của
 * nó rollback, sự kiện được thử lại sau một khoảng giãn cách (handler khác của cùng sự kiện đã xong thì không chạy lại).
 * <p>
 * Handler phải:
 * <ul>
 *   <li><b>chịu được chạy lại</b>: transaction của handler và việc ghi nhận "đã xong" cùng commit, nhưng việc gọi ra ngoài
 *       (HTTP, email) không rollback được; dùng {@link OutboxMessage#eventId()} làm khóa chống trùng ở đó;</li>
 *   <li><b>đúng với mọi thứ tự sự kiện của cùng một aggregate</b>: thứ tự không được bảo đảm (xem
 *       {@link PlatformApi#publish});</li>
 *   <li>không đổi tenant hay danh tính (worker đã đặt sẵn) và không tự mở transaction độc lập cho dữ liệu cần nguyên
 *       tử với việc ghi nhận.</li>
 * </ul>
 *
 * @param <P> kiểu nội dung của sự kiện, dựng lại từ JSON đã ghi bằng mapper khoan dung (field lạ bị bỏ qua)
 */
public interface OutboxHandler<P> {

    /**
     * Tên handler, duy nhất trong toàn lõi, khớp {@code ^[a-z][a-z0-9-]{2,99}$} (ví dụ {@code accounting-posting}). Nó là
     * khóa ghi nhận "đã xử lý" ({@code plt.outbox_handled.handler}) và tên danh tính {@code outbox:<tên>} của worker:
     * đổi tên là coi như handler mới và các sự kiện chưa DONE sẽ chạy lại với nó.
     */
    String name();

    /** Loại sự kiện handler xử lý, dạng {@code <module>.<Tên>} (cùng dạng với {@link PlatformApi#publish}). */
    String eventType();

    /** Kiểu của nội dung sự kiện, để worker dựng {@code P} từ JSON. */
    Class<P> payloadType();

    /**
     * Quyền handler cần khi gọi service có {@code @PreAuthorize}. Mặc định không có quyền nào; handler tự khai báo, không
     * có quyền mặc định cho worker (ADR 0017).
     */
    default Set<String> permissions() {
        return Set.of();
    }

    /**
     * Xử lý một sự kiện. Ném ngoại lệ để báo thất bại và được thử lại.
     *
     * @param message phần phong bì của sự kiện
     * @param payload nội dung đã giải mã
     */
    void handle(OutboxMessage message, P payload);
}
