package vn.mep.platform.internal.web.idempotency;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository của {@link IdempotencyRecord}. Chỉ {@link IdempotencyStore} dùng, trong transaction của nó: phương thức
 * truy vấn khai báo thêm không tự mở transaction, nên gọi ngoài transaction thì không có tenant và thấy 0 dòng.
 */
public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, UUID> {

    /** Bản ghi của {@code (người dùng, khóa)}; tenant do RLS lọc theo transaction hiện tại. */
    Optional<IdempotencyRecord> findByUserIdAndIdempotencyKey(UUID userId, String idempotencyKey);

    /**
     * Xóa theo id, <b>không</b> kiểm {@code version}, và trả số dòng đã xóa (0 khi dòng đã mất). Khác {@code delete(entity)}
     * của Spring Data: xóa thực thể có {@code @Version} thì câu {@code DELETE} có {@code and version = ?}; dòng đã bị job
     * dọn xóa trước thì 0 dòng và Hibernate ném {@code StaleObjectStateException}. Ở đây dòng đã mất là kết quả mong muốn.
     * Gọi trong transaction của người gọi (tenant do RLS lọc).
     */
    @Modifying(flushAutomatically = true)
    @Query("delete from IdempotencyRecord r where r.id = :id")
    int deleteByRecordId(@Param("id") UUID id);
}
