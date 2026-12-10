package vn.mep.platform.internal.account;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.iam.AppUser;
import vn.mep.platform.internal.iam.AppUserRepository;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Job {@code account-provisioning} (ADR 0024): tài khoản bên vận hành đã tạo xong thành hồ sơ {@code plt.app_user} với id là
 * {@code sub} của tài khoản; chạy lại không làm gì; lỗi một yêu cầu không chặn yêu cầu khác. Gọi thẳng {@code run()} (lịch tắt
 * trong test).
 */
@MepWorkerIntegrationTest
class AccountProvisioningJobIT {

    private static final Set<String> OPS = Set.of("operator.account-request:read", "operator.account-request:process");

    @Autowired
    AccountProvisioningJob job;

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

    @Test
    void completedAccountBecomesAProfileWithTheKeycloakSubAsItsIdAndRerunDoesNothing() {
        UUID tenant = TenantFixtures.newTenant();
        UUID sub = UUID.randomUUID();
        UUID id = completedCreate(tenant, "tao.ho.so", "Tạo Hồ Sơ", sub);

        job.run();

        AppUser user =
                asTenant(tenant, () -> tx.execute(s -> users.findById(sub).orElseThrow()));
        assertThat(user.getDisplayName()).isEqualTo("Tạo Hồ Sơ");
        assertThat(provisioned(tenant, id)).isTrue();
        long usersBefore = countUsers(tenant);

        job.run();

        assertThat(countUsers(tenant)).isEqualTo(usersBefore);
        assertThat(lastRunStatus()).isEqualTo("SUCCEEDED");
    }

    @Test
    void pendingAndRejectedRequestsGetNoProfile() {
        UUID tenant = TenantFixtures.newTenant();
        asUser(tenant, () -> service.requestCreate("chua.xong", "c@x.vn", "Chưa xong"));
        UUID rejected = asUser(tenant, () -> service.requestCreate("bi.tu.choi", "b@x.vn", "Bị từ chối"))
                .requireId();
        asOperator(() -> operator.reject(rejected, "Không hợp lệ"));

        job.run();

        assertThat(countUsers(tenant)).isZero();
    }

    @Test
    void existingProfileWithTheSameSubIsJustMarkedProvisioned() {
        UUID tenant = TenantFixtures.newTenant();
        UUID sub = UUID.randomUUID();
        asTenant(tenant, () -> tx.execute(s -> users.saveAndFlush(new AppUser(sub, "Đã có từ trước"))));
        UUID id = completedCreate(tenant, "da.co.ho.so", "Đã có hồ sơ", sub);

        job.run();

        assertThat(provisioned(tenant, id)).isTrue();
        assertThat(countUsers(tenant)).isEqualTo(1);
    }

    @Test
    void aSubThatBecameAProfileOfAnotherTenantAfterCompletionFailsThatRequestOnlyAndLeavesNoHalfWrittenData() {
        UUID owner = TenantFixtures.newTenant();
        UUID tenant = TenantFixtures.newTenant();
        UUID other = TenantFixtures.newTenant();
        UUID taken = UUID.randomUUID();
        // Báo xong chặn tài khoản đã thuộc tenant khác; đây là cuộc đua: hồ sơ của tenant khác xuất hiện sau khi báo
        // xong.
        UUID bad = completedCreate(tenant, "trung.sub", "Trùng sub", taken);
        asTenant(owner, () -> tx.execute(s -> users.saveAndFlush(new AppUser(taken, "Của tenant khác"))));
        UUID good = completedCreate(other, "van.tot", "Vẫn tốt", UUID.randomUUID());

        try {
            job.run();

            assertThat(provisioned(other, good))
                    .as("yêu cầu sau yêu cầu lỗi vẫn được xử lý")
                    .isTrue();
            assertThat(provisioned(tenant, bad)).isFalse();
            assertThat(countUsers(tenant)).isZero();
            assertThat(lastRunStatus()).isEqualTo("FAILED");
            assertThat(lastRunError()).contains("1 yêu cầu").doesNotContain("duplicate key");
        } finally {
            // Gỡ yêu cầu lỗi khỏi hàng chờ tạo hồ sơ để các lần chạy sau của lượt test không còn FAILED mãi.
            markProvisionedByOwner(tenant, bad);
        }
    }

    // ---------------------------------------------------------------- công cụ

    private UUID completedCreate(UUID tenant, String username, String displayName, UUID sub) {
        UUID id = asUser(tenant, () -> service.requestCreate(username, username + "@x.vn", displayName))
                .requireId();
        asOperator(() -> {
            operator.claim(id);
            operator.complete(id, sub);
        });
        return id;
    }

    private boolean provisioned(UUID tenant, UUID id) {
        return Boolean.TRUE.equals(asTenant(
                tenant,
                () -> tx.execute(
                        s -> jdbc.sql("select provisioned_at is not null from plt.account_request where id = :id")
                                .param("id", id)
                                .query(Boolean.class)
                                .single())));
    }

    private long countUsers(UUID tenant) {
        return asTenant(
                tenant,
                () -> tx.execute(s -> jdbc.sql("select count(*) from plt.app_user")
                        .query(Long.class)
                        .single()));
    }

    private String lastRunStatus() {
        return jdbc.sql(
                        "select status from plt.job_run where job_name = 'account-provisioning' order by started_at desc, id desc limit 1")
                .query(String.class)
                .single();
    }

    private String lastRunError() {
        return jdbc.sql(
                        "select coalesce(error_message, '') from plt.job_run where job_name = 'account-provisioning' order by started_at desc, id desc limit 1")
                .query(String.class)
                .single();
    }

    private static void markProvisionedByOwner(UUID tenant, UUID id) {
        MepPostgres.jdbcAs(MepPostgres.OWNER).execute((java.sql.Connection connection) -> {
            connection.setAutoCommit(false);
            try {
                try (var setTenant = connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, tenant.toString());
                    setTenant.execute();
                }
                try (var update = connection.prepareStatement(
                        "update plt.account_request set provisioned_at = now() where id = ?")) {
                    update.setObject(1, id);
                    update.executeUpdate();
                }
                connection.commit();
            } catch (java.sql.SQLException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
            return null;
        });
    }

    private <T> T asUser(UUID tenant, Supplier<T> action) {
        UUID user = UUID.randomUUID();
        return withPrincipal(
                TestPrincipals.user(tenant, user, "platform.account-request:create", "platform.account-request:read"),
                () -> TenantContext.callAs(tenant, user, action::get));
    }

    private void asOperator(Runnable action) {
        withPrincipal(new MepAuthenticationToken(new ServiceClient("mep-ops", OPS)), () -> {
            action.run();
            return null;
        });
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
}
