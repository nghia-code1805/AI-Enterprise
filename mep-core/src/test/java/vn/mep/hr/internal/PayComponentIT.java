package vn.mep.hr.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.platform.kernel.Ids;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Khoản lương tự khai (ADR 0057) và phụ cấp cố định của hợp đồng: phiên bản khóa khi đưa vào dùng, công thức không gọi vòng, ẩn số tiền, mẫu nhập.
 */
@MepWorkerIntegrationTest
class PayComponentIT {

    private static final String BASE = "/api/pay-components";
    private static final String TAXABLE = "\"taxTreatment\":\"TAXABLE\"";
    private static final String[] STAFF = {
        "hr.pay-component:read",
        "hr.pay-component:create",
        "hr.pay-component:update",
        "hr.employee:read",
        "hr.employee:create",
        "hr.salary:read",
        "hr.contract:read",
        "hr.contract:create",
        "platform.import-batch:read",
        "platform.import-batch:create",
        "platform.import-batch:post"
    };

    private UUID tenant = Ids.newId();
    private final UUID staff = UUID.randomUUID();

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    /** Chạy sau khi context đã migrate: khởi tạo ở trường thì hỏng khi lớp này chạy đầu tiên. */
    @BeforeEach
    void newTenant() {
        tenant = TenantFixtures.newTenant();
    }

    @Test
    void aVersionIsLockedOnceInUseAndChangedByANewOne() {
        String duty = component("DUTY", "EARNING", "CONTRACT");
        assertThat(post(BASE, componentBody("DUTY", "EARNING", "CONTRACT")).text("code"))
                .isEqualTo("MEP-HR-PAY-COMPONENT-CODE-TAKEN");
        assertThat(post(BASE, componentBody("TIME_WAGE", "EARNING", "ALL")).error())
                .startsWith("MEP-HR-PAY-COMPONENT-INVALID");
        assertThat(post(BASE, componentBody("duty2", "EARNING", "ALL")).status())
                .isEqualTo(400);

        Reply draft = version(duty, "2027-01-01", "AMOUNT * PAID_DAYS / STANDARD_DAYS", TAXABLE);
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        Reply active = activate(duty, draft);
        assertThat(active.text("status")).as(active.body().toString()).isEqualTo("ACTIVE");
        assertThat(edit(duty, active, "2027-01-01", "AMOUNT").text("code"))
                .isEqualTo("MEP-HR-PAY-COMPONENT-INVALID-STATE");
        assertThat(edit(duty, draft, "2027-01-01", "AMOUNT").text("code"))
                .as("phiên bản cũ của ETag")
                .isEqualTo("MEP-API-CONFLICT");

        Reply sameDay = version(duty, "2027-01-01", "AMOUNT", TAXABLE);
        assertThat(activate(duty, sameDay).error()).contains("effectiveFrom");
        Reply moved = edit(duty, sameDay, "2027-03-01", "AMOUNT");
        assertThat(activate(duty, moved).text("versionNo")).isEqualTo("2");
        assertThat(call(get(BASE + "/" + duty + "/versions"), STAFF).body()).hasSize(2);

        Reply unused = version(duty, "2027-06-01", "AMOUNT", TAXABLE);
        assertThat(call(ifMatch(delete(versionPath(duty, unused)), unused, ""), STAFF)
                        .status())
                .isEqualTo(204);
    }

    @Test
    void formulasMayOnlyCallWhatIsInForceAndNeverInACircle() {
        String a = component("A", "EARNING", "ALL");
        String b = component("B", "EARNING", "ALL");
        assertThat(version(a, "2027-01-01", "B + 1", TAXABLE).error())
                .as("B chưa có phiên bản đang dùng")
                .contains("formula");
        for (String broken : List.of("AMOUNT", "INCOME_TAX", "1 +", "A", "1/", "T(java.lang.Runtime)")) {
            assertThat(version(a, "2027-01-01", broken, TAXABLE).error()).contains("formula");
        }
        Reply firstB = activate(b, version(b, "2027-01-01", "CONTRACT_WAGE / 100", TAXABLE));
        activate(a, version(a, "2027-01-01", "B * 2", TAXABLE));
        assertThat(version(b, "2027-02-01", "A", TAXABLE).error()).contains("formula");
        assertThat(state(b, firstB, "deactivate").error()).as("A còn gọi B").contains("status");
    }

    @Test
    void theTaxAndAccountRulesAreChecked() {
        String meal = component("MEAL", "EARNING", "CONTRACT");
        assertThat(version(meal, "2027-01-01", "AMOUNT", "\"taxTreatment\":\"EXEMPT_UP_TO\"")
                        .error())
                .contains("exemptAmount");
        assertThat(version(meal, "2027-01-01", "AMOUNT", TAXABLE + ",\"exemptAmount\":\"5\"")
                        .error())
                .contains("exemptAmount");
        String byParam = "\"taxTreatment\":\"EXEMPT_UP_TO\",\"exemptParam\":";
        assertThat(version(meal, "2027-01-01", "AMOUNT", byParam + "\"si.reference_level\"")
                        .error())
                .contains("exemptParam");
        assertThat(version(meal, "2025-01-01", "AMOUNT", byParam + "\"pit.exempt.meal\"")
                        .text("code"))
                .as("tham số chưa có hiệu lực")
                .isEqualTo("MEP-PLT-LEGAL-PARAM-NOT-FOUND");
        assertThat(version(meal, "2027-01-01", "AMOUNT", byParam + "\"pit.exempt.meal\"")
                        .status())
                .isEqualTo(201);

        String fee = component("FEE", "DEDUCTION", "INPUT");
        assertThat(version(fee, "2027-01-01", "AMOUNT", TAXABLE).error())
                .contains("taxTreatment")
                .contains("accountCode");
        assertThat(version(fee, "2027-01-01", "AMOUNT", "\"accountCode\":\"3388\",\"insurable\":true")
                        .error())
                .contains("insurable");
        assertThat(version(fee, "2027-01-01", "AMOUNT", "\"accountCode\":\"3388\"")
                        .status())
                .isEqualTo(201);
    }

    @Test
    void aFormulaCanBeTriedWithoutSaving() {
        String path = BASE + "/formula-check";
        Reply good =
                post(path, "{\"formula\":\"IF(UNPAID_DAYS = 0, AMOUNT, 0) / 3\",\"values\":{\"AMOUNT\":\"500000\"}}");
        assertThat(good.text("result")).as(good.body().toString()).isEqualTo("166667");
        assertThat(post(path, "{\"formula\":\"AMOUNT / 0\"}").text("problem")).isEqualTo("Chia cho 0.");
        assertThat(post(path, "{\"formula\":\"NOPE\"}").text("problem")).contains("NOPE");
        assertThat(post(path, "{\"formula\":\"" + "1".repeat(501) + "\"}").text("problem"))
                .contains("500");
        assertThat(call(get(BASE + "/built-in-names"), STAFF).body().toString())
                .contains("PAID_DAYS")
                .contains("SI_EMPLOYEE");
    }

    @Test
    void readersCannotWriteAndTenantsAreSeparate() {
        String id = component("DUTY", "EARNING", "CONTRACT");
        assertThat(call(postJson(BASE, componentBody("X", "EARNING", "ALL")), "hr.pay-component:read")
                        .status())
                .isEqualTo(403);
        assertThat(call(get(BASE + "/built-in-names"), "hr.employee:read").status())
                .isEqualTo(403);
        UUID other = TenantFixtures.newTenant();
        assertThat(call(other, staff, get(BASE + "/" + id), STAFF).status()).isEqualTo(404);
        for (String table : List.of("pay_component", "pay_component_version", "contract_component")) {
            assertThat(AsTenantUser.count("mep_app", other, "select count(*) from hr." + table))
                    .isZero();
        }
    }

    @Test
    void contractsCarryFixedAllowances() {
        UUID entity = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        String employee = post(
                        "/api/employees",
                        "{\"code\":\"NV-01\",\"fullName\":\"Nguyễn Văn A\",\"orgUnitId\":\"" + entity + "\"}")
                .text("id");
        String duty = component("DUTY", "EARNING", "CONTRACT");
        String bonus = component("BONUS", "EARNING", "INPUT");
        assertThat(contract(entity, employee, allowance(duty, 1_040_000)).error())
                .as("khoản chưa có phiên bản đang dùng")
                .contains("allowances[0].componentId");
        Reply version = activate(duty, version(duty, "2027-01-01", "AMOUNT", TAXABLE));
        activate(bonus, version(bonus, "2027-01-01", "AMOUNT", TAXABLE));
        assertThat(contract(entity, employee, allowance(bonus, 1)).error()).contains("allowances[0].componentId");
        assertThat(contract(entity, employee, allowance(duty, 1) + "," + allowance(duty, 2))
                        .error())
                .contains("allowances[1].componentId");

        Reply created = contract(entity, employee, allowance(duty, 1_040_000));
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        String path = "/api/contracts/" + created.text("id");
        assertThat(call(get(path), "hr.contract:read").body().path("allowances").toString())
                .contains(duty)
                .doesNotContain("1040000");
        assertThat(AsTenantUser.count(
                        "mep_app", tenant, "select count(*) from plt.audit_log where changes::text like '%1040000%'"))
                .isZero();

        String body = contractBody(entity, employee, null);
        Reply kept = call(ifMatch(put(path), created, body), STAFF);
        assertThat(amounts(kept)).as("không nói tới phụ cấp thì giữ nguyên").containsExactly("1040000");
        Reply raised =
                call(ifMatch(put(path), kept, contractBody(entity, employee, allowance(duty, 1_500_000))), STAFF);
        assertThat(amounts(raised)).containsExactly("1500000");
        assertThat(call(ifMatch(put(path), kept, body), STAFF).text("code"))
                .as("đổi mỗi phụ cấp cũng đổi ETag")
                .isEqualTo("MEP-API-CONFLICT");
        assertThat(state(duty, version, "deactivate").error())
                .as("khoản còn trên hợp đồng")
                .contains("status");

        Reply cleared = call(ifMatch(put(path), raised, contractBody(entity, employee, "")), STAFF);
        assertThat(amounts(cleared)).isEmpty();
        Reply again = call(ifMatch(put(path), cleared, contractBody(entity, employee, allowance(duty, 5))), STAFF);
        assertThat(call(ifMatch(delete(path), again, ""), STAFF).status()).isEqualTo(204);
        assertThat(state(duty, version, "deactivate").text("status")).isEqualTo("INACTIVE");
    }

    @Test
    void anAmendmentMustNotDropAllowancesSilently() {
        UUID entity = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        String employee = post(
                        "/api/employees",
                        "{\"code\":\"NV-01\",\"fullName\":\"Nguyễn Văn A\",\"orgUnitId\":\"" + entity + "\"}")
                .text("id");
        String duty = component("DUTY", "EARNING", "CONTRACT");
        activate(duty, version(duty, "2027-01-01", "AMOUNT", TAXABLE));
        Reply created = contract(entity, employee, allowance(duty, 1_040_000));
        Reply waiting = post("/api/contracts/" + created.text("id") + "/submit", "{}");
        Reply approved = call(
                tenant,
                UUID.randomUUID(),
                ifMatch(postJson("/api/contracts/" + created.text("id") + "/approve", "{}"), waiting, "{}"),
                "hr.contract:read",
                "hr.contract:approve",
                "hr.salary:read");
        assertThat(approved.text("status")).as(approved.body().toString()).isEqualTo("APPROVED");

        String amendment = contractBody(entity, employee, null)
                .replace("2027-01-01", "2027-03-01")
                .replace("{\"orgUnitId\"", "{\"baseContractId\":\"" + created.text("id") + "\",\"orgUnitId\"");
        assertThat(post("/api/contracts", amendment).error()).contains("allowances");
        Reply explicit = post("/api/contracts", amendment.replaceFirst("\\{", "{\"allowances\":[],"));
        assertThat(explicit.status()).as(explicit.body().toString()).isEqualTo(201);
    }

    @Test
    void theContractFileCarriesAllowancesToo() {
        UUID entity = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        for (String code : List.of("NV-01", "NV-02")) {
            post(
                    "/api/employees",
                    "{\"code\":\"" + code + "\",\"fullName\":\"Nguyễn Văn A\",\"orgUnitId\":\"" + entity + "\"}");
        }
        for (String code : List.of("DUTY", "MEAL")) {
            String id = component(code, "EARNING", "CONTRACT");
            activate(id, version(id, "2027-01-01", "AMOUNT", TAXABLE));
        }
        String header = "employee_code,contract_type,effective_from,wage_type,wage,tax_method,"
                + "social_insurance,health_insurance,unemployment_insurance,allowances\n";
        String row = ",INDEFINITE,2027-01-01,TIME,10400000,PROGRESSIVE,Y,Y,Y,";
        Reply bad = upload(
                tenant, staff, "CONTRACT", header + "NV-01" + row + "DUTY\n" + "NV-02" + row + "NOPE=5\n", STAFF);
        assertThat(bad.body().path("errorRows").asInt())
                .as(bad.body().toString())
                .isEqualTo(2);
        Reply good = upload(
                tenant,
                staff,
                "CONTRACT",
                header + "NV-01" + row + "duty=1040000; MEAL = 500000\n" + "NV-02" + row + "\n",
                STAFF);
        assertThat(commit(tenant, staff, good, STAFF).text("status"))
                .as(good.body().toString())
                .isEqualTo("COMMITTED");
        assertThat(AsTenantUser.count("mep_app", tenant, "select sum(amount) from hr.contract_component"))
                .isEqualTo(1_540_000);
    }

    private static List<String> amounts(Reply contract) {
        assertThat(contract.status()).as(contract.body().toString()).isEqualTo(200);
        return contract.body()
                .path("allowances")
                .valueStream()
                .map(allowance -> allowance.path("amount").asString(""))
                .toList();
    }

    private static String allowance(String componentId, long amount) {
        return "{\"componentId\":\"" + componentId + "\",\"amount\":\"" + amount + "\"}";
    }

    /** {@code allowances} là các phần tử của danh sách; {@code null} là không gửi trường này. */
    private static String contractBody(UUID entity, String employee, @Nullable String allowances) {
        return "{\"orgUnitId\":\"" + entity + "\",\"docDate\":\"2026-12-28\",\"employeeId\":\"" + employee
                + "\",\"contractType\":\"INDEFINITE\",\"effectiveFrom\":\"2027-01-01\",\"wageType\":\"TIME\","
                + "\"wage\":\"10400000\",\"taxMethod\":\"PROGRESSIVE\",\"socialInsurance\":true,"
                + "\"healthInsurance\":true,\"unemploymentInsurance\":true"
                + (allowances == null ? "" : ",\"allowances\":[" + allowances + "]") + "}";
    }

    private Reply contract(UUID entity, String employee, String allowances) {
        return post("/api/contracts", contractBody(entity, employee, allowances));
    }

    private static String componentBody(String code, String kind, String appliesTo) {
        return "{\"code\":\"" + code + "\",\"name\":\"Khoản " + code + "\",\"kind\":\"" + kind + "\",\"appliesTo\":\""
                + appliesTo + "\",\"printOrder\":10}";
    }

    private String component(String code, String kind, String appliesTo) {
        Reply created = post(BASE, componentBody(code, kind, appliesTo));
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        return created.text("id");
    }

    private static String versionBody(String from, String formula, String rest) {
        return "{\"effectiveFrom\":\"" + from + "\",\"formula\":\"" + formula + "\"," + rest + "}";
    }

    private Reply version(String component, String from, String formula, String rest) {
        return post(BASE + "/" + component + "/versions", versionBody(from, formula, rest));
    }

    private static String versionPath(String component, Reply version) {
        return BASE + "/" + component + "/versions/" + version.text("id");
    }

    private Reply edit(String component, Reply version, String from, String formula) {
        return call(ifMatch(put(versionPath(component, version)), version, versionBody(from, formula, TAXABLE)), STAFF);
    }

    private Reply activate(String component, Reply version) {
        return state(component, version, "activate");
    }

    private Reply state(String component, Reply version, String action) {
        return call(
                postJson(versionPath(component, version) + "/" + action, "{}")
                        .header("If-Match", Objects.requireNonNull(version.etag(), version.body()::toString)),
                STAFF);
    }

    private Reply post(String path, String body) {
        return call(postJson(path, body), STAFF);
    }

    private Reply call(MockHttpServletRequestBuilder request, String... permissions) {
        return call(tenant, staff, request, permissions);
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
                MockMvcRequestBuilders.post("/api/import-batches")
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
