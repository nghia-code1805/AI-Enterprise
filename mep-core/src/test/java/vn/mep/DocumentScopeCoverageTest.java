package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.lang.reflect.Constructor;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.testsupport.CoversDocumentScope;

/**
 * Theo dõi việc áp phạm vi đơn vị cho từng loại chứng từ (ADR 0074, thiết kế C1 lát 1 mục 5). Mỗi loại hoặc còn trong danh sách
 * <b>chưa áp</b>, hoặc có một lớp test hai chi nhánh gắn {@link CoversDocumentScope}. Danh sách chỉ được ngắn đi, và rỗng khi xong đợt
 * C5; loại chứng từ mới phải áp phạm vi ngay, không được thêm vào đây.
 */
class DocumentScopeCoverageTest {

    private static final Set<String> NOT_YET_SCOPED = Set.of(
            "ALLOCATION_RUN",
            "ASSET_ACQUISITION",
            "ASSET_DISPOSAL",
            "CLOSING_RUN",
            "COSTING_RUN",
            "DEFERRED_EXPENSE_RECOGNITION",
            "DEPRECIATION_RUN",
            "EMPLOYMENT_CONTRACT",
            "FX_REVALUATION_RUN",
            "INCOME_TAX_RUN",
            "JOURNAL_VOUCHER",
            "LEAVE_REQUEST",
            "NCR",
            "NETTING_VOUCHER",
            "OPENING_BALANCE",
            "OPERATION_REPORT",
            "PAYMENT",
            "PAYROLL",
            "PRODUCTION_ORDER",
            "PROFIT_TRANSFER",
            "PURCHASE_ORDER",
            "RECEIPT",
            "REQUISITION",
            "SALARY_ADVANCE",
            "SALES_INVOICE",
            "SALES_RETURN",
            "STOCK_COUNT",
            "STOCK_ISSUE",
            "STOCK_RECEIPT",
            "STOCK_TRANSFER",
            "SUPPLIER_CREDIT_NOTE",
            "SUPPLIER_INVOICE",
            "TIMESHEET",
            "VAT_DEDUCTION_RUN");

    @Test
    void everyDocumentTypeIsScopedAndTestedOrStillOnTheList() throws ReflectiveOperationException {
        Set<String> tested = new TreeSet<>();
        for (JavaClass test : new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.ONLY_INCLUDE_TESTS)
                .importPackages("vn.mep")) {
            if (test.isAnnotatedWith(CoversDocumentScope.class)) {
                tested.addAll(List.of(
                        test.getAnnotationOfType(CoversDocumentScope.class).value()));
            }
        }
        Set<String> expected = documentTypes();
        assertThat(expected).as("mã còn trong danh sách phải là loại có thật").containsAll(NOT_YET_SCOPED);
        expected.removeAll(NOT_YET_SCOPED);
        assertThat(tested).as("loại đã áp phạm vi phải có test hai chi nhánh").isEqualTo(expected);
    }

    private static Set<String> documentTypes() throws ReflectiveOperationException {
        Set<String> types = new TreeSet<>();
        for (JavaClass type : new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("vn.mep")) {
            if (type.isAssignableTo(DocumentEntity.class)
                    && !type.getModifiers().contains(JavaModifier.ABSTRACT)) {
                Constructor<?> blank = type.reflect().getDeclaredConstructor();
                blank.setAccessible(true);
                types.add(((DocumentEntity) blank.newInstance()).documentType());
            }
        }
        return types;
    }
}
