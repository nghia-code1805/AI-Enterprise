package vn.mep.finance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import vn.mep.testsupport.TestPrincipals;

/**
 * Thuế thu nhập doanh nghiệp bốn quý và cả năm, nộp thuế và bảng theo dõi năm (ADR 0071). So từng số với {@code docs/phases/bo-sung/data/README.md},
 * tình huống 34: đỏ thì xem lại phép tính của chương trình, không sửa số.
 */
class IncomeTaxYearIT extends TaxPaymentTestSupport {

    private static final String RUNS = "/api/income-tax-runs";
    private static final String RATE = "\"taxRate\":\"20\",\"rateReason\":\"Doanh nghiệp mới, chưa có năm trước\"";

    @Test
    void fourQuartersTheYearAndTheEightyPercentRule() throws Exception {
        Company company = yearBooks();
        book(company, "2026-03-20", "112", "511", "300000000");
        quarter(company, 1, RATE + "," + increase("20000000"), "300000000|320000000|64000000|64000000");
        pay(company, "2026-04-28", "2026-Q1", "64000000");
        book(company, "2026-06-20", "6428", "112", "500000000");
        quarter(company, 2, "", "-200000000|0|0|-64000000");
        book(company, "2026-09-20", "112", "511", "400000000");
        quarter(company, 3, "", "200000000|220000000|44000000|44000000");
        book(company, "2026-12-20", "112", "511", "600000000");
        quarter(company, 4, "", "800000000|820000000|164000000|120000000");
        mvc.perform(get(DUES + "2026-Q4").with(company.asPaymentMaker()))
                .andExpect(jsonPath("$.dues[0].taxType").value("CORPORATE_INCOME"))
                .andExpect(jsonPath("$.dues[0].dueAmount").value("100000000"));
        mvc.perform(get(RUNS + "/summary?year=2026").with(reader(company)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provisional").doesNotExist());

        pay(company, "2027-01-28", "2026-Q4", "100000000");
        quarter(
                company,
                0,
                "\"items\":[{\"kind\":\"INCREASE\",\"description\":\"Chi phí không được trừ\",\"amount\":\"50000000\"},"
                        + "{\"kind\":\"LOSS\",\"lossYear\":2024,\"amount\":\"150000000\"}]",
                "800000000|700000000|140000000|-24000000");

        assertThat(balance(company, "3334")).isEqualTo("24000000");
        assertThat(statement(company, "B02", "50", "51", "60")).containsExactly("800000000", "140000000", "660000000");
        assertThat(periods(company))
                .containsExactly(
                        "1|64000000|64000000|0",
                        "2|-64000000|0|-64000000",
                        "3|44000000|0|-20000000",
                        "4|120000000|100000000|0",
                        "null|-24000000|0|-24000000");
        assertProvisional(company, "164000000", "0");
    }

    @Test
    void payingLessThanEightyPercentShowsTheShortfall() throws Exception {
        Company company = yearWithTax();
        pay(company, "2026-04-28", "2026-Q1", "64000000");
        pay(company, "2027-01-28", "2026-Q4", "40000000");
        assertProvisional(company, "104000000", "8000000");
        assertThat(balance(company, "3334")).isEqualTo("-36000000");
    }

    @Test
    void aPaymentAfterTheDeadlineDoesNotCountAndNeitherDoesAReversedOne() throws Exception {
        Company company = yearWithTax();
        pay(company, "2026-04-28", "2026-Q1", "64000000");
        pay(company, "2027-02-02", "2026-Q4", "100000000");
        assertProvisional(company, "64000000", "48000000");
        assertThat(balance(company, "3334")).isEqualTo("24000000");

        String extra = pay(company, "2027-01-28", "2026-12", "50000000");
        assertProvisional(company, "114000000", "0");
        clock.setInstant(Instant.parse("2027-01-29T03:00:00Z"));
        String reversal = idOf(mvc.perform(postJson(
                                PAYMENTS + "/" + extra + "/reverse",
                                "{\"docDate\":\"2027-01-29\",\"reason\":\"Kho bạc trả lại tiền\"}")
                        .with(company.asPaymentMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        post(company, reversal);
        assertProvisional(company, "64000000", "48000000");
        // Kỳ cả năm là tiền quyết toán, không phải tạm nộp.
        pay(company, "2027-01-30", "2026", "50000000");
        assertProvisional(company, "64000000", "48000000");
    }

    // ---- Thao tác

    private Company yearBooks() throws Exception {
        Company company = books();
        clock.setInstant(Instant.parse("2027-02-05T03:00:00Z"));
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2027}").with(company.as("accounting.period:create")))
                .andExpect(status().isCreated());
        return company;
    }

    /** Thuế cả năm 140.000.000, chỉ bằng một chứng từ năm. */
    private Company yearWithTax() throws Exception {
        Company company = yearBooks();
        book(company, "2026-12-20", "112", "511", "700000000");
        quarter(company, 0, RATE, "700000000|700000000|140000000|140000000");
        return company;
    }

    private static String increase(String amount) {
        return "\"items\":[{\"kind\":\"INCREASE\",\"description\":\"Chi phí không được trừ\",\"amount\":\"" + amount
                + "\"}]";
    }

    /** Lập, trình, duyệt chứng từ thuế; {@code quarter} 0 là chứng từ năm. So lợi nhuận | thu nhập tính thuế | thuế lũy kế | số ghi. */
    private void quarter(Company company, int quarter, String content, String expected) throws Exception {
        String body = "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"year\":2026"
                + (quarter == 0 ? "" : ",\"quarter\":" + quarter) + ",\"content\":{" + content + "}}";
        RequestPostProcessor maker = company.as("accounting.income-tax:read", "accounting.income-tax:create");
        RequestPostProcessor approver = authentication(TestPrincipals.user(
                company.tenant(), UUID.randomUUID(), "accounting.income-tax:read", "accounting.income-tax:approve"));
        JsonNode run = json.readTree(mvc.perform(postJson(RUNS, body).with(maker))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertThat(run.get("ledgerProfit").asString() + "|"
                        + run.get("taxableIncome").asString() + "|"
                        + run.get("cumulativeTax").asString() + "|"
                        + run.get("amount").asString())
                .isEqualTo(expected);
        String uri = RUNS + "/" + run.get("id").asString();
        mvc.perform(postJson(uri + "/submit", "{}").with(maker)).andExpect(status().isOk());
        mvc.perform(postJson(uri + "/approve", "{}")
                        .header("If-Match", etagOf(uri, approver))
                        .with(approver))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.docNo").value(containsString("TNDN-2026-")));
    }

    private String pay(Company company, String date, String period, String amount) throws Exception {
        String payment = draft(company, date, amount, tax("CORPORATE_INCOME", period, amount));
        post(company, payment);
        return payment;
    }

    private static RequestPostProcessor reader(Company company) {
        return company.as("accounting.income-tax:read", "accounting.financial-statement:read");
    }

    private JsonNode summary(Company company) throws Exception {
        return json.readTree(mvc.perform(get(RUNS + "/summary?year=2026").with(reader(company)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    }

    private void assertProvisional(Company company, String paid, String shortfall) throws Exception {
        JsonNode check = summary(company).get("provisional");
        assertThat(check.get("annualTax").asString() + "|"
                        + check.get("requiredTax").asString() + "|"
                        + check.get("deadline").asString() + "|"
                        + check.get("paidTax").asString() + "|"
                        + check.get("shortfall").asString())
                .isEqualTo("140000000|112000000|2027-01-31|" + paid + "|" + shortfall);
    }

    private List<String> periods(Company company) throws Exception {
        List<String> rows = new ArrayList<>();
        summary(company)
                .get("periods")
                .forEach(row -> rows.add(
                        (row.get("quarter") == null || row.get("quarter").isNull()
                                        ? "null"
                                        : row.get("quarter").asString())
                                + "|" + row.get("bookedTax").asString() + "|"
                                + row.get("paidTax").asString() + "|"
                                + row.get("remainingTax").asString()));
        return rows;
    }

    private List<String> statement(Company company, String form, String... codes) throws Exception {
        JsonNode lines = json.readTree(
                        mvc.perform(get("/api/financial-statements/" + form + "?from=2026-01-01&to=2026-12-31")
                                        .with(reader(company)))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString())
                .get("lines");
        List<String> values = new ArrayList<>();
        for (String code : codes) {
            lines.forEach(line -> {
                if (line.get("code").asString().equals(code)) {
                    values.add(line.get("current").asString());
                }
            });
        }
        return values;
    }
}
