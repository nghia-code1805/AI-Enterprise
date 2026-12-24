package vn.mep.hr.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Hợp đồng lao động (ADR 0056): vòng đời dừng ở đã duyệt, người lập không tự duyệt, điều khoản theo ngày, phụ lục, một pháp nhân mỗi tháng,
 * ẩn mức lương, trình và duyệt nhiều bản, mẫu nhập.
 */
@MepWorkerIntegrationTest
class ContractIT {

    private static final String[] STAFF = {
        "hr.employee:read",
        "hr.employee:create",
        "hr.employee:update",
        "hr.salary:read",
        "hr.contract:read",
        "hr.contract:create",
        "platform.import-batch:read",
        "platform.import-batch:create",
        "platform.import-batch:post"
    };
    private static final String[] HEAD = {"hr.contract:read", "hr.contract:approve", "hr.salary:read"};

    private final UUID staff = UUID.randomUUID();
    private final UUID head = UUID.randomUUID();

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    private record Company(UUID tenant, UUID entity, UUID employee) {}

    @Test
    void theWriterNeverApprovesAndTermsFollowTheDate() {
        Company c = company();
        Reply contract = create(c, null, "2027-01-01", "10400000");
        assertThat(contract.status()).as(contract.body().toString()).isEqualTo(201);
        assertThat(contract.text("kind")).isEqualTo("NEW");
        Reply waiting = submit(c, contract);
        assertThat(waiting.text("status")).isEqualTo("PENDING_APPROVAL");
        assertThat(approve(c, staff, waiting).status()).as("thiếu quyền duyệt").isEqualTo(403);
        assertThat(call(c.tenant(), staff, approveRequest(waiting), HEAD).text("code"))
                .isEqualTo("MEP-PLT-SELF-APPROVAL");
        Reply approved = approve(c, head, waiting);
        assertThat(approved.text("status")).as(approved.body().toString()).isEqualTo("APPROVED");
        assertThat(approved.text("docNo")).startsWith("HDLD-");
        assertThat(write(c, approved, body(c, null, "2027-01-01", "99000000")).text("code"))
                .as("đã duyệt thì không sửa")
                .isEqualTo("MEP-PLT-DOCUMENT-INVALID-STATE");

        Reply raise = approve(c, head, submit(c, create(c, approved.text("id"), "2027-03-15", "12000000")));
        assertThat(raise.text("kind")).as(raise.body().toString()).isEqualTo("AMENDMENT");
        assertThat(effective(c, "2026-12-31").status()).isEqualTo(404);
        assertThat(effective(c, "2027-03-14").text("wage")).isEqualTo("10400000");
        assertThat(effective(c, "2027-03-15").text("wage")).isEqualTo("12000000");

        assertThat(submit(c, create(c, null, "2027-03-15", "13000000")).error())
                .as("trùng ngày hiệu lực với bản đã duyệt")
                .startsWith("MEP-HR-CONTRACT-INVALID")
                .contains("effectiveFrom");
        assertThat(create(c, raise.text("id"), "2027-05-01", "13000000").error())
                .as("phụ lục phải trỏ hợp đồng gốc, không trỏ phụ lục")
                .contains("baseContractId");
        assertThat(create(c, approved.text("id"), "2027-01-01", "13000000").error())
                .contains("effectiveFrom");
    }

    @Test
    void theWageIsHiddenFromReadersWithoutTheSalaryPermissionAndFromTheAuditLog() {
        Company c = company();
        Reply contract = create(c, null, "2027-01-01", "10400000");
        write(c, contract, body(c, null, "2027-01-01", "11500000"));
        String path = "/api/contracts/" + contract.text("id");
        Reply seen = call(c.tenant(), head, get(path), "hr.contract:read");
        assertThat(seen.text("wageType")).isEqualTo("TIME");
        assertThat(seen.body().has("wage")).isTrue();
        assertThat(seen.body().path("wage").isNull()).isTrue();
        assertThat(call(c.tenant(), head, get("/api/contracts"), "hr.contract:read")
                        .body()
                        .toString())
                .doesNotContain("11500000");
        assertThat(call(c.tenant(), head, get("/api/contracts").param("sort", "wage"), "hr.contract:read")
                        .status())
                .as("không sắp theo lương: thứ tự cũng làm lộ lương")
                .isEqualTo(400);

        String audited = "select count(*) from plt.audit_log where entity_type = 'hr.contract' and changes::text like ";
        assertThat(AsTenantUser.count("mep_app", c.tenant(), audited + "'%\"wage\": {\"new\": \"***\"%'"))
                .isEqualTo(2);
        assertThat(AsTenantUser.count("mep_app", c.tenant(), audited + "'%11500000%'"))
                .isZero();
        assertThat(AsTenantUser.sqlState("mep_readonly", c.tenant(), "select wage from hr.contract"))
                .isEqualTo("42501");
        UUID other = TenantFixtures.newTenant();
        assertThat(AsTenantUser.count("mep_app", other, "select count(*) from hr.contract"))
                .isZero();
        assertThat(call(other, head, get(path), HEAD).status()).isEqualTo(404);
        assertThat(send(postJson("/api/contracts", body(c, null, "2027-01-01", "1"))
                                .with(authentication(
                                        TestPrincipals.userWithoutMfa(c.tenant(), staff, "hr.contract:create"))))
                        .text("code"))
                .isEqualTo("MEP-PLT-MFA-REQUIRED");
    }

    @Test
    void anEmployeeBelongsToOneLegalEntityInAMonth() {
        Company c = company();
        approve(c, head, submit(c, create(c, null, "2027-01-01", "10400000")));
        UUID second = TenantFixtures.ensureOrgUnit(c.tenant(), UUID.randomUUID());
        Company moved = new Company(c.tenant(), second, c.employee());

        assertThat(submit(moved, create(moved, null, "2027-02-15", "10400000")).error())
                .startsWith("MEP-HR-CONTRACT-INVALID")
                .contains("effectiveFrom");
        Reply next = approve(moved, head, submit(moved, create(moved, null, "2027-03-01", "10400000")));
        assertThat(next.text("status")).as(next.body().toString()).isEqualTo("APPROVED");
        assertThat(effective(c, "2027-02-28").text("orgUnitId"))
                .isEqualTo(c.entity().toString());
        assertThat(effective(c, "2027-03-01").text("orgUnitId")).isEqualTo(second.toString());
    }

    @Test
    void aNewContractIsNotSlippedUnderAnApprovedAmendment() {
        Company c = company();
        Reply base = approve(c, head, submit(c, create(c, null, "2027-01-01", "10400000")));
        approve(c, head, submit(c, create(c, base.text("id"), "2027-06-01", "12000000")));

        assertThat(submit(c, create(c, null, "2027-03-01", "11000000")).error())
                .as("phụ lục 01/6 sẽ nối vào hợp đồng mới thay vì hợp đồng gốc của nó")
                .startsWith("MEP-HR-CONTRACT-INVALID")
                .contains("effectiveFrom");
        String ended = body(c, base.text("id"), "2027-03-01", "11000000")
                .replace("INDEFINITE", "FIXED_TERM")
                .replace("\"endDate\":null", "\"endDate\":\"2027-04-30\"");
        assertThat(submit(c, call(c.tenant(), staff, postJson("/api/contracts", ended), STAFF))
                        .error())
                .as("phụ lục chèn giữa mà hết hạn trước phụ lục sau thì để hở một khoảng")
                .contains("effectiveFrom");
        assertThat(approve(c, head, submit(c, create(c, base.text("id"), "2027-03-01", "11000000")))
                        .text("status"))
                .isEqualTo("APPROVED");
        assertThat(approve(c, head, submit(c, create(c, null, "2027-09-01", "13000000")))
                        .text("status"))
                .as("hợp đồng mới sau phụ lục cuối thì được")
                .isEqualTo("APPROVED");
    }

    @Test
    void anExpiredContractIsNotAmendedAndLeavingNeedsADate() {
        Company c = company();
        String fixed = body(c, null, "2027-01-01", "10400000")
                .replace("INDEFINITE", "FIXED_TERM")
                .replace("\"endDate\":null", "\"endDate\":\"2027-06-30\"");
        Reply contract = approve(c, head, submit(c, call(c.tenant(), staff, postJson("/api/contracts", fixed), STAFF)));
        assertThat(effective(c, "2027-06-30").status()).isEqualTo(200);
        assertThat(effective(c, "2027-07-01").status()).isEqualTo(404);
        assertThat(submit(c, create(c, contract.text("id"), "2027-07-02", "11000000"))
                        .error())
                .contains("baseContractId");
        assertThat(approve(c, head, submit(c, create(c, contract.text("id"), "2027-07-01", "11000000")))
                        .text("status"))
                .as("gia hạn nối ngay sau ngày cuối")
                .isEqualTo("APPROVED");

        String employee = "/api/employees/" + c.employee();
        Reply seen = call(c.tenant(), staff, get(employee), STAFF);
        String left = "{\"fullName\":\"Nguyễn Văn A\",\"orgUnitId\":\"" + c.entity() + "\",\"status\":\"INACTIVE\"";
        assertThat(call(c.tenant(), staff, ifMatch(put(employee), seen, left + "}"), STAFF)
                        .error())
                .startsWith("MEP-HR-EMPLOYEE-INVALID")
                .contains("leaveDate");
        assertThat(call(c.tenant(), staff, ifMatch(put(employee), seen, left + ",\"leaveDate\":\"2027-08-15\"}"), STAFF)
                        .status())
                .isEqualTo(200);
        assertThat(effective(c, "2027-08-15").status()).isEqualTo(200);
        assertThat(effective(c, "2027-08-16").status()).as("đã nghỉ việc").isEqualTo(404);
        assertThat(submit(c, create(c, null, "2027-09-01", "11000000")).error()).contains("employeeId");
    }

    @Test
    void importedContractsAreSubmittedAndApprovedTogetherOrNotAtAll() {
        Company c = company();
        UUID tenant = c.tenant();
        employee(tenant, c.entity(), "NV-02");
        String header = "employee_code,contract_type,effective_from,end_date,wage_type,wage,tax_method,"
                + "social_insurance,health_insurance,unemployment_insurance\n";
        Reply bad = upload(
                tenant,
                staff,
                "CONTRACT",
                header + "NV-01,INDEFINITE,2027-01-01,,TIME,0,PROGRESSIVE,Y,Y,Y\n"
                        + "NV-01,INDEFINITE,2027-01-01,,TIME,6000000,FLAT,N,N,N\n"
                        + "NV-02,FIXED_TERM,2027-01-01,,TIME,6000000,PROGRESSIVE,Y,Y,C\n"
                        + "NV-09,INDEFINITE,2027-01-01,,TIME,6000000,PROGRESSIVE,Y,Y,Y\n",
                STAFF);
        assertThat(bad.body().path("errorRows").asInt())
                .as(bad.body().toString())
                .isEqualTo(4);
        Reply good = upload(
                tenant,
                staff,
                "CONTRACT",
                header + "NV-01,INDEFINITE,2027-01-01,,TIME,10400000,PROGRESSIVE,Y,Y,Y\n"
                        + "nv-02,FIXED_TERM,2027-01-01,2027-02-28,TIME,6000000,FLAT,N,N,N\n",
                STAFF);
        assertThat(good.body().path("errorRows").asInt(-1))
                .as(good.body().toString())
                .isZero();
        assertThat(commit(tenant, staff, good, STAFF).text("status")).isEqualTo("COMMITTED");

        JsonNode drafts = call(tenant, staff, get("/api/contracts").param("status", "DRAFT"), STAFF)
                .body()
                .path("items");
        assertThat(drafts).hasSize(2);
        Reply submitted = call(
                tenant, staff, postJson("/api/contracts/submit-batch", batch(drafts.get(0), drafts.get(1))), STAFF);
        assertThat(submitted.status()).as(submitted.body().toString()).isEqualTo(200);
        JsonNode one = submitted.body().get(0);
        JsonNode two = submitted.body().get(1);

        assertThat(call(tenant, staff, postJson("/api/contracts/approve-batch", batch(one, two)), HEAD)
                        .text("code"))
                .as("người nhập tệp không tự duyệt")
                .isEqualTo("MEP-PLT-SELF-APPROVAL");
        String stale =
                batch(one, two).replace("\"version\":" + two.path("version").asInt() + "}]", "\"version\":99}]");
        assertThat(call(tenant, head, postJson("/api/contracts/approve-batch", stale), HEAD)
                        .text("code"))
                .isEqualTo("MEP-API-CONFLICT");
        assertThat(call(tenant, head, postJson("/api/contracts/approve-batch", batch(one, one)), HEAD)
                        .text("code"))
                .isEqualTo("MEP-API-VALIDATION");
        assertThat(count(tenant, "APPROVED"))
                .as("một bản hỏng thì không bản nào được duyệt")
                .isZero();

        Reply approved = call(tenant, head, postJson("/api/contracts/approve-batch", batch(one, two)), HEAD);
        assertThat(approved.status()).as(approved.body().toString()).isEqualTo(200);
        assertThat(count(tenant, "APPROVED")).isEqualTo(2);
    }

    @Test
    void theSameDayIsApprovedOnlyOnceWhenTwoPeopleApproveAtOnce() {
        Company c = company();
        Reply first = submit(c, create(c, null, "2027-01-01", "10400000"));
        Reply second = submit(c, create(c, null, "2027-01-01", "11000000"));
        Iterator<Reply> both = List.of(first, second).iterator();
        List<Concurrency.Outcome<Reply>> outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
            Reply mine;
            synchronized (both) {
                mine = both.next();
            }
            return approve(c, head, mine);
        });
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()))
                .extracting(reply -> reply.status() == 200 ? "APPROVED" : reply.text("code"))
                .containsExactlyInAnyOrder("APPROVED", "MEP-HR-CONTRACT-INVALID");
    }

    private static long count(UUID tenant, String status) {
        return AsTenantUser.count(
                "mep_app", tenant, "select count(*) from hr.contract where status = '" + status + "'");
    }

    private Company company() {
        UUID tenant = TenantFixtures.newTenant();
        UUID entity = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        return new Company(tenant, entity, employee(tenant, entity, "NV-01"));
    }

    private UUID employee(UUID tenant, UUID unit, String code) {
        Reply created = call(
                tenant,
                staff,
                postJson(
                        "/api/employees",
                        "{\"code\":\"" + code + "\",\"fullName\":\"Nguyễn Văn A\",\"orgUnitId\":\"" + unit + "\"}"),
                STAFF);
        return UUID.fromString(created.text("id"));
    }

    private static String batch(JsonNode one, JsonNode two) {
        return "{\"items\":[" + item(one) + "," + item(two) + "]}";
    }

    private static String item(JsonNode contract) {
        return "{\"id\":\"" + contract.path("id").asString("") + "\",\"version\":"
                + contract.path("version").asInt() + "}";
    }

    private static String body(Company c, @Nullable String base, String from, String wage) {
        return "{\"orgUnitId\":\"" + c.entity() + "\",\"docDate\":\"2026-12-28\",\"employeeId\":\"" + c.employee()
                + "\",\"baseContractId\":" + (base == null ? "null" : "\"" + base + "\"")
                + ",\"contractType\":\"INDEFINITE\",\"effectiveFrom\":\"" + from
                + "\",\"endDate\":null,\"wageType\":\"TIME\",\"wage\":\"" + wage
                + "\",\"taxMethod\":\"PROGRESSIVE\",\"socialInsurance\":true,\"healthInsurance\":true,"
                + "\"unemploymentInsurance\":true}";
    }

    private Reply create(Company c, @Nullable String base, String from, String wage) {
        return call(c.tenant(), staff, postJson("/api/contracts", body(c, base, from, wage)), STAFF);
    }

    private Reply write(Company c, Reply seen, String body) {
        return call(c.tenant(), staff, ifMatch(put("/api/contracts/" + seen.text("id")), seen, body), STAFF);
    }

    private Reply submit(Company c, Reply contract) {
        assertThat(contract.status()).as(contract.body().toString()).isEqualTo(201);
        return call(c.tenant(), staff, postJson("/api/contracts/" + contract.text("id") + "/submit", "{}"), STAFF);
    }

    private Reply approve(Company c, UUID user, Reply contract) {
        return call(c.tenant(), user, approveRequest(contract), user.equals(staff) ? STAFF : HEAD);
    }

    private static MockHttpServletRequestBuilder approveRequest(Reply contract) {
        return postJson("/api/contracts/" + contract.text("id") + "/approve", "{}")
                .header("If-Match", Objects.requireNonNull(contract.etag(), contract.body()::toString));
    }

    private Reply effective(Company c, String date) {
        return call(
                c.tenant(),
                head,
                get("/api/contracts/effective")
                        .param("employeeId", c.employee().toString())
                        .param("date", date),
                HEAD);
    }

    private static MockHttpServletRequestBuilder ifMatch(
            MockHttpServletRequestBuilder request, Reply seen, String body) {
        return request.header("If-Match", Objects.requireNonNull(seen.etag()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
        }

        String error() {
            return text("code") + " " + body.path("errors");
        }
    }

    private Reply upload(UUID tenant, UUID user, String kind, String csv, String... permissions) {
        return call(
                tenant,
                user,
                post("/api/import-batches")
                        .param("kind", kind)
                        .param("fileName", kind.toLowerCase(Locale.ROOT) + ".csv")
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .content(csv.getBytes(StandardCharsets.UTF_8)),
                permissions);
    }

    private Reply commit(UUID tenant, UUID user, Reply batch, String... permissions) {
        return call(
                tenant,
                user,
                postJson("/api/import-batches/" + batch.text("id") + "/commit", "{}")
                        .header("If-Match", Objects.requireNonNull(batch.etag())),
                permissions);
    }

    private Reply call(UUID tenant, UUID user, MockHttpServletRequestBuilder request, String... permissions) {
        return send(request.with(authentication(TestPrincipals.user(tenant, user, permissions))));
    }

    private Reply send(MockHttpServletRequestBuilder request) {
        try {
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            return new Reply(
                    response.getStatus(), json.readTree(body.isEmpty() ? "{}" : body), response.getHeader("ETag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
