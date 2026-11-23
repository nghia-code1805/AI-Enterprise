package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class CommonErrorCodeTest {

    private static final Pattern CODE_FORMAT = Pattern.compile("^MEP-[A-Z]{2,4}-[A-Z0-9]+(-[A-Z0-9]+)*$");

    /** Dòng bảng của mã chung: ô đầu là mã trong dấu backtick. */
    private static final Pattern CATALOG_API_ROW = Pattern.compile("^\\| `(MEP-API-[A-Z0-9-]+)` \\|");

    @Test
    void codesMatchTheConventionAndAreUnique() {
        Set<String> seen = new HashSet<>();
        for (CommonErrorCode errorCode : CommonErrorCode.values()) {
            assertThat(errorCode.code()).as("mã của %s", errorCode).matches(CODE_FORMAT);
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm API", errorCode)
                    .startsWith("MEP-API-");
            assertThat(seen.add(errorCode.code()))
                    .as("mã %s không được trùng", errorCode.code())
                    .isTrue();
        }
    }

    @Test
    void titlesAreVietnameseAndStatusesAreHttpErrors() {
        for (CommonErrorCode errorCode : CommonErrorCode.values()) {
            assertThat(errorCode.title()).as("tiêu đề của %s", errorCode).isNotBlank();
            assertThat(errorCode.httpStatus()).as("status của %s", errorCode).isBetween(400, 599);
        }
        // Tiêu đề viết tiếng Việt có dấu: mỗi tiêu đề phải chứa ít nhất một ký tự ngoài ASCII (chặn lỡ viết tiếng Anh).
        assertThat(Arrays.stream(CommonErrorCode.values()).map(CommonErrorCode::title))
                .allSatisfy(title -> assertThat(title).matches(".*[^\\x00-\\x7F].*"));
    }

    /**
     * Mỗi mã của enum có một dòng riêng ở bảng của {@code docs/api/ma-loi.md}: neo vào ô đầu của dòng bảng
     * ({@code | `MEP-API-X` |}), không chỉ nhắc tới mã ở đâu đó trong văn bản.
     */
    @Test
    void everyCodeIsListedInTheCatalog() throws IOException {
        Path catalog = findCatalog();
        List<String> lines = Files.readAllLines(catalog, StandardCharsets.UTF_8);

        List<String> missing = Arrays.stream(CommonErrorCode.values())
                .map(CommonErrorCode::code)
                .filter(code -> lines.stream().noneMatch(line -> line.startsWith("| `" + code + "` |")))
                .toList();

        assertThat(missing)
                .as("Mã lỗi có trong CommonErrorCode nhưng chưa có dòng bảng ở %s", catalog)
                .isEmpty();
    }

    /** Chiều ngược lại: mã {@code MEP-API-*} có ở bảng nhưng không còn trong enum là tài liệu nói dối. */
    @Test
    void everyCatalogedApiCodeExistsInTheEnum() throws IOException {
        Path catalog = findCatalog();
        Set<String> inEnum = Arrays.stream(CommonErrorCode.values())
                .map(CommonErrorCode::code)
                .collect(Collectors.toSet());

        List<String> cataloged = Files.readAllLines(catalog, StandardCharsets.UTF_8).stream()
                .map(CATALOG_API_ROW::matcher)
                .filter(Matcher::find)
                .map(matcher -> matcher.group(1))
                .toList();

        assertThat(cataloged).as("các dòng mã MEP-API-* của bảng ở %s", catalog).isNotEmpty();
        assertThat(cataloged)
                .as("Mã MEP-API-* có ở %s nhưng không có trong CommonErrorCode", catalog)
                .allMatch(inEnum::contains);
    }

    /** Đi ngược từ thư mục chạy test (surefire chạy ở {@code mep-core}) tới thư mục chứa {@code docs/api/ma-loi.md}. */
    private static Path findCatalog() {
        Path directory = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (Path candidate = directory; candidate != null; candidate = candidate.getParent()) {
            Path catalog = candidate.resolve("docs").resolve("api").resolve("ma-loi.md");
            if (Files.isRegularFile(catalog)) {
                return catalog;
            }
        }
        throw new AssertionError("Không tìm thấy docs/api/ma-loi.md khi đi ngược từ " + directory
                + ": danh mục mã lỗi phải nằm ở docs/api/ma-loi.md của repo.");
    }
}
