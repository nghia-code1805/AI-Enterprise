package vn.mep.reporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.kernel.ReportingQueries;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.RawRows;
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

    /** Ít nhất một dòng cho mỗi view. */
    private static void seed(UUID tenant) {
        RawRows.write(tenant, rows -> {
            UUID unit = rows.insert("md.org_unit", "unit_type", "LEGAL_ENTITY", "status", "ACTIVE");
            UUID uom = rows.insert("md.uom", "status", "ACTIVE");
            UUID item = rows.insert(
                    "md.item",
                    "item_type",
                    "MERCHANDISE",
                    "accounting_group",
                    "MERCHANDISE",
                    "base_uom_id",
                    uom,
                    "tracking",
                    "NONE",
                    "status",
                    "ACTIVE");
            UUID customer = rows.insert("md.customer", "status", "DRAFT");
            UUID warehouse =
                    rows.insert("md.warehouse", "warehouse_type", "STANDARD", "org_unit_id", unit, "status", "ACTIVE");
            UUID delivery = rows.insert(
                    "sal.delivery_line",
                    "item_id",
                    item,
                    "warehouse_id",
                    warehouse,
                    "org_unit_id",
                    unit,
                    "base_quantity",
                    2,
                    "invoiced_quantity",
                    1);
            UUID invoice = rows.insert(
                    "sal.invoice",
                    "status",
                    "POSTED",
                    "customer_id",
                    customer,
                    "org_unit_id",
                    unit,
                    "total_amount",
                    2,
                    "einvoice_status",
                    "ISSUED",
                    "einvoice_job_id",
                    unit,
                    "einvoice_series",
                    "K1",
                    "einvoice_no",
                    "1",
                    "einvoice_date",
                    "2027-01-05",
                    "due_date",
                    "2027-02-05");
            rows.insert(
                    "sal.invoice_line",
                    "invoice_id",
                    invoice,
                    "delivery_line_id",
                    delivery,
                    "item_id",
                    item,
                    "vat_category",
                    "STANDARD");
            rows.insert(
                    "acc.costing_run",
                    "status",
                    "POSTED",
                    "doc_date",
                    "2027-01-31",
                    "period_year",
                    2027,
                    "period_month",
                    1,
                    "wip_method",
                    "MATERIAL");
            UUID entry =
                    rows.insert("acc.journal_entry", "source_type", "MANUAL", "source_doc_type", "JOURNAL_VOUCHER");
            rows.insert(
                    "acc.journal_line",
                    "journal_entry_id",
                    entry,
                    "account_code",
                    "511",
                    "system_code",
                    "511",
                    "debit",
                    0,
                    "credit",
                    5);
        });
    }
}
