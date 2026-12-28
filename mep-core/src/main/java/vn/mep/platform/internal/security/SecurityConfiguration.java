package vn.mep.platform.internal.security;

import com.github.benmanes.caffeine.cache.Ticker;
import jakarta.servlet.DispatcherType;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.expression.method.MethodSecurityExpressionHandler;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.session.DisableEncodeUrlFilter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import vn.mep.platform.internal.tenant.TenantStatusChecker;
import vn.mep.platform.internal.web.ApiProblems;
import vn.mep.platform.internal.web.idempotency.IdempotencyFilter;
import vn.mep.platform.kernel.StepUp;

/**
 * Bảo vệ web của lõi (ADR 0013), dùng chung cho hai profile: lõi là OAuth2 resource server, mọi {@code /api/**} cần
 * JWT của Keycloak dành cho audience {@code mep-core}. Profile {@code worker} không có controller nên chỉ còn actuator.
 * <p>
 * Quy tắc truy cập, từ trên xuống, khớp quy tắc đầu tiên (sau một ngoại lệ đứng trước mọi quy tắc, xem bên dưới):
 * <ol>
 *   <li>{@code /actuator/health}, {@code /actuator/health/**}: công khai (health check của hạ tầng);</li>
 *   <li>{@code /actuator/**}: cần quyền {@value #ACTUATOR_PERMISSION};</li>
 *   <li>{@code /api/**}: cần đăng nhập, quyền chi tiết kiểm ở tầng service bằng {@code @PreAuthorize};</li>
 *   <li>mọi đường dẫn khác: từ chối (đóng mặc định).</li>
 * </ol>
 * Cổng quản lý riêng (M6, {@link ManagementPortRules}) đứng trước danh sách này: ở cổng đó chỉ {@code GET}/{@code HEAD} tới
 * {@code /actuator/health/**}, {@code /actuator/info}, {@code /actuator/prometheus} được phục vụ, không cần token; mọi thứ khác là 404. Cổng ứng dụng
 * áp danh sách bên trên như cũ (actuator chỉ được phục vụ ở cổng quản lý nên ở cổng ứng dụng, qua luật bảo mật, nó vẫn đòi quyền
 * rồi nhận 404).
 * <p>
 * Ngoại lệ có chủ ý, công khai và nằm ngoài danh sách trên: {@code GET /.well-known/oauth-protected-resource} và mọi
 * đường dẫn con của nó (metadata tài nguyên được bảo vệ, RFC 9728; mục 3.1 cho metadata của tài nguyên con nằm ở
 * đường dẫn con, và filter của Spring khớp cả {@code /**}, kể cả đường dẫn không tồn tại). Filter của resource server
 * trả lời nó trước bước kiểm quyền, nên cấu hình ở {@code protectedResourceMetadata} chứ không ở các quy tắc. Nội dung
 * gồm {@code resource} (suy từ URL của request), {@code authorization_servers} (issuer của lõi),
 * {@code bearer_methods_supported} ({@code header} là cách gửi token duy nhất) và việc không tuyên bố token ràng buộc
 * chứng chỉ TLS: không lộ gì về dữ liệu. Mọi đường dẫn {@code .well-known} khác và mọi phương thức khác vẫn rơi vào
 * quy tắc từ chối.
 * <p>
 * Ngoại lệ công khai thứ hai: {@code GET /v3/api-docs} và {@code GET /v3/api-docs/**} (tài liệu OpenAPI của springdoc,
 * ADR 0014). Chỉ có nội dung khi {@code springdoc.api-docs.enabled=true} (profile {@code dev} và test); ở môi trường thật
 * springdoc tắt nên không có handler nào ở đó và request ra 404 {@code MEP-API-NOT-FOUND} qua
 * {@code NoResourceFoundException} của MVC rồi {@code ApiExceptionHandler}, không phải 401/403. Mở công khai thay vì
 * đòi đăng nhập để công cụ sinh client và trang xem API lấy được tài liệu mà không cần token; tài liệu chỉ mô tả hình
 * dạng API, không có dữ liệu.
 * <p>
 * Không phiên, không CSRF (token nằm trong header {@code Authorization}, không phải cookie), không form login, không
 * HTTP Basic. Sau khi xác thực, {@link TenantContextFilter} đặt {@code TenantContext} theo tenant trong token cho cả
 * request, rồi {@link IdempotencyFilter} bọc mỗi {@code POST} của người dùng trong một transaction có
 * {@code Idempotency-Key} (ADR 0014). Thứ tự: {@code BearerTokenAuthenticationFilter} → {@link TenantContextFilter} →
 * {@link IdempotencyFilter} → các filter còn lại (kể cả {@code ExceptionTranslationFilter}, nên 401/403 của tầng service
 * tới bộ lọc dưới dạng phản hồi chứ không phải ngoại lệ).
 * <p>
 * Từ chối có thân {@code ProblemDetail} tiếng Việt (ADR 0014): 401 do {@link ProblemAuthenticationEntryPoint}, 403 do
 * {@link ProblemAccessDeniedHandler}. Cả hai bọc handler Bearer của resource server nên header {@code WWW-Authenticate}
 * (RFC 6750, tiếng Anh ASCII) giữ nguyên, thân lỗi bổ sung cho người dùng. Một nơi duy nhất tạo thân 401/403: lỗi bảo
 * mật ném từ trong Spring MVC (như {@code @PreAuthorize} ở service) cũng đi tiếp tới đây, advice của MVC không bắt.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties(MepSecurityProperties.class)
class SecurityConfiguration {

    /** Quyền để xem actuator ngoài health (ví dụ {@code /actuator/prometheus}). */
    static final String ACTUATOR_PERMISSION = "platform.actuator:read";

    /** Đường dẫn khóa công khai của realm Keycloak, nối sau issuer. */
    private static final String JWKS_PATH = "/protocol/openid-connect/certs";

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtDecoder jwtDecoder,
            PermissionResolver permissionResolver,
            MepSecurityProperties properties,
            Clock clock,
            ApiProblems problems,
            IdempotencyFilter idempotencyFilter,
            TenantStatusChecker tenantStatus,
            Environment environment,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuerUri)
            throws Exception {
        MepJwtAuthenticationConverter converter =
                new MepJwtAuthenticationConverter(permissionResolver, properties, clock);
        ManagementPortRules managementPort = new ManagementPortRules(environment);
        // Từ chối có thân ProblemDetail tiếng Việt, vẫn giữ WWW-Authenticate của resource server (xem Javadoc của lớp).
        // Cùng một cặp gắn ở exceptionHandling (lỗi thoát khỏi controller, kiểm quyền) và oauth2ResourceServer (token
        // bị từ chối ở BearerTokenAuthenticationFilter): hai nơi này không tự dùng chung nhau.
        AuthenticationEntryPoint entryPoint = new ProblemAuthenticationEntryPoint(
                new BearerTokenAuthenticationEntryPoint(), problems, properties.mfa());
        AccessDeniedHandler deniedHandler =
                new ProblemAccessDeniedHandler(new BearerTokenAccessDeniedHandler(), problems);
        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource(properties)))
                .exceptionHandling(handling ->
                        handling.authenticationEntryPoint(entryPoint).accessDeniedHandler(deniedHandler))
                .headers(headers -> headers.frameOptions(frame -> frame.deny())
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        .contentSecurityPolicy(
                                csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'")))
                .authorizeHttpRequests(authorize -> authorize
                        // Lỗi (404, 400, 500…) được container chuyển sang /error: yêu cầu gốc đã qua kiểm quyền, nếu
                        // không cho qua thì mọi lỗi bị che thành 401/403. Truy cập trực tiếp /error vẫn bị từ chối.
                        .dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()
                        // Cổng quản lý (M6, ManagementPortRules): ba nhóm đường dẫn mở không cần token, mọi thứ khác ở
                        // đó đóng.
                        // Đứng trước mọi luật bên dưới; không có cổng riêng thì hai matcher này không bao giờ khớp.
                        .requestMatchers(managementPort.servedEndpoints())
                        .permitAll()
                        .requestMatchers(managementPort.onPort())
                        .denyAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**")
                        .permitAll()
                        .requestMatchers(HttpMethod.GET, "/v3/api-docs", "/v3/api-docs/**")
                        .permitAll()
                        .requestMatchers("/actuator/**")
                        .hasAuthority(ACTUATOR_PERMISSION)
                        .requestMatchers("/api/**")
                        .authenticated()
                        .anyRequest()
                        .denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2.authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(deniedHandler)
                        .jwt(jwt -> jwt.decoder(jwtDecoder).jwtAuthenticationConverter(converter))
                        // Metadata RFC 9728 do filter của resource server phục vụ công khai (xem Javadoc của lớp). Mặc
                        // định thiếu authorization_servers và tuyên bố token gắn chứng chỉ TLS của client mà lõi không
                        // kiểm; bearer_methods_supported đã mặc định là ["header"] nên không thêm lần nữa (sẽ trùng).
                        // resource để Spring tự suy từ URL của request (RFC 9728 mục 3.3 muốn nó khớp URL client đã
                        // gọi); lõi chưa có cấu hình URL công khai cố định, và đặt cứng thì sai khi đổi tên miền.
                        .protectedResourceMetadata(metadata -> metadata.protectedResourceMetadataCustomizer(builder ->
                                builder.authorizationServer(issuerUri).tlsClientCertificateBoundAccessTokens(false))))
                // Cổng quản lý: 404 cho mọi thứ ngoài ba nhóm đường dẫn của nó, trước mọi filter khác (kể cả filter
                // metadata RFC 9728).
                .addFilterBefore(managementPort.notFoundFilter(), DisableEncodeUrlFilter.class)
                // Thứ tự filter: Bearer → TenantContextFilter → IdempotencyFilter.
                // TenantContextFilter cần người dùng đã xác thực; IdempotencyFilter cần TenantContext để
                // transaction bao request mang đúng tenant (RLS).
                .addFilterAfter(
                        new TenantContextFilter(tenantStatus::isActive, problems),
                        BearerTokenAuthenticationFilter.class)
                .addFilterAfter(idempotencyFilter, TenantContextFilter.class);
        return http.build();
    }

    /**
     * URL lấy khóa kiểm chữ ký: {@code mep.security.jwk-set-uri} nếu khai, không thì {@code {issuer}/protocol/openid-connect/certs}.
     * Chỉ đổi nơi lấy khóa; {@code iss} của token vẫn phải bằng {@code issuer-uri} ({@link MepJwtValidators}).
     */
    static String jwkSetUri(String issuerUri, MepSecurityProperties properties) {
        String declared = properties.jwkSetUri();
        return declared != null ? declared : issuerUri + JWKS_PATH;
    }

    /**
     * Decoder kiểm chữ ký bằng JWKS của Keycloak. Khóa chỉ được tải ở lần giải mã đầu tiên (rồi cache), nên khởi động
     * lõi không gọi Keycloak và không phụ thuộc Keycloak đang chạy.
     */
    @Bean
    JwtDecoder jwtDecoder(
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuerUri,
            MepSecurityProperties properties,
            Clock clock) {
        NimbusJwtDecoder decoder =
                NimbusJwtDecoder.withJwkSetUri(jwkSetUri(issuerUri, properties)).build();
        decoder.setJwtValidator(MepJwtValidators.of(issuerUri, properties.audience(), clock));
        return decoder;
    }

    /**
     * Nguồn quyền có cache theo {@code (tenant, người dùng)}, hết hạn sau {@code mep.security.permission-cache-ttl}.
     * Nguồn chính là bảng {@code plt} ({@link DatabasePermissionResolver}, ADR 0020); khi có {@code static-grants}
     * (profile {@code dev} và test) thì hợp thêm quyền cấu hình sẵn.
     */
    @Bean
    PermissionResolver permissionResolver(
            MepSecurityProperties properties, JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        PermissionResolver source = new DatabasePermissionResolver(jdbc, transactionManager);
        if (!properties.staticGrants().isEmpty()) {
            source = new UnionPermissionResolver(source, new StaticPermissionResolver(properties));
        }
        return new CachingPermissionResolver(source, properties.permissionCacheTtl(), Ticker.systemTicker());
    }

    /**
     * Danh mục quyền cần đăng nhập hai lớp ({@code plt.permission.requires_mfa}, ADR 0023), cache cùng thời hạn với cache quyền.
     */
    @Bean
    MfaPermissionCatalog mfaPermissionCatalog(MepSecurityProperties properties, JdbcClient jdbc) {
        return new MfaPermissionCatalog(jdbc, properties.permissionCacheTtl(), Ticker.systemTicker());
    }

    /**
     * Biểu thức {@code @PreAuthorize} dùng bước kiểm quyền có thêm đăng nhập hai lớp ({@link MfaAuthorizationManagerFactory}).
     * Phương thức {@code static} để bean của method security không kéo cả lớp cấu hình này lên sớm; mọi phụ thuộc tra lười.
     */
    @Bean
    static MethodSecurityExpressionHandler methodSecurityExpressionHandler(
            ObjectProvider<MfaPermissionCatalog> catalog, ObjectProvider<MepSecurityProperties> properties) {
        DefaultMethodSecurityExpressionHandler handler = new DefaultMethodSecurityExpressionHandler();
        handler.setAuthorizationManagerFactory(new MfaAuthorizationManagerFactory(
                catalog::getObject, () -> properties.getObject().mfa().enabled()));
        return handler;
    }

    /** Phần đăng nhập hai lớp của {@code GET /api/me}: giao diện biết trước chức năng nào sẽ hỏi. */
    @Bean
    MfaStatus mfaStatus(MepSecurityProperties properties, MfaPermissionCatalog catalog) {
        return new MfaStatus(catalog, () -> properties.mfa().enabled());
    }

    /** Đòi đăng nhập hai lớp ngay trong code nghiệp vụ ({@link StepUp}), cùng quyết định với bước kiểm của {@code @PreAuthorize}. */
    @Bean
    StepUp stepUp(MepSecurityProperties properties) {
        return new MfaStepUp(() -> properties.mfa().enabled());
    }

    /**
     * Tắt đăng nhập hai lớp ({@code mep.security.mfa.enabled=false}) chỉ để chạy dev: ở môi trường thật mọi quyền cần MFA phải
     * đòi MFA, nên lõi không khởi động (ADR 0023, mục 5).
     */
    @Bean
    MfaStartupGuard mfaStartupGuard(MepSecurityProperties properties, Environment environment) {
        return new MfaStartupGuard(properties.mfa().enabled(), environment.acceptsProfiles(Profiles.of("dev")));
    }

    /**
     * CORS chỉ cho {@code /api/**}, chỉ origin của giao diện, không gửi kèm credentials. Trình duyệt chỉ cho script đọc
     * header phản hồi nằm trong danh sách lộ ra: {@code ETag}, {@code Location}, {@code Content-Disposition}
     * (tên tệp tải xuống) và header phát lại {@code Idempotent-Replayed}.
     */
    private static CorsConfigurationSource corsConfigurationSource(MepSecurityProperties properties) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(properties.corsAllowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", IdempotencyFilter.KEY_HEADER, "If-Match"));
        cors.setExposedHeaders(List.of("ETag", "Location", "Content-Disposition", IdempotencyFilter.REPLAYED_HEADER));
        cors.setAllowCredentials(false);
        cors.setMaxAge(Duration.ofHours(1));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        return source;
    }
}
