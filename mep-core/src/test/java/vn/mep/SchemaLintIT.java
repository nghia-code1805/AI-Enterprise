package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static vn.mep.testsupport.MepSchemas.MODULE_SCHEMAS;
import static vn.mep.testsupport.schemalint.LintRule.CROSS_SCHEMA_FOREIGN_KEY;
import static vn.mep.testsupport.schemalint.LintRule.DOCUMENT_LINE_WITHOUT_GUARD_TRIGGER;
import static vn.mep.testsupport.schemalint.LintRule.DOCUMENT_TABLE_WITHOUT_GUARD_TRIGGER;
import static vn.mep.testsupport.schemalint.LintRule.ENUM_TYPE;
import static vn.mep.testsupport.schemalint.LintRule.FLOATING_POINT_OR_MONEY_COLUMN;
import static vn.mep.testsupport.schemalint.LintRule.FOREIGN_KEY_WITHOUT_INDEX;
import static vn.mep.testsupport.schemalint.LintRule.GLOBAL_TABLE_WITHOUT_MARKER;
import static vn.mep.testsupport.schemalint.LintRule.MATERIALIZED_VIEW;
import static vn.mep.testsupport.schemalint.LintRule.NUMERIC_WITHOUT_PRECISION;
import static vn.mep.testsupport.schemalint.LintRule.PRIMARY_KEY_NOT_ID_UUID;
import static vn.mep.testsupport.schemalint.LintRule.RLS_NOT_ENABLED;
import static vn.mep.testsupport.schemalint.LintRule.RLS_NOT_FORCED;
import static vn.mep.testsupport.schemalint.LintRule.SECURITY_DEFINER_EXECUTABLE_BY_PUBLIC;
import static vn.mep.testsupport.schemalint.LintRule.SECURITY_DEFINER_WITHOUT_SEARCH_PATH;
import static vn.mep.testsupport.schemalint.LintRule.SECURITY_DEFINER_WRONG_OWNER;
import static vn.mep.testsupport.schemalint.LintRule.TABLE_COMMENT_MISSING;
import static vn.mep.testsupport.schemalint.LintRule.TENANT_FOREIGN_KEY_NOT_COMPOSITE;
import static vn.mep.testsupport.schemalint.LintRule.TENANT_ID_NOT_UUID_NOT_NULL;
import static vn.mep.testsupport.schemalint.LintRule.TENANT_POLICY_MISSING;
import static vn.mep.testsupport.schemalint.LintRule.TENANT_POLICY_WEAKENED;
import static vn.mep.testsupport.schemalint.LintRule.TIMESTAMP_WITHOUT_TIME_ZONE;
import static vn.mep.testsupport.schemalint.LintRule.VIEW_GRANTED_TO_APP;
import static vn.mep.testsupport.schemalint.LintRule.VIEW_OUTSIDE_BI;
import static vn.mep.testsupport.schemalint.LintRule.VIEW_WITHOUT_SECURITY_INVOKER;
import static vn.mep.testsupport.schemalint.LintRule.VIEW_WITHOUT_TENANT_ID;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.schemalint.LintRule;
import vn.mep.testsupport.schemalint.SchemaLinter;
import vn.mep.testsupport.schemalint.SchemaViolation;

/**
 * Biến quy ước bảng thành chốt chặn của build: mọi bảng đã migrate phải đúng quy ước (khóa chính {@code id uuid},
 * RLS đủ bộ cho bảng có {@code tenant_id}, không dấu phẩy động, không {@code timestamp} trần, không khóa ngoại chéo
 * schema…). Bộ kiểm đọc catalog PostgreSQL ({@link SchemaLinter}) và được tự kiểm trên hai fixture: một schema sai
 * phải bắt đủ từng luật, một schema đúng không được bị báo gì. Tự bỏ qua khi máy không có Docker.
 */
@MepIntegrationTest
class SchemaLintIT {

    private static final String TEST_SCHEMA = "tst";
    private static final Map<String, String> EXEMPT_TABLES = Map.of(
            "plt.flyway_schema_history",
            "Bảng lịch sử do Flyway tự tạo",
            "plt.shedlock",
            "ShedLock cần khóa chính name (tên job), đọc ghi bảng theo tên cột cố định không theo id uuid, và hai cột"
                    + " thời điểm kiểu timestamp ghi bằng timezone('utc', CURRENT_TIMESTAMP) (không phải timestamptz, để so sánh không"
                    + " đổi theo múi giờ của phiên)");

    @Test
    void everyMigratedTableFollowsTheConventions() {
        List<String> schemas = new ArrayList<>(MODULE_SCHEMAS);
        schemas.add(TEST_SCHEMA);

        List<SchemaViolation> violations =
                new SchemaLinter(MepPostgres.jdbcAs(MepPostgres.OWNER)).lint(schemas, EXEMPT_TABLES);

        assertThat(violations)
                .withFailMessage(() -> "Có %d vi phạm quy ước bảng (docs/db/quy-uoc.md):%n%s"
                        .formatted(violations.size(), lines(violations)))
                .isEmpty();
    }

    @Test
    void linterReportsEveryRuleOnTheBadFixture() throws SQLException {
        List<SchemaViolation> violations = lintFixture("db/lint/bad-conventions.sql", "lint_bad");

        assertThat(violations)
                .extracting(SchemaViolation::rule, SchemaViolation::object)
                .contains(
                        tuple(PRIMARY_KEY_NOT_ID_UUID, "lint_bad.pk_not_uuid"),
                        tuple(TABLE_COMMENT_MISSING, "lint_bad.no_comment"),
                        tuple(GLOBAL_TABLE_WITHOUT_MARKER, "lint_bad.global_without_marker"),
                        tuple(TENANT_ID_NOT_UUID_NOT_NULL, "lint_bad.tenant_id_text.tenant_id"),
                        tuple(TENANT_ID_NOT_UUID_NOT_NULL, "lint_bad.tenant_id_nullable.tenant_id"),
                        tuple(RLS_NOT_ENABLED, "lint_bad.rls_disabled"),
                        tuple(RLS_NOT_FORCED, "lint_bad.rls_not_forced"),
                        tuple(TENANT_POLICY_MISSING, "lint_bad.policy_missing"),
                        tuple(TENANT_POLICY_MISSING, "lint_bad.policy_weak_check"),
                        tuple(TENANT_POLICY_WEAKENED, "lint_bad.policy_weak_check"),
                        tuple(TENANT_POLICY_MISSING, "lint_bad.policy_or_true"),
                        tuple(TENANT_POLICY_WEAKENED, "lint_bad.policy_or_true"),
                        tuple(TENANT_POLICY_WEAKENED, "lint_bad.policy_extra_permissive"),
                        tuple(TENANT_POLICY_MISSING, "lint_bad.policy_restrictive_only"),
                        tuple(TENANT_POLICY_MISSING, "lint_bad.policy_role_only"),
                        tuple(TENANT_POLICY_WEAKENED, "lint_bad.policy_role_only"),
                        tuple(TENANT_POLICY_MISSING, "lint_bad.policy_wrong_column"),
                        tuple(TENANT_POLICY_WEAKENED, "lint_bad.policy_wrong_column"),
                        tuple(FLOATING_POINT_OR_MONEY_COLUMN, "lint_bad.float_column.ratio"),
                        tuple(FLOATING_POINT_OR_MONEY_COLUMN, "lint_bad.float_column.weight"),
                        tuple(FLOATING_POINT_OR_MONEY_COLUMN, "lint_bad.float_column.price"),
                        tuple(NUMERIC_WITHOUT_PRECISION, "lint_bad.unbounded_numeric.amount"),
                        tuple(TIMESTAMP_WITHOUT_TIME_ZONE, "lint_bad.naive_timestamp.created_at"),
                        tuple(CROSS_SCHEMA_FOREIGN_KEY, "lint_bad.cross_schema_fk"),
                        tuple(FOREIGN_KEY_WITHOUT_INDEX, "lint_bad.fk_without_index"),
                        tuple(TENANT_FOREIGN_KEY_NOT_COMPOSITE, "lint_bad.tenant_fk_single_column"),
                        tuple(TENANT_FOREIGN_KEY_NOT_COMPOSITE, "lint_bad.tenant_fk_wrong_pairing"),
                        tuple(RLS_NOT_ENABLED, "lint_bad.part_child_bare"),
                        tuple(RLS_NOT_FORCED, "lint_bad.part_child_bare"),
                        tuple(TENANT_POLICY_MISSING, "lint_bad.part_child_bare"),
                        tuple(RLS_NOT_FORCED, "lint_bad.part_child_not_forced"),
                        tuple(TENANT_POLICY_MISSING, "lint_bad.part_child_no_policy"),
                        tuple(TENANT_POLICY_WEAKENED, "lint_bad.part_child_extra_permissive"),
                        tuple(ENUM_TYPE, "lint_bad.doc_status"),
                        tuple(SECURITY_DEFINER_WITHOUT_SEARCH_PATH, "lint_bad.definer_without_search_path"),
                        tuple(SECURITY_DEFINER_WITHOUT_SEARCH_PATH, "lint_bad.definer_weak_search_path"),
                        tuple(SECURITY_DEFINER_EXECUTABLE_BY_PUBLIC, "lint_bad.definer_default_acl"),
                        tuple(SECURITY_DEFINER_EXECUTABLE_BY_PUBLIC, "lint_bad.definer_granted_to_public"),
                        tuple(SECURITY_DEFINER_WRONG_OWNER, "lint_bad.definer_wrong_owner"),
                        tuple(DOCUMENT_TABLE_WITHOUT_GUARD_TRIGGER, "lint_bad.doc_unguarded"),
                        tuple(DOCUMENT_LINE_WITHOUT_GUARD_TRIGGER, "lint_bad.doc_line_unguarded"),
                        tuple(DOCUMENT_LINE_WITHOUT_GUARD_TRIGGER, "lint_bad.doc_line_wrong_header"),
                        tuple(MATERIALIZED_VIEW, "lint_bad.report_snapshot"));
        assertThat(violations)
                .filteredOn(violation -> violation.rule() == DOCUMENT_TABLE_WITHOUT_GUARD_TRIGGER)
                .extracting(SchemaViolation::detail)
                .hasSize(3)
                .anySatisfy(detail -> assertThat(detail).contains("plt.forbid_delete_unless_draft()"))
                .anySatisfy(detail -> assertThat(detail).contains("plt.forbid_change_when_posted()"))
                .anySatisfy(detail -> assertThat(detail).contains("plt.forbid_status_regression()"));
        assertThat(violations).extracting(SchemaViolation::rule).containsAll(Arrays.asList(LintRule.values()));
    }

    /**
     * Ba luật hàm {@code SECURITY DEFINER} bắt đúng hàm vi phạm luật đó và không báo nhầm: hàm chỉ sai một mặt chỉ bị báo
     * một luật, hàm sai cả ba bị báo cả ba, hàm {@code security invoker} (không search_path, PUBLIC còn execute) không bị
     * báo luật nào, và mỗi luật nói rõ điều sai (search_path hiện tại, chủ hiện tại).
     */
    @Test
    void definerFunctionRulesFlagOnlyUnsafeSecurityDefinerFunctions() throws SQLException {
        List<SchemaViolation> violations = lintFixture("db/lint/bad-conventions.sql", "lint_bad");

        assertThat(violationsOf(violations, SECURITY_DEFINER_WITHOUT_SEARCH_PATH))
                .containsExactlyInAnyOrder(
                        "lint_bad.definer_without_search_path",
                        "lint_bad.definer_weak_search_path",
                        "lint_bad.definer_everything_wrong");
        assertThat(violationsOf(violations, SECURITY_DEFINER_EXECUTABLE_BY_PUBLIC))
                .containsExactlyInAnyOrder(
                        "lint_bad.definer_default_acl",
                        "lint_bad.definer_granted_to_public",
                        "lint_bad.definer_everything_wrong");
        assertThat(violationsOf(violations, SECURITY_DEFINER_WRONG_OWNER))
                .containsExactlyInAnyOrder("lint_bad.definer_wrong_owner", "lint_bad.definer_everything_wrong");
        assertThat(violations)
                .extracting(SchemaViolation::object)
                .noneMatch(object -> object.equals("lint_bad.invoker_unprotected"));
        assertThat(violations)
                .filteredOn(violation -> violation.rule() == SECURITY_DEFINER_WITHOUT_SEARCH_PATH
                        && violation.object().equals("lint_bad.definer_weak_search_path"))
                .singleElement()
                .satisfies(violation -> assertThat(violation.detail()).contains("search_path=public"));
        assertThat(violations)
                .filteredOn(violation -> violation.rule() == SECURITY_DEFINER_WRONG_OWNER
                        && violation.object().equals("lint_bad.definer_wrong_owner"))
                .singleElement()
                .satisfies(violation -> assertThat(violation.detail()).contains("mep_owner"));
    }

    /** Bốn luật của view (ADR 0060) bắt đúng view vi phạm luật đó, và view đủ điều kiện chỉ sai chỗ nằm ngoài {@code bi}. */
    @Test
    void viewRulesFlagOnlyTheViewsThatBreakThem() throws SQLException {
        List<SchemaViolation> violations = lintFixture("db/lint/bad-conventions.sql", "lint_bad");

        assertThat(violationsOf(violations, VIEW_OUTSIDE_BI))
                .containsExactlyInAnyOrder(
                        "lint_bad.view_ok_but_misplaced",
                        "lint_bad.view_owner_rights",
                        "lint_bad.view_without_tenant",
                        "lint_bad.view_for_app");
        assertThat(violationsOf(violations, VIEW_WITHOUT_SECURITY_INVOKER))
                .containsExactly("lint_bad.view_owner_rights");
        assertThat(violationsOf(violations, VIEW_WITHOUT_TENANT_ID)).containsExactly("lint_bad.view_without_tenant");
        assertThat(violationsOf(violations, VIEW_GRANTED_TO_APP)).containsExactly("lint_bad.view_for_app");
    }

    private static List<String> violationsOf(List<SchemaViolation> violations, LintRule rule) {
        return violations.stream()
                .filter(violation -> violation.rule() == rule)
                .map(SchemaViolation::object)
                .toList();
    }

    /**
     * Ranh giới giữa hai luật policy: policy chuẩn cạnh một policy lỏng thì chỉ báo policy lỏng (và gọi đúng tên nó);
     * policy restrictive không bị coi là policy lỏng.
     */
    @Test
    void policyRulesTellMissingFromWeakenedPolicies() throws SQLException {
        List<SchemaViolation> violations = lintFixture("db/lint/bad-conventions.sql", "lint_bad");

        assertThat(violations)
                .extracting(SchemaViolation::rule, SchemaViolation::object)
                .doesNotContain(
                        tuple(TENANT_POLICY_MISSING, "lint_bad.policy_extra_permissive"),
                        tuple(TENANT_POLICY_WEAKENED, "lint_bad.policy_restrictive_only"),
                        tuple(TENANT_POLICY_WEAKENED, "lint_bad.policy_missing"));
        assertThat(violations)
                .filteredOn(violation -> violation.rule() == TENANT_POLICY_WEAKENED
                        && violation.object().equals("lint_bad.policy_extra_permissive"))
                .singleElement()
                .satisfies(violation -> assertThat(violation.detail())
                        .contains("policy_extra_permissive_select_all")
                        .doesNotContain("policy_extra_permissive_tenant_isolation"));
    }

    /**
     * PostgreSQL không áp policy của bảng cha khi truy cập thẳng partition con, nên bốn luật RLS xét cả partition con
     * (mỗi con tự phải đủ bộ); bảng cha hợp lệ không bị báo, và các luật khác (comment, khóa chính…) không xét
     * partition con.
     */
    @Test
    void rlsRulesCoverPartitionChildrenButOtherRulesDoNot() throws SQLException {
        List<SchemaViolation> violations = lintFixture("db/lint/bad-conventions.sql", "lint_bad");

        assertThat(violations)
                .extracting(SchemaViolation::rule, SchemaViolation::object)
                .doesNotContain(
                        tuple(RLS_NOT_ENABLED, "lint_bad.part_child_not_forced"),
                        tuple(TENANT_POLICY_MISSING, "lint_bad.part_child_not_forced"),
                        tuple(RLS_NOT_ENABLED, "lint_bad.part_child_no_policy"),
                        tuple(RLS_NOT_FORCED, "lint_bad.part_child_no_policy"),
                        tuple(TENANT_POLICY_MISSING, "lint_bad.part_child_extra_permissive"),
                        tuple(TABLE_COMMENT_MISSING, "lint_bad.part_child_bare"));
        assertThat(violations)
                .extracting(SchemaViolation::object)
                .noneMatch(object -> object.startsWith("lint_bad.part_parent"));
        assertThat(violations)
                .filteredOn(violation -> violation.object().startsWith("lint_bad.part_child_"))
                .extracting(SchemaViolation::rule)
                .containsOnly(RLS_NOT_ENABLED, RLS_NOT_FORCED, TENANT_POLICY_MISSING, TENANT_POLICY_WEAKENED);
    }

    /**
     * Luật khóa ghép chỉ bắt đúng ca nó định bắt: khóa ngoại một cột giữa hai bảng tenant cùng schema (kể cả khi tenant_id
     * của hai bên có nhưng không ghép cặp với nhau) bị báo kèm tên ràng buộc; khóa ghép đúng, khóa ngoại sang bảng dùng chung
     * (không có tenant_id) và khóa ngoại chéo schema (đã có luật riêng) không bị báo luật này.
     */
    @Test
    void compositeForeignKeyRuleFlagsOnlyUnpairedTenantForeignKeys() throws SQLException {
        List<SchemaViolation> violations = lintFixture("db/lint/bad-conventions.sql", "lint_bad");

        assertThat(violations)
                .filteredOn(violation -> violation.rule() == TENANT_FOREIGN_KEY_NOT_COMPOSITE)
                .extracting(SchemaViolation::object)
                .containsExactlyInAnyOrder("lint_bad.tenant_fk_single_column", "lint_bad.tenant_fk_wrong_pairing");
        assertThat(violations)
                .filteredOn(violation -> violation.rule() == TENANT_FOREIGN_KEY_NOT_COMPOSITE
                        && violation.object().equals("lint_bad.tenant_fk_single_column"))
                .singleElement()
                .satisfies(violation -> assertThat(violation.detail())
                        .contains("tenant_fk_single_column_parent_fk")
                        .contains("lint_bad.parent"));
    }

    @Test
    void linterAcceptsTheGoodFixture() throws SQLException {
        List<SchemaViolation> violations = lintFixture("db/lint/good-conventions.sql", "lint_good");

        assertThat(violations)
                .withFailMessage(() -> "Fixture đúng quy ước mà bị báo %d vi phạm:%n%s"
                        .formatted(violations.size(), lines(violations)))
                .isEmpty();
    }

    /**
     * Chạy script fixture trên một kết nối {@code mep_owner} riêng, tắt autocommit, lint schema của fixture trên
     * đúng kết nối đó (dữ liệu chưa commit chỉ thấy được ở đây) rồi rollback: fixture không để lại gì trong database
     * dùng chung.
     */
    private List<SchemaViolation> lintFixture(String script, String schema) throws SQLException {
        try (Connection connection =
                DriverManager.getConnection(MepPostgres.jdbcUrl(), MepPostgres.OWNER, MepPostgres.OWNER)) {
            connection.setAutoCommit(false);
            try {
                new ResourceDatabasePopulator(false, false, "UTF-8", new ClassPathResource(script))
                        .populate(connection);
                JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                return new SchemaLinter(jdbc).lint(List.of(schema), Map.of());
            } finally {
                connection.rollback();
            }
        }
    }

    private static String lines(List<SchemaViolation> violations) {
        return violations.stream()
                .map(violation -> "  " + violation)
                .collect(Collectors.joining(System.lineSeparator()));
    }
}
