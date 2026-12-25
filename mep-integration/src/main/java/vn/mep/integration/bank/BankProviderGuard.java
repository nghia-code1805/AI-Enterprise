package vn.mep.integration.bank;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Từ chối khởi động gateway khi bật ngân hàng giả lập mà không có profile {@code dev} (sao kê giả sẽ vào sổ đối chiếu thật), hoặc khi khai
 * một kết nối không tồn tại. <b>Không</b> khai kết nối nào thì vẫn khởi động, khác hóa đơn điện tử. {@code @Lazy(false)}: không bean nào phụ
 * thuộc vào guard.
 */
@Component
@Lazy(false)
@EnableConfigurationProperties(BankProperties.class)
final class BankProviderGuard {

    static final String SIMULATED = "simulated";

    BankProviderGuard(BankProperties properties, ObjectProvider<BankProvider> providers, Environment environment) {
        String provider = properties.provider();
        if (SIMULATED.equals(provider) && !environment.acceptsProfiles(Profiles.of("dev"))) {
            throw new IllegalStateException(
                    "Gateway không khởi động được: ngân hàng giả lập (mep.bank.provider=simulated) chỉ dùng được với profile dev, sao"
                            + " kê của nó không có thật.");
        }
        long expected = provider == null || provider.isBlank() ? 0 : 1;
        if (providers.stream().count() != expected) {
            throw new IllegalStateException("Gateway không khởi động được: MEP_BANK_PROVIDER = " + provider
                    + " không ứng với đúng một kết nối ngân hàng. Chưa nối ngân hàng thì để trống.");
        }
    }
}
