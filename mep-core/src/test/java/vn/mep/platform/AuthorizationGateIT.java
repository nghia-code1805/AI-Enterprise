package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.sample.SampleDocument;
import vn.mep.testsupport.sample.SampleDocumentController;
import vn.mep.testsupport.sample.SampleDocumentRepository;
import vn.mep.testsupport.sample.SampleDocumentService;
import vn.mep.testsupport.security.WithMepUser;

/**
 * Cổng cách ly và phân quyền đầu cuối qua HTTP (ADR 0013, ADR 0004): quyền kiểm ở tầng service chứ không ở controller,
 * tenant của mọi truy cập dữ liệu lấy từ người dùng đã xác thực chứ không từ request, và {@code GET /api/me} trả đúng
 * danh tính. Dùng PostgreSQL thật với RLS nên "không thấy dữ liệu tenant khác" là do database, không do code ứng dụng.
 * <p>
 * Mọi {@code POST} đi qua {@code ApiRequests.postJson} (body JSON kèm {@code Idempotency-Key}, ADR 0014). Mọi IT dùng
 * chung một database và mỗi test tự sinh mã chứng từ riêng, chỉ khẳng định theo mã của mình.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@Import({SampleDocumentService.class, SampleDocumentController.class})
class AuthorizationGateIT {

    private static final String DOCUMENTS = "/api/test/sample-documents";
    private static final String ME = "/api/me";

    @Autowired
    MockMvc mvc;

    @Autowired
    SampleDocumentService service;

    @Autowired
    SampleDocumentRepository repository;

    @Autowired
    TransactionTemplate tx;

    /**
     * Người dùng không có quyền bị chặn ở service: gọi thẳng service (không có web) bị chặn, và qua web là 403. Gọi
     * thẳng đứng trước vì MockMvc xóa security context của luồng test khi request xong; đứng sau thì không còn người
     * dùng và lỗi là "chưa xác thực" chứ không phải "thiếu quyền".
     */
    @Test
    @WithMepUser
    void missingPermissionIsForbiddenAtServiceLayer() throws Exception {
        assertThatThrownBy(() -> TenantContext.runAs(TENANT_A, USER_A, () -> service.create(uniqueCode("N"))))
                .isInstanceOf(AccessDeniedException.class);

        mvc.perform(postJson(DOCUMENTS, "{\"code\":\"" + uniqueCode("N") + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")))
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
    }

    @Test
    @WithMepUser(permissions = "tst.sample:read")
    void tenantASeesOnlyItsOwnDocuments() throws Exception {
        String codeA = uniqueCode("A");
        String codeB = uniqueCode("B");
        asTenant(TENANT_A, () -> repository.save(new SampleDocument(codeA, BigDecimal.ZERO)));
        asTenant(TENANT_B, () -> repository.save(new SampleDocument(codeB, BigDecimal.ZERO)));

        mvc.perform(get(DOCUMENTS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].code", hasItem(codeA)))
                .andExpect(jsonPath("$[*].code", not(hasItem(codeB))))
                .andExpect(jsonPath("$[*].tenantId", everyItem(equalTo(TENANT_A.toString()))));
    }

    /**
     * Client gửi tenant B bằng query và header; chứng từ vẫn thuộc tenant A (tenant của người dùng). Đọc lại qua
     * repository dưới từng tenant, không qua {@code mep_owner}: FORCE RLS áp cả chủ bảng nên đọc vòng bằng owner cũng
     * không thấy dòng nào.
     */
    @Test
    @WithMepUser(permissions = "tst.sample:create")
    void clientSuppliedTenantInQueryOrHeaderIsIgnored() throws Exception {
        String code = uniqueCode("X");

        mvc.perform(postJson(DOCUMENTS, "{\"code\":\"" + code + "\"}")
                        .param("tenantId", TENANT_B.toString())
                        .header("X-Tenant-Id", TENANT_B.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(TENANT_A.toString()));

        assertThat(codesSeenBy(TENANT_A, code)).containsExactly(code);
        assertThat(codesSeenBy(TENANT_B, code)).isEmpty();
    }

    /**
     * {@code tenantId} trong body là field lạ nên bị từ chối 400 {@code MEP-API-MALFORMED-BODY} thay vì bị lặng lẽ bỏ
     * qua (ADR 0014, lệch spec số 2: hệ quả của quy tắc "Jackson từ chối field lạ"; {@code tenantId} ở query và header
     * vẫn chỉ bị bỏ qua), và không chứng từ nào được ghi, dù ở tenant A hay tenant B.
     */
    @Test
    @WithMepUser(permissions = "tst.sample:create")
    void clientSuppliedTenantInBodyIsRejected() throws Exception {
        String code = uniqueCode("Y");
        String body = "{\"code\":\"" + code + "\",\"tenantId\":\"" + TENANT_B + "\"}";

        mvc.perform(postJson(DOCUMENTS, body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-MALFORMED-BODY"))
                .andExpect(jsonPath("$.errors[*].field", hasItem("tenantId")));

        assertThat(codesSeenBy(TENANT_A, code)).isEmpty();
        assertThat(codesSeenBy(TENANT_B, code)).isEmpty();
    }

    @Test
    @WithMepUser(permissions = {"sales.order:read", "sales.order:create"})
    void meReturnsCurrentUser() throws Exception {
        mvc.perform(get(ME))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("USER"))
                .andExpect(jsonPath("$.name").value("sales.a"))
                .andExpect(jsonPath("$.userId").value(USER_A.toString()))
                .andExpect(jsonPath("$.tenantId").value(TENANT_A.toString()))
                .andExpect(jsonPath("$.displayName").value("sales.a"))
                .andExpect(jsonPath("$.permissions", contains("sales.order:create", "sales.order:read")))
                .andExpect(jsonPath("$.grants[*].permission", contains("sales.order:create", "sales.order:read")))
                .andExpect(jsonPath("$.grants[*].orgUnitId", everyItem(equalTo(null))));
    }

    /** Một quyền cấp ở hai phạm vi: {@code permissions} gộp không trùng, {@code grants} giữ từng phạm vi. */
    @Test
    void meMergesGrantsOfDifferentOrgUnitsIntoDistinctPermissions() throws Exception {
        UUID warehouse = UUID.fromString("0193a000-0000-7000-8000-0000000000c1");
        CurrentUser user = new CurrentUser(
                USER_A,
                TENANT_A,
                "stock.a",
                "Thủ kho A",
                Set.of(
                        new PermissionGrant("inventory.stock:read", null),
                        new PermissionGrant("inventory.stock:read", warehouse),
                        new PermissionGrant("inventory.move:create", warehouse)));

        mvc.perform(get(ME).with(authentication(new MepAuthenticationToken(user))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Thủ kho A"))
                .andExpect(jsonPath("$.permissions", contains("inventory.move:create", "inventory.stock:read")))
                .andExpect(jsonPath("$.grants.length()").value(3))
                .andExpect(jsonPath(
                        "$.grants[?(@.orgUnitId == '" + warehouse + "')].permission", hasItem("inventory.move:create")))
                .andExpect(jsonPath("$.grants[?(@.orgUnitId == null)].permission", contains("inventory.stock:read")));
    }

    @Test
    void meReturnsServiceClient() throws Exception {
        MepAuthenticationToken token =
                new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of("integration.callback:write")));

        mvc.perform(get(ME).with(authentication(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("SERVICE"))
                .andExpect(jsonPath("$.name").value("mep-integration"))
                .andExpect(jsonPath("$.tenantId").doesNotExist())
                .andExpect(jsonPath("$.userId").doesNotExist())
                .andExpect(jsonPath("$.displayName").doesNotExist())
                .andExpect(jsonPath("$.permissions", contains("integration.callback:write")))
                .andExpect(jsonPath("$.grants", empty()));
    }

    /** Giao diện biết trước quyền nào sẽ hỏi hai lớp: chỉ các quyền đang giữ có cờ trong danh mục. */
    @Test
    @WithMepUser(permissions = {"platform.role:create", "sales.order:read"})
    void meListsHeldPermissionsThatNeedTwoFactors() throws Exception {
        mvc.perform(get(ME))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mfa.permissions", contains("platform.role:create")))
                .andExpect(jsonPath("$.mfa.acrValues").value("mep-mfa"))
                .andExpect(jsonPath("$.mfa.validUntil").doesNotExist());
    }

    @Test
    void meWithoutTokenIsUnauthorized() throws Exception {
        mvc.perform(get(ME)).andExpect(status().isUnauthorized());
    }

    /** Mã chứng từ của các dòng mà {@code tenantId} nhìn thấy (qua RLS) trong số các dòng mang mã {@code code}. */
    private List<String> codesSeenBy(UUID tenantId, String code) {
        return asTenant(
                tenantId,
                () -> tx.execute(status -> repository.findByCodeStartingWith(code).stream()
                        .map(SampleDocument::getCode)
                        .toList()));
    }

    /** Mã duy nhất trong cả lượt chạy (cột {@code code} dài tối đa 30 ký tự). */
    private static String uniqueCode(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
