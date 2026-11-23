package vn.mep.platform.internal.web.idempotency;

import java.sql.SQLException;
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
 * (RLS) cũng do transaction đặt. Gọi ngoài transaction thì ném {@code IllegalTransactionStateException}.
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
     * Xóa bản ghi rồi {@code flush} ngay: Hibernate mặc định chạy {@code INSERT} trước {@code DELETE} khi flush, nên
     * không flush thì {@link #save} một bản ghi mới cùng khóa trong cùng transaction sẽ vấp chỉ mục duy nhất.
     */
    public void delete(IdempotencyRecord record) {
        repository.delete(record);
        repository.flush();
    }

    /**
     * Lưu bản ghi mới và {@code flush} ngay, để vi phạm chỉ mục duy nhất ({@code DataIntegrityViolationException})
     * lộ ra tại lời gọi này thay vì lúc commit.
     */
    public IdempotencyRecord save(IdempotencyRecord record) {
        return repository.saveAndFlush(record);
    }
}
