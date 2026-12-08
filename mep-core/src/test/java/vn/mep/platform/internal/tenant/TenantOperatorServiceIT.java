package vn.mep.platform.internal.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.TestPrincipals;

/**
 * Sổ tenant trên PostgreSQL thật (ADR 0021): đăng ký và đổi trạng thái qua hàm {@code SECURITY DEFINER}, một tenant chỉ thấy
 * dòng của chính nó, nhật ký {@code plt.tenant_event} chỉ thêm dòng, danh sách cho job, và quyền {@code operator.*} chỉ
 * dành cho client dịch vụ. Gọi thẳng service dưới {@code SecurityContext} dựng tay; mọi test dùng chung một database nên mỗi
 * test tự sinh mã tenant riêng.
 */
@MepIntegrationTest
class TenantOperatorServiceIT {

    private static final Set<String> OPERATOR = Set.of("operator.tenant:create", "operator.tenant:update");

    @Autowired
    TenantOperatorService service;

    @Autowired
    TenantDirectory directory;

    @Autowired
    TenantStatusChecker statusChecker;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Test
    void registeredTenantIsActiveUnprovisionedAndVisibleOnlyToItself() {
        UUID tenant = register("Công ty một", null, null);
        UUID other = register("Công ty hai", null, null);

        Row own = asTenant(tenant, () -> row(tenant));
        Row foreign = asTenant(other, () -> row(tenant));

        assertThat(own).isNotNull();
        assertThat(own.status()).isEqualTo("ACTIVE");
        assertThat(own.plan()).isEqualTo("STANDARD");
        assertThat(own.provisioned()).isFalse();
        assertThat(own.version()).isZero();
        assertThat(foreign).as("tenant khác không thấy dòng này (RLS)").isNull();
    }

    @Test
    void duplicateCodeIsRejectedAndLeavesNoSecondEvent() {
        String code = uniqueCode();
        UUID first = asOperator(() -> service.register(code, "Công ty", null, null, null));

        Throwable duplicate = catchThrowable(() -> asOperator(() -> service.register(code, "Khác", null, null, null)));

        assertThat(duplicate)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(TenantErrorCode.TENANT_CODE_TAKEN));
        assertThat(events(first)).containsExactly("REGISTERED");
    }

    @Test
    void adminUserAndNameMustComeTogether() {
        Throwable onlyId = catchThrowable(
                () -> asOperator(() -> service.register(uniqueCode(), "Công ty", null, UUID.randomUUID(), null)));

        assertThat(onlyId)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.VALIDATION));
    }

    @Test
    void suspendAndReactivateChangeStatusBumpVersionAndKeepAnAuditTrail() {
        UUID tenant = register("Công ty", null, null);

        boolean suspended = asOperator(() -> service.suspend(tenant, "Nợ phí"));
        boolean suspendedAgain = asOperator(() -> service.suspend(tenant, "Nợ phí"));
        Row afterSuspend = asTenant(tenant, () -> row(tenant));
        boolean reactivated = asOperator(() -> service.reactivate(tenant));
        Row afterReactivate = asTenant(tenant, () -> row(tenant));

        assertThat(suspended).isTrue();
        assertThat(suspendedAgain)
                .as("đã ở trạng thái đó thì không đổi và không ghi thêm sự kiện")
                .isFalse();
        assertThat(afterSuspend.status()).isEqualTo("SUSPENDED");
        assertThat(afterSuspend.version()).isEqualTo(1);
        assertThat(reactivated).isTrue();
        assertThat(afterReactivate.status()).isEqualTo("ACTIVE");
        assertThat(afterReactivate.version()).isEqualTo(2);
        assertThat(events(tenant)).containsExactly("REGISTERED", "SUSPENDED", "REACTIVATED");
        assertThat(eventActors(tenant)).containsOnly("mep-ops");
    }

    @Test
    void unknownTenantIsNotFound() {
        Throwable thrown = catchThrowable(() -> asOperator(() -> service.suspend(UUID.randomUUID(), "x")));

        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
    }

    @Test
    void onlyAServiceClientWithTheOperatorPermissionMayManageTenants() {
        Throwable tenantAdmin = catchThrowable(() -> as(
                TestPrincipals.user(TENANT_A, USER_A, "operator.tenant:create"),
                () -> service.register(uniqueCode(), "Công ty", null, null, null)));
        Throwable clientWithoutPermission = catchThrowable(() -> as(
                new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of())),
                () -> service.register(uniqueCode(), "Công ty", null, null, null)));
        Throwable createOnly = catchThrowable(() -> as(
                new MepAuthenticationToken(new ServiceClient("mep-ops", Set.of("operator.tenant:create"))),
                () -> service.suspend(TENANT_A, "x")));

        assertThat(tenantAdmin)
                .as("người dùng của tenant, dù có mã quyền trong token, không phải client dịch vụ")
                .isInstanceOf(AccessDeniedException.class);
        assertThat(clientWithoutPermission).isInstanceOf(AccessDeniedException.class);
        assertThat(createOnly).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void tenantEventsCannotBeChangedByTheApplicationRole() {
        UUID tenant = register("Công ty", null, null);
        var app = MepPostgres.jdbcAs(MepPostgres.APP);

        Throwable update =
                catchThrowable(() -> app.update("update plt.tenant_event set actor = 'x' where tenant_id = ?", tenant));
        Throwable deleteTenant = catchThrowable(() -> app.update("delete from plt.tenant where id = ?", tenant));

        assertThat(SqlStates.of(update)).isEqualTo("42501");
        assertThat(SqlStates.of(deleteTenant)).isEqualTo("42501");
    }

    @Test
    void applicationRoleCannotWriteTheTenantRegisterDirectlyOnlyMarkProvisioned() {
        UUID tenant = register("Công ty", null, null);

        Throwable insertTenant = catchThrowable(() -> asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql(
                                "insert into plt.tenant (id, tenant_id, code, name, status, plan_code, version, created_at,"
                                        + " created_by, updated_at, updated_by) values (:id, :id, :code, 'x', 'ACTIVE',"
                                        + " 'STANDARD', 0, now(), :by, now(), :by)")
                        .param("id", tenant)
                        .param("code", uniqueCode())
                        .param("by", USER_A)
                        .update())));
        Throwable reactivateBehindTheLog = catchThrowable(() -> asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("update plt.tenant set status = 'ACTIVE' where id = :id")
                        .param("id", tenant)
                        .update())));
        Throwable forgedEvent = catchThrowable(() -> asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql(
                                "insert into plt.tenant_event (id, tenant_id, event_type, actor, created_at, created_by)"
                                        + " values (:event, :id, 'REACTIVATED', 'mep-ops', now(), :by)")
                        .param("event", UUID.randomUUID())
                        .param("id", tenant)
                        .param("by", USER_A)
                        .update())));
        Integer marked = asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql(
                                "update plt.tenant set provisioned_at = now(), version = version + 1 where id = :id")
                        .param("id", tenant)
                        .update()));

        assertThat(SqlStates.of(insertTenant)).isEqualTo("42501");
        assertThat(SqlStates.of(reactivateBehindTheLog)).isEqualTo("42501");
        assertThat(SqlStates.of(forgedEvent)).isEqualTo("42501");
        assertThat(marked)
                .as("đánh dấu khởi tạo xong là việc duy nhất ứng dụng được ghi")
                .isEqualTo(1);
    }

    @Test
    void oneTenantCannotWriteOrReadTheRegisterRowsOrEventsOfAnother() {
        UUID victim = register("Nạn nhân", null, null);
        UUID attacker = register("Kẻ tấn công", null, null);

        Integer updated = asTenant(
                attacker,
                () -> tx.execute(status -> jdbc.sql("update plt.tenant set provisioned_at = now() where id = :id")
                        .param("id", victim)
                        .update()));
        Long visibleEvents = asTenant(
                attacker,
                () -> tx.execute(status -> jdbc.sql("select count(*) from plt.tenant_event where tenant_id = :id")
                        .param("id", victim)
                        .query(Long.class)
                        .single()));

        assertThat(updated)
                .as("RLS: dòng của tenant khác không thấy nên không sửa được")
                .isZero();
        assertThat(visibleEvents).isZero();
        assertThat(events(victim)).containsExactly("REGISTERED");
    }

    /**
     * Hàm ghi sổ từ chối chạy khi lời gọi nằm trong transaction của một tenant: request của người dùng (mọi đường code
     * {@code @Transactional}) không tạo hay tạm ngưng tenant được dù ứng dụng bị chiếm. Chỉ có tác dụng trong transaction: câu
     * lệnh tự commit ngoài transaction không có {@code app.tenant_id} (đường của {@link TenantOperatorService}, cố ý).
     */
    @Test
    void writeFunctionsRefuseToRunInsideATenantTransaction() {
        UUID tenant = register("Công ty", null, null);

        Throwable register = catchThrowable(() -> asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql(
                                "select plt.register_tenant(:id, :code, 'x', 'STANDARD', null, null, 'a', :event, :by, now())")
                        .param("id", UUID.randomUUID())
                        .param("code", uniqueCode())
                        .param("event", UUID.randomUUID())
                        .param("by", USER_A)
                        .query(UUID.class)
                        .single())));
        Throwable suspend = catchThrowable(() -> asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql(
                                "select plt.set_tenant_status(:id, 'SUSPENDED', 'x', 'a', :event, :by, now())")
                        .param("id", tenant)
                        .param("event", UUID.randomUUID())
                        .param("by", USER_A)
                        .query(Integer.class)
                        .single())));

        assertThat(SqlStates.of(register)).isEqualTo("42501");
        assertThat(SqlStates.of(suspend)).isEqualTo("42501");
        assertThat(asTenant(tenant, () -> row(tenant)).status()).isEqualTo("ACTIVE");
    }

    @Test
    void directoryRejectsBatchSizesTheDatabaseFunctionWouldClamp() {
        assertThat(catchThrowable(() -> directory.activeTenantIds(null, 0)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(catchThrowable(() -> directory.activeTenantIds(null, TenantDirectory.MAX_BATCH + 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void activeDirectoryExcludesSuspendedTenantsAndPagesById() {
        UUID a = register("Một", null, null);
        UUID b = register("Hai", null, null);
        asOperator(() -> service.suspend(b, "Nợ phí"));

        List<UUID> everyone = new ArrayList<>();
        UUID after = null;
        while (true) {
            List<UUID> page = directory.activeTenantIds(after, 2);
            everyone.addAll(page);
            if (page.size() < 2) {
                break;
            }
            after = page.getLast();
        }

        assertThat(everyone).contains(a, TENANT_A).doesNotContain(b).doesNotHaveDuplicates();
        // PostgreSQL xếp uuid theo byte không dấu, khác UUID.compareTo của Java: so theo chuỗi hex chữ thường.
        List<String> asText = everyone.stream().map(UUID::toString).toList();
        assertThat(asText).isSorted();
    }

    @Test
    void statusCheckerFollowsSuspensionAndReactivationOfTheSameInstance() {
        UUID tenant = register("Công ty", null, null);
        assertThat(asTenant(tenant, () -> statusChecker.isActive(tenant))).isTrue();

        asOperator(() -> service.suspend(tenant, "Nợ phí"));
        assertThat(asTenant(tenant, () -> statusChecker.isActive(tenant)))
                .as("lệnh tạm ngưng xóa cache của bản xử lý nó")
                .isFalse();

        asOperator(() -> service.reactivate(tenant));
        assertThat(asTenant(tenant, () -> statusChecker.isActive(tenant))).isTrue();
        assertThat(asTenant(UUID.randomUUID(), () -> statusChecker.isActive(UUID.randomUUID())))
                .as("tenant chưa đăng ký không hoạt động")
                .isFalse();
    }

    // ---------------------------------------------------------------- công cụ

    private record Row(String status, String plan, boolean provisioned, long version) {}

    private @org.jspecify.annotations.Nullable Row row(UUID tenant) {
        return tx.execute(
                status -> jdbc.sql("select status, plan_code, provisioned_at is not null as provisioned, version"
                                + " from plt.tenant where id = :id")
                        .param("id", tenant)
                        .query((rs, n) -> new Row(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getLong(4)))
                        .optional()
                        .orElse(null));
    }

    private List<String> events(UUID tenant) {
        return asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql(
                                "select event_type from plt.tenant_event where tenant_id = :id order by created_at, id")
                        .param("id", tenant)
                        .query(String.class)
                        .list()));
    }

    private List<String> eventActors(UUID tenant) {
        return asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("select actor from plt.tenant_event where tenant_id = :id")
                        .param("id", tenant)
                        .query(String.class)
                        .list()));
    }

    private UUID register(
            String name,
            @org.jspecify.annotations.Nullable UUID adminId,
            @org.jspecify.annotations.Nullable String adminName) {
        return asOperator(() -> service.register(uniqueCode(), name, null, adminId, adminName));
    }

    private <T> T asOperator(Supplier<T> action) {
        return as(new MepAuthenticationToken(new ServiceClient("mep-ops", OPERATOR)), action);
    }

    private static <T> T as(MepAuthenticationToken token, Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(token);
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static String uniqueCode() {
        return "t-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
