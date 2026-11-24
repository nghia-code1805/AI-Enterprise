package vn.mep.platform;

import java.util.UUID;

/**
 * API công khai của module <b>Nền tảng</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Hiện cung cấp việc ghi sự kiện vào outbox; thêm dần khi làm GĐ 0. Dự kiến còn:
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
}
