package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.iam.DefaultRoleTemplates;
import vn.mep.testsupport.MepIntegrationTest;

/**
 * Danh mục quyền {@code plt.permission} khớp code (ADR 0020): mọi mã quyền viết trong {@code hasAuthority('…')} của code
 * chính và trong quyền cấu hình sẵn của profile {@code dev} phải có trong danh mục, để quyền không bị cấp cho một mã mà
 * không service nào kiểm (hoặc ngược lại, service kiểm một mã mà không vai trò nào giao được). Mẫu mã và tám hành động do
 * ràng buộc của bảng giữ, {@code DatabasePermissionResolverIT} kiểm chúng.
 * <p>
 * Đọc nguồn từ {@code src/main}: failsafe chạy với thư mục làm việc là thư mục của {@code mep-core}. Mã của lớp mẫu test
 * ({@code tst.*}) không thuộc danh mục thật nên không nằm trong phạm vi.
 */
@MepIntegrationTest
class PermissionCatalogIT {

    private static final String OPERATOR_PREFIX = "operator.";
    private static final Set<String> INTEGRATION = Set.of("integration.callback:write", "integration.time-punch:write");
    private static final Pattern HAS_AUTHORITY = Pattern.compile("hasAuthority\\('([^']+)'\\)");
    private static final Pattern PERMISSION_CODE = Pattern.compile("^\\s*-\\s+([a-z]+\\.[a-z-]+:[a-z]+)\\s*$");

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Test
    void everyMasterDataPermissionOfTheRoleTemplatesIsInTheCatalog() {
        Set<String> granted = new TreeSet<>();
        for (DefaultRoleTemplates.Template template : DefaultRoleTemplates.ALL) {
            template.permissions().stream()
                    .filter(code -> code.startsWith("masterdata.") || code.startsWith("accounting.account:"))
                    .forEach(granted::add);
        }

        assertThat(granted).isNotEmpty();
        assertThat(catalog()).containsAll(granted);
    }

    @Test
    void everyAuthorityCheckedInMainCodeIsInTheCatalog() throws IOException {
        Set<String> inCode = authoritiesInMainCode();
        inCode.removeIf(code -> code.startsWith(OPERATOR_PREFIX) || INTEGRATION.contains(code));

        assertThat(catalog()).containsAll(inCode);
    }

    /**
     * Quyền của bên vận hành SaaS ({@code operator.*}, ADR 0021) nằm ngoài danh mục: chỉ client dịch vụ khai ở
     * {@code mep.security.service-clients} giữ được. Nếu chúng vào {@code plt.permission} thì vai trò của tenant giao được
     * chúng và quản trị doanh nghiệp tự tạo được tenant khác.
     */
    @Test
    void operatorAuthoritiesAreCheckedInCodeButNeverInTheCatalog() throws IOException {
        Set<String> operator = authoritiesInMainCode();
        operator.removeIf(code -> !code.startsWith(OPERATOR_PREFIX));

        assertThat(operator)
                .contains(
                        "operator.tenant:create",
                        "operator.tenant:update",
                        "operator.legal-param:create",
                        "operator.account-request:read",
                        "operator.account-request:process",
                        "operator.outbox-event:read",
                        "operator.outbox-event:update");
        assertThat(catalog()).noneMatch(code -> code.startsWith(OPERATOR_PREFIX));
    }

    /** Ghi kết quả tích hợp và lượt quẹt của máy chỉ là việc của gateway (ADR 0049, 0062): vai trò của tenant không giữ được. */
    @Test
    void integrationAuthoritiesAreNeverInTheCatalog() throws IOException {
        assertThat(authoritiesInMainCode()).containsAll(INTEGRATION);
        assertThat(catalog()).doesNotContainAnyElementsOf(INTEGRATION);
    }

    private static Set<String> authoritiesInMainCode() throws IOException {
        Set<String> inCode = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Matcher matcher = HAS_AUTHORITY.matcher(Files.readString(file));
                while (matcher.find()) {
                    inCode.add(matcher.group(1));
                }
            }
        }
        return inCode;
    }

    @Test
    void everyGrantInDevProfileIsInTheCatalog() throws IOException {
        List<String> lines = Files.readAllLines(Path.of("src/main/resources/application-dev.yml"));
        Set<String> granted = new TreeSet<>();
        for (String line : lines) {
            Matcher matcher = PERMISSION_CODE.matcher(line);
            if (matcher.matches()) {
                granted.add(matcher.group(1));
            }
        }

        assertThat(granted).isNotEmpty();
        assertThat(catalog()).containsAll(granted);
    }

    @Test
    void sensitivePermissionsOfSpecSectionTenOneAreMarked() {
        assertThat(codes("select code from plt.permission where sensitive"))
                .contains(
                        "hr.salary:read",
                        "inventory.cost:read",
                        "purchasing.price:read",
                        "masterdata.supplier-bank-account:update",
                        "accounting.period:reopen");
    }

    /**
     * Tham số pháp lý dùng chung mọi tenant nên tenant chỉ đọc (ADR 0027): quyền sửa không còn ở danh mục, nếu không vai trò của
     * một tenant đổi được luật của mọi tenant khác. Thêm dòng là việc của bên vận hành ({@code operator.legal-param:create}).
     */
    @Test
    void legalParamsAreReadOnlyForTenants() {
        assertThat(catalog()).contains("platform.legal-param:read").doesNotContain("platform.legal-param:update");
    }

    private Set<String> catalog() {
        return codes("select code from plt.permission");
    }

    private Set<String> codes(String sql) {
        List<String> rows = asTenant(
                TENANT_A,
                () -> tx.execute(status -> jdbc.sql(sql).query(String.class).list()));
        Set<String> sorted = new TreeSet<>();
        if (rows != null) {
            sorted.addAll(rows);
        }
        return sorted;
    }
}
