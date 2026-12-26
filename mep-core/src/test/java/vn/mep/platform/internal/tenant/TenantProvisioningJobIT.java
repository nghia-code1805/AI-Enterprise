package vn.mep.platform.internal.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.iam.DefaultRoleTemplates;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.PermissionResolver;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepWorkerIntegrationTest;

/**
 * Khởi tạo tenant mới ở worker (ADR 0021): job {@code tenant-provisioning} tạo mười ba vai trò mẫu, hồ sơ và vai trò Quản
 * trị doanh nghiệp cho quản trị viên đầu tiên rồi đặt {@code provisioned_at}; chạy lại không làm gì; lỗi một tenant không
 * chặn tenant khác; tenant tạm ngưng không được khởi tạo. Gọi thẳng {@code run()} (lịch tắt trong test).
 */
@MepWorkerIntegrationTest
class TenantProvisioningJobIT {

    private static final Set<String> OPERATOR = Set.of("operator.tenant:create", "operator.tenant:update");

    @Autowired
    TenantProvisioningJob job;

    @Autowired
    TenantOperatorService service;

    @Autowired
    PermissionResolver permissions;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Test
    void newTenantGetsEveryTemplateRoleAndItsFirstAdministratorIsGrantedTheAdminPermissions() {
        UUID admin = UUID.randomUUID();
        UUID tenant = register(admin, "Chị Hoa");

        job.run();

        assertThat(roleNames(tenant))
                .hasSize(DefaultRoleTemplates.ALL.size())
                .contains(DefaultRoleTemplates.ENTERPRISE_ADMIN, "Giám đốc");
        assertThat(provisioned(tenant)).isTrue();
        Long finRcvRules = asTenant(
                tenant,
                () -> tx.execute(s -> jdbc.sql("select count(*) from acc.posting_rule where event_code = 'FIN-RCV'")
                        .query(Long.class)
                        .single()));
        assertThat(finRcvRules)
                .as("khởi tạo tenant nạp quy tắc hạch toán mặc định qua TenantInitializer (ADR 0035)")
                .isEqualTo(1L);
        List<String> flows = asTenant(
                tenant, () -> tx.execute(s -> jdbc.sql("""
                                select f.doc_type || ':' || string_agg(r.name, '>' order by l.level_no)
                                from plt.approval_flow f
                                join plt.approval_flow_level l on l.flow_id = f.id
                                join plt.role r on r.id = l.role_id
                                group by f.doc_type order by f.doc_type
                                """).query(String.class).list()));
        assertThat(flows)
                .as("luồng duyệt mẫu của đơn bán, đơn bán ngoại lệ, bảng lương, báo giá, kiểm kê và xuất vượt định mức")
                .containsExactly(
                        "PAYROLL:Trưởng phòng nhân sự>Giám đốc",
                        "QUOTATION:Trưởng phòng kinh doanh",
                        "SALES_ORDER:Trưởng phòng kinh doanh",
                        "SALES_ORDER_EXCEPTION:Trưởng phòng kinh doanh>Giám đốc",
                        "STOCK_COUNT:Kế toán trưởng>Giám đốc",
                        "STOCK_ISSUE_OVER_NORM:Giám đốc>Thủ kho");
        String displayName = asTenant(
                tenant,
                () -> tx.execute(s -> jdbc.sql("select display_name from plt.app_user where id = :id")
                        .param("id", admin)
                        .query(String.class)
                        .single()));
        assertThat(displayName).isEqualTo("Chị Hoa");
        List<String> granted = TenantContext.callAs(
                tenant,
                admin,
                () -> permissions.grantsOf(tenant, admin).stream()
                        .map(PermissionGrant::permission)
                        .sorted()
                        .toList());
        assertThat(granted).contains("platform.user-role:create", "platform.role:create", "platform.user:create");
        assertThat(granted)
                .as("quản trị doanh nghiệp không duyệt chứng từ nghiệp vụ")
                .noneMatch(p -> p.endsWith(":approve"));
    }

    @Test
    void secondRunDoesNothingAndTenantWithoutAdminHasNoUsers() {
        UUID tenant = register(null, null);

        job.run();
        job.run();

        assertThat(roleNames(tenant)).hasSize(DefaultRoleTemplates.ALL.size());
        Long users = asTenant(
                tenant,
                () -> tx.execute(s -> jdbc.sql("select count(*) from plt.app_user")
                        .query(Long.class)
                        .single()));
        assertThat(users).isZero();
        assertThat(lastRun().status()).isEqualTo("SUCCEEDED");
        assertThat(lastRun().processed())
                .as("lần chạy sau không còn tenant nào để khởi tạo")
                .isZero();
    }

    @Test
    void suspendedTenantIsLeftAlone() {
        UUID tenant = register(null, null);
        as(() -> service.suspend(tenant, "Nợ phí"));

        job.run();

        assertThat(provisioned(tenant)).isFalse();
        assertThat(roleNames(tenant)).isEmpty();
    }

    @Test
    void oneFailingTenantDoesNotStopTheOthersAndIsReportedAsFailedRun() {
        UUID sharedAccount = UUID.randomUUID();
        UUID first = register(sharedAccount, "Người một");
        // Cùng tài khoản Keycloak cho hai tenant: id hồ sơ là khóa chính toàn bảng nên tenant thứ hai không tạo được hồ
        // sơ.
        UUID second = register(sharedAccount, "Người hai");
        UUID third = register(null, null);

        try {
            job.run();

            assertThat(provisioned(first)).isTrue();
            assertThat(provisioned(second))
                    .as("tenant lỗi giữ nguyên chưa khởi tạo, không ghi dở")
                    .isFalse();
            assertThat(roleNames(second))
                    .as("transaction của tenant lỗi được hoàn tác")
                    .isEmpty();
            assertThat(provisioned(third))
                    .as("tenant sau tenant lỗi vẫn được khởi tạo")
                    .isTrue();
            assertThat(lastRun().status()).isEqualTo("FAILED");
            assertThat(lastRun().error()).contains("1 tenant khởi tạo lỗi").doesNotContain("duplicate key");
        } finally {
            as(() -> service.suspend(second, "Dọn test: tránh làm hỏng các lần chạy sau"));
        }
    }

    // ---------------------------------------------------------------- công cụ

    private UUID register(UUID adminId, String adminName) {
        String code = "p-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return as(() -> service.register(code, "Công ty " + code, null, adminId, adminName));
    }

    private List<String> roleNames(UUID tenant) {
        return asTenant(
                tenant,
                () -> tx.execute(s -> jdbc.sql("select name from plt.role order by name")
                        .query(String.class)
                        .list()));
    }

    private boolean provisioned(UUID tenant) {
        return Boolean.TRUE.equals(asTenant(
                tenant,
                () -> tx.execute(s -> jdbc.sql("select provisioned_at is not null from plt.tenant where id = :id")
                        .param("id", tenant)
                        .query(Boolean.class)
                        .single())));
    }

    private record Run(String status, long processed, String error) {}

    private Run lastRun() {
        return jdbc.sql("""
                        select status, coalesce(processed_count, 0) as processed, coalesce(error_message, '') as error
                        from plt.job_run where job_name = 'tenant-provisioning'
                        order by started_at desc, id desc limit 1
                        """)
                .query((rs, n) -> new Run(rs.getString("status"), rs.getLong("processed"), rs.getString("error")))
                .single();
    }

    private static <T> T as(Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new MepAuthenticationToken(new ServiceClient("mep-ops", OPERATOR)));
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
