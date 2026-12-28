package vn.mep.platform.internal.iam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.TenantFixtures.USER_B;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.iam.AccessService.DutyException;
import vn.mep.platform.internal.iam.AccessService.RoleDetail;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Quản lý vai trò, người dùng và giao vai trò trên PostgreSQL thật (ADR 0020): tập quyền của vai trò, ETag theo
 * {@code version} kể cả khi chỉ đổi quyền, khóa chéo tenant, nhật ký thay đổi, và cảnh báo cặp tách nhiệm với ngoại lệ do người
 * có quyền xác nhận. Gọi thẳng service dưới {@code SecurityContext} và {@code TenantContext} dựng tay; mọi test dùng chung
 * một database nên mỗi test tự sinh tên vai trò và id riêng.
 */
@MepIntegrationTest
class AccessServiceIT {

    /** Quyền của quản trị doanh nghiệp (không có quyền xác nhận ngoại lệ). */
    private static final String[] ADMIN = {
        "platform.role:read",
        "platform.role:create",
        "platform.role:update",
        "platform.role:cancel",
        "platform.user:read",
        "platform.user:create",
        "platform.user:update",
        "platform.user-role:read",
        "platform.user-role:create",
        "platform.user-role:cancel"
    };

    /** Quyền của người xác nhận ngoại lệ (Giám đốc): chỉ xác nhận, không có quyền tạo giao vai trò. */
    private static final String[] DIRECTOR = {"platform.user-role:approve", "platform.user-role:read"};

    @Autowired
    AccessService service;

    @Autowired
    DefaultRoleProvisioner provisioner;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    /** Mã quyền của chức năng chưa làm, thêm vào danh mục để thử cơ chế tách nhiệm (chạy lại không lỗi). */
    @BeforeEach
    void catalogOfFutureFeatures() {
        var owner = MepPostgres.jdbcAs(MepPostgres.OWNER);
        for (String[] row : new String[][] {
            {"hr.payroll:create", "hr", "payroll", "create"},
            {"hr.payroll:update", "hr", "payroll", "update"},
            {"hr.payroll:approve", "hr", "payroll", "approve"},
            {"finance.payment:approve", "finance", "payment", "approve"}
        }) {
            owner.update(
                    "insert into plt.permission (id, code, module, feature, action, sensitive, description)"
                            + " values (gen_random_uuid(), ?, ?, ?, ?, false, 'Quyền thử của test')"
                            + " on conflict (code) do nothing",
                    row[0],
                    row[1],
                    row[2],
                    row[3]);
        }
    }

    // ---------------------------------------------------------------- vai trò

    @Test
    void roleIsCreatedWithItsPermissionsAndReadBackSorted() {
        String name = uniqueName();

        RoleDetail created = asAdmin(() -> service.createRole(
                name, "Mô tả", Set.of("sales.order:read", "sales.quote:create", "sales.order:approve")));
        RoleDetail read = asAdmin(() -> service.getRole(created.role().requireId()));

        assertThat(read.role().getName()).isEqualTo(name);
        assertThat(read.permissionCodes())
                .containsExactly("sales.order:approve", "sales.order:read", "sales.quote:create");
        assertThat(created.role().getVersion()).isZero();
    }

    @Test
    void unknownPermissionAndDuplicateNameAreRejected() {
        String name = uniqueName();
        asAdmin(() -> service.createRole(name, null, Set.of()));

        Throwable unknown = catchThrowable(
                () -> asAdmin(() -> service.createRole(uniqueName(), null, Set.of("nope.nothing:read"))));
        Throwable duplicate = catchThrowable(() -> asAdmin(() -> service.createRole(name, null, Set.of())));

        assertThat(unknown).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(AccessErrorCode.UNKNOWN_PERMISSION);
            assertThat(e.violations()).extracting(v -> v.message()).anyMatch(m -> m.contains("nope.nothing:read"));
        });
        assertThat(duplicate)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccessErrorCode.ROLE_NAME_TAKEN));
    }

    @Test
    void changingOnlyThePermissionsStillBumpsTheVersion() {
        RoleDetail created = asAdmin(() -> service.createRole(uniqueName(), null, Set.of("sales.order:read")));
        UUID id = created.role().requireId();
        long version = created.role().getVersion();

        RoleDetail updated = asAdmin(() -> service.updateRole(
                id, version, created.role().getName(), null, Set.of("sales.order:read", "sales.order:approve"), null));
        Throwable stale = catchThrowable(() ->
                asAdmin(() -> service.updateRole(id, version, created.role().getName(), null, Set.of(), null)));

        assertThat(updated.role().getVersion()).isEqualTo(version + 1);
        assertThat(updated.permissionCodes()).containsExactly("sales.order:approve", "sales.order:read");
        assertThat(stale)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.CONFLICT));
        assertThat(asAdmin(() -> service.getRole(id)).permissionCodes()).hasSize(2);
    }

    @Test
    void roleInUseCannotBeDeletedButUnusedRoleCan() {
        UUID user = registerUser();
        RoleDetail used = asAdmin(() -> service.createRole(uniqueName(), null, Set.of("sales.order:read")));
        RoleDetail unused = asAdmin(() -> service.createRole(uniqueName(), null, Set.of("sales.order:read")));
        asAdmin(() -> service.assignRole(user, used.role().requireId(), null, null));

        Throwable inUse = catchThrowable(() -> asAdmin(() -> {
            service.deleteRole(used.role().requireId(), used.role().getVersion());
            return null;
        }));
        asAdmin(() -> {
            service.deleteRole(unused.role().requireId(), unused.role().getVersion());
            return null;
        });
        Throwable gone =
                catchThrowable(() -> asAdmin(() -> service.getRole(unused.role().requireId())));

        assertThat(inUse)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(AccessErrorCode.ROLE_IN_USE));
        assertThat(gone)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
    }

    @Test
    void anotherTenantNeitherSeesNorReadsTheRole() {
        RoleDetail created = asAdmin(() -> service.createRole(uniqueName(), null, Set.of()));
        MepAuthenticationToken adminB = TestPrincipals.user(TENANT_B, USER_B, ADMIN);

        Throwable notFound = catchThrowable(() -> as(
                adminB, TENANT_B, USER_B, () -> service.getRole(created.role().requireId())));
        List<String> namesSeenByB = as(adminB, TENANT_B, USER_B, () -> service.pageRoles(null, PageRequest.of(0, 200)))
                .map(row -> row.role().getName())
                .toList();

        assertThat(notFound)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
        assertThat(namesSeenByB).doesNotContain(created.role().getName());
    }

    @Test
    void missingPermissionIsForbidden() {
        MepAuthenticationToken nobody = TestPrincipals.user(TENANT_A, USER_A, "sales.order:read");

        Throwable thrown = catchThrowable(
                () -> as(nobody, TENANT_A, USER_A, () -> service.createRole(uniqueName(), null, Set.of())));

        assertThat(thrown).isInstanceOf(AccessDeniedException.class);
    }

    // ---------------------------------------------------------------- người dùng

    @Test
    void userIsRegisteredOnceAndCannotDisableItself() {
        UUID subject = UUID.randomUUID();
        AppUser user = asAdmin(() -> service.registerUser(subject, "Nguyễn Văn A"));

        Throwable twice = catchThrowable(() -> asAdmin(() -> service.registerUser(subject, "Khác")));
        AppUser disabled =
                asAdmin(() -> service.updateUser(subject, user.getVersion(), "Nguyễn Văn A", AppUserStatus.DISABLED));
        Throwable self = catchThrowable(() -> as(
                TestPrincipals.user(TENANT_A, subject, ADMIN),
                TENANT_A,
                subject,
                () -> service.updateUser(subject, disabled.getVersion(), "Nguyễn Văn A", AppUserStatus.DISABLED)));

        assertThat(user.requireId())
                .as("id hồ sơ giữ nguyên là sub của tài khoản")
                .isEqualTo(subject);
        assertThat(twice)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccessErrorCode.USER_ALREADY_REGISTERED));
        assertThat(disabled.getStatus()).isEqualTo(AppUserStatus.DISABLED);
        assertThat(self)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccessErrorCode.SELF_DISABLE));
    }

    // ---------------------------------------------------------------- giao vai trò

    @Test
    void scopeMustBeAnActiveOrgUnitOfTheTenant() {
        UUID user = registerUser();
        UUID role = asAdmin(() -> service.createRole(uniqueName(), null, Set.of("sales.order:read")))
                .role()
                .requireId();
        UUID ofAnotherTenant = TenantFixtures.ensureOrgUnit(TENANT_B, UUID.randomUUID());

        for (UUID unit : List.of(UUID.randomUUID(), ofAnotherTenant)) {
            assertThat(catchThrowable(() -> asAdmin(() -> service.assignRole(user, role, unit, null))))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(AccessErrorCode.ORG_UNIT_NOT_FOUND));
        }
        assertThat(asAdmin(() -> service.listAssignments(user))).isEmpty();
    }

    @Test
    void scopeOfAnInactiveOrgUnitIsRefused() {
        UUID user = registerUser();
        UUID role = asAdmin(() -> service.createRole(uniqueName(), null, Set.of("sales.order:read")))
                .role()
                .requireId();
        UUID unit = TenantFixtures.ensureOrgUnit(TENANT_A, UUID.randomUUID());
        MepPostgres.jdbcAs(MepPostgres.OWNER).execute((java.sql.Connection c) -> {
            c.setAutoCommit(false);
            try (var set = c.prepareStatement("select set_config('app.tenant_id', ?, true)");
                    var upd = c.prepareStatement("update md.org_unit set status = 'INACTIVE' where id = ?")) {
                set.setString(1, TENANT_A.toString());
                set.execute();
                upd.setObject(1, unit);
                upd.executeUpdate();
                c.commit();
            }
            return null;
        });

        assertThat(catchThrowable(() -> asAdmin(() -> service.assignRole(user, role, unit, null))))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccessErrorCode.ORG_UNIT_NOT_FOUND));
    }

    @Test
    void assignmentIsScopedAndCannotBeRepeatedInTheSameScope() {
        UUID user = registerUser();
        UUID unit = TenantFixtures.ensureOrgUnit(TENANT_A, UUID.randomUUID());
        UUID role = asAdmin(() -> service.createRole(uniqueName(), null, Set.of("sales.order:read")))
                .role()
                .requireId();

        UserRole whole = asAdmin(() -> service.assignRole(user, role, null, null));
        UserRole scoped = asAdmin(() -> service.assignRole(user, role, unit, null));
        Throwable repeat = catchThrowable(() -> asAdmin(() -> service.assignRole(user, role, unit, null)));
        List<AccessService.Assignment> listed = asAdmin(() -> service.listAssignments(user));

        assertThat(whole.getOrgUnitId()).isNull();
        assertThat(scoped.getOrgUnitId()).isEqualTo(unit);
        assertThat(repeat)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccessErrorCode.ROLE_ALREADY_ASSIGNED));
        assertThat(listed).hasSize(2);

        asAdmin(() -> {
            service.revokeAssignment(scoped.requireId());
            return null;
        });
        assertThat(asAdmin(() -> service.listAssignments(user))).hasSize(1);
    }

    @Test
    void changesLeaveOneAuditLogRowEach() {
        UUID user = registerUser();
        RoleDetail role = asAdmin(() -> service.createRole(uniqueName(), null, Set.of("sales.order:read")));
        UserRole assigned = asAdmin(() -> service.assignRole(user, role.role().requireId(), null, null));

        assertThat(auditRows("plt.app_user", user)).isEqualTo(1);
        assertThat(auditRows("plt.role", role.role().requireId())).isEqualTo(1);
        assertThat(auditRows("plt.user_role", assigned.requireId())).isEqualTo(1);
    }

    // ---------------------------------------------------------------- tách nhiệm

    @Test
    void conflictingAssignmentIsRejectedUntilADirectorConfirmsAnException() {
        UUID user = registerUser();
        UUID prepare = roleOf("hr.payroll:create");
        UUID approve = roleOf("hr.payroll:approve");
        asAdmin(() -> service.assignRole(user, prepare, null, null));

        Throwable conflict = catchThrowable(() -> asAdmin(() -> service.assignRole(user, approve, null, null)));
        Throwable notDirector = catchThrowable(
                () -> asAdmin(() -> service.assignRole(user, approve, null, new DutyException("cần gấp"))));
        Throwable noReason =
                catchThrowable(() -> asDirector(() -> service.assignRole(user, approve, null, new DutyException(" "))));
        assertThat(asAdmin(() -> service.listAssignments(user)))
                .as("chưa có gì được ghi")
                .hasSize(1);

        UserRole excepted = asDirector(
                () -> service.assignRole(user, approve, null, new DutyException("Công ty nhỏ, chỉ có một kế toán")));

        assertThat(conflict).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(AccessErrorCode.DUTY_CONFLICT);
            assertThat(e.violations()).extracting(v -> v.field()).containsExactly("SOD-PAYROLL");
        });
        assertThat(notDirector)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccessErrorCode.DUTY_EXCEPTION_FORBIDDEN));
        assertThat(noReason)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccessErrorCode.DUTY_EXCEPTION_FORBIDDEN));
        assertThat(excepted.requireId()).isNotNull();
        assertThat(exceptionRows(user, "SOD-PAYROLL")).isEqualTo(1);
        assertThat(asAdmin(() -> service.listAssignments(user))).hasSize(2);
    }

    @Test
    void exceptionStopsCountingOnceTheAssignmentThatCausedItIsRevoked() {
        UUID user = registerUser();
        UUID prepare = roleOf("hr.payroll:create");
        UUID approve = roleOf("hr.payroll:approve");
        asAdmin(() -> service.assignRole(user, prepare, null, null));
        UserRole excepted = asDirector(() -> service.assignRole(user, approve, null, new DutyException("tạm thời")));

        asAdmin(() -> {
            service.revokeAssignment(excepted.requireId());
            return null;
        });
        Throwable again = catchThrowable(() -> asAdmin(() -> service.assignRole(user, approve, null, null)));

        assertThat(again)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccessErrorCode.DUTY_CONFLICT));
        assertThat(exceptionRows(user, "SOD-PAYROLL"))
                .as("dòng ngoại lệ cũ còn lại cho kiểm toán")
                .isEqualTo(1);
    }

    @Test
    void alreadyExceptedPairDoesNotAskAgainForAnotherRoleOnTheSameSide() {
        UUID user = registerUser();
        UUID prepare = roleOf("hr.payroll:create");
        UUID approve = roleOf("hr.payroll:approve");
        UUID update = roleOf("hr.payroll:update");
        asAdmin(() -> service.assignRole(user, prepare, null, null));
        asDirector(() -> service.assignRole(user, approve, null, new DutyException("tạm thời")));

        UserRole more = asAdmin(() -> service.assignRole(user, update, null, null));

        assertThat(more.requireId()).isNotNull();
        assertThat(exceptionRows(user, "SOD-PAYROLL")).isEqualTo(1);
    }

    @Test
    void changingARoleCannotCreateAConflictForCurrentHoldersWithoutAnException() {
        UUID user = registerUser();
        UUID prepare = roleOf("hr.payroll:create");
        asAdmin(() -> service.assignRole(user, prepare, null, null));
        RoleDetail target = asAdmin(() -> service.createRole(uniqueName(), null, Set.of("sales.order:read")));
        asAdmin(() -> service.assignRole(user, target.role().requireId(), null, null));
        long version = target.role().getVersion();
        String name = target.role().getName();
        UUID id = target.role().requireId();

        Throwable conflict = catchThrowable(
                () -> asAdmin(() -> service.updateRole(id, version, name, null, Set.of("hr.payroll:approve"), null)));
        assertThat(asAdmin(() -> service.getRole(id)).permissionCodes()).containsExactly("sales.order:read");

        RoleDetail updated = asDirector(() -> service.updateRole(
                id, version, name, null, Set.of("hr.payroll:approve"), new DutyException("Công ty nhỏ")));

        assertThat(conflict)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccessErrorCode.DUTY_CONFLICT));
        assertThat(updated.permissionCodes()).containsExactly("hr.payroll:approve");
        assertThat(exceptionRows(user, "SOD-PAYROLL")).isEqualTo(1);
    }

    // ---------------------------------------------------------------- vai trò mẫu

    @Test
    void provisioningCreatesEveryTemplateRoleOnceForANewTenant() {
        UUID tenant = UUID.randomUUID();
        UUID user = UUID.randomUUID();

        int first = TenantContext.callAs(tenant, user, () -> provisioner.provision());
        int second = TenantContext.callAs(tenant, user, () -> provisioner.provision());
        MepAuthenticationToken admin = TestPrincipals.user(tenant, user, ADMIN);
        Page names = new Page(as(admin, tenant, user, () -> service.pageRoles(null, PageRequest.of(0, 50))).stream()
                .map(row -> row.role().getName())
                .toList());
        UUID director = as(admin, tenant, user, () -> service.pageRoles(null, PageRequest.of(0, 50))).stream()
                .map(AccessService.RoleWithHolders::role)
                .filter(r -> r.getName().equals(DefaultRoleTemplates.DIRECTOR))
                .findFirst()
                .orElseThrow()
                .requireId();
        List<String> directorCodes =
                as(admin, tenant, user, () -> service.getRole(director)).permissionCodes();

        assertThat(first).isEqualTo(DefaultRoleTemplates.ALL.size());
        assertThat(second).isZero();
        assertThat(names.names())
                .hasSize(DefaultRoleTemplates.ALL.size())
                .contains(
                        "Kế toán trưởng",
                        "Thủ quỹ",
                        "Trưởng phòng nhân sự",
                        "Nhân viên chất lượng",
                        "Nhân viên bảo trì",
                        "Giám đốc");
        assertThat(directorCodes).contains("platform.user-role:approve", "sales.order:approve");
    }

    private record Page(List<String> names) {}

    // ---------------------------------------------------------------- công cụ

    private UUID registerUser() {
        UUID subject = UUID.randomUUID();
        asAdmin(() ->
                service.registerUser(subject, "Người dùng " + subject.toString().substring(0, 8)));
        return subject;
    }

    private UUID roleOf(String... codes) {
        return asAdmin(() -> service.createRole(uniqueName(), null, Set.of(codes)))
                .role()
                .requireId();
    }

    private long exceptionRows(UUID user, String pair) {
        return TenantContext.callAs(
                TENANT_A,
                USER_A,
                () -> tx.execute(status -> jdbc.sql(
                                "select count(*) from plt.duty_exception where user_id = :u and pair_code = :p")
                        .param("u", user)
                        .param("p", pair)
                        .query(Long.class)
                        .single()));
    }

    private long auditRows(String entityType, UUID entityId) {
        return TenantContext.callAs(
                TENANT_A,
                USER_A,
                () -> tx.execute(status -> jdbc.sql(
                                "select count(*) from plt.audit_log where entity_type = :t and entity_id = :id")
                        .param("t", entityType)
                        .param("id", entityId)
                        .query(Long.class)
                        .single()));
    }

    private <T> T asAdmin(Supplier<T> action) {
        return as(TestPrincipals.user(TENANT_A, USER_A, ADMIN), TENANT_A, USER_A, action);
    }

    private <T> T asDirector(Supplier<T> action) {
        UUID director = UUID.randomUUID();
        return as(TestPrincipals.user(TENANT_A, director, DIRECTOR), TENANT_A, director, action);
    }

    private static <T> T as(MepAuthenticationToken token, UUID tenant, UUID user, Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(token);
        SecurityContextHolder.setContext(context);
        try {
            return TenantContext.callAs(tenant, user, action);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static String uniqueName() {
        return "Vai trò " + UUID.randomUUID().toString().substring(0, 8);
    }
}
