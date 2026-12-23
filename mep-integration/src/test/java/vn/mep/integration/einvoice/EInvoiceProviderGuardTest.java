package vn.mep.integration.einvoice;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Gateway không khởi động khi thiếu nhà cung cấp hóa đơn điện tử, hoặc dùng bản giả lập ngoài profile dev (ADR 0049). */
class EInvoiceProviderGuardTest {

    @EnableConfigurationProperties(EInvoiceProperties.class)
    static class Properties {}

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(Properties.class, EInvoiceProviderGuard.class);

    @Test
    void refusesToStartWithoutAProvider() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().rootCause().hasMessageContaining("MEP_EINVOICE_PROVIDER"));
    }

    @Test
    void theSimulatorNeedsTheDevProfile() {
        ApplicationContextRunner simulated = runner.withBean(EInvoiceProvider.class, StubEInvoiceProvider::new)
                .withPropertyValues("mep.einvoice.provider=simulated");
        simulated.run(context ->
                assertThat(context).hasFailed().getFailure().rootCause().hasMessageContaining("giá trị pháp lý"));
        simulated
                .withInitializer(context -> context.getEnvironment().setActiveProfiles("dev"))
                .run(context -> assertThat(context).hasNotFailed());
    }
}
