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
            seedOperations(rows, unit, item, warehouse, entry);
        });
    }

    /** Kho, xưởng, quỹ và công nợ. */
    private static void seedOperations(RawRows rows, UUID unit, UUID item, UUID warehouse, UUID entry) {
        rows.insert(
                "inv.stock_balance",
                "item_id",
                item,
                "warehouse_id",
                warehouse,
                "quantity",
                1,
                "value",
                1,
                "reserved_quantity",
                0);
        UUID move = rows.insert(
                "inv.stock_move",
                "direction",
                "RECEIPT",
                "move_type",
                "OPENING",
                "warehouse_id",
                warehouse,
                "doc_date",
                "2027-01-05",
                "status",
                "POSTED");
        rows.insert(
                "inv.stock_move_line",
                "stock_move_id",
                move,
                "item_id",
                item,
                "quantity",
                1,
                "base_quantity",
                1,
                "amount",
                1);
        UUID center = rows.insert("mfg.work_center", "org_unit_id", unit, "status", "ACTIVE");
        rows.insert("mfg.capacity_day", "work_center_id", center, "work_date", "2027-01-05");
        UUID machine = rows.insert("mnt.equipment", "org_unit_id", unit, "work_center_id", center, "status", "ACTIVE");
        rows.insert(
                "mnt.downtime",
                "equipment_id",
                machine,
                "org_unit_id",
                unit,
                "started_at",
                "2027-01-05 08:00+07",
                "reason",
                "BREAKDOWN");
        UUID repair = rows.insert(
                "mnt.maintenance_order",
                "code",
                "PBT-2027-000001",
                "equipment_id",
                machine,
                "kind",
                "REPAIR",
                "status",
                "OPEN");
        rows.insert("mnt.order_part_issue", "maintenance_order_id", repair, "base_quantity", 1);
        UUID order = rows.insert(
                "mfg.production_order",
                "status",
                "APPROVED",
                "org_unit_id",
                unit,
                "item_id",
                item,
                "start_date",
                "2027-01-01",
                "due_date",
                "2027-02-01",
                "quantity",
                1);
        UUID operation = rows.insert(
                "mfg.production_order_operation", "production_order_id", order, "op_no", 10, "work_center_id", center);
        UUID report =
                rows.insert("mfg.operation_report", "status", "POSTED", "doc_date", "2027-01-10", "org_unit_id", unit);
        rows.insert(
                "mfg.operation_report_line",
                "operation_report_id",
                report,
                "production_order_id",
                order,
                "production_order_operation_id",
                operation,
                "good_quantity",
                1,
                "rejected_quantity",
                0);
        UUID run = rows.insert(
                "acc.costing_run",
                "status",
                "POSTED",
                "doc_date",
                "2027-02-28",
                "period_year",
                2027,
                "period_month",
                2,
                "wip_method",
                "MATERIAL");
        rows.insert(
                "acc.cost_sheet",
                "costing_run_id",
                run,
                "workshop_id",
                unit,
                "production_order_id",
                order,
                "item_id",
                item,
                "total_cost",
                0,
                "provisional_amount",
                0,
                "variance_amount",
                0);
        rows.insert(
                "fin.cash_account",
                "kind",
                "CASH",
                "ledger_account_code",
                "1111",
                "org_unit_id",
                unit,
                "status",
                "ACTIVE");
        rows.insert(
                "acc.journal_line",
                "journal_entry_id",
                entry,
                "line_no",
                2,
                "account_code",
                "1111",
                "system_code",
                "111",
                "debit",
                5,
                "credit",
                0);
        rows.insert(
                "acc.open_item",
                "system_code",
                "131",
                "account_code",
                "131",
                "partner_type",
                "CUSTOMER",
                "side",
                "DEBIT",
                "amount",
                5,
                "open_amount",
                5,
                "status",
                "OPEN",
                "org_unit_id",
                unit);
    }
}
