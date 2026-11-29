package vn.mep.integration.core;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.session.DisableEncodeUrlFilter;

/**
 * Khóa bề mặt HTTP của gateway (ADR 0013). Gateway chưa nhận request nghiệp vụ nào: lệnh từ core-worker sẽ thêm cùng
 * cơ chế xác thực của chúng khi làm tích hợp đầu tiên. Từ giờ đến lúc đó, từ trên xuống:
 * <ol>
 *   <li>{@code /actuator/health}, {@code /actuator/health/**}: công khai (health check của hạ tầng);</li>
 *   <li>mọi đường dẫn khác, kể cả actuator ngoài health: từ chối (đóng mặc định).</li>
 * </ol>
 *
 * Cổng quản lý riêng (M6, {@link ManagementPortRules}) đứng trước danh sách này: ở cổng đó {@code GET}/{@code HEAD} tới {@code /actuator/health/**},
 * {@code /actuator/info}, {@code /actuator/prometheus} được phục vụ không cần token, mọi thứ khác là 404. Actuator chỉ được phục vụ ở cổng quản lý
 * (cổng ứng dụng nhận 403 như trước).
 * <p>
 * Gateway là OAuth2 <em>client</em> chứ không đăng nhập người dùng, nên không bật {@code oauth2Login} (không có endpoint
 * {@code /oauth2/authorization/**} hay redirect). Không phiên, không CSRF (không có cookie nào để lợi dụng), không form
 * login, không HTTP Basic. Vì không có cơ chế xác thực nào, request bị từ chối nhận 403 chứ không phải 401.
 * <p>
 * Spring Boot không tạo người dùng mặc định với mật khẩu sinh ngẫu nhiên vì OAuth2 client có trên classpath (điều kiện
 * {@code MissingAlternativeUserDetailsManagerOrUserPropertiesConfigured}); {@code GatewaySecurityTest} giữ điều đó.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
class GatewaySecurityConfiguration {

    @Bean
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
                        .anyRequest()
                        .denyAll())
                .addFilterBefore(managementPort.notFoundFilter(), DisableEncodeUrlFilter.class)
                .build();
    }
}
