package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TestPrincipals;

/**
 * Đăng nhập hai lớp theo quyền qua HTTP (ADR 0023, mục 3 và 4): người giữ quyền cần MFA mà token chưa thỏa nhận 401 step-up
 * theo RFC 9470, quyền không cần MFA không bị ảnh hưởng, người không giữ quyền vẫn 403 và không biết quyền đó cần MFA.
 * Dùng {@code POST /api/roles} ({@code platform.role:create} cần MFA) và {@code GET /api/roles} ({@code platform.role:read} không cần).
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class MfaStepUpIT {

    private static final String CREATE_BODY = "{\"name\":\"%s\",\"permissions\":[\"sales.order:read\"]}";

    @Autowired
    MockMvc mvc;

    @Test
    void permissionCatalogMarksTheMfaGroupAndLeavesTheRestAlone() {
        var owner = vn.mep.testsupport.MepPostgres.jdbcAs(vn.mep.testsupport.MepPostgres.OWNER);
        var codes = owner.queryForList("select code from plt.permission where requires_mfa", String.class);
        assertThat(codes)
                .contains(
                        "platform.role:create",
                        "platform.user-role:approve",
                        "accounting.period:reopen",
                        "platform.approval-flow:update",
                        "masterdata.supplier-bank-account:update",
                        "masterdata.customer-bank-account:update",
                        "finance.payment:approve")
                .doesNotContain("platform.role:read", "sales.order:approve", "masterdata.customer:read");
    }

    @Test
    void userHoldingAMfaPermissionWithoutMfaGetsAStepUpChallenge() throws Exception {
        MvcResult result = mvc.perform(postJson("/api/roles", CREATE_BODY.formatted(unique()))
                        .with(authentication(
                                TestPrincipals.userWithoutMfa(TENANT_A, UUID.randomUUID(), "platform.role:create"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.acr_values").value("mep-mfa"))
                .andExpect(jsonPath("$.max_age").value(900))
                .andExpect(jsonPath("$.traceId").value(matchesPattern("^[0-9a-f]{32}$")))
                .andReturn();

        String challenge = result.getResponse().getHeader("WWW-Authenticate");
        assertThat(challenge)
                .startsWith("Bearer ")
                .contains("error=\"insufficient_user_authentication\"")
                .contains("acr_values=\"mep-mfa\"")
                .contains("max_age=\"900\"");
        // Mô tả lỗi ASCII ngắn (RFC 6750 mục 3) và không nêu mã quyền nào.
        assertThat(challenge).matches("[\\x20-\\x7e]+").doesNotContain("platform.role");
        assertThat(result.getResponse().getContentAsString()).doesNotContain("platform.role");
    }

    @Test
    void sameUserWithMfaPasses() throws Exception {
        mvc.perform(postJson("/api/roles", CREATE_BODY.formatted(unique()))
                        .with(authentication(TestPrincipals.user(TENANT_A, UUID.randomUUID(), "platform.role:create"))))
                .andExpect(status().isCreated());
    }

    @Test
    void permissionWithoutMfaRequirementIsUnaffectedWhenTheTokenLacksMfa() throws Exception {
        mvc.perform(get("/api/roles")
                        .with(authentication(
                                TestPrincipals.userWithoutMfa(TENANT_A, UUID.randomUUID(), "platform.role:read"))))
                .andExpect(status().isOk());
    }

    @Test
    void userWithoutThePermissionStillGetsPlain403WithoutHints() throws Exception {
        MvcResult result = mvc.perform(postJson("/api/roles", CREATE_BODY.formatted(unique()))
                        .with(authentication(
                                TestPrincipals.userWithoutMfa(TENANT_A, UUID.randomUUID(), "platform.role:read"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"))
                .andExpect(jsonPath("$.acr_values").doesNotExist())
                .andReturn();
        assertThat(result.getResponse().getHeader("WWW-Authenticate")).doesNotContain("acr_values");
    }

    /** Step-up không làm người dùng mất quyền: sau khi token thỏa thì cùng quyền đó dùng được. Cache quyền thật (không gộp MFA) được chứng minh ở {@code KeycloakStepUpIT}, qua converter và resolver thật. */
    @Test
    void permissionCacheNeverMergesTheMfaOutcome() throws Exception {
        UUID user = UUID.randomUUID();
        String[] permissions = {"platform.role:create"};
        mvc.perform(postJson("/api/roles", CREATE_BODY.formatted(unique()))
                        .with(authentication(TestPrincipals.userWithoutMfa(TENANT_A, user, permissions))))
                .andExpect(status().isUnauthorized());
        mvc.perform(postJson("/api/roles", CREATE_BODY.formatted(unique()))
                        .with(authentication(TestPrincipals.user(TENANT_A, user, permissions))))
                .andExpect(status().isCreated());
        mvc.perform(postJson("/api/roles", CREATE_BODY.formatted(unique()))
                        .with(authentication(TestPrincipals.userWithoutMfa(TENANT_A, user, permissions))))
                .andExpect(status().isUnauthorized());
    }

    private static String unique() {
        return "MFA-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
