package vn.mep.integration.bank;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Chưa nối ngân hàng thì gateway vẫn khởi động; bản giả lập chỉ chạy ở dev; tên kết nối gõ sai thì không khởi động. */
class BankProviderGuardTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(BankProviderGuard.class, SimulatedBankProvider.class);

    @Test
    void startsWithoutABank() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(BankProvider.class));
        runner.withPropertyValues("mep.bank.provider=")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(BankProvider.class));
    }

    @Test
    void theSimulatorNeedsTheDevProfile() {
        ApplicationContextRunner simulated = runner.withPropertyValues("mep.bank.provider=simulated");
        simulated.run(context ->
                assertThat(context).hasFailed().getFailure().rootCause().hasMessageContaining("profile dev"));
        simulated
                .withInitializer(context -> context.getEnvironment().setActiveProfiles("dev"))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(BankProvider.class));
    }

    @Test
    void anUnknownBankIsRefused() {
        runner.withPropertyValues("mep.bank.provider=ngan-hang-x")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("MEP_BANK_PROVIDER"));
    }
}
