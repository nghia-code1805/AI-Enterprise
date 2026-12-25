package vn.mep.integration.bank;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Cấu hình ngân hàng của gateway ({@code mep.bank.*}).
 *
 * @param provider  kết nối ngân hàng dùng ở bản gateway này; trống là chưa nối, hiện chỉ có {@code simulated} (chỉ profile {@code dev})
 * @param simulated cấu hình bản giả lập
 */
@ConfigurationProperties("mep.bank")
public record BankProperties(
        @Nullable String provider, @DefaultValue Simulated simulated) {

    /** @param mode cách bản giả lập trả lời, để thử luồng lỗi */
    public record Simulated(@DefaultValue("OK") Mode mode) {}

    /** Cách bản giả lập trả lời. */
    public enum Mode {
        /** Trả sao kê. */
        OK,
        /** Tạm thời không dùng được. */
        UNAVAILABLE,
        /** Từ chối. */
        REJECT
    }
}
