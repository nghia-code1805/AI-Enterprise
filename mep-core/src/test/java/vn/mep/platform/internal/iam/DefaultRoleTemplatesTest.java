package vn.mep.platform.internal.iam;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import vn.mep.platform.internal.iam.DefaultRoleTemplates.Template;

/** Mười lăm vai trò mẫu của mục 10.2 và cột "không được làm" của chúng. */
class DefaultRoleTemplatesTest {

    @Test
    void hasTheFifteenRolesOfSpecSectionTenTwoWithUniqueNames() {
        List<String> names =
                DefaultRoleTemplates.ALL.stream().map(Template::name).toList();

        assertThat(names)
                .containsExactly(
                        "Quản trị doanh nghiệp",
                        "Nhân viên bán hàng",
                        "Trưởng phòng kinh doanh",
                        "Nhân viên mua hàng",
                        "Thủ kho",
                        "Quản đốc, kế hoạch",
                        "Nhân viên chất lượng",
                        "Nhân viên bảo trì",
                        "Trạm máy",
                        "Nhân sự",
                        "Trưởng phòng nhân sự",
                        "Kế toán viên",
                        "Kế toán trưởng",
                        "Thủ quỹ",
                        "Giám đốc");
        assertThat(new HashSet<>(names)).hasSameSizeAs(names);
    }

    @Test
    void enterpriseAdministratorNeverApprovesBusinessDocuments() {
        Template admin = DefaultRoleTemplates.ALL.get(0);

        assertThat(admin.permissions()).noneMatch(code -> code.endsWith(":approve"));
        assertThat(admin.permissions()).contains("platform.user-role:create");
    }

    @Test
    void onlyTheDirectorConfirmsDutyExceptions() {
        for (Template template : DefaultRoleTemplates.ALL) {
            boolean confirms = template.permissions().contains("platform.user-role:approve");
            assertThat(confirms).as(template.name()).isEqualTo(DefaultRoleTemplates.DIRECTOR.equals(template.name()));
        }
    }

    @Test
    void noTemplateGrantsBothSidesOfAConflictPair() {
        for (Template template : DefaultRoleTemplates.ALL) {
            Set<String> codes = Set.copyOf(template.permissions());
            assertThat(DutyPairs.conflictsOf(codes)).as(template.name()).isEmpty();
        }
    }

    @Test
    void theInspectorNeitherConfirmsReceiptsNorDecidesOnRejectedGoods() {
        Template inspector = DefaultRoleTemplates.ALL.stream()
                .filter(t -> t.name().equals("Nhân viên chất lượng"))
                .findFirst()
                .orElseThrow();

        assertThat(inspector.permissions())
                .contains("quality.inspection:update", "quality.ncr:create")
                .noneMatch(code -> code.endsWith(":approve"));
    }

    @Test
    void theOneWhoWritesContractsNeverApprovesThem() {
        Template staff = template("Nhân sự");
        Template head = template("Trưởng phòng nhân sự");

        assertThat(staff.permissions())
                .contains("hr.contract:create", "hr.salary:read")
                .noneMatch(code -> code.endsWith(":approve"));
        assertThat(head.permissions())
                .contains("hr.contract:approve", "hr.salary:read")
                // Cấp PIN ở trạm không phải chứng từ mà vai trò này duyệt (ADR 0066).
                .filteredOn(code -> !code.equals("hr.employee-pin:update"))
                .noneMatch(code -> code.endsWith(":create") || code.endsWith(":update"));
    }

    @Test
    void everyRoleHasAllOrNoneOfTheImportPermissions() {
        List<String> imports = List.of(
                "platform.import-batch:read",
                "platform.import-batch:create",
                "platform.import-batch:post",
                "platform.import-batch:cancel");
        assertThat(DefaultRoleTemplates.ALL.stream()
                        .filter(t -> t.permissions().containsAll(imports))
                        .map(Template::name))
                .containsExactly(
                        "Quản trị doanh nghiệp",
                        "Nhân viên bán hàng",
                        "Nhân viên mua hàng",
                        "Thủ kho",
                        "Quản đốc, kế hoạch",
                        "Nhân viên bảo trì",
                        "Nhân sự",
                        "Kế toán viên");
        assertThat(DefaultRoleTemplates.ALL)
                .allMatch(t ->
                        t.permissions().containsAll(imports) || imports.stream().noneMatch(t.permissions()::contains));
    }

    private static Template template(String name) {
        return DefaultRoleTemplates.ALL.stream()
                .filter(t -> t.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void theCashHolderCannotAlsoRequestPayments() {
        Set<String> both = Set.of("finance.receipt:create", "finance.payment:create");

        assertThat(DutyPairs.conflictsOf(both)).extracting(DutyPair::code).containsExactly("SOD-CASH-REQUEST");
        Template cashier = DefaultRoleTemplates.ALL.stream()
                .filter(t -> t.name().equals("Thủ quỹ"))
                .findFirst()
                .orElseThrow();
        assertThat(cashier.permissions()).contains("finance.receipt:create").doesNotContain("finance.payment:create");
        Template accountant = DefaultRoleTemplates.ALL.stream()
                .filter(t -> t.name().equals("Kế toán viên"))
                .findFirst()
                .orElseThrow();
        assertThat(accountant.permissions())
                .contains("finance.payment:create")
                .doesNotContain("finance.receipt:create");
    }
}
