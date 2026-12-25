package vn.mep.reporting.internal.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.RawRows;
import vn.mep.testsupport.TenantFixtures;

/**
 * Báo cáo doanh thu qua REST: phạm vi đơn vị, quyền giá vốn, phần chưa phân bổ, giới hạn và tệp Excel. Số khớp với sổ cái được so ở
 * {@code Gd2GateIT}, {@code Gd3GateIT}.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class SalesReportIT {

    private static final String REPORT = "/api/reports/sales";
    private static final String QUARTER = "?from=2027-01-01&to=2027-03-31";
    private static final String READ = "reporting.sales:read";
    private static final String EXPORT = "reporting.sales:export";
    private static final String COST = "inventory.cost:read";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    private UUID tenant;
    private UUID company;
    private UUID branch;
    private UUID pump;
    private UUID valve;

    /**
     * Công ty bán 1 máy bơm (một phần ba dòng giao giá vốn 100); chi nhánh bán 2 máy còn lại và một van, rồi giảm giá 30. Thêm 7 chênh lệch
     * giá thành của van, không thuộc khách hàng hay đơn vị nào.
     */
    @BeforeEach
    void setUp() {
        tenant = TenantFixtures.newTenant();
        RawRows.write(tenant, rows -> {
            company = rows.insert(
                    "md.org_unit", "code", "CT", "name", "Công ty", "unit_type", "LEGAL_ENTITY", "status", "ACTIVE");
            branch = rows.insert(
                    "md.org_unit",
                    "code",
                    "CN",
                    "name",
                    "Chi nhánh",
                    "unit_type",
                    "BRANCH",
                    "parent_id",
                    company,
                    "status",
                    "ACTIVE");
            UUID uom = rows.insert("md.uom", "code", "CAI", "status", "ACTIVE");
            pump = item(rows, "BOM", uom);
            valve = item(rows, "VAN", uom);
            UUID customer = rows.insert("md.customer", "code", "KH1", "name", "Khách 1", "status", "DRAFT");

            UUID pumps = delivery(rows, pump, "3", "100");
            UUID valves = delivery(rows, valve, "1", "40");
            UUID first = invoice(rows, company, customer, "POSTED", "2027-01-10", "50");
            line(rows, first, 1, pumps, pump, "1", "50");
            UUID second = invoice(rows, branch, customer, "POSTED", "2027-02-10", "190");
            line(rows, second, 1, pumps, pump, "2", "100");
            UUID sold = line(rows, second, 2, valves, valve, "1", "90");
            // Đã phát hành nhưng chưa vào sổ cái: không tính.
            UUID waiting = invoice(rows, company, customer, "APPROVED", "2027-02-11", "999");
            line(rows, waiting, 1, pumps, pump, "1", "999");

            UUID allowance = rows.insert(
                    "sal.sales_return",
                    "status",
                    "POSTED",
                    "kind",
                    "ALLOWANCE",
                    "invoice_id",
                    second,
                    "customer_id",
                    customer,
                    "org_unit_id",
                    branch,
                    "amount",
                    30,
                    "vat_amount",
                    0,
                    "total_amount",
                    30,
                    "einvoice_status",
                    "ISSUED",
                    "einvoice_job_id",
                    Ids.newId(),
                    "einvoice_series",
                    "K1",
                    "einvoice_no",
                    "9",
                    "einvoice_date",
                    "2027-03-01");
            rows.insert(
                    "sal.sales_return_line",
                    "sales_return_id",
                    allowance,
                    "invoice_line_id",
                    sold,
                    "item_id",
                    valve,
                    "amount",
                    30);

            rows.insert(
                    "acc.costing_run_late_variance",
                    "entry_date",
                    "2027-02-08",
                    "item_id",
                    valve,
                    "target",
                    "COGS",
                    "amount",
                    7);
        });
    }

    @Test
    void groupsAddUpToTheTotalIncludingWhatBelongsToNoOne() throws Exception {
        assertThat(rows(report("&groupBy=MONTH", grants(READ, COST))))
                .containsExactly(
                        "2027-01 50 0 50 33 17 33.33", "2027-02 190 0 190 114 76 40.18", "2027-03 0 30 -30 0 -30 -");
        assertThat(rows(report("&groupBy=ORG_UNIT", grants(READ, COST))))
                .containsExactly("CN 190 30 160 107 53 33.33", "CT 50 0 50 33 17 33.33", "- 0 0 0 7 -7 -");
        assertThat(rows(report("&groupBy=ITEM", grants(READ, COST))))
                .containsExactly("BOM 150 0 150 100 50 33.33 3 CAI", "VAN 90 30 60 47 13 21.67 1 CAI");

        JsonNode byCustomer = report("&groupBy=CUSTOMER", grants(READ, COST));
        assertThat(rows(byCustomer)).containsExactly("KH1 240 30 210 140 70 33.33", "- 0 0 0 7 -7 -");
        assertThat(byCustomer.get("rows").get("items").get(1).get("name").asString())
                .isEqualTo("Chưa phân bổ");
        assertThat(amounts(byCustomer.get("total"))).isEqualTo("240 30 210 147 63 30.00");
    }

    @Test
    void filtersAndPagesKeepTheTotalOfEveryPage() throws Exception {
        assertThat(rows(report("&groupBy=MONTH&itemId=" + valve, grants(READ, COST))))
                .containsExactly("2027-02 90 0 90 47 43 47.78", "2027-03 0 30 -30 0 -30 -");

        JsonNode page = report("&groupBy=MONTH&page=1&size=2", grants(READ, COST));
        assertThat(rows(page)).containsExactly("2027-03 0 30 -30 0 -30 -");
        assertThat(page.get("rows").get("totalItems").asInt()).isEqualTo(3);
        assertThat(page.get("rows").get("totalPages").asInt()).isEqualTo(2);
        assertThat(amounts(page.get("total"))).isEqualTo("240 30 210 147 63 30.00");
    }

    /** Hai người hỏi liền nhau cùng điều kiện, khác quyền: người sau không nhận nhầm kết quả đang giữ của người trước. */
    @Test
    void everyoneSeesOnlyTheirUnitsAndOnlyTheCostTheyMaySee() throws Exception {
        assertThat(rows(report("&groupBy=ORG_UNIT", grants(READ, COST)))).hasSize(3);

        JsonNode branchOnly = report("&groupBy=ORG_UNIT", Set.of(new PermissionGrant(READ, branch)));
        assertThat(rows(branchOnly)).containsExactly("CN 190 30 160 - - -");
        assertThat(amounts(branchOnly.get("total"))).isEqualTo("190 30 160 - - -");
        assertThat(branchOnly.get("costVisible").asBoolean()).isFalse();

        Set<PermissionGrant> costOfBranch = Set.of(new PermissionGrant(READ, null), new PermissionGrant(COST, branch));
        assertThat(amounts(report("&groupBy=ORG_UNIT", costOfBranch).get("total")))
                .isEqualTo("240 30 210 - - -");
        assertThat(amounts(report("&groupBy=ORG_UNIT&orgUnitId=" + branch, costOfBranch)
                        .get("total")))
                .isEqualTo("190 30 160 107 53 33.33");

        assertRefused(
                call(
                        REPORT + QUARTER + "&groupBy=MONTH&orgUnitId=" + company,
                        Set.of(new PermissionGrant(READ, branch))),
                403,
                "MEP-API-FORBIDDEN");
        assertRefused(call(REPORT + QUARTER + "&groupBy=MONTH", grants(COST)), 403, "MEP-API-FORBIDDEN");
        assertRefused(call(REPORT + "/export" + QUARTER + "&groupBy=MONTH", grants(READ)), 403, "MEP-API-FORBIDDEN");
    }

    @Test
    void anotherTenantSeesNothing() throws Exception {
        tenant = TenantFixtures.newTenant();

        assertThat(rows(report("&groupBy=MONTH", grants(READ, COST)))).isEmpty();
    }

    @Test
    void wrongPeriodsAreRefused() throws Exception {
        for (String period : List.of("?from=2027-02-01&to=2027-01-31", "?from=2027-01-01&to=2029-01-01")) {
            assertRefused(call(REPORT + period + "&groupBy=MONTH", grants(READ)), 400, "MEP-API-VALIDATION");
        }
        assertThat(call(REPORT + "?from=2027-01-01&to=2028-12-31&groupBy=MONTH", grants(READ))
                        .getResponse()
                        .getStatus())
                .as("đúng 24 tháng")
                .isEqualTo(200);
    }

    @Test
    void reconciliationNeedsTheWholeTenant() throws Exception {
        String uri = REPORT + "/reconciliation" + QUARTER;
        assertRefused(call(uri, Set.of(new PermissionGrant(READ, company))), 403, "MEP-API-FORBIDDEN");

        JsonNode withoutCost = tree(call(uri, grants(READ)));
        assertThat(withoutCost.get("cost").isNull()).isTrue();
        assertThat(withoutCost.get("uninvoiced").get("cost").isNull()).isTrue();

        // Không có bút toán nào trong dữ liệu dựng tay: mọi số của báo cáo hiện thành chênh lệch.
        JsonNode full = tree(call(uri, grants(READ, COST)));
        assertThat(full.get("revenue").get("difference").asString()).isEqualTo("-210");
        assertThat(full.get("cost").get("report").asString()).isEqualTo("147");
        assertThat(full.get("cost").get("difference").asString()).isEqualTo("-147");
    }

    @Test
    void excelCarriesTheConditionsAndSaysWhenACostIsHidden() throws Exception {
        List<Row> visible = sheet("&groupBy=ITEM&itemId=" + pump, grants(EXPORT, COST));
        assertThat(texts(visible))
                .contains(
                        "Báo cáo doanh thu và lãi gộp",
                        "Từ 01/01/2027 đến 31/03/2027",
                        "Nhóm theo: Mặt hàng",
                        "Mặt hàng: BOM – Tên BOM",
                        "Người xuất: Người xem");
        Row pumpRow = visible.stream()
                .filter(row -> cell(row, 0).equals("BOM"))
                .findFirst()
                .orElseThrow();
        assertThat(pumpRow.getCellAsNumber(2).orElseThrow()).isEqualByComparingTo("3");
        assertThat(pumpRow.getCellAsNumber(7).orElseThrow()).isEqualByComparingTo("100");

        List<Row> hidden = sheet("&groupBy=ITEM", grants(EXPORT));
        Row total = hidden.get(hidden.size() - 1);
        assertThat(cell(total, 1)).isEqualTo("Tổng cộng");
        assertThat(total.getCellAsNumber(6).orElseThrow()).isEqualByComparingTo("210");
        assertThat(cell(total, 7)).isEqualTo("Không có quyền xem");
    }

    private static UUID item(RawRows rows, String code, UUID uom) {
        return rows.insert(
                "md.item",
                "code",
                code,
                "name",
                "Tên " + code,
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
    }

    private static UUID delivery(RawRows rows, UUID item, String quantity, String cost) {
        return rows.insert(
                "sal.delivery_line",
                "item_id",
                item,
                "delivered_on",
                "2027-01-05",
                "base_quantity",
                quantity,
                "invoiced_quantity",
                quantity,
                "cost_amount",
                cost);
    }

    private static UUID invoice(RawRows rows, UUID unit, UUID customer, String status, String day, String amount) {
        return rows.insert(
                "sal.invoice",
                "status",
                status,
                "customer_id",
                customer,
                "org_unit_id",
                unit,
                "amount",
                amount,
                "vat_amount",
                0,
                "total_amount",
                amount,
                "einvoice_status",
                "ISSUED",
                "einvoice_job_id",
                Ids.newId(),
                "einvoice_series",
                "K1",
                "einvoice_no",
                day,
                "einvoice_date",
                day,
                "due_date",
                day);
    }

    private static UUID line(
            RawRows rows, UUID invoice, int no, UUID delivery, UUID item, String quantity, String amount) {
        return rows.insert(
                "sal.invoice_line",
                "invoice_id",
                invoice,
                "line_no",
                no,
                "delivery_line_id",
                delivery,
                "item_id",
                item,
                "quantity",
                quantity,
                "amount",
                amount,
                "vat_category",
                "STANDARD");
    }

    private JsonNode report(String query, Set<PermissionGrant> grants) throws Exception {
        return tree(call(REPORT + QUARTER + query, grants));
    }

    private List<Row> sheet(String query, Set<PermissionGrant> grants) throws Exception {
        MvcResult result = call(REPORT + "/export" + QUARTER + query, grants);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getHeader("Content-Disposition"))
                .contains("doanh-thu-lai-gop-2027-01-01-2027-03-31.xlsx");
        try (ReadableWorkbook workbook = new ReadableWorkbook(
                new ByteArrayInputStream(result.getResponse().getContentAsByteArray()))) {
            return workbook.getFirstSheet().read();
        }
    }

    private static List<String> texts(List<Row> rows) {
        return rows.stream().map(row -> cell(row, 0)).toList();
    }

    private static String cell(Row row, int column) {
        return column < row.getCellCount() && row.getCell(column) != null ? row.getCellText(column) : "";
    }

    /** Mỗi dòng {@code "<mã> <doanh thu> <giảm trừ> <thuần> <giá vốn> <lãi gộp> <%>[ <số lượng> <đơn vị tính>]"}. */
    private static List<String> rows(JsonNode report) {
        List<String> rows = new ArrayList<>();
        for (JsonNode row : report.get("rows").get("items")) {
            String quantity = row.get("quantity").isNull()
                    ? ""
                    : " "
                            + new BigDecimal(row.get("quantity").asString())
                                    .stripTrailingZeros()
                                    .toPlainString() + " " + row.get("uomCode").asString();
            rows.add(text(row, "code") + " " + amounts(row.get("amounts")) + quantity);
        }
        return rows;
    }

    private static String amounts(JsonNode amounts) {
        return List.of("revenue", "reduction", "netRevenue", "cost", "grossProfit", "grossMarginPercent").stream()
                .map(field -> text(amounts, field))
                .collect(Collectors.joining(" "));
    }

    private static String text(JsonNode node, String field) {
        return node.get(field).isNull() ? "-" : node.get(field).asString();
    }

    private void assertRefused(MvcResult result, int status, String code) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(status);
        assertThat(tree(result).get("code").asString()).isEqualTo(code);
    }

    private JsonNode tree(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private MvcResult call(String uri, Set<PermissionGrant> grants) throws Exception {
        CurrentUser user = new CurrentUser(UUID.randomUUID(), tenant, "nguoi.xem", "Người xem", grants);
        return mvc.perform(get(uri).with(authentication(new MepAuthenticationToken(user))))
                .andReturn();
    }

    private static Set<PermissionGrant> grants(String... permissions) {
        return List.of(permissions).stream()
                .map(permission -> new PermissionGrant(permission, null))
                .collect(Collectors.toUnmodifiableSet());
    }
}
