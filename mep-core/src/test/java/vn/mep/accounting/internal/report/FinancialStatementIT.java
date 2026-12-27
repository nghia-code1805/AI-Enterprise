package vn.mep.accounting.internal.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Báo cáo tài chính B01, B02, B03 (ADR 0043) trên bộ số liệu tính tay quý 1/2027 của {@code docs/phases/gd1/data/}: 30 bút toán
 * ghi tay, kết chuyển mỗi tháng bằng chứng từ ACC-CLOSE, khóa ba kỳ; số mong đợi do kế toán tính tay.
 */
@MepWorkerIntegrationTest
class FinancialStatementIT {

    private static final String STATEMENTS = "/api/financial-statements/";
    private static final String[] READER = {"accounting.financial-statement:read"};
    private static final String[] EXPORTER = {
        "accounting.financial-statement:read", "accounting.financial-statement:export"
    };
    private static final String[] ACCOUNT_MAKER = {"accounting.account:read", "accounting.account:create"};
    private static final String[] CLOSING_MAKER = {"accounting.closing:read", "accounting.closing:create"};
    private static final String[] CLOSING_APPROVER = {"accounting.closing:read", "accounting.closing:approve"};
    private static final String[] CHIEF = {"accounting.period:read", "accounting.period:approve"};
    private static final String[] PARTNER_MAKER = {
        "masterdata.customer:read",
        "masterdata.customer:create",
        "masterdata.supplier:read",
        "masterdata.supplier:create"
    };
    private static final String[] PARTNER_APPROVER = {
        "masterdata.customer:read",
        "masterdata.customer:approve",
        "masterdata.supplier:read",
        "masterdata.supplier:approve"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    @Autowired
    GeneralLedger ledger;

    private record Company(UUID tenant, UUID orgUnit) {

        RequestPostProcessor as(String... permissions) {
            return authentication(TestPrincipals.user(tenant, UUID.randomUUID(), permissions));
        }
    }

    /** Đối tác của bộ số liệu: khách hàng K1, K2, nhà cung cấp N1, N2. */
    private record Partners(UUID k1, UUID k2, UUID n1, UUID n2) {}

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2027-05-05T03:00:00Z"));
    }

    @Test
    void quarterOneStatementsMatchTheHandComputedFigures() throws Exception {
        Company company = company();
        createAccount(company, "6351", "Lãi vay phải trả", "635", "INTEREST");
        Partners partners = partners(company);
        bookQuarter(company, partners);
        for (int month = 1; month <= 3; month++) {
            postClosingRun(company, month);
        }

        assertCashFlowReport(company);
        assertLedgerBooks(company, partners);
        JsonNode b01 = statement(company, "B01", "2027-01-01", "2027-03-31");
        assertThat(b01.get("formCode").asString()).isEqualTo("B01-DN");
        assertThat(b01.get("official").asBoolean()).isFalse();
        assertThat(b01.get("warnings")).isEmpty();
        assertValues(
                b01,
                "current",
                Map.ofEntries(
                        Map.entry("100", "1182500000"),
                        Map.entry("110", "986000000"),
                        Map.entry("111", "986000000"),
                        Map.entry("130", "99500000"),
                        Map.entry("131", "49500000"),
                        Map.entry("132", "50000000"),
                        Map.entry("140", "39000000"),
                        Map.entry("141", "39000000"),
                        Map.entry("150", "58000000"),
                        Map.entry("151", "33000000"),
                        Map.entry("152", "25000000"),
                        Map.entry("200", "236000000"),
                        Map.entry("220", "236000000"),
                        Map.entry("221", "236000000"),
                        Map.entry("222", "240000000"),
                        Map.entry("223", "-4000000"),
                        Map.entry("270", "1418500000"),
                        Map.entry("300", "407100000"),
                        Map.entry("310", "407100000"),
                        Map.entry("311", "65000000"),
                        Map.entry("312", "16500000"),
                        Map.entry("313", "3100000"),
                        Map.entry("314", "20000000"),
                        Map.entry("315", "2500000"),
                        Map.entry("320", "300000000"),
                        Map.entry("400", "1011400000"),
                        Map.entry("410", "1011400000"),
                        Map.entry("411", "1000000000"),
                        Map.entry("411a", "1000000000"),
                        Map.entry("421", "11400000"),
                        Map.entry("421a", "0"),
                        Map.entry("421b", "11400000"),
                        Map.entry("440", "1418500000")));
        assertAllZero(b01, "previous");

        JsonNode b02 = statement(company, "B02", "2027-01-01", "2027-03-31");
        assertValues(
                b02,
                "current",
                Map.ofEntries(
                        Map.entry("01", "185000000"),
                        Map.entry("02", "5000000"),
                        Map.entry("10", "180000000"),
                        Map.entry("11", "111000000"),
                        Map.entry("20", "69000000"),
                        Map.entry("21", "500000"),
                        Map.entry("22", "5000000"),
                        Map.entry("23", "5000000"),
                        Map.entry("25", "4000000"),
                        Map.entry("26", "47000000"),
                        Map.entry("30", "13500000"),
                        Map.entry("31", "2000000"),
                        Map.entry("32", "1000000"),
                        Map.entry("40", "1000000"),
                        Map.entry("50", "14500000"),
                        Map.entry("51", "3100000"),
                        Map.entry("52", "0"),
                        Map.entry("60", "11400000")));
        assertAllZero(b02, "previous");
        // Thuế ghi bằng phiếu kế toán, không có chứng từ thuế, nên chỉ nhắc (ADR 0071).
        assertThat(b02.get("warnings")).hasSize(1);
        assertThat(b02.get("warnings").get(0).get("code").asString()).isEqualTo("INCOME_TAX_MISSING");

        JsonNode b03 = statement(company, "B03", "2027-01-01", "2027-03-31");
        assertValues(
                b03,
                "current",
                Map.ofEntries(
                        Map.entry("01", "165000000"),
                        Map.entry("02", "-194000000"),
                        Map.entry("03", "-20000000"),
                        Map.entry("04", "-2500000"),
                        Map.entry("05", "0"),
                        Map.entry("06", "2000000"),
                        Map.entry("07", "-1000000"),
                        Map.entry("20", "-50500000"),
                        Map.entry("21", "-264000000"),
                        Map.entry("27", "500000"),
                        Map.entry("30", "-263500000"),
                        Map.entry("31", "1000000000"),
                        Map.entry("33", "300000000"),
                        Map.entry("40", "1300000000"),
                        Map.entry("50", "986000000"),
                        Map.entry("60", "0"),
                        Map.entry("61", "0"),
                        Map.entry("70", "986000000")));
        assertThat(b03.get("warnings")).isEmpty();

        // Kiểm chéo: tiền cuối kỳ của B03 bằng chỉ tiêu 110 của B01; lợi nhuận ba tháng cộng lại bằng quý.
        assertThat(value(b03, "70", "current")).isEqualByComparingTo(value(b01, "110", "current"));
        BigDecimal quarterProfit = BigDecimal.ZERO;
        for (String[] month :
                new String[][] {{"2027-01-01", "2027-01-31"}, {"2027-02-01", "2027-02-28"}, {"2027-03-01", "2027-03-31"}
                }) {
            quarterProfit = quarterProfit.add(value(statement(company, "B02", month[0], month[1]), "60", "current"));
        }
        assertThat(quarterProfit).isEqualByComparingTo("11400000");
        assertThat(value(statement(company, "B02", "2027-02-01", "2027-02-28"), "60", "current"))
                .isEqualByComparingTo("-17500000");

        // Khóa đủ các kỳ trong khoảng thì báo cáo là chính thức; khóa thiếu thì vẫn là số liệu tạm.
        closePeriod(company, 1);
        closePeriod(company, 2);
        assertThat(statement(company, "B01", "2027-01-01", "2027-03-31")
                        .get("official")
                        .asBoolean())
                .isFalse();
        assertThat(statement(company, "B01", "2027-01-01", "2027-02-28")
                        .get("official")
                        .asBoolean())
                .isTrue();
        closePeriod(company, 3);
        assertThat(statement(company, "B03", "2027-01-01", "2027-03-31")
                        .get("official")
                        .asBoolean())
                .isTrue();
    }

    /** Mục 5 của docs/phases/gd5/data/README.md: cuối kỳ bằng chỉ tiêu 110 của B01. */
    private void assertCashFlowReport(Company company) throws Exception {
        assertThat(cashFlow(company, "MONTH"))
                .containsExactly(
                        "2027-01 0 1344000000 50000000 0 0 1294000000",
                        "2027-02 1294000000 110000000 326100000 50000000 50000000 1077900000",
                        "2027-03 1077900000 13500000 105400000 0 0 986000000",
                        "total 0 1467500000 481500000 50000000 50000000 986000000");
        assertThat(cashFlow(company, "CASH_ACCOUNT"))
                .as("không có quỹ nào khai số hiệu này nên chưa phân bổ")
                .containsExactly(
                        "111 0 13000000 25400000 50000000 0 37600000",
                        "112 0 1454500000 456100000 0 50000000 948400000",
                        "total 0 1467500000 481500000 50000000 50000000 986000000");
    }

    private List<String> cashFlow(Company company, String groupBy) throws Exception {
        MvcResult result = mvc.perform(get("/api/reports/cash-flow")
                        .param("from", "2027-01-01")
                        .param("to", "2027-03-31")
                        .param("groupBy", groupBy)
                        .with(company.as("reporting.cash:read")))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode report = json.readTree(result.getResponse().getContentAsByteArray());
        List<String> rows = new ArrayList<>();
        for (JsonNode row : report.get("rows").get("items")) {
            rows.add(row.get("code").asString() + flow(row.get("amounts")));
        }
        rows.add("total" + flow(report.get("total")));
        return rows;
    }

    private static String flow(JsonNode amounts) {
        StringBuilder text = new StringBuilder();
        for (String field : List.of("opening", "receipts", "payments", "internalIn", "internalOut", "closing")) {
            text.append(' ').append(amounts.get(field).asString());
        }
        return text.toString();
    }

    /** Mục 6 của docs/phases/gd5/data/README.md. */
    private void assertLedgerBooks(Company company, Partners partners) throws Exception {
        JsonNode trialBalance = ledgerBook(company, "S06", null, null);
        List<String> accounts = new ArrayList<>();
        for (JsonNode row : trialBalance.get("accounts")) {
            assertThat(row.get("accountName").asString()).isNotBlank();
            accounts.add(row.get("accountCode").asString() + sides(row, "opening", "turnover", "closing"));
        }
        assertThat(accounts)
                .containsExactly(
                        "111 0 0 63000000 25400000 37600000 0",
                        "112 0 0 1454500000 506100000 948400000 0",
                        "131 0 0 192500000 159500000 49500000 16500000",
                        "1331 0 0 19000000 18000000 1000000 0",
                        "1332 0 0 24000000 0 24000000 0",
                        "156 0 0 150000000 111000000 39000000 0",
                        "211 0 0 240000000 0 240000000 0",
                        "2141 0 0 0 4000000 0 4000000",
                        "242 0 0 36000000 3000000 33000000 0",
                        "331 0 0 150000000 165000000 50000000 65000000",
                        "33311 0 0 18500000 18500000 0 0",
                        "3334 0 0 0 3100000 0 3100000",
                        "334 0 0 20000000 40000000 0 20000000",
                        "335 0 0 0 2500000 0 2500000",
                        "3411 0 0 0 300000000 0 300000000",
                        "41111 0 0 0 1000000000 0 1000000000",
                        "4212 0 0 28600000 40000000 0 11400000",
                        "511 0 0 185000000 185000000 0 0",
                        "515 0 0 500000 500000 0 0",
                        "521 0 0 5000000 5000000 0 0",
                        "632 0 0 111000000 111000000 0 0",
                        "6351 0 0 5000000 5000000 0 0",
                        "6417 0 0 4000000 4000000 0 0",
                        "6421 0 0 40000000 40000000 0 0",
                        "6424 0 0 4000000 4000000 0 0",
                        "6427 0 0 3000000 3000000 0 0",
                        "711 0 0 2000000 2000000 0 0",
                        "811 0 0 1000000 1000000 0 0",
                        "82111 0 0 3100000 3100000 0 0",
                        "911 0 0 211100000 211100000 0 0");
        assertThat(sides(trialBalance, "opening", "turnover", "closing"))
                .isEqualTo(" 0 0 2970800000 2970800000 1422500000 1422500000");

        assertThat(bookLines(ledgerBook(company, "S31", null, partners.k1())))
                .containsExactly(
                        "2027-01-20 511 150000000 0 150000000 0",
                        "2027-01-20 33311 15000000 0 165000000 0",
                        "2027-02-15 112 0 110000000 55000000 0",
                        "2027-02-20 521 0 5000000 50000000 0",
                        "2027-02-20 33311 0 500000 49500000 0");
        assertThat(bookLines(ledgerBook(company, "S31", null, partners.k2())))
                .containsExactly(
                        "2027-01-25 112 0 44000000 0 44000000",
                        "2027-02-15 511 25000000 0 0 19000000",
                        "2027-02-15 33311 2500000 0 0 16500000");
        JsonNode cash = ledgerBook(company, "S07A", null, null);
        assertThat(bookLines(cash))
                .containsExactly(
                        "2027-02-05 112 50000000 0 50000000 0",
                        "2027-02-05 334 0 20000000 30000000 0",
                        "2027-03-15 511 10000000 0 40000000 0",
                        "2027-03-15 33311 1000000 0 41000000 0",
                        "2027-03-20 711 2000000 0 43000000 0",
                        "2027-03-20 811 0 1000000 42000000 0",
                        "2027-03-25 6417 0 4000000 38000000 0",
                        "2027-03-25 1331 0 400000 37600000 0");
        assertThat(sides(cash, "opening", "turnover", "closing")).isEqualTo(" 0 0 63000000 25400000 37600000 0");
    }

    private JsonNode ledgerBook(Company company, String form, @Nullable String account, @Nullable UUID partner)
            throws Exception {
        MockHttpServletRequestBuilder request = get("/api/ledger-books/" + form)
                .param("from", "2027-01-01")
                .param("to", "2027-03-31")
                .param("size", "200")
                .with(company.as("accounting.ledger-book:read"));
        if (account != null) {
            request.param("accountCode", account);
        }
        if (partner != null) {
            request.param("partnerId", partner.toString());
        }
        return json.readTree(mvc.perform(request)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray());
    }

    private static List<String> bookLines(JsonNode book) {
        List<String> lines = new ArrayList<>();
        for (JsonNode line : book.get("lines").get("items")) {
            List<String> counters = new ArrayList<>();
            line.get("counterAccounts").forEach(counter -> counters.add(counter.asString()));
            lines.add(line.get("entryDate").asString() + " " + String.join("+", counters) + " "
                    + line.get("debit").asString() + " " + line.get("credit").asString() + sides(line, "balance"));
        }
        return lines;
    }

    private static String sides(JsonNode node, String... fields) {
        StringBuilder text = new StringBuilder();
        for (String field : fields) {
            text.append(' ').append(node.get(field).get("debit").asString());
            text.append(' ').append(node.get(field).get("credit").asString());
        }
        return text.toString();
    }

    @Test
    void balanceSheetBeforeClosingCountsTheUnclosedResultInRetainedEarningsAndWarns() throws Exception {
        Company company = company();
        createAccount(company, "6351", "Lãi vay phải trả", "635", "INTEREST");
        bookQuarter(company, partners(company));

        JsonNode b01 = statement(company, "B01", "2027-01-01", "2027-03-31");
        assertThat(value(b01, "421b", "current")).isEqualByComparingTo("11400000");
        assertThat(value(b01, "270", "current")).isEqualByComparingTo(value(b01, "440", "current"));
        assertThat(warningCodes(b01)).containsExactly("UNCLOSED_RESULT");
        // B02 không phụ thuộc việc đã kết chuyển hay chưa.
        assertThat(value(statement(company, "B02", "2027-01-01", "2027-03-31"), "60", "current"))
                .isEqualByComparingTo("11400000");
    }

    @Test
    void reversedEntriesAndUntaggedInterestAndUnclassifiedCashFlowsAreReported() throws Exception {
        Company company = company();
        book(company, "2027-03-02", line("112", 1_000_000_000L, 0), line("41111", 0, 1_000_000_000L));
        UUID revenue = book(company, "2027-03-05", line("111", 50_000_000L, 0), line("511", 0, 50_000_000L));
        inTenant(
                company,
                () -> ledger.post(posting(
                        company,
                        "2027-03-06",
                        revenue,
                        List.of(line("111", 0, 50_000_000L), line("511", 50_000_000L, 0)))));
        book(company, "2027-03-10", line("635", 2_000_000L, 0), line("112", 0, 2_000_000L));
        book(company, "2027-03-12", line("112", 9_000_000L, 0), line("347", 0, 9_000_000L));

        JsonNode b02 = statement(company, "B02", "2027-03-01", "2027-03-31");
        // Bút toán doanh thu bị đảo trong tháng không để lại gì trên báo cáo.
        assertThat(value(b02, "01", "current")).isEqualByComparingTo("0");
        assertThat(value(b02, "22", "current")).isEqualByComparingTo("2000000");
        assertThat(value(b02, "23", "current")).isEqualByComparingTo("0");
        assertThat(warningCodes(b02)).containsExactly("INTEREST_UNTAGGED");

        JsonNode b03 = statement(company, "B03", "2027-03-01", "2027-03-31");
        assertThat(value(b03, "01", "current")).isEqualByComparingTo("0");
        assertThat(value(b03, "06", "current")).isEqualByComparingTo("9000000");
        assertThat(value(b03, "07", "current")).isEqualByComparingTo("-2000000");
        assertThat(value(b03, "70", "current")).isEqualByComparingTo("1007000000");
        assertThat(warningCodes(b03)).containsExactly("UNCLASSIFIED_CASH_FLOW");
        assertThat(b03.get("warnings").get(0).get("entryIds")).hasSize(1);

        // Kỳ sau: số đầu kỳ của B03 là tiền cuối tháng trước.
        JsonNode april = statement(company, "B03", "2027-04-01", "2027-04-30");
        assertThat(value(april, "60", "current")).isEqualByComparingTo("1007000000");
        assertThat(value(april, "70", "current")).isEqualByComparingTo("1007000000");
    }

    @Test
    void exportsPdfAndXlsx() throws Exception {
        Company company = company();
        book(company, "2027-01-02", line("112", 1_000_000_000L, 0), line("41111", 0, 1_000_000_000L));

        MvcResult pdf = mvc.perform(get(STATEMENTS + "B01/export")
                        .param("from", "2027-01-01")
                        .param("to", "2027-03-31")
                        .param("format", "PDF")
                        .with(company.as(EXPORTER)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string(
                                "Content-Disposition", "attachment; filename=\"B01-DN_2027-01-01_2027-03-31.pdf\""))
                .andReturn();
        try (PDDocument document = Loader.loadPDF(pdf.getResponse().getContentAsByteArray())) {
            String text = new PDFTextStripper().getText(document);
            assertThat(text).contains("BÁO CÁO TÌNH HÌNH TÀI CHÍNH", "1.000.000.000", "Số liệu tạm");
        }

        MvcResult xlsx = mvc.perform(get(STATEMENTS + "B03/export")
                        .param("from", "2027-01-01")
                        .param("to", "2027-03-31")
                        .param("format", "XLSX")
                        .with(company.as(EXPORTER)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", StatementXlsxWriter.CONTENT_TYPE))
                .andReturn();
        try (ReadableWorkbook workbook =
                new ReadableWorkbook(new ByteArrayInputStream(xlsx.getResponse().getContentAsByteArray()))) {
            Row cashEnd = workbook.getFirstSheet().read().stream()
                    .filter(r -> r.getCellText(1).equals("70"))
                    .findFirst()
                    .orElseThrow();
            assertThat(cashEnd.getCellAsNumber(2).orElseThrow()).isEqualByComparingTo("1000000000");
        }
    }

    @Test
    void permissionsRangeAndTenantIsolation() throws Exception {
        Company company = company();
        book(company, "2027-01-02", line("112", 1_000_000_000L, 0), line("41111", 0, 1_000_000_000L));

        mvc.perform(get(STATEMENTS + "B01")
                        .param("from", "2027-01-01")
                        .param("to", "2027-01-31")
                        .with(company.as("accounting.closing:read")))
                .andExpect(status().isForbidden());
        mvc.perform(get(STATEMENTS + "B01/export")
                        .param("from", "2027-01-01")
                        .param("to", "2027-01-31")
                        .param("format", "PDF")
                        .with(company.as(READER)))
                .andExpect(status().isForbidden());
        mvc.perform(get(STATEMENTS + "B02")
                        .param("from", "2027-01-02")
                        .param("to", "2027-02-27")
                        .with(company.as(READER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[*].field").value(containsInAnyOrder("from", "to")));
        mvc.perform(get(STATEMENTS + "B02")
                        .param("from", "2027-11-01")
                        .param("to", "2028-01-31")
                        .with(company.as(READER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        mvc.perform(get(STATEMENTS + "B09")
                        .param("from", "2027-01-01")
                        .param("to", "2027-01-31")
                        .with(company.as(READER)))
                .andExpect(status().isBadRequest());

        // Tenant khác không thấy sổ cái của công ty này.
        Company other = company();
        assertAllZero(statement(other, "B01", "2027-01-01", "2027-01-31"), "current");
        assertThat(value(statement(company, "B01", "2027-01-01", "2027-01-31"), "110", "current"))
                .isEqualByComparingTo("1000000000");
    }

    @Test
    void reportTagIsCheckedAgainstTheCatalogAndMovesLoansToLongTerm() throws Exception {
        Company company = company();
        mvc.perform(postJson(
                                "/api/accounts",
                                "{\"code\":\"511X\",\"name\":\"Doanh thu X\",\"catalogCode\":\"511\","
                                        + "\"reportTag\":\"INTEREST\"}")
                        .with(company.as(ACCOUNT_MAKER)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-REPORT-TAG-INVALID"));
        mvc.perform(postJson(
                                "/api/accounts",
                                "{\"code\":\"3411DH\",\"name\":\"Vay dài hạn\",\"catalogCode\":\"3411\","
                                        + "\"reportTag\":\"LONG_TERM\"}")
                        .with(company.as(ACCOUNT_MAKER)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reportTag").value("LONG_TERM"));
        book(company, "2027-01-05", line("112", 300_000_000L, 0), line("3411DH", 0, 300_000_000L));
        JsonNode b01 = statement(company, "B01", "2027-01-01", "2027-01-31");
        assertThat(value(b01, "320", "current")).isEqualByComparingTo("0");
        assertThat(value(b01, "338", "current")).isEqualByComparingTo("300000000");
        assertThat(value(b01, "270", "current")).isEqualByComparingTo(value(b01, "440", "current"));
    }

    // ---------------------------------------------------------------- bộ số liệu

    /** 30 bút toán ghi tay quý 1/2027 (bộ số liệu của {@code docs/phases/gd1/data/}). */
    private void bookQuarter(Company company, Partners p) {
        book(company, "2027-01-02", line("112", 1_000_000_000L, 0), line("41111", 0, 1_000_000_000L));
        book(company, "2027-01-05", line("112", 300_000_000L, 0), line("3411", 0, 300_000_000L));
        book(
                company,
                "2027-01-12",
                line("156", 150_000_000L, 0),
                line("1331", 15_000_000L, 0),
                supplier(p.n1(), 0, 165_000_000L));
        book(company, "2027-01-15", supplier(p.n2(), 50_000_000L, 0), line("112", 0, 50_000_000L));
        book(
                company,
                "2027-01-20",
                customer(p.k1(), 165_000_000L, 0),
                line("511", 0, 150_000_000L),
                line("33311", 0, 15_000_000L));
        book(company, "2027-01-20", line("632", 90_000_000L, 0), line("156", 0, 90_000_000L));
        book(company, "2027-01-25", line("112", 44_000_000L, 0), customer(p.k2(), 0, 44_000_000L));
        book(company, "2027-01-31", line("6421", 20_000_000L, 0), line("334", 0, 20_000_000L));
        book(company, "2027-02-05", line("111", 50_000_000L, 0), line("112", 0, 50_000_000L));
        book(company, "2027-02-05", line("334", 20_000_000L, 0), line("111", 0, 20_000_000L));
        book(
                company,
                "2027-02-10",
                line("211", 240_000_000L, 0),
                line("1332", 24_000_000L, 0),
                line("112", 0, 264_000_000L));
        book(
                company,
                "2027-02-10",
                line("242", 36_000_000L, 0),
                line("1331", 3_600_000L, 0),
                line("112", 0, 39_600_000L));
        book(company, "2027-02-15", line("112", 110_000_000L, 0), customer(p.k1(), 0, 110_000_000L));
        book(
                company,
                "2027-02-15",
                customer(p.k2(), 27_500_000L, 0),
                line("511", 0, 25_000_000L),
                line("33311", 0, 2_500_000L));
        book(company, "2027-02-15", line("632", 15_000_000L, 0), line("156", 0, 15_000_000L));
        book(
                company,
                "2027-02-20",
                line("521", 5_000_000L, 0),
                line("33311", 500_000L, 0),
                customer(p.k1(), 0, 5_500_000L));
        book(company, "2027-02-28", line("6421", 20_000_000L, 0), line("334", 0, 20_000_000L));
        book(company, "2027-02-28", line("6351", 2_500_000L, 0), line("112", 0, 2_500_000L));
        book(company, "2027-03-10", supplier(p.n1(), 100_000_000L, 0), line("112", 0, 100_000_000L));
        book(
                company,
                "2027-03-15",
                line("111", 11_000_000L, 0),
                line("511", 0, 10_000_000L),
                line("33311", 0, 1_000_000L));
        book(company, "2027-03-15", line("632", 6_000_000L, 0), line("156", 0, 6_000_000L));
        book(company, "2027-03-20", line("111", 2_000_000L, 0), line("711", 0, 2_000_000L));
        book(company, "2027-03-20", line("811", 1_000_000L, 0), line("111", 0, 1_000_000L));
        book(company, "2027-03-25", line("6417", 4_000_000L, 0), line("1331", 400_000L, 0), line("111", 0, 4_400_000L));
        book(company, "2027-03-31", line("6424", 4_000_000L, 0), line("2141", 0, 4_000_000L));
        book(company, "2027-03-31", line("6427", 3_000_000L, 0), line("242", 0, 3_000_000L));
        book(company, "2027-03-31", line("6351", 2_500_000L, 0), line("335", 0, 2_500_000L));
        book(company, "2027-03-31", line("112", 500_000L, 0), line("515", 0, 500_000L));
        book(company, "2027-03-31", line("33311", 18_000_000L, 0), line("1331", 0, 18_000_000L));
        book(company, "2027-03-31", line("82111", 3_100_000L, 0), line("3334", 0, 3_100_000L));
    }

    // ---------------------------------------------------------------- công cụ

    private Company company() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgUnit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Company company = new Company(tenant, orgUnit);
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2027}").with(company.as("accounting.period:create")))
                .andExpect(status().isCreated());
        return company;
    }

    private Partners partners(Company company) throws Exception {
        return new Partners(
                partner(company, "/api/customers", "K1"),
                partner(company, "/api/customers", "K2"),
                partner(company, "/api/suppliers", "N1"),
                partner(company, "/api/suppliers", "N2"));
    }

    private UUID partner(Company company, String uri, String code) throws Exception {
        MvcResult created = mvc.perform(postJson(
                                uri,
                                "{\"code\":\"" + code + "\",\"name\":\"Công ty " + code + "\",\"paymentTermDays\":30}")
                        .with(company.as(PARTNER_MAKER)))
                .andExpect(status().isCreated())
                .andReturn();
        String id = json.readTree(created.getResponse().getContentAsString())
                .get("id")
                .asString();
        mvc.perform(postJson(uri + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(company.as(PARTNER_APPROVER)))
                .andExpect(status().isOk());
        return UUID.fromString(id);
    }

    private void createAccount(Company company, String code, String name, String catalogCode, String tag)
            throws Exception {
        mvc.perform(postJson(
                                "/api/accounts",
                                "{\"code\":\"" + code + "\",\"name\":\"" + name + "\",\"catalogCode\":\"" + catalogCode
                                        + "\",\"reportTag\":\"" + tag + "\"}")
                        .with(company.as(ACCOUNT_MAKER)))
                .andExpect(status().isCreated());
    }

    private static LedgerLine line(String account, long debit, long credit) {
        return new LedgerLine(account, BigDecimal.valueOf(debit), BigDecimal.valueOf(credit), null, null, null, null);
    }

    private static LedgerLine customer(UUID partner, long debit, long credit) {
        return new LedgerLine(
                "131",
                BigDecimal.valueOf(debit),
                BigDecimal.valueOf(credit),
                null,
                PartnerType.CUSTOMER,
                partner,
                null);
    }

    private static LedgerLine supplier(UUID partner, long debit, long credit) {
        return new LedgerLine(
                "331",
                BigDecimal.valueOf(debit),
                BigDecimal.valueOf(credit),
                null,
                PartnerType.SUPPLIER,
                partner,
                null);
    }

    private UUID book(Company company, String date, LedgerLine... lines) {
        return inTenant(company, () -> ledger.post(posting(company, date, null, List.of(lines))));
    }

    private static LedgerPosting posting(
            Company company, String date, @Nullable UUID reversalOf, List<LedgerLine> lines) {
        return new LedgerPosting(
                company.orgUnit(),
                LocalDate.parse(date),
                LedgerSource.MANUAL,
                "TEST_ENTRY",
                UUID.randomUUID(),
                null,
                null,
                reversalOf,
                "Thử báo cáo tài chính",
                lines,
                null);
    }

    private void postClosingRun(Company company, int month) throws Exception {
        String body = "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"year\":2027,\"month\":" + month + "}";
        RequestPostProcessor maker = company.as(CLOSING_MAKER);
        MvcResult created = mvc.perform(postJson("/api/closing-runs", body).with(maker))
                .andExpect(status().isCreated())
                .andReturn();
        String id = json.readTree(created.getResponse().getContentAsString())
                .get("id")
                .asString();
        MvcResult submitted = mvc.perform(
                        postJson("/api/closing-runs/" + id + "/submit", "{}").with(maker))
                .andExpect(status().isOk())
                .andReturn();
        mvc.perform(postJson("/api/closing-runs/" + id + "/approve", "{}")
                        .header(
                                "If-Match",
                                Objects.requireNonNull(submitted.getResponse().getHeader("ETag")))
                        .with(company.as(CLOSING_APPROVER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    private void closePeriod(Company company, int month) throws Exception {
        JsonNode periods = json.readTree(
                mvc.perform(get("/api/fiscal-periods").param("year", "2027").with(company.as(CHIEF)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());
        JsonNode period = periods.get(month - 1);
        mvc.perform(postJson("/api/fiscal-periods/" + period.get("id").asString() + "/close", "{}")
                        .header("If-Match", "\"" + period.get("version").asLong() + "\"")
                        .with(company.as(CHIEF)))
                .andExpect(status().isOk());
    }

    private JsonNode statement(Company company, String form, String from, String to) throws Exception {
        return json.readTree(mvc.perform(get(STATEMENTS + form)
                        .param("from", from)
                        .param("to", to)
                        .with(company.as(READER)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    }

    private static Map<String, JsonNode> lines(JsonNode statement) {
        Map<String, JsonNode> byCode = new HashMap<>();
        for (JsonNode line : statement.get("lines")) {
            if (!line.get("code").asString().isEmpty()) {
                byCode.put(line.get("code").asString(), line);
            }
        }
        return byCode;
    }

    private static BigDecimal value(JsonNode statement, String code, String column) {
        JsonNode line = Objects.requireNonNull(lines(statement).get(code), code);
        return new BigDecimal(line.get(column).asString());
    }

    private static void assertValues(JsonNode statement, String column, Map<String, String> expected) {
        List<String> mismatches = new ArrayList<>();
        expected.forEach((code, amount) -> {
            BigDecimal actual = value(statement, code, column);
            if (actual.compareTo(new BigDecimal(amount)) != 0) {
                mismatches.add(code + ": mong đợi " + amount + ", thực tế " + actual.toPlainString());
            }
        });
        assertThat(mismatches).isEmpty();
    }

    private static void assertAllZero(JsonNode statement, String column) {
        lines(statement)
                .forEach((code, line) -> assertThat(
                                new BigDecimal(line.get(column).asString()))
                        .as(code)
                        .isEqualByComparingTo("0"));
    }

    private static List<String> warningCodes(JsonNode statement) {
        List<String> codes = new ArrayList<>();
        statement.get("warnings").forEach(w -> codes.add(w.get("code").asString()));
        return codes;
    }

    private <T> T inTenant(Company company, Supplier<T> action) {
        return Objects.requireNonNull(
                TenantFixtures.asTenant(company.tenant(), () -> tx.execute(status -> action.get())));
    }
}
