package vn.mep.integration.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.LazyInitializationBeanFactoryPostProcessor;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * Gateway từ chối khởi động khi {@code client-secret} còn là giá trị dev mà profile {@code dev} không bật (M6): secret dev
 * nằm trong repo nên ai đọc được mã nguồn đều biết, mà gateway ở môi trường thật quên đặt {@code MEP_GATEWAY_CLIENT_SECRET}
 * thì lẳng lặng dùng đúng giá trị đó. Không cần Docker hay Keycloak: chỉ dựng {@link GatewayStartupGuard} trong
 * {@code ApplicationContextRunner}.
 */
class GatewayStartupGuardTest {

    private static final String SECRET_KEY = "spring.security.oauth2.client.registration.mep-core.client-secret";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(GatewayStartupGuard.class);

    @Test
    void devSecretWithoutDevProfileRefusesToStartAndNamesTheVariable() {
        runner.withPropertyValues(SECRET_KEY + "=" + GatewayStartupGuard.DEV_CLIENT_SECRET)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootMessage(context.getStartupFailure()))
                            .contains("MEP_GATEWAY_CLIENT_SECRET")
                            .contains("dev");
                });
    }

    /** Khởi tạo lười toàn cục (spring.main.lazy-initialization) không được làm guard biến mất: nó phải vẫn chạy và từ chối. */
    @Test
    void guardStillRunsWhenGlobalLazyInitializationIsOn() {
        // ApplicationContextRunner không đi qua SpringApplication nên tự gắn bộ xử lý mà
        // spring.main.lazy-initialization gắn.
        runner.withInitializer(context ->
                        context.addBeanFactoryPostProcessor(new LazyInitializationBeanFactoryPostProcessor()))
                .withPropertyValues(SECRET_KEY + "=" + GatewayStartupGuard.DEV_CLIENT_SECRET)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void devSecretIsAcceptedWhenProfileDevIsActive() {
        runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("dev"))
                .withPropertyValues(SECRET_KEY + "=" + GatewayStartupGuard.DEV_CLIENT_SECRET)
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void anyOtherSecretStartsWithoutDevProfile() {
        runner.withPropertyValues(SECRET_KEY + "=bi-mat-that-lay-tu-kho-bi-mat")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void otherProfilesDoNotUnlockTheDevSecret() {
        runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("prod", "development"))
                .withPropertyValues(SECRET_KEY + "=" + GatewayStartupGuard.DEV_CLIENT_SECRET)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void blankOrMissingSecretRefusesToStartToo() {
        runner.withPropertyValues(SECRET_KEY + "=   ").run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).contains("MEP_GATEWAY_CLIENT_SECRET");
        });
        runner.run(context -> assertThat(context).hasFailed());
    }

    @Test
    void messageDoesNotLeakTheConfiguredSecret() {
        runner.withPropertyValues(SECRET_KEY + "=   ")
                .run(context -> assertThat(context).hasFailed());
        // Secret thật không bao giờ vào thông điệp: chỉ khi nó là giá trị dev (công khai) mới được gọi tên.
        runner.withPropertyValues(SECRET_KEY + "=" + GatewayStartupGuard.DEV_CLIENT_SECRET)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootMessage(context.getStartupFailure()))
                            .doesNotContain(GatewayStartupGuard.DEV_CLIENT_SECRET);
                });
    }

    /** Giá trị mặc định trong {@code application.yml} phải đúng là giá trị mà guard coi là "của dev", nếu không guard vô dụng. */
    @Test
    void applicationYmlDefaultSecretIsTheOneTheGuardRecognises() throws IOException {
        Object declared = null;
        for (PropertySource<?> source :
                new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))) {
            if (source.containsProperty(SECRET_KEY)) {
                declared = source.getProperty(SECRET_KEY);
            }
        }

        assertThat(declared).isEqualTo("${MEP_GATEWAY_CLIENT_SECRET:" + GatewayStartupGuard.DEV_CLIENT_SECRET + "}");
    }

    private static String rootMessage(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return String.valueOf(root.getMessage());
    }
}
