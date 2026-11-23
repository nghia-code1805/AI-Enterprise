package vn.mep.platform.internal.web.idempotency;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Repository của {@link IdempotencyRecord}. Chỉ {@link IdempotencyStore} dùng, trong transaction của nó: phương thức
 * truy vấn khai báo thêm không tự mở transaction, nên gọi ngoài transaction thì không có tenant và thấy 0 dòng.
 */
public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, UUID> {

    /** Bản ghi của {@code (người dùng, khóa)}; tenant do RLS lọc theo transaction hiện tại. */
    Optional<IdempotencyRecord> findByUserIdAndIdempotencyKey(UUID userId, String idempotencyKey);
}
