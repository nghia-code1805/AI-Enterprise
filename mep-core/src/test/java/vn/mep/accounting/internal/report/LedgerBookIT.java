package vn.mep.accounting.internal.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.accounting.internal.report.LedgerBookService.LedgerBookQuery;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Sổ kế toán theo mẫu Thông tư 99 (thiết kế GĐ 5 mục 10). Số tính tay của cả bộ GĐ 1 so ở {@link FinancialStatementIT}. */
@MepWorkerIntegrationTest
class LedgerBookIT {

    private static final String READ = "accounting.ledger-book:read";
    private static final String EXPORT = "accounting.ledger-book:export";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    GeneralLedger ledger;

    @Autowired
    LedgerBookService service;

    private record Company(UUID tenant, UUID orgUnit) {

        RequestPostProcessor as(String... permissions) {
            return authentication(TestPrincipals.user(tenant, UUID.randomUUID(), permissions));
        }
    }

    @Test
    void entryWithSeveralLinesOnBothSidesListsCounterAccountsWithoutSplittingTheAmount() throws Exception {
        Company company = company();
        book(company, "2027-01-10", line("6421", 100, 0), line("1331", 10, 0), line("111", 0, 60), line("112", 0, 50));

        JsonNode cash = read(company, "S07A", "from=2027-01-01&to=2027-01-31");

        assertThat(cash.get("lines").get("items")).hasSize(1);
        JsonNode only = cash.get("lines").get("items").get(0);
        assertThat(only.get("counterAccounts").toString()).isEqualTo("[\"6421\",\"1331\"]");
        assertThat(only.get("credit").asString()).isEqualTo("60");
        assertThat(cash.get("closing").get("credit").asString())
                .as("quỹ âm hiện ở bên Có")
                .isEqualTo("60");
    }

    @Test
    void journalNumbersRunThroughTheYearAndTheGeneralLedgerPointsAtThem() throws Exception {
        Company company = company();
        for (int day = 1; day <= 20; day++) {
            book(
                    company,
                    LocalDate.of(2027, 1, day).toString(),
                    line("112", 1000 + day, 0),
                    line("41111", 0, 1000 + day));
        }
        book(company, "2027-02-03", line("111", 700, 0), line("112", 0, 700));

        JsonNode first = read(company, "S03A", "from=2027-01-01&to=2027-02-28&size=25");
        assertThat(numbers(first)).startsWith("1/1", "1/2").endsWith("1/25").hasSize(25);
        JsonNode second = read(
                company,
                "S03A",
                "from=2027-01-01&to=2027-02-28&size=25&cursor="
                        + first.get("lines").get("nextCursor").asString());
        assertThat(numbers(second))
                .startsWith("1/26")
                .contains("1/30", "2/31")
                .endsWith("2/42")
                .hasSize(17);
        assertThat(second.get("lines").get("nextCursor").isNull()).isTrue();

        JsonNode february = read(company, "S03A", "from=2027-02-01&to=2027-02-28");
        assertThat(numbers(february)).as("in giữa năm vẫn mang số của cả năm").containsExactly("2/41", "2/42");
        assertThat(february.get("carriedForward").get("debit").asString()).isEqualTo("20210");
        assertThat(february.get("opening").isNull()).isTrue();

        JsonNode general = read(company, "S03B", "from=2027-02-01&to=2027-02-28&accountCode=112");
        assertThat(numbers(general)).containsExactly("2/42");
        assertThat(general.get("opening").get("debit").asString()).isEqualTo("20210");
        assertThat(general.get("closing").get("debit").asString()).isEqualTo("19510");
        assertThat(general.get("quarterToDate").get("debit").asString()).isEqualTo("20210");
        assertThat(general.get("quarterToDate").get("credit").asString()).isEqualTo("700");
    }

    @Test
    void runningBalanceContinuesAcrossPages() throws Exception {
        Company company = company();
        book(company, "2027-01-05", line("112", 1000, 0), line("41111", 0, 1000));
        book(company, "2027-01-06", line("6421", 200, 0), line("1331", 20, 0), line("112", 0, 220));
        book(company, "2027-01-07", line("111", 80, 0), line("112", 0, 80));

        JsonNode first = read(company, "S08", "from=2027-01-06&to=2027-01-31&size=1");
        assertThat(balances(first)).as("một bút toán tách hai dòng").containsExactly("800", "780");
        JsonNode second = read(
                company,
                "S08",
                "from=2027-01-06&to=2027-01-31&size=1&cursor="
                        + first.get("lines").get("nextCursor").asString());
        assertThat(balances(second)).containsExactly("700");
        assertThat(second.get("closing").get("debit").asString()).isEqualTo("700");
    }

    @Test
    void openingEntryIsABalanceNotATurnover() throws Exception {
        Company company = company();
        post(company, "2027-01-01", LedgerSource.OPENING, line("112", 500, 0), line("41111", 0, 500));
        book(company, "2027-01-02", line("111", 100, 0), line("112", 0, 100));

        JsonNode bank = read(company, "S08", "from=2027-01-01&to=2027-01-31");
        assertThat(bank.get("opening").get("debit").asString()).isEqualTo("500");
        assertThat(balances(bank)).containsExactly("400");
        JsonNode trial = read(company, "S06", "from=2027-01-01&to=2027-01-31");
        assertThat(trial.get("opening").get("debit").asString()).isEqualTo("500");
        assertThat(trial.get("turnover").get("debit").asString()).isEqualTo("100");
        assertThat(numbers(read(company, "S03A", "from=2027-01-01&to=2027-01-31")))
                .containsExactly("1/1", "1/2");
        assertThat(read(company, "S06", "from=2027-01-02&to=2027-01-31")
                        .get("opening")
                        .get("debit")
                        .asString())
                .isEqualTo("500");
    }

    @Test
    void parentAccountIncludesDetailAccounts() throws Exception {
        Company company = company();
        book(company, "2027-01-02", line("6421", 30, 0), line("112", 0, 30));
        book(company, "2027-01-03", line("6427", 12, 0), line("112", 0, 12));

        JsonNode detail = read(company, "S38", "from=2027-01-01&to=2027-01-31&accountCode=642");
        assertThat(balances(detail)).containsExactly("30", "42");
        assertThat(detail.get("account").get("code").asString()).isEqualTo("642");
    }

    @Test
    void conditionsThatDoNotFitTheFormAreRejected() throws Exception {
        Company company = company();
        rejected(company, "S03B", "from=2027-01-01&to=2027-01-31", "accountCode");
        rejected(company, "S38", "from=2027-01-01&to=2027-01-31&accountCode=999", "accountCode");
        rejected(company, "S31", "from=2027-01-01&to=2027-01-31", "partnerId");
        rejected(company, "S31", "from=2027-01-01&to=2027-01-31&partnerId=" + UUID.randomUUID(), "partnerId");
        rejected(company, "S07A", "from=2027-01-01&to=2027-01-31&accountCode=112", "accountCode");
        rejected(company, "S08", "from=2027-01-01&to=2027-01-31&accountCode=111", "accountCode");
        rejected(company, "S06", "from=2027-01-01&to=2027-01-31&accountCode=111", "accountCode");
        rejected(company, "S03A", "from=2027-01-01&to=2027-01-31&partnerId=" + UUID.randomUUID(), "partnerId");
        rejected(company, "S06", "from=2026-12-01&to=2027-01-31", "to");
        rejected(company, "S06", "from=2027-02-01&to=2027-01-31", "to");
    }

    @Test
    void readingAndExportingNeedTheirOwnPermissionsAndStayInsideTheTenant() throws Exception {
        Company company = company();
        book(company, "2027-01-02", line("112", 30, 0), line("41111", 0, 30));
        String uri = "/api/ledger-books/S06?from=2027-01-01&to=2027-01-31";
        mvc.perform(get(uri).with(company.as(EXPORT))).andExpect(status().isForbidden());
        mvc.perform(get(uri.replace("S06", "S06/export") + "&format=PDF").with(company.as(READ)))
                .andExpect(status().isForbidden());

        JsonNode other = read(company(), "S06", "from=2027-01-01&to=2027-01-31");
        assertThat(other.get("accounts")).isEmpty();
        assertThat(other.get("turnover").get("debit").asString()).isEqualTo("0");
    }

    @Test
    void everyFormExportsToPdfAndExcel() throws Exception {
        Company company = company();
        String partner = customer(company);
        book(company, "2027-01-02", line("112", 1234567, 0), line("41111", 0, 1234567));
        book(company, "2027-01-03", line("111", 7654321, 0), line("41111", 0, 7654321));
        for (LedgerBookForm form : LedgerBookForm.values()) {
            String extra = switch (form) {
                case S03B, S38 -> "&accountCode=112";
                case S31 -> "&partnerId=" + partner;
                default -> "";
            };
            String uri = "/api/ledger-books/" + form + "/export?from=2027-01-01&to=2027-01-31" + extra + "&format=";
            byte[] pdf = mvc.perform(get(uri + "PDF").with(company.as(EXPORT)))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", "application/pdf"))
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray();
            try (PDDocument document = Loader.loadPDF(pdf)) {
                assertThat(new PDFTextStripper().getText(document))
                        .contains(
                                form.title(),
                                "Mẫu số " + form.formCode(),
                                "99/2025/TT-BTC",
                                "Người đại diện theo pháp luật",
                                "Số liệu tạm, kỳ chưa khóa");
            }
            byte[] xlsx = mvc.perform(get(uri + "XLSX").with(company.as(EXPORT)))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray();
            try (ReadableWorkbook workbook = new ReadableWorkbook(new ByteArrayInputStream(xlsx))) {
                assertThat(workbook.getFirstSheet().getName()).isEqualTo(form.formCode());
                assertThat(workbook.getFirstSheet().read().get(3).getCellText(0))
                        .isEqualTo(form.title());
            }
        }
    }

    @Test
    void theOnlyLegalEntityGivesItsAddressAndTwoLeaveItBlank() throws Exception {
        Company company = company();
        JsonNode unknown = read(company, "S06", "from=2027-01-01&to=2027-01-31").get("companyAddress");
        assertThat(unknown == null || unknown.isNull()).isTrue();

        MepPostgres.jdbcAsSuperuser()
                .update("update md.org_unit set address = 'Số 1 đường Sản Xuất' where id = ?", company.orgUnit());
        TenantFixtures.newBranch(company.tenant(), company.orgUnit());
        assertThat(read(company, "S06", "from=2027-01-01&to=2027-01-31")
                        .get("companyAddress")
                        .asString())
                .isEqualTo("Số 1 đường Sản Xuất");

        TenantFixtures.ensureOrgUnit(company.tenant(), UUID.randomUUID());
        JsonNode two = read(company, "S06", "from=2027-01-01&to=2027-01-31").get("companyAddress");
        assertThat(two == null || two.isNull()).isTrue();
    }

    @Test
    void exportLongerThanTheLimitIsRefused() throws Exception {
        Company company = company();
        book(company, "2027-01-02", line("112", 30, 0), line("41111", 0, 30));
        book(company, "2027-01-03", line("112", 30, 0), line("41111", 0, 30));
        LedgerBookQuery query = new LedgerBookQuery(
                LedgerBookForm.S03A, LocalDate.parse("2027-01-01"), LocalDate.parse("2027-01-31"), null, null);
        SecurityContextHolder.getContext()
                .setAuthentication(TestPrincipals.user(company.tenant(), UUID.randomUUID(), EXPORT));
        try {
            assertThat(TenantFixtures.asTenant(company.tenant(), () -> service.readForExport(query, 4))
                            .lines()
                            .items())
                    .hasSize(4);
            assertThatThrownBy(() -> TenantFixtures.asTenant(company.tenant(), () -> service.readForExport(query, 3)))
                    .hasMessageContaining("hơn 3 dòng");
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    // ---------------------------------------------------------------- công cụ

    private void rejected(Company company, String form, String query, String field) throws Exception {
        mvc.perform(get("/api/ledger-books/" + form + "?" + query).with(company.as(READ)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
    }

    private JsonNode read(Company company, String form, String query) throws Exception {
        MockHttpServletRequestBuilder request =
                get("/api/ledger-books/" + form + "?" + query).with(company.as(READ));
        return json.readTree(mvc.perform(request)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray());
    }

    private static List<String> numbers(JsonNode book) {
        List<String> numbers = new ArrayList<>();
        for (JsonNode line : book.get("lines").get("items")) {
            numbers.add(line.get("journalPage").asLong() + "/"
                    + line.get("journalNo").asLong());
        }
        return numbers;
    }

    private static List<String> balances(JsonNode book) {
        List<String> balances = new ArrayList<>();
        for (JsonNode line : book.get("lines").get("items")) {
            balances.add(line.get("balance").get("debit").asString());
        }
        return balances;
    }

    private Company company() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        Company company = new Company(tenant, TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID()));
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2027}").with(company.as("accounting.period:create")))
                .andExpect(status().isCreated());
        return company;
    }

    private String customer(Company company) throws Exception {
        return json.readTree(mvc.perform(postJson(
                                        "/api/customers",
                                        "{\"code\":\"K1\",\"name\":\"Công ty K1\",\"paymentTermDays\":30}")
                                .with(company.as("masterdata.customer:read", "masterdata.customer:create")))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray())
                .get("id")
                .asString();
    }

    private static LedgerLine line(String account, long debit, long credit) {
        return new LedgerLine(account, BigDecimal.valueOf(debit), BigDecimal.valueOf(credit), null, null, null, null);
    }

    private void book(Company company, String date, LedgerLine... lines) {
        post(company, date, LedgerSource.MANUAL, lines);
    }

    private void post(Company company, String date, LedgerSource source, LedgerLine... lines) {
        LedgerPosting posting = new LedgerPosting(
                company.orgUnit(),
                LocalDate.parse(date),
                source,
                "TEST_ENTRY",
                UUID.randomUUID(),
                "CT-01",
                null,
                null,
                "Thử sổ kế toán",
                List.of(lines),
                null);
        Objects.requireNonNull(
                TenantFixtures.asTenant(company.tenant(), () -> tx.execute(status -> ledger.post(posting))));
    }
}
