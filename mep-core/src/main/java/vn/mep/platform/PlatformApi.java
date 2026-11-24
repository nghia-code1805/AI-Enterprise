package vn.mep.platform;

import java.util.UUID;

/**
 * API công khai của module <b>Nền tảng</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Hiện cung cấp việc ghi sự kiện vào outbox và báo thay đổi cho giao diện (change feed); thêm dần khi làm GĐ 0. Dự kiến còn:
 * <ul>
 *   <li>tenant và đơn vị (pháp nhân, chi nhánh) của phiên hiện tại;</li>
 *   <li>kiểm tra quyền và phạm vi dữ liệu;</li>
 *   <li>cấp số chứng từ khi duyệt (theo tenant + loại + năm);</li>
 *   <li>khởi động và tra cứu luồng phê duyệt;</li>
 *   <li>tra tham số pháp lý theo ngày hiệu lực.</li>
 * </ul>
 */
public interface PlatformApi {

    /**
     * Ghi một sự kiện vào hàng đợi outbox ({@code plt.outbox_event}) để worker xử lý sau (ADR 0002, ADR 0017).
     * <p>
     * <b>Cùng transaction với chứng từ:</b> phải gọi khi đang có một transaction (ném
     * {@code IllegalTransactionStateException} nếu không), và dòng sự kiện nằm trong chính transaction đó. Chứng từ và
     * sự kiện cùng được ghi hoặc cùng mất: transaction rollback thì sự kiện mất theo, không bao giờ có sự kiện cho một
     * chứng từ không tồn tại, hay chứng từ đã ghi mà thiếu sự kiện.
     * <p>
     * <b>Không có thứ tự theo aggregate:</b> worker xử lý theo lô, nhiều worker cùng lúc, và sự kiện lỗi được thử lại
     * sau một khoảng giãn cách, nên hai sự kiện của cùng một {@code aggregateId} có thể được handler nhận theo thứ tự
     * khác với thứ tự ghi. Handler phải đúng với mọi thứ tự (đọc trạng thái hiện tại của chứng từ thay vì tin vào thứ
     * tự sự kiện) và chịu được việc chạy lại.
     * <p>
     * Tenant lấy từ {@code TenantContext}, người ghi ({@code created_by}) là người dùng của phiên, {@code trace_id}
     * lấy từ MDC ({@code traceId}) nên lần theo được log của request phát sinh sự kiện. Không nhận tenant từ tham số.
     * <p>
     * Lỗi của {@code publish} (kể cả {@code IllegalArgumentException}) đánh dấu transaction của người gọi chỉ còn rollback:
     * người gọi bắt lỗi rồi vẫn cố commit thì nhận {@code UnexpectedRollbackException}, nên không thể ghi chứng từ mà thiếu
     * sự kiện của nó.
     *
     * @param eventType     loại sự kiện dạng {@code <module>.<Tên>} khớp {@code ^[a-z]{2,4}\.[A-Z][A-Za-z0-9]{2,80}$}
     *                      (ví dụ {@code sal.InvoiceApproved}); handler đăng ký theo loại này
     * @param aggregateType loại đối tượng phát sinh sự kiện dạng {@code <module>.<bảng>} khớp
     *                      {@code ^[a-z]{2,4}\.[a-z][a-z0-9_]{1,60}$} (ví dụ {@code sal.invoice})
     * @param aggregateId   id của đối tượng phát sinh sự kiện (id chứng từ)
     * @param payload       nội dung sự kiện, tuần tự hóa bằng JSON theo quy ước của lõi (số tiền là chuỗi, ngày ISO-8601);
     *                      tối đa 65536 byte sau khi tuần tự hóa. Chỉ nên mang id và số liệu handler cần, không mang
     *                      cả chứng từ
     * @return id của sự kiện vừa ghi
     * @throws IllegalArgumentException loại sự kiện hay loại aggregate sai dạng, hoặc payload quá 65536 byte
     * @throws IllegalStateException    ngoài mọi phạm vi {@code TenantContext}
     */
    UUID publish(String eventType, String aggregateType, UUID aggregateId, Object payload);

    /**
     * Báo cho giao diện rằng đối tượng {@code (topic, entityId)} của tenant hiện tại vừa đổi (ADR 0007, ADR 0017): thêm một dòng
     * vào change feed ({@code plt.change_feed}) để {@code GET /api/updates?since=} của người dùng cùng tenant báo "có thay đổi
     * mới" ở lần hỏi kế tiếp (tối đa chừng 15 giây). Change feed chỉ mang id và loại đối tượng; giao diện tải lại đối tượng qua
     * API của module nguồn nên vẫn bị kiểm quyền ở đó.
     * <p>
     * <b>Cùng transaction với dữ liệu đã đổi:</b> phải gọi khi đang có một transaction (ném
     * {@code IllegalTransactionStateException} nếu không). Transaction rollback thì thay đổi cũng mất, không bao giờ có thông
     * báo cho một thay đổi không xảy ra. Cùng {@code (topic, entityId)} gọi nhiều lần trong một transaction chỉ ghi một dòng,
     * nên gọi ở mọi chỗ ghi mà không sợ trùng.
     * <p>
     * <b>Phiên bản do database cấp lúc commit</b> (không phải lúc gọi hàm này): trong một tenant, thay đổi commit sau luôn có
     * phiên bản lớn hơn, nên giao diện giữ phiên bản đã đọc thì không bao giờ sót thay đổi của transaction commit muộn. Hệ quả:
     * các transaction của cùng một tenant có gọi hàm này xếp hàng ở lúc commit (một khóa ngắn, nhả ngay khi commit xong), và
     * transaction không nên mở lâu hơn thời hạn lưu của change feed (24 giờ).
     * <p>
     * Tenant lấy từ {@code TenantContext}, người đổi ({@code changed_by}) là người dùng của phiên; không nhận tenant từ tham số.
     * Lỗi của hàm này đánh dấu transaction của người gọi chỉ còn rollback, như {@link #publish}.
     *
     * @param topic    loại đối tượng dạng {@code <module>.<bảng>} khớp {@code ^[a-z]{2,4}\.[a-z][a-z0-9_]{1,60}$} (cùng dạng
     *                 {@code aggregateType} của {@link #publish}, ví dụ {@code sal.sales_order})
     * @param entityId id của đối tượng đã đổi
     * @throws IllegalArgumentException {@code topic} sai dạng
     * @throws IllegalStateException    ngoài mọi phạm vi {@code TenantContext}
     */
    void notifyChange(String topic, UUID entityId);
}
