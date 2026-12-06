package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.web.MoneyProbeController;

/**
 * Tài liệu OpenAPI nói đúng điều mà JSON trên dây chứa (ADR 0014): {@code BigDecimal} là chuỗi (khớp
 * {@code JacksonConfiguration}), thời điểm và ngày theo ISO-8601, số đếm vẫn là số nguyên, và mọi API đều khai cách
 * gửi token. Dùng endpoint thăm dò {@link MoneyProbeController} để có đủ bốn kiểu; bản {@code openapi.json} đã commit
 * không chứa endpoint này (xem {@link OpenApiDocumentIT}).
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "springdoc.api-docs.enabled=true")
@Import(MoneyProbeController.class)
class OpenApiConventionsIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Test
    void bigDecimalIsDocumentedAsString() throws Exception {
        JsonNode amount = probeProperties().path("amount");

        assertThat(amount.path("type").asString()).isEqualTo("string");
        assertThat(amount.path("format").asString()).isEqualTo("decimal");
    }

    @Test
    void datesAreDocumentedAsIsoStrings() throws Exception {
        JsonNode properties = probeProperties();

        assertThat(properties.path("at").path("type").asString()).isEqualTo("string");
        assertThat(properties.path("at").path("format").asString()).isEqualTo("date-time");
        assertThat(properties.path("day").path("type").asString()).isEqualTo("string");
        assertThat(properties.path("day").path("format").asString()).isEqualTo("date");
    }

    @Test
    void countStaysInteger() throws Exception {
        JsonNode count = probeProperties().path("count");

        assertThat(count.path("type").asString()).isEqualTo("integer");
        assertThat(count.path("format").asString()).isEqualTo("int64");
    }

    @Test
    void bearerSecuritySchemeIsDeclared() throws Exception {
        JsonNode document = document();

        JsonNode bearer = document.path("components").path("securitySchemes").path("bearer");
        assertThat(bearer.path("type").asString()).isEqualTo("http");
        assertThat(bearer.path("scheme").asString()).isEqualTo("bearer");
        assertThat(bearer.path("bearerFormat").asString()).isEqualTo("JWT");
        // Áp làm yêu cầu chung cho mọi API: mỗi endpoint không phải tự khai.
        assertThat(document.path("security").toString()).contains("\"bearer\"");
    }

    /**
     * Phản hồi thành công của API khai media type {@code application/json} chứ không phải media type "mọi kiểu"
     * mặc định của springdoc: client sinh từ tài liệu biết đúng cách đọc thân phản hồi.
     */
    @Test
    void successResponsesAreDocumentedAsJson() throws Exception {
        JsonNode content = document()
                .path("paths")
                .path("/api/me")
                .path("get")
                .path("responses")
                .path("200")
                .path("content");

        assertThat(content.has("application/json")).isTrue();
        assertThat(content.has("*/*")).isFalse();
    }

    /**
     * Enum là schema riêng được tham chiếu bằng {@code $ref} (như {@code PrincipalKind} của {@code /api/me}), không chép
     * lại danh sách giá trị ở từng nơi dùng: client sinh ra một kiểu enum duy nhất.
     */
    @Test
    void enumIsDocumentedAsReferencedSchema() throws Exception {
        JsonNode document = document();

        JsonNode kind = document.path("components").path("schemas").path("PrincipalKind");
        assertThat(kind.path("type").asString()).isEqualTo("string");
        assertThat(kind.path("enum").toString()).isEqualTo("[\"USER\",\"SERVICE\"]");
        assertThat(document.path("components")
                        .path("schemas")
                        .path("MeResponse")
                        .path("properties")
                        .path("kind")
                        .path("$ref")
                        .asString())
                .isEqualTo("#/components/schemas/PrincipalKind");
    }

    /** Phiên bản đặc tả ghim ở cấu hình ({@code springdoc.api-docs.version}), không phụ thuộc mặc định của springdoc. */
    @Test
    void documentIsOpenApi31() throws Exception {
        assertThat(document().path("openapi").asString()).isEqualTo("3.1.0");
    }

    /**
     * Mọi thuộc tính của record nằm trong {@code required} (Jackson ghi cả {@code null}, không có {@code NON_NULL}), và
     * thành phần {@code @Nullable} thêm kiểu {@code "null"}. Tiền vẫn là chuỗi {@code decimal}, và việc đánh dấu nullable
     * cho {@code discount} không được sửa lây {@code StringSchema} dùng chung của {@code amount}.
     */
    @Test
    void recordComponentsAreRequiredAndNullableOnesAcceptNull() throws Exception {
        JsonNode probe = document().path("components").path("schemas").path("MoneyProbe");
        JsonNode properties = probe.path("properties");

        List<String> required = new ArrayList<>();
        probe.path("required").forEach(name -> required.add(name.asString()));
        assertThat(required).containsExactlyInAnyOrder("amount", "at", "day", "count", "discount");

        assertThat(properties.path("amount").path("type").asString()).isEqualTo("string");
        assertThat(properties.path("amount").path("format").asString()).isEqualTo("decimal");
        JsonNode discount = properties.path("discount");
        assertThat(discount.path("type").toString()).isEqualTo("[\"string\",\"null\"]");
        assertThat(discount.path("format").asString()).isEqualTo("decimal");
    }

    /** Schema {@code ProblemDetail} dùng chung (RFC 9457 cộng ba member của ADR 0014): cả tám member bắt buộc. */
    @Test
    void problemDetailSchemaIsShared() throws Exception {
        JsonNode schemas = document().path("components").path("schemas");

        JsonNode problem = schemas.path("ProblemDetail");
        List<String> members = new ArrayList<>();
        problem.path("properties").propertyNames().forEach(members::add);
        assertThat(members)
                .containsExactlyInAnyOrder(
                        "type", "title", "status", "detail", "instance", "code", "traceId", "errors");
        List<String> required = new ArrayList<>();
        problem.path("required").forEach(name -> required.add(name.asString()));
        assertThat(required).containsExactlyInAnyOrderElementsOf(members);
        // `instance` là đường dẫn tương đối như "/api/me": URI reference, không phải URI tuyệt đối (RFC 9457).
        assertThat(problem.path("properties").path("instance").path("format").asString())
                .isEqualTo("uri-reference");
        assertThat(problem.path("properties").path("type").path("format").asString())
                .isEqualTo("uri");
        assertThat(problem.path("properties").path("code").path("pattern").asString())
                .isEqualTo("^MEP-[A-Z0-9]+(-[A-Z0-9]+)+$");
        assertThat(problem.path("properties").path("traceId").path("pattern").asString())
                .isEqualTo("^[0-9a-f]{32}$");
        assertThat(problem.path("properties")
                        .path("errors")
                        .path("items")
                        .path("$ref")
                        .asString())
                .isEqualTo("#/components/schemas/FieldViolation");

        JsonNode violation = schemas.path("FieldViolation");
        List<String> violationRequired = new ArrayList<>();
        violation.path("required").forEach(name -> violationRequired.add(name.asString()));
        assertThat(violationRequired).containsExactlyInAnyOrder("field", "message");
    }

    /** Mọi API khai phản hồi {@code default} là {@code application/problem+json} kiểu {@code ProblemDetail}. */
    @Test
    void everyOperationDocumentsProblemJsonDefaultResponse() throws Exception {
        JsonNode paths = document().path("paths");
        int operations = 0;
        for (String path : paths.propertyNames()) {
            for (String method : paths.path(path).propertyNames()) {
                operations++;
                JsonNode fallback = paths.path(path)
                        .path(method)
                        .path("responses")
                        .path("default")
                        .path("content")
                        .path("application/problem+json")
                        .path("schema");
                assertThat(fallback.path("$ref").asString())
                        .as("%s %s", method, path)
                        .isEqualTo("#/components/schemas/ProblemDetail");
            }
        }
        assertThat(operations).isGreaterThanOrEqualTo(2);
    }

    private JsonNode probeProperties() throws Exception {
        return document().path("components").path("schemas").path("MoneyProbe").path("properties");
    }

    private JsonNode document() throws Exception {
        String body = mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JSON.readTree(body);
    }
}
