package vn.mep.platform.internal.web;

import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.math.BigDecimal;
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
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class OpenApiConfiguration {

    /** Tên của security scheme khai ở {@code components.securitySchemes}. */
    static final String BEARER_SCHEME = "bearer";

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
}
