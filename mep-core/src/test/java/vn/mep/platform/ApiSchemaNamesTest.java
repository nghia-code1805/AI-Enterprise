package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RestController;

/**
 * springdoc đặt tên schema theo tên lớp ngắn: hai record lồng cùng tên (như {@code CreateRequest}) ở hai controller gộp
 * thành một schema trong {@code openapi.json}, mang hình của lớp quét sau, và kiểu TypeScript sinh ra sai theo mà
 * {@code OpenApiDocumentIT} vẫn xanh. Test này chặn từ gốc: kiểu lồng trong controller phải có tên ngắn duy nhất.
 */
class ApiSchemaNamesTest {

    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("vn.mep");

    @Test
    void typesNestedInControllersHaveUniqueSimpleNames() {
        Map<String, List<String>> bySimpleName = new TreeMap<>(PRODUCTION.stream()
                .filter(JavaClass::isNestedClass)
                .filter(c -> c.getEnclosingClass()
                        .map(e -> e.isAnnotatedWith(RestController.class))
                        .orElse(false))
                .collect(Collectors.groupingBy(
                        JavaClass::getSimpleName, Collectors.mapping(JavaClass::getName, Collectors.toList()))));

        Map<String, List<String>> duplicated = new TreeMap<>();
        bySimpleName.forEach((name, classes) -> {
            if (classes.size() > 1) {
                duplicated.put(name, classes);
            }
        });

        assertThat(bySimpleName).isNotEmpty();
        assertThat(duplicated)
                .as(
                        "tên kiểu lồng trong controller trùng nhau: đặt tên có tiền tố của tài nguyên (OrgUnitCreateRequest)")
                .isEmpty();
    }
}
