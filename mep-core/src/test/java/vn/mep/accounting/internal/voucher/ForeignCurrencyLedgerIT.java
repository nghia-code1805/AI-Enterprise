package vn.mep.accounting.internal.voucher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Chiều ngoại tệ của phiếu kế toán và sổ cái (ADR 0041, bước 4b): số VND của dòng phải bằng số ngoại tệ nhân tỷ giá, ngoại tệ
 * phải đang dùng, dòng 131/331 chưa mang ngoại tệ, và phiếu đảo giữ nguyên số ngoại tệ kể cả khi loại tiền đã ngừng dùng.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class ForeignCurrencyLedgerIT {

    private static final String[] MAKER = {
        "accounting.journal:read", "accounting.journal:create", "accounting.period:read"
    };
    private static final String[] APPROVER = {"accounting.journal:read", "accounting.journal:approve"};
    private static final String[] CHIEF = {"accounting.period:read", "accounting.period:create"};

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    private record Company(UUID tenant, UUID orgUnit, UUID maker, UUID approver, UUID chief) {

        RequestPostProcessor asMaker() {
            return authentication(TestPrincipals.user(tenant, maker, MAKER));
        }

        RequestPostProcessor asApprover() {
            return authentication(TestPrincipals.user(tenant, approver, APPROVER));
        }

        RequestPostProcessor asChief() {
            return authentication(TestPrincipals.user(tenant, chief, CHIEF));
        }
    }

    @BeforeEach
    void seedCatalog() {
        LedgerTestData.seedCatalog();
    }

    @Test
    void aForeignLineIsPostedWithItsAmountAndRateAndMirroredByTheReversal() throws Exception {
        Company company = company();
        LedgerTestData.currency(company.tenant(), "USD", 2, "ACTIVE");

        String original = post(
                company,
                "2026-03-10",
                fxLine("981", "2500000", "0", "USD", "100", "25000"),
                line("982", "0", "2500000"));
        JsonNode entry = entryLines(company, entryOf(company, original));
        JsonNode first = entry.get(0);
        assertThat(first.get("currency").asString()).isEqualTo("USD");
        assertThat(new BigDecimal(first.get("fxAmount").asString())).isEqualByComparingTo("100");
        assertThat(new BigDecimal(first.get("fxRate").asString())).isEqualByComparingTo("25000");
        assertThat(entry.get(1).get("currency").isNull()).isTrue();

        // Loại tiền ngừng dùng sau khi đã ghi sổ: bút toán mới bị từ chối nhưng phiếu đảo vẫn ghi được.
        LedgerTestData.currency(company.tenant(), "USD", 2, "INACTIVE");
        String fresh = create(
                company, "2026-03-11", fxLine("981", "250000", "0", "USD", "10", "25000"), line("982", "0", "250000"));
        submit(company, fresh)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FX-NOT-SUPPORTED"))
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].currency"));

        MvcResult reversal = mvc.perform(postJson("/api/journal-vouchers/" + original + "/reverse", "{}")
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lines[0].currency").value("USD"))
                .andReturn();
        String reversalId = field(reversal, "id");
        approve(company, reversalId);
        JsonNode mirrored = entryLines(company, entryOf(company, reversalId));
        assertThat(mirrored.get(0).get("currency").asString()).isEqualTo("USD");
        assertThat(new BigDecimal(mirrored.get(0).get("fxAmount").asString())).isEqualByComparingTo("100");
        assertThat(mirrored.get(0).get("credit").asString()).isEqualTo("2500000");
    }

    @Test
    void theVndAmountMustEqualTheForeignAmountTimesTheRate() throws Exception {
        Company company = company();
        LedgerTestData.currency(company.tenant(), "USD", 2, "ACTIVE");

        // 100 × 25000 = 2.500.000, không phải 2.400.000.
        mvc.perform(postJson(
                                "/api/journal-vouchers",
                                voucher(
                                        company,
                                        "2026-03-10",
                                        fxLine("981", "2400000", "0", "USD", "100", "25000"),
                                        line("982", "0", "2400000")))
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].fxAmount"));

        // Số ngoại tệ 0 không đổi được VND: không nhận ở phiếu tay (chỉ ACC-FX, bước 4c, có đường riêng).
        mvc.perform(postJson(
                                "/api/journal-vouchers",
                                voucher(
                                        company,
                                        "2026-03-10",
                                        fxLine("981", "1000000000", "0", "USD", "0", "1"),
                                        line("982", "0", "1000000000")))
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].fxAmount"));

        // Thiếu một trong ba trường ngoại tệ.
        mvc.perform(postJson(
                                "/api/journal-vouchers",
                                voucher(
                                        company,
                                        "2026-03-10",
                                        "{\"accountCode\":\"981\",\"debit\":\"10\",\"credit\":\"0\",\"currency\":\"USD\"}",
                                        line("982", "0", "10")))
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].currency"));

        // Tỷ giá quá bốn số lẻ.
        mvc.perform(postJson(
                                "/api/journal-vouchers",
                                voucher(
                                        company,
                                        "2026-03-10",
                                        fxLine("981", "10", "0", "USD", "1", "10.00001"),
                                        line("982", "0", "10")))
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].fxRate"));

        // Làm tròn VND một lần ở cuối (HALF_UP): 33,33 USD × 25.000,5 = 833.266,665 → 833.267.
        post(
                company,
                "2026-03-12",
                fxLine("981", "833267", "0", "USD", "33.33", "25000.5"),
                line("982", "0", "833267"));
    }

    @Test
    void foreignAmountsKeepTheMinorUnitsOfTheCurrencyAndReceivablesAreNotSupportedYet() throws Exception {
        Company company = company();
        LedgerTestData.currency(company.tenant(), "JPY", 0, "ACTIVE");
        LedgerTestData.currency(company.tenant(), "USD", 2, "ACTIVE");
        UUID customer = LedgerTestData.customer(company.tenant(), "ACTIVE");

        String yen =
                create(company, "2026-03-10", fxLine("981", "165", "0", "JPY", "1.5", "110"), line("982", "0", "165"));
        submit(company, yen)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FX-NOT-SUPPORTED"))
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].fxAmount"));

        String receivable = create(
                company,
                "2026-03-10",
                "{\"accountCode\":\"131\",\"debit\":\"2500000\",\"credit\":\"0\",\"partnerType\":\"CUSTOMER\",\"partnerId\":\""
                        + customer + "\",\"currency\":\"USD\",\"fxAmount\":\"100\",\"fxRate\":\"25000\"}",
                line("982", "0", "2500000"));
        submit(company, receivable)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FX-NOT-SUPPORTED"))
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].currency"));

        String unknown =
                create(company, "2026-03-10", fxLine("981", "100", "0", "EUR", "4", "25"), line("982", "0", "100"));
        submit(company, unknown)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].currency"));
    }

    private ResultActions submit(Company company, String id) throws Exception {
        return mvc.perform(
                postJson("/api/journal-vouchers/" + id + "/submit", "{}").with(company.asMaker()));
    }

    private String create(Company company, String docDate, String... lines) throws Exception {
        return field(
                mvc.perform(postJson("/api/journal-vouchers", voucher(company, docDate, lines))
                                .with(company.asMaker()))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
    }

    /** Lập, trình và duyệt một phiếu (năm 2026 đã mở); trả id. */
    private String post(Company company, String docDate, String... lines) throws Exception {
        String id = create(company, docDate, lines);
        approve(company, id);
        return id;
    }

    private void approve(Company company, String id) throws Exception {
        MvcResult submitted = submit(company, id).andExpect(status().isOk()).andReturn();
        mvc.perform(postJson("/api/journal-vouchers/" + id + "/approve", "{}")
                        .header("If-Match", submitted.getResponse().getHeader("ETag"))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    private String entryOf(Company company, String voucherId) throws Exception {
        JsonNode page = body(mvc.perform(get("/api/journal-entries")
                        .param("from", "2000-01-01")
                        .param("to", "2099-12-31")
                        .param("size", "200")
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn());
        for (JsonNode entry : page.get("items")) {
            if (entry.get("sourceDocId").asString().equals(voucherId)) {
                return entry.get("id").asString();
            }
        }
        throw new AssertionError("Không có bút toán của phiếu " + voucherId);
    }

    private JsonNode entryLines(Company company, String entryId) throws Exception {
        return body(mvc.perform(get("/api/journal-entries/" + entryId).with(company.asMaker()))
                        .andExpect(status().isOk())
                        .andReturn())
                .get("lines");
    }

    private Company company() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgUnit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Company company = new Company(tenant, orgUnit, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2026}").with(company.asChief()))
                .andExpect(status().isCreated());
        return company;
    }

    private static String voucher(Company company, String docDate, String... lines) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"" + docDate
                + "\",\"description\":\"Phiếu ngoại tệ\",\"lines\":[" + String.join(",", List.of(lines)) + "]}";
    }

    private static String line(String account, String debit, String credit) {
        return "{\"accountCode\":\"" + account + "\",\"debit\":\"" + debit + "\",\"credit\":\"" + credit + "\"}";
    }

    private static String fxLine(
            String account, String debit, String credit, String currency, String fxAmount, String fxRate) {
        return "{\"accountCode\":\"" + account + "\",\"debit\":\"" + debit + "\",\"credit\":\"" + credit
                + "\",\"currency\":\"" + currency + "\",\"fxAmount\":\"" + fxAmount + "\",\"fxRate\":\"" + fxRate
                + "\"}";
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    private String field(MvcResult result, String name) throws Exception {
        return body(result).get(name).asString();
    }
}
