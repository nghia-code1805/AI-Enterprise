package vn.mep.platform.internal.legalparam;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TestPrincipals;

/**
 * Cổng đọc của tenant ({@code /api/legal-params}) và cổng thêm của bên vận hành ({@code /api/operator/legal-params}) qua HTTP
 * (ADR 0027): giá trị là chuỗi trên dây, người dùng của tenant không thêm được dù mang chuỗi quyền {@code operator.*},
 * lỗi ra {@code ProblemDetail} đúng mã. Mỗi request tự gắn người gọi vì MockMvc xóa {@code SecurityContext}.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class LegalParamApiIT {

    private static final String READ = "/api/legal-params";
    private static final String OPERATOR_URI = "/api/operator/legal-params";

    @Autowired
    MockMvc mvc;

    @Test
    void operatorAddsARowAndTenantUsersSeeItWithTheValueAsAString() throws Exception {
        String key = uniqueKey();

        mvc.perform(postJson(
                                OPERATOR_URI,
                                body(key, "\"value\":\"10.5\",\"unit\":\"PERCENT\",\"effectiveFrom\":\"2026-01-01\""))
                        .with(operator()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id", notNullValue()));

        mvc.perform(get(READ).param("date", "2026-03-15").with(reader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='" + key + "')].value").value(hasItem("10.5")))
                .andExpect(jsonPath("$[?(@.key=='" + key + "')].unit").value(hasItem("PERCENT")))
                .andExpect(jsonPath("$[?(@.key=='pit.deduction.self')].value").value(hasItem("15500000")));
        mvc.perform(get(READ + "/history").param("key", key).with(reader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].actor").value("mep-ops"))
                .andExpect(jsonPath("$[0].sourceDoc").value("Nghị định thử"))
                .andExpect(jsonPath("$[0].effectiveTo").doesNotExist());
    }

    @Test
    void tenantUsersCannotAddEvenWithTheOperatorAuthorityInTheirToken() throws Exception {
        String key = uniqueKey();
        String json = body(key, "\"value\":\"1\",\"unit\":\"PERCENT\",\"effectiveFrom\":\"2026-01-01\"");

        mvc.perform(postJson(OPERATOR_URI, json)
                        .with(authentication(TestPrincipals.user(
                                TENANT_A, USER_A, "operator.legal-param:create", "platform.legal-param:read"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
        mvc.perform(postJson(OPERATOR_URI, json)
                        .with(authentication(
                                new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of())))))
                .andExpect(status().isForbidden());
        mvc.perform(get(READ + "/history").param("key", key).with(reader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void readingNeedsTheReadAuthority() throws Exception {
        RequestPostProcessor withoutRead = authentication(TestPrincipals.user(TENANT_A, USER_A, "platform.role:read"));

        mvc.perform(get(READ).with(withoutRead))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
        mvc.perform(get(READ + "/history").param("key", "pit.deduction.self").with(withoutRead))
                .andExpect(status().isForbidden());
        mvc.perform(get(READ)).andExpect(status().isUnauthorized());
    }

    @Test
    void invalidBodiesAndParametersAreRejectedWithTheirOwnCodes() throws Exception {
        String key = uniqueKey();
        mvc.perform(postJson(
                                OPERATOR_URI,
                                body(
                                        "Sai Khoa",
                                        "\"value\":\"1\",\"unit\":\"PERCENT\",\"effectiveFrom\":\"2026-01-01\""))
                        .with(operator()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value("key"));
        mvc.perform(postJson(
                                OPERATOR_URI,
                                body(key, "\"value\":\"-1\",\"unit\":\"PERCENT\",\"effectiveFrom\":\"2026-01-01\""))
                        .with(operator()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("value"));
        mvc.perform(postJson(
                                OPERATOR_URI,
                                body(key, "\"value\":\"1\",\"unit\":\"USD\",\"effectiveFrom\":\"2026-01-01\""))
                        .with(operator()))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson(
                                OPERATOR_URI,
                                "{\"key\":\"" + key
                                        + "\",\"value\":\"1\",\"unit\":\"PERCENT\",\"effectiveFrom\":\"2026-01-01\",\"tenantId\":\""
                                        + TENANT_A + "\",\"sourceDoc\":\"x\"}")
                        .with(operator()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-MALFORMED-BODY"));

        mvc.perform(postJson(
                                OPERATOR_URI,
                                body(key, "\"value\":\"3\",\"unit\":\"PERCENT\",\"effectiveFrom\":\"2026-01-01\""))
                        .with(operator()))
                .andExpect(status().isCreated());
        mvc.perform(postJson(
                                OPERATOR_URI,
                                body(key, "\"value\":\"3000\",\"unit\":\"VND\",\"effectiveFrom\":\"2026-07-01\""))
                        .with(operator()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-LEGAL-PARAM-UNIT-MISMATCH"));

        mvc.perform(get(READ).param("date", "khong-phai-ngay").with(reader())).andExpect(status().isBadRequest());
        mvc.perform(get(READ + "/history").with(reader())).andExpect(status().isBadRequest());
    }

    private static String body(String key, String fields) {
        return "{\"key\":\"" + key + "\"," + fields + ",\"sourceDoc\":\"Nghị định thử\"}";
    }

    private static RequestPostProcessor operator() {
        return authentication(
                new MepAuthenticationToken(new ServiceClient("mep-ops", Set.of("operator.legal-param:create"))));
    }

    private static RequestPostProcessor reader() {
        return authentication(TestPrincipals.user(TENANT_A, USER_A, "platform.legal-param:read"));
    }

    private static String uniqueKey() {
        return "tst.api" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
