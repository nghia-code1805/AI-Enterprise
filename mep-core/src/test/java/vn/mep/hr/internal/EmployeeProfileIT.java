package vn.mep.hr.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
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
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Hồ sơ nhân viên (ADR 0056): dữ liệu cá nhân, tài khoản nhận lương, người phụ thuộc. Trọng tâm là không để lộ giá trị: thiếu quyền thì
 * không thấy, nhật ký thay đổi không chép giá trị, role báo cáo không đọc được bảng, tenant khác không thấy dòng.
 */
@MepWorkerIntegrationTest
class EmployeeProfileIT {

    private static final String[] HR = {
        "hr.employee:read",
        "hr.employee:create",
        "hr.employee:update",
        "hr.employee-private:read",
        "hr.employee-private:update",
        "hr.employee-bank-account:read",
        "hr.employee-bank-account:update",
        "hr.dependent:read",
        "hr.dependent:update",
        "platform.import-batch:read",
        "platform.import-batch:create",
        "platform.import-batch:post"
    };

    private final UUID user = UUID.randomUUID();

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Test
    void privateDataIsDeclaredOnceAndNeedsItsOwnPermissions() {
        UUID tenant = TenantFixtures.newTenant();
        String path = "/api/employees/" + employee(tenant, "NV-01") + "/private";
        String body = "{\"birthDate\":\"1990-05-20\",\"idNo\":\"001090000001\",\"taxCode\":\"8123456789\"}";

        assertThat(call(tenant, user, get(path), HR).text("code")).isEqualTo("MEP-API-NOT-FOUND");
        Reply created = call(tenant, user, postJson(path, body), HR);
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        assertThat(call(tenant, user, postJson(path, body), HR).text("code")).isEqualTo("MEP-HR-PRIVATE-DATA-EXISTS");
        assertThat(call(tenant, user, postJson(path, "{\"taxCode\":\"12\"}"), HR)
                        .text("code"))
                .isEqualTo("MEP-API-VALIDATION");

        Reply changed = call(tenant, user, write(path, created, "{\"idNo\":\"001090000002\"}"), HR);
        assertThat(changed.text("idNo")).isEqualTo("001090000002");
        assertThat(changed.body().path("taxCode").isNull())
                .as("sửa là thay cả bộ")
                .isTrue();
        assertThat(call(tenant, user, write(path, created, body), HR).text("code"))
                .isEqualTo("MEP-API-CONFLICT");

        assertThat(call(tenant, user, get(path), "hr.employee:read").status()).isEqualTo(403);
        assertThat(call(tenant, user, write(path, changed, body), "hr.employee-private:read")
                        .status())
                .isEqualTo(403);
        assertThat(send(get(path)
                                .with(authentication(
                                        TestPrincipals.userWithoutMfa(tenant, user, "hr.employee-private:read"))))
                        .status())
                .as("đọc không đòi đăng nhập hai lớp")
                .isEqualTo(200);
        assertThat(send(write(path, changed, body)
                                .with(authentication(
                                        TestPrincipals.userWithoutMfa(tenant, user, "hr.employee-private:update"))))
                        .text("code"))
                .isEqualTo("MEP-PLT-MFA-REQUIRED");
    }

    @Test
    void theAuditLogSaysWhatChangedButNeverTheValues() {
        UUID tenant = TenantFixtures.newTenant();
        UUID employee = employee(tenant, "NV-01");
        String base = "/api/employees/" + employee;
        Reply personal = call(tenant, user, postJson(base + "/private", "{\"idNo\":\"001090000001\"}"), HR);
        call(tenant, user, write(base + "/private", personal, "{\"idNo\":\"001090000002\"}"), HR);
        Reply account = bankAccount(tenant, employee, "0011001234567");
        call(
                tenant,
                user,
                write(base + "/bank-accounts/" + account.text("id"), account, bank("99887766", "ACTIVE")),
                HR);
        dependent(tenant, employee, "8111222333", "2027-01-01", null);

        List<String> changes = auditChanges(tenant);
        assertThat(changes)
                .anySatisfy(c -> assertThat(c)
                        .contains("\"idNo\": {\"new\": \"***\", \"old\": \"***\"}")
                        .doesNotContain("birthDate"))
                .anySatisfy(c -> assertThat(c).contains("\"accountNo\": {\"new\": \"***\", \"old\": \"***\"}"))
                .anySatisfy(
                        c -> assertThat(c).contains("\"taxCode\": {\"new\": \"***\"}", "\"idNo\": {\"new\": null}"));
        assertThat(String.join("\n", changes))
                .doesNotContain(
                        "001090000001", "001090000002", "0011001234567", "99887766", "8111222333", "Vietcombank");
    }

    @Test
    void anEmployeeHasAtMostOneAccountInUse() {
        UUID tenant = TenantFixtures.newTenant();
        UUID employee = employee(tenant, "NV-01");
        String path = "/api/employees/" + employee + "/bank-accounts";
        List<Concurrency.Outcome<Reply>> outcomes = Concurrency.runTogether(
                2, Duration.ofSeconds(30), () -> bankAccount(tenant, employee, "0011001234567"));
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()))
                .extracting(reply -> reply.status() == 201 ? "CREATED" : reply.text("code"))
                .containsExactlyInAnyOrder("CREATED", "MEP-HR-BANK-ACCOUNT-EXISTS");

        JsonNode only = call(tenant, user, get(path), HR).body().get(0);
        String one = path + "/" + only.path("id").asString("");
        Reply seen = call(tenant, user, get(one), HR);
        Reply renamed = call(tenant, user, write(one, seen, bank("0011001234567", "INACTIVE")), HR);
        assertThat(renamed.text("detailsChangedAt"))
                .as("chỉ đổi trạng thái thì mốc đổi tài khoản đứng yên")
                .isEqualTo(seen.text("detailsChangedAt"));
        assertThat(bankAccount(tenant, employee, "5566778899").status()).isEqualTo(201);
        assertThat(call(tenant, user, write(one, renamed, bank("0011001234567", "ACTIVE")), HR)
                        .text("code"))
                .isEqualTo("MEP-HR-BANK-ACCOUNT-EXISTS");

        assertThat(call(tenant, user, get(path), "hr.employee:read", "hr.employee-private:read")
                        .status())
                .isEqualTo(403);
        UUID other = TenantFixtures.newTenant();
        assertThat(call(other, user, get(one), HR).status()).isEqualTo(404);
    }

    @Test
    void aDependentIsDeductedOnlyOncePerMonth() {
        UUID tenant = TenantFixtures.newTenant();
        UUID first = employee(tenant, "NV-01");
        UUID second = employee(tenant, "NV-02");
        Reply child = dependent(tenant, first, "8111222333", "2027-01-01", "2027-06-01");
        assertThat(child.status()).as(child.body().toString()).isEqualTo(201);

        assertThat(dependent(tenant, second, "8111222333", "2027-06-01", null).error())
                .startsWith("MEP-HR-DEPENDENT-INVALID")
                .contains("fromMonth");
        assertThat(dependent(tenant, first, "8111222333", "2026-01-01", null).text("code"))
                .as("khai hai lần cho chính nhân viên đó cũng là giảm trừ hai lần")
                .isEqualTo("MEP-HR-DEPENDENT-INVALID");
        assertThat(dependent(tenant, second, "8111222333", "2027-07-01", null).status())
                .isEqualTo(201);
        assertThat(dependent(tenant, second, "8999888777", "2027-07-15", null).error())
                .contains("fromMonth");

        String path = "/api/employees/" + first + "/dependents/" + child.text("id");
        Reply hidden = call(tenant, user, get(path), "hr.dependent:read");
        assertThat(hidden.text("fullName")).isEqualTo("Nguyễn Văn B");
        assertThat(hidden.body().path("taxCode").isNull())
                .as("thiếu hr.employee-private:read thì không thấy mã số thuế")
                .isTrue();
        // Người không thấy mã số thuế sửa tháng: gửi trống cả hai số thì số đang có được giữ.
        Reply shortened = call(
                tenant,
                user,
                write(
                        path,
                        hidden,
                        "{\"fullName\":\"Nguyễn Văn B\",\"relationship\":\"CHILD\",\"fromMonth\":\"2027-01-01\","
                                + "\"toMonth\":\"2027-03-01\"}"),
                "hr.dependent:read",
                "hr.dependent:update");
        assertThat(shortened.status()).as(shortened.body().toString()).isEqualTo(200);
        assertThat(call(tenant, user, get(path), HR).text("taxCode")).isEqualTo("8111222333");
        Reply gone = call(tenant, user, delete(path).header("If-Match", Objects.requireNonNull(shortened.etag())), HR);
        assertThat(gone.status()).isEqualTo(204);
        assertThat(call(tenant, user, get("/api/employees/" + first + "/dependents"), HR)
                        .body())
                .isEmpty();
    }

    @Test
    void profilesAreImportedWithoutTouchingBlankCells() {
        UUID tenant = TenantFixtures.newTenant();
        UUID employee = employee(tenant, "NV-01");
        call(tenant, user, postJson("/api/employees/" + employee + "/private", "{\"phone\":\"0900000001\"}"), HR);

        String header = "code,hire_date,cost_group,tax_code,bank_name,account_no,account_holder\n";
        assertThat(upload(
                                tenant,
                                user,
                                "EMPLOYEE_PROFILE",
                                header + "NV-01,,,,,,\n",
                                "platform.import-batch:create",
                                "hr.employee:update")
                        .status())
                .as("cần đủ ba quyền ghi")
                .isEqualTo(403);
        Reply bad = upload(
                tenant,
                user,
                "EMPLOYEE_PROFILE",
                header + "KHONG,,,,,,\nNV-01,,LUNG_TUNG,,,,\nNV-01,,,12,,,\nNV-01,,,,Vietcombank,,\n",
                HR);
        assertThat(bad.body().path("errorRows").asInt())
                .as(bad.body().toString())
                .isEqualTo(4);

        Reply good = upload(
                tenant,
                user,
                "EMPLOYEE_PROFILE",
                header + "nv-01,2020-03-01,DIRECT_LABOR,8123456789,Vietcombank,0011001234567,NGUYEN VAN A\n",
                HR);
        assertThat(good.body().path("errorRows").asInt(-1))
                .as(good.body().toString())
                .isZero();
        assertThat(commit(tenant, user, good, HR).text("status")).isEqualTo("COMMITTED");

        Reply profile = call(tenant, user, get("/api/employees/" + employee), HR);
        assertThat(profile.text("hireDate")).isEqualTo("2020-03-01");
        assertThat(profile.text("costGroup")).isEqualTo("DIRECT_LABOR");
        Reply personal = call(tenant, user, get("/api/employees/" + employee + "/private"), HR);
        assertThat(personal.text("taxCode")).isEqualTo("8123456789");
        assertThat(personal.text("phone")).as("ô trống giữ giá trị cũ").isEqualTo("0900000001");
        assertThat(call(tenant, user, get("/api/employees/" + employee + "/bank-accounts"), HR)
                        .body()
                        .get(0)
                        .path("accountNo")
                        .asString(""))
                .isEqualTo("0011001234567");

        String dependents = "employee_code,full_name,relationship,tax_code,from_month\n"
                + "NV-01,Bé Một,CHILD,8111222333,2027-01-01\nNV-01,Bé Hai,CHILD,8111222333,2027-02-01\n";
        assertThat(upload(tenant, user, "DEPENDENT", dependents, HR)
                        .body()
                        .path("errorRows")
                        .asInt())
                .as("cùng một người ở hai dòng của tệp")
                .isEqualTo(1);
    }

    @Test
    void tablesAreIsolatedAndHiddenFromReporting() {
        UUID tenant = TenantFixtures.newTenant();
        UUID other = TenantFixtures.newTenant();
        UUID employee = employee(tenant, "NV-01");
        call(tenant, user, postJson("/api/employees/" + employee + "/private", "{\"phone\":\"0900000001\"}"), HR);
        bankAccount(tenant, employee, "0011001234567");
        dependent(tenant, employee, "8111222333", "2027-01-01", null);
        for (String table : List.of("employee_private", "employee_bank_account", "dependent")) {
            String count = "select count(*) from hr." + table;
            assertThat(AsTenantUser.count("mep_app", tenant, count)).as(table).isEqualTo(1);
            assertThat(AsTenantUser.count("mep_app", other, count)).as(table).isZero();
            assertThat(AsTenantUser.sqlState("mep_readonly", tenant, count))
                    .as("role báo cáo không đọc %s", table)
                    .isEqualTo("42501");
        }
        assertThat(AsTenantUser.sqlState("mep_readonly", tenant, "select count(*) from plt.import_row"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState("mep_app", tenant, "delete from hr.employee_private"))
                .isEqualTo("42501");
    }

    private UUID employee(UUID tenant, String code) {
        UUID unit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Reply created = call(
                tenant,
                user,
                postJson(
                        "/api/employees",
                        "{\"code\":\"" + code + "\",\"fullName\":\"Nguyễn Văn A\",\"orgUnitId\":\"" + unit + "\"}"),
                HR);
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        return UUID.fromString(created.text("id"));
    }

    private Reply bankAccount(UUID tenant, UUID employee, String accountNo) {
        return call(
                tenant,
                user,
                postJson(
                        "/api/employees/" + employee + "/bank-accounts",
                        "{\"bankName\":\"Vietcombank\",\"accountNo\":\"" + accountNo
                                + "\",\"accountHolder\":\"NGUYEN VAN A\"}"),
                HR);
    }

    private static String bank(String accountNo, String status) {
        return "{\"bankName\":\"Vietcombank\",\"accountNo\":\"" + accountNo
                + "\",\"accountHolder\":\"NGUYEN VAN A\",\"status\":\"" + status + "\"}";
    }

    private Reply dependent(UUID tenant, UUID employee, String taxCode, String from, @Nullable String to) {
        return call(
                tenant,
                user,
                postJson(
                        "/api/employees/" + employee + "/dependents",
                        "{\"fullName\":\"Nguyễn Văn B\",\"relationship\":\"CHILD\",\"taxCode\":\"" + taxCode
                                + "\",\"fromMonth\":\"" + from + "\",\"toMonth\":"
                                + (to == null ? "null" : "\"" + to + "\"") + "}"),
                HR);
    }

    private static MockHttpServletRequestBuilder write(String path, Reply seen, String body) {
        return put(path)
                .header("If-Match", Objects.requireNonNull(seen.etag()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    /** Cột {@code changes} của mọi dòng nhật ký nhân sự của tenant. */
    private static List<String> auditChanges(UUID tenant) {
        return MepPostgres.jdbcAs("mep_app").execute((Connection connection) -> {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute("select set_config('app.tenant_id', '" + tenant + "', true)");
                List<String> found = new ArrayList<>();
                try (var rows = statement.executeQuery(
                        "select changes::text from plt.audit_log where entity_type like 'hr.%' order by occurred_at")) {
                    while (rows.next()) {
                        found.add(rows.getString(1));
                    }
                }
                return found;
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        });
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
