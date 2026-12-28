package vn.mep.platform.internal.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static vn.mep.testsupport.TenantFixtures.asTenant;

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
import vn.mep.platform.internal.account.AccountRequestService.ImportSummary;
import vn.mep.platform.internal.account.AccountRequestService.LineOutcome;
import vn.mep.platform.internal.iam.AccessErrorCode;
import vn.mep.platform.internal.iam.AppUser;
import vn.mep.platform.internal.iam.AppUserRepository;
import vn.mep.platform.internal.iam.AppUserStatus;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Hàng đợi yêu cầu tài khoản (ADR 0024) ở tầng service và database: cách ly tenant, quyền, trùng, khóa người dùng, nhập CSV,
 * thao tác của bên vận hành, luồng trạng thái chỉ đi tiến và quyền ghi hẹp của {@code mep_app}. Mỗi test dùng tenant riêng; các
 * test chung một database nên đọc hàng đợi chéo tenant chỉ ở test dọn hàng đợi trước khi liệt kê.
 */
@MepIntegrationTest
class AccountRequestIT {

    private static final String[] TENANT_PERMS = {"platform.account-request:read", "platform.account-request:create"};
    private static final Set<String> OPS = Set.of("operator.account-request:read", "operator.account-request:process");

    @Autowired
    AccountRequestService service;

    @Autowired
    AccountRequestOperatorService operator;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    // ---------------------------------------------------------------- phía doanh nghiệp

    @Test
    void createRequestIsPendingAndTrimmed() {
        UUID tenant = TenantFixtures.newTenant();

        AccountRequest created =
                asUser(tenant, () -> service.requestCreate(" hoa.nguyen ", "hoa@x.vn", " Nguyễn Hoa "));

        assertThat(created.getStatus()).isEqualTo(AccountRequestStatus.PENDING);
        assertThat(created.getRequestType()).isEqualTo(AccountRequestType.CREATE_USER);
        assertThat(created.getUsername()).isEqualTo("hoa.nguyen");
        assertThat(created.getDisplayName()).isEqualTo("Nguyễn Hoa");
        assertThat(created.getVersion()).isNotNull();
        assertThat(asUser(tenant, () -> service.get(created.requireId())).getUsername())
                .isEqualTo("hoa.nguyen");
    }

    @Test
    void sameUsernameCannotBeRequestedTwiceWhileOpenIgnoringCaseButCanOnceRejected() {
        UUID tenant = TenantFixtures.newTenant();
        AccountRequest first = asUser(tenant, () -> service.requestCreate("minh.le", "m@x.vn", "Lê Minh"));

        assertThatThrownBy(() -> asUser(tenant, () -> service.requestCreate("MINH.LE", "m2@x.vn", "Lê Minh 2")))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccountRequestErrorCode.ACCOUNT_REQUEST_DUPLICATE));

        runAsOperator(() -> operator.reject(first.requireId(), "Sai email"));
        AccountRequest again = asUser(tenant, () -> service.requestCreate("minh.le", "m@x.vn", "Lê Minh"));
        assertThat(again.requireId()).isNotEqualTo(first.requireId());
    }

    @Test
    void tenantsOnlySeeTheirOwnRequestsAndAnotherTenantCannotReadOne() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        AccountRequest mine = asUser(a, () -> service.requestCreate("rls.a", "a@x.vn", "A"));
        asUser(b, () -> service.requestCreate("rls.b", "b@x.vn", "B"));

        List<String> seenByB = asUser(
                b,
                () -> service.page(null, org.springframework.data.domain.PageRequest.of(0, 50)).stream()
                        .map(AccountRequest::getUsername)
                        .toList());

        assertThat(seenByB).containsExactly("rls.b");
        assertThatThrownBy(() -> asUser(b, () -> service.get(mine.requireId())))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode().code()).isEqualTo("MEP-API-NOT-FOUND"));
    }

    @Test
    void requestsNeedTheirPermissions() {
        UUID tenant = TenantFixtures.newTenant();

        assertThatThrownBy(() -> asUserWith(
                        tenant,
                        "platform.account-request:read",
                        () -> service.requestCreate("khong.quyen", "k@x.vn", "K")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> asUserWith(
                        tenant,
                        "platform.user:create",
                        () -> service.page(null, org.springframework.data.domain.PageRequest.of(0, 5))))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> asUserWith(tenant, "platform.user:create", () -> service.importCsv(new byte[0])))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void disableRequestDisablesTheProfileAtOnceAndRefusesSelfAndDuplicates() {
        UUID tenant = TenantFixtures.newTenant();
        UUID target = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        registerUser(tenant, target, "Người bị khóa");
        registerUser(tenant, actor, "Người khóa");

        AccountRequest request = asUserAs(tenant, actor, () -> service.requestDisable(target));

        assertThat(request.getRequestType()).isEqualTo(AccountRequestType.DISABLE_USER);
        assertThat(request.getUserId()).isEqualTo(target);
        assertThat(statusOfUser(tenant, target)).isEqualTo(AppUserStatus.DISABLED);
        assertThatThrownBy(() -> asUserAs(tenant, actor, () -> service.requestDisable(target)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccountRequestErrorCode.ACCOUNT_REQUEST_DUPLICATE));
        assertThatThrownBy(() -> asUserAs(tenant, actor, () -> service.requestDisable(actor)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccessErrorCode.SELF_DISABLE));
        assertThatThrownBy(() -> asUserAs(tenant, actor, () -> service.requestDisable(UUID.randomUUID())))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode().code()).isEqualTo("MEP-API-NOT-FOUND"));
        assertThat(statusOfUser(tenant, actor)).isEqualTo(AppUserStatus.ACTIVE);
    }

    @Test
    void importCsvCreatesValidLinesAndReportsTheOthers() {
        UUID tenant = TenantFixtures.newTenant();
        asUser(tenant, () -> service.requestCreate("da.xin", "dx@x.vn", "Đã xin"));
        String body =
                "username,email,display_name\nnv.mot,mot@x.vn,Nhân viên một\nda.xin,dx2@x.vn,Trùng\nsai ten,s@x.vn,Sai\n";

        ImportSummary summary =
                asUser(tenant, () -> service.importCsv(body.getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        assertThat(summary.created()).isEqualTo(1);
        assertThat(summary.lines())
                .extracting(AccountRequestService.LineResult::outcome)
                .containsExactly(LineOutcome.CREATED, LineOutcome.DUPLICATE, LineOutcome.INVALID);
        long open = asUser(
                tenant,
                () -> service.page(AccountRequestStatus.PENDING, org.springframework.data.domain.PageRequest.of(0, 50))
                        .getTotalElements());
        assertThat(open).isEqualTo(2);
    }

    // ---------------------------------------------------------------- phía vận hành

    @Test
    void operatorClaimsCompletesAndOnlyTheClaimerMayFinish() {
        UUID tenant = TenantFixtures.newTenant();
        AccountRequest request = asUser(tenant, () -> service.requestCreate("van.hanh", "vh@x.vn", "Vận Hành"));
        UUID id = request.requireId();
        UUID sub = UUID.randomUUID();

        runAsOperator("mep-ops", () -> operator.claim(id));
        assertThatInvalidState(() -> runAsOperator("mep-ops", () -> operator.claim(id)));
        assertThatInvalidState(() -> runAsOperator("mep-ops-khac", () -> operator.complete(id, sub)));
        assertThatInvalidState(() -> runAsOperator("mep-ops-khac", () -> operator.reject(id, "Của người khác")));
        assertThatThrownBy(() -> runAsOperator("mep-ops", () -> operator.complete(id, null)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode().code()).isEqualTo("MEP-API-VALIDATION"));

        runAsOperator("mep-ops", () -> operator.complete(id, sub));

        AccountRequest done = asUser(tenant, () -> service.get(id));
        assertThat(done.getStatus()).isEqualTo(AccountRequestStatus.DONE);
        assertThat(done.getKeycloakSub()).isEqualTo(sub);
        assertThat(done.getClaimedBy()).isEqualTo("mep-ops");
        assertThat(done.getCompletedAt()).isNotNull();
        assertThat(done.getProvisionedAt()).isNull();
        assertThatInvalidState(() -> runAsOperator("mep-ops", () -> operator.reject(id, "Đã xong rồi")));
    }

    @Test
    void operatorCanRejectAPendingRequestAndTheReasonReachesTheTenant() {
        UUID tenant = TenantFixtures.newTenant();
        UUID id = asUser(tenant, () -> service.requestCreate("bi.tu.choi", "b@x.vn", "Bị từ chối"))
                .requireId();

        runAsOperator(() -> operator.reject(id, "Email thuộc miền không được phép"));

        AccountRequest rejected = asUser(tenant, () -> service.get(id));
        assertThat(rejected.getStatus()).isEqualTo(AccountRequestStatus.REJECTED);
        assertThat(rejected.getRejectReason()).isEqualTo("Email thuộc miền không được phép");
        assertThatThrownBy(() -> runAsOperator(() -> operator.claim(UUID.randomUUID())))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode().code()).isEqualTo("MEP-API-NOT-FOUND"));
    }

    @Test
    void disableRequestIsCompletedWithoutAccountId() {
        UUID tenant = TenantFixtures.newTenant();
        UUID target = UUID.randomUUID();
        registerUser(tenant, target, "Sắp nghỉ");
        UUID actor = UUID.randomUUID();
        registerUser(tenant, actor, "Quản trị");
        UUID id = asUserAs(tenant, actor, () -> service.requestDisable(target)).requireId();

        runAsOperator(() -> operator.claim(id));
        assertThatThrownBy(() -> runAsOperator(() -> operator.complete(id, UUID.randomUUID())))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode().code()).isEqualTo("MEP-API-VALIDATION"));
        runAsOperator(() -> operator.complete(id, null));

        assertThat(asUser(tenant, () -> service.get(id)).getStatus()).isEqualTo(AccountRequestStatus.DONE);
    }

    @Test
    void anEnableRequestReactivatesTheProfileAtOnceAndWaitsForAnOpenDisableRequest() {
        UUID tenant = TenantFixtures.newTenant();
        UUID target = UUID.randomUUID();
        registerUser(tenant, target, "Đi làm lại");
        UUID disable = asUser(tenant, () -> service.requestDisable(target)).requireId();

        assertThatThrownBy(() -> asUser(tenant, () -> service.requestEnable(target)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccountRequestErrorCode.ACCOUNT_REQUEST_DUPLICATE));
        assertThat(statusOfUser(tenant, target)).isEqualTo(AppUserStatus.DISABLED);
        runAsOperator(() -> operator.claim(disable));
        runAsOperator(() -> operator.complete(disable, null));

        AccountRequest enable = asUser(tenant, () -> service.requestEnable(target));

        assertThat(enable.getRequestType()).isEqualTo(AccountRequestType.ENABLE_USER);
        assertThat(statusOfUser(tenant, target)).isEqualTo(AppUserStatus.ACTIVE);
        assertThatThrownBy(() -> asUser(tenant, () -> service.requestEnable(target)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccountRequestErrorCode.ACCOUNT_REQUEST_DUPLICATE));
        // Khóa lại thì được nhận ngay, dù yêu cầu mở chưa ai xử lý.
        asUser(tenant, () -> service.requestDisable(target));
        assertThat(statusOfUser(tenant, target)).isEqualTo(AppUserStatus.DISABLED);

        runAsOperator(() -> operator.claim(enable.requireId()));
        runAsOperator(() -> operator.complete(enable.requireId(), null));
        assertThat(asUser(tenant, () -> service.get(enable.requireId())).getStatus())
                .isEqualTo(AccountRequestStatus.DONE);
    }

    @Test
    void queueListsOpenRequestsOfEveryTenantOldestFirstWithTheFieldsOpsNeed() {
        asOperator(this::drainQueue);
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        UUID first = asUser(a, () -> service.requestCreate("hang.doi.mot", "1@x.vn", "Một"))
                .requireId();
        UUID second = asUser(b, () -> service.requestCreate("hang.doi.hai", "2@x.vn", "Hai"))
                .requireId();
        runAsOperator(() -> operator.claim(second));

        List<OpenAccountRequest> all = asOperator(() -> operator.listOpen(null, 100));
        List<OpenAccountRequest> pending = asOperator(() -> operator.listOpen(AccountRequestStatus.PENDING, 100));

        assertThat(all).extracting(OpenAccountRequest::id).containsExactly(first, second);
        assertThat(all.get(0).tenantId()).isEqualTo(a);
        assertThat(all.get(0).email()).isEqualTo("1@x.vn");
        assertThat(all.get(1).status()).isEqualTo(AccountRequestStatus.CLAIMED);
        assertThat(pending).extracting(OpenAccountRequest::id).containsExactly(first);
        assertThatThrownBy(() -> asOperator(() -> operator.listOpen(AccountRequestStatus.DONE, 10)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode().code()).isEqualTo("MEP-API-VALIDATION"));
        asOperator(this::drainQueue);
    }

    @Test
    void operatorMethodsRefuseTenantUsersAndClientsWithoutTheAuthority() {
        UUID tenant = TenantFixtures.newTenant();

        assertThatThrownBy(() -> asUserWith(tenant, "operator.account-request:read", () -> operator.listOpen(null, 10)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> asUserWith(tenant, "operator.account-request:process", () -> {
                    operator.claim(UUID.randomUUID());
                    return null;
                }))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> asService("mep-integration", Set.of("operator.account-request:read"), () -> {
                    operator.claim(UUID.randomUUID());
                    return null;
                }))
                .isInstanceOf(AccessDeniedException.class);
    }

    // ---------------------------------------------------------------- database

    @Test
    void crossTenantFunctionsRefuseToRunInsideATenantScope() {
        UUID tenant = TenantFixtures.newTenant();
        UUID id = asUser(tenant, () -> service.requestCreate("pham.vi", "p@x.vn", "Phạm vi"))
                .requireId();

        for (String sql : List.of(
                "select count(*) from plt.list_open_account_requests(null, 10)",
                "select plt.claim_account_request('" + id + "', 'x', now(), '" + UUID.randomUUID() + "')",
                "select plt.reject_account_request('" + id + "', 'x', 'y', now(), '" + UUID.randomUUID() + "')",
                "select plt.complete_account_request('" + id + "', 'x', null, now(), '" + UUID.randomUUID() + "')")) {
            String state = asTenant(
                    tenant,
                    () -> tx.execute(s -> {
                        try {
                            jdbc.sql(sql).query().singleValue();
                            return null;
                        } catch (RuntimeException e) {
                            return SqlStates.of(e);
                        }
                    }));
            assertThat(state).as(sql).isEqualTo("42501");
        }
    }

    @Test
    void appRoleCannotChangeStatusOrDeleteAndStatusNeverGoesBackwards() {
        UUID tenant = TenantFixtures.newTenant();
        UUID id = asUser(tenant, () -> service.requestCreate("chi.tien", "ct@x.vn", "Chỉ tiến"))
                .requireId();
        runAsOperator("mep-ops", () -> operator.claim(id));
        runAsOperator("mep-ops", () -> operator.complete(id, UUID.randomUUID()));

        assertThat(appSqlState(tenant, "update plt.account_request set status = 'PENDING' where id = '" + id + "'"))
                .as("mep_app không được đổi cột trạng thái")
                .isEqualTo("42501");
        assertThat(appSqlState(tenant, "delete from plt.account_request where id = '" + id + "'"))
                .isEqualTo("42501");
        assertThat(ownerSqlState(tenant, "update plt.account_request set status = 'CLAIMED' where id = '" + id + "'"))
                .as("chủ bảng cũng không lùi được trạng thái")
                .isEqualTo("MEP05");
    }

    @Test
    void appRoleCannotInsertARowThatIsNotPendingAndCannotWriteOrReadAnotherTenant() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        UUID inA = asUser(a, () -> service.requestCreate("rieng.a", "ra@x.vn", "Riêng A"))
                .requireId();
        String insertDone =
                "insert into plt.account_request (id, tenant_id, request_type, username, email, display_name, status,"
                        + " claimed_by, claimed_at, keycloak_sub, completed_at, version, created_at, created_by, updated_at, updated_by)"
                        + " values (gen_random_uuid(), '%s', 'CREATE_USER', 'gia.mao', 'g@x.vn', 'Giả mạo', 'DONE', 'mep-ops', now(),"
                        + " gen_random_uuid(), now(), 0, now(), gen_random_uuid(), now(), gen_random_uuid())";

        assertThat(appSqlState(a, insertDone.formatted(a)))
                .as("mep_app không tự chèn dòng đã DONE")
                .isEqualTo("MEP05");
        String insertPending =
                "insert into plt.account_request (id, tenant_id, request_type, username, email, display_name, status,"
                        + " version, created_at, created_by, updated_at, updated_by)"
                        + " values (gen_random_uuid(), '%s', 'CREATE_USER', 'gia.mao.hai', 'g2@x.vn', 'Giả mạo', 'PENDING',"
                        + " 0, now(), gen_random_uuid(), now(), gen_random_uuid())";
        assertThat(appSqlState(a, insertPending.formatted(a)))
                .as("dòng PENDING hợp lệ của chính tenant thì chèn được")
                .isEqualTo("OK");
        assertThat(appSqlState(b, insertPending.formatted(a)))
                .as("phiên tenant B không chèn được dòng của tenant A (RLS with check)")
                .isEqualTo("42501");
        assertThat(countAs(MepPostgres.APP, b, "select count(*) from plt.account_request where id = '" + inA + "'"))
                .as("tenant B không thấy dòng của tenant A")
                .isZero();
        assertThat(countAs(MepPostgres.APP, a, "select count(*) from plt.account_request where id = '" + inA + "'"))
                .isEqualTo(1);
    }

    @Test
    void completingWithAnAccountThatBelongsToAnotherTenantIsRefusedAtOnce() {
        UUID owner = TenantFixtures.newTenant();
        UUID tenant = TenantFixtures.newTenant();
        UUID taken = UUID.randomUUID();
        registerUser(owner, taken, "Của tenant khác");
        UUID id = asUser(tenant, () -> service.requestCreate("trung.tai.khoan", "t@x.vn", "Trùng tài khoản"))
                .requireId();
        runAsOperator(() -> operator.claim(id));

        assertThatThrownBy(() -> runAsOperator(() -> operator.complete(id, taken)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode())
                                .isEqualTo(AccountRequestErrorCode.ACCOUNT_REQUEST_ACCOUNT_TAKEN));
        assertThat(asUser(tenant, () -> service.get(id)).getStatus())
                .as("yêu cầu vẫn ở CLAIMED để bên vận hành báo lại với tài khoản đúng")
                .isEqualTo(AccountRequestStatus.CLAIMED);
        runAsOperator(() -> operator.complete(id, UUID.randomUUID()));
    }

    @Test
    void concurrentSubmissionsOfTheSameUsernameCreateExactlyOneRequestAndTheOtherSeesDuplicate() {
        UUID tenant = TenantFixtures.newTenant();

        var outcomes = Concurrency.runTogether(
                4,
                java.time.Duration.ofSeconds(30),
                () -> asUser(tenant, () -> service.requestCreate("dong.thoi", "dt@x.vn", "Đồng thời"))
                        .requireId());

        assertThat(outcomes).filteredOn(Concurrency.Outcome::isSuccess).hasSize(1);
        assertThat(outcomes)
                .filteredOn(o -> !o.isSuccess())
                .allSatisfy(o -> assertThat(o.error())
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                e -> assertThat(e.errorCode())
                                        .isEqualTo(AccountRequestErrorCode.ACCOUNT_REQUEST_DUPLICATE)));
    }

    @Test
    void whenSeveralOperatorsClaimTheSameRequestExactlyOneWins() {
        UUID tenant = TenantFixtures.newTenant();
        UUID id = asUser(tenant, () -> service.requestCreate("tranh.nhan", "tn@x.vn", "Tranh nhận"))
                .requireId();
        java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();

        var outcomes = Concurrency.runTogether(4, java.time.Duration.ofSeconds(30), () -> {
            runAsOperator("mep-ops-" + next.incrementAndGet(), () -> operator.claim(id));
            return true;
        });

        assertThat(outcomes).filteredOn(Concurrency.Outcome::isSuccess).hasSize(1);
        assertThat(outcomes)
                .filteredOn(o -> !o.isSuccess())
                .allSatisfy(o -> assertThat(o.error())
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                e -> assertThat(e.errorCode())
                                        .isEqualTo(AccountRequestErrorCode.ACCOUNT_REQUEST_INVALID_STATE)));
    }

    // ---------------------------------------------------------------- công cụ

    private void assertThatInvalidState(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode())
                                .isEqualTo(AccountRequestErrorCode.ACCOUNT_REQUEST_INVALID_STATE));
    }

    /** Từ chối mọi yêu cầu đang mở của mọi tenant để test liệt kê chỉ thấy yêu cầu của chính nó. */
    private Object drainQueue() {
        while (true) {
            List<OpenAccountRequest> batch = operator.listOpen(null, 100);
            if (batch.isEmpty()) {
                return batch;
            }
            for (OpenAccountRequest each : batch) {
                operator.reject(each.id(), "Dọn hàng đợi của test");
            }
        }
    }

    private void registerUser(UUID tenant, UUID id, String name) {
        TenantContext.runAs(
                tenant,
                TenantContext.SYSTEM_USER_ID,
                () -> tx.executeWithoutResult(s -> users.saveAndFlush(new AppUser(id, name))));
    }

    private AppUserStatus statusOfUser(UUID tenant, UUID id) {
        return asTenant(
                tenant, () -> tx.execute(s -> users.findById(id).orElseThrow().getStatus()));
    }

    private <T> T asUser(UUID tenant, Supplier<T> action) {
        return asUserAs(tenant, UUID.randomUUID(), action);
    }

    private <T> T asUserAs(UUID tenant, UUID user, Supplier<T> action) {
        return withPrincipal(
                TestPrincipals.user(tenant, user, TENANT_PERMS), () -> TenantContext.callAs(tenant, user, action::get));
    }

    private <T> T asUserWith(UUID tenant, String permission, Supplier<T> action) {
        UUID user = UUID.randomUUID();
        return withPrincipal(
                TestPrincipals.user(tenant, user, permission), () -> TenantContext.callAs(tenant, user, action::get));
    }

    private <T> T asOperator(Supplier<T> action) {
        return asService("mep-ops", OPS, action);
    }

    private void runAsOperator(Runnable action) {
        runAsOperator("mep-ops", action);
    }

    private void runAsOperator(String clientId, Runnable action) {
        asService(clientId, OPS, () -> {
            action.run();
            return null;
        });
    }

    private <T> T asService(String clientId, Set<String> permissions, Supplier<T> action) {
        return withPrincipal(new MepAuthenticationToken(new ServiceClient(clientId, permissions)), action);
    }

    private static <T> T withPrincipal(MepAuthenticationToken principal, Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(principal);
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static String appSqlState(UUID tenant, String sql) {
        return sqlStateAs(MepPostgres.APP, tenant, sql);
    }

    private static String ownerSqlState(UUID tenant, String sql) {
        return sqlStateAs(MepPostgres.OWNER, tenant, sql);
    }

    /** Giá trị đếm của câu {@code select count(*)} chạy bằng {@code role} dưới {@code tenant}. */
    private static long countAs(String role, UUID tenant, String sql) {
        return MepPostgres.jdbcAs(role).execute((java.sql.Connection connection) -> {
            connection.setAutoCommit(false);
            try {
                try (var setTenant = connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, tenant.toString());
                    setTenant.execute();
                }
                try (var statement = connection.createStatement();
                        var rows = statement.executeQuery(sql)) {
                    rows.next();
                    return rows.getLong(1);
                }
            } finally {
                connection.rollback();
            }
        });
    }

    /** SQLState của câu lệnh chạy bằng {@code role} dưới {@code tenant}; luôn rollback. */
    private static String sqlStateAs(String role, UUID tenant, String sql) {
        return MepPostgres.jdbcAs(role).execute((java.sql.Connection connection) -> {
            connection.setAutoCommit(false);
            try {
                try (var setTenant = connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, tenant.toString());
                    setTenant.execute();
                }
                try (var statement = connection.createStatement()) {
                    statement.execute(sql);
                    return "OK";
                }
            } catch (java.sql.SQLException e) {
                return e.getSQLState();
            } finally {
                connection.rollback();
            }
        });
    }
}
