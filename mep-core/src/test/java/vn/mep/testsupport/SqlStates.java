package vn.mep.testsupport;

import java.sql.SQLException;
import org.jspecify.annotations.Nullable;

/**
 * Lấy mã SQLState từ lỗi do PostgreSQL trả về. Spring và Hibernate bọc {@link SQLException} trong nhiều lớp ngoại lệ
 * ({@code DataAccessException}, {@code PersistenceException}, ...), nên test không so khớp theo kiểu ngoại lệ ngoài
 * mà đọc mã ở {@link SQLException} đầu tiên trong chuỗi nguyên nhân.
 */
public final class SqlStates {

    private SqlStates() {}

    /**
     * SQLState của {@link SQLException} đầu tiên trong chuỗi nguyên nhân của {@code thrown}.
     *
     * @return mã SQLState (5 ký tự, ví dụ {@code 42501} hoặc mã riêng {@code MEP01}); {@code null} nếu chuỗi nguyên nhân
     *     không có {@link SQLException}, hoặc {@link SQLException} đó không có SQLState
     */
    public static @Nullable String of(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return sql.getSQLState();
            }
        }
        return null;
    }
}
