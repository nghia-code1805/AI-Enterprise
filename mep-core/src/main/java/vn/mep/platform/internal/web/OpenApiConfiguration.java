package vn.mep.platform.internal.web;

import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.math.BigDecimal;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Tài liệu OpenAPI của lõi (ADR 0014), do springdoc sinh từ controller. {@code /v3/api-docs} chỉ có khi
 * {@code springdoc.api-docs.enabled=true} (profile {@code dev} và test); môi trường thật tắt nên đường dẫn trả 404.
 * Bản đã commit ở {@code docs/api/openapi.json} được {@code OpenApiDocumentIT} giữ khớp với bản build sinh ra.
 * <ul>
 *   <li><b>Phiên bản</b> {@code info.version} là phiên bản <i>hợp đồng</i> của API (hiện là {@code 1}), không phải
 *       phiên bản JAR: nó chỉ đổi khi hợp đồng đổi theo cách phá vỡ client. Dùng phiên bản JAR thì {@code openapi.json}
 *       đổi ở mọi lần phát hành dù API không đổi.</li>
 *   <li><b>{@code servers}</b> cố định là {@code /}: không có thì springdoc suy từ URL của request và bản sinh ra phụ
 *       thuộc vào máy, cổng nào đã gọi.</li>
 *   <li><b>Bảo mật</b>: mọi API cần JWT Bearer (ADR 0013) nên khai một lần ở mức tài liệu thay vì từng endpoint.</li>
 *   <li><b>{@code BigDecimal} là chuỗi</b> ({@code type: string, format: decimal}) khớp quy ước JSON trên dây
 *       ({@code JacksonConfiguration}); mặc định springdoc ghi {@code number}, sai với điều client nhận được.</li>
 *   <li><b>Enum là schema riêng</b> tham chiếu bằng {@code $ref} (như {@code PrincipalKind}), và phản hồi thành công
 *       khai media type {@code application/json} ({@code springdoc.default-produces-media-type}).</li>
 *   <li><b>OpenAPI 3.1</b> ghim ở {@code springdoc.api-docs.version} (không dựa vào mặc định của springdoc): record có
 *       {@code required} đủ và thành phần {@code @Nullable} mang kiểu {@code "null"} ({@link NullabilityModelConverter}),
 *       để client TypeScript sinh ra kiểu đúng.</li>
 *   <li><b>Lỗi dùng chung</b>: schema {@code ProblemDetail} và {@code FieldViolation} cùng phản hồi {@code default}
 *       {@code application/problem+json} ở mọi operation ({@link #problemDetailCustomizer()}).</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class OpenApiConfiguration {

    /** Tên của security scheme khai ở {@code components.securitySchemes}. */
    static final String BEARER_SCHEME = "bearer";

    private static final String PROBLEM_DETAIL = "ProblemDetail";
    private static final String FIELD_VIOLATION = "FieldViolation";

    static {
        // Cấu hình toàn cục của springdoc, áp cho mọi schema sinh ra: tiền và số lượng đi trên dây dưới dạng chuỗi.
        SpringDocUtils.getConfig().replaceWithSchema(BigDecimal.class, new StringSchema().format("decimal"));
        // Enum thành schema riêng, tham chiếu bằng $ref: client sinh ra một kiểu enum duy nhất thay vì chép danh sách
        // giá
        // trị ở từng nơi dùng. Cờ tĩnh của swagger-core (springdoc không có khóa cấu hình tương ứng), áp cho mọi
        // schema.
        ModelResolver.enumsAsRef = true;
    }

    @Bean
    OpenAPI mepOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("MEP Core API")
                        .version("1")
                        .description(
                                "API của lõi MEP, hệ thống quản trị doanh nghiệp sản xuất. Mọi API cần JWT Bearer do"
                                        + " Keycloak cấp; tenant và người dùng lấy từ token, không từ tham số. Lỗi trả về dạng"
                                        + " application/problem+json (RFC 9457) kèm mã MEP-… ổn định."))
                .addServersItem(new Server().url("/"))
                .components(new Components()
                        .addSecuritySchemes(
                                BEARER_SCHEME,
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")
                                        .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME));
    }

    /** springdoc tự nhận mọi bean {@link ModelConverter} và đưa vào chuỗi chuyển kiểu sang schema. */
    @Bean
    ModelConverter nullabilityModelConverter() {
        return new NullabilityModelConverter();
    }

    /**
     * Khai schema lỗi dùng chung và phản hồi {@code default} cho mọi operation: client sinh ra một kiểu lỗi duy nhất
     * ({@code ProblemDetail}) thay vì mỗi endpoint một kiểu, và biết mọi lỗi đi qua {@code application/problem+json}.
     * <p>
     * Không dùng {@code springdoc.override-with-generic-response}: nó dựng phản hồi 4xx/5xx từ kiểu trả về của các
     * {@code @ExceptionHandler} trong advice, mà thân lỗi thật do {@code ApiProblems} dựng ra ở nhiều nơi (advice,
     * {@code /error}, chuỗi bảo mật), nên schema sinh tự động sai (kiểu {@code ProblemDetail} của Spring có
     * {@code properties} tự do) và mỗi mã trạng thái một bản. Một phản hồi {@code default} khai tay khớp với thân lỗi
     * thật hơn, và {@code OpenApiConventionsIT} ghim hình dạng của nó.
     */
    @Bean
    OpenApiCustomizer problemDetailCustomizer() {
        return openApi -> {
            Components components = openApi.getComponents();
            if (components == null) {
                components = new Components();
                openApi.setComponents(components);
            }
            components.addSchemas(PROBLEM_DETAIL, problemDetailSchema());
            components.addSchemas(FIELD_VIOLATION, fieldViolationSchema());
            if (openApi.getPaths() == null) {
                return;
            }
            openApi.getPaths()
                    .values()
                    .forEach(item -> item.readOperations().forEach(operation -> {
                        if (operation.getResponses() != null
                                && operation.getResponses().getDefault() == null) {
                            operation.getResponses().setDefault(problemResponse());
                        }
                    }));
        };
    }

    private static Schema<?> problemDetailSchema() {
        ObjectSchema schema = new ObjectSchema();
        schema.description(
                "Thân lỗi của mọi API (RFC 9457, application/problem+json): giao diện rẽ nhánh theo code, không theo detail."
                        + " Cả tám member luôn có; errors rỗng khi không có lỗi theo field.");
        schema.addProperty(
                "type",
                new StringSchema().format("uri").description("urn:mep:problem:<code>, định danh kiểu lỗi (RFC 9457)"));
        schema.addProperty(
                "title", new StringSchema().description("Tiêu đề ngắn của mã lỗi, không đổi giữa các lần gặp"));
        schema.addProperty(
                "status", new IntegerSchema().format("int32").description("Mã trạng thái HTTP của phản hồi"));
        schema.addProperty("detail", new StringSchema().description("Câu tiếng Việt hiển thị được cho người dùng"));
        schema.addProperty(
                "instance",
                new StringSchema()
                        .format("uri-reference")
                        .description(
                                "Đường dẫn tương đối của request gây lỗi (URI reference, RFC 9457), không kèm query"));
        schema.addProperty(
                "code",
                new StringSchema()
                        .pattern("^MEP-[A-Z0-9]+(-[A-Z0-9]+)+$")
                        .description("Mã lỗi ổn định MEP-<NHÓM>-<TÊN>, danh mục ở docs/api/ma-loi.md"));
        schema.addProperty(
                "traceId",
                new StringSchema().pattern("^[0-9a-f]{32}$").description("Mã truy vết của request, 32 chữ số hex"));
        schema.addProperty(
                "errors",
                new ArraySchema()
                        .items(new Schema<>().$ref("#/components/schemas/" + FIELD_VIOLATION))
                        .description("Lỗi theo từng field của dữ liệu gửi lên; mảng rỗng khi không có"));
        schema.required(List.of("type", "title", "status", "detail", "instance", "code", "traceId", "errors"));
        return schema;
    }

    private static Schema<?> fieldViolationSchema() {
        ObjectSchema schema = new ObjectSchema();
        schema.description("Một lỗi gắn với một field của dữ liệu gửi lên, để giao diện tô đúng ô nhập.");
        schema.addProperty(
                "field",
                new StringSchema().description("Đường dẫn field trong dữ liệu gửi lên, ví dụ lines[0].quantity"));
        schema.addProperty("message", new StringSchema().description("Câu tiếng Việt hiển thị được cho người dùng"));
        schema.required(List.of("field", "message"));
        return schema;
    }

    private static ApiResponse problemResponse() {
        return new ApiResponse()
                .description("Lỗi: mã MEP-… ở trường code, danh mục ở docs/api/ma-loi.md")
                .content(new Content()
                        .addMediaType(
                                "application/problem+json",
                                new MediaType().schema(new Schema<>().$ref("#/components/schemas/" + PROBLEM_DETAIL))));
    }
}
