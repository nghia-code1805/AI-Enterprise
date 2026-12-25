package vn.mep.reporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.RawRows;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Đo tốc độ báo cáo với 100.000 dòng mỗi loại trải trên 24 tháng: mỗi báo cáo và một trang sổ kế toán phải dưới 2 giây (BC-10). Không nằm trong {@code verify} vì
 * số đo phụ thuộc máy; chạy riêng bằng {@code -Dit.test=ReportSpeedIT -Dmep.reports.speed=true}.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@EnabledIfSystemProperty(named = "mep.reports.speed", matches = "true")
class ReportSpeedIT {

    private static final int LINES = 100_000;
    private static final int PER_DOCUMENT = 5;
    private static final int DOCUMENTS = LINES / PER_DOCUMENT;
    private static final int ITEMS = 1_000;
    private static final int CUSTOMERS = 500;
    private static final Duration LIMIT = Duration.ofSeconds(2);

    /** Tệp sổ kế toán dài gần giới hạn dòng: người dùng chờ tải, chỉ cần không gần hạn 30 giây của một request. */
    private static final Duration EXPORT_LIMIT = Duration.ofSeconds(15);

    private static final String PARENT = "((i - 1) / " + PER_DOCUMENT + " + 1)";
    private static final String LINE_NO = "'line_no', (i - 1) % " + PER_DOCUMENT + " + 1";
    /** Ngày của chứng từ thứ {@code n}: trải đều 730 ngày từ 01/01/2026. */
    private static final String DAY = "date '2026-01-01' + (%s %% 730)::int";

    @Autowired
    MockMvc mvc;

    @Autowired
    MutableClock clock;

    @Test
    void everyReportAnswersWithinTwoSecondsOverAHundredThousandLines() throws Exception {
        clock.setInstant(Instant.parse("2027-12-31T03:00:00Z"));
        UUID tenant = TenantFixtures.newTenant();
        RawRows.write(tenant, rows -> seed(rows, tenant));
        MepPostgres.jdbcAsSuperuser().execute("analyze");

        String days = "from=2026-01-01&to=2027-12-31";
        String months = "fromMonth=2026-01-01&toMonth=2027-12-01";
        List<String> uris = List.of(
                "sales?groupBy=MONTH&" + days,
                "sales?groupBy=CUSTOMER&" + days,
                "sales?groupBy=ITEM&" + days,
                "sales/reconciliation?" + days,
                "inventory-turnover?groupBy=ITEM&" + months,
                "inventory-turnover?groupBy=WAREHOUSE&" + months,
                "slow-moving-stock?days=90",
                "scrap?groupBy=OPERATION&" + days,
                "labor-cost?" + months,
                "equipment-efficiency?" + days,
                "maintenance?" + days,
                "cash-flow?groupBy=DAY&" + days,
                "cash-flow?groupBy=CASH_ACCOUNT&" + days,
                "cash-forecast",
                "overview");
        List<String> books = List.of(
                "S03A?from=2026-12-01&to=2026-12-31",
                "S03B?accountCode=112&from=2026-01-01&to=2026-12-31",
                "S06?from=2026-01-01&to=2026-12-31",
                "S08?from=2026-01-01&to=2026-12-31");
        List<String> files = List.of(
                "S08/export?format=PDF&from=2026-01-01&to=2026-04-30",
                "S03B/export?format=XLSX&accountCode=112&from=2026-01-01&to=2026-12-31",
                "S03A/export?format=XLSX&from=2026-01-01&to=2026-11-30");
        Map<String, Long> millis = new LinkedHashMap<>();
        for (String uri : Stream.of(
                        uris.stream().map("/api/reports/"::concat),
                        Stream.concat(books.stream(), files.stream()).map("/api/ledger-books/"::concat))
                .flatMap(all -> all)
                .toList()) {
            long start = System.nanoTime();
            MvcResult result = mvc.perform(get(uri).with(authentication(TestPrincipals.user(
                            tenant,
                            UUID.randomUUID(),
                            "reporting.sales:read",
                            "reporting.inventory:read",
                            "reporting.production:read",
                            "reporting.cash:read",
                            "accounting.ledger-book:read",
                            "accounting.ledger-book:export",
                            "inventory.cost:read"))))
                    .andReturn();
            millis.put(uri, Duration.ofNanos(System.nanoTime() - start).toMillis());
            assertThat(result.getResponse().getStatus())
                    .as("%s: %s", uri, result.getResponse().getContentAsString())
                    .isEqualTo(200);
        }
        millis.forEach((uri, time) -> System.out.printf("SPEED %6d ms  %s%n", time, uri));
        assertThat(millis)
                .allSatisfy((uri, time) -> assertThat(time)
                        .as(uri)
                        .isLessThan((uri.contains("/export") ? EXPORT_LIMIT : LIMIT).toMillis()));
    }

    private static void seed(RawRows rows, UUID tenant) {
        Ids ids = new Ids(tenant);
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
        rows.copies("md.item", item, ITEMS, "'id', " + ids.of("item", "i") + ", 'code', 'H' || i");
        UUID customer = rows.insert("md.customer", "status", "DRAFT");
        rows.copies(
                "md.customer",
                customer,
                CUSTOMERS,
                "'id', " + ids.of("customer", "i") + ", 'code', 'K' || i, 'tax_code', null");
        UUID warehouse =
                rows.insert("md.warehouse", "warehouse_type", "STANDARD", "org_unit_id", unit, "status", "ACTIVE");

        seedSales(rows, ids, unit, item, customer, warehouse);
        seedProduction(rows, ids, unit, item);
        seedLedger(rows, ids, unit);
    }

    /** Mỗi phiếu xuất, lần giao và hóa đơn năm dòng. */
    private static void seedSales(RawRows rows, Ids ids, UUID unit, UUID item, UUID customer, UUID warehouse) {
        String itemOfLine = "'item_id', " + ids.of("item", "(i * 7 % " + ITEMS + " + 1)");
        UUID move = rows.insert(
                "inv.stock_move",
                "direction",
                "ISSUE",
                "move_type",
                "SALES",
                "warehouse_id",
                warehouse,
                "doc_date",
                "2026-01-01",
                "status",
                "POSTED",
                "source_doc_type",
                "SALES_ORDER",
                "source_doc_id",
                unit);
        rows.copies(
                "inv.stock_move",
                move,
                DOCUMENTS,
                "'id', " + ids.of("move", "i") + ", 'doc_no', 'PX' || i, 'doc_date', " + DAY.formatted("i"));
        UUID moveLine = rows.insert(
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
                1000);
        rows.copies(
                "inv.stock_move_line",
                moveLine,
                LINES,
                "'id', " + ids.of("move-line", "i") + ", 'stock_move_id', " + ids.of("move", PARENT) + ", " + LINE_NO
                        + ", " + itemOfLine);
        UUID balance = rows.insert(
                "inv.stock_balance",
                "item_id",
                item,
                "warehouse_id",
                warehouse,
                "quantity",
                10,
                "value",
                10000,
                "reserved_quantity",
                0);
        rows.copies(
                "inv.stock_balance",
                balance,
                ITEMS,
                "'id', " + ids.of("balance", "i") + ", 'item_id', " + ids.of("item", "i"));

        UUID delivery = rows.insert(
                "sal.delivery_line",
                "item_id",
                item,
                "warehouse_id",
                warehouse,
                "org_unit_id",
                unit,
                "base_quantity",
                1,
                "cost_amount",
                1000,
                "invoiced_quantity",
                1);
        rows.copies(
                "sal.delivery_line",
                delivery,
                LINES,
                "'id', " + ids.of("delivery", "i") + ", 'stock_move_id', " + ids.of("move", PARENT)
                        + ", 'stock_move_line_id', " + ids.of("move-line", "i") + ", 'delivered_on', "
                        + DAY.formatted(PARENT) + ", " + itemOfLine);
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
                "2026-01-01",
                "due_date",
                "2026-02-01");
        rows.copies(
                "sal.invoice",
                invoice,
                DOCUMENTS,
                "'id', " + ids.of("invoice", "i") + ", 'doc_no', 'HD' || i, 'einvoice_no', 'E' || i, 'einvoice_date', "
                        + DAY.formatted("i") + ", 'customer_id', " + ids.of("customer", "(i % " + CUSTOMERS + " + 1)"));
        UUID invoiceLine = rows.insert(
                "sal.invoice_line",
                "invoice_id",
                invoice,
                "delivery_line_id",
                delivery,
                "item_id",
                item,
                "vat_category",
                "STANDARD");
        rows.copies(
                "sal.invoice_line",
                invoiceLine,
                LINES,
                "'id', " + ids.of("invoice-line", "i") + ", 'invoice_id', " + ids.of("invoice", PARENT)
                        + ", 'delivery_line_id', " + ids.of("delivery", "i") + ", " + LINE_NO + ", " + itemOfLine);
    }

    /** Một lệnh cho mỗi mặt hàng; phiếu báo và giá thành rải trên các lệnh. */
    private static void seedProduction(RawRows rows, Ids ids, UUID unit, UUID item) {
        String orderOfLine = "(i % " + ITEMS + " + 1)";
        UUID center = rows.insert("mfg.work_center", "org_unit_id", unit, "status", "ACTIVE");
        UUID order = rows.insert(
                "mfg.production_order",
                "status",
                "APPROVED",
                "org_unit_id",
                unit,
                "item_id",
                item,
                "start_date",
                "2026-01-01",
                "due_date",
                "2027-02-01",
                "quantity",
                1);
        rows.copies(
                "mfg.production_order",
                order,
                ITEMS,
                "'id', " + ids.of("order", "i") + ", 'doc_no', 'LSX' || i, 'item_id', " + ids.of("item", "i"));
        UUID operation = rows.insert(
                "mfg.production_order_operation", "production_order_id", order, "op_no", 10, "work_center_id", center);
        rows.copies(
                "mfg.production_order_operation",
                operation,
                ITEMS,
                "'id', " + ids.of("operation", "i") + ", 'production_order_id', " + ids.of("order", "i"));
        UUID report =
                rows.insert("mfg.operation_report", "status", "POSTED", "doc_date", "2026-01-01", "org_unit_id", unit);
        rows.copies(
                "mfg.operation_report",
                report,
                DOCUMENTS,
                "'id', " + ids.of("report", "i") + ", 'doc_no', 'PB' || i, 'doc_date', " + DAY.formatted("i"));
        UUID reportLine = rows.insert(
                "mfg.operation_report_line",
                "operation_report_id",
                report,
                "production_order_id",
                order,
                "production_order_operation_id",
                operation,
                "good_quantity",
                9,
                "rejected_quantity",
                1);
        rows.copies(
                "mfg.operation_report_line",
                reportLine,
                LINES,
                "'id', " + ids.of("report-line", "i") + ", 'operation_report_id', " + ids.of("report", PARENT) + ", "
                        + LINE_NO
                        + ", 'production_order_id', " + ids.of("order", orderOfLine)
                        + ", 'production_order_operation_id', "
                        + ids.of("operation", orderOfLine));
        UUID machine = rows.insert(
                "mnt.equipment", "code", "MAY", "org_unit_id", unit, "work_center_id", center, "status", "ACTIVE");
        UUID downtime = rows.insert(
                "mnt.downtime",
                "equipment_id",
                machine,
                "org_unit_id",
                unit,
                "work_center_id",
                center,
                "started_at",
                "2026-01-01 08:00+07",
                "ended_at",
                "2026-01-01 08:30+07",
                "lost_hours",
                "0.5",
                "reason",
                "BREAKDOWN");
        rows.copies("mnt.downtime", downtime, LINES, "'id', " + ids.of("downtime", "i"));
        UUID run = rows.insert(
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
        UUID sheet = rows.insert(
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
        rows.copies(
                "acc.cost_sheet",
                sheet,
                LINES,
                "'id', " + ids.of("sheet", "i") + ", 'line_no', i + 1, 'production_order_id', "
                        + ids.of("order", orderOfLine) + ", 'item_id', " + ids.of("item", orderOfLine));
    }

    /** Mỗi bút toán một dòng tiền và một dòng công nợ; mỗi dòng công nợ một khoản mở. */
    private static void seedLedger(RawRows rows, Ids ids, UUID unit) {
        rows.insert(
                "fin.cash_account",
                "kind",
                "BANK",
                "ledger_account_code",
                "1121",
                "org_unit_id",
                unit,
                "status",
                "ACTIVE");
        UUID entry = rows.insert("acc.journal_entry", "source_type", "MANUAL", "source_doc_type", "JOURNAL_VOUCHER");
        rows.copies(
                "acc.journal_entry",
                entry,
                LINES,
                "'id', " + ids.of("entry", "i") + ", 'source_doc_id', " + ids.of("voucher", "i") + ", 'entry_date', "
                        + DAY.formatted("i"));
        UUID cash = rows.insert(
                "acc.journal_line",
                "journal_entry_id",
                entry,
                "line_no",
                1,
                "account_code",
                "1121",
                "system_code",
                "112",
                "debit",
                5,
                "credit",
                0);
        rows.copies(
                "acc.journal_line",
                cash,
                LINES,
                "'id', " + ids.of("cash-line", "i") + ", 'journal_entry_id', " + ids.of("entry", "i"));
        UUID debt = rows.insert(
                "acc.journal_line",
                "journal_entry_id",
                entry,
                "line_no",
                2,
                "account_code",
                "131",
                "system_code",
                "131",
                "debit",
                0,
                "credit",
                5);
        rows.copies(
                "acc.journal_line",
                debt,
                LINES,
                "'id', " + ids.of("debt-line", "i") + ", 'journal_entry_id', " + ids.of("entry", "i"));
        UUID open = rows.insert(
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
                unit,
                "due_date",
                "2027-01-01");
        rows.copies(
                "acc.open_item",
                open,
                LINES,
                "'id', " + ids.of("open", "i") + ", 'journal_line_id', " + ids.of("debt-line", "i") + ", 'due_date', "
                        + DAY.formatted("i"));
    }

    /** Id suy ra từ loại và số thứ tự, để dòng con trỏ đúng đầu mà không phải đọc lại. */
    private record Ids(UUID tenant) {

        String of(String kind, String number) {
            return "md5('" + tenant + kind + "' || " + number + ")::uuid";
        }
    }
}
