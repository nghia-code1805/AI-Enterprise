package vn.mep.platform.internal.iam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mep.platform.internal.account.AccountRequestService;
import vn.mep.platform.internal.approval.ApprovalFlowService;
import vn.mep.platform.internal.iam.AccessService.Assignment;
import vn.mep.platform.internal.iam.AccessService.DutyException;
import vn.mep.platform.internal.iam.AccessService.RoleDetail;
import vn.mep.platform.internal.iam.AccessService.UserFilter;
import vn.mep.platform.internal.iam.AccessService.UserWithRoles;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.setting.TenantSettingKey;
import vn.mep.platform.internal.setting.TenantSettingService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Ai quản trị được doanh nghiệp (thiết kế C1 lát 3, mục 4.1): quyền ghi phải giao ở toàn doanh nghiệp, không tự nâng quyền khi còn
 * quản trị viên khác, luôn còn ít nhất một quản trị viên; cùng danh sách người dùng và báo cáo ngoại lệ. Mỗi test một doanh nghiệp
 * mới, người quản trị có vai trò thật trong database.
 */
@MepIntegrationTest
class AdminRulesIT {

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
        "platform.user-role:cancel",
        "platform.account-request:create",
        "platform.approval-flow:create",
        "platform.approval-flow:update",
        "platform.tenant-setting:update"
    };

    @Autowired
    AccessService service;

    @Autowired
    AccountRequestService accounts;

    @Autowired
    ApprovalFlowService flows;

    @Autowired
    TenantSettingService settings;

    @Autowired
    DutyExceptionReport exceptions;

    private UUID tenant = new UUID(0, 0);
    private UUID adminRole = new UUID(0, 0);

    @BeforeEach
    void newTenantWithAnAdministratorRole() {
        tenant = TenantFixtures.newTenant();
        adminRole = role("Quản trị", ADMIN);
    }

    // ---------------------------------------------------------------- phạm vi

    @Test
    void anAdministratorOfOneBranchChangesNothingOfTheWholeTenant() {
        UUID branch = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID target = person("Người thường");
        RoleDetail role = asSystemAdmin(() -> service.createRole("Bán hàng", null, Set.of("sales.order:read")));
        UUID roleId = role.role().requireId();
        UUID branchAdmin = UUID.randomUUID();

        List<Supplier<?>> writes = List.of(
                () -> service.assignRole(target, roleId, branch, null),
                () -> service.createRole("Mới", null, Set.of()),
                () -> service.updateRole(roleId, 0, "Bán hàng", null, Set.of("sales.order:approve"), null),
                () -> {
                    service.deleteRole(roleId, 0);
                    return true;
                },
                () -> service.registerUser(UUID.randomUUID(), "Người mới"),
                () -> service.updateUser(target, 0, "Đổi tên", AppUserStatus.DISABLED),
                () -> accounts.requestCreate("nguoi.moi", "moi@x.vn", "Người mới"),
                () -> accounts.requestDisable(target),
                () -> accounts.requestEnable(target),
                () -> flows.create("SAMPLE_VOUCHER", "Luồng", null, null, 0, true, List.of(roleId)),
                () -> settings.update(TenantSettingKey.SEPARATION_DIRECTOR_EXCEPTION_ENABLED, "true", null));

        for (int i = 0; i < writes.size(); i++) {
            Supplier<?> write = writes.get(i);
            assertThat(codeOf(() -> as(scopedTo(branch, branchAdmin), branchAdmin, write)))
                    .as("việc ghi thứ %d", i)
                    .isEqualTo(CommonErrorCode.FORBIDDEN);
        }
        assertThat(as(
                        scopedTo(branch, branchAdmin),
                        branchAdmin,
                        () -> service.getRole(roleId).permissionCodes()))
                .as("vẫn xem được, và chưa gì bị đổi")
                .containsExactly("sales.order:read");
    }

    // ---------------------------------------------------------------- tự nâng quyền

    @Test
    void theOnlyAdministratorMayGrantItselfButNotOnceThereIsAnother() {
        UUID only = administrator("Quản trị duy nhất");
        UUID approver = role("Duyệt", "sales.order:approve");
        UUID lead = role("Trưởng", "sales.quote:approve");

        assertThat(as(only, () -> service.assignRole(only, approver, null, null))
                        .getUserId())
                .isEqualTo(only);
        UUID second = administrator("Quản trị thứ hai");

        assertThat(codeOf(() -> as(only, () -> service.assignRole(only, lead, null, null))))
                .isEqualTo(AccessErrorCode.SELF_GRANT);
        assertThat(as(second, () -> service.assignRole(only, lead, null, null)).getRoleId())
                .isEqualTo(lead);
    }

    @Test
    void permissionsAreNotAddedToARoleOneHoldsButMayBeRemoved() {
        UUID first = administrator("Một");
        administrator("Hai");
        RoleDetail own = as(first, () -> service.getRole(adminRole));
        Set<String> more = new java.util.HashSet<>(own.permissionCodes());
        more.add("sales.order:approve");
        Set<String> fewer = new java.util.HashSet<>(own.permissionCodes());
        fewer.remove("platform.tenant-setting:update");

        assertThat(codeOf(() ->
                        as(first, () -> service.updateRole(adminRole, version(own), "Quản trị", null, more, null))))
                .isEqualTo(AccessErrorCode.SELF_GRANT);
        assertThat(as(first, () -> service.updateRole(adminRole, version(own), "Quản trị", null, fewer, null))
                        .permissionCodes())
                .doesNotContain("platform.tenant-setting:update");
    }

    // ---------------------------------------------------------------- người quản trị cuối cùng

    @Test
    void noChangeRemovesTheLastAdministrator() {
        UUID only = administrator("Quản trị duy nhất");
        UUID assignment =
                as(only, () -> service.listAssignments(only)).get(0).userRole().requireId();
        RoleDetail own = as(only, () -> service.getRole(adminRole));
        UUID other = UUID.randomUUID();

        assertThat(codeOf(() -> as(only, () -> revoke(assignment)))).isEqualTo(AccessErrorCode.LAST_ADMIN);
        assertThat(codeOf(() -> as(
                        only,
                        () -> service.updateRole(
                                adminRole, version(own), "Quản trị", null, Set.of("platform.user:read"), null))))
                .isEqualTo(AccessErrorCode.LAST_ADMIN);
        assertThat(codeOf(() -> as(other, () -> service.updateUser(only, 0, "Quản trị", AppUserStatus.DISABLED))))
                .isEqualTo(AccessErrorCode.LAST_ADMIN);
        assertThat(codeOf(() -> as(other, () -> accounts.requestDisable(only)))).isEqualTo(AccessErrorCode.LAST_ADMIN);
        assertThat(as(only, () -> service.listAssignments(only))).hasSize(1);
        assertThat(as(only, () -> service.getUser(only)).getStatus()).isEqualTo(AppUserStatus.ACTIVE);

        UUID second = administrator("Quản trị thứ hai");
        as(second, () -> revoke(assignment));

        assertThat(as(second, () -> service.listAssignments(only))).isEmpty();
    }

    @Test
    void anAdministratorOfOneBranchOrADisabledOneDoesNotCount() {
        UUID only = administrator("Quản trị duy nhất");
        UUID branch = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID branchAdmin = person("Quản trị chi nhánh");
        asSystemAdmin(() -> service.assignRole(branchAdmin, adminRole, branch, null));
        UUID gone = administrator("Đã nghỉ");
        asSystemAdmin(() -> service.updateUser(gone, 0, "Đã nghỉ", AppUserStatus.DISABLED));
        UUID assignment =
                as(only, () -> service.listAssignments(only)).get(0).userRole().requireId();

        assertThat(codeOf(() -> as(only, () -> revoke(assignment)))).isEqualTo(AccessErrorCode.LAST_ADMIN);
    }

    @Test
    void twoAdministratorsRevokingEachOtherAtOnceLeaveOne() {
        UUID first = administrator("Một");
        UUID second = administrator("Hai");
        UUID ofFirst = as(first, () -> service.listAssignments(first))
                .get(0)
                .userRole()
                .requireId();
        UUID ofSecond = as(first, () -> service.listAssignments(second))
                .get(0)
                .userRole()
                .requireId();
        AtomicInteger turn = new AtomicInteger();

        var outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
            boolean one = turn.getAndIncrement() == 0;
            return as(one ? first : second, () -> revoke(one ? ofSecond : ofFirst));
        });

        assertThat(outcomes.stream().filter(outcome -> outcome.error() == null)).hasSize(1);
        assertThat(as(first, () -> service.listAssignments(first)).size()
                        + as(first, () -> service.listAssignments(second)).size())
                .isEqualTo(1);
    }

    // ---------------------------------------------------------------- danh sách

    @Test
    void theUserListIsSearchedAndFilteredAndCarriesRoles() {
        UUID admin = administrator("Đỗ Thị Quản Trị");
        UUID seller = person("Nguyễn Văn Bán");
        UUID idle = person("Trần Chưa Giao");
        UUID sellerRole = role("Bán hàng", "sales.order:read");
        UUID branch = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        as(admin, () -> service.assignRole(seller, sellerRole, branch, null));
        as(admin, () -> service.updateUser(idle, 0, "Trần Chưa Giao", AppUserStatus.DISABLED));

        assertThat(ids(admin, new UserFilter("ban nguyen", null, null, false))).containsExactly(seller);
        assertThat(ids(admin, new UserFilter(null, AppUserStatus.DISABLED, null, false)))
                .containsExactly(idle);
        assertThat(ids(admin, new UserFilter(null, null, sellerRole, false))).containsExactly(seller);
        assertThat(ids(admin, new UserFilter(null, null, null, true))).containsExactly(idle);

        List<UserWithRoles> all = users(admin, new UserFilter(null, null, null, false));
        assertThat(all).extracting(row -> row.user().requireId()).containsExactlyInAnyOrder(admin, seller, idle);
        List<Assignment> ofSeller = all.stream()
                .filter(row -> row.user().requireId().equals(seller))
                .findFirst()
                .orElseThrow()
                .assignments();
        assertThat(ofSeller).singleElement().satisfies(assignment -> {
            assertThat(assignment.roleName()).isEqualTo("Bán hàng");
            assertThat(assignment.userRole().getOrgUnitId()).isEqualTo(branch);
            assertThat(assignment.userRole().getCreatedBy()).isEqualTo(admin);
        });
    }

    @Test
    void withoutThePermissionToSeeAssignmentsTheListHidesRolesAndRefusesToFilterByThem() {
        administrator("Quản trị");
        UUID viewer = UUID.randomUUID();
        MepAuthenticationToken onlyUsers = TestPrincipals.user(tenant, viewer, "platform.user:read");
        PageRequest page = PageRequest.of(0, 20, Sort.by("displayName"));

        assertThat(as(onlyUsers, viewer, () -> service.pageUsers(new UserFilter(null, null, null, false), page))
                        .getContent())
                .isNotEmpty()
                .allSatisfy(row -> assertThat(row.assignments()).isNull());
        assertThat(codeOf(() ->
                        as(onlyUsers, viewer, () -> service.pageUsers(new UserFilter(null, null, null, true), page))))
                .isEqualTo(CommonErrorCode.FORBIDDEN);
    }

    @Test
    void aRoleTellsHowManyPeopleHoldItAndWhichDutyPairsItBreaksAlone() {
        UUID admin = administrator("Quản trị");
        UUID person = person("Một người, hai đơn vị");
        UUID both = role("Quỹ và đề nghị chi", "finance.receipt:create", "finance.payment:create");
        UUID branch = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID other = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID plain = role("Bán hàng", "sales.order:read");
        as(admin, () -> service.assignRole(person, plain, branch, null));
        as(admin, () -> service.assignRole(person, plain, other, null));

        assertThat(as(admin, () -> service.getRole(both)).dutyConflicts())
                .extracting(DutyPair::code)
                .containsExactly("SOD-CASH-REQUEST");
        assertThat(as(admin, () -> service.getRole(plain)).holders())
                .as("một người ở hai đơn vị vẫn là một người")
                .isEqualTo(1);
        assertThat(as(admin, () -> service.pageRoles("ban hang", PageRequest.of(0, 20)))
                        .getContent())
                .singleElement()
                .satisfies(row -> assertThat(row.holders()).isEqualTo(1));
    }

    // ---------------------------------------------------------------- ngoại lệ

    @Test
    void aConfirmedExceptionIsReportedAndLosesEffectWhenTheAssignmentIsRevoked() {
        UUID admin = administrator("Quản trị");
        UUID person = person("Kiêm nhiệm");
        UUID director = UUID.randomUUID();
        MepAuthenticationToken confirming = TestPrincipals.user(
                tenant, director, "platform.user-role:approve", "platform.separation-exception:read");
        UUID cash = role("Quỹ", "finance.receipt:create");
        UUID request = role("Đề nghị chi", "finance.payment:create");
        as(admin, () -> service.assignRole(person, cash, null, null));
        UserRole excepted = as(
                confirming,
                director,
                () -> service.assignRole(person, request, null, new DutyException("Công ty ít người")));

        assertThat(exceptionsSeenBy(confirming, director, person))
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.pairCode()).isEqualTo("SOD-CASH-REQUEST");
                    assertThat(entry.pairTitle()).isEqualTo("Giữ quỹ tiền mặt và lập đề nghị chi");
                    assertThat(entry.reason()).isEqualTo("Công ty ít người");
                    assertThat(entry.approvedBy()).isEqualTo(director);
                    assertThat(entry.active()).isTrue();
                });
        as(admin, () -> revoke(excepted.requireId()));

        assertThat(exceptionsSeenBy(confirming, director, person))
                .singleElement()
                .satisfies(entry -> assertThat(entry.active()).isFalse());
        assertThat(exceptionsSeenBy(confirming, director, UUID.randomUUID())).isEmpty();
    }

    // ---------------------------------------------------------------- công cụ

    private List<DutyExceptionReport.DutyExceptionEntry> exceptionsSeenBy(
            MepAuthenticationToken viewer, UUID viewerId, UUID person) {
        return as(
                viewer,
                viewerId,
                () -> exceptions.page(null, null, person, PageRequest.of(0, 20)).getContent());
    }

    private List<UserWithRoles> users(UUID admin, UserFilter filter) {
        return as(
                admin,
                () -> service.pageUsers(filter, PageRequest.of(0, 20, Sort.by("displayName")))
                        .getContent());
    }

    private List<UUID> ids(UUID admin, UserFilter filter) {
        return new ArrayList<>(
                users(admin, filter).stream().map(row -> row.user().requireId()).toList());
    }

    private Boolean revoke(UUID assignment) {
        service.revokeAssignment(assignment);
        return true;
    }

    private static long version(RoleDetail detail) {
        Long version = detail.role().getVersion();
        return version == null ? 0 : version;
    }

    /** Người có hồ sơ và vai trò quản trị thật ở toàn doanh nghiệp. */
    private UUID administrator(String name) {
        UUID id = person(name);
        asSystemAdmin(() -> service.assignRole(id, adminRole, null, null));
        return id;
    }

    private UUID person(String name) {
        UUID id = UUID.randomUUID();
        asSystemAdmin(() -> service.registerUser(id, name));
        return id;
    }

    private UUID role(String name, String... codes) {
        return asSystemAdmin(() -> service.createRole(name, null, Set.of(codes)))
                .role()
                .requireId();
    }

    /** Người dựng dữ liệu: đủ quyền nhưng không có hồ sơ, nên không được tính là quản trị viên của doanh nghiệp. */
    private <T> T asSystemAdmin(Supplier<T> action) {
        return as(UUID.randomUUID(), action);
    }

    private <T> T as(UUID user, Supplier<T> action) {
        return as(TestPrincipals.user(tenant, user, ADMIN), user, action);
    }

    private MepAuthenticationToken scopedTo(UUID unit, UUID user) {
        Set<PermissionGrant> grants = java.util.Arrays.stream(ADMIN)
                .map(code -> new PermissionGrant(code, unit))
                .collect(java.util.stream.Collectors.toSet());
        return new MepAuthenticationToken(new CurrentUser(user, tenant, "qt.chinhanh", "Quản trị chi nhánh", grants));
    }

    private <T> T as(MepAuthenticationToken token, UUID user, Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(token);
        SecurityContextHolder.setContext(context);
        try {
            return TenantContext.callAs(tenant, user, action);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static @Nullable ErrorCode codeOf(Runnable action) {
        Throwable thrown = catchThrowable(action::run);
        return thrown instanceof BusinessException e ? e.errorCode() : null;
    }
}
