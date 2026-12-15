package vn.mep.accounting.internal.posting;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;

/**
 * Lớp chặn ở database của bộ hạch toán (ADR 0033): hàng đợi {@code acc.posting_event} chỉ đi tiến ({@code MEP08}: dòng mới không
 * là {@code IGNORED}, {@code POSTED}/{@code IGNORED} không đổi nữa), không xóa được, ràng buộc trạng thái – cột, và cách ly tenant
 * của ba bảng mới.
 */
@MepIntegrationTest
class PostingDatabaseIT {

    @Test
    void theQueueOnlyMovesForwardAndIsNeverDeleted() {
        UUID tenant = TenantFixtures.newTenant();
        UUID id = UUID.randomUUID();

        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, tenant, event(tenant, UUID.randomUUID(), "IGNORED", "'Bỏ qua thử'")))
                .as("dòng mới không được là IGNORED")
                .isEqualTo("MEP08");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenant,
                        event(tenant, UUID.randomUUID(), "ERROR", "null")
                                .replace("'MEP-ACC-POSTING-RULE-NOT-FOUND'", "null")))
                .as("ERROR phải có mã lỗi")
                .isEqualTo("23514");

        commit(tenant, event(tenant, id, "ERROR", "null"));
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenant,
                        "update acc.posting_event set attempts = 2, error_code = 'MEP-ACC-PERIOD-NOT-OPEN' where id = '"
                                + id + "'"))
                .as("dòng ERROR hạch toán lại được")
                .isEqualTo("OK");
        commit(
                tenant,
                "update acc.posting_event set status = 'IGNORED', ignore_reason = 'Bỏ qua thử' where id = '" + id
                        + "'");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.OWNER,
                        tenant,
                        "update acc.posting_event set status = 'ERROR', ignore_reason = null where id = '" + id + "'"))
                .as("IGNORED là trạng thái cuối, kể cả với chủ bảng")
                .isEqualTo("MEP08");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, tenant, "delete from acc.posting_event where id = '" + id + "'"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, tenant, event(tenant, UUID.randomUUID(), "POSTED", "null")))
                .as("POSTED phải có bút toán")
                .isEqualTo("23514");
    }

    @Test
    void anotherTenantSeesAndWritesNothing() {
        UUID tenant = TenantFixtures.newTenant();
        UUID other = TenantFixtures.newTenant();
        UUID rule = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        commit(tenant, rule(tenant, rule) + line(tenant, rule) + event(tenant, event, "ERROR", "null"));

        for (String table : new String[] {"posting_rule", "posting_rule_line", "posting_event"}) {
            assertThat(AsTenantUser.count(MepPostgres.APP, tenant, "select count(*) from acc." + table))
                    .as(table)
                    .isPositive();
            assertThat(AsTenantUser.count(MepPostgres.APP, other, "select count(*) from acc." + table))
                    .as("tenant khác không thấy " + table)
                    .isZero();
        }
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, other, rule(tenant, UUID.randomUUID())))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, other, event(tenant, UUID.randomUUID(), "ERROR", "null")))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, tenant, "delete from acc.posting_rule where id = '" + rule + "'"))
                .as("quy tắc không xóa, chỉ ngừng dùng")
                .isEqualTo("42501");
    }

    private static String rule(UUID tenant, UUID id) {
        return "insert into acc.posting_rule (id, tenant_id, event_code, effective_from, status, description, version,"
                + " created_at, created_by, updated_at, updated_by) values ('" + id + "', '" + tenant
                + "', 'TST-DB', date '2026-01-01' + (random() * 1000)::int, 'ACTIVE', 'Thử', 0, now(), '" + tenant
                + "', now(), '" + tenant + "');";
    }

    private static String line(UUID tenant, UUID rule) {
        return "insert into acc.posting_rule_line (id, tenant_id, posting_rule_id, line_no, side, account_code,"
                + " amount_field, version, created_at, created_by, updated_at, updated_by) values (gen_random_uuid(), '"
                + tenant + "', '" + rule + "', 1, 'DEBIT', '981', 'total', 0, now(), '" + tenant + "', now(), '"
                + tenant + "');";
    }

    private static String event(UUID tenant, UUID id, String status, String ignoreReason) {
        return "insert into acc.posting_event (id, tenant_id, event_id, event_type, event_code, payload, status, attempts,"
                + " error_code, ignore_reason, version, created_at, created_by, updated_at, updated_by) values ('" + id
                + "', '" + tenant + "', gen_random_uuid(), 'tst.PostingProbe', 'TST-PRB', '{}', '" + status
                + "', 1, 'MEP-ACC-POSTING-RULE-NOT-FOUND', " + ignoreReason + ", 0, now(), '" + tenant + "', now(), '"
                + tenant + "');";
    }

    private static void commit(UUID tenant, String sql) {
        MepPostgres.jdbcAs(MepPostgres.APP).execute((Connection connection) -> {
            connection.setAutoCommit(false);
            try {
                try (var setTenant = connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, tenant.toString());
                    setTenant.execute();
                }
                try (var statement = connection.createStatement()) {
                    statement.execute(sql);
                }
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
            return null;
        });
    }
}
