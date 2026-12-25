package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

/**
 * Chặn build khi ranh giới module bị phá (docs/spec/09-kien-truc.md, mục 9.3):
 * truy cập gói {@code internal} của module khác, vòng phụ thuộc, hoặc phụ thuộc
 * ngoài {@code allowedDependencies} (ví dụ masterdata gọi ngược lên sales).
 * <p>
 * Lõi dùng {@code spring.modulith.detection-strategy=explicitly-annotated}, nên mỗi gói cấp 1
 * dưới {@code vn.mep} phải có {@code package-info.java} với {@code @ApplicationModule}.
 */
class ModularityTests {

    private static final String ROOT = "vn.mep.";

    private static final ApplicationModules MODULES = ApplicationModules.of(MepApplication.class);

    @Test
    void moduleBoundariesAreRespected() {
        MODULES.verify();
    }

    @Test
    void coreHasExactlyTheTwelveModulesOfTheSpec() {
        assertThat(moduleIdentifiers())
                .containsExactlyInAnyOrder(
                        "platform",
                        "masterdata",
                        "sales",
                        "purchasing",
                        "inventory",
                        "manufacturing",
                        "quality",
                        "hr",
                        "accounting",
                        "finance",
                        "reporting",
                        "maintenance");
    }

    /** Gói cấp 1 thiếu @ApplicationModule sẽ không được kiểm tra ranh giới, nên không được phép tồn tại. */
    @Test
    void everyTopLevelPackageOfCoreIsADeclaredModule() {
        var coreClasses = new ClassFileImporter()
                .importUrl(MepApplication.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation());

        Set<String> topLevelPackages = coreClasses.stream()
                .map(JavaClass::getPackageName)
                .filter(name -> name.startsWith(ROOT))
                .map(name -> firstSegment(name.substring(ROOT.length())))
                .collect(Collectors.toSet());

        assertThat(moduleIdentifiers()).containsAll(topLevelPackages);
    }

    /** Sinh sơ đồ module (PlantUML) và mô tả vào target/spring-modulith-docs. */
    @Test
    void writeModuleDocumentation() {
        new Documenter(MODULES).writeDocumentation();
    }

    /** Phần đầu của tên gói tương đối: "platform.internal" thành "platform". */
    private static String firstSegment(String relativePackage) {
        int dot = relativePackage.indexOf('.');
        return dot < 0 ? relativePackage : relativePackage.substring(0, dot);
    }

    private static Set<String> moduleIdentifiers() {
        return MODULES.stream().map(module -> module.getIdentifier().toString()).collect(Collectors.toSet());
    }
}
