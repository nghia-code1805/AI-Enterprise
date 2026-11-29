package vn.mep.platform.internal.web;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;

/**
 * Chuyển biến môi trường {@code MEP_TRUSTED_PROXIES} (regex Java khớp toàn bộ địa chỉ của proxy tin cậy) thành
 * {@code server.tomcat.remoteip.internal-proxies} cho {@code RemoteIpValve} của Tomcat ({@code server.forward-headers-strategy=native}
 * ở {@code application.yml}); chỉ khi biến có giá trị.
 * <p>
 * Không viết thẳng {@code internal-proxies: ${MEP_TRUSTED_PROXIES:...}} ở {@code application.yml} vì thiếu biến thì khóa phải
 * vắng hẳn để Tomcat giữ mặc định của nó (loopback và các dải địa chỉ riêng): placeholder không biểu diễn được "khóa vắng",
 * còn chuỗi rỗng bị {@code RemoteIpValve} hiểu là "không proxy nào đáng tin" (bỏ mọi {@code X-Forwarded-*}, kể cả của proxy thật).
 * Chép lại regex mặc định của Tomcat vào cấu hình thì dễ sai và lệch khi Tomcat đổi. Biến đặt rỗng hay toàn khoảng trắng (mẫu
 * compose {@code ${MEP_TRUSTED_PROXIES:-}}) tính là không đặt.
 * <p>
 * Nguồn thuộc tính thêm vào có ưu tiên thấp nhất: ai khai tường minh {@code server.tomcat.remoteip.internal-proxies} (dòng lệnh,
 * file cấu hình…) thì giá trị đó thắng. Đăng ký ở {@code META-INF/spring.factories}; {@code ProxyConfigurationTest} giữ hành vi.
 */
public final class TrustedProxiesEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /** Khóa thuộc tính tương ứng biến môi trường {@code MEP_TRUSTED_PROXIES} (Spring ánh xạ {@code mep.trusted.proxies} sang biến đó). */
    static final String VARIABLE_PROPERTY = "mep.trusted.proxies";

    static final String INTERNAL_PROXIES_PROPERTY = "server.tomcat.remoteip.internal-proxies";

    private static final String SOURCE_NAME = "mepTrustedProxies";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String trusted = environment.getProperty(VARIABLE_PROPERTY);
        if (!StringUtils.hasText(trusted)) {
            return;
        }
        environment
                .getPropertySources()
                .addLast(new MapPropertySource(SOURCE_NAME, Map.of(INTERNAL_PROXIES_PROPERTY, trusted.strip())));
    }

    @Override
    public int getOrder() {
        // Sau ConfigDataEnvironmentPostProcessor (HIGHEST_PRECEDENCE + 10) để thấy hết các nguồn cấu hình.
        return Ordered.LOWEST_PRECEDENCE;
    }
}
