package vn.mep.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.apache.catalina.valves.RemoteIpValve;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.tomcat.autoconfigure.TomcatServerProperties;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.StandardEnvironment;

/**
 * Cấu hình chạy sau proxy của {@code application.yml} (M6): {@code server.forward-headers-strategy=native} (RemoteIpValve của
 * Tomcat) và {@code MEP_TRUSTED_PROXIES} → {@code server.tomcat.remoteip.internal-proxies}. Nạp {@code application.yml} thật qua
 * {@code SpringApplication} (đủ cả xử lý {@code spring.config.activate.on-property}) với biến môi trường giả, rồi gắn vào đúng
 * lớp thuộc tính của Spring Boot 4.1: khóa viết sai chỉ bị bỏ qua âm thầm, nên test gắn khóa vào {@link ServerProperties} và
 * {@link TomcatServerProperties} thay vì chỉ đọc chuỗi. Hành vi thật của valve (tin hay không tin header) do
 * {@code ForwardedHeadersIT} kiểm trên Tomcat.
 * <p>
 * Biến rỗng hay không đặt thì không khai {@code internal-proxies}: giữ mặc định của Tomcat (loopback và các dải địa chỉ riêng).
 * Khai chuỗi rỗng thì {@code RemoteIpValve} coi là "không proxy nào đáng tin" và bỏ qua mọi header, không phải mặc định.
 */
class ProxyConfigurationTest {

    @Test
    void forwardHeadersStrategyIsNativeSoTheTomcatValveDoesTheWork() {
        try (ConfigurableApplicationContext context = start(Map.of())) {
            ServerProperties server = Binder.get(context.getEnvironment())
                    .bind("server", ServerProperties.class)
                    .get();

            assertThat(server.getForwardHeadersStrategy()).isEqualTo(ServerProperties.ForwardHeadersStrategy.NATIVE);
        }
    }

    @Test
    void withoutTrustedProxiesVariableTheTomcatDefaultStaysAndNoKeyIsDeclared() {
        try (ConfigurableApplicationContext context = start(Map.of())) {
            assertThat(context.getEnvironment().containsProperty("server.tomcat.remoteip.internal-proxies"))
                    .isFalse();
        }
    }

    @Test
    void emptyTrustedProxiesVariableIsTreatedAsNotSet() {
        // Mẫu compose `MEP_TRUSTED_PROXIES: ${MEP_TRUSTED_PROXIES:-}` đặt biến rỗng: không được thành "không tin ai".
        try (ConfigurableApplicationContext context = start(Map.of("MEP_TRUSTED_PROXIES", ""))) {
            assertThat(context.getEnvironment().containsProperty("server.tomcat.remoteip.internal-proxies"))
                    .isFalse();
        }
    }

    @Test
    void trustedProxiesVariableBecomesTheInternalProxiesRegex() {
        try (ConfigurableApplicationContext context =
                start(Map.of("MEP_TRUSTED_PROXIES", "10\\.9\\.9\\.9|10\\.8\\..*"))) {
            TomcatServerProperties tomcat = Binder.get(context.getEnvironment())
                    .bind("server.tomcat", TomcatServerProperties.class)
                    .get();

            assertThat(tomcat.getRemoteip().getInternalProxies()).isEqualTo("10\\.9\\.9\\.9|10\\.8\\..*");
        }
    }

    @Test
    void explicitInternalProxiesKeyWinsOverTheVariable() {
        try (ConfigurableApplicationContext context = start(
                Map.of("MEP_TRUSTED_PROXIES", "10[.]9[.]9[.]9"),
                "--server.tomcat.remoteip.internal-proxies=10[.]1[.]1[.]1")) {
            assertThat(context.getEnvironment().getProperty("server.tomcat.remoteip.internal-proxies"))
                    .isEqualTo("10[.]1[.]1[.]1");
        }
    }

    /** Lý do không khai khóa với chuỗi rỗng: Tomcat đọc rỗng là "không proxy nào đáng tin", khác hẳn mặc định của nó. */
    @Test
    void tomcatTreatsEmptyInternalProxiesAsTrustNobodyUnlikeItsDefault() {
        RemoteIpValve defaults = new RemoteIpValve();
        RemoteIpValve empty = new RemoteIpValve();
        empty.setInternalProxies("");

        assertThat(defaults.getInternalProxies()).contains("127");
        assertThat(empty.getInternalProxies()).isNull();
    }

    @Configuration(proxyBeanMethods = false)
    static class Empty {}

    /** Chạy một context rỗng nạp {@code application.yml} thật, với biến môi trường là {@code environmentVariables}. */
    private static ConfigurableApplicationContext start(Map<String, Object> environmentVariables, String... args) {
        ConfigurableEnvironment environment = new StandardEnvironment() {
            @Override
            public Map<String, Object> getSystemEnvironment() {
                return environmentVariables;
            }
        };
        return new SpringApplicationBuilder(Empty.class)
                .web(WebApplicationType.NONE)
                .environment(environment)
                .run(args);
    }
}
