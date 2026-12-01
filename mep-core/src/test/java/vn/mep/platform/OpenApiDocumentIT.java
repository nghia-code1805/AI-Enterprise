package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.testsupport.MepIntegrationTest;

/**
 * Bản {@code openapi.json} do build sinh ra phải khớp bản đã commit ở {@code docs/api/openapi.json} (ADR 0014): đổi
 * API mà quên cập nhật tài liệu thì build đỏ, và diff của tài liệu nằm cùng commit với thay đổi API. Dùng context
 * mặc định (không {@code @Import} lớp mẫu nào) nên tài liệu chỉ có controller thật của lõi.
 * <p>
 * Cập nhật bản đã commit bằng cờ {@code -Dmep.openapi.update=true} (lệnh đầy đủ ở thông điệp lỗi của test).
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "springdoc.api-docs.enabled=true")
class OpenApiDocumentIT {

    private static final String UPDATE_FLAG = "mep.openapi.update";
    private static final int MAX_REPORTED_DIFFERENCES = 50;
    private static final String UPDATE_COMMAND =
            "./mvnw -B -pl mep-core -am verify -DskipUTs -Dit.test=OpenApiDocumentIT"
                    + " -Dmep.openapi.update=true -Dfailsafe.failIfNoSpecifiedTests=false -Dsurefire.failIfNoSpecifiedTests=false";

    /** Khóa đã sắp xếp, thụt hai dấu cách, xuống dòng {@code \n} ở mọi hệ điều hành để diff của file đã commit gọn. */
    private static final JsonMapper JSON =
            JsonMapper.builder().enable(JsonNodeFeature.WRITE_PROPERTIES_SORTED).build();

    private static final DefaultPrettyPrinter PRETTY_PRINTER = new DefaultPrettyPrinter()
            .withObjectIndenter(new DefaultIndenter("  ", "\n"))
            .withArrayIndenter(new DefaultIndenter("  ", "\n"));

    @Autowired
    MockMvc mvc;

    /** Không cần token: tài liệu API công khai ở môi trường có bật springdoc (dev, test), còn thật thì 404. */
    @Test
    void committedOpenApiMatchesTheBuild() throws Exception {
        JsonNode generated = generatedDocument();
        String pretty = JSON.writer().with(PRETTY_PRINTER).writeValueAsString(generated) + "\n";
        writeBuildCopy(pretty);

        Path committed = committedPath();
        if (Boolean.getBoolean(UPDATE_FLAG)) {
            // Không bao giờ ghi lớp mẫu của test (/api/test/**) vào tài liệu đã commit.
            assertThat(OpenApiDiff.nonCorePaths(generated))
                    .as(
                            "Từ chối ghi %s: bản sinh ra có đường dẫn của lớp mẫu test, tài liệu chỉ được có API của lõi",
                            committed)
                    .isEmpty();
            Files.createDirectories(committed.getParent());
            Files.writeString(committed, pretty, StandardCharsets.UTF_8);
            return;
        }

        assertThat(Files.isRegularFile(committed))
                .as("Chưa có %s. Sinh lần đầu bằng lệnh: %s", committed, UPDATE_COMMAND)
                .isTrue();
        JsonNode expected = JSON.readTree(Files.readString(committed, StandardCharsets.UTF_8));
        List<String> differences = OpenApiDiff.differences(expected, generated, MAX_REPORTED_DIFFERENCES);
        assertThat(differences)
                .as(
                        "API đã đổi mà docs/api/openapi.json chưa được cập nhật. Bản build sinh ra nằm ở"
                                + " mep-core/target/openapi/openapi.json (so sánh với %s). Chỗ khác nhau (JSON pointer, tối đa %d):"
                                + " %s. Nếu thay đổi là chủ ý, sinh lại bản đã commit bằng lệnh: %s",
                        committed, MAX_REPORTED_DIFFERENCES, differences, UPDATE_COMMAND)
                .isEmpty();
    }

    /** Tài liệu chỉ có API thật của lõi: lớp mẫu của test ({@code /api/test/**}) không bao giờ lọt vào. */
    @Test
    void documentHasCoreEndpointsOnly() throws Exception {
        List<String> paths = new ArrayList<>();
        generatedDocument().path("paths").propertyNames().forEach(paths::add);

        assertThat(paths).contains("/api/me");
        assertThat(paths).noneMatch(path -> path.startsWith("/api/test"));
    }

    /**
     * Tài liệu công khai chỉ cho {@code GET}: {@code POST} tới cùng đường dẫn không token là 401 chứ không lọt vào controller
     * hay rơi về 404/405 (đường công khai của lõi hẹp theo phương thức).
     */
    @Test
    void postToApiDocsRequiresAuthentication() throws Exception {
        mvc.perform(post("/v3/api-docs"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-API-UNAUTHENTICATED"));
    }

    private JsonNode generatedDocument() throws Exception {
        String body = mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JSON.readTree(body);
    }

    /** Bản build sinh ra, để so sánh bằng mắt khi test đỏ; {@code target} đã nằm trong .gitignore. */
    private static void writeBuildCopy(String pretty) throws IOException {
        Path copy = Path.of(System.getProperty("user.dir"), "target", "openapi", "openapi.json");
        Files.createDirectories(copy.getParent());
        Files.writeString(copy, pretty, StandardCharsets.UTF_8);
    }

    /** Đi ngược từ thư mục chạy test (failsafe chạy ở {@code mep-core}) tới thư mục chứa {@code docs/api}. */
    private static Path committedPath() {
        Path directory = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (Path candidate = directory; candidate != null; candidate = candidate.getParent()) {
            Path apiDirectory = candidate.resolve("docs").resolve("api");
            if (Files.isDirectory(apiDirectory)) {
                return apiDirectory.resolve("openapi.json");
            }
        }
        throw new AssertionError("Không tìm thấy thư mục docs/api khi đi ngược từ " + directory
                + ": bản openapi.json đã commit phải nằm ở docs/api/openapi.json của repo.");
    }
}
