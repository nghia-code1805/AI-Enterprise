package vn.mep.reporting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Code của {@code reporting} chỉ đọc view của {@code bi} (ADR 0060): việc nối bảng của module khác nằm trong view, nơi
 * {@code SchemaLintIT} kiểm được. {@code ModularityTests} không thấy SQL nên cần test này.
 */
class ReportingSqlTest {

    private static final Path SOURCES = Path.of("src/main/java/vn/mep/reporting");

    /** Tên bảng của schema khác, ví dụ {@code sal.invoice}; tên gói Java ({@code vn.mep.sales}) không khớp. */
    private static final Pattern OTHER_SCHEMA = Pattern.compile(
            "(?<![\\w.])(plt|md|sal|pur|inv|mfg|qms|hr|acc|fin|mnt)\\.[a-z_]+", Pattern.CASE_INSENSITIVE);

    @Test
    void reportingSourcesNeverNameAnotherSchema() throws IOException {
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(SOURCES)) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".java")).toList()) {
                Matcher matcher = OTHER_SCHEMA.matcher(Files.readString(file));
                while (matcher.find()) {
                    found.add(file.getFileName() + ": " + matcher.group());
                }
            }
        }

        assertThat(found).isEmpty();
    }

    @Test
    void thePatternCatchesTablesButNotJavaPackages() {
        assertThat(OTHER_SCHEMA.matcher("select 1 from sal.invoice i").find()).isTrue();
        assertThat(OTHER_SCHEMA.matcher("join acc.journal_line l").find()).isTrue();
        assertThat(OTHER_SCHEMA
                        .matcher("import vn.mep.masterdata.MasterDataApi; select 1 from bi.item")
                        .find())
                .isFalse();
    }
}
