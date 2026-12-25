package vn.mep.integration.core;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.session.DisableEncodeUrlFilter;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.web.client.RestTemplate;

/**
 * Khóa bề mặt HTTP của gateway (ADR 0013, ADR 0049). Hai chuỗi bộ lọc:
 * <ul>
 *   <li>{@code /api/integration/**}: resource server, chỉ nhận JWT của Keycloak có audience của gateway và {@code azp} là client của
 *       core-worker; chỉ mở {@code POST /api/integration/jobs}. Không áp ở cổng quản lý;</li>
 *   <li>mọi đường dẫn còn lại, từ trên xuống:</li>
 * </ul>
 * <ol>
 *   <li>{@code /actuator/health}, {@code /actuator/health/**}: công khai (health check của hạ tầng);</li>
 *   <li>{@code POST /api/timeclock/punches}: máy chấm công gọi thẳng, xác thực bằng khóa của máy ở {@code TimePunchController} và lõi (ADR 0062);</li>
 *   <li>mọi đường dẫn khác, kể cả actuator ngoài health: từ chối (đóng mặc định).</li>
 * </ol>
 *
 * Cổng quản lý riêng (M6, {@link ManagementPortRules}) đứng trước danh sách này: ở cổng đó {@code GET}/{@code HEAD} tới {@code /actuator/health/**},
 * {@code /actuator/info}, {@code /actuator/prometheus} được phục vụ không cần token, mọi thứ khác là 404. Actuator chỉ được phục vụ ở cổng quản lý
 * (cổng ứng dụng nhận 403 như trước).
 * <p>
 * Gateway là OAuth2 <em>client</em> chứ không đăng nhập người dùng, nên không bật {@code oauth2Login} (không có endpoint
 * {@code /oauth2/authorization/**} hay redirect). Không phiên, không CSRF (không có cookie nào để lợi dụng), không form
 * login, không HTTP Basic. Chuỗi thứ hai không có cơ chế xác thực nào, nên request bị từ chối ở đó nhận 403 chứ không phải 401.
 * <p>
 * Spring Boot không tạo người dùng mặc định với mật khẩu sinh ngẫu nhiên vì OAuth2 client có trên classpath (điều kiện
 * {@code MissingAlternativeUserDetailsManagerOrUserPropertiesConfigured}); {@code GatewaySecurityTest} giữ điều đó.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableConfigurationProperties(InboundProperties.class)
class GatewaySecurityConfiguration {

    private static final String SUBMIT_JOB = "integration.job:submit";

    @Bean
    @Order(1)
    SecurityFilterChain jobSecurityFilterChain(
            HttpSecurity http, Environment environment, JwtDecoder jwtDecoder, InboundProperties inbound)
            throws Exception {
        ManagementPortRules managementPort = new ManagementPortRules(environment);
        return http.securityMatcher(new AndRequestMatcher(
                        PathPatternRequestMatcher.pathPattern("/api/integration/**"),
                        new NegatedRequestMatcher(managementPort.onPort())))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt.decoder(jwtDecoder)
                        .jwtAuthenticationConverter(token -> new JwtAuthenticationToken(
                                token,
                                inbound.coreClient().equals(token.getClaimAsString("azp"))
                                        ? List.of(new SimpleGrantedAuthority(SUBMIT_JOB))
                                        : List.of()))))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.POST, "/api/integration/jobs")
                        .hasAuthority(SUBMIT_JOB)
                        .anyRequest()
                        .denyAll())
                .build();
    }

    /** Kiểm chữ ký bằng khóa của Keycloak (tải ở lần dùng đầu, khởi động không gọi Keycloak), issuer, hạn và audience. */
    @Bean
    JwtDecoder jwtDecoder(InboundProperties inbound) {
        SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(5));
        requests.setReadTimeout(Duration.ofSeconds(5));
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(inbound.resolvedJwkSetUri())
                .restOperations(new RestTemplate(requests))
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithValidators(List.of(
                new JwtTimestampValidator(Duration.ofSeconds(30)),
                new JwtIssuerValidator(inbound.issuer()),
                new JwtClaimValidator<List<String>>(
                        JwtClaimNames.AUD, audience -> audience != null && audience.contains(inbound.audience())))));
        return decoder;
    }

    @Bean
    @Order(2)
    SecurityFilterChain gatewaySecurityFilterChain(HttpSecurity http, Environment environment) throws Exception {
        ManagementPortRules managementPort = new ManagementPortRules(environment);
        return http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(authorize -> authorize
                        // Cổng quản lý (M6, ManagementPortRules): health, info, prometheus không cần token; mọi thứ
                        // khác ở đó đóng.
                        .requestMatchers(managementPort.servedEndpoints())
                        .permitAll()
                        .requestMatchers(managementPort.onPort())
                        .denyAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/timeclock/punches")
                        .permitAll()
                        .anyRequest()
                        .denyAll())
                .addFilterBefore(managementPort.notFoundFilter(), DisableEncodeUrlFilter.class)
                .build();
    }
}
