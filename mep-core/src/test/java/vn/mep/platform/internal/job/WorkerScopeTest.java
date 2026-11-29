package vn.mep.platform.internal.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.mep.platform.internal.audit.AuditOrigin;
import vn.mep.platform.internal.security.SystemActor;
import vn.mep.platform.internal.web.TraceIds;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.TenantContext;

/**
 * {@link WorkerScope}: danh tính hệ thống, tenant và {@code traceId} của một đoạn việc, và việc trả cả ba về như trước
 * khi xong, kể cả khi ném lỗi và khi lồng nhau. Unit test thuần, không Spring, không database.
 */
class WorkerScopeTest {

    private static final Set<String> PERMISSIONS = Set.of("tst.job:run", "tst.job:read");

    private final WorkerScope scope = new WorkerScope();

    @BeforeEach
    @AfterEach
    void cleanThreadState() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @Test
    void callInTenantSetsTenantUserAuthoritiesNameAndTraceId() {
        Snapshot inside = scope.callInTenant(TENANT_A, "job:x", PERMISSIONS, Snapshot::capture);

        assertThat(inside.tenant()).contains(TENANT_A);
        assertThat(inside.user()).contains(TenantContext.SYSTEM_USER_ID);
        assertThat(inside.authorities()).containsExactlyInAnyOrder("tst.job:run", "tst.job:read");
        assertThat(inside.name()).isEqualTo("system:job:x");
        assertThat(inside.principal()).isEqualTo(new SystemActor("job:x", PERMISSIONS));
        assertThat(inside.currentUser()).isEmpty();
        assertThat(inside.traceId()).matches("[0-9a-f]{32}");
    }

    @Test
    void callGlobalSetsIdentityButNoTenant() {
        Snapshot inside = scope.callGlobal("job:y", Set.of(), Snapshot::capture);

        assertThat(inside.tenant()).isEmpty();
        assertThat(inside.user()).isEmpty();
        assertThat(inside.authorities()).isEmpty();
        assertThat(inside.name()).isEqualTo("system:job:y");
        assertThat(inside.traceId()).matches("[0-9a-f]{32}");
    }

    @Test
    void everythingIsRestoredAfterNormalCompletion() {
        SecurityContext before = SecurityContextHolder.getContext();
        before.setAuthentication(new TestingAuthenticationToken("outer", "x", "outer.permission"));
        MDC.put(TraceIds.MDC_KEY, "outertrace");
        UUID outerUser = UUID.randomUUID();

        String result = TenantContext.callAs(
                TENANT_B, outerUser, () -> scope.callInTenant(TENANT_A, "job:x", PERMISSIONS, () -> "kết quả"));

        assertThat(result).isEqualTo("kết quả");
        assertThat(SecurityContextHolder.getContext()).isSameAs(before);
        assertThat(SecurityContextHolder.getContext().getAuthentication().getName())
                .isEqualTo("outer");
        assertThat(MDC.get(TraceIds.MDC_KEY)).isEqualTo("outertrace");
        assertThat(TenantContext.currentTenantId()).isEmpty();
    }

    @Test
    void everythingIsRestoredEvenWhenActionThrows() {
        SecurityContext before = SecurityContextHolder.getContext();
        before.setAuthentication(new TestingAuthenticationToken("outer", "x", "outer.permission"));
        UUID outerUser = UUID.randomUUID();
        IllegalStateException failure = new IllegalStateException("hỏng giữa chừng");

        Throwable thrown = catchThrowable(() -> TenantContext.runAs(
                TENANT_B,
                outerUser,
                () -> scope.callInTenant(TENANT_A, "job:x", PERMISSIONS, () -> {
                    throw failure;
                })));

        assertThat(thrown).isSameAs(failure);
        assertThat(SecurityContextHolder.getContext()).isSameAs(before);
        assertThat(SecurityContextHolder.getContext().getAuthentication().getName())
                .isEqualTo("outer");
        assertThat(MDC.get(TraceIds.MDC_KEY)).isNull();
        assertThat(TenantContext.currentTenantId()).isEmpty();
    }

    @Test
    void traceIdIsRemovedAfterwardsWhenThereWasNone() {
        assertThat(MDC.get(TraceIds.MDC_KEY)).isNull();

        scope.callGlobal("job:x", Set.of(), () -> {
            assertThat(MDC.get(TraceIds.MDC_KEY)).isNotNull();
            return null;
        });

        assertThat(MDC.get(TraceIds.MDC_KEY)).isNull();
    }

    @Test
    void existingTraceIdIsKeptInsideTheScope() {
        MDC.put(TraceIds.MDC_KEY, "0123456789abcdef0123456789abcdef");

        Snapshot inside = scope.callGlobal("job:x", Set.of(), Snapshot::capture);

        assertThat(inside.traceId()).isEqualTo("0123456789abcdef0123456789abcdef");
        assertThat(MDC.get(TraceIds.MDC_KEY)).isEqualTo("0123456789abcdef0123456789abcdef");
    }

    @Test
    void auditOriginInsideTheScopeIsTheActorNameWithoutAnAddress() {
        assertThat(AuditOrigin.current()).isEmpty();

        Optional<AuditOrigin> inTenant = scope.callInTenant(TENANT_A, "job:x", PERMISSIONS, AuditOrigin::current);
        Optional<AuditOrigin> global = scope.callGlobal("outbox:handler", Set.of(), AuditOrigin::current);

        assertThat(inTenant).contains(new AuditOrigin("job:x", null));
        assertThat(global).contains(new AuditOrigin("outbox:handler", null));
        assertThat(AuditOrigin.current()).isEmpty();
    }

    @Test
    void auditOriginIsRestoredAfterTheScopeEvenWhenItsActionThrowsAndWhenNested() {
        AuditOrigin outer = new AuditOrigin("HTTP GET /api/x", "10.0.0.1");

        List<Optional<AuditOrigin>> seen = AuditOrigin.callWith(outer, () -> {
            List<Optional<AuditOrigin>> origins = new ArrayList<>();
            Throwable thrown = catchThrowable(() -> scope.callGlobal("job:y", Set.of(), () -> {
                origins.add(AuditOrigin.current());
                throw new IllegalStateException("hỏng");
            }));
            assertThat(thrown).isInstanceOf(IllegalStateException.class);
            origins.add(AuditOrigin.current());
            return origins;
        });

        assertThat(seen.get(0)).contains(new AuditOrigin("job:y", null));
        assertThat(seen.get(1)).contains(outer);
        assertThat(AuditOrigin.current()).isEmpty();
    }

    @Test
    void nestedScopesRestoreTheOuterOneEvenAfterInnerFailure() {
        List<Snapshot> seen = new ArrayList<>();

        scope.callInTenant(TENANT_A, "job:outer", Set.of("tst.outer:run"), () -> {
            seen.add(Snapshot.capture());
            Throwable thrown = catchThrowable(() -> scope.callInTenant(TENANT_B, "outbox:inner", Set.of(), () -> {
                seen.add(Snapshot.capture());
                throw new IllegalStateException("inner");
            }));
            assertThat(thrown).isInstanceOf(IllegalStateException.class);
            seen.add(Snapshot.capture());
            return null;
        });

        Snapshot outerBefore = seen.get(0);
        Snapshot inner = seen.get(1);
        Snapshot outerAfter = seen.get(2);
        assertThat(inner.tenant()).contains(TENANT_B);
        assertThat(inner.name()).isEqualTo("system:outbox:inner");
        assertThat(inner.authorities()).isEmpty();
        assertThat(outerAfter).isEqualTo(outerBefore);
        assertThat(outerAfter.tenant()).contains(TENANT_A);
        assertThat(outerAfter.name()).isEqualTo("system:job:outer");
        assertThat(outerAfter.authorities()).containsExactly("tst.outer:run");
        assertThat(outerAfter.traceId()).isEqualTo(inner.traceId());
    }

    @Test
    void callInTenantInsideATransactionIsRejectedBeforeAnythingRuns() {
        AtomicBoolean ran = new AtomicBoolean();

        Throwable thrown = inActiveTransaction(() ->
                catchThrowable(() -> scope.callInTenant(TENANT_A, "job:x", PERMISSIONS, () -> ran.getAndSet(true))));

        assertThat(thrown)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("transaction đang chạy")
                .hasMessageContaining("callInTenant");
        assertThat(ran).isFalse();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(MDC.get(TraceIds.MDC_KEY)).isNull();
        assertThat(TenantContext.currentTenantId()).isEmpty();
    }

    @Test
    void callGlobalInsideATransactionIsRejectedBeforeAnythingRuns() {
        AtomicBoolean ran = new AtomicBoolean();

        Throwable thrown = inActiveTransaction(
                () -> catchThrowable(() -> scope.callGlobal("job:x", PERMISSIONS, () -> ran.getAndSet(true))));

        assertThat(thrown)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("transaction đang chạy")
                .hasMessageContaining("callGlobal");
        assertThat(ran).isFalse();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void scopesAreAcceptedOnceTheTransactionIsOver() {
        inActiveTransaction(() -> null);

        assertThat(scope.callGlobal("job:x", Set.of(), () -> "chạy được")).isEqualTo("chạy được");
        assertThat(scope.callInTenant(TENANT_A, "job:x", Set.of(), () -> "chạy được"))
                .isEqualTo("chạy được");
    }

    @Test
    void callGlobalRunsWithoutTheOuterTenantAndRestoresItAfterwards() {
        UUID outerUser = UUID.randomUUID();

        TenantContext.runAs(TENANT_B, outerUser, () -> {
            Snapshot inside = scope.callGlobal("job:y", Set.of(), Snapshot::capture);

            assertThat(inside.tenant()).isEmpty();
            assertThat(inside.user()).isEmpty();
            assertThat(TenantContext.currentTenantId()).contains(TENANT_B);
            assertThat(TenantContext.currentUserId()).contains(outerUser);
        });
    }

    @Test
    void callGlobalRestoresTheOuterTenantWhenActionThrows() {
        TenantContext.runAs(TENANT_B, UUID.randomUUID(), () -> {
            Throwable thrown = catchThrowable(() -> scope.callGlobal("job:y", Set.of(), () -> {
                throw new IllegalStateException("hỏng");
            }));

            assertThat(thrown).isInstanceOf(IllegalStateException.class);
            assertThat(TenantContext.currentTenantId()).contains(TENANT_B);
        });
    }

    // ---- MDC cho log (M6, ADR 0019): tenantId và actor; worker không có người dùng nên không giả userId ----

    @Test
    void callInTenantPutsTenantIdAndActorInMdcButNoUserId() {
        Map<String, String> inside = scope.callInTenant(TENANT_A, "job:x", PERMISSIONS, WorkerScopeTest::mdc);

        assertThat(inside)
                .containsEntry("tenantId", TENANT_A.toString())
                .containsEntry("actor", "job:x")
                .containsKey("traceId")
                .doesNotContainKey("userId");
        assertThat(inside.get("traceId")).matches("[0-9a-f]{32}");
        assertThat(mdc()).isEmpty();
    }

    @Test
    void callGlobalPutsActorButNoTenantIdOrUserId() {
        Map<String, String> inside = scope.callGlobal("outbox:handler", Set.of(), WorkerScopeTest::mdc);

        assertThat(inside).containsEntry("actor", "outbox:handler").doesNotContainKeys("tenantId", "userId");
        assertThat(MDC.get("actor")).isNull();
    }

    @Test
    void mdcIsRestoredToThePreviousValuesAfterTheScopeEvenWhenActionThrows() {
        MDC.put("tenantId", "truoc-tenant");
        MDC.put("userId", "truoc-user");
        MDC.put("actor", "truoc-actor");

        scope.callInTenant(TENANT_A, "job:x", PERMISSIONS, WorkerScopeTest::mdc);
        assertThat(mdc())
                .containsEntry("tenantId", "truoc-tenant")
                .containsEntry("userId", "truoc-user")
                .containsEntry("actor", "truoc-actor");

        Throwable thrown = catchThrowable(() -> scope.callGlobal("job:y", Set.of(), () -> {
            throw new IllegalStateException("hỏng");
        }));
        assertThat(thrown).isInstanceOf(IllegalStateException.class);
        assertThat(mdc())
                .containsEntry("tenantId", "truoc-tenant")
                .containsEntry("userId", "truoc-user")
                .containsEntry("actor", "truoc-actor");
    }

    @Test
    void nestedScopesShowTheInnerTenantAndActorThenTheOuterOnesAgain() {
        List<Map<String, String>> seen = new ArrayList<>();

        scope.callInTenant(TENANT_A, "job:outer", Set.of(), () -> {
            seen.add(mdc());
            scope.callInTenant(TENANT_B, "outbox:inner", Set.of(), () -> seen.add(mdc()));
            seen.add(mdc());
            scope.callGlobal("job:global", Set.of(), () -> seen.add(mdc()));
            seen.add(mdc());
            return null;
        });

        assertThat(seen.get(0)).containsEntry("tenantId", TENANT_A.toString()).containsEntry("actor", "job:outer");
        assertThat(seen.get(1)).containsEntry("tenantId", TENANT_B.toString()).containsEntry("actor", "outbox:inner");
        assertThat(seen.get(2)).containsEntry("tenantId", TENANT_A.toString()).containsEntry("actor", "job:outer");
        assertThat(seen.get(3)).doesNotContainKey("tenantId").containsEntry("actor", "job:global");
        assertThat(seen.get(4)).containsEntry("tenantId", TENANT_A.toString()).containsEntry("actor", "job:outer");
        assertThat(mdc()).isEmpty();
    }

    @Test
    void aUserIdLeftInMdcIsNotShownAsTheWorkerUser() {
        MDC.put("userId", UUID.randomUUID().toString());

        Map<String, String> inside = scope.callInTenant(TENANT_A, "job:x", PERMISSIONS, WorkerScopeTest::mdc);

        assertThat(inside).doesNotContainKey("userId");
    }

    private static Map<String, String> mdc() {
        Map<String, String> copy = MDC.getCopyOfContextMap();
        return copy == null ? Map.of() : copy;
    }

    /**
     * Chạy {@code action} khi luồng này được đánh dấu "đang trong transaction", giả lập transaction của Spring mà không
     * cần database: {@code TransactionSynchronizationManager.isActualTransactionActive()} là điều mà code kiểm.
     */
    private static <T extends @Nullable Object> T inActiveTransaction(Supplier<T> action) {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            return action.get();
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    /** Ảnh chụp những gì code nghiệp vụ nhìn thấy ở một thời điểm trong phạm vi. */
    private record Snapshot(
            Optional<UUID> tenant,
            Optional<UUID> user,
            List<String> authorities,
            String name,
            Object principal,
            Optional<CurrentUser> currentUser,
            String traceId) {

        static Snapshot capture() {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            return new Snapshot(
                    TenantContext.currentTenantId(),
                    TenantContext.currentUserId(),
                    authentication.getAuthorities().stream()
                            .map(GrantedAuthority::getAuthority)
                            .sorted()
                            .toList(),
                    authentication.getName(),
                    authentication.getPrincipal(),
                    CurrentUser.current(),
                    String.valueOf(MDC.get(TraceIds.MDC_KEY)));
        }
    }
}
