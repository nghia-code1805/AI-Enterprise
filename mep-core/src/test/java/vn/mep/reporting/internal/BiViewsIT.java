package vn.mep.reporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static vn.mep.testsupport.TenantFixtures.runAsTenant;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.ReportingQueries;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.TenantFixtures;

/**
 * Cách ly doanh nghiệp qua <b>mọi</b> view của {@code bi} (ADR 0060). Danh sách view lấy từ catalog, nên thêm view mà không thêm dữ liệu
 * mẫu ở {@link #seed} thì {@link #everyViewShowsOnlyTheCurrentTenant} đỏ: view rỗng không chứng minh được gì.
 */
@MepIntegrationTest
class BiViewsIT {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    @Qualifier("reportingJdbcClient")
    JdbcClient reportingJdbc;

    @Autowired
    ReportingQueries queries;

    @Autowired
    TransactionTemplate tx;

    UUID mine;
    UUID other;

    @BeforeEach
    void setUp() {
        mine = TenantFixtures.newTenant();
        other = TenantFixtures.newTenant();
        seed(mine);
        seed(other);
    }

    @Test
    void everyViewShowsOnlyTheCurrentTenant() {
        List<String> views = views();
        assertThat(views).contains("bi.item", "bi.customer", "bi.org_unit", "bi.warehouse");

        for (String view : views) {
            assertThat(tenantsSeenBy(mine, view))
                    .as("%s dưới doanh nghiệp này", view)
                    .containsExactly(mine);
            assertThat(tenantsSeenBy(other, view))
                    .as("%s dưới doanh nghiệp kia", view)
                    .containsExactly(other);
        }
    }

    @Test
    void withoutATenantEveryViewIsEmpty() {
        for (String view : views()) {
            assertThat(reportingJdbc
                            .sql("select count(*) from " + view)
                            .query(Long.class)
                            .single())
                    .as(view)
                    .isZero();
        }
    }

    /** View đơn giản ghi xuyên được xuống bảng gốc, nên {@code mep_app} không được chạm tới {@code bi}. */
    @Test
    void theApplicationRoleCannotReadOrWriteThroughTheViews() {
        for (String statement : List.of("select count(*) from bi.customer", "delete from bi.customer")) {
            assertThatThrownBy(() -> MepPostgres.jdbcAs(MepPostgres.APP).execute(statement))
                    .as(statement)
                    .satisfies(denied -> assertThat(SqlStates.of(denied)).isEqualTo("42501"));
        }
    }

    private List<String> views() {
        return jdbc.sql("select 'bi.' || c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace"
                        + " where n.nspname = 'bi' and c.relkind = 'v' order by 1")
                .query(String.class)
                .list();
    }

    private List<UUID> tenantsSeenBy(UUID tenant, String view) {
        return TenantContext.callAs(
                tenant,
                TenantContext.SYSTEM_USER_ID,
                () -> queries.read(client -> client.sql("select distinct tenant_id from " + view)
                                .query(UUID.class)
                                .list())
                        .value());
    }

    private void seed(UUID tenant) {
        UUID unit = TenantFixtures.ensureOrgUnit(tenant, Ids.newId());
        runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(status -> {
                    UUID uom = Ids.newId();
                    insert("""
                    insert into md.uom (id, tenant_id, code, name, decimals, status, version, created_at, created_by, updated_at,
                        updated_by)
                    values (:id, :tenant, 'CAI', 'Cái', 0, 'ACTIVE', 0, now(), :actor, now(), :actor)
                    """, uom, tenant, uom);
                    insert("""
                    insert into md.item (id, tenant_id, code, name, item_type, accounting_group, base_uom_id, tracking, has_expiry,
                        status, version, created_at, created_by, updated_at, updated_by)
                    values (:id, :tenant, 'HH01', 'Hàng 1', 'MERCHANDISE', 'MERCHANDISE', :ref, 'NONE', false, 'ACTIVE', 0, now(),
                        :actor, now(), :actor)
                    """, Ids.newId(), tenant, uom);
                    insert("""
                    insert into md.customer (id, tenant_id, code, name, credit_limit, payment_term_days, status, draft_editors, version,
                        created_at, created_by, updated_at, updated_by)
                    values (:id, :tenant, 'KH01', 'Khách 1', 0, 30, 'DRAFT', array[:actor]::uuid[], 0, now(), :actor, now(), :actor)
                    """, Ids.newId(), tenant, uom);
                    insert("""
                    insert into md.warehouse (id, tenant_id, code, name, warehouse_type, org_unit_id, status, version, created_at,
                        created_by, updated_at, updated_by)
                    values (:id, :tenant, 'K01', 'Kho 1', 'STANDARD', :ref, 'ACTIVE', 0, now(), :actor, now(), :actor)
                    """, Ids.newId(), tenant, unit);
                }));
    }

    private void insert(String sql, UUID id, UUID tenant, UUID reference) {
        jdbc.sql(sql)
                .param("id", id)
                .param("tenant", tenant)
                .param("ref", reference)
                .param("actor", TenantContext.SYSTEM_USER_ID)
                .update();
    }
}
