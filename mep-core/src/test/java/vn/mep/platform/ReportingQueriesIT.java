package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.kernel.ReportingQueries;
import vn.mep.platform.kernel.ReportingUnavailableException;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.SqlStates;

/** Điều kiện của mỗi lần đọc báo cáo (thiết kế GĐ 5 mục 2.1, 2.2). Bản sao tắt và role sai ở {@code ReportingDataSourceGuardIT}. */
@MepIntegrationTest
class ReportingQueriesIT {

    @Autowired
    ReportingQueries queries;

    @Test
    void everyReadIsAReadOnlySnapshotOfOneTenantWithATimeLimit() {
        List<String> settings = asTenant(
                TENANT_A,
                () -> queries.read(jdbc -> List.of(
                                text(jdbc, "select current_user::text"),
                                text(jdbc, "select current_setting('app.tenant_id')"),
                                text(jdbc, "select current_setting('transaction_read_only')"),
                                text(jdbc, "select current_setting('transaction_isolation')"),
                                text(jdbc, "select current_setting('statement_timeout')")))
                        .value());

        assertThat(settings).containsExactly("mep_readonly", TENANT_A.toString(), "on", "repeatable read", "15s");
    }

    @Test
    void dataAsOfIsTheTimeOfTheReadOnAPrimaryDatabase() {
        ReportingQueries.Snapshot<Instant> snapshot = asTenant(
                TENANT_A,
                () -> queries.read(jdbc -> jdbc.sql("select clock_timestamp()")
                        .query((rs, n) -> rs.getObject(1, OffsetDateTime.class).toInstant())
                        .single()));

        assertThat(snapshot.dataAsOf()).isBetween(snapshot.value().minus(Duration.ofSeconds(10)), snapshot.value());
    }

    @Test
    void withoutATenantTheReadIsRefusedInsteadOfReturningNothing() {
        assertThatIllegalStateException().isThrownBy(() -> queries.read(jdbc -> 1));
    }

    /** Một báo cáo quá hạn trả 503 cho chính nó, không khóa các báo cáo khác. */
    @Test
    void aTimedOutStatementIsUnavailableButTheNextReadRuns() {
        assertThatThrownBy(() -> asTenant(
                        TENANT_A,
                        () -> queries.read(jdbc -> {
                            text(jdbc, "select set_config('statement_timeout', '100', true)");
                            return text(jdbc, "select pg_sleep(5)::text");
                        })))
                .isInstanceOf(ReportingUnavailableException.class);

        assertThat(asTenant(TENANT_A, () -> queries.read(jdbc -> text(jdbc, "select 'ok'")))
                        .value())
                .isEqualTo("ok");
    }

    /** Lỗi của chính câu lệnh là lỗi lập trình: che thành "tạm thời không xem được" thì không ai tìm ra. */
    @Test
    void aFaultyStatementIsNotDisguisedAsAnOutage() {
        assertThatThrownBy(() ->
                        asTenant(TENANT_A, () -> queries.read(jdbc -> text(jdbc, "select x from bi.khong_co"))))
                .isInstanceOf(DataAccessException.class)
                .satisfies(thrown -> assertThat(SqlStates.of(thrown)).isEqualTo("42P01"));
    }

    private static String text(JdbcClient jdbc, String sql) {
        return jdbc.sql(sql).query(String.class).single();
    }
}
