package vn.mep.accounting.internal.posting;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.Objects;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * API quy tắc hạch toán ({@code /api/posting-rules}, ADR 0033, mục 3): kiểm bộ dòng lúc lưu, mã sự kiện và ngày hiệu lực duy nhất,
 * sửa thay cả bộ dòng có {@code If-Match}, ngừng dùng và dùng lại, quyền và đăng nhập hai lớp, cách ly tenant.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class PostingRuleApiIT {

    private static final String[] CHIEF = {
        "accounting.posting-rule:read", "accounting.posting-rule:create", "accounting.posting-rule:update"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    private UUID tenant;

    private UUID chief;

    @BeforeEach
    void setUp() {
        tenant = TenantFixtures.newTenant();
        chief = UUID.randomUUID();
        MepPostgres.jdbcAs(MepPostgres.OWNER).update("""
                insert into acc.system_account (id, code, name, account_level, parent_code, source_doc, effective_from,
                                                effective_to, created_at, created_by) values
                  (gen_random_uuid(), '981', 'Thử sổ cái Nợ', 1, null, 'test', date '2000-01-01', null, now(), gen_random_uuid()),
                  (gen_random_uuid(), '982', 'Thử sổ cái Có', 1, null, 'test', date '2000-01-01', null, now(), gen_random_uuid())
                on conflict (code) do nothing
                """);
    }

    @Test
    void aRuleIsCreatedChangedDeactivatedAndReactivated() throws Exception {
        MvcResult created = mvc.perform(
                        postJson("/api/posting-rules", rule("FIN-RCV", "2026-01-01", debit("981"), credit("982")))
                                .with(asChief()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(header().string("Location", Matchers.startsWith("/api/posting-rules/")))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.lines[0].lineNo").value(1))
                .andExpect(jsonPath("$.lines[0].side").value("DEBIT"))
                .andExpect(jsonPath("$.lines[0].accountCode").value("981"))
                .andReturn();
        String id = json.readTree(created.getResponse().getContentAsString())
                .get("id")
                .asString();

        mvc.perform(postJson("/api/posting-rules", rule("FIN-RCV", "2026-01-01", debit("981"), credit("982")))
                        .with(asChief()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-POSTING-RULE-EXISTS"));

        String change = "{\"description\":\"Thu tiền, ba dòng\",\"lines\":[" + debit("981") + "," + credit("982") + ","
                + "{\"side\":\"CREDIT\",\"accountField\":\"vatAccount\",\"amountField\":\"vat\"}]}";
        mvc.perform(put("/api/posting-rules/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(change)
                        .with(asChief()))
                .andExpect(status().isPreconditionRequired());
        MvcResult changed = mvc.perform(put("/api/posting-rules/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"0\"")
                        .content(change)
                        .with(asChief()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", Matchers.not("\"0\"")))
                .andExpect(jsonPath("$.description").value("Thu tiền, ba dòng"))
                .andExpect(jsonPath("$.lines.length()").value(3))
                .andExpect(jsonPath("$.lines[2].accountField").value("vatAccount"))
                .andReturn();
        mvc.perform(put("/api/posting-rules/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"0\"")
                        .content(change)
                        .with(asChief()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"));

        MvcResult deactivated = mvc.perform(postJson("/api/posting-rules/" + id + "/deactivate", "{}")
                        .header("If-Match", etag(changed))
                        .with(asChief()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"))
                .andReturn();
        mvc.perform(postJson("/api/posting-rules/" + id + "/reactivate", "{}")
                        .header("If-Match", etag(deactivated))
                        .with(asChief()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        mvc.perform(get("/api/posting-rules").param("eventCode", "FIN-RCV").with(asChief()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].eventCode").value("FIN-RCV"));
        mvc.perform(get("/api/posting-rules/" + id)
                        .with(authentication(TestPrincipals.user(
                                TenantFixtures.newTenant(), chief, "accounting.posting-rule:read"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
    }

    @Test
    void anInvalidRuleIsRejectedWithFieldErrors() throws Exception {
        mvc.perform(postJson("/api/posting-rules", rule("FIN-PAY", "2026-01-01", debit("981"), debit("982")))
                        .with(asChief()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-POSTING-RULE-INVALID"))
                .andExpect(jsonPath("$.errors[*].field", Matchers.hasItem("lines")));

        String bad = "{\"side\":\"CREDIT\",\"accountCode\":\"999999\",\"accountField\":\"x\",\"amountField\":\"a\"},"
                + "{\"side\":\"CREDIT\",\"accountCode\":\"999999\",\"amountField\":\"a+b\"},"
                + "{\"side\":\"CREDIT\",\"accountCode\":\"982\",\"amountField\":\"line.amount\"},"
                + "{\"side\":\"CREDIT\",\"accountCode\":\"982\",\"amountField\":\"a\",\"partnerType\":\"CUSTOMER\"}";
        mvc.perform(postJson("/api/posting-rules", rule("FIN-PAY", "2026-01-01", debit("981"), bad))
                        .with(asChief()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-POSTING-RULE-INVALID"))
                .andExpect(jsonPath(
                        "$.errors[*].field",
                        Matchers.hasItems(
                                "lines[1].accountCode",
                                "lines[2].accountCode",
                                "lines[2].amountField",
                                "lines[3].amountField",
                                "lines[4].partnerField")));

        mvc.perform(postJson("/api/posting-rules", rule("fin-pay", "2026-01-01", debit("981"), credit("982")))
                        .with(asChief()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
    }

    @Test
    void writingRulesNeedsPermissionAndMfa() throws Exception {
        String body = rule("FIN-RCV", "2026-02-01", debit("981"), credit("982"));
        mvc.perform(postJson("/api/posting-rules", body)
                        .with(authentication(TestPrincipals.user(tenant, chief, "accounting.posting-rule:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(postJson("/api/posting-rules", body)
                        .with(authentication(TestPrincipals.userWithoutMfa(tenant, chief, CHIEF))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));
    }

    private RequestPostProcessor asChief() {
        return authentication(TestPrincipals.user(tenant, chief, CHIEF));
    }

    private static String rule(String eventCode, String effectiveFrom, String... lines) {
        return "{\"eventCode\":\"" + eventCode + "\",\"effectiveFrom\":\"" + effectiveFrom
                + "\",\"description\":\"Quy tắc thử\",\"lines\":[" + String.join(",", lines) + "]}";
    }

    private static String debit(String account) {
        return "{\"side\":\"DEBIT\",\"accountCode\":\"" + account + "\",\"amountField\":\"total\"}";
    }

    private static String credit(String account) {
        return "{\"side\":\"CREDIT\",\"accountCode\":\"" + account + "\",\"amountField\":\"total\","
                + "\"partnerType\":\"CUSTOMER\",\"partnerField\":\"customerId\"}";
    }

    private static String etag(MvcResult result) {
        return Objects.requireNonNull(result.getResponse().getHeader("ETag"), "ETag");
    }
}
