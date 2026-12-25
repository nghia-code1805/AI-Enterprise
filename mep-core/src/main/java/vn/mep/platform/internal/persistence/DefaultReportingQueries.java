package vn.mep.platform.internal.persistence;

import com.github.benmanes.caffeine.cache.Ticker;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.kernel.ReportingQueries;
import vn.mep.platform.kernel.ReportingUnavailableException;
import vn.mep.platform.kernel.TenantContext;

/**
 * {@link ReportingQueries} trên pool {@code mep-reporting}. Transaction manager của pool này là của riêng lớp, <b>không</b> là bean:
 * bean thứ hai làm mọi {@code @Transactional} mơ hồ.
 */
final class DefaultReportingQueries implements ReportingQueries {

    private static final Logger log = LoggerFactory.getLogger(DefaultReportingQueries.class);

    /**
     * Câu lệnh đầu của mọi transaction: đặt tenant, thời gian tối đa và đọc mốc số liệu cùng lúc với ảnh dữ liệu ({@code REPEATABLE READ}
     * chụp ảnh ở câu lệnh đầu). {@code set_config(…, true)} chạy được trong transaction chỉ đọc và trên bản sao.
     */
    private static final String OPEN = "select set_config('app.tenant_id', :tenant, true),"
            + " set_config('statement_timeout', :timeout, true),"
            + " case when pg_is_in_recovery() then pg_last_xact_replay_timestamp() else now() end as data_as_of";

    /**
     * SQLState khiến lần đọc thất bại mà không do câu lệnh sai: quá hạn hoặc bị hủy, xung đột với việc phát lại nhật ký trên bản sao, hết kết nối.
     * Mất kết nối và bản sao đang tắt (lớp {@code 08}, {@code 57P}) xét riêng ở {@link #translate}.
     */
    private static final Set<String> TRANSIENT_STATES = Set.of("57014", "40001", "40P01", "53300", "55P03");

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final ReportingRoleGuard roleGuard;
    private final ReportingQueryProperties properties;
    private final Ticker ticker;

    /** Giờ đơn điệu (nano giây) tới lúc được thử nối lại; {@code null} khi lần nối gần nhất thành công. */
    private final AtomicReference<@Nullable Long> closedUntil = new AtomicReference<>();

    DefaultReportingQueries(
            DataSource reportingDataSource,
            JdbcClient jdbc,
            ReportingRoleGuard roleGuard,
            ReportingQueryProperties properties,
            Ticker ticker) {
        this.jdbc = jdbc;
        this.roleGuard = roleGuard;
        this.properties = properties;
        this.ticker = ticker;
        this.transaction = new TransactionTemplate(new DataSourceTransactionManager(reportingDataSource));
        this.transaction.setReadOnly(true);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Override
    public <T> Snapshot<T> read(Function<JdbcClient, T> query) {
        UUID tenant = TenantContext.requireTenantId();
        Long until = closedUntil.get();
        if (until != null && ticker.read() - until < 0) {
            throw new ReportingUnavailableException("Vừa không nối được nguồn số liệu báo cáo, chưa thử lại.", null);
        }
        try {
            roleGuard.requireVerified();
            Snapshot<T> snapshot = Objects.requireNonNull(transaction.execute(status -> {
                Instant dataAsOf = open(tenant);
                return new Snapshot<>(query.apply(jdbc), dataAsOf);
            }));
            closedUntil.set(null);
            return snapshot;
        } catch (TransactionException | DataAccessException failure) {
            throw translate(failure);
        }
    }

    private Instant open(UUID tenant) {
        // Tenant và thời gian tối đa chỉ có hiệu lực trong transaction này (tham số thứ ba là true).
        return jdbc.sql(OPEN)
                .param("tenant", tenant.toString())
                .param("timeout", String.valueOf(properties.statementTimeout().toMillis()))
                .query((rs, n) -> Optional.ofNullable(rs.getObject("data_as_of", OffsetDateTime.class)))
                .single()
                .orElseThrow(() -> new ReportingUnavailableException("Bản sao đọc chưa phát lại giao dịch nào.", null))
                .toInstant();
    }

    /** Lỗi hạ tầng thành {@link ReportingUnavailableException}; lỗi của chính câu lệnh (sai cú pháp, thiếu quyền) giữ nguyên để lộ ra. */
    private RuntimeException translate(RuntimeException failure) {
        String state = sqlState(failure);
        boolean unreachable = failure instanceof TransactionException
                || failure instanceof CannotGetJdbcConnectionException
                || (state != null && (state.startsWith("08") || state.startsWith("57P")));
        if (unreachable) {
            closedUntil.set(ticker.read() + properties.retryAfter().toNanos());
            log.warn(
                    "Pool {} không đọc được, báo cáo trả 503; thử nối lại sau {} giây.",
                    ReportingDataSourceConfiguration.POOL_NAME,
                    properties.retryAfter().toSeconds(),
                    failure);
            return new ReportingUnavailableException("Không nối được nguồn số liệu báo cáo.", failure);
        }
        if (state != null && TRANSIENT_STATES.contains(state)) {
            log.warn("Một lần đọc báo cáo bị hủy (SQLState {}).", state, failure);
            return new ReportingUnavailableException("Lần đọc báo cáo bị hủy.", failure);
        }
        return failure;
    }

    private static @Nullable String sqlState(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }
}
