package vn.mep.platform.internal.web.idempotency;

import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Kho lưu phản hồi theo {@code Idempotency-Key} (ADR 0014). Mọi phương thức <b>bắt buộc</b> đang trong một
 * transaction ({@link Propagation#MANDATORY}): khóa advisory của PostgreSQL gắn với transaction, và {@code app.tenant_id}
 * (RLS) cũng do transaction đặt. Gọi ngoài transaction thì ném {@code IllegalTransactionStateException}. Ngoại lệ duy
 * nhất là {@link #purgeExpired} của job dọn: tự mở transaction và không cần tenant.
 * <p>
 * Cách dùng của bộ lọc: trong một transaction bao cả request, {@link #lock} trước, rồi {@link #find}; có bản ghi còn
 * hạn thì phát lại, quá hạn thì {@link #delete} rồi chạy request và {@link #save} phản hồi mới. Khóa nhả khi
 * transaction kết thúc (commit hoặc rollback), nên request thứ hai cùng khóa chỉ thấy bản ghi sau khi request đầu đã
 * commit.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class IdempotencyStore {

    /** SQLState {@code lock_not_available}: câu lệnh chờ khóa quá {@code lock_timeout}. */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private final IdempotencyRecordRepository repository;
    private final JdbcClient jdbc;

    public IdempotencyStore(IdempotencyRecordRepository repository, JdbcClient jdbc) {
        this.repository = repository;
        this.jdbc = jdbc;
    }

    /**
     * Lấy khóa advisory theo {@code (tenant, người dùng, khóa)}, giữ tới hết transaction. Hai transaction cùng bộ ba
     * này chạy nối tiếp nhau; bộ ba khác nhau không chờ nhau (trừ khi hai giá trị băm trùng, khi đó chỉ chờ thừa chứ
     * không sai kết quả).
     * <p>
     * Chờ quá {@code lock_timeout} ({@code mep.db.lock-timeout}) thì PostgreSQL báo SQLState {@code 55P03}. Bộ dịch lỗi
     * SQL của Spring không có mã này cho PostgreSQL (lỗi ra là {@link UncategorizedSQLException}, khác với lỗi khóa dòng
     * qua JPA), nên ở đây dịch thành {@link CannotAcquireLockException} để người gọi bắt được theo kiểu.
     *
     * @throws CannotAcquireLockException khi chờ quá {@code lock_timeout}; nguyên nhân là lỗi SQL gốc
     */
    public void lock(UUID tenantId, UUID userId, String key) {
        try {
            jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:k, 0))")
                    .param("k", tenantId + ":" + userId + ":" + key)
                    .query(resultSet -> {});
        } catch (DataAccessException e) {
            if (isLockTimeout(e)) {
                throw new CannotAcquireLockException(
                        "Hết thời gian chờ khóa chống gửi trùng (lock_timeout) của tenant " + tenantId, e);
            }
            throw e;
        }
    }

    private static boolean isLockTimeout(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return LOCK_NOT_AVAILABLE.equals(sql.getSQLState());
            }
        }
        return false;
    }

    /** Bản ghi của {@code (người dùng, khóa)} trong tenant hiện tại, kể cả bản đã quá hạn (người gọi tự xét hạn). */
    public Optional<IdempotencyRecord> find(UUID userId, String key) {
        return repository.findByUserIdAndIdempotencyKey(userId, key);
    }

    /**
     * Xóa bản ghi theo id, <b>không</b> kiểm phiên bản, và dung thứ dòng đã bị xóa trước. Bản ghi quá hạn có thể bị job
     * dọn ({@link #purgeExpired}) xóa giữa lúc bộ lọc {@link #find} và lúc xóa; xóa thực thể có {@code @Version} khi đó
     * là 0 dòng và ra {@code StaleObjectStateException}, tức 409 {@code MEP-API-CONFLICT} cho một {@code POST} hợp lệ.
     * <p>
     * Câu {@code DELETE} chạy ngay (không đợi flush cuối transaction) nên {@link #save} một bản ghi mới cùng khóa trong
     * cùng transaction không vấp chỉ mục duy nhất (Hibernate mặc định chạy {@code INSERT} trước {@code DELETE} khi
     * flush). Thực thể {@code record} vẫn nằm trong persistence context nhưng không bị sửa, nên không sinh thêm câu
     * lệnh nào lúc commit.
     */
    public void delete(IdempotencyRecord record) {
        repository.deleteByRecordId(record.requireId());
    }

    /**
     * Lưu bản ghi mới và {@code flush} ngay, để vi phạm chỉ mục duy nhất ({@code DataIntegrityViolationException})
     * lộ ra tại lời gọi này thay vì lúc commit.
     */
    public IdempotencyRecord save(IdempotencyRecord record) {
        return repository.saveAndFlush(record);
    }

    /**
     * Xóa tối đa {@code batchSize} bản ghi đã quá hạn của <b>mọi tenant</b> (job dọn của worker, ADR 0016), trả số bản ghi
     * đã xóa; nhỏ hơn {@code batchSize} nghĩa là đã hết bản ghi quá hạn. {@code batchSize} nhỏ hơn 1 được kẹp thành 1,
     * lớn hơn 10000 kẹp thành 10000 (ở hàm {@code plt.purge_idempotency_records}).
     * <p>
     * Khác các phương thức còn lại của lớp: không cần transaction có sẵn mà tự mở một transaction
     * ({@link Propagation#REQUIRED}, tham gia nếu đã có), và không cần tenant: RLS của bảng chỉ cho thấy dòng của
     * tenant hiện tại, nên việc xóa chéo tenant do hàm {@code SECURITY DEFINER} của {@code mep_cross_tenant} làm. Hàm chỉ
     * trả số đếm.
     * <p>
     * Quá hạn là {@code expires_at <= now}, giống {@code IdempotencyFilter} (bản ghi bị coi là chưa có khi
     * {@code !expiresAt.isAfter(now)}). Thời điểm do người gọi truyền (bean {@code Clock}), không lấy giờ database.
     *
     * @param now thời điểm làm mốc; bản ghi có {@code expires_at} không muộn hơn mốc này bị xóa
     * @param batchSize số bản ghi tối đa xóa trong lần gọi này
     * @return số bản ghi đã xóa
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public int purgeExpired(Instant now, int batchSize) {
        // Cột là timestamptz (micro giây): cắt phần nano để mốc so sánh khớp độ chính xác của database, không bị làm
        // tròn lên.
        OffsetDateTime cutoff = OffsetDateTime.ofInstant(now.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
        Integer purged = jdbc.sql("select plt.purge_idempotency_records(cast(:now as timestamptz), :batch)")
                .param("now", cutoff)
                .param("batch", batchSize)
                .query(Integer.class)
                .single();
        return purged;
    }
}
