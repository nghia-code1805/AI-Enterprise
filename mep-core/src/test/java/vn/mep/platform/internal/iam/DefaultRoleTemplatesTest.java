package vn.mep.platform.internal.iam;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import vn.mep.platform.internal.iam.DefaultRoleTemplates.Template;

/** Mười một vai trò mẫu của mục 10.2 và cột "không được làm" của chúng. */
class DefaultRoleTemplatesTest {

    @Test
    void hasTheElevenRolesOfSpecSectionTenTwoWithUniqueNames() {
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
                        "Nhân sự",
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
}
