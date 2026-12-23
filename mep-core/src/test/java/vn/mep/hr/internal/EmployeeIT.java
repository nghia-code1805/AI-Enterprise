package vn.mep.hr.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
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
import vn.mep.hr.EmployeeInfo;
import vn.mep.hr.HrApi;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Nhân viên tối thiểu (ADR 0054): tạo, chuyển đơn vị, cho nghỉ, mã không trùng, mẫu nhập, {@link HrApi} và cách ly tenant. */
@MepWorkerIntegrationTest
class EmployeeIT {

    private static final String[] HR = {
        "hr.employee:read",
        "hr.employee:create",
        "hr.employee:update",
        "platform.import-batch:read",
        "platform.import-batch:create",
        "platform.import-batch:post"
    };

    @Autowired
    HrApi hr;

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
        }
    }

    @Test
    void anEmployeeKeepsTheCodeButMovesUnitAndLeaves() {
        UUID tenant = TenantFixtures.newTenant();
        UUID unit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID other = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Reply created = create(tenant, "NV-01", unit);
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        assertThat(create(tenant, "nv-01", unit).text("code")).isEqualTo("MEP-HR-EMPLOYEE-CODE-TAKEN");
        assertThat(create(tenant, "NV-02", UUID.randomUUID()).text("code")).isEqualTo("MEP-HR-EMPLOYEE-INVALID");
        assertThat(create(tenant, "NV 02", unit).text("code")).isEqualTo("MEP-API-VALIDATION");

        UUID id = UUID.fromString(created.text("id"));
        Reply left = update(tenant, id, created.etag(), other, "INACTIVE");
        assertThat(left.text("status")).isEqualTo("INACTIVE");
        assertThat(left.text("code")).isEqualTo("NV-01");
        assertThat(update(tenant, id, created.etag(), unit, "ACTIVE").text("code"))
                .isEqualTo("MEP-API-CONFLICT");

        EmployeeInfo info = AsTenantUser.call(tenant, () -> hr.employee(id)).orElseThrow();
        assertThat(info).isEqualTo(new EmployeeInfo(id, "NV-01", "Nguyễn Văn A", other, false));
        assertThat(AsTenantUser.call(tenant, () -> hr.employeeIdByCode("nv-01")))
                .contains(id);
        assertThat(AsTenantUser.call(TenantFixtures.newTenant(), () -> hr.employee(id)))
                .as("tenant khác không thấy")
                .isEmpty();
    }

    @Test
    void theSameCodeAddedTwiceAtOnceIsABusinessError() {
        UUID tenant = TenantFixtures.newTenant();
        UUID unit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        List<Concurrency.Outcome<Reply>> outcomes =
                Concurrency.runTogether(2, Duration.ofSeconds(30), () -> create(tenant, "NV-09", unit));
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()))
                .extracting(reply -> reply.status() == 201 ? "CREATED" : reply.text("code"))
                .containsExactlyInAnyOrder("CREATED", "MEP-HR-EMPLOYEE-CODE-TAKEN");
    }

    @Test
    void employeesAreImportedAndEachActionNeedsItsPermission() {
        UUID tenant = TenantFixtures.newTenant();
        UUID unit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        String unitCode = "DV-" + unit.toString().replace("-", "").substring(0, 20);
        create(tenant, "NV-01", unit);
        Reply bad = upload(
                tenant,
                "code,full_name,org_unit_code\nnv-01,Trần B," + unitCode + "\nNV-03,Lê C,KHONG\nNV-04,Hồ D," + unitCode
                        + "\nNV-04,Hồ E," + unitCode + "\n");
        assertThat(bad.body().path("errorRows").asInt())
                .as(bad.body().toString())
                .isEqualTo(3);
        Reply good = upload(tenant, "code,full_name,org_unit_code\nNV-03,Lê C," + unitCode + "\n");
        assertThat(good.body().path("errorRows").asInt(-1)).isZero();
        Reply committed = call(
                tenant,
                postJson("/api/import-batches/" + good.text("id") + "/commit", "{}")
                        .header("If-Match", Objects.requireNonNull(good.etag())),
                HR);
        assertThat(committed.text("status")).as(committed.body().toString()).isEqualTo("COMMITTED");
        assertThat(call(tenant, get("/api/employees").param("orgUnitId", unit.toString()), HR)
                        .body()
                        .path("totalItems")
                        .asInt())
                .isEqualTo(2);

        assertThat(call(tenant, get("/api/employees"), "hr.employee:create").status())
                .isEqualTo(403);
        assertThat(call(
                                tenant,
                                postJson(
                                        "/api/employees",
                                        "{\"code\":\"NV-07\",\"fullName\":\"X\",\"orgUnitId\":\"" + unit + "\"}"),
                                "hr.employee:read")
                        .status())
                .isEqualTo(403);
        assertThat(AsTenantUser.sqlState("mep_app", tenant, "delete from hr.employee"))
                .as("không xóa cứng")
                .isEqualTo("42501");
    }

    private Reply create(UUID tenant, String code, UUID unit) {
        return call(
                tenant,
                postJson(
                        "/api/employees",
                        "{\"code\":\"" + code + "\",\"fullName\":\"Nguyễn Văn A\",\"orgUnitId\":\"" + unit + "\"}"),
                HR);
    }

    private Reply update(UUID tenant, UUID id, @Nullable String etag, UUID unit, String status) {
        return call(
                tenant,
                put("/api/employees/" + id)
                        .header("If-Match", Objects.requireNonNull(etag))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Nguyễn Văn A\",\"orgUnitId\":\"" + unit + "\",\"status\":\"" + status
                                + "\"}"),
                HR);
    }

    private final UUID user = UUID.randomUUID();

    private Reply upload(UUID tenant, String csv) {
        return call(
                tenant,
                post("/api/import-batches")
                        .param("kind", "EMPLOYEE")
                        .param("fileName", "nhan-vien.csv")
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .content(csv.getBytes(StandardCharsets.UTF_8)),
                HR);
    }

    private Reply call(UUID tenant, MockHttpServletRequestBuilder request, String... permissions) {
        try {
            MockHttpServletResponse response = mvc.perform(
                            request.with(authentication(TestPrincipals.user(tenant, user, permissions))))
                    .andReturn()
                    .getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            return new Reply(
                    response.getStatus(), json.readTree(body.isEmpty() ? "{}" : body), response.getHeader("ETag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
