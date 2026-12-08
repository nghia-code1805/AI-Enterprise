package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.setting.TenantSettingKey;
import vn.mep.platform.internal.setting.TenantSettingService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Cài đặt của tenant (ADR 0022) trên PostgreSQL thật: mặc định khi chưa đặt, tạo lần đầu không cần {@code If-Match}, đổi lần
 * sau cần đúng {@code ETag}, giá trị sai bị từ chối, quyền, và mỗi tenant một bộ cài đặt riêng.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class TenantSettingIT {

    private static final TenantSettingKey KEY = TenantSettingKey.SEPARATION_DIRECTOR_EXCEPTION_ENABLED;
    private static final String URI = "/api/tenant-settings/" + KEY.key();
    private static final String[] ADMIN = {"platform.tenant-setting:read", "platform.tenant-setting:update"};

    @Autowired
    TenantSettingService settings;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MockMvc mvc;

    @Test
    void unsetSettingIsOffByDefault() {
        UUID tenant = TenantFixtures.newTenant();

        var entry = as(tenant, () -> settings.get(KEY), ADMIN);

        assertThat(entry.value()).isEqualTo("false");
        assertThat(entry.isDefault()).isTrue();
        assertThat(entry.row()).isEmpty();
        assertThat(inTransaction(tenant, () -> settings.booleanValue(KEY))).isFalse();
    }

    @Test
    void firstWriteNeedsNoVersionAndLaterWritesNeedTheRightOne() {
        UUID tenant = TenantFixtures.newTenant();

        var created = as(tenant, () -> settings.update(KEY, "true", null), ADMIN);
        long version = created.row().orElseThrow().getVersion();
        BusinessException missing =
                thrown(() -> as(tenant, () -> settings.update(KEY, "false", null), ADMIN), BusinessException.class);
        BusinessException stale = thrown(
                () -> as(tenant, () -> settings.update(KEY, "false", version + 5), ADMIN), BusinessException.class);
        var changed = as(tenant, () -> settings.update(KEY, "false", version), ADMIN);

        assertThat(created.value()).isEqualTo("true");
        assertThat(missing.errorCode()).isEqualTo(CommonErrorCode.PRECONDITION_REQUIRED);
        assertThat(stale.errorCode()).isEqualTo(CommonErrorCode.CONFLICT);
        assertThat(changed.value()).isEqualTo("false");
        assertThat(changed.row().orElseThrow().getVersion()).isGreaterThan(version);
        assertThat(inTransaction(tenant, () -> settings.booleanValue(KEY))).isFalse();
    }

    @Test
    void valueThatIsNotABooleanIsRejected() {
        UUID tenant = TenantFixtures.newTenant();

        BusinessException refused =
                thrown(() -> as(tenant, () -> settings.update(KEY, "maybe", null), ADMIN), BusinessException.class);

        assertThat(refused.errorCode()).isEqualTo(CommonErrorCode.VALIDATION);
    }

    @Test
    void eachTenantHasItsOwnSettings() {
        UUID tenantA = TenantFixtures.newTenant();
        UUID tenantB = TenantFixtures.newTenant();

        as(tenantA, () -> settings.update(KEY, "true", null), ADMIN);

        assertThat(inTransaction(tenantA, () -> settings.booleanValue(KEY))).isTrue();
        assertThat(inTransaction(tenantB, () -> settings.booleanValue(KEY))).isFalse();
    }

    @Test
    void readingNeedsReadPermissionAndWritingNeedsUpdatePermission() {
        UUID tenant = TenantFixtures.newTenant();

        Throwable cannotRead =
                catchThrowable(() -> as(tenant, () -> settings.list(), "platform.tenant-setting:update"));
        Throwable cannotWrite = catchThrowable(
                () -> as(tenant, () -> settings.update(KEY, "true", null), "platform.tenant-setting:read"));

        assertThat(cannotRead).isInstanceOf(AccessDeniedException.class);
        assertThat(cannotWrite).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void apiListsGetsAndUpdatesWithETag() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        var admin = TestPrincipals.newUser(tenant, ADMIN);
        String on = "{\"value\":\"true\"}";

        mvc.perform(get("/api/tenant-settings").with(authentication(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(TenantSettingKey.values().length)))
                .andExpect(jsonPath("$[0].isDefault").value(true));
        mvc.perform(get(URI).with(authentication(admin)))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("ETag"));
        mvc.perform(put(URI).with(authentication(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(on))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.value").value("true"))
                .andExpect(jsonPath("$.isDefault").value(false));
        mvc.perform(put(URI).with(authentication(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(on))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(put(URI).with(authentication(admin))
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"false\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""));
        mvc.perform(put(URI).with(authentication(admin))
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(on))
                .andExpect(status().isConflict());
    }

    @Test
    void apiRejectsUnknownKeysAndMissingPermission() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        var admin = TestPrincipals.newUser(tenant, ADMIN);
        var outsider = TestPrincipals.newUser(tenant, "sales.order:read");

        mvc.perform(get("/api/tenant-settings/khong.co").with(authentication(admin)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
        mvc.perform(get(URI).with(authentication(outsider))).andExpect(status().isForbidden());
    }

    // ---- trợ giúp ----

    private <T> T inTransaction(UUID tenant, Supplier<T> action) {
        return TenantContext.callAs(tenant, TenantContext.SYSTEM_USER_ID, () -> tx.execute(status -> action.get()));
    }

    private static <E extends Throwable> E thrown(Runnable action, Class<E> type) {
        Throwable caught = catchThrowable(action::run);
        assertThat(caught).isInstanceOf(type);
        return type.cast(caught);
    }

    private static <T> T as(UUID tenant, Supplier<T> action, String... permissions) {
        UUID user = UUID.randomUUID();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(TestPrincipals.user(tenant, user, permissions));
        SecurityContextHolder.setContext(context);
        try {
            return TenantContext.callAs(tenant, user, action);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
