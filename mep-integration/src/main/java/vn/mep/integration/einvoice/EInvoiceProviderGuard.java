package vn.mep.integration.einvoice;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Từ chối khởi động gateway khi không có nhà cung cấp hóa đơn điện tử, hoặc khi dùng bản giả lập mà không bật profile {@code dev} (ADR
 * 0049): hóa đơn giả lập không có giá trị pháp lý nhưng lõi vẫn ghi doanh thu và công nợ theo nó. {@code @Lazy(false)}: không bean nào
 * phụ thuộc vào guard, nên khởi tạo lười toàn cục sẽ làm nó biến mất.
 */
@Component
@Lazy(false)
final class EInvoiceProviderGuard {

    static final String SIMULATED = "simulated";

    EInvoiceProviderGuard(
            EInvoiceProperties properties, ObjectProvider<EInvoiceProvider> providers, Environment environment) {
        if (SIMULATED.equals(properties.provider()) && !environment.acceptsProfiles(Profiles.of("dev"))) {
            throw new IllegalStateException(
                    "Gateway không khởi động được: nhà cung cấp hóa đơn điện tử giả lập (mep.einvoice.provider=simulated) chỉ"
                            + " dùng được với profile dev, hóa đơn của nó không có giá trị pháp lý.");
        }
        if (providers.stream().count() != 1) {
            throw new IllegalStateException(
                    "Gateway không khởi động được: chưa cấu hình nhà cung cấp hóa đơn điện tử (MEP_EINVOICE_PROVIDER = "
                            + properties.provider() + " không ứng với đúng một nhà cung cấp).");
        }
    }
}
