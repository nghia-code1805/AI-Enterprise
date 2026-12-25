package vn.mep.platform.internal.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;

/**
 * Lõi từ chối khởi động khi role database bỏ qua được Row-Level Security (ADR 0011, 0016). Test chạy guard trên các
 * kết nối: kết nối của ứng dụng ({@code mep_app}, phải qua), superuser của container Testcontainers (phải bị từ chối),
 * và các role thử nghiệm được cấp {@code mep_cross_tenant} (role {@code BYPASSRLS}) trực tiếp hoặc gián tiếp: role
 * đó tự nó không bỏ qua RLS nhưng {@code SET ROLE} hay thừa hưởng là đủ để vượt cách ly tenant.
 * <p>
 * Role là đối tượng của cả cụm PostgreSQL chứ không riêng database, nên mỗi test tạo role tên duy nhất rồi xóa trong
 * {@code finally}.
 */
@MepIntegrationTest
class DatabaseRoleGuardIT {

    @Autowired
    JdbcClient applicationJdbc;

    @Autowired
    ApplicationContext context;

    @Test
    void guardAcceptsApplicationRole() {
        DatabaseRoleGuard guard = new DatabaseRoleGuard(applicationJdbc);

        assertThatCode(guard::verify).doesNotThrowAnyException();
    }

    @Test
    void guardRejectsSuperuser() {
        DatabaseRoleGuard guard = new DatabaseRoleGuard(JdbcClient.create(MepPostgres.jdbcAsSuperuser()));

        assertThatIllegalStateException()
                .isThrownBy(guard::verify)
                .withMessageContaining("'test'")
                .withMessageContaining("BYPASSRLS");
    }

    @Test
    void startupHookRunsTheCheck() {
        DatabaseRoleGuard guard = new DatabaseRoleGuard(JdbcClient.create(MepPostgres.jdbcAsSuperuser()));

        assertThatIllegalStateException().isThrownBy(guard::afterSingletonsInstantiated);
    }

    @Test
    void guardsAreRegisteredAsStartupChecksOfBothPools() {
        assertThat(context.getBeansOfType(DatabaseRoleGuard.class))
                .containsOnlyKeys("databaseRoleGuard")
                .allSatisfy((name, guard) -> assertThat(guard).isInstanceOf(SmartInitializingSingleton.class));
        assertThat(context.getBean(ReportingRoleGuard.class)).isInstanceOf(SmartInitializingSingleton.class);
    }

    @Test
    void guardRejectsRoleGrantedTheCrossTenantRole() {
        String probe = probeName("direct");
        JdbcTemplate admin = MepPostgres.jdbcAsSuperuser();
        try {
            createLoginRole(admin, probe);
            admin.execute("grant mep_cross_tenant to " + probe);

            DatabaseRoleGuard guard = guardAs(probe);

            assertThatIllegalStateException()
                    .isThrownBy(guard::verify)
                    .withMessageContaining("'" + probe + "'")
                    .withMessageContaining("'mep_cross_tenant'");
        } finally {
            dropRoles(admin, probe);
        }
    }

    /** Thành viên gián tiếp (qua một role trung gian) cũng bị từ chối: {@code pg_has_role(…, 'MEMBER')} đi theo chuỗi. */
    @Test
    void guardRejectsIndirectMembershipOfTheCrossTenantRole() {
        String probe = probeName("indirect");
        String bridge = probeName("bridge");
        JdbcTemplate admin = MepPostgres.jdbcAsSuperuser();
        try {
            createLoginRole(admin, probe);
            admin.execute("create role " + bridge + " nologin");
            admin.execute("grant mep_cross_tenant to " + bridge);
            admin.execute("grant " + bridge + " to " + probe);

            DatabaseRoleGuard guard = guardAs(probe);

            assertThatIllegalStateException().isThrownBy(guard::verify).withMessageContaining("'mep_cross_tenant'");
        } finally {
            dropRoles(admin, probe, bridge);
        }
    }

    /**
     * Cấp kiểu của {@code mep_owner}: không thừa hưởng quyền ({@code inherit false}) nhưng được {@code SET ROLE}. Vẫn là
     * đường vượt cách ly, nên ứng dụng không được kết nối bằng role như vậy.
     */
    @Test
    void guardRejectsMembershipThatOnlyAllowsSetRole() {
        String probe = probeName("setrole");
        JdbcTemplate admin = MepPostgres.jdbcAsSuperuser();
        try {
            createLoginRole(admin, probe);
            admin.execute("grant mep_cross_tenant to " + probe + " with inherit false, set true");

            DatabaseRoleGuard guard = guardAs(probe);

            assertThatIllegalStateException().isThrownBy(guard::verify).withMessageContaining("'mep_cross_tenant'");
        } finally {
            dropRoles(admin, probe);
        }
    }

    /** Thành viên của role không bỏ qua RLS (như {@code mep_readonly}) thì không bị báo nhầm. */
    @Test
    void guardAcceptsMembershipOfRolesThatDoNotBypassRls() {
        String probe = probeName("readonly");
        JdbcTemplate admin = MepPostgres.jdbcAsSuperuser();
        try {
            createLoginRole(admin, probe);
            admin.execute("grant mep_readonly to " + probe);

            DatabaseRoleGuard guard = guardAs(probe);

            assertThatCode(guard::verify).doesNotThrowAnyException();
        } finally {
            dropRoles(admin, probe);
        }
    }

    private static DatabaseRoleGuard guardAs(String role) {
        return new DatabaseRoleGuard(JdbcClient.create(MepPostgres.jdbcAs(role)));
    }

    /** Tên role thử nghiệm duy nhất (chữ thường và số, nên không cần trích dẫn trong SQL). */
    private static String probeName(String purpose) {
        return "guard_probe_" + purpose + "_"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    /**
     * Role đăng nhập có mật khẩu trùng tên, như quy ước role của test ({@link MepPostgres#jdbcAs}). Cấp {@code CONNECT}
     * riêng vì PUBLIC đã bị thu quyền này (03-cross-tenant.sql): thiếu nó thì test thất bại ở bước kết nối chứ chưa tới guard.
     */
    private static void createLoginRole(JdbcTemplate admin, String role) {
        admin.execute("create role " + role + " login password '" + role
                + "' nosuperuser nocreatedb nocreaterole nobypassrls");
        String database = admin.queryForObject("select current_database()", String.class);
        admin.execute("grant connect on database \"" + database + "\" to " + role);
    }

    /**
     * Xóa role thử nghiệm. {@code drop owned by} trước để thu quyền riêng của role (CONNECT trên database): còn quyền thì
     * {@code drop role} bị từ chối vì đối tượng phụ thuộc. Role chưa tạo được (test hỏng giữa chừng) thì bỏ qua.
     */
    private static void dropRoles(JdbcTemplate admin, String... roles) {
        for (String role : roles) {
            boolean exists = Boolean.TRUE.equals(admin.queryForObject(
                    "select exists (select from pg_roles where rolname = ?)", Boolean.class, role));
            if (exists) {
                admin.execute("drop owned by " + role);
                admin.execute("drop role " + role);
            }
        }
    }
}
