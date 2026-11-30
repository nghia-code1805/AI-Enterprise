package vn.mep.integration.core;

import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Từ chối khởi động gateway khi {@code client-secret} của client {@code mep-integration} còn là giá trị dev mặc định (hoặc
 * trống) mà profile {@code dev} không bật. Giá trị dev nằm trong repo và trong {@code realm-mep.json}, ai đọc được mã nguồn đều
 * biết; gateway ở môi trường thật quên đặt {@code MEP_GATEWAY_CLIENT_SECRET} sẽ lẳng lặng dùng đúng nó, và token dịch vụ của
 * nó mở được các endpoint gateway-lõi. Kiểm ở hàm dựng và gắn {@code @Lazy(false)}: bean này không bean nào phụ thuộc vào, nên nếu ai bật
 * {@code spring.main.lazy-initialization=true} thì Spring sẽ không dựng nó và guard lặng lẽ biến mất; {@code @Lazy(false)}
 * ép dựng lúc khởi động bất kể cờ đó, và lỗi hiện ra ngay với thông điệp nói đúng biến cần đặt. Thông điệp không chép secret (chỉ gọi tên khi nó là giá trị dev công khai).
 * <p>
 * {@code GatewayStartupGuardTest} giữ hành vi (không cần Docker) và giữ giá trị mặc định ở {@code application.yml} khớp
 * {@link #DEV_CLIENT_SECRET}.
 */
@Component
@Lazy(false)
final class GatewayStartupGuard {

    /** Secret dev mặc định của {@code application.yml}, khớp client {@code mep-integration} ở realm dev. */
    static final String DEV_CLIENT_SECRET = "mep-integration-dev-secret";

    /** Profile bật khi chạy ở máy dev, cho phép dùng secret dev. */
    static final String DEV_PROFILE = "dev";

    private static final String SECRET_PROPERTY = "spring.security.oauth2.client.registration.mep-core.client-secret";

    GatewayStartupGuard(Environment environment) {
        String secret = environment.getProperty(SECRET_PROPERTY, "");
        if (secret.isBlank()) {
            throw new IllegalStateException(
                    "Gateway không khởi động được: client-secret của client mep-integration đang trống. Đặt biến môi trường"
                            + " MEP_GATEWAY_CLIENT_SECRET bằng secret của client mep-integration lấy từ kho bí mật.");
        }
        if (DEV_CLIENT_SECRET.equals(secret) && !environment.acceptsProfiles(Profiles.of(DEV_PROFILE))) {
            throw new IllegalStateException(
                    "Gateway không khởi động được: client-secret của client mep-integration vẫn là giá trị dev mặc định mà"
                            + " profile dev không bật. Đặt biến môi trường MEP_GATEWAY_CLIENT_SECRET bằng secret thật lấy từ"
                            + " kho bí mật; chỉ ở máy dev mới chạy với --spring.profiles.active=dev để dùng giá trị mặc định.");
        }
    }
}
