package vn.mep.platform.kernel;

import java.util.UUID;
import org.hibernate.id.uuid.UuidVersion7Strategy;

/**
 * Sinh khóa chính {@code uuid} v7 cho dòng ghi <b>ngoài JPA</b> (JDBC viết tay: nhật ký job, outbox, change feed, nhật ký
 * thay đổi; ADR 0010). Thực thể JPA không gọi lớp này: {@link BaseEntity} để Hibernate cấp id lúc lưu.
 * <p>
 * Dùng đúng bộ sinh mà {@code @UuidGenerator(style = VERSION_7)} của {@link BaseEntity} dùng
 * ({@link UuidVersion7Strategy#INSTANCE}), nên id của hai đường cùng một kiểu và cùng một thứ tự theo thời gian: 48 bit
 * đầu là thời điểm tính bằng mili giây, nên chỉ mục khóa chính được ghi gần như tuần tự. Trong một tiến trình, id sinh
 * sau luôn lớn hơn id sinh trước (bộ sinh giữ bộ đếm trong cùng một mili giây), nhưng giữa nhiều tiến trình chỉ đảm bảo
 * theo mili giây. Code nghiệp vụ không tự dựng {@code UUID.randomUUID()} (v4, ngẫu nhiên, làm phân mảnh chỉ mục) và không
 * gọi thẳng lớp của Hibernate: có một chỗ duy nhất để đổi nếu bộ sinh đổi.
 */
public final class Ids {

    private Ids() {}

    /** Một id {@code uuid} v7 mới. */
    public static UUID newId() {
        // Bộ sinh không đọc phiên Hibernate nên truyền null (như Hibernate tự làm khi không có phiên).
        return UuidVersion7Strategy.INSTANCE.generateUuid(null);
    }
}
